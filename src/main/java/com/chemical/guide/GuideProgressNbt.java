package com.chemical.guide;

import com.chemical.blockentity.NbtSaveData;
import com.chemical.core.guide.GuideProgressCodec;
import com.chemical.core.guide.GuideProgressModel;
import com.chemical.core.save.SaveSchema;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.function.Supplier;

/**
 * NBT adapter for the additive {@code chemical -> guide_progress} compound in
 * a player's Forge persistent data (ADR-001 D6, §8.2/§8.6).
 *
 * <p>The pure model and migration contract live in
 * {@link com.chemical.core.guide}; this class only validates the raw NBT shape
 * and runs the migration on a scratch copy. A tag with an unsupported future
 * {@code data_version}, a wrong root/entry type or a structural violation is
 * reported read-only and the original tag is never replaced. A legacy tag
 * without {@code data_version} is migrated on the copy and only committed when
 * the copy both migrates and parses cleanly.</p>
 */
public final class GuideProgressNbt
{
    /** Parent compound inside {@code player.getPersistentData()}. */
    public static final String PARENT = "chemical";
    /** Guide progress compound name inside {@link #PARENT}. */
    public static final String TAG = "guide_progress";

    private static final Supplier<NbtSaveData> CHILDREN =
            () -> new NbtSaveData(new CompoundTag());

    private GuideProgressNbt()
    {
    }

    /** Result of loading the raw guide progress tag. */
    public record Loaded(GuideProgressModel model, boolean readOnly, CompoundTag tagToCommit)
    {
    }

    /**
     * Loads one raw compound. {@code raw} is never modified; any migrated copy
     * is returned via {@link Loaded#tagToCommit()} and only when readable.
     */
    public static Loaded load(CompoundTag raw)
    {
        if (raw == null || raw.isEmpty())
            return new Loaded(new GuideProgressModel(), false, null);
        if (!numericOrAbsent(raw, SaveSchema.VERSION_KEY))
            return unreadable();

        boolean future = raw.contains(SaveSchema.VERSION_KEY)
                && raw.getInt(SaveSchema.VERSION_KEY) > GuideProgressCodec.DATA_VERSION;
        // A future version may have a different entry shape; never reject it
        // with today's structural rules, let the schema registry do that.
        if (!future && !structureValid(raw))
            return unreadable();

        CompoundTag scratch = raw.copy();
        GuideProgressCodec.LoadResult result =
                GuideProgressCodec.load(new NbtSaveData(scratch));
        if (result.readOnly())
            return new Loaded(result.model(), true, null);
        return new Loaded(result.model(), false,
                result.needsCommit() ? scratch : null);
    }

    /** Encodes a readable model into a fresh current-version compound. */
    public static CompoundTag encode(GuideProgressModel model)
    {
        CompoundTag tag = new CompoundTag();
        GuideProgressCodec.save(new NbtSaveData(tag), model, CHILDREN);
        return tag;
    }

    private static Loaded unreadable()
    {
        GuideProgressModel model = new GuideProgressModel();
        model.markReadOnly();
        return new Loaded(model, true, null);
    }

    private static boolean numericOrAbsent(CompoundTag tag, String key)
    {
        return !tag.contains(key) || tag.get(key) instanceof NumericTag;
    }

    private static boolean structureValid(CompoundTag tag)
    {
        if (!numericOrAbsent(tag, GuideProgressModel.LEGACY_IMPORT_DONE)) return false;
        if (!tag.contains(GuideProgressModel.ENTRIES)) return true;
        if (!(tag.get(GuideProgressModel.ENTRIES) instanceof ListTag list)) return false;
        for (int index = 0; index < list.size(); index++)
        {
            Tag element = list.get(index);
            if (!(element instanceof CompoundTag entry) || !validEntry(entry)) return false;
        }
        return true;
    }

    private static boolean validEntry(CompoundTag entry)
    {
        if (!isString(entry, GuideProgressModel.PACK_ID)
                || !isString(entry, GuideProgressModel.GUIDE_ID)
                || !isNumeric(entry, GuideProgressModel.GUIDE_VERSION)
                || !isNumeric(entry, GuideProgressModel.REVISION)
                || !isNumeric(entry, GuideProgressModel.LAST_PAGE)
                || !isNumeric(entry, GuideProgressModel.COMPLETED)
                || !isNumeric(entry, GuideProgressModel.SKIPPED))
            return false;
        return !entry.contains(GuideProgressModel.LAST_OP_ID)
                || entry.get(GuideProgressModel.LAST_OP_ID) instanceof StringTag;
    }

    private static boolean isString(CompoundTag tag, String key)
    {
        return tag.contains(key) && tag.get(key) instanceof StringTag;
    }

    private static boolean isNumeric(CompoundTag tag, String key)
    {
        return tag.contains(key) && tag.get(key) instanceof NumericTag;
    }
}
