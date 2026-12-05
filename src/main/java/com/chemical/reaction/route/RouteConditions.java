package com.chemical.reaction.route;

import com.chemical.reaction.Reaction;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Environment window of one kinetic step, normalised from a {@link Reaction} or
 * a {@link Reaction.Channel}.
 *
 * <p>The route browser is deliberately independent of the running vessel: it
 * reports the declared window of a step (temperature, pH, pressure, solvents,
 * functional groups, catalyst activity, poisons/regeneration and phase), so a
 * caller can filter candidate routes by the conditions it can actually reach
 * ({@link RouteFilter}). The values are the same ones the engine gates channels
 * with; nothing is invented here.</p>
 *
 * @param minTemperatureC  lower temperature bound, degrees Celsius (inclusive)
 * @param maxTemperatureC  upper temperature bound, degrees Celsius (inclusive)
 * @param minPh            lower pH bound (0..14, inclusive)
 * @param maxPh            upper pH bound (0..14, inclusive)
 * @param minPressureKpa   lower pressure bound, kPa (0 = unconstrained)
 * @param maxPressureKpa   upper pressure bound, kPa ({@link Double#MAX_VALUE} = unconstrained)
 * @param solventIds       declared solvent media (at least one must be present; empty = any)
 * @param functionalGroups substrate functional groups a channel requires (empty = any)
 * @param minCatalystActivity minimum remaining catalyst activity, 0..1
 * @param poisonIds        substances that block the channel while present
 * @param regenerationIds  substances that regenerate the catalyst when a poison is present
 * @param phase            dominant phase the channel requires
 * @param vesselFlags      vessel/apparatus flags the entry needs (e.g. {@code REACTOR})
 */
public record RouteConditions(
        double minTemperatureC,
        double maxTemperatureC,
        double minPh,
        double maxPh,
        double minPressureKpa,
        double maxPressureKpa,
        List<String> solventIds,
        List<String> functionalGroups,
        double minCatalystActivity,
        List<String> poisonIds,
        List<String> regenerationIds,
        Reaction.ChannelConditions.Phase phase,
        List<String> vesselFlags)
{
    /** Neutral window: no declared constraint. */
    public static final RouteConditions NONE = new RouteConditions(
            Reaction.ChannelConditions.MIN_TEMPERATURE_C,
            Reaction.ChannelConditions.MAX_TEMPERATURE_C,
            0.0, 14.0, 0.0, Double.MAX_VALUE,
            List.of(), List.of(), 0.0, List.of(), List.of(),
            Reaction.ChannelConditions.Phase.ANY, List.of());

    public RouteConditions
    {
        solventIds = copy(solventIds);
        functionalGroups = copy(functionalGroups);
        poisonIds = copy(poisonIds);
        regenerationIds = copy(regenerationIds);
        vesselFlags = copy(vesselFlags);
        phase = phase == null ? Reaction.ChannelConditions.Phase.ANY : phase;
        // channels parsed from JSON already clamp to 0..14; a programmatic entry
        // could hand us an inverted window, so normalise instead of trusting it
        minPh = Math.max(0.0, Math.min(minPh, maxPh));
        maxPh = Math.min(14.0, Math.max(minPh, maxPh));
        minTemperatureC = Math.min(minTemperatureC, maxTemperatureC);
    }

    private static List<String> copy(List<String> values)
    {
        return values == null ? List.of() : List.copyOf(values);
    }

    /** Window of a legacy single-channel reaction (no channel-level conditions). */
    public static RouteConditions of(Reaction reaction)
    {
        if (reaction == null) return NONE;
        double minPh = 0.0;
        double maxPh = 14.0;
        double minPressure = 0.0;
        double maxPressure = Double.MAX_VALUE;
        Reaction.Condition condition = reaction.conditions();
        if (condition != null)
        {
            minPh = condition.minPh();
            maxPh = condition.maxPh();
            minPressure = condition.minPressureKpa();
            maxPressure = condition.maxPressureKpa();
        }
        return new RouteConditions(reaction.minTemperature(), reaction.maxTemperature(),
                minPh, maxPh, minPressure, maxPressure,
                List.of(), List.of(), 0.0, List.of(), List.of(),
                Reaction.ChannelConditions.Phase.ANY, reaction.vesselFlags());
    }

    /**
     * Window of one channel: the parent reaction's gross temperature/vessel/pH
     * gates intersected with the channel's own condition block.
     */
    public static RouteConditions ofChannel(Reaction reaction, Reaction.Channel channel)
    {
        if (reaction == null) return NONE;
        Reaction.ChannelConditions conditions = channel == null
                ? Reaction.ChannelConditions.ANY : channel.conditions();
        double minTemperature = Math.max(reaction.minTemperature(), conditions.minTemperature());
        double maxTemperature = Math.min(reaction.maxTemperature(), conditions.maxTemperature());
        Reaction.Condition parentCondition = reaction.conditions();
        double minPh = parentCondition == null ? 0.0 : parentCondition.minPh();
        double maxPh = parentCondition == null ? 14.0 : parentCondition.maxPh();
        // a channel pH window only bites when the channel declares one, but a
        // channel with ANY conditions still inherits the parent window above
        minPh = Math.max(minPh, conditions.minPh());
        maxPh = Math.min(maxPh, conditions.maxPh());
        return new RouteConditions(minTemperature, maxTemperature, minPh, maxPh,
                parentCondition == null ? 0.0 : parentCondition.minPressureKpa(),
                parentCondition == null ? Double.MAX_VALUE : parentCondition.maxPressureKpa(),
                conditions.solventIds(), conditions.functionalGroups(),
                conditions.minCatalystActivity(), conditions.poisonIds(),
                conditions.regenerationIds(), conditions.phase(), reaction.vesselFlags());
    }

    /** True when the step is not open at 298.15 K and atmospheric pressure by declaration. */
    public boolean restricted()
    {
        return restrictsTemperature() || restrictsPh() || restrictsPressure()
                || !solventIds.isEmpty() || !functionalGroups.isEmpty()
                || minCatalystActivity > 0.0 || !poisonIds.isEmpty() || !regenerationIds.isEmpty()
                || phase != Reaction.ChannelConditions.Phase.ANY || !vesselFlags.isEmpty();
    }

    public boolean restrictsTemperature()
    {
        return minTemperatureC > Reaction.ChannelConditions.MIN_TEMPERATURE_C
                || maxTemperatureC < Reaction.ChannelConditions.MAX_TEMPERATURE_C;
    }

    public boolean restrictsPh()
    {
        return minPh > 0.0 || maxPh < 14.0;
    }

    public boolean restrictsPressure()
    {
        return minPressureKpa > 0.0 || maxPressureKpa < Double.MAX_VALUE;
    }

    public boolean allowsTemperature(double temperatureC)
    {
        return temperatureC >= minTemperatureC && temperatureC <= maxTemperatureC;
    }

    public boolean allowsPh(double ph)
    {
        return !restrictsPh() || (ph >= minPh && ph <= maxPh);
    }

    /**
     * Default marker for an unbounded side of a declared window. The console
     * command, JEI and docs use this; the client screen passes a language-aware
     * marker through {@link #summary(String)} instead.
     */
    public static final String UNBOUNDED = "—";

    /**
     * Condition summary in English, used by the console command, JEI and docs.
     * Empty for a step that declares no window at all.
     */
    public String summary()
    {
        return summary(UNBOUNDED);
    }

    /**
     * Condition summary with a caller-supplied marker for an unbounded side
     * (used by the client screen for its localized "no limit" wording).
     *
     * <p>The declared windows use sentinels for an open end
     * ({@link Reaction.ChannelConditions#MIN_TEMPERATURE_C},
     * {@link Double#MAX_VALUE} for temperature, {@code 0} /
     * {@link Double#MAX_VALUE} for pressure). A sentinel must never be printed
     * as a number: {@code Double.MAX_VALUE} would format to a 300-digit value
     * such as {@code 1.797e308} in the GUI and command output. An open side is
     * rendered as the marker instead, e.g. {@code 20..— C}.</p>
     *
     * @param unbounded marker for an open upper/lower bound; blank falls back to {@link #UNBOUNDED}
     */
    public String summary(String unbounded)
    {
        String open = unbounded == null || unbounded.isBlank() ? UNBOUNDED : unbounded;
        List<String> parts = new ArrayList<>();
        if (restrictsTemperature())
            parts.add(range(minTemperatureC, maxTemperatureC,
                    minTemperatureC <= Reaction.ChannelConditions.MIN_TEMPERATURE_C,
                    maxTemperatureC >= Reaction.ChannelConditions.MAX_TEMPERATURE_C, open) + " C");
        if (restrictsPh()) parts.add("pH " + num(minPh) + "-" + num(maxPh));
        if (restrictsPressure())
            parts.add(range(minPressureKpa, maxPressureKpa,
                    minPressureKpa <= 0.0, maxPressureKpa >= Double.MAX_VALUE, open) + " kPa");
        if (!solventIds.isEmpty()) parts.add("solvent " + String.join("/", solventIds));
        if (!functionalGroups.isEmpty())
            parts.add("groups " + String.join("/", functionalGroups));
        if (minCatalystActivity > 0.0)
            parts.add("catalyst activity >= " + num(minCatalystActivity * 100.0) + "%");
        if (!poisonIds.isEmpty())
        {
            String poison = "poison " + String.join("/", poisonIds);
            if (!regenerationIds.isEmpty())
                poison += " (regenerated by " + String.join("/", regenerationIds) + ")";
            parts.add(poison);
        }
        if (phase != Reaction.ChannelConditions.Phase.ANY)
            parts.add("phase " + phase.name().toLowerCase(Locale.ROOT));
        if (!vesselFlags.isEmpty()) parts.add("flags " + String.join("/", vesselFlags));
        return String.join("; ", parts);
    }

    /**
     * Formats one declared range. A finite range keeps the compact
     * {@code min-max} shape; an open side uses {@code min..marker} /
     * {@code marker..max} so temperature and pressure are handled identically.
     */
    private static String range(double min, double max, boolean minUnset, boolean maxUnset,
                                String unbounded)
    {
        if (minUnset && maxUnset) return unbounded;
        if (maxUnset) return num(min) + ".." + unbounded;
        if (minUnset) return unbounded + ".." + num(max);
        return num(min) + "-" + num(max);
    }

    /** Sorted union of every substance id this window mentions. */
    public Set<String> conditionSpecies()
    {
        Set<String> ids = new LinkedHashSet<>();
        ids.addAll(solventIds);
        ids.addAll(poisonIds);
        ids.addAll(regenerationIds);
        return ids;
    }

    private static String num(double value)
    {
        if (value == Math.rint(value) && Math.abs(value) < 1.0e9)
            return Long.toString((long) value);
        return String.format(Locale.ROOT, "%.2f", value);
    }
}
