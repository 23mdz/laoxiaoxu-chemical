package com.chemical.neoforge;

import com.chemical.sim.ChemSolver;
import com.chemical.sim.RateModel;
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
 * V20 P3: real ODE reactor for the NeoForge port. It compiles the migrated
 * {@code esterification} reaction definition into a {@link ReactionNetwork}
 * (forward step plus the reverse step implied by the data's {@code keq}) and
 * advances a {@link SimState} with the ported {@link Rk4Solver}.
 *
 * <p>Mapping follows the 1.20.1 {@code OdeReactionAdapter}: gram amounts are
 * converted to moles with the migrated molar masses, the data rate constant is
 * anchored at 298.15 K so {@code A = k0 * exp(Ea / (R * 298.15))}, orders come
 * from {@code kinetics.orders} (falling back to the stoichiometric
 * coefficients), and the reverse pre-factor is derived from {@code keq} and the
 * reaction enthalpy. The catalyst entry in the data is not loaded into this
 * minimal 4-species network; see the P3 report's limitations list.</p>
 */
public final class NeoReactorEngine
{
    public static final String REACTION_ID = "esterification";
    public static final double VOLUME_L = 1.0;
    public static final double REFERENCE_TEMPERATURE_K = 298.15;

    public static final String ETHANOL = "ethanol";
    public static final String ACETIC_ACID = "acetic_acid";
    public static final String ETHYL_ACETATE = "ethyl_acetate";
    public static final String WATER = "water";
    public static final List<String> SPECIES_IDS =
            List.of(ETHANOL, ACETIC_ACID, ETHYL_ACETATE, WATER);

    private final ReactionNetwork network;
    private final ChemSolver solver;
    private final SimState state;
    private final SimulationInput input;
    private final List<String> reactionSpecIds;
    private final Map<String, Double> feedPerBatch;
    private final Map<String, Double> productCoefficients;

    private NeoReactorEngine(ReactionNetwork network, ChemSolver solver, SimState state,
                             SimulationInput input, List<String> reactionSpecIds,
                             Map<String, Double> feedPerBatch, Map<String, Double> productCoefficients)
    {
        this.network = network;
        this.solver = solver;
        this.state = state;
        this.input = input;
        this.reactionSpecIds = List.copyOf(reactionSpecIds);
        this.feedPerBatch = Map.copyOf(feedPerBatch);
        this.productCoefficients = Map.copyOf(productCoefficients);
    }

    /**
     * Builds the reactor network from the migrated reaction and substance
     * tables. Throws when the reaction is missing or cannot be mapped.
     */
    public static NeoReactorEngine create(List<NeoReactionData.Reaction> reactions,
                                          Map<String, NeoReactionData.Substance> substances)
    {
        NeoReactionData.Reaction reaction = NeoReactionData.find(reactions, REACTION_ID);
        if (reaction == null) throw new IllegalStateException("reaction " + REACTION_ID + " not found");
        NeoReactionData.Step step = reaction.primary();
        if (step == null || step.kinetics() == null)
            throw new IllegalStateException("reaction " + REACTION_ID + " has no kinetics");
        if (step.inputs().isEmpty() || step.outputs().isEmpty())
            throw new IllegalStateException("reaction " + REACTION_ID + " needs inputs and outputs");
        NeoReactionData.Kinetics kinetics = step.kinetics();

        Map<String, Double> reactants = NeoReactionData.toMoles(step.inputs(), substances);
        Map<String, Double> products = NeoReactionData.toMoles(step.outputs(), substances);

        Set<String> speciesIds = new LinkedHashSet<>();
        speciesIds.addAll(reactants.keySet());
        speciesIds.addAll(products.keySet());
        for (String expected : SPECIES_IDS)
            if (!speciesIds.contains(expected))
                throw new IllegalStateException("reaction " + REACTION_ID + " is missing species " + expected);

        List<Species> species = new ArrayList<>();
        for (String id : speciesIds)
        {
            NeoReactionData.Substance substance = substances.get(id);
            if (substance == null) throw new IllegalStateException("unknown substance " + id);
            if (!(substance.heatCapacity() > 0.0))
                throw new IllegalStateException("substance " + id + " has no heat capacity");
            species.add(new Species(id, substance.molarMass(), substance.heatCapacity(), substance.gas()));
        }

        double eaJ = kinetics.eaKj() * 1000.0;
        double enthalpyJ = step.enthalpyKj() * 1000.0;
        double preExponential = preExponential(kinetics.k0(), eaJ);

        Map<String, Double> orders = new LinkedHashMap<>();
        if (!kinetics.orders().isEmpty())
        {
            for (var entry : kinetics.orders().entrySet())
                if (speciesIds.contains(entry.getKey())) orders.put(entry.getKey(), entry.getValue());
        }
        if (orders.isEmpty()) orders.putAll(reactants);

        List<ReactionSpec> specs = new ArrayList<>();
        List<String> specIds = new ArrayList<>();

        double forwardPre = finiteOr(preExponential);
        ReactionSpec forward = new ReactionSpec(REACTION_ID, reactants, products, orders,
                forwardPre, eaJ, enthalpyJ);
        specs.add(forward);
        specIds.add(forward.id());

        if (kinetics.reversible())
        {
            double deltaNuGas = gasMoles(products, substances) - gasMoles(reactants, substances);
            double dataKeq = kinetics.keq() > 0.0 ? kinetics.keq() : 1e-6;
            double keq = RateModel.gasActivityKeq(dataKeq, deltaNuGas, REFERENCE_TEMPERATURE_K);
            double reversePre = forwardPre / keq
                    * Math.exp(-enthalpyJ / (RateModel.GAS_CONSTANT * REFERENCE_TEMPERATURE_K));
            reversePre = finiteOr(reversePre);
            double reverseEa = eaJ - enthalpyJ;
            Map<String, Double> reverseOrders = new LinkedHashMap<>();
            for (var entry : products.entrySet())
            {
                Double explicit = kinetics.orders().get(entry.getKey());
                reverseOrders.put(entry.getKey(), explicit != null ? explicit : entry.getValue());
            }
            ReactionSpec reverse = new ReactionSpec(REACTION_ID + "_reverse", products, reactants,
                    reverseOrders, reversePre, reverseEa, -enthalpyJ);
            specs.add(reverse);
            specIds.add(reverse.id());
        }

        ReactionNetwork network = new ReactionNetwork(species, specs);
        ChemSolver solver = new ChemSolver(network,
                new Rk4Solver(network.speciesCount(), network.reactionCount()));
        SimState state = solver.newState(VOLUME_L);
        SimulationInput input = solver.newInput();
        input.setAmbientTemperatureK(REFERENCE_TEMPERATURE_K);
        input.setHeatLossWPerK(0.0);
        return new NeoReactorEngine(network, solver, state, input, specIds, reactants, products);
    }

    /**
     * Data rate constants are defined at 298.15 K; converts one to the
     * Arrhenius pre-exponential factor used by {@link ReactionSpec}.
     */
    public static double preExponential(double kAtReference, double activationEnergyJPerMol)
    {
        if (!(kAtReference > 0.0) || !Double.isFinite(kAtReference)) return 0.0;
        return kAtReference
                * Math.exp(activationEnergyJPerMol / (RateModel.GAS_CONSTANT * REFERENCE_TEMPERATURE_K));
    }

    private static double finiteOr(double value)
    {
        if (!Double.isFinite(value))
        {
            // Same guard as the 1.20.1 adapter: a data pack with Ea in J instead
            // of kJ would otherwise produce an infinite pre-factor.
            return 1e6;
        }
        return value > 0.0 ? value : 1e-30;
    }

    private static double gasMoles(Map<String, Double> amounts,
                                   Map<String, NeoReactionData.Substance> substances)
    {
        double sum = 0.0;
        for (var entry : amounts.entrySet())
        {
            NeoReactionData.Substance substance = substances.get(entry.getKey());
            if (substance != null && substance.gas()) sum += entry.getValue();
        }
        return sum;
    }

    public ReactionNetwork network()
    {
        return network;
    }

    public ChemSolver solver()
    {
        return solver;
    }

    public SimState state()
    {
        return state;
    }

    public SimulationInput input()
    {
        return input;
    }

    /** Reaction spec ids compiled into the network, e.g. forward + reverse. */
    public List<String> reactionSpecIds()
    {
        return reactionSpecIds;
    }

    public String reactionId()
    {
        return REACTION_ID;
    }

    public double moles(String speciesId)
    {
        return state.moles(network.indexOf(speciesId));
    }

    public void setMoles(String speciesId, double moles)
    {
        if (!Double.isFinite(moles)) return;
        state.setMoles(network.indexOf(speciesId), Math.max(0.0, moles));
    }

    public void addMoles(String speciesId, double delta)
    {
        if (!Double.isFinite(delta)) return;
        state.addMoles(network.indexOf(speciesId), delta);
    }

    /**
     * Adds one data batch of reactants (the gram inputs converted to moles,
     * about 1 mol ethanol + 1 mol acetic acid per batch). Returns the total
     * reactant moles added.
     */
    public double chargeFeed(double batches)
    {
        if (!(batches > 0.0) || !Double.isFinite(batches)) return 0.0;
        double added = 0.0;
        for (var entry : feedPerBatch.entrySet())
        {
            double delta = batches * entry.getValue();
            state.addMoles(network.indexOf(entry.getKey()), delta);
            added += delta;
        }
        return added;
    }

    /** Adds water (e.g. from the P2 pump line) to the reactor inventory. */
    public void addWater(double moles)
    {
        addMoles(WATER, moles);
    }

    /** Total reactant moles currently in the vessel. */
    public double reactantMoles()
    {
        double sum = 0.0;
        for (String id : feedPerBatch.keySet()) sum += moles(id);
        return sum;
    }

    /** Total product moles currently in the vessel. */
    public double productMoles()
    {
        double sum = 0.0;
        for (String id : productCoefficients.keySet()) sum += moles(id);
        return sum;
    }

    /** One batch worth of reactant moles per species (data mapping). */
    public Map<String, Double> feedPerBatch()
    {
        return feedPerBatch;
    }

    public double temperatureK()
    {
        return state.temperatureK();
    }

    public void setTemperatureK(double temperatureK)
    {
        if (!Double.isFinite(temperatureK)) return;
        state.setTemperatureK(Math.max(0.0, temperatureK));
    }

    /** Advances the real ODE network by {@code dtSeconds} (one server tick = 0.05 s). */
    public void tick(double dtSeconds)
    {
        if (!(dtSeconds > 0.0) || !Double.isFinite(dtSeconds)) return;
        solver.step(state, input, dtSeconds);
    }

    public double totalMassGrams()
    {
        return state.totalMass(network);
    }
}
