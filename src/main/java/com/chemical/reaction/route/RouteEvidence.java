package com.chemical.reaction.route;

/**
 * V16 scientific-credibility axis of one route step or a whole route.
 *
 * <p>The four classes mirror V15's template evidence axis. For a route step the
 * bundled Gibbs formation table is the only thermodynamic source: a step where
 * every participant has a LITERATURE formation value is LITERATURE, a step with
 * partial literature or complete non-literature formation data is
 * DATA_SUPPORTED, and a step with no supporting formation data is ESTIMATED.
 * UNKNOWN means the evidence could not be determined at all (for example the
 * table is unavailable or a caller-supplied resolver says so) and is never
 * upgraded to a stronger class. It carries zero credibility weight in the route
 * score.</p>
 */
public enum RouteEvidence
{
    /** Every participant has a literature formation value. */
    LITERATURE(1.0, 3),
    /** Partial literature evidence, or complete sourced/estimated formation data. */
    DATA_SUPPORTED(0.75, 2),
    /** No formation support: the step rests on the authored game reaction only. */
    ESTIMATED(0.5, 1),
    /** Evidence could not be determined; never rendered as a known value. */
    UNKNOWN(0.0, 0);

    private final double weight;
    private final int rank;

    RouteEvidence(double weight, int rank)
    {
        this.weight = weight;
        this.rank = rank;
    }

    /** Credibility contribution in 0..1 used by {@link RouteSearch}. */
    public double weight()
    {
        return weight;
    }

    /** Stronger evidence has a higher rank; UNKNOWN is always 0. */
    public int rank()
    {
        return rank;
    }

    /** Stable token used in command/report output. */
    public String token()
    {
        return name();
    }

    /** The weaker of two classes: a route is only as credible as its weakest step. */
    public static RouteEvidence weakest(RouteEvidence first, RouteEvidence second)
    {
        if (first == null) return second == null ? UNKNOWN : second;
        if (second == null) return first;
        return first.rank <= second.rank ? first : second;
    }

    /** Resolves an exact token; null when absent or not one of the four classes. */
    public static RouteEvidence fromToken(String value)
    {
        if (value == null || value.isBlank()) return null;
        String token = value.trim().toUpperCase(java.util.Locale.ROOT);
        for (RouteEvidence evidence : values())
            if (evidence.name().equals(token)) return evidence;
        return null;
    }
}
