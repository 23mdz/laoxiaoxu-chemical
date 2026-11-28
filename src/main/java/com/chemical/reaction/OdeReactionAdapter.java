package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.ThermoRegistry;
import com.chemical.container.IChemicalContainer;
import com.chemical.sim.BoundaryConditions;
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
 * It converts grams to moles, builds a {@link ReactionNetwork} for the reaction
 * and runs RK4; nothing here is part of {@code com.chemical.sim}, which never
 * imports Minecraft.
 *
 * <p>The adapter is called once per engine tick (every 10 game ticks) and
 * integrates 0.5 s of chemistry, so the reaction evolves continuously instead
 * of consuming "one batch".</p>
 */
public final class OdeReactionAdapter
{
    /** Integration window per engine tick, in seconds (10 game ticks). */
    public static final double DT_SECONDS = 0.5;
    private static final double AMBIENT_K = 293.15;
    private static final double HEAT_LOSS_W_PER_K = 1.5;
    private static final double EXCHANGER_UA_W_PER_K = 200.0;

    private OdeReactionAdapter()
    {
    }

    public static boolean supports(Reaction reaction)
    {
        return reaction.kinetics() != null
                && reaction.kinetics().solver() == Reaction.Solver.ODE
                && !reaction.isMultiStep();
    }

    /**
     * Evolves the container for {@link #DT_SECONDS}.
     *
     * @return the fraction (0..1) of the limiting reactant that has been
     *         consumed over the whole reaction, or -1 when nothing reacted
     */
    public static double step(IChemicalContainer container, Reaction reaction,
                              double heaterPowerW, double coolantTemperatureK,
                              double coolantFlowLPerS, double[] limitingInitialMoles)
    {
        Set<String> ids = new LinkedHashSet<>(container.getContents().keySet());
        for (Reaction.Amount input : reaction.inputs()) ids.add(input.id());
        for (Reaction.Amount output : reaction.outputs()) ids.add(output.id());
        ids.removeIf(id -> SubstanceManager.get(id).isEmpty());
        if (ids.size() < 2) return -1;

        List<Species> species = new ArrayList<>(ids.size());
        Map<String, Integer> index = new LinkedHashMap<>();
        for (String id : ids)
        {
            Substance substance = SubstanceManager.getOrFallback(id);
            double cpMass = ThermoRegistry.specificHeat(id, substance.state()); // J/(g K)
            species.add(new Species(id, substance.molarMass(), Math.max(1e-6, cpMass * substance.molarMass())));
            index.put(id, index.size());
        }

        Map<String, Double> reactants = new LinkedHashMap<>();
        for (Reaction.Amount input : reaction.inputs())
            reactants.merge(input.id(), input.grams() / SubstanceManager.getOrFallback(input.id()).molarMass(), Double::sum);
        Map<String, Double> products = new LinkedHashMap<>();
        for (Reaction.Amount output : reaction.outputs())
            products.merge(output.id(), output.grams() / SubstanceManager.getOrFallback(output.id()).molarMass(), Double::sum);
        if (reactants.isEmpty() || products.isEmpty()) return -1;

        Reaction.Kinetics kinetics = reaction.kinetics();
        double eaJ = kinetics.eaKj() * 1000.0;
        double preExponential = kinetics.k0() * Math.exp(eaJ / (8.314462618 * 298.15));
        Map<String, Double> orders = new LinkedHashMap<>();
        if (!kinetics.orders().isEmpty())
            for (var entry : kinetics.orders().entrySet()) orders.put(entry.getKey(), doubleValue(entry.getValue()));
        else
            orders.putAll(reactants);

        ReactionSpec spec = new ReactionSpec(reaction.id(), reactants, products, orders,
                preExponential, eaJ, reaction.enthalpyKj() * 1000.0);
        ReactionNetwork network = new ReactionNetwork(species, List.of(spec));
        ChemSolver solver = new ChemSolver(network,
                new Rk4Solver(network.speciesCount(), 1, 0.02, 500));

        SimState state = solver.newState(Math.max(0.001, container.getTotalVolume() / 1000.0));
        for (var entry : index.entrySet())
        {
            Substance substance = SubstanceManager.getOrFallback(entry.getKey());
            double grams = container.getMass(entry.getKey());
            state.setMoles(entry.getValue(), substance.molarMass() > 0 ? grams / substance.molarMass() : 0);
        }
        state.setTemperatureK(container.getTemperature() + 273.15);

        SimulationInput input = solver.newInput();
        input.setHeaterPowerW(Math.max(0, heaterPowerW));
        input.setAmbientTemperatureK(AMBIENT_K);
        input.setHeatLossWPerK(HEAT_LOSS_W_PER_K);
        input.setCoolantInletTemperatureK(coolantTemperatureK);
        input.setCoolantFlowLPerS(coolantFlowLPerS);
        input.setHeatExchangerUAWPerK(EXCHANGER_UA_W_PER_K);

        // limiting reactant reference for the conversion diagnostic
        double limiting = Double.MAX_VALUE;
        int limitingIndex = -1;
        for (var entry : reactants.entrySet())
        {
            int i = index.get(entry.getKey());
            double batches = state.moles(i) / entry.getValue();
            if (batches < limiting)
            {
                limiting = batches;
                limitingIndex = i;
            }
        }
        if (limitingInitialMoles != null && limitingInitialMoles[0] <= 0 && limitingIndex >= 0)
            limitingInitialMoles[0] = Math.max(0, limiting);

        solver.step(state, input, DT_SECONDS);

        for (var entry : index.entrySet())
        {
            int i = entry.getValue();
            String id = entry.getKey();
            Substance substance = SubstanceManager.getOrFallback(id);
            double purity = container.getPurity(id);
            double current = container.getMass(id);
            if (current > 1e-12) container.extract(id, current);
            double target = state.moles(i) * substance.molarMass();
            if (target > 1e-12)
            {
                container.insert(id, target);
                container.setPurity(id, purity);
            }
        }
        container.setTemperature(Math.max(0.0, Math.min(1500.0, state.temperatureK() - 273.15)));

        if (limitingInitialMoles == null || limitingInitialMoles[0] <= 0) return -1;
        double remaining = limitingIndex >= 0 ? state.moles(limitingIndex) / reactants.get(species.get(limitingIndex).id()) : 0;
        return Math.max(0.0, Math.min(1.0, 1.0 - remaining / limitingInitialMoles[0]));
    }

    private static double doubleValue(int value)
    {
        return value;
    }

    /** Convenience for tests / adapters that already have a network. */
    public static BoundaryConditions idleBoundary()
    {
        return BoundaryConditions.idle(AMBIENT_K);
    }
}
