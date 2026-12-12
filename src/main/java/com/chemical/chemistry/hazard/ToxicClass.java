package com.chemical.chemistry.hazard;

import java.util.Locale;
import java.util.Optional;

/**
 * The six toxic classes used by the hazard classifier (task V1.1 / 1.2).
 *
 * <p>These are game abstractions, not a replacement for the GHS pictograms:
 * the four numeric dimensions from {@code HazardRegistry} keep carrying the
 * severity, while this class carries the <em>kind</em> of toxic effect so the
 * effect dispatcher can pick the right cure / message. {@link #UNKNOWN} means
 * "the classifier has no honest answer"; it is never guessed.</p>
 */
public enum ToxicClass
{
    /** Halogen / hydrogen-halide gases: Cl2, HCl, HBr (GHS05 + GHS06). */
    CORROSIVE_GAS,
    /** Oxygen-displacing or cytochrome-blocking gases: CO, HCN, H2S. */
    ASPHYXIANT,
    /** Organophosphate cholinesterase inhibitors (game abstraction). */
    NERVE_AGENT,
    /** High-fluoride species: HF and its salts. */
    FLUORIDE,
    /** Airway/lung irritants: SO2, NO2, phosgene, ammonia. */
    PULMONARY_IRRITANT,
    /** Systemic poisons that hurt organs rather than one exposure route: benzene, methanol, aniline. */
    SYSTEMIC_POISON,
    /** No rule / no handwritten class: do not guess. */
    UNKNOWN;

    /** Lower-case JSON key, e.g. {@code "corrosive_gas"}. */
    public String key()
    {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<ToxicClass> byKey(String key)
    {
        if (key == null) return Optional.empty();
        String normalized = key.trim().toLowerCase(Locale.ROOT);
        for (ToxicClass value : values())
            if (value.key().equals(normalized)) return Optional.of(value);
        return Optional.empty();
    }
}
