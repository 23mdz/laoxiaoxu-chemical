package com.chemical.client;

import java.util.Locale;
import java.util.Optional;

/**
 * V10.2/17.2: the two disclosure layers of every readout.
 *
 * <p>{@link #HUMAN} is the default: the preferred temperature/pressure unit
 * with the historical precision, so a player who never opens the settings sees
 * the familiar numbers. {@link #NERD} keeps the same canonical readings (the
 * container's Celsius/Kelvin temperature and the kPa pressure) but renders the
 * SI base values with more digits for players who want to compare against the
 * simulation.</p>
 *
 * <p>Pure Java: the enum owns no Minecraft state, so the switch can be parsed,
 * persisted and tested without a client. The label keys
 * ({@code chemical.units.human} / {@code chemical.units.nerd}) live in both
 * shipped languages.</p>
 */
public enum DisplayMode
{
    /** Plain-language layer: preferred units, historical precision. */
    HUMAN("human"),
    /** Numeric SI layer: Kelvin and kPa, extra digits. */
    NERD("nerd");

    private final String id;

    DisplayMode(String id)
    {
        this.id = id;
    }

    /** Stable id used by the options file ({@code display=human|nerd}). */
    public String id()
    {
        return id;
    }

    /** Language key of the human-readable mode name. */
    public String labelKey()
    {
        return "chemical.units." + id;
    }

    /** True for the default plain-language layer. */
    public boolean human()
    {
        return this == HUMAN;
    }

    /** Parses {@code human}/{@code nerd}; unknown or null is empty. */
    public static Optional<DisplayMode> parse(String text)
    {
        if (text == null) return Optional.empty();
        String normalized = text.trim().toLowerCase(Locale.ROOT);
        for (DisplayMode mode : values())
            if (mode.id.equals(normalized)) return Optional.of(mode);
        return Optional.empty();
    }

    /** Parses a persisted value, falling back to {@link #HUMAN}. */
    public static DisplayMode fromId(String text)
    {
        return parse(text).orElse(HUMAN);
    }
}
