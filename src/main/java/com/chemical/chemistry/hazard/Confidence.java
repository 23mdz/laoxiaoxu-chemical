package com.chemical.chemistry.hazard;

import java.util.Locale;
import java.util.Optional;

/**
 * Three-state provenance, mirroring the simulation discipline:
 * {@link #LITERATURE} means a hand-written / literature calibrated
 * annotation, {@link #ESTIMATED} means the value was derived by a
 * {@code rules.json} rule, and {@link #UNKNOWN} means no rule matched and the
 * classifier refuses to guess.
 */
public enum Confidence
{
    LITERATURE,
    ESTIMATED,
    UNKNOWN;

    /** Lower-case JSON key, e.g. {@code "estimated"}. */
    public String key()
    {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<Confidence> byKey(String key)
    {
        if (key == null) return Optional.empty();
        String normalized = key.trim().toLowerCase(Locale.ROOT);
        for (Confidence value : values())
            if (value.key().equals(normalized)) return Optional.of(value);
        return Optional.empty();
    }
}
