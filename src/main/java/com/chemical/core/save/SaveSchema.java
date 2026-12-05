package com.chemical.core.save;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Version contract of one saved block-entity family.
 *
 * <p>A schema declares:</p>
 * <ul>
 *   <li>its {@link SaveCategory} and current version (>= 1);</li>
 *   <li>exactly one {@link SaveMigration} for every version from
 *   {@link #LEGACY_VERSION} up to {@code currentVersion - 1} (gaps are rejected
 *   when the schema is built, so a released version can never be skipped);</li>
 *   <li>defaults for keys introduced by the current version. Defaults are only
 *   applied to keys that are absent, or to a non-finite double, so an existing
 *   value is never silently overwritten.</li>
 * </ul>
 *
 * <p>The version is stored in the tag under {@link #VERSION_KEY}. All saves
 * written before P3.9 have no such key; they are treated as
 * {@link #LEGACY_VERSION} (1) and migrated through every registered step. A
 * tag written by a newer version of the mod is never migrated downwards: the
 * registry reports it as unsupported and leaves the data untouched.</p>
 */
public final class SaveSchema
{
    /** Tag key carrying the schema version. */
    public static final String VERSION_KEY = "data_version";
    /** Version assumed for a tag without {@link #VERSION_KEY} (all pre-P3.9 saves). */
    public static final int LEGACY_VERSION = 1;

    private final SaveCategory category;
    private final int currentVersion;
    private final List<SaveMigration> migrations;
    private final Map<String, SaveDefault> defaults;

    private SaveSchema(SaveCategory category, int currentVersion,
                       List<SaveMigration> migrations, Map<String, SaveDefault> defaults)
    {
        this.category = category;
        this.currentVersion = currentVersion;
        this.migrations = List.copyOf(migrations);
        this.defaults = Map.copyOf(defaults);
    }

    public static Builder builder(SaveCategory category, int currentVersion)
    {
        return new Builder(category, currentVersion);
    }

    public SaveCategory category()
    {
        return category;
    }

    public int currentVersion()
    {
        return currentVersion;
    }

    public List<SaveMigration> migrations()
    {
        return migrations;
    }

    /** Version recorded in {@code data}; missing key means a legacy save. */
    public int readVersion(SaveData data)
    {
        Objects.requireNonNull(data, "data");
        if (!data.has(VERSION_KEY)) return LEGACY_VERSION;
        return data.getInt(VERSION_KEY, LEGACY_VERSION);
    }

    public boolean hasVersionTag(SaveData data)
    {
        return data.has(VERSION_KEY);
    }

    /**
     * Applies the current-version defaults to absent keys. A non-finite double
     * is replaced as well; finite user values always win.
     */
    void applyDefaults(SaveData data)
    {
        for (Map.Entry<String, SaveDefault> entry : defaults.entrySet())
        {
            String key = entry.getKey();
            SaveDefault value = entry.getValue();
            switch (value.kind)
            {
                case BOOLEAN ->
                {
                    if (!data.has(key)) data.putBoolean(key, (Boolean) value.value);
                }
                case INTEGER ->
                {
                    if (!data.has(key)) data.putInt(key, (Integer) value.value);
                }
                case LONG ->
                {
                    if (!data.has(key)) data.putLong(key, (Long) value.value);
                }
                case DOUBLE ->
                {
                    if (!data.has(key)) data.putDouble(key, (Double) value.value);
                    else
                    {
                        double current = data.getDouble(key, (Double) value.value);
                        if (!Double.isFinite(current)) data.putDouble(key, (Double) value.value);
                    }
                }
                case STRING ->
                {
                    if (!data.has(key) || data.getString(key, "").isBlank())
                        data.putString(key, (String) value.value);
                }
            }
        }
    }

    /** Number of registered migration steps. */
    public int migrationCount()
    {
        return migrations.size();
    }

    @Override
    public String toString()
    {
        return "SaveSchema{" + category + ", v" + currentVersion + ", "
                + migrations.size() + " migration(s), " + defaults.size() + " default(s)}";
    }

    private enum DefaultKind
    {
        BOOLEAN,
        INTEGER,
        LONG,
        DOUBLE,
        STRING
    }

    private record SaveDefault(DefaultKind kind, Object value, int maxLength)
    {
    }

    /** Fluent, validating builder. */
    public static final class Builder
    {
        private final SaveCategory category;
        private final int currentVersion;
        private final List<SaveMigration> migrations = new ArrayList<>();
        private final Map<String, SaveDefault> defaults = new LinkedHashMap<>();

        private Builder(SaveCategory category, int currentVersion)
        {
            this.category = Objects.requireNonNull(category, "category");
            if (currentVersion < LEGACY_VERSION)
                throw new IllegalArgumentException("currentVersion must be >= " + LEGACY_VERSION);
            this.currentVersion = currentVersion;
        }

        public Builder migration(SaveMigration migration)
        {
            migrations.add(Objects.requireNonNull(migration, "migration"));
            return this;
        }

        /** Adds a lambda migration; {@code body} may throw {@link SaveMigrationException}. */
        public Builder migration(int fromVersion, String description, java.util.function.Consumer<SaveData> body)
        {
            migrations.add(SaveMigration.of(fromVersion, description, body));
            return this;
        }

        public Builder defaultBoolean(String key, boolean value)
        {
            defaults.put(requireKey(key), new SaveDefault(DefaultKind.BOOLEAN, value, 0));
            return this;
        }

        public Builder defaultInt(String key, int value)
        {
            defaults.put(requireKey(key), new SaveDefault(DefaultKind.INTEGER, value, 0));
            return this;
        }

        public Builder defaultLong(String key, long value)
        {
            defaults.put(requireKey(key), new SaveDefault(DefaultKind.LONG, value, 0));
            return this;
        }

        public Builder defaultDouble(String key, double value)
        {
            if (!Double.isFinite(value)) throw new IllegalArgumentException("default double must be finite");
            defaults.put(requireKey(key), new SaveDefault(DefaultKind.DOUBLE, value, 0));
            return this;
        }

        public Builder defaultString(String key, String value, int maxLength)
        {
            if (value == null) throw new IllegalArgumentException("default string must not be null");
            int limit = maxLength > 0 ? maxLength : SaveGuards.MAX_STRING_LENGTH;
            defaults.put(requireKey(key),
                    new SaveDefault(DefaultKind.STRING, SaveGuards.bounded(value, limit, ""), limit));
            return this;
        }

        public SaveSchema build()
        {
            List<SaveMigration> ordered = new ArrayList<>(migrations);
            ordered.sort(Comparator.comparingInt(SaveMigration::fromVersion));
            for (int from = LEGACY_VERSION; from < currentVersion; from++)
            {
                SaveMigration step = null;
                for (SaveMigration candidate : ordered)
                    if (candidate.fromVersion() == from) step = candidate;
                if (step == null)
                    throw new IllegalStateException("save schema " + category + " v" + currentVersion
                            + " is missing the migration from v" + from + " to v" + (from + 1));
                if (step.description() == null || step.description().isBlank())
                    throw new IllegalStateException("save schema " + category
                            + " migration v" + from + " has no description");
            }
            if (ordered.size() != currentVersion - LEGACY_VERSION)
                throw new IllegalStateException("save schema " + category + " v" + currentVersion
                        + " declares " + ordered.size() + " migration(s), expected "
                        + (currentVersion - LEGACY_VERSION));
            return new SaveSchema(category, currentVersion, ordered, defaults);
        }

        private static String requireKey(String key)
        {
            if (key == null || key.isBlank())
                throw new IllegalArgumentException("save default key must not be blank");
            if (key.length() > 128)
                throw new IllegalArgumentException("save default key too long: " + key.length());
            return key;
        }
    }
}
