package com.chemical.container;

import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Transfer helpers between chemical containers.
 *
 * <p>Transfers are mass conserving and carry the assay (purity) of the moved
 * substance along with it: pouring a 68 % acid into a beaker leaves 68 % acid
 * in the beaker instead of silently upgrading it to 100 %.</p>
 */
public final class ContainerTransfer
{
    private ContainerTransfer()
    {
    }

    /**
     * Moves as much as fits from source to target. When {@code fluidsOnly} is
     * set, solids stay behind. Returns grams moved.
     */
    public static double move(IChemicalContainer source, IChemicalContainer target, boolean fluidsOnly)
    {
        if (source == null || target == null) return 0;
        double moved = 0;
        for (Map.Entry<String, Double> e : new LinkedHashMap<>(source.getContents()).entrySet())
        {
            String id = e.getKey();
            if (fluidsOnly)
            {
                var substance = SubstanceManager.getOrFallback(id);
                if (substance.state() == SubstanceState.SOLID) continue;
            }
            double free = target.getFreeVolume();
            if (free <= 1e-6) break;
            double perGram = SubstanceManager.getOrFallback(id).volumeOf(1.0);
            if (perGram <= 1e-12) continue;
            double take = Math.min(source.getMass(id), free / perGram);
            if (take <= 1e-9) continue;

            // remember the source assay and the target mix before the transfer,
            // because insert() only knows about pure material
            double sourcePurity = source.getPurity(id);
            double existing = target.getMass(id);
            double existingPurity = existing > 0 ? target.getPurity(id) : sourcePurity;

            double got = source.extract(id, take);
            double leftover = target.insert(id, got);
            if (leftover > 0) source.insert(id, leftover);
            double arrived = got - leftover;
            if (arrived <= 1e-12) continue;
            moved += arrived;
            if (sourcePurity < 1.0 - 1e-9)
            {
                double total = existing + arrived;
                if (total > 1e-12)
                    target.setPurity(id, (existingPurity * existing + sourcePurity * arrived) / total);
            }
        }
        return moved;
    }
}
