package com.chemical.chemistry.diagnostics;

/**
 * V10.1: the eight core devices that speak the same status language.
 *
 * <p>These are the devices a player can build and operate directly. The
 * roaster and the continuous process blocks reuse the same diagnostic
 * vocabulary through {@link DeviceKind#fromApparatusId(String)} where an
 * apparatus id is available, but only these eight get the fixed 4x8 matrix in
 * the V10 acceptance tests.</p>
 */
public enum DeviceKind
{
    REACTOR("reactor"),
    PUMP("pump"),
    COOLING_JACKET("cooling_jacket"),
    HEATING_MANTLE("heating_mantle"),
    COMPRESSOR("compressor"),
    ABSORBER("absorber"),
    GAS_SEPARATOR("gas_separator"),
    ELECTROLYZER("electrolyzer");

    private final String id;

    DeviceKind(String id)
    {
        this.id = id;
    }

    /** Stable id used by lang keys and tests. */
    public String id()
    {
        return id;
    }

    /** Resolves a block/apparatus id; unknown or null falls back to {@link #REACTOR}. */
    public static DeviceKind fromApparatusId(String apparatusId)
    {
        if (apparatusId != null)
        {
            for (DeviceKind kind : values())
            {
                if (kind.id.equals(apparatusId)) return kind;
            }
        }
        return REACTOR;
    }
}
