package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.ThermoRegistry;
import com.chemical.container.IChemicalContainer;
import com.chemical.sim.ChemSolver;
import com.chemical.sim.ReactionNetwork;
import com.chemical.sim.ReactionSpec;
import com.chemical.sim.Rk4Solver;
import com.chemical.sim.SimState;
import com.chemical.sim.SimulationInput;
import com.chemical.sim.Species;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Adapter between the Minecraft container and the pure simulation kernel.
 *
 * <p>It assembles <b>all</b> eligible ODE reactions into one dense network and
 * integrates them together, so main and side reactions advance simultaneously
 * and each rate can be mapped back to its reaction id for the panel. The
 * dropping funnel contributes a continuous source term through
 * {@link SimulationInput#setInjection(int, double, double)}; its reservoir is
 * not dripped into the container by the block entity any more.</p>
 *
 * <p>All unit conversions happen here: grams -> mol, mL -> L, °C -> K, and
 * result rates back to mol/tick. The kernel itself has no Minecraft types.</p>
 */
public final class OdeReactionAdapter
{
    /** Integration window per engine tick (10 game ticks = 0.5 s). */
    public static final double DT_SECONDS = 0.5;
    private static final double TICKS_PER_SECOND = 20.0;
    private static final double AMBIENT_K = 293.15;
    private static final double HEAT_LOSS_W_PER_K = 1.5;
    private static final double EXCHANGER_UA_W_PER_K = 200.0;

    private OdeReactionAdapter()
    {
    }

    /** Per-step result for diagnostics / panel. */
    public record OdeResult(double conversion, double dtPerTickK, String primaryId,
                            Map<String, Double> ratesMolPerTick, int rejectedSteps, int minStepHits)
    {
    }

    public static boolean supports(Reaction reaction)
    {
        return reaction.kinetics() != null
                && reaction.kinetics().solver() == Reaction.Solver.ODE
                && !reaction.isMultiStep();
    }

    /**
     * Advances all given ODE reactions by {@link #DT_SECONDS}.
     *
     * @param container   reactor contents
     * @param reactions   eligible ODE reactions (already gated by flags/temperature/conditions)
     * @param primary     the reaction whose conversion drives the progress bar
     * @param heaterPowerW machine/heater power
     * @param coolantTempK coolant inlet temperature
     * @param coolantFlowLps coolant flow
     * @param dosing      dropping-funnel reservoir, may be null
     * @param doseMlPerTick funnel rate
     * @param limitingReference one-element array holding the initial limiting moles (diagnostic)
     */
    public static OdeResult step(IChemicalContainer container, List<Reaction> reactions, Reaction primary,
                                 double heaterPowerW, double coolantTempK, double coolantFlowLps,
                                 IChemicalContainer dosing, double doseMlPerTick,
                                 double[] limitingReference)
    {
        if (reactions.isEmpty() || primary == null) return null;

        Set<String> ids = new LinkedHashSet<>(container.getContents().keySet());
        for (Reaction reaction : reactions)
        {
            for (Reaction.Amount input : reaction.inputs()) ids.add(input.id());
            for (Reaction.Amount output : reaction.outputs()) ids.add(output.id());
        }
        ids.removeIf(id -> SubstanceManager.get(id).isEmpty());
        if (ids.size() < 2) return null;

        List<Species> species = new ArrayList<>(ids.size());
        Map<String, Integer> index = new LinkedHashMap<>();
        for (String id : ids)
        {
            Substance substance = SubstanceManager.getOrFallback(id);
            double cpMass = ThermoRegistry.specificHeat(id, substance.state());
            species.add(new Species(id, substance.molarMass(),
                    Math.max(1e-6, cpMass * substance.molarMass())));
            index.put(id, index.size());
        }

        List<ReactionSpec> specs = new ArrayList<>();
        List<String> specIds = new ArrayList<>();
        for (Reaction reaction : reactions)
        {
            ReactionSpec forward = specOf(reaction, false);
            if (forward != null)
            {
                specs.add(forward);
                specIds.add(reaction.id());
            }
            if (reaction.kinetics().reversible())
            {
                ReactionSpec reverse = specOf(reaction, true);
                if (reverse != null)
                {
                    specs.add(reverse);
                    specIds.add(reaction.id() + "_reverse");
                }
            }
        }
        if (specs.isEmpty()) return null;

        ReactionNetwork network = new ReactionNetwork(species, specs);
        ChemSolver solver = new ChemSolver(network,
                new Rk4Solver(network.speciesCount(), network.reactionCount()));

        SimState state = solver.newState(Math.max(0.001, container.getTotalVolume() / 1000.0));
        for (var entry : index.entrySet())
        {
            Substance substance = SubstanceManager.getOrFallback(entry.getKey());
            double grams = container.getMass(entry.getKey());
            state.setMoles(entry.getValue(), substance.molarMass() > 0 ? grams / substance.molarMass() : 0);
        }
        state.setTemperatureK(container.getTemperature() + 273.15);
        double beforeT = state.temperatureK();

        SimulationInput input = solver.newInput();
        input.setHeaterPowerW(Math.max(0, heaterPowerW));
        input.setAmbientTemperatureK(AMBIENT_K);
        input.setHeatLossWPerK(HEAT_LOSS_W_PER_K);
        input.setCoolantInletTemperatureK(coolantTempK);
        input.setCoolantFlowLPerS(coolantFlowLps);
        input.setHeatExchangerUAWPerK(EXCHANGER_UA_W_PER_K);

        boolean injecting = dosing != null && doseMlPerTick > 0 && !dosing.isEmpty();
        if (injecting)
            fillInjection(input, dosing, doseMlPerTick, container, index);

        // limiting-reactant reference for the primary reaction
        double limiting = Double.POSITIVE_INFINITY;
        int limitingIndex = -1;
        for (Reaction.Amount amount : primary.inputs())
        {
            int i = index.get(amount.id());
            double coefficient = amount.grams() / SubstanceManager.getOrFallback(amount.id()).molarMass();
            if (coefficient <= 0) continue;
            double batches = state.moles(i) / coefficient;
            if (batches < limiting)
            {
                limiting = batches;
                limitingIndex = i;
            }
        }
        if (limitingReference != null && limitingReference[0] <= 0 && Double.isFinite(limiting))
            limitingReference[0] = Math.max(0, limiting);

        solver.step(state, input, DT_SECONDS);
        double afterT = state.temperatureK();

        // write the continuous state back into the game container (purity preserved)
        for (var entry : index.entrySet())
        {
            String id = entry.getKey();
            double purity = container.getPurity(id);
            double current = container.getMass(id);
            if (current > 1e-12) container.extract(id, current);
            double target = state.moles(entry.getValue()) * SubstanceManager.getOrFallback(id).molarMass();
            if (target > 1e-12)
            {
                container.insert(id, target);
                container.setPurity(id, purity);
            }
        }
        container.setTemperature(Math.max(0.0, Math.min(1500.0, state.temperatureK() - 273.15)));
        // output assay: the ODE state does not carry purity, so apply the
        // declared output purity as an upper bound when it is lower
        for (Reaction reaction : reactions)
            for (Reaction.Amount output : reaction.outputs())
                if (output.purity() > 0 && container.getPurity(output.id()) > output.purity())
                    container.setPurity(output.id(), output.purity());

        if (injecting) subtractInjected(dosing, input, index);

        Map<String, Double> rates = new LinkedHashMap<>();
        double[] kernelRates = solver.lastRates();
        double volume = state.volumeL();
        for (int i = 0; i < specIds.size() && i < kernelRates.length; i++)
        {
            // kernel rate is mol/(L s); multiply by V and 0.05 s/tick
            rates.merge(specIds.get(i), kernelRates[i] * volume * 0.05, Double::sum);
        }

        double conversion = 0.0;
        if (limitingReference != null && limitingReference[0] > 0 && limitingIndex >= 0)
        {
            double coefficient = 0;
            for (Reaction.Amount amount : primary.inputs())
            {
                if (index.get(amount.id()) == limitingIndex)
                {
                    coefficient = amount.grams() / SubstanceManager.getOrFallback(amount.id()).molarMass();
                    break;
                }
            }
            if (coefficient > 0)
            {
                double remaining = state.moles(limitingIndex) / coefficient;
                conversion = Math.max(0.0, Math.min(1.0, 1.0 - remaining / limitingReference[0]));
            }
        }

        Rk4Solver rk = (Rk4Solver) solver.solver();
        return new OdeResult(conversion, (afterT - beforeT) * (1.0 / DT_SECONDS) * 0.05,
                primary.id(), rates, rk.rejectedSteps(), rk.minStepHits());
    }

    /** Builds a ReactionSpec from the JSON reaction, optionally the reversed elementary step. */
    private static ReactionSpec specOf(Reaction reaction, boolean reverse)
    {
        Reaction.Kinetics kinetics = reaction.kinetics();
        Map<String, Double> reactants = new LinkedHashMap<>();
        Map<String, Double> products = new LinkedHashMap<>();
        for (Reaction.Amount input : reaction.inputs())
            reactants.merge(input.id(),
                    input.grams() / SubstanceManager.getOrFallback(input.id()).molarMass(), Double::sum);
        for (Reaction.Amount output : reaction.outputs())
            products.merge(output.id(),
                    output.grams() / SubstanceManager.getOrFallback(output.id()).molarMass(), Double::sum);
        if (reactants.isEmpty() || products.isEmpty()) return null;

        double eaJ = kinetics.eaKj() * 1000.0;
        double pre = kinetics.k0() * Math.exp(eaJ / (8.314462618 * 298.15));
        double enthalpy = reaction.enthalpyKj() * 1000.0;
        Map<String, Double> orders = new LinkedHashMap<>();
        if (!kinetics.orders().isEmpty())
            for (var entry : kinetics.orders().entrySet()) orders.put(entry.getKey(), (double) entry.getValue());
        else
            orders.putAll(reverse ? products : reactants);

        if (reverse)
        {
            double keq = kinetics.keq() > 0 ? kinetics.keq() : 1e-6;
            pre = pre / keq;
            eaJ = eaJ - enthalpy;
            enthalpy = -enthalpy;
            Map<String, Double> swap = reactants;
            reactants = products;
            products = swap;
        }
        String id = reaction.id() + (reverse ? "_reverse" : "");
        return new ReactionSpec(id, reactants, products, orders, pre, eaJ, enthalpy);
    }

    /** Fills the kernel source terms from the funnel reservoir and its rate. */
    private static void fillInjection(SimulationInput input, IChemicalContainer dosing, double doseMlPerTick,
                                      IChemicalContainer container, Map<String, Integer> index)
    {
        double totalVolume = Math.max(1e-6, dosing.getTotalVolume());
        double litreRate = doseMlPerTick * TICKS_PER_SECOND / 1000.0; // L/s of mixture
        double temperatureK = dosing.getTemperature() + 273.15;
        for (var entry : dosing.getContents().entrySet())
        {
            String id = entry.getKey();
            Integer speciesIndex = index.get(id);
            if (speciesIndex == null) continue;
            Substance substance = SubstanceManager.getOrFallback(id);
            double density = substance.density() > 0 ? substance.density() : 1.0;
            double volumeFraction = (entry.getValue() / density) / totalVolume;
            double volumeRateLps = litreRate * volumeFraction;
            double molPerSecond = volumeRateLps * density / substance.molarMass();
            double cap = entry.getValue() / substance.molarMass() / DT_SECONDS;
            input.setInjection(speciesIndex, Math.max(0, Math.min(molPerSecond, cap)), temperatureK);
        }
    }

    /** Removes the actually injected moles from the funnel reservoir (mass conserving). */
    private static void subtractInjected(IChemicalContainer dosing, SimulationInput input,
                                         Map<String, Integer> index)
    {
        for (var entry : index.entrySet())
        {
            int speciesIndex = entry.getValue();
            double injected = input.injectionMolPerS()[speciesIndex] * DT_SECONDS;
            if (injected <= 1e-12) continue;
            Substance substance = SubstanceManager.getOrFallback(entry.getKey());
            double grams = Math.min(dosing.getMass(entry.getKey()), injected * substance.molarMass());
            if (grams > 0) dosing.extract(entry.getKey(), grams);
        }
    }
}
