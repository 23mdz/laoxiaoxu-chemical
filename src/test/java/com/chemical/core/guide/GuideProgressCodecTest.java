package com.chemical.core.guide;

import com.chemical.core.save.MapSaveData;
import com.chemical.core.save.SaveSchema;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2b save-schema contract for guide progress (ADR-001 D6, §8.2/§8.6):
 * legacy tags without {@code data_version} migrate, future versions and
 * malformed entries stay read-only, and revision/op-id/idempotency survive a
 * save/load cycle (the server restart/reconnect path at the store level).
 */
class GuideProgressCodecTest
{
    private static final String PACK = "chemical_official";
    private static final String GUIDE = "chemical_lab_manual";

    private static GuideProgressKey key(String guide, int version)
    {
        return new GuideProgressKey(PACK, guide, version);
    }

    private static MapSaveData entry(String pack, String guide, int version, int revision,
                                     int page, boolean completed, boolean skipped, String opId)
    {
        MapSaveData entry = new MapSaveData();
        entry.putString(GuideProgressModel.PACK_ID, pack);
        entry.putString(GuideProgressModel.GUIDE_ID, guide);
        entry.putInt(GuideProgressModel.GUIDE_VERSION, version);
        entry.putInt(GuideProgressModel.REVISION, revision);
        entry.putInt(GuideProgressModel.LAST_PAGE, page);
        entry.putBoolean(GuideProgressModel.COMPLETED, completed);
        entry.putBoolean(GuideProgressModel.SKIPPED, skipped);
        entry.putString(GuideProgressModel.LAST_OP_ID, opId);
        return entry;
    }

    private static MapSaveData document(int version, List<MapSaveData> entries)
    {
        MapSaveData data = new MapSaveData();
        data.putInt(SaveSchema.VERSION_KEY, version);
        data.putCompoundList(GuideProgressModel.ENTRIES, entries);
        data.putBoolean(GuideProgressModel.LEGACY_IMPORT_DONE, false);
        return data;
    }

    @Test
    void legacyTagWithoutDataVersionMigratesOnTheScratchCopyOnly()
    {
        GuideProgressModel model = new GuideProgressModel();
        model.apply(key(GUIDE, 1), 4, 0, "op-1", GuideAction.PAGE, 2, false, false);
        MapSaveData original = new MapSaveData();
        assertTrue(model.writeTo(original, MapSaveData::new));
        original.remove(SaveSchema.VERSION_KEY);

        MapSaveData scratch = original.copy();
        GuideProgressCodec.LoadResult result = GuideProgressCodec.load(scratch);

        assertFalse(result.readOnly());
        assertTrue(result.legacyTag());
        assertTrue(result.needsCommit());
        assertEquals(1, scratch.getInt(SaveSchema.VERSION_KEY, -1));
        assertEquals(2, result.model().entry(key(GUIDE, 1)).lastPage());
        assertFalse(original.has(SaveSchema.VERSION_KEY),
                "the caller's original tag must not be modified by the scratch load");
    }

    @Test
    void futureVersionStaysReadOnlyAndUntouched()
    {
        MapSaveData data = new MapSaveData();
        data.putInt(SaveSchema.VERSION_KEY, 2);
        data.putInt("future_field", 7);
        MapSaveData scratch = data.copy();

        GuideProgressCodec.LoadResult result = GuideProgressCodec.load(scratch);

        assertTrue(result.readOnly());
        assertFalse(result.needsCommit());
        assertTrue(result.model().isReadOnly());
        assertEquals(0, result.model().size());
        assertEquals(2, scratch.getInt(SaveSchema.VERSION_KEY, -1));
        assertEquals(7, scratch.getInt("future_field", 0),
                "a future version must not be downgraded or stripped");
    }

    @Test
    void malformedEntryFailsTheWholeLoadWithoutACommit()
    {
        MapSaveData bad = entry("BadPack", GUIDE, 1, 0, 0, false, false, "");
        MapSaveData data = document(1, List.of(bad));
        MapSaveData scratch = data.copy();

        GuideProgressCodec.LoadResult result = GuideProgressCodec.load(scratch);

        assertTrue(result.readOnly());
        assertFalse(result.needsCommit());
        assertTrue(result.model().isReadOnly());
        assertEquals(0, result.model().size());
    }

    @Test
    void legacyTagWithMalformedEntryIsReadOnlyAndNotStamped()
    {
        MapSaveData bad = entry(PACK, "", 1, 0, 0, false, false, "");
        MapSaveData data = document(1, List.of(bad));
        data.remove(SaveSchema.VERSION_KEY);
        MapSaveData scratch = data.copy();

        GuideProgressCodec.LoadResult result = GuideProgressCodec.load(scratch);

        assertTrue(result.readOnly());
        assertFalse(result.needsCommit(),
                "a failed parse must not be committed even though migration stamped the scratch");
    }

    @Test
    void duplicateKeysAndOutOfRangePagesAreRejected()
    {
        MapSaveData duplicated = document(1, List.of(
                entry(PACK, GUIDE, 1, 0, 0, false, false, ""),
                entry(PACK, GUIDE, 1, 1, 1, false, false, "op-2")));
        assertTrue(GuideProgressCodec.load(duplicated).readOnly());

        MapSaveData outOfRange = document(1, List.of(
                entry(PACK, GUIDE, 1, 0, GuideProgressModel.MAX_PAGE, false, false, "")));
        assertTrue(GuideProgressCodec.load(outOfRange).readOnly());

        MapSaveData tooMany = new MapSaveData();
        tooMany.putInt(SaveSchema.VERSION_KEY, 1);
        java.util.List<MapSaveData> entries = new java.util.ArrayList<>();
        for (int index = 0; index <= GuideProgressModel.MAX_ENTRIES; index++)
            entries.add(entry(PACK, "guide_" + index, 1, 0, 0, false, false, ""));
        tooMany.putCompoundList(GuideProgressModel.ENTRIES, entries);
        assertTrue(GuideProgressCodec.load(tooMany).readOnly());
    }

    @Test
    void roundTripKeepsRevisionAndOpIdForIdempotentRetryAfterReload()
    {
        GuideProgressModel model = new GuideProgressModel();
        GuideProgressKey key = key(GUIDE, 1);
        model.apply(key, 4, 0, "op-once", GuideAction.PAGE, 2, false, false);
        model.apply(key, 4, 1, "op-later", GuideAction.PAGE, 3, false, false);

        MapSaveData data = new MapSaveData();
        assertTrue(model.writeTo(data, MapSaveData::new));
        MapSaveData scratch = data.copy();
        GuideProgressCodec.LoadResult loaded = GuideProgressCodec.load(scratch);

        assertFalse(loaded.readOnly());
        assertFalse(loaded.needsCommit());
        assertEquals(2, loaded.model().entry(key).revision());
        assertEquals(3, loaded.model().entry(key).lastPage());

        GuideProgressModel.ApplyResult retry = loaded.model().apply(
                key, 4, 1, "op-later", GuideAction.PAGE, 0, false, false);
        assertEquals(GuideAckStatus.OK, retry.status());
        assertFalse(retry.changed());
        assertEquals(3, retry.entry().lastPage(),
                "retrying the last accepted op id is idempotent after a reload");
        assertEquals(2, retry.entry().revision());

        // Only last_op_id is retained (ADR-001 §8.5); a much older op retry is
        // handled as a stale base and must not overwrite the newer page.
        GuideProgressModel.ApplyResult stale = loaded.model().apply(
                key, 4, 0, "op-once", GuideAction.PAGE, 0, false, false);
        assertEquals(GuideAckStatus.CONFLICT, stale.status());
        assertFalse(stale.changed());
        assertEquals(3, stale.entry().lastPage());
    }

    @Test
    void legacyImportMarkerRoundTrips()
    {
        GuideProgressModel model = new GuideProgressModel();
        model.importLegacy(List.of(new GuideProgressModel.LegacyEntry(
                key(GUIDE, 1), 1, false, true)));
        MapSaveData data = new MapSaveData();
        assertTrue(model.writeTo(data, MapSaveData::new));
        GuideProgressCodec.LoadResult loaded =
                GuideProgressCodec.load(data.copy());
        assertFalse(loaded.readOnly());
        assertTrue(loaded.model().legacyImportDone());
        assertEquals(1, loaded.model().entry(key(GUIDE, 1)).lastPage());
        assertTrue(loaded.model().entry(key(GUIDE, 1)).skipped());
    }
}
