package com.chemical.neoforge;

import com.chemical.core.species.impl.ConservationValidator.Report;
import com.chemical.reaction.Reaction;
import com.chemical.sim.RateModel;
import com.chemical.sim.ReactionSpec;
import com.chemical.sim.Species;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * V20 P4a: pure-Java port of the 1.20.1 {@code OdeReactionAdapter} kernel
 * compilation path. It compiles selected {@link Reaction} definitions (primary
 * reactions and their channels) into one {@link ReactionSpec} network.
 *
 * <p>This is the part of the adapter that has no Minecraft dependency: gram to
 * mole conversion with the ported substance table, Arrhenius pre-factor
 * anchoring at 298.15 K, gas-activity equilibrium conversion, Van't Hoff
 * reverse anchoring, explicit/fallback orders, catalyst rate orders and
 * deactivation, plus the {@code reaction#channel} spec ids. P4b adds the
 * conservation gate ({@link NeoConservationGate}) and the vessel eligibility
 * screen ({@link NeoEligibility}) in the compile path when a vessel snapshot is
 * supplied; the injection source term stays in 1.20.1 and is listed as a gap.
 * Every channel of a selected channel reaction compiles here, so competing
 * channels and independent reactions are integrated in parallel by the kernel.
 * </p>
 */
public final class NeoReactionCompiler
{
    public static final double REFERENCE_TEMPERATURE_K = 298.15;

    private NeoReactionCompiler()
    {
    }

    /** One compiled network: species, elementary steps and per-step feed batches. */
    public record Compiled(
            String networkId,
            List<Species> species,
            List<ReactionSpec> specs,
            Map<String, Map<String, Double>> feeds,
            List<String> reactionIds,
            Set<String> productSpecies,
            List<String> skipped
    )
    {
        public Compiled
        {
            species = List.copyOf(species);
            specs = List.copyOf(specs);
            Map<String, Map<String, Double>> copied = new LinkedHashMap<>();
            for (var entry : feeds.entrySet())
                copied.put(entry.getKey(), Collections.unmodifiableMap(new LinkedHashMap<>(entry.getValue())));
            feeds = Collections.unmodifiableMap(copied);
            reactionIds = List.copyOf(reactionIds);
            productSpecies = Set.copyOf(productSpecies);
            skipped = skipped == null ? List.of() : List.copyOf(skipped);
        }
    }

    /** One executable step (primary reaction or one channel). */
    private record Step(
            String forwardId,
            String reverseId,
            List<Reaction.Amount> inputs,
            List<Reaction.Amount> outputs,
            List<Reaction.Catalyst> catalysts,
            Reaction.Kinetics kinetics,
            double enthalpyKj
    )
    {
    }

    /**
     * Compiles the selected reactions. Every selected id must exist and produce
     * at least one executable ODE step; anything less is a data error.
     */
    public static Compiled compile(String networkId, List<Reaction> reactions,
                                   List<String> selectedReactionIds, NeoSubstanceTable substances,
                                   boolean includeCatalysts)
    {
        return compile(networkId, reactions, selectedReactionIds, substances, includeCatalysts,
                null, null);
    }

    /**
     * P4b overload: additionally applies the conservation gate and, when
     * {@code vessel} is non-null, the eligibility screen at compile time.
     * Rejected/ineligible reactions and channels are recorded in
     * {@link Compiled#skipped()}.
     */
    public static Compiled compile(String networkId, List<Reaction> reactions,
                                   List<String> selectedReactionIds, NeoSubstanceTable substances,
                                   boolean includeCatalysts, NeoVesselView vessel, NeoAcidity acidity)
    {
        if (networkId == null || networkId.isBlank())
            throw new IllegalArgumentException("network id");
        if (reactions == null || selectedReactionIds == null || selectedReactionIds.isEmpty())
            throw new IllegalArgumentException("no selected reactions");
        if (substances == null) throw new IllegalArgumentException("substance table");
        Map<String, Reaction> byId = new LinkedHashMap<>();
        for (Reaction reaction : reactions) byId.put(reaction.id(), reaction);

        Set<String> selected = new LinkedHashSet<>(selectedReactionIds);
        List<Step> steps = new ArrayList<>();
        List<String> compiledReactionIds = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        NeoAcidity acidityOrEmpty = acidity == null ? NeoAcidity.empty() : acidity;
        for (String reactionId : selected)
        {
            Reaction reaction = byId.get(reactionId);
            if (reaction == null)
                throw new IllegalStateException("reaction " + reactionId + " not found");
            int before = steps.size();
            if (reaction.hasChannels())
            {
                if (!"none".equalsIgnoreCase(reaction.op()))
                    throw new IllegalStateException(
                            "reaction " + reactionId + " channels require op=none");
                for (Reaction.Channel channel : reaction.channels())
                {
                    String where = reactionId + "#" + channel.id();
                    if (channel.kinetics() == null || channel.inputs().isEmpty())
                    {
                        skipped.add(where + ": not an executable ODE step");
                        continue;
                    }
                    Report conservation = conservationReport(channel.inputs(), channel.outputs(),
                            substances);
                    if (!conservation.conserved())
                    {
                        skipped.add(where + ": conservation " + conservation.summary());
                        continue;
                    }
                    if (vessel != null)
                    {
                        NeoEligibility.Decision decision = NeoEligibility.channel(reaction, channel,
                                vessel, substances, acidityOrEmpty);
                        if (!decision.eligible())
                        {
                            skipped.add(where + ": eligibility " + decision.summary());
                            continue;
                        }
                    }
                    String forwardId = where;
                    steps.add(new Step(forwardId, forwardId + "~reverse", channel.inputs(),
                            channel.outputs(), channel.catalysts(), channel.kinetics(),
                            channel.enthalpyKj()));
                }
            }
            else if (reaction.kinetics() != null && !reaction.inputs().isEmpty())
            {
                Report conservation = conservationReport(reaction.inputs(), reaction.outputs(),
                        substances);
                if (!conservation.conserved())
                {
                    skipped.add(reactionId + ": conservation " + conservation.summary());
                }
                else if (vessel != null
                        && !NeoEligibility.reaction(reaction, vessel, substances, acidityOrEmpty).eligible())
                {
                    skipped.add(reactionId + ": eligibility "
                            + NeoEligibility.reaction(reaction, vessel, substances, acidityOrEmpty).summary());
                }
                else
                {
                    steps.add(new Step(reactionId, reactionId + "_reverse", reaction.inputs(),
                            reaction.outputs(), reaction.catalystSpecs(), reaction.kinetics(),
                            reaction.enthalpyKj()));
                }
            }
            else
            {
                skipped.add(reactionId + ": not an executable ODE step");
            }
            if (steps.size() > before) compiledReactionIds.add(reactionId);
        }
        if (steps.isEmpty())
            throw new IllegalStateException("selected reactions have no executable ODE step");

        Set<String> speciesIds = new LinkedHashSet<>();
        Set<String> productSpecies = new LinkedHashSet<>();
        for (Step step : steps)
        {
            for (Reaction.Amount input : step.inputs()) speciesIds.add(input.id());
            for (Reaction.Amount output : step.outputs())
            {
                speciesIds.add(output.id());
                productSpecies.add(output.id());
            }
            if (includeCatalysts)
                for (Reaction.Catalyst catalyst : step.catalysts())
                    if (substances.contains(catalyst.id())) speciesIds.add(catalyst.id());
        }

        // The 1.20.1 adapter sorts species ids before compiling; keep that order
        // so network arrays are deterministic across runs.
        List<String> sorted = new ArrayList<>(speciesIds);
        Collections.sort(sorted);
        List<Species> species = new ArrayList<>(sorted.size());
        for (String id : sorted)
        {
            if (!substances.contains(id))
                throw new IllegalStateException("unknown substance " + id);
            if (!(substances.heatCapacity(id) > 0.0))
                throw new IllegalStateException("substance " + id + " has no heat capacity");
            com.chemical.api.Substance substance = substances.substance(id);
            species.add(new Species(id, substance.molarMass(), substances.heatCapacity(id),
                    substance.state() == com.chemical.api.SubstanceState.GAS));
        }
        Set<String> known = new LinkedHashSet<>(sorted);
        Set<String> gasIds = new LinkedHashSet<>();
        for (Species compiled : species)
            if (compiled.gas()) gasIds.add(compiled.id());

        List<ReactionSpec> specs = new ArrayList<>();
        Map<String, Map<String, Double>> feeds = new LinkedHashMap<>();
        for (Step step : steps)
        {
            Map<String, Double> reactants = toMoles(step.inputs(), substances);
            Map<String, Double> products = toMoles(step.outputs(), substances);
            if (reactants.isEmpty()) continue;
            ReactionSpec forward = specOf(step.forwardId(), reactants, products, step.catalysts(),
                    step.kinetics(), step.enthalpyKj(), false, known, gasIds);
            if (forward != null) specs.add(forward);
            if (step.kinetics().reversible() && !products.isEmpty())
            {
                ReactionSpec reverse = specOf(step.reverseId(), reactants, products,
                        step.catalysts(), step.kinetics(), step.enthalpyKj(), true, known, gasIds);
                if (reverse != null) specs.add(reverse);
            }
            Map<String, Double> feed = new LinkedHashMap<>();
            for (var entry : reactants.entrySet()) feed.merge(entry.getKey(), entry.getValue(), Double::sum);
            if (includeCatalysts)
            {
                for (Reaction.Catalyst catalyst : step.catalysts())
                {
                    if (!known.contains(catalyst.id()) || catalyst.grams() <= 0) continue;
                    double moles = catalyst.grams()
                            / substances.substance(catalyst.id()).molarMass();
                    if (Double.isFinite(moles) && moles > 0)
                        feed.merge(catalyst.id(), moles, Double::sum);
                }
            }
            if (!feed.isEmpty()) feeds.put(step.forwardId(), feed);
        }
        if (specs.isEmpty())
            throw new IllegalStateException("selected reactions compiled no reaction steps");
        return new Compiled(networkId, species, specs, feeds, compiledReactionIds, productSpecies,
                skipped);
    }

    private static Map<String, Double> toMoles(List<Reaction.Amount> amounts,
                                               NeoSubstanceTable substances)
    {
        Map<String, Double> moles = new LinkedHashMap<>();
        for (Reaction.Amount amount : amounts)
        {
            if (!substances.contains(amount.id()))
                throw new IllegalArgumentException("unknown substance " + amount.id());
            double molarMass = substances.substance(amount.id()).molarMass();
            if (!(molarMass > 0.0))
                throw new IllegalArgumentException("substance " + amount.id() + " has no molar mass");
            moles.merge(amount.id(), amount.grams() / molarMass, Double::sum);
        }
        return moles;
    }

    /** The two pure-consumption pseudo reactions (empty product side) are gate-exempt. */
    private static Report conservationReport(List<Reaction.Amount> inputs,
                                             List<Reaction.Amount> outputs,
                                             NeoSubstanceTable substances)
    {
        if (outputs == null || outputs.isEmpty()) return new Report(List.of());
        return NeoConservationGate.check(inputs, outputs, substances);
    }

    /**
     * Port of {@code OdeReactionAdapter.specOf}: builds one elementary
     * {@link ReactionSpec}, optionally the reverse step. Returns {@code null}
     * when the step cannot run in the given direction.
     */
    private static ReactionSpec specOf(String specId, Map<String, Double> forwardReactants,
                                       Map<String, Double> forwardProducts,
                                       List<Reaction.Catalyst> catalysts,
                                       Reaction.Kinetics kinetics, double enthalpyKj,
                                       boolean reverse, Set<String> known, Set<String> gasIds)
    {
        Map<String, Double> reactants = new LinkedHashMap<>(forwardReactants);
        Map<String, Double> products = new LinkedHashMap<>(forwardProducts);
        if (reactants.isEmpty()) return null;
        if (reverse && products.isEmpty()) return null;

        double deltaNuGas = 0;
        for (var entry : reactants.entrySet())
            if (gasIds.contains(entry.getKey())) deltaNuGas -= entry.getValue();
        for (var entry : products.entrySet())
            if (gasIds.contains(entry.getKey())) deltaNuGas += entry.getValue();

        double eaJ = kinetics.eaKj() * 1000.0;
        double pre = kinetics.k0() * Math.exp(eaJ
                / (RateModel.GAS_CONSTANT * REFERENCE_TEMPERATURE_K));
        double enthalpy = enthalpyKj * 1000.0;
        Map<String, Double> orders = new LinkedHashMap<>();
        if (!kinetics.orders().isEmpty())
            for (var entry : kinetics.orders().entrySet())
                orders.put(entry.getKey(), (double) entry.getValue());
        else
            orders.putAll(reactants);

        Map<String, Double> catalystOrders = new LinkedHashMap<>();
        Map<String, double[]> deactivations = new LinkedHashMap<>();
        for (Reaction.Catalyst catalyst : catalysts)
        {
            if (!known.contains(catalyst.id())) continue;
            if (catalyst.rateOrder() > 0)
                catalystOrders.put(catalyst.id(), (double) catalyst.rateOrder());
            if (catalyst.deactivationRatePerS() > 0)
                deactivations.put(catalyst.id(), new double[]{catalyst.deactivationRatePerS(),
                        catalyst.deactivationEaKj() * 1000.0});
        }

        if (reverse)
        {
            double dataKeq = kinetics.keq() > 0.0 ? kinetics.keq() : 1e-6;
            double keq = RateModel.gasActivityKeq(dataKeq, deltaNuGas, REFERENCE_TEMPERATURE_K);
            pre = pre / keq
                    * Math.exp(-enthalpy / (RateModel.GAS_CONSTANT * REFERENCE_TEMPERATURE_K));
            eaJ = eaJ - enthalpy;
            enthalpy = -enthalpy;
            Map<String, Double> reverseOrders = new LinkedHashMap<>();
            for (var entry : products.entrySet())
            {
                Integer explicit = kinetics.orders().get(entry.getKey());
                reverseOrders.put(entry.getKey(),
                        explicit != null ? explicit.doubleValue() : entry.getValue());
            }
            orders = reverseOrders;
            Map<String, Double> swap = reactants;
            reactants = products;
            products = swap;
        }
        if (!Double.isFinite(pre)) pre = 1e6;
        if (pre <= 0) pre = 1e-30;
        return new ReactionSpec(specId, reactants, products, orders, pre, eaJ, enthalpy,
                catalystOrders, deactivations);
    }
}
