package com.chemical.apparatus.flowsheet;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * P2.11 per-level record of the flowsheet commit default.
 *
 * <p>The record is created once per level and then persisted in the level's
 * data storage under {@value #DATA_NAME}. {@link #initialized()} means the
 * default was already decided: a level that never had the record is classified
 * with the new-world heuristic in {@link FlowsheetScheduler}, while a level
 * that has one keeps the stored value even after a restart or a config edit.</p>
 *
 * <p>NBT: {@code initialized} (byte), {@code commit_default} (byte).</p>
 */
public final class FlowsheetWorldData extends SavedData
{
    /** Saved-data name inside the level data storage. */
    public static final String DATA_NAME = "chemical_flowsheet";
    /** NBT key of {@link #initialized()}. */
    public static final String TAG_INITIALIZED = "initialized";
    /** NBT key of {@link #commitDefault()}. */
    public static final String TAG_COMMIT_DEFAULT = "commit_default";

    private boolean initialized;
    private boolean commitDefault;

    public FlowsheetWorldData()
    {
    }

    /** Loads the record from its NBT; missing keys mean "never initialized". */
    public static FlowsheetWorldData load(CompoundTag tag)
    {
        FlowsheetWorldData data = new FlowsheetWorldData();
        if (tag != null)
        {
            data.initialized = tag.getBoolean(TAG_INITIALIZED);
            data.commitDefault = tag.getBoolean(TAG_COMMIT_DEFAULT);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag)
    {
        tag.putBoolean(TAG_INITIALIZED, initialized);
        tag.putBoolean(TAG_COMMIT_DEFAULT, commitDefault);
        return tag;
    }

    /** The record of {@code level}, created and attached on first access. */
    public static FlowsheetWorldData get(ServerLevel level)
    {
        return level.getDataStorage().computeIfAbsent(
                FlowsheetWorldData::load, FlowsheetWorldData::new, DATA_NAME);
    }

    /** The record of a server level; {@code null} for a client/other level. */
    public static FlowsheetWorldData getOrNull(Level level)
    {
        return level instanceof ServerLevel serverLevel ? get(serverLevel) : null;
    }

    /** True when the commit default was already decided for this level. */
    public boolean initialized()
    {
        return initialized;
    }

    /** Stored commit default: {@code true} = COMMIT, {@code false} = OBSERVE. */
    public boolean commitDefault()
    {
        return commitDefault;
    }

    /** Decides the default exactly once; callers must then call {@link #setDirty()}. */
    public void initialize(boolean commitDefault)
    {
        this.initialized = true;
        this.commitDefault = commitDefault;
    }
}
