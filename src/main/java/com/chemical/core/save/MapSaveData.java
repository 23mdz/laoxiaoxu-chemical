package com.chemical.core.save;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * In-memory {@link SaveData} tree used by pure JUnit tests and by schema
 * validation that must not touch a live block entity.
 *
 * <p>Values are stored as {@link Boolean}, {@link Integer}, {@link Long},
 * {@link Double}, {@link String}, nested {@link MapSaveData} or {@link List}
 * of {@link String}/{@link MapSaveData}. Copies are deep, so a failing
 * migration can be applied to a copy and the original tree stays untouched.</p>
 */
public final class MapSaveData implements SaveData
{
    private final Map<String, Object> values;

    public MapSaveData()
    {
        this.values = new LinkedHashMap<>();
    }

    private MapSaveData(Map<String, Object> values)
    {
        this.values = values;
    }

    /** Deep copy; safe to mutate independently of this tree. */
    public MapSaveData copy()
    {
        return new MapSaveData(copyMap(values));
    }

    /** Parses a nested path such as {@code tank.capacity}; empty when absent. */
    public static MapSaveData of(Map<String, ?> values)
    {
        MapSaveData data = new MapSaveData();
        if (values != null)
            for (Map.Entry<String, ?> entry : values.entrySet())
                data.putRaw(entry.getKey(), entry.getValue());
        return data;
    }

    @Override
    public Set<String> keys()
    {
        return Set.copyOf(values.keySet());
    }

    @Override
    public boolean has(String key)
    {
        return key != null && values.containsKey(key);
    }

    @Override
    public boolean getBoolean(String key, boolean fallback)
    {
        return values.get(key) instanceof Boolean value ? value : fallback;
    }

    @Override
    public int getInt(String key, int fallback)
    {
        return values.get(key) instanceof Number value ? value.intValue() : fallback;
    }

    @Override
    public long getLong(String key, long fallback)
    {
        return values.get(key) instanceof Number value ? value.longValue() : fallback;
    }

    @Override
    public double getDouble(String key, double fallback)
    {
        return values.get(key) instanceof Number value ? value.doubleValue() : fallback;
    }

    @Override
    public String getString(String key, String fallback)
    {
        return values.get(key) instanceof String value ? value : fallback;
    }

    @Override
    public List<String> getStringList(String key)
    {
        if (!(values.get(key) instanceof List<?> list)) return List.of();
        List<String> result = new ArrayList<>(list.size());
        for (Object element : list)
            if (element instanceof String text) result.add(text);
        return List.copyOf(result);
    }

    @Override
    public List<SaveData> getCompoundList(String key)
    {
        if (!(values.get(key) instanceof List<?> list)) return List.of();
        List<SaveData> result = new ArrayList<>(list.size());
        for (Object element : list)
            if (element instanceof MapSaveData data) result.add(data);
        return List.copyOf(result);
    }

    @Override
    public SaveData getCompound(String key)
    {
        return values.get(key) instanceof MapSaveData data ? data : null;
    }

    @Override
    public void putBoolean(String key, boolean value)
    {
        values.put(key, value);
    }

    @Override
    public void putInt(String key, int value)
    {
        values.put(key, value);
    }

    @Override
    public void putLong(String key, long value)
    {
        values.put(key, value);
    }

    @Override
    public void putDouble(String key, double value)
    {
        values.put(key, value);
    }

    @Override
    public void putString(String key, String value)
    {
        values.put(key, value);
    }

    @Override
    public void putStringList(String key, List<String> values)
    {
        this.values.put(key, values == null ? List.of() : List.copyOf(values));
    }

    @Override
    public void putCompound(String key, SaveData value)
    {
        Objects.requireNonNull(value, "compound");
        if (!(value instanceof MapSaveData data))
            throw new IllegalArgumentException("MapSaveData can only store MapSaveData compounds");
        values.put(key, data);
    }

    @Override
    public void putCompoundList(String key, List<? extends SaveData> values)
    {
        List<MapSaveData> copy = new ArrayList<>();
        if (values != null)
        {
            for (SaveData value : values)
            {
                if (!(value instanceof MapSaveData data))
                    throw new IllegalArgumentException("MapSaveData can only store MapSaveData compounds");
                copy.add(data);
            }
        }
        this.values.put(key, List.copyOf(copy));
    }

    @Override
    public void remove(String key)
    {
        if (key != null) values.remove(key);
    }

    private void putRaw(String key, Object value)
    {
        if (key == null || value == null) return;
        if (value instanceof SaveData data) values.put(key, data);
        else if (value instanceof Map<?, ?> map)
        {
            MapSaveData nested = new MapSaveData();
            for (Map.Entry<?, ?> entry : map.entrySet())
                if (entry.getKey() instanceof String childKey)
                    nested.putRaw(childKey, entry.getValue());
            values.put(key, nested);
        }
        else if (value instanceof List<?> list) values.put(key, copyList(list));
        else if (value instanceof Boolean || value instanceof Integer || value instanceof Long
                || value instanceof Double || value instanceof String)
            values.put(key, value);
        else if (value instanceof Number number) values.put(key, number.doubleValue());
        else throw new IllegalArgumentException("unsupported save value for key " + key);
    }

    private static Map<String, Object> copyMap(Map<String, Object> source)
    {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet())
            copy.put(entry.getKey(), copyValue(entry.getValue()));
        return copy;
    }

    private static Object copyValue(Object value)
    {
        if (value instanceof MapSaveData data) return data.copy();
        if (value instanceof List<?> list) return copyList(list);
        return value;
    }

    private static List<Object> copyList(List<?> source)
    {
        List<Object> copy = new ArrayList<>(source.size());
        for (Object element : source) copy.add(copyValue(element));
        return List.copyOf(copy);
    }

    @Override
    public boolean equals(Object other)
    {
        if (this == other) return true;
        if (!(other instanceof MapSaveData data)) return false;
        return deepEquals(values, data.values);
    }

    @Override
    public int hashCode()
    {
        return values.hashCode();
    }

    @Override
    public String toString()
    {
        return "MapSaveData" + values;
    }

    /** Set view used by tests that compare a tree before and after a failed migration. */
    public Set<String> keySet()
    {
        return new LinkedHashSet<>(values.keySet());
    }

    private static boolean deepEquals(Object a, Object b)
    {
        if (a instanceof MapSaveData left && b instanceof MapSaveData right)
            return left.equals(right);
        if (a instanceof List<?> left && b instanceof List<?> right)
        {
            if (left.size() != right.size()) return false;
            for (int index = 0; index < left.size(); index++)
                if (!deepEquals(left.get(index), right.get(index))) return false;
            return true;
        }
        return Objects.equals(a, b);
    }
}
