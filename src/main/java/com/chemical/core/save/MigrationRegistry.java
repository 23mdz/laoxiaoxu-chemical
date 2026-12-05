package com.chemical.core.save;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Registry of {@link SaveSchema save schemas} keyed by {@link SaveCategory}.
 *
 * <p>The registry owns the migration algorithm; the schemas only declare the
 * version, defaults and steps. One call to {@link #migrate(SaveCategory,
 * SaveData)}:</p>
 * <ol>
 *   <li>reads {@code data_version} (missing = legacy v1);</li>
 *   <li>refuses future versions instead of silently downgrading them;</li>
 *   <li>runs every step in order and applies the current-version defaults;</li>
 *   <li>stamps the current version and returns a bounded
 *   {@link MigrationReport}. It never throws for bad input.</li>
 * </ol>
 *
 * <p>Migration mutates the supplied data in place on success. Callers that
 * need all-or-nothing semantics (the block entities do) pass a scratch copy
 * and commit it only when {@link MigrationReport#ok()} is true.</p>
 *
 * <p>The registry is an ordinary object, not a global singleton: production
 * code owns one catalog of schemas, tests can build isolated registries.</p>
 */
public final class MigrationRegistry
{
    private final Map<SaveCategory, SaveSchema> schemas = new LinkedHashMap<>();

    /** Registers a schema; a duplicate category is a programming error. */
    public synchronized MigrationRegistry register(SaveSchema schema)
    {
        Objects.requireNonNull(schema, "schema");
        SaveSchema previous = schemas.putIfAbsent(schema.category(), schema);
        if (previous != null)
            throw new IllegalArgumentException("duplicate save schema for category " + schema.category());
        return this;
    }

    /** Removes a schema (test/add-on lifecycle); returns the removed schema if any. */
    public synchronized Optional<SaveSchema> unregister(SaveCategory category)
    {
        return Optional.ofNullable(schemas.remove(category));
    }

    public synchronized Optional<SaveSchema> schema(SaveCategory category)
    {
        return Optional.ofNullable(schemas.get(category));
    }

    public synchronized int size()
    {
        return schemas.size();
    }

    public synchronized Set<SaveCategory> categories()
    {
        return Set.copyOf(schemas.keySet());
    }

    /**
     * Migrates {@code data} to the category's current version in place.
     * Never throws for malformed input; failures are reported on the result.
     */
    public MigrationReport migrate(SaveCategory category, SaveData data)
    {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(data, "data");
        SaveSchema schema = schemas.get(category);
        if (schema == null)
        {
            int reported = data.has(SaveSchema.VERSION_KEY)
                    ? data.getInt(SaveSchema.VERSION_KEY, SaveSchema.LEGACY_VERSION)
                    : SaveSchema.LEGACY_VERSION;
            List<MigrationIssue> issues = new ArrayList<>();
            issues.add(new MigrationIssue(MigrationIssue.Severity.ERROR, "UNKNOWN_CATEGORY", "",
                    "no save schema registered for " + category));
            return new MigrationReport(category, reported, reported,
                    !data.has(SaveSchema.VERSION_KEY), false, List.of(), issues);
        }

        boolean legacy = !schema.hasVersionTag(data);
        int from = schema.readVersion(data);
        boolean supported = true;
        List<String> applied = new ArrayList<>();
        List<MigrationIssue> issues = new ArrayList<>();
        int target = schema.currentVersion();

        if (from > target)
        {
            issues.add(new MigrationIssue(MigrationIssue.Severity.ERROR, "FUTURE_VERSION", "",
                    "save is v" + from + " but this build supports up to v" + target + "; data left untouched"));
            return new MigrationReport(category, from, target, legacy, false, List.of(), issues);
        }
        if (from < SaveSchema.LEGACY_VERSION)
        {
            issues.add(new MigrationIssue(MigrationIssue.Severity.WARNING, "VERSION_CLAMPED", "",
                    "negative/zero version " + from + " treated as legacy v" + SaveSchema.LEGACY_VERSION));
            from = SaveSchema.LEGACY_VERSION;
        }

        boolean failed = false;
        for (int version = from; version < target; version++)
        {
            SaveMigration step = findStep(schema, version);
            if (step == null)
            {
                addIssue(issues, new MigrationIssue(MigrationIssue.Severity.ERROR, "MISSING_STEP",
                        "v" + version, "save schema has no migration v" + version + " -> v" + (version + 1)));
                failed = true;
                break;
            }
            try
            {
                step.apply(data);
                applied.add(step.description());
            }
            catch (Throwable error)
            {
                addIssue(issues, new MigrationIssue(MigrationIssue.Severity.ERROR, "STEP_FAILED",
                        step.description(), describe(error)));
                failed = true;
                break;
            }
        }

        if (!failed)
        {
            try
            {
                schema.applyDefaults(data);
                data.putInt(SaveSchema.VERSION_KEY, target);
            }
            catch (RuntimeException error)
            {
                addIssue(issues, new MigrationIssue(MigrationIssue.Severity.ERROR, "DEFAULTS_FAILED",
                        "", describe(error)));
                failed = true;
            }
        }
        return new MigrationReport(category, from, target, legacy, supported, applied, issues);
    }

    /** Finds the step leaving {@code fromVersion}; schemas are validated to have no gaps. */
    private static SaveMigration findStep(SaveSchema schema, int fromVersion)
    {
        for (SaveMigration step : schema.migrations())
            if (step.fromVersion() == fromVersion) return step;
        return null;
    }

    private static void addIssue(List<MigrationIssue> issues, MigrationIssue issue)
    {
        if (issues.size() >= MigrationReport.MAX_ISSUES) return;
        issues.add(issue);
    }

    private static String describe(Throwable error)
    {
        String message = error.getMessage();
        if (message == null || message.isBlank())
            message = error.getClass().getSimpleName();
        else
            message = error.getClass().getSimpleName() + ": " + message;
        return SaveGuards.bounded(message, MigrationIssue.MAX_DETAIL_LENGTH, "");
    }
}
