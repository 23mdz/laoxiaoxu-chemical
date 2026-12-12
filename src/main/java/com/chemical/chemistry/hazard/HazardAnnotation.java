package com.chemical.chemistry.hazard;

/**
 * Optional hand-written hazard annotation (the 40 seed entries in
 * {@code data/chemical/hazards.json}). Every field may be {@code null}:
 * null means "the handwritten data does not say", and only that field falls
 * back to the rule classifier. A non-null field always wins over a rule.
 *
 * <p>Levels accept 0..5 or {@link HazardAssessment#UNKNOWN_LEVEL}.</p>
 *
 * @param corrosiveLevel handwritten corrosive level, or null
 * @param flammableLevel handwritten flammable level, or null
 * @param toxicLevel     handwritten toxic level, or null
 * @param reactiveLevel  handwritten reactive level, or null
 * @param toxicClass     handwritten toxic class, or null
 * @param route          handwritten exposure route, or null
 */
public record HazardAnnotation(Integer corrosiveLevel, Integer flammableLevel,
                               Integer toxicLevel, Integer reactiveLevel,
                               ToxicClass toxicClass, Route route)
{
    public HazardAnnotation
    {
        checkLevel("corrosive", corrosiveLevel);
        checkLevel("flammable", flammableLevel);
        checkLevel("toxic", toxicLevel);
        checkLevel("reactive", reactiveLevel);
    }

    /** True when the annotation carries no information at all. */
    public boolean isEmpty()
    {
        return corrosiveLevel == null && flammableLevel == null && toxicLevel == null
                && reactiveLevel == null && toxicClass == null && route == null;
    }

    /** Convenience factory for a full four-level annotation. */
    public static HazardAnnotation levels(int corrosive, int flammable, int toxic, int reactive)
    {
        return new HazardAnnotation(corrosive, flammable, toxic, reactive, null, null);
    }

    private static void checkLevel(String field, Integer level)
    {
        if (level == null) return;
        if (level < HazardAssessment.UNKNOWN_LEVEL || level > HazardAssessment.MAX_LEVEL)
            throw new IllegalArgumentException("handwritten hazard '" + field
                    + "' level must be " + HazardAssessment.UNKNOWN_LEVEL + ".."
                    + HazardAssessment.MAX_LEVEL + ", got " + level);
    }
}
