package com.chemical.container;

import com.chemical.chemistry.SubstanceManager;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraftforge.common.util.INBTSerializable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Default {@link IChemicalContainer} implementation with NBT persistence.
 *
 * NBT layout: { capacity:int, temperature:double, sealed:bool,
 *               contents:[ {id:string, mass:double}, ... ] }
 */
public class SimpleChemicalContainer implements IChemicalContainer, INBTSerializable<CompoundTag>
{
    private int capacity;
    private double temperature = 20.0;
    private double pressureBoostKpa = 0.0;
    private boolean sealed;
    /** Transient: set when a mounted piece does not match the neck port. */
    private boolean sealLeaking;
    private final Map<String, Double> contents = new LinkedHashMap<>();
    /** Purity per substance (0..1); missing entries count as pure. */
    private final Map<String, Double> purities = new LinkedHashMap<>();
    /** Solids currently dissolved in the solvent. */
    private final java.util.Set<String> dissolved = new java.util.LinkedHashSet<>();
    /** Solids ground to a powder in a mortar (dissolve without heat). */
    private final java.util.Set<String> ground = new java.util.LinkedHashSet<>();
    /** Set whenever contents change; used to avoid re-scanning reactions. */
    private boolean dirty;
    /** Monotonic revision of the contents, used for cheap change detection. */
    private int version;

    public SimpleChemicalContainer(int capacity)
    {
        this.capacity = capacity;
    }

    /** Monotonic contents revision (increments on every mutation). */
    public int version()
    {
        return version;
    }

    public static SimpleChemicalContainer fromNbt(CompoundTag tag, int defaultCapacity)
    {
        int cap = tag.contains("capacity") ? tag.getInt("capacity") : defaultCapacity;
        SimpleChemicalContainer c = new SimpleChemicalContainer(cap);
        if (tag.contains("temperature")) c.temperature = tag.getDouble("temperature");
        if (tag.contains("pressureBoostKpa")) c.pressureBoostKpa = tag.getDouble("pressureBoostKpa");
        if (tag.contains("sealed")) c.sealed = tag.getBoolean("sealed");
        ListTag list = tag.getList("contents", CompoundTag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++)
        {
            CompoundTag e = list.getCompound(i);
            c.contents.put(e.getString("id"), e.getDouble("mass"));
            if (e.contains("purity")) c.purities.put(e.getString("id"), e.getDouble("purity"));
            if (e.getBoolean("dissolved")) c.dissolved.add(e.getString("id"));
            if (e.getBoolean("ground")) c.ground.add(e.getString("id"));
        }
        return c;
    }

    @Override
    public CompoundTag serializeNBT()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt("capacity", capacity);
        tag.putDouble("temperature", temperature);
        tag.putDouble("pressureBoostKpa", pressureBoostKpa);
        tag.putBoolean("sealed", sealed);
        ListTag list = new ListTag();
        contents.forEach((id, mass) ->
        {
            CompoundTag e = new CompoundTag();
            e.putString("id", id);
            e.putDouble("mass", mass);
            e.putDouble("purity", purities.getOrDefault(id, 1.0));
            e.putBoolean("dissolved", dissolved.contains(id));
            e.putBoolean("ground", ground.contains(id));
            list.add(e);
        });
        tag.put("contents", list);
        return tag;
    }

    @Override
    public void deserializeNBT(CompoundTag nbt)
    {
        SimpleChemicalContainer other = fromNbt(nbt, capacity);
        this.capacity = other.capacity;
        this.temperature = other.temperature;
        this.pressureBoostKpa = other.pressureBoostKpa;
        this.sealed = other.sealed;
        this.contents.clear();
        this.contents.putAll(other.contents);
        // assay / dissolution must survive every NBT round trip: dropping them
        // reset every poured reagent to 100 % pure and dissolved solids to a
        // separate phase (the reaction engine gates on both)
        this.purities.clear();
        this.purities.putAll(other.purities);
        this.dissolved.clear();
        this.dissolved.addAll(other.dissolved);
        this.ground.clear();
        this.ground.addAll(other.ground);
        this.dirty = true;
        this.version++;
    }

    @Override
    public int getCapacity()
    {
        return capacity;
    }

    @Override
    public void setCapacity(int capacity)
    {
        this.capacity = capacity;
    }

    @Override
    public Map<String, Double> getContents()
    {
        return contents;
    }

    @Override
    public double insert(String substanceId, double grams)
    {
        if (grams <= 0) return 0;
        double freeVolume = getFreeVolume();
        double perGram = SubstanceManager.getOrFallback(substanceId).volumeOf(1.0);
        double fits = freeVolume / perGram;
        double added = Math.min(grams, Math.max(0, fits));
        if (added > 0)
        {
            double existing = contents.getOrDefault(substanceId, 0.0);
            if (existing > 0)
            {
                // weighted mean: the incoming amount is assumed pure (1.0), so
                // adding 1 g of a 50 % substance yields 75 %, not 25 %
                double existingPurity = purities.getOrDefault(substanceId, 1.0);
                purities.put(substanceId, (existingPurity * existing + added) / (existing + added));
            }
            else
                purities.remove(substanceId);
            contents.merge(substanceId, added, Double::sum);
            dirty = true;
            version++;
        }
        return grams - added;
    }

    @Override
    public double extract(String substanceId, double grams)
    {
        double have = contents.getOrDefault(substanceId, 0.0);
        double take = Math.min(have, grams);
        if (take <= 0) return 0;
        double left = have - take;
        if (left <= 1e-9)
        {
            contents.remove(substanceId);
            purities.remove(substanceId);
            dissolved.remove(substanceId);
            ground.remove(substanceId);
        }
        else
            contents.put(substanceId, left);
        dirty = true;
        version++;
        return take;
    }

    @Override
    public double getMass(String substanceId)
    {
        return contents.getOrDefault(substanceId, 0.0);
    }

    @Override
    public double getVolume(String substanceId)
    {
        double mass = contents.getOrDefault(substanceId, 0.0);
        if (mass <= 0) return 0;
        return SubstanceManager.getOrFallback(substanceId).volumeOf(mass);
    }

    @Override
    public double getTotalVolume()
    {
        double total = 0;
        for (var e : contents.entrySet())
            total += SubstanceManager.getOrFallback(e.getKey()).volumeOf(e.getValue());
        return total;
    }

    @Override
    public boolean isDissolved(String substanceId)
    {
        return dissolved.contains(substanceId);
    }

    @Override
    public double getPressureBoostKpa()
    {
        return pressureBoostKpa;
    }

    @Override
    public void setPressureBoostKpa(double boostKpa)
    {
        this.pressureBoostKpa = boostKpa;
    }

    @Override
    public void setDissolved(String substanceId, boolean value)
    {
        if (value) dissolved.add(substanceId);
        else dissolved.remove(substanceId);
        dirty = true;
        version++;
    }

    @Override
    public boolean isGround(String substanceId)
    {
        return ground.contains(substanceId);
    }

    @Override
    public void setGround(String substanceId, boolean value)
    {
        if (value) ground.add(substanceId);
        else ground.remove(substanceId);
        dirty = true;
        version++;
    }

    @Override
    public void clear()
    {
        if (!contents.isEmpty()) dirty = true;
        contents.clear();
        purities.clear();
        dissolved.clear();
        ground.clear();
        version++;
    }

    @Override
    public double getPurity(String substanceId)
    {
        return purities.getOrDefault(substanceId, 1.0);
    }

    @Override
    public void setPurity(String substanceId, double purity)
    {
        if (!contents.containsKey(substanceId)) return;
        purities.put(substanceId, Math.max(0, Math.min(1, purity)));
        dirty = true;
        version++;
    }

    /** True when contents changed since the last call; clears the flag. */
    public boolean consumeDirty()
    {
        boolean was = dirty;
        dirty = false;
        return was;
    }

    @Override
    public double getTemperature()
    {
        return temperature;
    }

    @Override
    public void setTemperature(double celsius)
    {
        this.temperature = celsius;
    }

    @Override
    public boolean isSealed()
    {
        return sealed && !sealLeaking;
    }

    @Override
    public boolean isSealLeaking()
    {
        return sealLeaking;
    }

    @Override
    public void setSealLeaking(boolean leaking)
    {
        this.sealLeaking = leaking;
    }

    @Override
    public void setSealed(boolean sealed)
    {
        this.sealed = sealed;
    }
}
