package com.chemical.apparatus.multiblock;

import com.chemical.blockentity.BlockEntitySave;
import com.chemical.core.multiblock.MultiblockPatternJson;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.core.save.SaveCategory;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;

/**
 * Pure codec of the V9 multiblock fields (no world access).
 *
 * <p>Block-entity save/update tags carry a nested {@code multiblock} compound
 * ({@code pattern}, {@code state}, {@code base_kind}). A dropped controller item
 * carries the same three fields flat inside its {@code multiblock} item
 * sub-tag, next to the copied {@code saveProcessData()} payload, and stamps
 * {@code data_version} with the multiblock save schema version.</p>
 */
public final class MultiblockNbt
{
    /** Block-entity sub-compound name (and the item sub-tag key used by BlockDrops). */
    public static final String TAG = "multiblock";
    public static final String KEY_PATTERN = "pattern";
    public static final String KEY_STATE = "state";
    public static final String KEY_BASE_KIND = "base_kind";
    public static final String KEY_DATA_VERSION = "data_version";
    public static final int MAX_PATTERN_CHARS = 128;
    public static final int MAX_BASE_KIND_CHARS = 64;
    public static final String DEFAULT_BASE_KIND = "cstr_reactor";

    private MultiblockNbt()
    {
    }

    /** Decoded structure fields; {@code patternId} is null for "no pattern selected". */
    public record Structure(@Nullable String patternId, MultiblockState persistedState, String baseKind)
    {
        public Structure
        {
            if (persistedState == null) persistedState = MultiblockState.IDLE;
            if (!persistedState.persistable()) persistedState = MultiblockState.IDLE;
            baseKind = normalizeBaseKind(baseKind);
            if (patternId != null)
            {
                String trimmed = patternId.trim();
                patternId = trimmed.isEmpty() || trimmed.length() > MAX_PATTERN_CHARS
                        || ResourceLocation.tryParse(trimmed) == null ? null : trimmed;
            }
        }
    }

    /** Writes the nested block-entity structure compound. */
    public static void write(CompoundTag root, @Nullable String patternId, MultiblockState persistedState,
                             String baseKind)
    {
        if (root == null) return;
        CompoundTag tag = new CompoundTag();
        if (patternId != null && !patternId.isBlank() && patternId.length() <= MAX_PATTERN_CHARS
                && ResourceLocation.tryParse(patternId) != null)
            tag.putString(KEY_PATTERN, patternId);
        MultiblockState state = persistedState == null || !persistedState.persistable()
                ? MultiblockState.IDLE : persistedState;
        tag.putString(KEY_STATE, state.persistedName());
        tag.putString(KEY_BASE_KIND, normalizeBaseKind(baseKind));
        root.put(TAG, tag);
    }

    /** Reads the nested block-entity structure compound; missing fields degrade to defaults. */
    public static Structure read(CompoundTag root)
    {
        if (root == null || !root.contains(TAG, CompoundTag.TAG_COMPOUND))
            return new Structure(null, MultiblockState.IDLE, DEFAULT_BASE_KIND);
        return fromCompound(root.getCompound(TAG));
    }

    /**
     * Writes the flat structure fields into a process-data payload (the item
     * sub-tag of a dropped controller) and stamps the schema version.
     */
    public static void writeItem(CompoundTag processData, @Nullable String patternId, String baseKind)
    {
        if (processData == null) return;
        if (patternId != null && !patternId.isBlank() && patternId.length() <= MAX_PATTERN_CHARS
                && ResourceLocation.tryParse(patternId) != null)
            processData.putString(KEY_PATTERN, patternId);
        processData.putString(KEY_BASE_KIND, normalizeBaseKind(baseKind));
        processData.putInt(KEY_DATA_VERSION, BlockEntitySave.currentVersion(SaveCategory.MULTIBLOCK));
    }

    /** Reads the flat structure fields from a dropped-item process-data payload. */
    public static Structure readItem(@Nullable CompoundTag processData)
    {
        if (processData == null) return new Structure(null, MultiblockState.IDLE, DEFAULT_BASE_KIND);
        return fromCompound(processData);
    }

    /** True when an item payload is not from a newer, unsupported schema. */
    public static boolean itemVersionSupported(@Nullable CompoundTag processData)
    {
        if (processData == null) return true;
        if (!processData.contains(KEY_DATA_VERSION, CompoundTag.TAG_INT)) return true;
        return processData.getInt(KEY_DATA_VERSION) <= BlockEntitySave.currentVersion(SaveCategory.MULTIBLOCK);
    }

    private static Structure fromCompound(CompoundTag tag)
    {
        String pattern = tag.contains(KEY_PATTERN, CompoundTag.TAG_STRING)
                ? tag.getString(KEY_PATTERN) : null;
        MultiblockState state = tag.contains(KEY_STATE, CompoundTag.TAG_STRING)
                ? MultiblockState.fromPersisted(tag.getString(KEY_STATE)) : MultiblockState.IDLE;
        String baseKind = tag.contains(KEY_BASE_KIND, CompoundTag.TAG_STRING)
                ? tag.getString(KEY_BASE_KIND) : DEFAULT_BASE_KIND;
        return new Structure(pattern, state, baseKind);
    }

    /** Normalises a base kind to one of the schema-1 kinds. */
    public static String normalizeBaseKind(@Nullable String baseKind)
    {
        if (baseKind == null) return DEFAULT_BASE_KIND;
        String trimmed = baseKind.trim();
        return MultiblockPatternJson.ALLOWED_BASE_KINDS.contains(trimmed) ? trimmed : DEFAULT_BASE_KIND;
    }
}
