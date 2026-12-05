package com.chemical.core.save;

import java.util.List;
import java.util.Set;

/**
 * Minimal, Minecraft-free view over persisted block-entity state.
 *
 * <p>Save migrations must not depend on Minecraft classes: the same schema and
 * migration code is exercised by plain JUnit with {@link MapSaveData} and by
 * the game with an NBT adapter ({@code com.chemical.blockentity.NbtSaveData}).
 * The interface therefore exposes exactly the value kinds the save schemas
 * need: booleans, integers, longs, doubles, strings, nested compounds,
 * string lists and compound lists. Everything is key based; there is no
 * ordering guarantee for {@link #keys()}.</p>
 *
 * <p>Implementations must be total: a missing key, a key of the wrong type or
 * a malformed value returns the supplied fallback instead of throwing. A
 * migration that wants to know whether a key existed uses {@link #has(String)}
 * explicitly before reading it.</p>
 */
public interface SaveData
{
    /** All keys present in this compound. */
    Set<String> keys();

    boolean has(String key);

    boolean getBoolean(String key, boolean fallback);

    int getInt(String key, int fallback);

    long getLong(String key, long fallback);

    double getDouble(String key, double fallback);

    String getString(String key, String fallback);

    /** String list; empty for a missing key or any other value type. */
    List<String> getStringList(String key);

    /** Compound list; empty for a missing key or any other value type. */
    List<SaveData> getCompoundList(String key);

    /** Nested compound, or {@code null} when the key is missing or not a compound. */
    SaveData getCompound(String key);

    void putBoolean(String key, boolean value);

    void putInt(String key, int value);

    void putLong(String key, long value);

    void putDouble(String key, double value);

    void putString(String key, String value);

    void putStringList(String key, List<String> values);

    void putCompound(String key, SaveData value);

    void putCompoundList(String key, List<? extends SaveData> values);

    /** Removes a key; a missing key is a no-op. */
    void remove(String key);
}
