package com.chemical.core.thermo.impl;

/**
 * A bubble/dew/flash solve had no solution inside the declared data range, or
 * the numerical solver failed. The requested operating point is reported; it is
 * never clamped to the edge of the validity range.
 */
public final class VleConvergenceException extends ThermoException
{
    private static final long serialVersionUID = 1L;

    public VleConvergenceException(String message)
    {
        super(message);
    }
}
