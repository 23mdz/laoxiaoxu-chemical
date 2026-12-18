package com.chemical.multiblock;

import com.chemical.core.multiblock.MultiblockLifecycle;
import com.chemical.core.multiblock.MultiblockLifecycle.Outcome;
import com.chemical.core.multiblock.MultiblockState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-a forming / breaking / unloaded transition rules. */
class MultiblockLifecycleTest
{
    @Test
    void idleNeverAutoForms()
    {
        assertEquals(MultiblockState.IDLE, MultiblockLifecycle.evaluate(MultiblockState.IDLE, Outcome.MATCH));
        assertEquals(MultiblockState.IDLE, MultiblockLifecycle.evaluate(MultiblockState.IDLE, Outcome.MISMATCH));
        assertEquals(MultiblockState.IDLE, MultiblockLifecycle.evaluate(MultiblockState.IDLE, Outcome.UNLOADED));
        assertFalse(MultiblockLifecycle.trackStructure(MultiblockState.IDLE));
    }

    @Test
    void formedStaysFormedOnMatchAndBreaksOnMismatch()
    {
        assertEquals(MultiblockState.FORMED, MultiblockLifecycle.evaluate(MultiblockState.FORMED, Outcome.MATCH));
        assertEquals(MultiblockState.BROKEN, MultiblockLifecycle.evaluate(MultiblockState.FORMED, Outcome.MISMATCH));
        assertTrue(MultiblockLifecycle.trackStructure(MultiblockState.FORMED));
    }

    @Test
    void brokenAutoRecoversOnMatch()
    {
        assertEquals(MultiblockState.FORMED, MultiblockLifecycle.evaluate(MultiblockState.BROKEN, Outcome.MATCH));
        assertEquals(MultiblockState.BROKEN, MultiblockLifecycle.evaluate(MultiblockState.BROKEN, Outcome.MISMATCH));
        assertTrue(MultiblockLifecycle.trackStructure(MultiblockState.BROKEN));
    }

    @Test
    void unloadedIsTransientAndPreservesTheIntent()
    {
        assertEquals(MultiblockState.UNLOADED, MultiblockLifecycle.evaluate(MultiblockState.FORMED, Outcome.UNLOADED));
        assertEquals(MultiblockState.UNLOADED, MultiblockLifecycle.evaluate(MultiblockState.BROKEN, Outcome.UNLOADED));
        assertEquals(MultiblockState.FORMED,
                MultiblockLifecycle.persistedOf(MultiblockState.UNLOADED, MultiblockState.FORMED));
        assertEquals(MultiblockState.BROKEN,
                MultiblockLifecycle.persistedOf(MultiblockState.UNLOADED, MultiblockState.BROKEN));
        assertEquals(MultiblockState.IDLE,
                MultiblockLifecycle.persistedOf(MultiblockState.UNLOADED, MultiblockState.IDLE));
        assertFalse(MultiblockState.UNLOADED.persistable());
    }

    @Test
    void persistedNamesAndMissingValuesDegradeToIdle()
    {
        assertEquals("idle", MultiblockState.IDLE.persistedName());
        assertEquals("formed", MultiblockState.FORMED.persistedName());
        assertEquals("broken", MultiblockState.BROKEN.persistedName());
        assertEquals("unloaded", MultiblockState.UNLOADED.persistedName());
        assertEquals(MultiblockState.IDLE, MultiblockState.fromPersisted(null));
        assertEquals(MultiblockState.IDLE, MultiblockState.fromPersisted("something-else"));
        assertEquals(MultiblockState.IDLE, MultiblockState.fromPersisted("unloaded"));
        assertEquals(MultiblockState.UNLOADED, MultiblockState.fromName("unloaded"));
        assertEquals(MultiblockState.FORMED, MultiblockState.fromName("FORMED"));
    }

    @Test
    void persistedOfKeepsPersistableStatesAndDefaultsToIdle()
    {
        assertEquals(MultiblockState.FORMED, MultiblockLifecycle.persistedOf(MultiblockState.FORMED, null));
        assertEquals(MultiblockState.IDLE, MultiblockLifecycle.persistedOf(null, null));
        assertEquals(MultiblockState.IDLE, MultiblockLifecycle.persistedOf(MultiblockState.IDLE, MultiblockState.FORMED));
    }
}
