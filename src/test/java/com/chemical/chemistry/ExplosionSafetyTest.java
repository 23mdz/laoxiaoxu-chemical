package com.chemical.chemistry;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2.1b: the pure parts of the explosion guardrail - radius cap, safe drop
 * position and the default drops policy. The world-level preserves behaviour
 * (real blast, container NBT, no duplicate drops) runs in the headless
 * {@code ContainerSelfTest} against a live {@code ServerLevel}.
 */
class ExplosionSafetyTest
{
    @Test
    void radiusIsCappedAndGrowsWithTheEquivalentMass()
    {
        assertEquals(2.0, ExplosionSafety.radiusFor(0.25), 1e-9);
        assertEquals(1.0 + 2.0 * Math.sqrt(0.05), ExplosionSafety.radiusFor(0.05), 1e-9);
        assertEquals(SafetyRegistry.explosionRadiusCap(), ExplosionSafety.radiusFor(1.0e6), 1e-9);
    }

    @Test
    void nonPositiveOrNonFiniteMassHasNoBlastRadius()
    {
        assertEquals(0.0, ExplosionSafety.radiusFor(0.0));
        assertEquals(0.0, ExplosionSafety.radiusFor(-1.0));
        assertEquals(0.0, ExplosionSafety.radiusFor(Double.NaN));
        assertEquals(0.0, ExplosionSafety.radiusFor(Double.POSITIVE_INFINITY));
    }

    @Test
    void safeDropPositionPrefersTheCentreAndScansUpwards()
    {
        BlockPos centre = new BlockPos(3, 70, -2);
        assertEquals(centre, ExplosionSafety.safeDropPosition(centre, pos -> true));
        assertEquals(centre.above(), ExplosionSafety.safeDropPosition(centre, pos -> pos.getY() > 70));
        // a fully blocked column falls back to the block above the centre
        assertEquals(centre.above(), ExplosionSafety.safeDropPosition(centre, pos -> false));
    }

    @Test
    void explosionDropsArePreservedByDefault()
    {
        assertTrue(SafetyRegistry.preserveExplosionDrops());
        assertTrue(SafetyRegistry.explosionEnabled());
    }
}
