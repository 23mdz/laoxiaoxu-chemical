package com.chemical.chemistry.hazard;

import java.util.Locale;
import java.util.Optional;

/**
 * The primary exposure route of a hazard, used by the effect dispatcher
 * (inhalation cloud vs contact burn vs ingestion poison).
 */
public enum Route
{
    INHALE,
    CONTACT,
    INGEST,
    /** No rule / no handwritten route: do not guess. */
    UNKNOWN;

    /** Lower-case JSON key, e.g. {@code "inhale"}. */
    public String key()
    {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Accepts the canonical keys plus the long forms used in SDS prose. */
    public static Optional<Route> byKey(String key)
    {
        if (key == null) return Optional.empty();
        String normalized = key.trim().toLowerCase(Locale.ROOT);
        for (Route value : values())
            if (value.key().equals(normalized)) return Optional.of(value);
        return switch (normalized)
        {
            case "inhalation", "breathing", "respiratory" -> Optional.of(INHALE);
            case "dermal", "skin", "skin_contact", "touch" -> Optional.of(CONTACT);
            case "oral", "ingestion", "swallowed" -> Optional.of(INGEST);
            default -> Optional.empty();
        };
    }
}
