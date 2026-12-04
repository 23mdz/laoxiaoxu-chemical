package com.chemical.core.unitop.impl;

/**
 * Internal, package-private failure used by the shared helpers. Each device
 * converts it to a {@code FlowsheetApi.DeviceException} carrying the same
 * diagnostic code; the helper layer never lets it escape the package.
 */
final class UnitOpException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    private final String diagnosticCode;

    UnitOpException(String diagnosticCode, String message)
    {
        super(message);
        this.diagnosticCode = diagnosticCode;
    }

    UnitOpException(String diagnosticCode, String message, Throwable cause)
    {
        super(message, cause);
        this.diagnosticCode = diagnosticCode;
    }

    String diagnosticCode()
    {
        return diagnosticCode;
    }
}
