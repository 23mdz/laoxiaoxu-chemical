package com.chemical.apparatus.flowsheet;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.IChemicalContainer;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.impl.ArrayInventory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Bridges the gram-based world containers (vessels, pump tanks, pipe buffers,
 * jackets) and the mol-based P3 core inventories.
 *
 * <p>All conversions go through the registered {@link Substance}: grams are
 * authoritative in the world, moles are authoritative inside the flowsheet.
 * Unknown ids fall back to the same neutral placeholder the container layer
 * uses, so a deleted data-pack substance cannot break a running network.</p>
 */
final class HoldupSync
{
    /** Ideal-gas volume used by {@link Substance#volumeOf(double)}. */
    private static final double GAS_MOLAR_VOLUME_ML = Substance.GAS_MOLAR_VOLUME_ML;

    private HoldupSync()
    {
    }

    static Substance substance(String id)
    {
        return SubstanceManager.getOrFallback(id);
    }

    static double molarMass(String id)
    {
        double mass = substance(id).molarMass();
        return mass > 1.0e-9 ? mass : 1.0;
    }

    static double gramsToMol(String id, double grams)
    {
        return grams / molarMass(id);
    }

    static double molToGrams(String id, double mol)
    {
        return mol * molarMass(id);
    }

    /** Millilitres occupied by {@code grams} of one substance. */
    static double volumeMl(String id, double grams)
    {
        if (grams <= 0.0) return 0.0;
        return substance(id).volumeOf(grams);
    }

    /** Millilitres occupied by {@code mol} of one substance. */
    static double volumeMl(SpeciesId id, double mol)
    {
        return volumeMl(id.value(), molToGrams(id.value(), mol));
    }

    static Phase phaseOf(String id)
    {
        SubstanceState state = substance(id).state();
        return switch (state)
        {
            case SOLID -> Phase.SOLID;
            case GAS -> Phase.GAS;
            default -> Phase.LIQUID;
        };
    }

    /** Dominant phase of an inventory by volume (liquid when empty). */
    static Phase dominantPhase(Inventory inventory)
    {
        double best = -1.0;
        Phase phase = Phase.LIQUID;
        for (SpeciesId id : inventory.components())
        {
            double ml = volumeMl(id, inventory.amount(id));
            if (ml > best)
            {
                best = ml;
                phase = phaseOf(id.value());
            }
        }
        return phase;
    }

    /** Copies a container's contents/state into a core inventory (mol). */
    static void read(IChemicalContainer container, ArrayInventory inventory)
    {
        inventory.clear();
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
        {
            double grams = entry.getValue();
            if (grams <= 0.0 || !Double.isFinite(grams)) continue;
            inventory.add(new SpeciesId(entry.getKey()), gramsToMol(entry.getKey(), grams));
        }
        inventory.setTemperatureK(Math.max(1.0, container.getTemperature() + 273.15));
        double boostKpa = Math.max(0.0, container.getPressureBoostKpa());
        inventory.setPressurePa(101_325.0 + boostKpa * 1000.0);
        inventory.setPhase(dominantPhase(inventory));
    }

    /** Snapshot of the world masses (grams) used to diff a committed step. */
    static Map<String, Double> snapshotGrams(IChemicalContainer container)
    {
        return new LinkedHashMap<>(container.getContents());
    }

    /** Total volume of an inventory in millilitres. */
    static double totalVolumeMl(Inventory inventory)
    {
        double total = 0.0;
        for (SpeciesId id : inventory.components())
        {
            double ml = volumeMl(id, inventory.amount(id));
            if (Double.isFinite(ml) && ml > 0.0) total += ml;
        }
        return total;
    }

    /** Volume in millilitres of the molar amounts carried by a stream step. */
    static double stepVolumeMl(Map<SpeciesId, Double> molesPerStep)
    {
        double total = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : molesPerStep.entrySet())
        {
            double mol = entry.getValue();
            if (!(mol > 0.0) || !Double.isFinite(mol)) continue;
            double ml = volumeMl(entry.getKey(), mol);
            if (Double.isFinite(ml)) total += ml;
        }
        return total;
    }

    static Set<String> speciesIds(Inventory inventory)
    {
        Set<String> ids = new LinkedHashSet<>();
        for (SpeciesId id : inventory.components()) ids.add(id.value());
        return ids;
    }

    /**
     * Applies the difference between the committed inventory and the gram
     * snapshot to the real container.
     *
     * @return the amount (grams) that did not fit back into the container
     *         (should normally be zero; positive values indicate a capacity
     *         mismatch and are reported instead of silently dropped)
     */
    static double applyDelta(IChemicalContainer container,
                             Map<String, Double> startGrams,
                             Inventory target)
    {
        Set<String> ids = new LinkedHashSet<>(startGrams.keySet());
        ids.addAll(speciesIds(target));
        double leftover = 0.0;
        for (String id : ids)
        {
            double before = startGrams.getOrDefault(id, 0.0);
            double after = molToGrams(id, target.amount(new SpeciesId(id)));
            if (!Double.isFinite(after) || after < 0.0) after = 0.0;
            double diff = after - before;
            if (diff > 1.0e-9)
            {
                leftover += container.insert(id, diff);
            }
            else if (diff < -1.0e-9)
            {
                container.extract(id, -diff);
            }
        }
        return leftover;
    }

    /** Copies the non-zero component ids of an inventory into a list. */
    static Collection<SpeciesId> componentSnapshot(Inventory inventory)
    {
        return new ArrayList<>(inventory.components());
    }

    /** True when the difference between two gram snapshots exceeds {@code grams}. */
    static boolean changed(Map<String, Double> a, Map<String, Double> b, double grams)
    {
        Set<String> ids = new LinkedHashSet<>(a.keySet());
        ids.addAll(b.keySet());
        for (String id : ids)
        {
            if (Math.abs(a.getOrDefault(id, 0.0) - b.getOrDefault(id, 0.0)) > grams) return true;
        }
        return false;
    }
}
