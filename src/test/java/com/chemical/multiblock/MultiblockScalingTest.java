package com.chemical.multiblock;

import com.chemical.core.multiblock.MultiblockScaling;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-a fixed scaling and the "never shrink below contents" rule. */
class MultiblockScalingTest
{
    @Test
    void fixedValuesOverrideTheKindBases()
    {
        MultiblockScaling scaling = new MultiblockScaling(17500, 22);
        assertEquals(17500, scaling.capacityFor(4000));
        assertEquals(22, scaling.stageCountFor(10));
        assertTrue(scaling.hasStageCount());
    }

    @Test
    void absentScalingKeepsTheKindBase()
    {
        assertEquals(4000, MultiblockScaling.NONE.capacityFor(4000));
        assertEquals(10, MultiblockScaling.NONE.stageCountFor(10));
        assertFalse(MultiblockScaling.NONE.hasStageCount());
    }

    @Test
    void contentsAreNeverClampedBelowTheirCurrentVolume()
    {
        assertEquals(17500, MultiblockScaling.protectContents(17500, 100.0));
        assertEquals(20000, MultiblockScaling.protectContents(17500, 20000.0));
        assertEquals(17501, MultiblockScaling.protectContents(17500, 17500.5));
        assertEquals(0, MultiblockScaling.protectContents(17500, Double.NaN) - 17500);
        assertFalse(MultiblockScaling.wouldClamp(17500, 17500.0));
        assertTrue(MultiblockScaling.wouldClamp(17500, 17500.01));
    }

    @Test
    void constructorRejectsOutOfRangeValues()
    {
        assertThrows(IllegalArgumentException.class, () -> new MultiblockScaling(0, null));
        assertThrows(IllegalArgumentException.class, () -> new MultiblockScaling(1_000_001, null));
        assertThrows(IllegalArgumentException.class, () -> new MultiblockScaling(null, 0));
        assertThrows(IllegalArgumentException.class, () -> new MultiblockScaling(null, 101));
    }
}
