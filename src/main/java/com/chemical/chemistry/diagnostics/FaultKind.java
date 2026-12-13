package com.chemical.chemistry.diagnostics;

/**
 * V10.1: the four fault families every core device must be able to report.
 *
 * <p>The order is the display order, not a severity order: safety-critical
 * faults (overpressure, poisoning) are surfaced before flow faults by
 * {@link DeviceDiagnostics}. Keep new constants at the end so persisted
 * ordinal data never changes meaning.</p>
 */
public enum FaultKind
{
    /** Head-space pressure above the safe window. */
    OVERPRESSURE,
    /** A pipe, valve or outlet cannot move the material (visible accumulation). */
    BLOCKED,
    /** No feed, empty tank, or no power to run the device. */
    STARVED,
    /** Toxic contents or an exhausted/poisoned catalyst. */
    POISONED
}
