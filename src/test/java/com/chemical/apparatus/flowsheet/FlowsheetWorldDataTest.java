package com.chemical.apparatus.flowsheet;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests of the P2.11 per-level commit-default record.
 *
 * <p>{@link FlowsheetWorldData} is a plain {@code SavedData} payload: the tests
 * build the record and its NBT by hand, so no {@code ServerLevel} (and no game
 * bootstrap) is required. {@link FlowsheetWorldData#get(net.minecraft.server
 * .level.ServerLevel)} itself needs a live level and is exercised by the
 * server self-test instead; the non-server guard is covered here.</p>
 */
class FlowsheetWorldDataTest
{
    @Test
    void aNewRecordIsUninitializedAndObserveByDefault()
    {
        FlowsheetWorldData data = new FlowsheetWorldData();
        assertFalse(data.initialized(), "a level without a record is not initialized");
        assertFalse(data.commitDefault(), "the raw default is OBSERVE");
        assertFalse(data.isDirty(), "a fresh record is not dirty");
    }

    @Test
    void initializeStoresTheDecisionAndCanBeMarkedDirty()
    {
        FlowsheetWorldData data = new FlowsheetWorldData();
        data.initialize(true);
        assertTrue(data.initialized());
        assertTrue(data.commitDefault());

        data.setDirty();
        assertTrue(data.isDirty(), "the scheduler must persist the decision");

        FlowsheetWorldData old = new FlowsheetWorldData();
        old.initialize(false);
        assertTrue(old.initialized());
        assertFalse(old.commitDefault());
    }

    @Test
    void nbtRoundTripKeepsBothFields()
    {
        FlowsheetWorldData source = new FlowsheetWorldData();
        source.initialize(true);

        CompoundTag tag = source.save(new CompoundTag());
        assertTrue(tag.contains(FlowsheetWorldData.TAG_INITIALIZED));
        assertTrue(tag.contains(FlowsheetWorldData.TAG_COMMIT_DEFAULT));

        FlowsheetWorldData restored = FlowsheetWorldData.load(tag);
        assertTrue(restored.initialized());
        assertTrue(restored.commitDefault());
    }

    @Test
    void nbtRoundTripKeepsAnObserveDecision()
    {
        FlowsheetWorldData source = new FlowsheetWorldData();
        source.initialize(false);

        FlowsheetWorldData restored = FlowsheetWorldData.load(source.save(new CompoundTag()));
        assertTrue(restored.initialized());
        assertFalse(restored.commitDefault());
    }

    @Test
    void saveWritesIntoTheGivenTagAndKeepsUnrelatedKeys()
    {
        CompoundTag tag = new CompoundTag();
        tag.putString("unrelated", "kept");

        FlowsheetWorldData data = new FlowsheetWorldData();
        data.initialize(true);
        CompoundTag returned = data.save(tag);

        assertEquals(tag, returned, "SavedData#save must use the supplied tag");
        assertEquals("kept", tag.getString("unrelated"));
        assertTrue(tag.getBoolean(FlowsheetWorldData.TAG_INITIALIZED));
        assertTrue(tag.getBoolean(FlowsheetWorldData.TAG_COMMIT_DEFAULT));
    }

    @Test
    void anEmptyOrNullTagLoadsAsUninitialized()
    {
        FlowsheetWorldData empty = FlowsheetWorldData.load(new CompoundTag());
        assertFalse(empty.initialized());
        assertFalse(empty.commitDefault());

        FlowsheetWorldData missing = FlowsheetWorldData.load(null);
        assertFalse(missing.initialized());
        assertFalse(missing.commitDefault());
    }

    @Test
    void aHalfWrittenTagLoadsTolerantly()
    {
        CompoundTag onlyCommit = new CompoundTag();
        onlyCommit.putBoolean(FlowsheetWorldData.TAG_COMMIT_DEFAULT, true);
        FlowsheetWorldData data = FlowsheetWorldData.load(onlyCommit);
        assertFalse(data.initialized(), "missing initialized means the default is not decided");
        assertTrue(data.commitDefault(), "the stored flag itself is read unchanged");

        CompoundTag onlyInitialized = new CompoundTag();
        onlyInitialized.putBoolean(FlowsheetWorldData.TAG_INITIALIZED, true);
        FlowsheetWorldData observe = FlowsheetWorldData.load(onlyInitialized);
        assertTrue(observe.initialized());
        assertFalse(observe.commitDefault());
    }

    @Test
    void thePersistentNameAndTagsAreStable()
    {
        assertEquals("chemical_flowsheet", FlowsheetWorldData.DATA_NAME);
        assertEquals("initialized", FlowsheetWorldData.TAG_INITIALIZED);
        assertEquals("commit_default", FlowsheetWorldData.TAG_COMMIT_DEFAULT);
    }

    @Test
    void aNonServerLevelHasNoStorageRecord()
    {
        assertNull(FlowsheetWorldData.getOrNull(null), "null level is not a server level");
    }
}
