package com.chemical.chemistry.diagnostics;

/** Severity of a device status row. */
public enum Severity
{
    OK,
    WARNING,
    CRITICAL;

    /** Safety readings must never be hidden behind a disclosure level. */
    public boolean safetyCritical()
    {
        return this == CRITICAL;
    }
}
