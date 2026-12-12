package com.chemical.chemistry;

/**
 * P4.2 volumetric reading tiers of the metrology family.
 *
 * <p>The pour chooser accepts any millilitre value, but a real measuring
 * instrument can only hold a reading to its own graduation. The tier used here
 * is the coarse-to-fine chain the plan asks for: a graduated cylinder is read
 * to about five millilitres, a pipette to a tenth, a burette to a hundredth.
 * A plain bottle or beaker has no tier and pours the requested volume exactly,
 * so only the three instruments below change behaviour.</p>
 *
 * <p>{@link #quantize(double)} rounds a requested volume to the nearest
 * graduation of the tier. A positive request never collapses to zero: the
 * smallest readable volume is one graduation, so a 2 mL request through a
 * cylinder becomes a single 5 mL mark instead of an unreadable drop. The
 * deviation from the request therefore always stays strictly below
 * {@link #toleranceMl()}, which is what the tier's error budget promises
 * ({@code CYLINDER} 5 mL, {@code PIPETTE} 0.1 mL, {@code BURETTE} 0.02 mL).</p>
 */
public enum MeasurementPrecision
{
    /** Coarse graduated glassware: graduated test tube / measuring cylinder. */
    CYLINDER(5.0),
    /** Precise pipette: volumetric, graduated or one-mark. */
    PIPETTE(0.1),
    /** Micro glassware: every burette variant (acid, alkali, micro, semimicro). */
    BURETTE(0.02);

    private final double toleranceMl;

    MeasurementPrecision(double toleranceMl)
    {
        this.toleranceMl = toleranceMl;
    }

    /** Maximum deviation in millilitres from the requested volume. */
    public double toleranceMl()
    {
        return toleranceMl;
    }

    /** One graduation: the smallest readable (and deliverable) step. */
    public double graduationMl()
    {
        return toleranceMl;
    }

    /**
     * Rounds a requested volume to the nearest graduation of this tier,
     * clamped to at least one graduation for any positive request. Returns
     * {@code 0} for zero/negative/non-finite input, so the caller can treat
     * the result as "nothing to measure".
     */
    public double quantize(double millilitres)
    {
        if (!Double.isFinite(millilitres) || millilitres <= 0.0) return 0.0;
        double graduations = Math.max(1.0, Math.round(millilitres / toleranceMl));
        return graduations * toleranceMl;
    }

    /**
     * Tier of the apparatus held while pouring, or {@code null} when the item
     * is not one of the metrology instruments (a bottle, a beaker, a bare
     * hand). Family suffixes cover data-pack variants such as
     * {@code custom_pipette} without changing this table.
     */
    public static MeasurementPrecision forApparatus(String apparatusId)
    {
        if (apparatusId == null || apparatusId.isEmpty()) return null;
        if ("burette".equals(apparatusId) || apparatusId.endsWith("_burette")) return BURETTE;
        if ("pipette".equals(apparatusId) || apparatusId.endsWith("_pipette")) return PIPETTE;
        if ("measuring_cylinder".equals(apparatusId) || apparatusId.endsWith("_cylinder")
                || "measuring_cup".equals(apparatusId) || "graduated_tube".equals(apparatusId))
            return CYLINDER;
        return null;
    }
}
