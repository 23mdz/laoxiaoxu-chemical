package com.chemical.core.multiblock;

import javax.annotation.Nullable;

/**
 * V9-a scaling: only {@code mode:"fixed"} from the pattern JSON is implemented.
 * {@code per_interior} / {@code per_shell_layer} arrive with 9-b.
 *
 * <p>Capacity never shrinks below the current contents: the helper
 * {@link #protectContents(int, double)} returns the capacity actually applied
 * and the controller records {@code CAPACITY_CLAMPED} when it differs from the
 * desired value.</p>
 */
public record MultiblockScaling(@Nullable Integer capacityMl, @Nullable Integer stageCount)
{
    public static final int MAX_CAPACITY_ML = 1_000_000;
    public static final int MIN_CAPACITY_ML = 1;
    public static final int MAX_STAGE_COUNT = 100;

    public static final MultiblockScaling NONE = new MultiblockScaling(null, null);

    public MultiblockScaling
    {
        if (capacityMl != null && (capacityMl < MIN_CAPACITY_ML || capacityMl > MAX_CAPACITY_ML))
            throw new IllegalArgumentException("capacity_ml out of range: " + capacityMl);
        if (stageCount != null && (stageCount < 1 || stageCount > MAX_STAGE_COUNT))
            throw new IllegalArgumentException("stage_count out of range: " + stageCount);
    }

    /** Effective capacity: the fixed value when declared, else the base capacity. */
    public int capacityFor(int baseCapacityMl)
    {
        return capacityMl != null ? capacityMl : baseCapacityMl;
    }

    /** Effective stage count: the fixed value when declared, else the base value. */
    public int stageCountFor(int baseStageCount)
    {
        return stageCount != null ? stageCount : baseStageCount;
    }

    public boolean hasStageCount()
    {
        return stageCount != null;
    }

    /** Never shrink below the contents; the result is at least the desired capacity. */
    public static int protectContents(int desiredCapacityMl, double currentVolumeMl)
    {
        double volume = Double.isFinite(currentVolumeMl) ? Math.max(0.0, currentVolumeMl) : 0.0;
        int needed = (int) Math.ceil(volume);
        return Math.max(desiredCapacityMl, needed);
    }

    /** True when {@link #protectContents(int, double)} had to raise the capacity. */
    public static boolean wouldClamp(int desiredCapacityMl, double currentVolumeMl)
    {
        return protectContents(desiredCapacityMl, currentVolumeMl) > desiredCapacityMl;
    }
}
