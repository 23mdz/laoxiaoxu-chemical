package com.chemical.core.multiblock;

import javax.annotation.Nullable;

/**
 * V9 scaling: fixed and count-driven capacity / stage specifications.
 *
 * <p>Schema 1 as shipped in V9-a only accepted {@code mode:"fixed"}. V9-b adds
 * two count-driven modes:</p>
 * <ul>
 *   <li>{@code capacity_ml.mode:"per_interior"}: effective capacity =
 *       {@code clamp(base + value * interiorCount, min, max)};</li>
 *   <li>{@code stage_count.mode:"per_shell_layer"}: theoretical stages =
 *       {@code clamp(base + value * shellLayers, min, max)}.</li>
 * </ul>
 *
 * <p>Effective values are applied once at formation and then live in the
 * controller's container/settings; they are never recomputed on load, so a
 * player's later edits are kept. A {@code BROKEN} controller that recovers or
 * is assembled again re-applies the current pattern's scaling.</p>
 *
 * <p>Capacity never shrinks below the current contents: the helper
 * {@link #protectContents(int, double)} returns the capacity actually applied
 * and the controller records {@code CAPACITY_CLAMPED} when it differs from the
 * desired value.</p>
 */
public final class MultiblockScaling
{
    public static final int MIN_CAPACITY_ML = 1;
    public static final int MAX_CAPACITY_ML = 1_000_000;
    public static final int MIN_STAGE_COUNT = 1;
    public static final int MAX_STAGE_COUNT = 100;
    /** Base capacity of the CSTR {@code base_kind} ({@code ContinuousProcessBlockEntity.Kind}). */
    public static final int DEFAULT_CSTR_CAPACITY_ML = 4_000;
    /** Base capacity of the distillation {@code base_kind}. */
    public static final int DEFAULT_DISTILLATION_CAPACITY_ML = 6_000;
    /** Base stage count of the distillation {@code base_kind}. */
    public static final int DEFAULT_STAGE_COUNT = 10;

    public static final MultiblockScaling NONE = new MultiblockScaling(null, null, null, null);

    /**
     * {@code clamp(base + value * interiorCount, min, max)} for capacity.
     * {@code min}/{@code max} default to the global capacity bounds when the
     * JSON omits them; {@code base} may sit outside the clamp range (the tower's
     * stage ramp does: base 8, min 10).
     */
    public record CapacityRamp(int base, int value, int min, int max)
    {
        public CapacityRamp
        {
            if (min < MIN_CAPACITY_ML || max > MAX_CAPACITY_ML || min > max)
                throw new IllegalArgumentException("capacity_ml min/max out of range: " + min + ".." + max);
            if (base < MIN_CAPACITY_ML || base > MAX_CAPACITY_ML)
                throw new IllegalArgumentException("capacity_ml base out of range: " + base);
            if (value < 0 || value > MAX_CAPACITY_ML)
                throw new IllegalArgumentException("capacity_ml value out of range: " + value);
        }

        public int apply(int interiorCount)
        {
            long raw = (long) base + (long) value * Math.max(0, interiorCount);
            return (int) Math.max(min, Math.min(max, raw));
        }
    }

    /** {@code clamp(base + value * shellLayers, min, max)} for stage_count. */
    public record StageRamp(int base, int value, int min, int max)
    {
        public StageRamp
        {
            if (min < MIN_STAGE_COUNT || max > MAX_STAGE_COUNT || min > max)
                throw new IllegalArgumentException("stage_count min/max out of range: " + min + ".." + max);
            if (base < MIN_STAGE_COUNT || base > MAX_STAGE_COUNT)
                throw new IllegalArgumentException("stage_count base out of range: " + base);
            if (value < 0 || value > MAX_STAGE_COUNT)
                throw new IllegalArgumentException("stage_count value out of range: " + value);
        }

        public int apply(int shellLayers)
        {
            long raw = (long) base + (long) value * Math.max(0, shellLayers);
            return (int) Math.max(min, Math.min(max, raw));
        }
    }

    @Nullable
    private final Integer capacityMl;
    @Nullable
    private final CapacityRamp capacityPerInterior;
    @Nullable
    private final Integer stageCount;
    @Nullable
    private final StageRamp stagePerShellLayer;

    /** Fixed-mode constructor kept from V9-a. */
    public MultiblockScaling(@Nullable Integer capacityMl, @Nullable Integer stageCount)
    {
        this(capacityMl, null, stageCount, null);
    }

    public MultiblockScaling(@Nullable Integer capacityMl, @Nullable CapacityRamp capacityPerInterior,
                             @Nullable Integer stageCount, @Nullable StageRamp stagePerShellLayer)
    {
        if (capacityMl != null && capacityPerInterior != null)
            throw new IllegalArgumentException("capacity_ml declares both fixed and per_interior");
        if (stageCount != null && stagePerShellLayer != null)
            throw new IllegalArgumentException("stage_count declares both fixed and per_shell_layer");
        if (capacityMl != null && (capacityMl < MIN_CAPACITY_ML || capacityMl > MAX_CAPACITY_ML))
            throw new IllegalArgumentException("capacity_ml out of range: " + capacityMl);
        if (stageCount != null && (stageCount < MIN_STAGE_COUNT || stageCount > MAX_STAGE_COUNT))
            throw new IllegalArgumentException("stage_count out of range: " + stageCount);
        this.capacityMl = capacityMl;
        this.capacityPerInterior = capacityPerInterior;
        this.stageCount = stageCount;
        this.stagePerShellLayer = stagePerShellLayer;
    }

    /** Base capacity of a {@code base_kind}, used when a per_interior spec omits {@code base}. */
    public static int defaultCapacityBase(@Nullable String baseKind)
    {
        return "distillation_column".equals(baseKind) ? DEFAULT_DISTILLATION_CAPACITY_ML : DEFAULT_CSTR_CAPACITY_ML;
    }

    /** Fixed capacity value, or null for an absent / per_interior spec. */
    @Nullable
    public Integer capacityMl()
    {
        return capacityMl;
    }

    /** Per-interior capacity ramp, or null for a fixed / absent spec. */
    @Nullable
    public CapacityRamp capacityPerInterior()
    {
        return capacityPerInterior;
    }

    /** Fixed stage count, or null for an absent / per_shell_layer spec. */
    @Nullable
    public Integer stageCount()
    {
        return stageCount;
    }

    /** Per-shell-layer stage ramp, or null for a fixed / absent spec. */
    @Nullable
    public StageRamp stagePerShellLayer()
    {
        return stagePerShellLayer;
    }

    public boolean isPerInterior()
    {
        return capacityPerInterior != null;
    }

    public boolean isPerShellLayer()
    {
        return stagePerShellLayer != null;
    }

    /** True when either a fixed or a count-driven capacity is declared. */
    public boolean hasCapacitySpec()
    {
        return capacityMl != null || capacityPerInterior != null;
    }

    public boolean hasStageCount()
    {
        return stageCount != null || stagePerShellLayer != null;
    }

    /**
     * Effective capacity without an interior count (V9-a call shape): the fixed
     * value when declared, else the base capacity. A per_interior spec needs
     * {@link #capacityFor(int, int)}.
     */
    public int capacityFor(int baseCapacityMl)
    {
        return capacityMl != null ? capacityMl : baseCapacityMl;
    }

    /**
     * Effective capacity at formation: the fixed value, the per_interior ramp
     * applied to the pattern's interior count, or the base kind capacity.
     */
    public int capacityFor(int baseCapacityMl, int interiorCount)
    {
        if (capacityMl != null) return capacityMl;
        if (capacityPerInterior != null) return capacityPerInterior.apply(interiorCount);
        return baseCapacityMl;
    }

    /** Effective stage count without shell layers (V9-a call shape). */
    public int stageCountFor(int baseStageCount)
    {
        return stageCount != null ? stageCount : baseStageCount;
    }

    /**
     * Effective stage count at formation: the fixed value, the per_shell_layer
     * ramp applied to the pattern's shell layer count, or the base stage count.
     */
    public int stageCountFor(int baseStageCount, int shellLayers)
    {
        if (stageCount != null) return stageCount;
        if (stagePerShellLayer != null) return stagePerShellLayer.apply(shellLayers);
        return baseStageCount;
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
