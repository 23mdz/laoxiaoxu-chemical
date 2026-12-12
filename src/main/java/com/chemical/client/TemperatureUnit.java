package com.chemical.client;

import java.util.Locale;
import java.util.Optional;

/**
 * V3.2: the temperature scale a client shows its readouts in.
 *
 * <p>The simulation is Kelvin based ({@code temperatureK()} in the balance
 * snapshot) while the container interface still reports its temperature in
 * degrees Celsius. This enum is the single place that knows both conversions
 * and the display precision of each scale:</p>
 *
 * <pre>
 * K    2 decimals  (273.15 K is the triple point of water)
 * °C   1 decimal   (the historical gauge/panel wording)
 * °F   1 decimal   (32 °F at 0 °C)
 * </pre>
 *
 * <p>Pure Java, no Minecraft: {@link UnitPreferences} and its JUnit test share
 * these conversions without a client.</p>
 */
public enum TemperatureUnit
{
    /** Kelvin, the simulation's native scale. */
    KELVIN("k", "K", 2),
    /** Degrees Celsius, the historical readout and the default. */
    CELSIUS("c", "\u00b0C", 1),
    /** Degrees Fahrenheit, US customary. */
    FAHRENHEIT("f", "\u00b0F", 1);

    private static final double KELVIN_OFFSET_CELSIUS = 273.15;
    private static final double FAHRENHEIT_FACTOR = 9.0 / 5.0;
    private static final double FAHRENHEIT_OFFSET = 459.67;

    private final String id;
    private final String label;
    private final int decimals;

    TemperatureUnit(String id, String label, int decimals)
    {
        this.id = id;
        this.label = label;
        this.decimals = decimals;
    }

    /** Stable lower-case id written to the client options file ({@code k/c/f}). */
    public String id()
    {
        return id;
    }

    /** Unit suffix used in every rendered readout ({@code K}, {@code °C}, {@code °F}). */
    public String label()
    {
        return label;
    }

    /** Default display precision of this scale. */
    public int decimals()
    {
        return decimals;
    }

    /** Converts a temperature from the simulation's Kelvin scale to this unit. */
    public double fromKelvin(double kelvin)
    {
        return switch (this)
        {
            case KELVIN -> kelvin;
            case CELSIUS -> kelvin - KELVIN_OFFSET_CELSIUS;
            case FAHRENHEIT -> kelvin * FAHRENHEIT_FACTOR - FAHRENHEIT_OFFSET;
        };
    }

    /** Converts a value in this unit back to Kelvin. */
    public double toKelvin(double value)
    {
        return switch (this)
        {
            case KELVIN -> value;
            case CELSIUS -> value + KELVIN_OFFSET_CELSIUS;
            case FAHRENHEIT -> (value + FAHRENHEIT_OFFSET) / FAHRENHEIT_FACTOR;
        };
    }

    /**
     * Converts a temperature <em>difference</em> given in degrees Celsius to
     * this unit. A hysteresis/offset scales with the unit but has no offset of
     * its own (a 2 °C hysteresis is a 3.6 °F hysteresis, not 35.6 °F).
     */
    public double deltaFromCelsius(double deltaCelsius)
    {
        return this == FAHRENHEIT ? deltaCelsius * FAHRENHEIT_FACTOR : deltaCelsius;
    }

    /**
     * Parses a user/options value: {@code k}, {@code c} or {@code f}, plus the
     * long forms {@code kelvin}/{@code celsius}/{@code fahrenheit}. Case and a
     * leading degree sign are ignored; null, blank and anything else are
     * rejected so a bad input can never silently change the display.
     */
    public static Optional<TemperatureUnit> parse(String text)
    {
        if (text == null) return Optional.empty();
        String value = text.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("\u00b0")) value = value.substring(1).trim();
        return switch (value)
        {
            case "k", "kelvin" -> Optional.of(KELVIN);
            case "c", "celsius" -> Optional.of(CELSIUS);
            case "f", "fahrenheit" -> Optional.of(FAHRENHEIT);
            default -> Optional.empty();
        };
    }
}
