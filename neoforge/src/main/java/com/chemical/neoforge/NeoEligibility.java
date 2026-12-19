package com.chemical.neoforge;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.reaction.Reaction;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * V20 P4b: pure-Java port of the 1.20.1 reaction/channel eligibility rules that
 * can be driven by the data and a minimal vessel view.
 *
 * <p>Top-level reactions are screened on vessel flags, temperature window,
 * heated/stirred/sealed requirements, pH/pressure windows, catalyst presence and
 * fresh-charge assay gates. Channels additionally check their own temperature
 * window, declared solvents, aqueous pH window, dominant phase, functional
 * groups on the present channel inputs, catalyst activity/poisoning/
 * regeneration, reactant (or reversible product-side) presence, catalyst
 * presence and assay gates. This mirrors
 * {@code OdeReactionAdapter.channelConditionsSatisfied} and the top-level gates
 * in {@code ReactionEngine.findMatching}.</p>
 *
 * <p>Compile-time screening intentionally does not require reactants to be
 * present for a primary reaction (a network must compile before it is charged);
 * channel screening does require them, exactly like 1.20.1 channel selection.
 * The purity map is optional on the vessel view: a missing assay is pure
 * (1.0).</p>
 */
public final class NeoEligibility
{
    private static final double PRESENT_EPSILON_GRAMS = 1e-9;
    private static final double REACTANT_EPSILON_GRAMS = 1e-12;
    private static final double PURITY_EPSILON = 1e-6;

    private NeoEligibility()
    {
    }

    /** Result of one eligibility screen; reasons are empty when eligible. */
    public record Decision(boolean eligible, List<String> reasons)
    {
        public Decision
        {
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
        }

        public static Decision ok()
        {
            return new Decision(true, List.of());
        }

        public static Decision fail(List<String> reasons)
        {
            return reasons == null || reasons.isEmpty() ? ok() : new Decision(false, reasons);
        }

        public String summary()
        {
            return eligible ? "eligible" : String.join("; ", reasons);
        }
    }

    /**
     * Environment/capability gate of a top-level reaction. Reactant presence is
     * a runtime charge condition and is not required here.
     */
    public static Decision reaction(Reaction reaction, NeoVesselView vessel,
                                    NeoSubstanceTable table, NeoAcidity acidity)
    {
        if (reaction == null || vessel == null || table == null)
            return new Decision(false, List.of("missing reaction/vessel/table"));
        List<String> reasons = new ArrayList<>();
        environment(reaction, vessel, table, acidity, reasons);
        return Decision.fail(reasons);
    }

    /** True when every declared requirement of a top-level reaction holds. */
    public static boolean reactionEligible(Reaction reaction, NeoVesselView vessel,
                                           NeoSubstanceTable table, NeoAcidity acidity)
    {
        return reaction(reaction, vessel, table, acidity).eligible();
    }

    /**
     * Full channel gate: parent environment gates plus the channel's conditions,
     * reactant/product presence, catalyst state and assay gates.
     */
    public static Decision channel(Reaction reaction, Reaction.Channel channel,
                                   NeoVesselView vessel, NeoSubstanceTable table, NeoAcidity acidity)
    {
        if (reaction == null || channel == null || vessel == null || table == null)
            return new Decision(false, List.of("missing reaction/channel/vessel/table"));
        List<String> reasons = new ArrayList<>();
        environment(reaction, vessel, table, acidity, reasons);
        if (channel.kinetics() == null || channel.kinetics().solver() != Reaction.Solver.ODE)
            reasons.add("channel has no ODE kinetics");
        Reaction.ChannelConditions cond = channel.conditions() == null
                ? Reaction.ChannelConditions.ANY : channel.conditions();
        double temperature = vessel.temperatureC();
        if (temperature < cond.minTemperature())
            reasons.add(String.format(Locale.ROOT, "channel temperature %.2f C below %.2f C",
                    temperature, cond.minTemperature()));
        if (temperature > cond.maxTemperature())
            reasons.add(String.format(Locale.ROOT, "channel temperature %.2f C above %.2f C",
                    temperature, cond.maxTemperature()));

        if (!cond.solventIds().isEmpty())
        {
            boolean present = false;
            for (String solvent : cond.solventIds())
                if (vessel.grams(solvent) > PRESENT_EPSILON_GRAMS)
                {
                    present = true;
                    break;
                }
            if (!present)
                reasons.add("no declared solvent present: " + String.join(",", cond.solventIds()));
        }

        if (cond.restrictsPh())
        {
            OptionalDouble ph = acidity == null ? OptionalDouble.empty()
                    : acidity.estimate(vessel, table);
            if (ph.isEmpty())
                reasons.add("pH unavailable (not aqueous)");
            else if (ph.getAsDouble() < cond.minPh() || ph.getAsDouble() > cond.maxPh())
                reasons.add(String.format(Locale.ROOT, "pH %.3f outside [%.2f, %.2f]",
                        ph.getAsDouble(), cond.minPh(), cond.maxPh()));
        }

        if (cond.phase() != Reaction.ChannelConditions.Phase.ANY)
        {
            Reaction.ChannelConditions.Phase phase = dominantPhase(vessel.contentsGrams(), table);
            if (phase != cond.phase())
                reasons.add("dominant phase " + phase + " is not " + cond.phase());
        }

        if (!cond.functionalGroups().isEmpty())
        {
            Set<String> present = new LinkedHashSet<>();
            for (Reaction.Amount input : channel.inputs())
                if (vessel.grams(input.id()) > REACTANT_EPSILON_GRAMS)
                    present.addAll(table.functionalGroups(input.id()));
            for (String group : cond.functionalGroups())
                if (!present.contains(group))
                    reasons.add("missing functional group " + group);
        }

        String poisonPresent = null;
        for (String poison : cond.poisonIds())
            if (vessel.grams(poison) > PRESENT_EPSILON_GRAMS)
            {
                poisonPresent = poison;
                break;
            }
        if (poisonPresent != null)
        {
            boolean regenerating = false;
            for (String regeneration : cond.regenerationIds())
                if (vessel.grams(regeneration) > PRESENT_EPSILON_GRAMS)
                {
                    regenerating = true;
                    break;
                }
            if (!regenerating)
                reasons.add("poison " + poisonPresent + " present without regeneration");
        }

        if (cond.minCatalystActivity() > 0.0)
            for (Reaction.Catalyst catalyst : channel.catalysts())
            {
                if (!(catalyst.grams() > 0.0)) continue;
                double activity = vessel.grams(catalyst.id()) / catalyst.grams();
                if (activity + 1e-9 < cond.minCatalystActivity())
                    reasons.add(String.format(Locale.ROOT, "catalyst %s activity %.3f below %.3f",
                            catalyst.id(), activity, cond.minCatalystActivity()));
            }

        if (!channel.forwardInputsPresent(vessel.contentsGrams())
                && !channel.productSidePresent(vessel.contentsGrams()))
            reasons.add("reactants absent (and product side absent)");

        channelAssayGates(channel, vessel, reasons);
        for (Reaction.Catalyst catalyst : channel.catalysts())
            if (!catalystPresent(vessel, catalyst))
                reasons.add("catalyst " + catalyst.id() + " absent");
        return Decision.fail(reasons);
    }

    /** True when every declared requirement of a channel holds. */
    public static boolean channelEligible(Reaction reaction, Reaction.Channel channel,
                                          NeoVesselView vessel, NeoSubstanceTable table,
                                          NeoAcidity acidity)
    {
        return channel(reaction, channel, vessel, table, acidity).eligible();
    }

    /** Dominant aggregation phase (largest mass), or {@code null} for an empty vessel. */
    public static Reaction.ChannelConditions.Phase dominantPhase(Map<String, Double> contents,
                                                                 NeoSubstanceTable table)
    {
        if (contents == null || table == null) return null;
        double liquid = 0.0;
        double gas = 0.0;
        double solid = 0.0;
        for (Map.Entry<String, Double> entry : contents.entrySet())
        {
            double mass = entry.getValue() == null ? 0.0 : entry.getValue();
            if (!(mass > 0.0)) continue;
            Substance substance = table.substance(entry.getKey());
            if (substance == null) continue;
            switch (substance.state())
            {
                case LIQUID -> liquid += mass;
                case GAS -> gas += mass;
                case SOLID -> solid += mass;
            }
        }
        if (liquid <= 0.0 && gas <= 0.0 && solid <= 0.0) return null;
        if (liquid >= gas && liquid >= solid)
        {
            boolean aqueous = waterMass(contents) > 1e-6 && liquid > 1e-9;
            return aqueous ? Reaction.ChannelConditions.Phase.AQUEOUS
                    : Reaction.ChannelConditions.Phase.LIQUID;
        }
        return gas >= solid ? Reaction.ChannelConditions.Phase.GAS
                : Reaction.ChannelConditions.Phase.SOLID;
    }

    private static double waterMass(Map<String, Double> contents)
    {
        Double value = contents.get("water");
        return value == null || !Double.isFinite(value) ? 0.0 : value;
    }

    private static void environment(Reaction reaction, NeoVesselView vessel, NeoSubstanceTable table,
                                    NeoAcidity acidity, List<String> reasons)
    {
        for (String flag : reaction.vesselFlags())
            if (!vessel.vesselFlags().contains(flag))
                reasons.add("vessel flag " + flag + " unsupported");
        double temperature = vessel.temperatureC();
        if (temperature < reaction.minTemperature())
            reasons.add(String.format(Locale.ROOT, "temperature %.2f C below %.2f C",
                    temperature, reaction.minTemperature()));
        if (temperature > reaction.maxTemperature())
            reasons.add(String.format(Locale.ROOT, "temperature %.2f C above %.2f C",
                    temperature, reaction.maxTemperature()));
        if (reaction.requiresHeat() && !vessel.heated()) reasons.add("requires heat");
        if (reaction.requiresStir() && !vessel.stirred()) reasons.add("requires stir");
        if (reaction.requiresSealed() && !vessel.sealed()) reasons.add("requires sealed");

        Reaction.Condition cond = reaction.conditions();
        if (cond != null)
        {
            if (cond.minPh() > 0.0 || cond.maxPh() < 14.0)
            {
                OptionalDouble ph = acidity == null ? OptionalDouble.empty()
                        : acidity.estimate(vessel, table);
                if (ph.isEmpty()) reasons.add("pH unavailable (not aqueous)");
                else if (ph.getAsDouble() < cond.minPh() || ph.getAsDouble() > cond.maxPh())
                    reasons.add(String.format(Locale.ROOT, "pH %.3f outside [%.2f, %.2f]",
                            ph.getAsDouble(), cond.minPh(), cond.maxPh()));
            }
            if (cond.minPressureKpa() > 0.0 || cond.maxPressureKpa() < Double.MAX_VALUE)
            {
                double pressure = vessel.pressureKpa();
                if (pressure < cond.minPressureKpa() || pressure > cond.maxPressureKpa())
                    reasons.add(String.format(Locale.ROOT, "pressure %.3f kPa outside [%.3f, %.3f]",
                            pressure, cond.minPressureKpa(), cond.maxPressureKpa()));
            }
        }

        for (Reaction.Catalyst catalyst : reaction.catalystSpecs())
            if (!catalystPresent(vessel, catalyst))
                reasons.add("catalyst " + catalyst.id() + " absent");
        reactionAssayGates(reaction, vessel, reasons);
    }

    private static void reactionAssayGates(Reaction reaction, NeoVesselView vessel, List<String> reasons)
    {
        // A vessel that does not model purity (e.g. the compile-time design
        // snapshot) has no charge assay to screen; an explicit purity map turns
        // the 1.20.1 fresh-charge assay gates on.
        if (vessel.purities().isEmpty()) return;
        if (anyOutputPresent(reaction.outputs(), vessel)) return;
        for (Reaction.Amount input : reaction.inputs())
            checkAssay(input.id(), input.purity(), input.maxPurity(), vessel, "input", reasons);
        for (Reaction.Catalyst catalyst : reaction.catalystSpecs())
        {
            if (catalyst.purity() > 0.0
                    && vessel.purity(catalyst.id()) + PURITY_EPSILON < catalyst.purity())
                reasons.add(String.format(Locale.ROOT, "catalyst %s purity %.3f below %.3f",
                        catalyst.id(), vessel.purity(catalyst.id()), catalyst.purity()));
        }
    }

    private static void channelAssayGates(Reaction.Channel channel, NeoVesselView vessel,
                                          List<String> reasons)
    {
        if (vessel.purities().isEmpty()) return;
        if (anyOutputPresent(channel.outputs(), vessel)) return;
        for (Reaction.Amount input : channel.inputs())
            checkAssay(input.id(), input.purity(), input.maxPurity(), vessel, "input", reasons);
        for (Reaction.Catalyst catalyst : channel.catalysts())
            if (catalyst.purity() > 0.0
                    && vessel.purity(catalyst.id()) + PURITY_EPSILON < catalyst.purity())
                reasons.add(String.format(Locale.ROOT, "catalyst %s purity %.3f below %.3f",
                        catalyst.id(), vessel.purity(catalyst.id()), catalyst.purity()));
    }

    private static void checkAssay(String id, double minPurity, double maxPurity,
                                   NeoVesselView vessel, String role, List<String> reasons)
    {
        double purity = vessel.purity(id);
        if (minPurity > 0.0 && purity + PURITY_EPSILON < minPurity)
            reasons.add(String.format(Locale.ROOT, "%s %s purity %.3f below %.3f",
                    role, id, purity, minPurity));
        if (purity > maxPurity + PURITY_EPSILON)
            reasons.add(String.format(Locale.ROOT, "%s %s purity %.3f above %.3f",
                    role, id, purity, maxPurity));
    }

    private static boolean anyOutputPresent(List<Reaction.Amount> outputs, NeoVesselView vessel)
    {
        for (Reaction.Amount output : outputs)
            if (vessel.grams(output.id()) > REACTANT_EPSILON_GRAMS) return true;
        return false;
    }

    private static boolean catalystPresent(NeoVesselView vessel, Reaction.Catalyst catalyst)
    {
        double threshold = Math.max(1e-9, catalyst.grams() * 0.01);
        return vessel.grams(catalyst.id()) > threshold;
    }
}
