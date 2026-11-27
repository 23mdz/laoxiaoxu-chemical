package com.chemical.container;

import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Transfer helpers between chemical containers.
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
        double moved = 0;
        for (Map.Entry<String, Double> e : new LinkedHashMap<>(source.getContents()).entrySet())
        {
            if (fluidsOnly)
            {
                var substance = SubstanceManager.getOrFallback(e.getKey());
                if (substance.state() == SubstanceState.SOLID) continue;
            }
            double free = target.getFreeVolume();
            if (free <= 1e-6) break;
            double perGram = SubstanceManager.getOrFallback(e.getKey()).volumeOf(1.0);
            double take = Math.min(e.getValue(), free / perGram);
            if (take <= 0) continue;
            double got = source.extract(e.getKey(), take);
            double leftover = target.insert(e.getKey(), got);
            if (leftover > 0) source.insert(e.getKey(), leftover);
            moved += got - leftover;
        }
        return moved;
    }
}
