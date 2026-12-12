package com.chemical.chemistry.hazard;

/**
 * The complete hazard assessment the classifier produces for one substance:
 * four game-severity levels (0..5, or {@link #UNKNOWN_LEVEL}), the toxic
 * class, the dominant exposure route and the provenance of the result.
 *
 * <p>This is the V1.1 output shape. It deliberately does not carry the
 * effect-curve parameters; {@code HazardRegistry} keeps those and the
 * severity is looked up from the level.</p>
 *
 * @param corrosiveLevel GHS05 severity, 0..5 or {@link #UNKNOWN_LEVEL}
 * @param flammableLevel GHS02 severity, 0..5 or {@link #UNKNOWN_LEVEL}
 * @param toxicLevel     GHS06 severity, 0..5 or {@link #UNKNOWN_LEVEL}
 * @param reactiveLevel  GHS03 / water-reactive severity, 0..5 or {@link #UNKNOWN_LEVEL}
 * @param toxicClass     kind of toxic effect; {@link ToxicClass#UNKNOWN} when not classified
 * @param route          dominant exposure route; {@link Route#UNKNOWN} when not classified
 * @param confidence     {@link Confidence#LITERATURE} (handwritten),
 *                       {@link Confidence#ESTIMATED} (rule) or
 *                       {@link Confidence#UNKNOWN} (no rule matched)
 */
public record HazardAssessment(int corrosiveLevel, int flammableLevel, int toxicLevel, int reactiveLevel,
                               ToxicClass toxicClass, Route route, Confidence confidence)
{
    /** Numeric level meaning "not classified"; never silently coerced to 0. */
    public static final int UNKNOWN_LEVEL = -1;
    /** Highest game severity, shared with the effect table. */
    public static final int MAX_LEVEL = 5;

    /** The all-unknown result, used when a substance or rule is missing. */
    public static final HazardAssessment UNKNOWN = new HazardAssessment(
            UNKNOWN_LEVEL, UNKNOWN_LEVEL, UNKNOWN_LEVEL, UNKNOWN_LEVEL,
            ToxicClass.UNKNOWN, Route.UNKNOWN, Confidence.UNKNOWN);

    public HazardAssessment
    {
        checkLevel("corrosive", corrosiveLevel);
        checkLevel("flammable", flammableLevel);
        checkLevel("toxic", toxicLevel);
        checkLevel("reactive", reactiveLevel);
        toxicClass = toxicClass == null ? ToxicClass.UNKNOWN : toxicClass;
        route = route == null ? Route.UNKNOWN : route;
        confidence = confidence == null ? Confidence.UNKNOWN : confidence;
    }

    /** True when the classifier had no rule / no handwritten annotation. */
    public boolean isUnknown()
    {
        return confidence == Confidence.UNKNOWN;
    }

    /** True when at least one dimension was actually classified. */
    public boolean isKnown()
    {
        return !isUnknown();
    }

    /**
     * Sum of the four levels, counting unknown dimensions as 0. Used by the
     * SELFTEST anchor table ("总和") so one number catches a level regression.
     */
    public int levelSum()
    {
        return Math.max(0, corrosiveLevel) + Math.max(0, flammableLevel)
                + Math.max(0, toxicLevel) + Math.max(0, reactiveLevel);
    }

    /** Lower-case JSON key for the class, e.g. {@code "corrosive_gas"}. */
    public String toxicClassKey()
    {
        return toxicClass.key();
    }

    /** Lower-case JSON key for the route, e.g. {@code "inhale"}. */
    public String routeKey()
    {
        return route.key();
    }

    /** Lower-case JSON key for the confidence, e.g. {@code "estimated"}. */
    public String confidenceKey()
    {
        return confidence.key();
    }

    private static void checkLevel(String field, int level)
    {
        if (level < UNKNOWN_LEVEL || level > MAX_LEVEL)
            throw new IllegalArgumentException("hazard assessment '" + field
                    + "' level must be " + UNKNOWN_LEVEL + ".." + MAX_LEVEL + ", got " + level);
    }
}
