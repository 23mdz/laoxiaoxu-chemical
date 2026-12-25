package com.chemical.apparatus;

/**
 * P3b-2 official apparatus interaction special cases.
 *
 * <p>The legacy interaction layer matched a handful of apparatus ids as literal
 * strings without consulting the active catalog. These checks now require the
 * apparatus to exist in the active catalog, so a definition removed by a pack
 * or hidden by the internal P3b-2 official active filter degrades to the
 * generic interaction (no density readout, no pH readout, no burette titration,
 * no dosing funnel, no mortar grinding, no alcohol-lamp toggle or heating)
 * instead of leaking the inactive official apparatus.</p>
 */
public final class ApparatusInteractionRules
{
    private ApparatusInteractionRules()
    {
    }

    private static boolean active(String apparatusId)
    {
        return apparatusId != null && !apparatusId.isEmpty()
                && ApparatusRegistry.get(apparatusId).isPresent();
    }

    /** True for an active {@code alcohol_lamp} definition. */
    public static boolean isAlcoholLamp(String apparatusId)
    {
        return "alcohol_lamp".equals(apparatusId) && active(apparatusId);
    }

    /** True for an active {@code mortar} definition. */
    public static boolean isMortar(String apparatusId)
    {
        return "mortar".equals(apparatusId) && active(apparatusId);
    }

    /** True for an active burette id ({@code burette} or any {@code *_burette}). */
    public static boolean isBurette(String apparatusId)
    {
        return active(apparatusId)
                && (apparatusId.equals("burette") || apparatusId.endsWith("_burette"));
    }

    /** True for an active dropping / pressure-equalising funnel definition. */
    public static boolean isDosingFunnel(String apparatusId)
    {
        return active(apparatusId)
                && ("drop_funnel".equals(apparatusId)
                        || "pressure_equalizing_funnel".equals(apparatusId));
    }

    /** True for an active indicator definition (litmus, phenolphthalein, methyl orange). */
    public static boolean isIndicator(String apparatusId)
    {
        if (!active(apparatusId)) return false;
        return switch (apparatusId)
        {
            case "litmus_paper", "phenolphthalein", "methyl_orange" -> true;
            default -> false;
        };
    }

    /** True for an active hydrometer / saccharimeter definition. */
    public static boolean isDensityInstrument(String apparatusId)
    {
        return active(apparatusId)
                && ("hydrometer".equals(apparatusId) || "saccharimeter".equals(apparatusId));
    }
}
