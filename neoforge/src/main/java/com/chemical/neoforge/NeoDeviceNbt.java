package com.chemical.neoforge;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * V20 P4d: pure-Java NBT/state rules for the tank and pump block entities.
 *
 * <p>Keeping these rules free of Minecraft types lets JUnit cover legacy
 * {@code waterMoles} saves, the new {@code speciesMoles} extras and the pump
 * counters without a server. The block entities only translate between
 * {@code CompoundTag} and the helpers below.</p>
 */
public final class NeoDeviceNbt
{
    /** Species carried by the P2b water tank and the pump line. */
    public static final SpeciesId WATER = new SpeciesId("water");

    /** Legacy and current tank field (mol of water). */
    public static final String TAG_WATER_MOLES = "waterMoles";
    /** Optional compound holding non-water species amounts in mol. */
    public static final String TAG_SPECIES_MOLES = "speciesMoles";
    /** Pump active flag. */
    public static final String TAG_ACTIVE = "active";
    /** Pump tick counter. */
    public static final String TAG_TICKS = "ticks";
    /** Pump cumulative moved water in mol. */
    public static final String TAG_MOVED_MOLES = "movedMoles";

    private NeoDeviceNbt()
    {
    }

    /** Water moles written to the legacy {@code waterMoles} field. */
    public static double encodeWaterMoles(Inventory inventory)
    {
        if (inventory == null) return 0.0;
        double water = inventory.amount(WATER);
        return Double.isFinite(water) && water > 0.0 ? water : 0.0;
    }

    /** Non-water species written to the optional {@code speciesMoles} compound. */
    public static Map<String, Double> encodeTankExtras(Inventory inventory)
    {
        Map<String, Double> extras = new LinkedHashMap<>();
        if (inventory == null) return extras;
        for (SpeciesId species : inventory.components())
        {
            if (species == null || WATER.equals(species)) continue;
            double amount = inventory.amount(species);
            if (Double.isFinite(amount) && amount > 0.0)
                extras.put(species.value(), amount);
        }
        return extras;
    }

    /**
     * Decodes a tank holdup from the legacy water field plus optional extras.
     *
     * <p>Water is canonical for the old field and is filled first, so legacy
     * saves keep their exact behaviour when no extras are present. Extra
     * species are accepted only when finite, positive and inside the remaining
     * capacity; invalid entries are ignored instead of producing negative or
     * non-finite NBT state.</p>
     */
    public static Inventory decodeTank(double legacyWaterMoles,
                                       Map<String, Double> extraSpecies,
                                       double capacityMoles)
    {
        Inventory inventory = com.chemical.core.stream.StreamApi.newInventory();
        double capacity = Double.isFinite(capacityMoles) && capacityMoles > 0.0 ? capacityMoles : 0.0;
        double remaining = capacity;
        double water = Math.min(sanitizeAmount(legacyWaterMoles), remaining);
        if (water > 0.0)
        {
            inventory.setAmount(WATER, water);
            remaining -= water;
        }
        if (extraSpecies != null)
        {
            for (Map.Entry<String, Double> entry : extraSpecies.entrySet())
            {
                if (remaining <= 0.0) break;
                String id = entry.getKey();
                if (id == null || id.isBlank() || WATER.value().equals(id)) continue;
                Double raw = entry.getValue();
                double amount = sanitizeAmount(raw == null ? 0.0 : raw);
                if (!(amount > 0.0)) continue;
                double accepted = Math.min(amount, remaining);
                inventory.setAmount(new SpeciesId(id), accepted);
                remaining -= accepted;
            }
        }
        return inventory;
    }

    /** Pump moved counter: finite and non-negative, otherwise 0. */
    public static double decodeMovedMoles(double savedMovedMoles)
    {
        return Double.isFinite(savedMovedMoles) && savedMovedMoles > 0.0 ? savedMovedMoles : 0.0;
    }

    /** Pump tick counter: negative values fall back to 0. */
    public static long decodeTicks(long savedTicks)
    {
        return savedTicks < 0L ? 0L : savedTicks;
    }

    private static double sanitizeAmount(double raw)
    {
        return Double.isFinite(raw) && raw > 0.0 ? raw : 0.0;
    }
}
