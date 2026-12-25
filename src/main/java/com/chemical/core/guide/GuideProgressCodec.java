package com.chemical.core.guide;

import com.chemical.core.save.MigrationRegistry;
import com.chemical.core.save.MigrationReport;
import com.chemical.core.save.SaveCategory;
import com.chemical.core.save.SaveData;
import com.chemical.core.save.SaveSchema;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Save-schema entry point for player guide progress (ADR-001 D6, §8.2).
 *
 * <p>The data is an additive compound in the player's Forge persistent data.
 * It uses the same {@link SaveSchema}/{@link MigrationRegistry} contract as
 * block entities: a missing {@code data_version} is legacy v1, a future
 * version is never downgraded, and a failed migration is never committed. The
 * caller passes a scratch copy; only the returned migrated copy may replace
 * the player's tag when {@link LoadResult#needsCommit()} is true.</p>
 */
public final class GuideProgressCodec
{
    /** First (and current) schema version of the guide progress compound. */
    public static final int DATA_VERSION = 1;
    /** Save schema category registered for guides (ADR-001 §8.2). */
    public static final SaveCategory CATEGORY = SaveCategory.GUIDE_PROGRESS;

    private static final MigrationRegistry REGISTRY = new MigrationRegistry()
            .register(SaveSchema.builder(CATEGORY, DATA_VERSION).build());

    private GuideProgressCodec()
    {
    }

    /**
     * Result of loading a scratch copy. When {@link #readOnly()} is true the
     * original player tag must stay untouched and the empty model is used only
     * to answer snapshots/updates defensively.
     */
    public record LoadResult(GuideProgressModel model, boolean readOnly,
                             boolean needsCommit, boolean legacyTag)
    {
    }

    /**
     * Migrates and parses one scratch copy of the guide progress compound. The
     * provided tree may be modified (it is a scratch copy by contract).
     */
    public static LoadResult load(SaveData scratch)
    {
        Objects.requireNonNull(scratch, "scratch");
        MigrationReport report = REGISTRY.migrate(CATEGORY, scratch);
        if (!report.ok())
        {
            GuideProgressModel model = new GuideProgressModel();
            model.markReadOnly();
            return new LoadResult(model, true, false, report.legacyTag());
        }
        GuideProgressModel model = new GuideProgressModel();
        if (!model.readFrom(scratch))
        {
            model.markReadOnly();
            return new LoadResult(model, true, false, report.legacyTag());
        }
        return new LoadResult(model, false,
                report.legacyTag() || report.migrated(), report.legacyTag());
    }

    /** Encodes the model at the current schema version. */
    public static boolean save(SaveData target, GuideProgressModel model,
                               Supplier<? extends SaveData> compounds)
    {
        if (model == null) return false;
        return model.writeTo(target, compounds);
    }
}
