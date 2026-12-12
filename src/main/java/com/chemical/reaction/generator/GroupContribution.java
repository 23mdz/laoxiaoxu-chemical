package com.chemical.reaction.generator;

import com.chemical.api.Substance;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.species.impl.SpeciesExtras;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * P6b.7: five group contributions with an order-of-magnitude ESTIMATED
 * activation energy / pre-exponential factor.
 *
 * <p>The five groups shipped by the generator are {@code -OH}, {@code -COOH},
 * {@code -NH2}, the ester group and a halogen substituent. The values are
 * engineering estimates for the generator layer, not literature values and not
 * measured data: every non-{@link Confidence#UNKNOWN} estimate is therefore
 * labelled {@link #ESTIMATED} and must never be presented as a measured
 * constant. The class is deliberately small and data-driven: a group is matched
 * only against the functional-group names the substance data declares.</p>
 *
 * <p>{@link #estimate(Substance)} never fabricates a value. A substance without
 * functional-group data, without a supported group, or an unknown substance
 * returns {@link Confidence#UNKNOWN} with {@link Double#NaN} kinetics, so a
 * caller cannot accidentally print a zero as if it were an estimate.</p>
 */
public enum GroupContribution
{
    /** The {@code -OH} group: values are ESTIMATED, not measured. */
    HYDROXYL("HYDROXYL", "-OH", 32.0, 7.0, List.of("hydroxyl", "hydroxide")),
    /** The {@code -COOH} group: values are ESTIMATED, not measured. */
    CARBOXYL("CARBOXYL", "-COOH", 41.0, 5.8, List.of("carboxyl")),
    /** The {@code -NH2} group: values are ESTIMATED, not measured. */
    AMINE("AMINE", "-NH2", 36.0, 6.8, List.of("amine")),
    /** The ester group: values are ESTIMATED, not measured. */
    ESTER("ESTER", "ester", 38.0, 6.0, List.of("ester")),
    /** A halogen substituent: values are ESTIMATED, not measured. */
    HALIDE("HALIDE", "-X", 28.0, 7.2, List.of("halo", "halide"));

    /** Provenance label of every non-UNKNOWN estimate this class produces. */
    public static final String ESTIMATED = "ESTIMATED";
    /** Provenance label of an estimate that could not be produced. */
    public static final String UNKNOWN = "UNKNOWN";

    /** Confidence of an estimate: author-labelled estimate or no data at all. */
    public enum Confidence
    {
        /** A group-contribution estimate; order-of-magnitude only. */
        ESTIMATED,
        /** No supported functional-group data; no value is fabricated. */
        UNKNOWN
    }

    /**
     * Result of one estimate.
     *
     * @param confidence  {@link Confidence#ESTIMATED} or {@link Confidence#UNKNOWN}
     * @param label       {@value #ESTIMATED} or {@value #UNKNOWN}
     * @param eaKj        estimated activation energy, kJ/mol ({@code NaN} when UNKNOWN)
     * @param log10K0     estimated base-10 pre-exponential logarithm ({@code NaN} when UNKNOWN)
     * @param matchedGroups group ids that contributed, deterministic order
     * @param reason      why the estimate is UNKNOWN, empty when ESTIMATED
     */
    public record Estimate(
            Confidence confidence,
            String label,
            double eaKj,
            double log10K0,
            List<GroupContribution> matchedGroups,
            String reason)
    {
        public Estimate
        {
            if (confidence == null) throw new IllegalArgumentException("confidence is required");
            label = label == null || label.isBlank() ? UNKNOWN : label;
            matchedGroups = matchedGroups == null ? List.of() : List.copyOf(matchedGroups);
            reason = reason == null ? "" : reason;
        }

        public boolean known()
        {
            return confidence == Confidence.ESTIMATED;
        }

        /** True when this estimate may be shown as a number. */
        public boolean hasValues()
        {
            return known() && Double.isFinite(eaKj) && Double.isFinite(log10K0);
        }

        /** Group ids that contributed, e.g. {@code ["HYDROXYL","CARBOXYL"]}. */
        public List<String> matchedGroupIds()
        {
            List<String> ids = new ArrayList<>(matchedGroups.size());
            for (GroupContribution group : matchedGroups) ids.add(group.id());
            return List.copyOf(ids);
        }

        /** One-line provenance summary used by the command and the docs. */
        public String summary()
        {
            if (!known())
                return UNKNOWN + " (" + reason + ")";
            return String.format(Locale.ROOT, "%s: Ea=%.1f kJ/mol, log10(k0)=%.1f over %s",
                    ESTIMATED, eaKj, log10K0, String.join(", ", matchedGroupIds()));
        }
    }

    private static final Estimate NO_DATA =
            new Estimate(Confidence.UNKNOWN, UNKNOWN, Double.NaN, Double.NaN, List.of(),
                    "no functional-group data");

    private final String id;
    private final String display;
    private final double eaKj;
    private final double log10K0;
    private final List<String> aliases;

    GroupContribution(String id, String display, double eaKj, double log10K0, List<String> aliases)
    {
        this.id = id;
        this.display = display;
        this.eaKj = eaKj;
        this.log10K0 = log10K0;
        this.aliases = List.copyOf(aliases);
    }

    /** Stable upper-case group id, e.g. {@code "HYDROXYL"}. */
    public String id()
    {
        return id;
    }

    /** Human-readable group formula, e.g. {@code "-OH"}. */
    public String display()
    {
        return display;
    }

    /** Estimated activation-energy contribution, kJ/mol (ESTIMATED, not measured). */
    public double eaKj()
    {
        return eaKj;
    }

    /** Estimated base-10 pre-exponential logarithm (ESTIMATED, not measured). */
    public double log10K0()
    {
        return log10K0;
    }

    /** Functional-group names of the substance data this group matches. */
    public List<String> aliases()
    {
        return aliases;
    }

    /** True when the data functional-group name names this contribution. */
    public boolean matches(String functionalGroup)
    {
        if (functionalGroup == null) return false;
        String token = functionalGroup.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        for (String alias : aliases)
            if (alias.equals(token)) return true;
        return id.toLowerCase(Locale.ROOT).equals(token);
    }

    /** Contributions recognised in the given functional-group names, enum order. */
    public static List<GroupContribution> matching(List<String> functionalGroups)
    {
        if (functionalGroups == null || functionalGroups.isEmpty()) return List.of();
        Set<GroupContribution> matched = new LinkedHashSet<>();
        for (GroupContribution group : values())
            for (String functionalGroup : functionalGroups)
                if (group.matches(functionalGroup))
                {
                    matched.add(group);
                    break;
                }
        return List.copyOf(matched);
    }

    /**
     * Estimates the kinetics of the substance from its declared functional
     * groups.
     *
     * <p>Uses the P3 species extras of the registry. A legacy-only substance has
     * no functional-group data, so it returns {@link Confidence#UNKNOWN}: the
     * generator never invents a group from the id or the formula.</p>
     */
    public static Estimate estimate(Substance substance)
    {
        if (substance == null)
            return new Estimate(Confidence.UNKNOWN, UNKNOWN, Double.NaN, Double.NaN, List.of(),
                    "no substance");
        Optional<SpeciesExtras> extras = SubstanceManager.extras(substance.id());
        if (extras.isEmpty())
            return new Estimate(Confidence.UNKNOWN, UNKNOWN, Double.NaN, Double.NaN, List.of(),
                    "no species data for " + substance.id());
        return estimate(extras.get().functionalGroups());
    }

    /** Estimates the kinetics from explicit data functional-group names. */
    public static Estimate estimate(List<String> functionalGroups)
    {
        if (functionalGroups == null || functionalGroups.isEmpty()) return NO_DATA;
        List<GroupContribution> matched = matching(functionalGroups);
        if (matched.isEmpty())
            return new Estimate(Confidence.UNKNOWN, UNKNOWN, Double.NaN, Double.NaN, List.of(),
                    "no supported group among " + functionalGroups);
        double ea = 0.0;
        double logK0 = 0.0;
        for (GroupContribution group : matched)
        {
            ea += group.eaKj;
            logK0 += group.log10K0;
        }
        return new Estimate(Confidence.ESTIMATED, ESTIMATED, ea, logK0, matched, "");
    }

    /** The shared "no functional-group data" UNKNOWN estimate. */
    public static Estimate noData()
    {
        return NO_DATA;
    }
}
