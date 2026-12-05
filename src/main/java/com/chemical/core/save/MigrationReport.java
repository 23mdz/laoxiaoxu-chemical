package com.chemical.core.save;

import java.util.List;

/**
 * Outcome of one {@link MigrationRegistry#migrate} call.
 *
 * <p>{@link #ok()} means the tag is at the schema's current version, the
 * version key was stamped and the caller should commit the migrated data.
 * Any {@link MigrationIssue.Severity#ERROR} (unknown category, save from a
 * newer mod version, a failing step) makes {@code ok()} false: the caller
 * must keep the original tag untouched and continue with the defensive load
 * path (missing keys then fall back to block-entity defaults).</p>
 *
 * @param category    category that was migrated
 * @param fromVersion version found in the tag (legacy = 1)
 * @param toVersion   version after the call (schema current version when ok)
 * @param legacyTag   true when the input tag had no {@code data_version} key
 * @param supported   false for unknown categories and future versions
 * @param applied     descriptions of the steps that ran, in order
 * @param issues      bounded diagnostics, see {@link MigrationIssue}
 */
public record MigrationReport(SaveCategory category,
                              int fromVersion,
                              int toVersion,
                              boolean legacyTag,
                              boolean supported,
                              List<String> applied,
                              List<MigrationIssue> issues)
{
    /** Upper bound of stored issues; additional failures set {@link #truncated()}. */
    public static final int MAX_ISSUES = 32;

    public MigrationReport
    {
        if (category == null) throw new IllegalArgumentException("category");
        applied = applied == null ? List.of() : List.copyOf(applied);
        issues = issues == null ? List.of() : List.copyOf(issues);
        for (MigrationIssue issue : issues)
            if (issue == null) throw new IllegalArgumentException("null migration issue");
    }

    /** True when the caller may commit the migrated data. */
    public boolean ok()
    {
        if (!supported) return false;
        for (MigrationIssue issue : issues)
            if (issue.severity() == MigrationIssue.Severity.ERROR) return false;
        return true;
    }

    /** True when at least one step ran. */
    public boolean migrated()
    {
        return !applied.isEmpty();
    }

    /** True when the report hit {@link #MAX_ISSUES} and dropped a diagnostic. */
    public boolean truncated()
    {
        return issues.size() >= MAX_ISSUES;
    }

    public List<MigrationIssue> errors()
    {
        return issues.stream().filter(issue -> issue.severity() == MigrationIssue.Severity.ERROR).toList();
    }

    public List<MigrationIssue> warnings()
    {
        return issues.stream().filter(issue -> issue.severity() == MigrationIssue.Severity.WARNING).toList();
    }

    /** One-line summary for a block-entity log message. */
    public String summary()
    {
        StringBuilder text = new StringBuilder();
        text.append(category).append(" v").append(fromVersion).append(" -> v").append(toVersion);
        if (legacyTag) text.append(" (legacy tag)");
        if (!applied.isEmpty()) text.append(", steps=").append(applied.size());
        if (!issues.isEmpty()) text.append(", issues=").append(issues.size());
        return text.toString();
    }

    @Override
    public String toString()
    {
        return "MigrationReport{" + summary() + ", ok=" + ok() + "}";
    }
}
