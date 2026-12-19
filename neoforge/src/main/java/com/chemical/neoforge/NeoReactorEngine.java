package com.chemical.neoforge;

import com.chemical.reaction.Reaction;
import com.chemical.sim.ChemSolver;
import com.chemical.sim.RateModel;
import com.chemical.sim.ReactionNetwork;
import com.chemical.sim.ReactionSpec;
import com.chemical.sim.Rk4Solver;
import com.chemical.sim.SimState;
import com.chemical.sim.SimulationInput;
import com.chemical.sim.Species;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * V20 P3/P4a: real ODE reactor for the NeoForge port.
 *
 * <p>The default network is still the P3 {@code esterification} mapping: the
 * migrated reaction is compiled into a {@link ReactionNetwork} (forward step
 * plus the reverse step implied by the data's {@code keq}) and advanced with the
 * ported {@link Rk4Solver}. P4a adds {@link #createMulti(String, List, List,
 * NeoSubstanceTable)}: selected 1.20.1 {@link Reaction} definitions (primary
 * reactions and their channels) from the ported data model are compiled by
 * {@link NeoReactionCompiler} into one network, so independent reactions and
 * competing channels advance in parallel, Arrhenius temperature dependence and
 * reversible K come from the same kernel math, and catalyst orders/deactivation
 * plus per-reaction feed batches are carried along (catalyst species, rate
 * orders and deactivation are compiled only when the catalyst-aware overload is
 * used; the P4a default networks follow P3 and ignore catalysts).</p>
 *
 * <p>Mapping follows the 1.20.1 {@code OdeReactionAdapter}: gram amounts are
 * converted to moles with the migrated molar masses, the data rate constant is
 * anchored at 298.15 K so {@code A = k0 * exp(Ea / (R * 298.15))}, orders come
 * from {@code kinetics.orders} (falling back to the stoichiometric
 * coefficients), and the reverse pre-factor is derived from {@code keq} and the
 * reaction enthalpy. Both the legacy default and the P4a default networks keep
 * the P3 behaviour of not loading the catalyst entry.</p>
 */
public final class NeoReactorEngine
{
    public static final String REACTION_ID = "esterification";
    public static final String NETWORK_ESTERIFICATION = "esterification";
    public static final String NETWORK_MULTI = "multi";
    public static final String NETWORK_CHANNELS = "channels";
    public static final String NETWORK_ALL = "all";
    /** Reactions compiled into the P4a multi-reaction network (real data ids). */
    public static final List<String> MULTI_REACTION_IDS = List.of(
            "esterification",
            "acetylation_anhydride",
            "neutralization_hcl_naoh",
            "saponification",
            "methyl_esterification");
    /** Channel-declaring reaction compiled into the P4a channel network. */
    public static final String CHANNEL_REACTION_ID = "p36_esterification_side_reactions";
    /** Network names supported by the reactor block entity and commands. */
    public static final List<String> NETWORK_IDS = List.of(
            NETWORK_ESTERIFICATION, NETWORK_MULTI, NETWORK_CHANNELS, NETWORK_ALL);

    public static final double VOLUME_L = 1.0;
    public static final double REFERENCE_TEMPERATURE_K = 298.15;

    /**
     * V20 P4c: optional temperature-dependent molar heat capacity source for
     * the energy balance. Returning {@code NaN} (or a non-positive value) means
     * "no data" and keeps the constant declared by the substance table for that
     * species; the reactor never invents a Cp.
     */
    @FunctionalInterface
    public interface HeatCapacitySource
    {
        double cpJPerMolK(String speciesId, double temperatureK);
    }

    public static final String ETHANOL = "ethanol";
    public static final String ACETIC_ACID = "acetic_acid";
    public static final String ETHYL_ACETATE = "ethyl_acetate";
    public static final String WATER = "water";
    public static final List<String> SPECIES_IDS =
            List.of(ETHANOL, ACETIC_ACID, ETHYL_ACETATE, WATER);

    private final String networkId;
    private final List<String> speciesIds;
    private final ReactionNetwork network;
    private final ChemSolver solver;
    private final SimState state;
    private final SimulationInput input;
    private final List<String> reactionSpecIds;
    private final Map<String, Map<String, Double>> feeds;
    private final String primaryFeedKey;
    private final Map<String, Double> primaryFeed;
    private final Set<String> productSpecies;
    private final List<String> reactionIds;
    private final List<String> skippedReactions;
    private HeatCapacitySource heatCapacitySource;
    private int lastThermoCpCount;

    private NeoReactorEngine(String networkId, List<String> speciesIds, ReactionNetwork network,
                             ChemSolver solver, SimState state, SimulationInput input,
                             List<String> reactionSpecIds, Map<String, Map<String, Double>> feeds,
                             String primaryFeedKey, Set<String> productSpecies,
                             List<String> reactionIds, List<String> skippedReactions)
    {
        this.networkId = networkId;
        this.speciesIds = List.copyOf(speciesIds);
        this.network = network;
        this.solver = solver;
        this.state = state;
        this.input = input;
        this.reactionSpecIds = List.copyOf(reactionSpecIds);
        Map<String, Map<String, Double>> feedCopy = new LinkedHashMap<>();
        for (var entry : feeds.entrySet())
            feedCopy.put(entry.getKey(),
                    Collections.unmodifiableMap(new LinkedHashMap<>(entry.getValue())));
        this.feeds = Collections.unmodifiableMap(feedCopy);
        this.primaryFeedKey = primaryFeedKey;
        Map<String, Double> primary = primaryFeedKey == null
                ? Map.of() : this.feeds.getOrDefault(primaryFeedKey, Map.of());
        this.primaryFeed = Collections.unmodifiableMap(new LinkedHashMap<>(primary));
        this.productSpecies = Set.copyOf(productSpecies);
        this.reactionIds = List.copyOf(reactionIds);
        this.skippedReactions = skippedReactions == null ? List.of() : List.copyOf(skippedReactions);
    }

    /**
     * V20 P3 default: builds the esterification network from the migrated
     * reaction and substance tables. Throws when the reaction is missing or
     * cannot be mapped. Catalysts are deliberately not loaded (P3 behaviour).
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
        Map<String, Map<String, Double>> feeds = new LinkedHashMap<>();
        feeds.put(REACTION_ID, reactants);
        return new NeoReactorEngine(REACTION_ID, SPECIES_IDS, network, solver, state, input,
                specIds, feeds, REACTION_ID, products.keySet(), List.of(REACTION_ID), List.of());
    }

    /**
     * V20 P4a: builds one network from ported 1.20.1 {@link Reaction} entries.
     * All primary reactions/channels of the selected ids compile in parallel.
     * Catalysts are ignored by default (the P3 default network also ignored
     * them); {@link #createMulti(String, List, List, NeoSubstanceTable, boolean)}
     * enables catalyst species, rate orders and deactivation.
     */
    public static NeoReactorEngine createMulti(String networkId, List<Reaction> reactions,
                                               List<String> selectedReactionIds,
                                               NeoSubstanceTable substances)
    {
        return createMulti(networkId, reactions, selectedReactionIds, substances, false);
    }

    /** P4a overload: optionally compile catalyst species, orders and deactivation. */
    public static NeoReactorEngine createMulti(String networkId, List<Reaction> reactions,
                                               List<String> selectedReactionIds,
                                               NeoSubstanceTable substances,
                                               boolean includeCatalysts)
    {
        return createMulti(networkId, reactions, selectedReactionIds, substances, includeCatalysts,
                null, null);
    }

    /** P4b overload: optional compile-time eligibility screen with a vessel snapshot. */
    public static NeoReactorEngine createMulti(String networkId, List<Reaction> reactions,
                                               List<String> selectedReactionIds,
                                               NeoSubstanceTable substances,
                                               boolean includeCatalysts, NeoVesselView vessel,
                                               NeoAcidity acidity)
    {
        NeoReactionCompiler.Compiled compiled = NeoReactionCompiler.compile(networkId, reactions,
                selectedReactionIds, substances, includeCatalysts, vessel, acidity);
        List<String> speciesIds = new ArrayList<>();
        for (Species species : compiled.species()) speciesIds.add(species.id());
        ReactionNetwork network = new ReactionNetwork(compiled.species(), compiled.specs());
        ChemSolver solver = new ChemSolver(network,
                new Rk4Solver(network.speciesCount(), network.reactionCount()));
        SimState state = solver.newState(VOLUME_L);
        SimulationInput input = solver.newInput();
        input.setAmbientTemperatureK(REFERENCE_TEMPERATURE_K);
        input.setHeatLossWPerK(0.0);
        List<String> specIds = new ArrayList<>();
        for (ReactionSpec spec : compiled.specs()) specIds.add(spec.id());
        String primary = compiled.feeds().containsKey(REACTION_ID)
                ? REACTION_ID
                : compiled.feeds().isEmpty() ? null : compiled.feeds().keySet().iterator().next();
        return new NeoReactorEngine(networkId, speciesIds, network, solver, state, input,
                specIds, compiled.feeds(), primary, compiled.productSpecies(),
                compiled.reactionIds(), compiled.skipped());
    }

    /**
     * V20 P4b: the {@code all} network. Every real primary kinetic reaction is
     * offered to the compiler; the conservation gate and the eligibility screen
     * at the reactor design point (100 C, heated/stirred/sealed, REACTOR+MIXES,
     * all declared catalysts charged) decide which ones compile. Catalysts are
     * included, so catalyst orders and deactivation from the data are active.
     */
    public static NeoReactorEngine createAll(List<Reaction> reactions, NeoSubstanceTable substances)
    {
        return createAll(reactions, substances, reactorDesign(reactions), NeoAcidity.builtin());
    }

    /** P4b overload with an explicit design vessel and acidity table. */
    public static NeoReactorEngine createAll(List<Reaction> reactions, NeoSubstanceTable substances,
                                             NeoVesselView vessel, NeoAcidity acidity)
    {
        if (reactions == null) throw new IllegalArgumentException("reactions");
        List<String> primary = new ArrayList<>();
        for (Reaction reaction : reactions)
            if (reaction != null && reaction.kinetics() != null && !reaction.hasChannels()
                    && "none".equalsIgnoreCase(reaction.op()))
                primary.add(reaction.id());
        return createMulti(NETWORK_ALL, reactions, primary, substances, true, vessel, acidity);
    }

    /**
     * Design snapshot of the {@code all} network: a heated, stirred, sealed
     * REACTOR+MIXES vessel at 100 C that has every catalyst charge declared by
     * the data available. The catalyst bath only satisfies the catalyst
     * presence/activity gate at compile time; the network itself still needs a
     * real charge per reaction feed.
     */
    public static NeoVessel reactorDesign(List<Reaction> reactions)
    {
        Map<String, Double> catalystBath = new LinkedHashMap<>();
        if (reactions != null)
            for (Reaction reaction : reactions)
            {
                if (reaction == null) continue;
                for (Reaction.Catalyst catalyst : reaction.catalystSpecs())
                    if (catalyst.grams() > 0.0) catalystBath.putIfAbsent(catalyst.id(), 1000.0);
                for (Reaction.Channel channel : reaction.channels())
                    for (Reaction.Catalyst catalyst : channel.catalysts())
                        if (catalyst.grams() > 0.0) catalystBath.putIfAbsent(catalyst.id(), 1000.0);
            }
        return NeoVessel.reactorDesign().withContents(catalystBath);
    }

    /** Builds the multi-reaction network selected from the migrated data. */
    public static NeoReactorEngine createMulti(List<Reaction> reactions, NeoSubstanceTable substances)
    {
        return createMulti(NETWORK_MULTI, reactions, MULTI_REACTION_IDS, substances);
    }

    /** Builds the channel network: all channels of the selected reaction run in parallel. */
    public static NeoReactorEngine createChannels(List<Reaction> reactions,
                                                  NeoSubstanceTable substances)
    {
        return createMulti(NETWORK_CHANNELS, reactions, List.of(CHANNEL_REACTION_ID), substances);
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

    /** Network name: {@code esterification}, {@code multi} or {@code channels}. */
    public String networkId()
    {
        return networkId;
    }

    /** Kept for P3 callers: the default network id is the reaction id. */
    public String reactionId()
    {
        return networkId;
    }

    /** Species ids in network index order. */
    public List<String> speciesIds()
    {
        return speciesIds;
    }

    public boolean hasSpecies(String speciesId)
    {
        return speciesId != null && network.contains(speciesId);
    }

    /** Feed batch keys: reaction ids or {@code reaction#channel} ids. */
    public Set<String> feedKeys()
    {
        return feeds.keySet();
    }

    public boolean hasFeed(String feedKey)
    {
        return feedKey != null && feeds.containsKey(feedKey);
    }

    /** Per-step feed batches in moles (immutable view). */
    public Map<String, Map<String, Double>> feeds()
    {
        return feeds;
    }

    /** Reaction ids that actually compiled into this network. */
    public List<String> reactionIds()
    {
        return reactionIds;
    }

    /** P4b: selected reactions/channels skipped by the conservation or eligibility gate. */
    public List<String> skippedReactions()
    {
        return skippedReactions;
    }

    public double moles(String speciesId)
    {
        return state.moles(network.indexOf(speciesId));
    }

    /** Snapshot of every species amount (mol). */
    public Map<String, Double> speciesMoles()
    {
        Map<String, Double> snapshot = new LinkedHashMap<>();
        for (int i = 0; i < speciesIds.size(); i++)
            snapshot.put(speciesIds.get(i), state.moles(i));
        return snapshot;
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
     * about 1 mol ethanol + 1 mol acetic acid per batch on the default
     * network). Returns the total reactant moles added.
     */
    public double chargeFeed(double batches)
    {
        return chargeReaction(primaryFeedKey, batches);
    }

    /**
     * Adds one data batch of the named feed step: a reaction id or a
     * {@code reaction#channel} id. Returns the total moles added (0 for an
     * unknown key or invalid batch).
     */
    public double chargeReaction(String feedKey, double batches)
    {
        if (!(batches > 0.0) || !Double.isFinite(batches) || feedKey == null) return 0.0;
        Map<String, Double> feed = feeds.get(feedKey);
        if (feed == null) return 0.0;
        double added = 0.0;
        for (var entry : feed.entrySet())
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
        if (hasSpecies(WATER)) addMoles(WATER, moles);
    }

    /** Total reactant moles currently in the vessel (primary feed species). */
    public double reactantMoles()
    {
        double sum = 0.0;
        for (String id : primaryFeed.keySet()) sum += moles(id);
        return sum;
    }

    /** Total product moles currently in the vessel. */
    public double productMoles()
    {
        double sum = 0.0;
        for (String id : productSpecies) sum += moles(id);
        return sum;
    }

    /** One batch worth of reactant moles per species (primary data mapping). */
    public Map<String, Double> feedPerBatch()
    {
        return primaryFeed;
    }

    /** Key of the primary feed batch (the default {@code esterification} on P3). */
    public String primaryFeedKey()
    {
        return primaryFeedKey;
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

    /** V20 P4c: installs the thermo Cp source used by the reactor energy balance. */
    public void setHeatCapacitySource(HeatCapacitySource source)
    {
        this.heatCapacitySource = source;
    }

    /** True when a thermo Cp source is installed. */
    public boolean hasHeatCapacitySource()
    {
        return heatCapacitySource != null;
    }

    /** Number of species whose Cp was refreshed from the thermo source on the last tick. */
    public int lastThermoCpCount()
    {
        return lastThermoCpCount;
    }

    /** Molar heat capacity currently used by the kernel for a species, J/(mol*K). */
    public double molarHeatCapacity(String speciesId)
    {
        if (speciesId == null || !network.contains(speciesId)) return Double.NaN;
        return network.molarHeatCapacity(network.indexOf(speciesId));
    }

    /** Heat capacity of the current holdup from the kernel Cp values, J/K. */
    public double heatCapacityJPerK()
    {
        return state.heatCapacity(network);
    }

    /** Reaction heat power of the last derivative evaluation, W (positive = heat released into the vessel). */
    public double reactionPowerW()
    {
        return solver.lastReactionPowerW();
    }

    /** Advances the real ODE network by {@code dtSeconds} (one server tick = 0.05 s). */
    public void tick(double dtSeconds)
    {
        if (!(dtSeconds > 0.0) || !Double.isFinite(dtSeconds)) return;
        applyThermoHeatCapacities();
        solver.step(state, input, dtSeconds);
    }

    /**
     * V20 P4c: refreshes each species Cp from the thermo data at the current
     * temperature before the tick. The kernel's energy equation then divides
     * reaction/heat power by the data-driven holdup heat capacity instead of a
     * fixed constant; species without in-range thermo data keep the declared
     * constant.
     */
    private void applyThermoHeatCapacities()
    {
        lastThermoCpCount = 0;
        if (heatCapacitySource == null) return;
        double temperatureK = state.temperatureK();
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0) return;
        for (int i = 0; i < speciesIds.size(); i++)
        {
            double cp = heatCapacitySource.cpJPerMolK(speciesIds.get(i), temperatureK);
            if (Double.isFinite(cp) && cp > 0.0)
            {
                network.setMolarHeatCapacity(i, cp);
                lastThermoCpCount++;
            }
        }
    }

    public double totalMassGrams()
    {
        return state.totalMass(network);
    }
}
