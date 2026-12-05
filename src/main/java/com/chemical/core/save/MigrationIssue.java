package com.chemical.core.save;

import java.util.Objects;

/**
 * One bounded diagnostic produced while migrating a tag.
 *
 * @param severity  {@link Severity#WARNING} keeps the migration usable,
 *                  {@link Severity#ERROR} means the tag must not be committed
 * @param code      stable machine-readable code ("FUTURE_VERSION", "STEP_FAILED", ...)
 * @param step      migration step label, or an empty string for schema-level issues
 * @param detail    short human-readable detail, truncated by the registry
 */
public record MigrationIssue(Severity severity, String code, String step, String detail)
{
    /** Longest detail stored in a report (log lines must stay bounded). */
    public static final int MAX_DETAIL_LENGTH = 512;

    public enum Severity
    {
        WARNING,
        ERROR
    }

    public MigrationIssue
    {
        Objects.requireNonNull(severity, "severity");
        if (code == null || code.isBlank()) throw new IllegalArgumentException("issue code");
        step = step == null ? "" : SaveGuards.bounded(step, 128, "");
        detail = detail == null ? "" : SaveGuards.bounded(detail, MAX_DETAIL_LENGTH, "");
    }
}
