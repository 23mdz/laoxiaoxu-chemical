package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * End-to-end sandbox executor: one call enumerates candidate reactions from
 * the current inventory, then advances the mixture with
 * {@link MassActionKinetics}.
 *
 * <p>Discovery and kinetics stay separate on purpose. The
 * {@link SandboxReactionNetwork} decides <em>which</em> capability-compatible
 * reactions are possible without any rate data; this runtime attaches the
 * authored {@link MassActionKinetics.Parameters} per template id and applies
 * one integration step. A matched template without parameters is skipped and
 * reported as {@link SandboxReactionNetwork.DiagnosticCode#MISSING_THERMO}:
 * ignoring it silently would make the inventory look unreactive for a reason
 * nobody can see.</p>
 *
 * <p>The runtime is stateless between calls: every call re-enumerates from the
 * moles handed in, so an external loop controls time and can change the
 * inventory between steps. Pressure is fixed to
 * {@link TemplateContext#STANDARD_PRESSURE_PA} because the generic templates do
 * not use it yet.</p>
 */
public final class SandboxRuntime
{
    private final CapabilityCatalog capabilities;
    private final TemplateRegistry templates;
    private final NetworkLimits limits;
    private final SandboxReactionNetwork network;

    /**
     * @param capabilities authored capability catalog used for slot matching
     * @param templates    templates available to the network
     * @param limits       candidate bound for every enumeration pass
     */
    public SandboxRuntime(CapabilityCatalog capabilities, TemplateRegistry templates, NetworkLimits limits)
    {
        if (capabilities == null)
            throw new IllegalArgumentException("capability catalog is required");
        if (templates == null)
            throw new IllegalArgumentException("template registry is required");
        if (limits == null)
            throw new IllegalArgumentException("network limits are required");
        this.capabilities = capabilities;
        this.templates = templates;
        this.limits = limits;
        this.network = new SandboxReactionNetwork(templates);
    }

    /**
     * Enumerates and executes one integration step.
     *
     * @param moles              current species amounts, moles
     * @param volumeL            mixture volume, litres
     * @param temperatureK       mixture temperature, kelvin
     * @param kineticsByTemplate mass-action parameters keyed by template id;
     *                           a missing key is reported as MISSING_THERMO
     * @param dtSeconds          integration step, seconds
     * @return next moles plus the instances that were actually integrated
     */
    public SandboxRuntimeResult step(Map<SpeciesId, Double> moles, double volumeL, double temperatureK,
                                     Map<String, MassActionKinetics.Parameters> kineticsByTemplate,
                                     double dtSeconds)
    {
        if (moles == null)
            throw new IllegalArgumentException("moles are required");
        if (kineticsByTemplate == null)
            throw new IllegalArgumentException("kinetics parameters map is required");
        if (!(volumeL > 0.0) || !Double.isFinite(volumeL))
            throw new IllegalArgumentException("volumeL must be finite and > 0, got " + volumeL);
        if (!(temperatureK > 0.0) || !Double.isFinite(temperatureK))
            throw new IllegalArgumentException("temperatureK must be finite and > 0, got " + temperatureK);
        if (!(dtSeconds > 0.0) || !Double.isFinite(dtSeconds))
            throw new IllegalArgumentException("dtSeconds must be finite and > 0, got " + dtSeconds);

        InventorySnapshot inventory = InventorySnapshot.of(moles);
        TemplateContext context = new TemplateContext(inventory, capabilities, limits,
                temperatureK, TemplateContext.STANDARD_PRESSURE_PA);
        SandboxReactionNetwork.Result enumerated = network.enumerate(context);

        List<SandboxReactionNetwork.Diagnostic> diagnostics = new ArrayList<>(enumerated.diagnostics());
        List<ReactionInstance> applied = new ArrayList<>();
        Map<SpeciesId, Double> current = new LinkedHashMap<>();
        for (SpeciesId species : inventory.species())
            current.put(species, inventory.amount(species));

        double extentTotal = 0.0;
        for (ReactionInstance instance : enumerated.instances())
        {
            MassActionKinetics.Parameters parameters = kineticsByTemplate.get(instance.templateId());
            if (parameters == null)
            {
                diagnostics.add(new SandboxReactionNetwork.Diagnostic(
                        SandboxReactionNetwork.DiagnosticCode.MISSING_THERMO,
                        "no mass-action parameters for template '" + instance.templateId() + "'"));
                continue;
            }
            SandboxState state = new SandboxState(current, volumeL, temperatureK);
            SandboxReactionResult result = MassActionKinetics.step(instance, state, parameters, dtSeconds);
            current = new LinkedHashMap<>(result.nextState().moles());
            applied.add(instance);
            extentTotal += result.extentMol();
        }

        return new SandboxRuntimeResult(current, applied, diagnostics, extentTotal);
    }

    /**
     * Result of one runtime step.
     *
     * @param nextMoles    species amounts after the step, sorted by species id
     * @param instances    candidates that were actually integrated (a matched
     *                     but unparameterised template is not listed here)
     * @param diagnostics  network diagnostics plus MISSING_THERMO for templates
     *                     that were skipped for lack of parameters
     * @param extentTotal  signed sum of reaction extents, moles
     */
    public record SandboxRuntimeResult(
            Map<SpeciesId, Double> nextMoles,
            List<ReactionInstance> instances,
            List<SandboxReactionNetwork.Diagnostic> diagnostics,
            double extentTotal)
    {
        public SandboxRuntimeResult
        {
            if (nextMoles == null)
                throw new IllegalArgumentException("next moles are required");
            Map<SpeciesId, Double> sorted = new TreeMap<>(Comparator.comparing(SpeciesId::value));
            for (Map.Entry<SpeciesId, Double> entry : nextMoles.entrySet())
            {
                SpeciesId species = entry.getKey();
                if (species == null)
                    throw new IllegalArgumentException("next moles species id is required");
                Double amount = entry.getValue();
                if (amount == null || !Double.isFinite(amount) || amount < 0.0)
                    throw new IllegalArgumentException("invalid next amount for " + species + ": " + amount);
                if (amount > 0.0) sorted.put(species, amount);
            }
            nextMoles = Collections.unmodifiableMap(sorted);
            instances = instances == null ? List.of() : List.copyOf(instances);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
            if (!Double.isFinite(extentTotal))
                throw new IllegalArgumentException("extentTotal must be finite, got " + extentTotal);
        }
    }
}
