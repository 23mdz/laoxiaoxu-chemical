package com.chemical.blockentity;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.3b: the titration NBT codec of {@link VesselBlockEntity}. The block
 * entity itself cannot be constructed headless (it needs the Forge block
 * entity registry), but {@code saveAdditional}/{@code getUpdateTag}/{@code load}
 * all delegate to the two pure codec methods tested here, so the persisted
 * shape and the NaN "not reached" sentinel are pinned without a level.
 *
 * <p>The full instance save/load round-trip is exercised by the headless
 * server self-test once a vessel is placed; this test guarantees the codec
 * stays reversible and keeps malformed tags out of the gameplay state.</p>
 */
class VesselTitrationNbtTest
{
    private static final double EPS = 1e-9;

    @Test
    void roundtripKeepsTheVolumeAndTheEndpoint()
    {
        CompoundTag tag = new CompoundTag();
        VesselBlockEntity.saveTitration(tag, 6.0, 6.0, 7.04);
        assertTrue(tag.contains("titration"));

        double[] state = VesselBlockEntity.readTitration(tag, null);
        assertEquals(6.0, state[0], EPS);
        assertEquals(6.0, state[1], EPS);
        assertEquals(7.04, state[2], EPS);
    }

    @Test
    void nanEndpointMeansNotReached()
    {
        CompoundTag tag = new CompoundTag();
        VesselBlockEntity.saveTitration(tag, 3.0, Double.NaN, Double.NaN);
        // the endpoint tags are omitted, not persisted as NaN
        assertFalse(tag.getCompound("titration").contains("endpoint_ml"));
        assertFalse(tag.getCompound("titration").contains("endpoint_ph"));

        double[] state = VesselBlockEntity.readTitration(tag, null);
        assertEquals(3.0, state[0], EPS);
        assertTrue(Double.isNaN(state[1]), "endpoint mL must stay NaN before the crossing");
        assertTrue(Double.isNaN(state[2]), "endpoint pH must stay NaN before the crossing");
    }

    @Test
    void absentTitrationTagResetsToZeroAndNotReached()
    {
        double[] state = VesselBlockEntity.readTitration(new CompoundTag(), new ArrayList<>());
        assertArrayEquals(new double[]{0.0, Double.NaN, Double.NaN}, state);
    }

    @Test
    void malformedValuesAreClampedAndReported()
    {
        CompoundTag tag = new CompoundTag();
        CompoundTag titration = new CompoundTag();
        titration.putDouble("ml", -5.0);
        titration.putDouble("endpoint_ml", 1.0);
        titration.putDouble("endpoint_ph", 99.0);
        tag.put("titration", titration);

        List<String> diagnostics = new ArrayList<>();
        double[] state = VesselBlockEntity.readTitration(tag, diagnostics);
        assertEquals(0.0, state[0], EPS);
        assertEquals(1.0, state[1], EPS);
        assertEquals(14.0, state[2], EPS, "pH is clamped to the 0..14 scale");
        assertTrue(diagnostics.contains("nbt_clamped:titration.ml"), diagnostics.toString());
        assertTrue(diagnostics.contains("nbt_clamped:titration.endpoint_ph"), diagnostics.toString());
    }

    @Test
    void nonFiniteValuesAreRejectedAndReported()
    {
        CompoundTag tag = new CompoundTag();
        CompoundTag titration = new CompoundTag();
        titration.putDouble("ml", Double.NaN);
        titration.putDouble("endpoint_ml", 5.0);
        titration.putDouble("endpoint_ph", Double.POSITIVE_INFINITY);
        tag.put("titration", titration);

        List<String> diagnostics = new ArrayList<>();
        double[] state = VesselBlockEntity.readTitration(tag, diagnostics);
        assertEquals(0.0, state[0], EPS);
        assertEquals(5.0, state[1], EPS);
        assertEquals(0.0, state[2], EPS, "a non-finite pH falls back to 0");
        assertTrue(diagnostics.contains("nbt_invalid:titration.ml"), diagnostics.toString());
        assertTrue(diagnostics.contains("nbt_invalid:titration.endpoint_ph"), diagnostics.toString());
    }

    @Test
    void anIncompleteEndpointIsDropped()
    {
        CompoundTag tag = new CompoundTag();
        CompoundTag titration = new CompoundTag();
        titration.putDouble("ml", 4.0);
        titration.putDouble("endpoint_ml", 4.0);
        tag.put("titration", titration);

        double[] state = VesselBlockEntity.readTitration(tag, null);
        assertEquals(4.0, state[0], EPS);
        assertTrue(Double.isNaN(state[1]), "an endpoint without a pH is not an endpoint");
        assertTrue(Double.isNaN(state[2]));
    }
}
