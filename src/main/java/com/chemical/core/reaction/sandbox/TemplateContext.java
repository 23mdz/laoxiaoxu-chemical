package com.chemical.core.reaction.sandbox;

/**
 * Immutable inputs of one enumeration pass: what is in the vessel, what each
 * species is capable of, the safety limits and the process conditions.
 *
 * <p>The context is the only place where ambient conditions enter a template,
 * so templates stay pure functions of their match and this context.</p>
 *
 * @param inventory    species amounts at the enumeration instant
 * @param capabilities authored capability catalog used to fill slots
 * @param limits       candidate bound for this pass
 * @param temperatureK ambient temperature, kelvin
 * @param pressurePa   ambient pressure, pascal
 */
public record TemplateContext(
        InventorySnapshot inventory,
        CapabilityCatalog capabilities,
        NetworkLimits limits,
        double temperatureK,
        double pressurePa)
{
    public static final double STANDARD_TEMPERATURE_K = 298.15;
    public static final double STANDARD_PRESSURE_PA = 101325.0;

    public TemplateContext
    {
        if (inventory == null)
            throw new IllegalArgumentException("inventory snapshot is required");
        if (capabilities == null)
            throw new IllegalArgumentException("capability catalog is required");
        if (limits == null)
            throw new IllegalArgumentException("network limits are required");
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new IllegalArgumentException("temperatureK must be finite and positive, got " + temperatureK);
        if (!Double.isFinite(pressurePa) || pressurePa < 0.0)
            throw new IllegalArgumentException("pressurePa must be finite and non-negative, got " + pressurePa);
    }

    /** Standard conditions with the default candidate cap. */
    public static TemplateContext of(InventorySnapshot inventory, CapabilityCatalog capabilities)
    {
        return of(inventory, capabilities, NetworkLimits.DEFAULT);
    }

    /** Standard temperature/pressure with an explicit candidate cap. */
    public static TemplateContext of(InventorySnapshot inventory, CapabilityCatalog capabilities,
                                     NetworkLimits limits)
    {
        return new TemplateContext(inventory, capabilities, limits,
                STANDARD_TEMPERATURE_K, STANDARD_PRESSURE_PA);
    }
}
