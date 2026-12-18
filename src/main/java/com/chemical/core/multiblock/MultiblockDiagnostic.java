package com.chemical.core.multiblock;

import javax.annotation.Nullable;

/**
 * One multiblock diagnostic (load report, structure check or runtime warning).
 *
 * <p>The code is stable and drives the UI translation key
 * {@code chemical.multiblock.diag.<code>}; the message is the English fallback
 * that also names the expected/actual block. {@code local} is the position in
 * pattern space, {@code world} the resolved world position when one exists.</p>
 */
public record MultiblockDiagnostic(Severity severity, String code, String message,
                                   @Nullable LocalPos local, @Nullable LocalPos world)
{
    public enum Severity
    {
        ERROR,
        WARNING,
        INFO
    }

    public MultiblockDiagnostic
    {
        if (severity == null) throw new IllegalArgumentException("severity");
        if (code == null || code.isBlank()) throw new IllegalArgumentException("code");
        message = message == null ? "" : message;
    }

    public static MultiblockDiagnostic error(String code, String message)
    {
        return new MultiblockDiagnostic(Severity.ERROR, code, message, null, null);
    }

    public static MultiblockDiagnostic warning(String code, String message)
    {
        return new MultiblockDiagnostic(Severity.WARNING, code, message, null, null);
    }

    public static MultiblockDiagnostic error(String code, String message,
                                             @Nullable LocalPos local, @Nullable LocalPos world)
    {
        return new MultiblockDiagnostic(Severity.ERROR, code, message, local, world);
    }

    public boolean isError()
    {
        return severity == Severity.ERROR;
    }
}
