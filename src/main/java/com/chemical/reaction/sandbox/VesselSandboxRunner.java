package com.chemical.reaction.sandbox;

import com.chemical.api.Substance;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.sandbox.CapabilityJsonLoader;
import com.chemical.container.IChemicalContainer;
import com.chemical.content.ContentPackRuntime;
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
 * products are inserted so freed capacity can be reused. Before a simulated
 * step may be written back, a capacity guard checks that the net volume after
 * replacing the consumed amounts with the products still fits and that every
 * consumed amount is still present; a step that does not fit is not applied at
 * all, so a full vessel can never consume reactants and lose the products
 * (the reason is reported as a diagnostic).</p>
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
    /** Diagnostic returned instead of a step while the official sandbox filter is installed. */
    private static final String FILTERED_DIAGNOSTIC =
            "sandbox unavailable: official sandbox content is filtered (official content disabled)";

    private static final String CAPABILITY_RESOURCE = "/data/chemical/capabilities/ions.json";
    private static final String TEMPLATE_RESOURCE = "/data/chemical/templates/sandbox.json";
    private static final int CANDIDATE_LIMIT = 256;

    private static final SpeciesId HYDROGEN_ION = new SpeciesId("hydrogen_ion");
    private static final SpeciesId HYDROXIDE = new SpeciesId("hydroxide");
    private static final SpeciesId WATER = new SpeciesId("water");
    private static final SpeciesId SILVER_ION = new SpeciesId("silver_ion");
    private static final SpeciesId CHLORIDE = new SpeciesId("chloride");
    private static final SpeciesId SODIUM_CHLORIDE = new SpeciesId("sodium_chloride");
    private static final SpeciesId SODIUM_HYPOCHLORITE = new SpeciesId("sodium_hypochlorite");
    private static final SpeciesId CHLORINE = new SpeciesId("chlorine");
    private static final SpeciesId SILVER_CHLORIDE = new SpeciesId("silver_chloride");
    private static final SpeciesId IRON3 = new SpeciesId("iron3");
    private static final SpeciesId IRON2 = new SpeciesId("iron2");
    private static final SpeciesId IODIDE = new SpeciesId("iodide");
    private static final SpeciesId IODINE = new SpeciesId("iodine");
    private static final SpeciesId CALCIUM_CARBONATE = new SpeciesId("calcium_carbonate");
    private static final SpeciesId CALCIUM_OXIDE = new SpeciesId("calcium_oxide");
    private static final SpeciesId CALCIUM_CHLORIDE = new SpeciesId("calcium_chloride");
    private static final SpeciesId CARBON_DIOXIDE = new SpeciesId("carbon_dioxide");
    private static final SpeciesId SODIUM_HYDROXIDE = new SpeciesId("sodium_hydroxide");
    private static final SpeciesId SODIUM_CARBONATE = new SpeciesId("sodium_carbonate");
    private static final SpeciesId METHANE = new SpeciesId("methane");
    private static final SpeciesId OXYGEN = new SpeciesId("oxygen");
    private static final SpeciesId ZINC = new SpeciesId("zinc");
    private static final SpeciesId ZINC2 = new SpeciesId("zinc2");
    private static final SpeciesId COPPER2 = new SpeciesId("copper2");
    private static final SpeciesId COPPER = new SpeciesId("copper");
    private static final SpeciesId HYDROGEN = new SpeciesId("hydrogen");
    private static final SpeciesId HYDROCHLORIC_ACID = new SpeciesId("hydrochloric_acid");
    private static final SpeciesId CARBONIC_ACID = new SpeciesId("carbonic_acid");
    private static final SpeciesId VEGETABLE_OIL = new SpeciesId("vegetable_oil");
    private static final SpeciesId SODIUM_OLEATE = new SpeciesId("sodium_oleate");
    private static final SpeciesId GLYCERIN = new SpeciesId("glycerin");
    private static final SpeciesId CALCIUM_HYDROXIDE = new SpeciesId("calcium_hydroxide");
    private static final SpeciesId SULFUR = new SpeciesId("sulfur");
    private static final SpeciesId SULFUR_DIOXIDE = new SpeciesId("sulfur_dioxide");
    private static final SpeciesId SULFUR_TRIOXIDE = new SpeciesId("sulfur_trioxide");
    private static final SpeciesId SULFURIC_ACID = new SpeciesId("sulfuric_acid");

    /**
     * Rate parameters for every template in {@code sandbox.json}; the forward
     * and reverse orders follow the template stoichiometry (the 0.5 O2 product
     * of water electrolysis is published with an integral order of 1 because
     * Parameters stores int orders). Enthalpy stays 0.0 for the seed families
     * that carry no reaction-heat data, so the heat-power display reports zero
     * rather than an invented value.
     */
    private static final Map<String, MassActionKinetics.Parameters> PARAMETERS = Map.ofEntries(
            Map.entry("p4_strong_acid_base_water",
                    new MassActionKinetics.Parameters(1.0e3, 0.0, 1.0e14,
                            Map.of(HYDROGEN_ION, 1, HYDROXIDE, 1), Map.of(WATER, 1), -55.83)),
            Map.entry("p4_silver_chloride_precipitation",
                    new MassActionKinetics.Parameters(1.0e3, 0.0, 1.0e10,
                            Map.of(SILVER_ION, 1, CHLORIDE, 1), Map.of(SILVER_CHLORIDE, 1), -65.50)),
            Map.entry("p4_fe3_iodide_redox",
                    new MassActionKinetics.Parameters(1.0e2, 0.0, 1.0e8,
                            Map.of(IRON3, 2, IODIDE, 2), Map.of(IRON2, 2, IODINE, 1), 0.0)),
            Map.entry("p4_limestone_calcination",
                    new MassActionKinetics.Parameters(1.0e-2, 0.0, 1.0e3,
                            Map.of(CALCIUM_CARBONATE, 1),
                            Map.of(CALCIUM_OXIDE, 1, CARBON_DIOXIDE, 1), 0.0)),
            Map.entry("p4_co2_absorption",
                    new MassActionKinetics.Parameters(1.0e1, 0.0, 1.0e6,
                            Map.of(CARBON_DIOXIDE, 1, SODIUM_HYDROXIDE, 2),
                            Map.of(SODIUM_CARBONATE, 1, WATER, 1), 0.0)),
            Map.entry("p4_methane_combustion",
                    new MassActionKinetics.Parameters(1.0e2, 0.0, 1.0e20,
                            Map.of(METHANE, 1, OXYGEN, 2),
                            Map.of(CARBON_DIOXIDE, 1, WATER, 2), 0.0)),
            Map.entry("p4_zinc_copper_displacement",
                    new MassActionKinetics.Parameters(1.0e2, 0.0, 1.0e20,
                            Map.of(ZINC, 1, COPPER2, 1), Map.of(ZINC2, 1, COPPER, 1), 0.0)),
            Map.entry("p4_water_electrolysis",
                    new MassActionKinetics.Parameters(1.0e-3, 0.0, 1.0e-6,
                            Map.of(WATER, 1), Map.of(HYDROGEN, 1, OXYGEN, 1), 0.0)),
            Map.entry("p4_acid_carbonate_gas_evolution",
                    new MassActionKinetics.Parameters(1.0e2, 0.0, 1.0e8,
                            Map.of(HYDROCHLORIC_ACID, 2, CALCIUM_CARBONATE, 1),
                            Map.of(CALCIUM_CHLORIDE, 1, CARBON_DIOXIDE, 1, WATER, 1), 0.0)),
            Map.entry("p4_co2_hydration",
                    new MassActionKinetics.Parameters(1.0e-2, 0.0, 0.03,
                            Map.of(CARBON_DIOXIDE, 1, WATER, 1),
                            Map.of(CARBONIC_ACID, 1), 0.0)),
            Map.entry("p4_agcl_dissolution",
                    new MassActionKinetics.Parameters(1.0e-3, 0.0, 1.0e-10,
                            Map.of(SILVER_CHLORIDE, 1),
                            Map.of(SILVER_ION, 1, CHLORIDE, 1), 0.0)),
            Map.entry("p4_fat_saponification",
                    new MassActionKinetics.Parameters(1.0e-2, 0.0, 1.0e6,
                            Map.of(VEGETABLE_OIL, 1, SODIUM_HYDROXIDE, 3),
                            Map.of(SODIUM_OLEATE, 1, GLYCERIN, 1), -40.0)),
            Map.entry("p4_brine_electrolysis",
                    new MassActionKinetics.Parameters(1.0e-3, 0.0, 1.0e6,
                            Map.of(SODIUM_CHLORIDE, 2, WATER, 2),
                            Map.of(CHLORINE, 1, HYDROGEN, 1, SODIUM_HYDROXIDE, 2), 0.0)),
            Map.entry("p4_hcl_synthesis",
                    new MassActionKinetics.Parameters(1.0e-2, 0.0, 1.0e8,
                            Map.of(CHLORINE, 1, HYDROGEN, 1),
                            Map.of(HYDROCHLORIC_ACID, 2), 0.0)),
            Map.entry("p4_bleach_formation",
                    new MassActionKinetics.Parameters(1.0e-2, 0.0, 1.0e8,
                            Map.of(CHLORINE, 1, SODIUM_HYDROXIDE, 2),
                            Map.of(SODIUM_CHLORIDE, 1, SODIUM_HYPOCHLORITE, 1, WATER, 1), 0.0)),
            Map.entry("p4_lime_slaking",
                    new MassActionKinetics.Parameters(1.0e2, 0.0, 1.0e8,
                            Map.of(CALCIUM_OXIDE, 1, WATER, 1),
                            Map.of(CALCIUM_HYDROXIDE, 1), 0.0)),
            Map.entry("p4_lime_carbonation",
                    new MassActionKinetics.Parameters(1.0e1, 0.0, 1.0e6,
                            Map.of(CALCIUM_HYDROXIDE, 1, CARBON_DIOXIDE, 1),
                            Map.of(CALCIUM_CARBONATE, 1, WATER, 1), 0.0)),
            Map.entry("p4_sulfur_combustion",
                    new MassActionKinetics.Parameters(1.0e2, 0.0, 1.0e20,
                            Map.of(SULFUR, 1, OXYGEN, 1),
                            Map.of(SULFUR_DIOXIDE, 1), 0.0)),
            Map.entry("p4_so2_oxidation",
                    new MassActionKinetics.Parameters(1.0e2, 0.0, 1.0e6,
                            Map.of(SULFUR_DIOXIDE, 2, OXYGEN, 1),
                            Map.of(SULFUR_TRIOXIDE, 2), 0.0)),
            Map.entry("p4_so3_hydration",
                    new MassActionKinetics.Parameters(1.0e2, 0.0, 1.0e14,
                            Map.of(SULFUR_TRIOXIDE, 1, WATER, 1),
                            Map.of(SULFURIC_ACID, 1), 0.0)));

    /** Lazily parsed capability/template data; warm after the first call. */
    private static SandboxRuntime runtime;
    /** Content-pack runtime revision the cached {@link #runtime} was built for. */
    private static long runtimeGeneration = -1L;
    /** Bundled templates, parsed once; content-pack templates are layered on top. */
    private static List<ReactionTemplate> bundledTemplates;
    /**
     * P3b-3/P3b-5a active-view filter: true hides the bundled official sandbox
     * capability/template data and disables every run entry point. Installed
     * from the administrative control plane ({@code disabled_packs:
     * ["chemical_official"]}) through {@code ReactionActiveFilter}, or from the
     * internal test seam; false by default.
     */
    private static volatile boolean officialFilterEnabledForTests;

    private VesselSandboxRunner()
    {
    }

    /**
     * Installs or clears the official sandbox active filter. When enabled the
     * runner exposes no templates and every {@link #run} / {@link #stepOnce}
     * call returns an unchanged result with a {@code filtered} diagnostic; the
     * cached runtime is dropped so nothing pre-built from the bundled
     * capability/template resources survives. {@code false} restores the
     * default behaviour.
     */
    public static synchronized void setOfficialFilterEnabledForTests(boolean enabled)
    {
        officialFilterEnabledForTests = enabled;
        if (enabled)
        {
            runtime = null;
            runtimeGeneration = -1L;
        }
    }

    /** True when the official sandbox filter is installed (control plane or test seam). */
    public static boolean isOfficialFilterEnabledForTests()
    {
        return officialFilterEnabledForTests;
    }

    /**
     * False while the internal official filter is installed. The per-tick
     * {@code ReactionEngine} fallback checks this explicitly in addition to
     * the entry-point guards here, so the fallback cannot bypass the filter.
     */
    public static boolean isAvailable()
    {
        return !officialFilterEnabledForTests;
    }

    /**
     * Effective sandbox templates used by the runner: the bundled templates
     * with the applied content-pack templates overlaid by id (a pack template
     * with a bundled id replaces it, a new id is appended in pack application
     * order). This is the enumeration a command/diagnostic/test can audit.
     */
    public static synchronized List<ReactionTemplate> templates()
    {
        if (officialFilterEnabledForTests) return List.of();
        return List.copyOf(effectiveTemplates().values());
    }

    /** One effective template by id (bundled or content pack); empty when unknown. */
    public static synchronized Optional<ReactionTemplate> findTemplate(String templateId)
    {
        if (officialFilterEnabledForTests) return Optional.empty();
        if (templateId == null || templateId.isBlank()) return Optional.empty();
        return Optional.ofNullable(effectiveTemplates().get(templateId));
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
        if (officialFilterEnabledForTests)
            return new Result(0, 0.0, Map.of(), Map.of(), List.of(FILTERED_DIAGNOSTIC));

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
        boolean capacityBlocked = false;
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
            Map<SpeciesId, Double> candidate = result.nextMoles();
            String rejection = capacityRejection(container, initialMoles, candidate,
                    molarMassById, container.getCapacity());
            if (rejection != null)
            {
                diagnostics.add("step " + step + " not applied: " + rejection
                        + "; vessel contents left unchanged");
                capacityBlocked = true;
                break;
            }
            moles = new LinkedHashMap<>(candidate);
            extentTotal += result.extentTotal();
            applied += result.instances().size();
            for (SandboxReactionNetwork.Diagnostic diagnostic : result.diagnostics())
                uniqueDiagnostics.add(diagnostic.code() + ": " + diagnostic.detail());
        }
        if (capacityBlocked)
        {
            // the run is atomic: a later step that does not fit cancels every
            // simulated change instead of writing a partial reaction batch
            moles = new LinkedHashMap<>(initialMoles);
            extentTotal = 0.0;
            applied = 0;
        }
        diagnostics.addAll(uniqueDiagnostics);
        if (!capacityBlocked && applied == 0)
            diagnostics.add("no sandbox reaction matched the vessel contents");
        else if (!capacityBlocked && Math.abs(extentTotal) < 1e-12)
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

    /**
     * Pre-flight check for one simulated step. The projected volume replaces the
     * consumed grams with the produced grams using the same substance volume
     * model as the container; a step whose net volume does not fit, or whose
     * consumed amount is no longer present, is rejected before anything is
     * extracted, so the write-back can never be partial.
     *
     * @return a diagnostic reason when the step must not be applied, or
     *         {@code null} when it fits
     */
    private static String capacityRejection(IChemicalContainer container,
                                            Map<SpeciesId, Double> initialMoles,
                                            Map<SpeciesId, Double> candidateMoles,
                                            Map<String, Double> molarMassById,
                                            double capacityMl)
    {
        double projectedVolume = container.getTotalVolume();
        double tolerance = 1.0e-6 * Math.max(1.0, capacityMl);
        Set<SpeciesId> species = new LinkedHashSet<>(initialMoles.keySet());
        species.addAll(candidateMoles.keySet());
        for (SpeciesId id : species)
        {
            double delta = candidateMoles.getOrDefault(id, 0.0)
                    - initialMoles.getOrDefault(id, 0.0);
            if (Math.abs(delta) <= 1.0e-12) continue;
            Optional<Substance> substance = SubstanceManager.get(id.value());
            if (substance.isEmpty())
                return "cannot resolve substance '" + id.value() + "' for the capacity check";
            double molarMass = substance.get().molarMass();
            if (!(molarMass > 0.0) || !Double.isFinite(molarMass))
                return "invalid molar mass for '" + id.value() + "'";
            molarMassById.putIfAbsent(id.value(), molarMass);
            double grams = Math.abs(delta) * molarMass;
            if (delta > 0.0)
            {
                projectedVolume += substance.get().volumeOf(grams);
            }
            else
            {
                double available = container.getMass(id.value());
                if (available + tolerance < grams)
                    return "needs " + format(grams) + " g of '" + id.value()
                            + "' but only " + format(available) + " g is present";
                projectedVolume -= substance.get().volumeOf(grams);
            }
        }
        if (projectedVolume > capacityMl + tolerance)
            return "products would need " + format(projectedVolume)
                    + " mL but the capacity is " + (int) capacityMl + " mL (current "
                    + format(container.getTotalVolume()) + " mL)";
        return null;
    }

    private static synchronized SandboxRuntime runtime()
    {
        if (officialFilterEnabledForTests)
            throw new IllegalStateException("sandbox is unavailable while official content is filtered");
        long generation = ContentPackRuntime.generation();
        if (runtime == null || runtimeGeneration != generation)
        {
            CapabilityCatalog capabilities = CapabilityJsonLoader.parse(readResource(CAPABILITY_RESOURCE));
            runtime = new SandboxRuntime(capabilities,
                    new TemplateRegistry(effectiveTemplates().values()),
                    new NetworkLimits(CANDIDATE_LIMIT));
            runtimeGeneration = generation;
        }
        return runtime;
    }

    /**
     * Bundled templates overlaid with the applied content-pack templates by id.
     * A pack id that exists in the bundled data replaces it in place (the
     * insertion-ordered map keeps the bundled position); a new pack id is
     * appended behind the bundled templates.
     */
    private static Map<String, ReactionTemplate> effectiveTemplates()
    {
        if (officialFilterEnabledForTests) return Map.of();
        Map<String, ReactionTemplate> merged = new LinkedHashMap<>();
        for (ReactionTemplate template : bundledTemplates()) merged.put(template.id(), template);
        for (ReactionTemplate template : ContentPackRuntime.sandboxTemplates().values())
            merged.put(template.id(), template);
        return merged;
    }

    private static synchronized List<ReactionTemplate> bundledTemplates()
    {
        if (bundledTemplates == null)
            bundledTemplates = List.copyOf(TemplateJsonLoader.parse(readResource(TEMPLATE_RESOURCE)));
        return bundledTemplates;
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
