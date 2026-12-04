package com.chemical.core.thermo.impl;

/**
 * Base class for explicit thermodynamics failures. Core code must never hide a
 * missing property or a non-converged VLE solve behind a default value; every
 * failure that is triggered by data or by the requested operating point is a
 * {@code ThermoException}.
 */
public class ThermoException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    public ThermoException(String message)
    {
        super(message);
    }

    public ThermoException(String message, Throwable cause)
    {
        super(message, cause);
    }
}
