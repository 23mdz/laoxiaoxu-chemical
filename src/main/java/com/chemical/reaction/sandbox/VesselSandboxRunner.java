package com.chemical.reaction.sandbox;

import com.chemical.api.Substance;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.sandbox.CapabilityJsonLoader;
import com.chemical.container.IChemicalContainer;
import com.chemical.core.reaction.sandbox.CapabilityCatalog;
import com.chemical.core.reaction.sandbox.MassActionKinetics;
import com.chemical.core.reaction.sandbox.NetworkLimits;
import com.chemical.core.reaction.sandbox.ReactionTemplate;
import com.chemical.core.reaction.sandbox.SandboxReactionNetwork;
import com.chemical.core.reaction.sandbox.SandboxRuntime;
import com.chemical.core.reaction.sandbox.TemplateJsonLoader;
import com.chemical.core.reaction.sandbox.TemplateRegistry;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Game-side entry point for the P4.1 generic sandbox reactions.
 *
 * <p>Reads the looked-at vessel's {@link IChemicalContainer}, converts grams to
 * moles with the registered molar masses, loads the bundled capability/template
 * data and runs {@link SandboxRuntime} for the requested number of simulated
 * seconds. Net mole changes are written back as grams through
 * {@code extract}/{@code insert}: consumed species are extracted before
 * products are inserted so freed capacity can be reused. Anything that cannot
 * be written back (full container, unknown substance, missing data) is
 * reported as a diagnostic instead of being silently dropped.</p>
 *
 * <p>The same logic serves the debug commands ({@link #run}) and the per-tick
 * {@code ReactionEngine} fallback ({@link #stepOnce}): the engine only calls it
 * when no authored reaction matches, so fixed reaction/operation paths keep
 * priority. The parsed capability/template data and the runtime are cached
 * statically after the first call; the mass-action parameters are static
 * constants.</p>
 */
public final class VesselSandboxRunner
{
    /** Integration step used by the generic runtime, seconds. */
    public static final double STEP_SECONDS = 0.05;
    /** Upper bound accepted by the debug command (20 steps per second). */
    public static final int MAX_SECONDS = 600;

    private static final String CAPABILITY_RESOURCE = "/data/chemical/capabilities/ions.json";
    private static final String TEMPLATE_RESOURCE = "/data/chemical/templates/sandbox.json";
    private static final int CANDIDATE_LIMIT = 256;

    private static final SpeciesId HYDROGEN_ION = new SpeciesId("hydrogen_ion");
    private static final SpeciesId HYDROXIDE = new SpeciesId("hydroxide");
    private static final SpeciesId WATER = new SpeciesId("water");
    private static final SpeciesId SILVER_ION = new SpeciesId("silver_ion");
    private static final SpeciesId CHLORIDE = new SpeciesId("chloride");
    private static final SpeciesId SILVER_CHLORIDE = new SpeciesId("silver_chloride");

    private static final Map<String, MassActionKinetics.Parameters> PARAMETERS = Map.of(
            "p4_strong_acid_base_water",
            new MassActionKinetics.Parameters(1.0e3, 0.0, 1.0e14,
                    Map.of(HYDROGEN_ION, 1, HYDROXIDE, 1), Map.of(WATER, 1), -55.83),
            "p4_silver_chloride_precipitation",
            new MassActionKinetics.Parameters(1.0e3, 0.0, 1.0e10,
                    Map.of(SILVER_ION, 1, CHLORIDE, 1), Map.of(SILVER_CHLORIDE, 1), -65.50));

    /** Lazily parsed capability/template data; warm after the first call. */
    private static SandboxRuntime runtime;

    private VesselSandboxRunner()
    {
    }

    /**
     * Runs the sandbox on one vessel for {@code seconds} simulated seconds and
     * requests a block-entity sync when contents changed.
     */
    public static Result run(VesselBlockEntity vessel, int seconds)
    {
        if (vessel == null)
            throw new IllegalArgumentException("vessel is required");
        Result result = run(vessel.getContainer(), seconds);
        if (!result.producedGrams().isEmpty() || !result.consumedGrams().isEmpty())
            vessel.requestSync();
        return result;
    }

    /**
     * Runs exactly one sandbox integration step ({@code dt = STEP_SECONDS}).
     * This is the per-tick fallback used by {@code ReactionEngine} when no
     * authored reaction matches; the parsed runtime is reused.
     */
    public static Result stepOnce(IChemicalContainer container)
    {
        return runSteps(container, 1);
    }

    /** Container-only overload; useful for headless verification. */
    public static Result run(IChemicalContainer container, int seconds)
    {
        if (container == null)
            throw new IllegalArgumentException("container is required");
        if (seconds <= 0 || seconds > MAX_SECONDS)
            throw new IllegalArgumentException("seconds must be within 1.." + MAX_SECONDS + ", got " + seconds);
        return runSteps(container, seconds * (int) Math.round(1.0 / STEP_SECONDS));
    }

    /** Shared conversion/enumeration/write-back path for both entry points. */
    private static Result runSteps(IChemicalContainer container, int steps)
    {
        if (container == null)
            throw new IllegalArgumentException("container is required");

        List<String> diagnostics = new ArrayList<>();
        Map<String, Double> molarMassById = new LinkedHashMap<>();
        Map<SpeciesId, Double> initialMoles = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
        {
            String id = entry.getKey();
            double grams = entry.getValue() == null ? 0.0 : entry.getValue();
            if (!(grams > 0.0)) continue;
            Optional<Substance> substance = SubstanceManager.get(id);
            if (substance.isEmpty())
            {
                diagnostics.add("unknown substance '" + id + "' skipped");
                continue;
            }
            double molarMass = substance.get().molarMass();
            if (!(molarMass > 0.0) || !Double.isFinite(molarMass))
            {
                diagnostics.add("invalid molar mass for '" + id + "'");
                continue;
            }
            molarMassById.put(id, molarMass);
            initialMoles.put(new SpeciesId(id), grams / molarMass);
        }
        if (initialMoles.isEmpty())
        {
            diagnostics.add("vessel has no convertible contents");
            return new Result(0, 0.0, Map.of(), Map.of(), diagnostics);
        }
        double volumeL = container.getTotalVolume() / 1000.0;
        if (!(volumeL > 0.0) || !Double.isFinite(volumeL))
        {
            diagnostics.add("vessel has no liquid volume (" + container.getTotalVolume() + " mL)");
            return new Result(0, 0.0, Map.of(), Map.of(), diagnostics);
        }
        double temperatureK = container.getTemperature() + 273.15;
        if (!(temperatureK > 0.0) || !Double.isFinite(temperatureK))
        {
            diagnostics.add("invalid vessel temperature " + container.getTemperature() + " C");
            return new Result(0, 0.0, Map.of(), Map.of(), diagnostics);
        }

        Map<SpeciesId, Double> moles = new LinkedHashMap<>(initialMoles);
        Set<String> uniqueDiagnostics = new LinkedHashSet<>();
        double extentTotal = 0.0;
        int applied = 0;
        for (int step = 0; step < steps; step++)
        {
            SandboxRuntime.SandboxRuntimeResult result;
            try
            {
                result = runtime().step(moles, volumeL, temperatureK, PARAMETERS, STEP_SECONDS);
            }
            catch (RuntimeException e)
            {
                diagnostics.add("step " + step + " failed: " + e.getMessage());
                break;
            }
            moles = new LinkedHashMap<>(result.nextMoles());
            extentTotal += result.extentTotal();
            applied += result.instances().size();
            for (SandboxReactionNetwork.Diagnostic diagnostic : result.diagnostics())
                uniqueDiagnostics.add(diagnostic.code() + ": " + diagnostic.detail());
        }
        diagnostics.addAll(uniqueDiagnostics);
        if (applied == 0)
            diagnostics.add("no sandbox reaction matched the vessel contents");
        else if (Math.abs(extentTotal) < 1e-12)
            diagnostics.add("sandbox reactions matched but the extent stayed zero");

        Map<String, Double> produced = new LinkedHashMap<>();
        Map<String, Double> consumed = new LinkedHashMap<>();
        Set<SpeciesId> changed = new LinkedHashSet<>(initialMoles.keySet());
        changed.addAll(moles.keySet());
        for (SpeciesId species : changed)
        {
            if (molarMassById.containsKey(species.value())) continue;
            Optional<Substance> substance = SubstanceManager.get(species.value());
            if (substance.isEmpty())
            {
                diagnostics.add("cannot resolve molar mass for '" + species.value() + "'");
                continue;
            }
            molarMassById.put(species.value(), substance.get().molarMass());
        }

        for (SpeciesId species : changed)
        {
            double delta = moles.getOrDefault(species, 0.0) - initialMoles.getOrDefault(species, 0.0);
            if (delta >= -1e-12) continue;
            Double molarMass = molarMassById.get(species.value());
            if (molarMass == null) continue;
            double grams = -delta * molarMass;
            if (!(grams > 0.0)) continue;
            double taken = container.extract(species.value(), grams);
            if (taken > 0.0) consumed.put(species.value(), taken);
            if (taken + 1e-9 < grams)
                diagnostics.add("could not extract " + format(grams - taken) + " g of '"
                        + species.value() + "'");
        }
        for (SpeciesId species : changed)
        {
            double delta = moles.getOrDefault(species, 0.0) - initialMoles.getOrDefault(species, 0.0);
            if (delta <= 1e-12) continue;
            Double molarMass = molarMassById.get(species.value());
            if (molarMass == null) continue;
            double grams = delta * molarMass;
            if (!(grams > 0.0)) continue;
            double leftover = container.insert(species.value(), grams);
            double inserted = grams - leftover;
            if (inserted > 0.0) produced.put(species.value(), inserted);
            if (leftover > 1e-9)
                diagnostics.add("container full: " + format(leftover) + " g of '"
                        + species.value() + "' did not fit");
        }
        return new Result(steps, extentTotal, produced, consumed, diagnostics);
    }

    private static synchronized SandboxRuntime runtime()
    {
        if (runtime == null)
        {
            CapabilityCatalog capabilities = CapabilityJsonLoader.parse(readResource(CAPABILITY_RESOURCE));
            List<ReactionTemplate> templates = TemplateJsonLoader.parse(readResource(TEMPLATE_RESOURCE));
            runtime = new SandboxRuntime(capabilities, new TemplateRegistry(templates),
                    new NetworkLimits(CANDIDATE_LIMIT));
        }
        return runtime;
    }

    private static String readResource(String path)
    {
        try (InputStream stream = VesselSandboxRunner.class.getResourceAsStream(path))
        {
            if (stream == null)
                throw new IllegalStateException("missing bundled resource " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled resource " + path, e);
        }
    }

    private static String format(double value)
    {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    /**
     * Net container result of one sandbox run.
     *
     * @param steps         integration steps actually attempted
     * @param extentTotal   signed sum of reaction extents, moles
     * @param producedGrams grams actually inserted per substance id
     * @param consumedGrams grams actually extracted per substance id
     * @param diagnostics   missing data, capacity leftovers and runtime warnings
     */
    public record Result(
            int steps,
            double extentTotal,
            Map<String, Double> producedGrams,
            Map<String, Double> consumedGrams,
            List<String> diagnostics)
    {
        public Result
        {
            if (steps < 0)
                throw new IllegalArgumentException("steps must not be negative");
            if (!Double.isFinite(extentTotal))
                throw new IllegalArgumentException("extentTotal must be finite");
            producedGrams = immutable(producedGrams);
            consumedGrams = immutable(consumedGrams);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }

        private static Map<String, Double> immutable(Map<String, Double> values)
        {
            if (values == null) return Map.of();
            Map<String, Double> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Double> entry : values.entrySet())
            {
                if (entry.getKey() == null || entry.getKey().isBlank())
                    throw new IllegalArgumentException("substance id is required");
                if (entry.getValue() == null || !Double.isFinite(entry.getValue())
                        || entry.getValue() < 0.0)
                    throw new IllegalArgumentException("invalid gram amount for " + entry.getKey());
                if (entry.getValue() > 0.0) copy.put(entry.getKey(), entry.getValue());
            }
            return Collections.unmodifiableMap(copy);
        }
    }
}
