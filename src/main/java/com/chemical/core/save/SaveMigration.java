package com.chemical.core.save;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * One forward-only save migration step: {@code fromVersion -> fromVersion + 1}.
 *
 * <p>A schema registers exactly one step for every version below its current
 * version; {@link SaveSchema.Builder#build()} enforces that there are no gaps.
 * A step mutates the supplied {@link SaveData} in place. Throwing from
 * {@link #apply(SaveData)} is safe: the registry applies migrations to a
 * scratch copy supplied by the caller, records a bounded failure report and
 * leaves the original tag untouched.</p>
 */
public interface SaveMigration
{
    /** Version this step upgrades from. */
    int fromVersion();

    /** Product/version description used in reports. */
    String description();

    void apply(SaveData data);

    /** Convenience factory for simple lambda migrations. */
    static SaveMigration of(int fromVersion, String description, Consumer<SaveData> body)
    {
        Objects.requireNonNull(body, "body");
        if (fromVersion < 1) throw new IllegalArgumentException("fromVersion must be >= 1");
        String label = description == null || description.isBlank()
                ? "v" + fromVersion + " -> v" + (fromVersion + 1) : description;
        return new SaveMigration()
        {
            @Override
            public int fromVersion()
            {
                return fromVersion;
            }

            @Override
            public String description()
            {
                return label;
            }

            @Override
            public void apply(SaveData data)
            {
                body.accept(data);
            }
        };
    }
}
