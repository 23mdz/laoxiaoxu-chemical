package com.chemical.client;

import java.util.Locale;
import java.util.Optional;

/**
 * V3.2: the pressure unit a client shows its readouts in.
 *
 * <p>Pressure is carried canonically in kilopascals everywhere in the mod
 * ({@code PressureModel.pressureKpa}, {@code pressurePa / 1000}), so this enum
 * converts from kPa and owns the display precision of each unit:</p>
 *
 * <pre>
 * kPa  0 decimals (the historical gauge wording, e.g. 101 kPa)
 * bar  3 decimals (1 bar = 100 kPa)
 * atm  3 decimals (1 atm = 101.325 kPa)
 * </pre>
 *
 * <p>Pure Java, no Minecraft: {@link UnitPreferences} and its JUnit test share
 * these conversions without a client.</p>
 */
public enum PressureUnit
{
    /** Kilopascals, the simulation's native pressure unit and the default. */
    KPA("kpa", "kPa", 0, 1.0),
    /** Bar: 1 bar = 100 kPa. */
    BAR("bar", "bar", 3, 100.0),
    /** Standard atmosphere: 1 atm = 101.325 kPa. */
    ATM("atm", "atm", 3, 101.325);

    private final String id;
    private final String label;
    private final int decimals;
    private final double kpaPerUnit;

    PressureUnit(String id, String label, int decimals, double kpaPerUnit)
    {
        this.id = id;
        this.label = label;
        this.decimals = decimals;
        this.kpaPerUnit = kpaPerUnit;
    }

    /** Stable lower-case id written to the client options file ({@code kpa/bar/atm}). */
    public String id()
    {
        return id;
    }

    /** Unit suffix used in every rendered readout. */
    public String label()
    {
        return label;
    }

    /** Default display precision of this unit. */
    public int decimals()
    {
        return decimals;
    }

    /** Converts a pressure from kilopascals to this unit. */
    public double fromKpa(double kpa)
    {
        return kpa / kpaPerUnit;
    }

    /** Converts a value in this unit back to kilopascals. */
    public double toKpa(double value)
    {
        return value * kpaPerUnit;
    }

    /**
     * Parses a user/options value: {@code kpa}, {@code bar} or {@code atm}.
     * Case is ignored; null, blank and anything else are rejected so a bad
     * input can never silently change the display.
     */
    public static Optional<PressureUnit> parse(String text)
    {
        if (text == null) return Optional.empty();
        return switch (text.trim().toLowerCase(Locale.ROOT))
        {
            case "kpa" -> Optional.of(KPA);
            case "bar" -> Optional.of(BAR);
            case "atm" -> Optional.of(ATM);
            default -> Optional.empty();
        };
    }
}
