package com.chemical.chemistry;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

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

    @Test
    void scorchOffsetsStayInsideTheRadiusOneNeighbourhood()
    {
        assertEquals(27, ExplosionSafety.scorchOffsets().size());
        for (BlockPos offset : ExplosionSafety.scorchOffsets())
        {
            assertTrue(Math.abs(offset.getX()) <= ExplosionSafety.SCORCH_RADIUS);
            assertTrue(Math.abs(offset.getY()) <= ExplosionSafety.SCORCH_RADIUS);
            assertTrue(Math.abs(offset.getZ()) <= ExplosionSafety.SCORCH_RADIUS);
        }
    }

    @Test
    void scorchSelectionKeepsAtMostNineAndStartsWithTheBlastLayer()
    {
        BlockPos centre = new BlockPos(7, 64, -11);
        List<BlockPos> selected = ExplosionSafety.selectScorchPositions(centre, pos -> true);
        assertEquals(9, ExplosionSafety.SCORCH_LIMIT);
        assertEquals(ExplosionSafety.SCORCH_LIMIT, selected.size());
        assertEquals(selected.size(), new HashSet<>(selected).size());
        for (BlockPos pos : selected)
            assertEquals(centre.getY(), pos.getY());
    }

    @Test
    void scorchSelectionUsesTheEligibilityPredicate()
    {
        BlockPos centre = new BlockPos(-3, 12, 5);
        assertEquals(List.of(centre), ExplosionSafety.selectScorchPositions(centre, centre::equals));

        List<BlockPos> floor = ExplosionSafety.selectScorchPositions(
                centre, pos -> pos.getY() == centre.getY() - 1);
        assertEquals(ExplosionSafety.SCORCH_LIMIT, floor.size());
        for (BlockPos pos : floor)
            assertEquals(centre.getY() - 1, pos.getY());
    }

    // ------------------------------------------------- V2.1 shell materials ----

    @Test
    void shatteringShellsKeepTheRadiusAndDeformingShellsContainIt()
    {
        double base = ExplosionSafety.radiusFor(1.0);
        // glass and ceramic shatter: the blast keeps the full radius
        assertEquals(base, ExplosionSafety.radiusFor(1.0, "beaker"), 1e-9);
        assertEquals(base, ExplosionSafety.radiusFor(1.0, "mortar"), 1e-9);
        // steel and teflon deform: 60% of the radius
        assertEquals(base * ExplosionSafety.DEFORM_RADIUS_MULTIPLIER,
                ExplosionSafety.radiusFor(1.0, "pump"), 1e-9);
        assertEquals(base * ExplosionSafety.DEFORM_RADIUS_MULTIPLIER,
                ExplosionSafety.radiusFor(1.0, "valve"), 1e-9);
        // unknown apparatus ids fall back to the default glass material
        assertEquals(base, ExplosionSafety.radiusFor(1.0, "no_such_apparatus"), 1e-9);
        // the material never lifts the configured cap and keeps zero mass at zero
        assertEquals(SafetyRegistry.explosionRadiusCap(),
                ExplosionSafety.radiusFor(1.0e6, "beaker"), 1e-9);
        assertEquals(0.0, ExplosionSafety.radiusFor(0.0, "pump"));
    }

    @Test
    void failureModeDecidesTheBlastPresentation()
    {
        assertEquals(MaterialRegistry.FailureMode.SHATTER, MaterialRegistry.failure("beaker"));
        assertEquals(MaterialRegistry.FailureMode.DEFORM, MaterialRegistry.failure("pump"));
        // a deforming shell scorches fewer blocks than a shattering one
        assertEquals(ExplosionSafety.SCORCH_LIMIT, ExplosionSafety.scorchLimit("beaker"));
        assertEquals(ExplosionSafety.DEFORM_SCORCH_LIMIT, ExplosionSafety.scorchLimit("compressor"));
        BlockPos centre = new BlockPos(6, 41, -8);
        assertEquals(ExplosionSafety.DEFORM_SCORCH_LIMIT,
                ExplosionSafety.selectScorchPositions(centre,
                        ExplosionSafety.DEFORM_SCORCH_LIMIT, pos -> true).size());
        // glass shards are louder / more numerous than the smoke of a bent hull
        assertTrue(ExplosionSafety.SHATTER_PARTICLES > ExplosionSafety.DEFORM_PARTICLES);
        assertTrue(ExplosionSafety.SHATTER_RADIUS_MULTIPLIER
                > ExplosionSafety.DEFORM_RADIUS_MULTIPLIER);
    }
}
