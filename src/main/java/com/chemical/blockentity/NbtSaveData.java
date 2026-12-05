package com.chemical.blockentity;

import com.chemical.core.save.SaveData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * {@link SaveData} adapter over a live {@link CompoundTag}.
 *
 * <p>Mutations write straight into the wrapped tag/child tags. The block-entity
 * migration helper only hands this adapter a scratch {@code tag.copy()}, so a
 * failing migration never modifies the real save tag. Wrong value types return
 * the caller's fallback instead of throwing: the NBT of a legacy or edited save
 * is untrusted input.</p>
 */
public final class NbtSaveData implements SaveData
{
    private final CompoundTag tag;

    public NbtSaveData(CompoundTag tag)
    {
        if (tag == null) throw new IllegalArgumentException("tag must not be null");
        this.tag = tag;
    }

    /** The wrapped mutable tag (used by the block-entity commit step). */
    public CompoundTag tag()
    {
        return tag;
    }

    @Override
    public Set<String> keys()
    {
        return Set.copyOf(tag.getAllKeys());
    }

    @Override
    public boolean has(String key)
    {
        return key != null && tag.contains(key);
    }

    @Override
    public boolean getBoolean(String key, boolean fallback)
    {
        if (key == null || !(tag.get(key) instanceof net.minecraft.nbt.ByteTag value)) return fallback;
        return value.getAsByte() != 0;
    }

    @Override
    public int getInt(String key, int fallback)
    {
        return key != null && tag.get(key) instanceof NumericTag value ? value.getAsInt() : fallback;
    }

    @Override
    public long getLong(String key, long fallback)
    {
        return key != null && tag.get(key) instanceof NumericTag value ? value.getAsLong() : fallback;
    }

    @Override
    public double getDouble(String key, double fallback)
    {
        return key != null && tag.get(key) instanceof NumericTag value ? value.getAsDouble() : fallback;
    }

    @Override
    public String getString(String key, String fallback)
    {
        return key != null && tag.get(key) instanceof StringTag value ? value.getAsString() : fallback;
    }

    @Override
    public List<String> getStringList(String key)
    {
        if (key == null || !(tag.get(key) instanceof ListTag list)) return List.of();
        List<String> values = new ArrayList<>(list.size());
        for (int index = 0; index < list.size(); index++)
            if (list.get(index) instanceof StringTag value) values.add(value.getAsString());
        return List.copyOf(values);
    }

    @Override
    public List<SaveData> getCompoundList(String key)
    {
        if (key == null || !(tag.get(key) instanceof ListTag list)) return List.of();
        List<SaveData> values = new ArrayList<>(list.size());
        for (int index = 0; index < list.size(); index++)
            if (list.get(index) instanceof CompoundTag value) values.add(new NbtSaveData(value));
        return List.copyOf(values);
    }

    @Override
    public SaveData getCompound(String key)
    {
        if (key == null || !(tag.get(key) instanceof CompoundTag value)) return null;
        return new NbtSaveData(value);
    }

    @Override
    public void putBoolean(String key, boolean value)
    {
        tag.putBoolean(requireKey(key), value);
    }

    @Override
    public void putInt(String key, int value)
    {
        tag.putInt(requireKey(key), value);
    }

    @Override
    public void putLong(String key, long value)
    {
        tag.putLong(requireKey(key), value);
    }

    @Override
    public void putDouble(String key, double value)
    {
        tag.putDouble(requireKey(key), value);
    }

    @Override
    public void putString(String key, String value)
    {
        tag.putString(requireKey(key), value == null ? "" : value);
    }

    @Override
    public void putStringList(String key, List<String> values)
    {
        ListTag list = new ListTag();
        if (values != null)
            for (String value : values) list.add(StringTag.valueOf(value == null ? "" : value));
        tag.put(requireKey(key), list);
    }

    @Override
    public void putCompound(String key, SaveData value)
    {
        tag.put(requireKey(key), requireTag(value));
    }

    @Override
    public void putCompoundList(String key, List<? extends SaveData> values)
    {
        ListTag list = new ListTag();
        if (values != null)
            for (SaveData value : values) list.add(requireTag(value));
        tag.put(requireKey(key), list);
    }

    @Override
    public void remove(String key)
    {
        if (key != null) tag.remove(key);
    }

    private static CompoundTag requireTag(SaveData value)
    {
        if (value instanceof NbtSaveData data) return data.tag;
        throw new IllegalArgumentException("NbtSaveData can only store NbtSaveData children");
    }

    private static String requireKey(String key)
    {
        if (key == null || key.isBlank()) throw new IllegalArgumentException("key must not be blank");
        return key;
    }
}
