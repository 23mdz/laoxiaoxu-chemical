package com.chemical.guide;

import com.chemical.core.guide.GuideAction;
import com.chemical.core.guide.GuideProgressEntry;
import com.chemical.core.guide.GuideProgressKey;
import com.chemical.core.guide.GuideProgressModel;
import com.chemical.core.save.SaveSchema;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2b NBT adapter tests (ADR-001 D6, §8.2/§8.6): an absent tag is empty, a
 * legacy tag without {@code data_version} migrates on the scratch copy, future
 * or malformed tags stay read-only and never produce a tag to commit, and a
 * normal encode/load round-trip preserves the progress fields.
 */
class GuideProgressNbtTest
{
    private static final String PACK = "chemical_official";
    private static final String GUIDE = "chemical_lab_manual";

    private static GuideProgressKey key()
    {
        return new GuideProgressKey(PACK, GUIDE, 1);
    }

    private static CompoundTag entry(String pack, String guide, int version, int revision,
                                     int page, boolean completed, boolean skipped, String opId)
    {
        CompoundTag entry = new CompoundTag();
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

    private static CompoundTag document(Integer version, CompoundTag... entries)
    {
        CompoundTag tag = new CompoundTag();
        if (version != null) tag.putInt(SaveSchema.VERSION_KEY, version);
        ListTag list = new ListTag();
        for (CompoundTag entry : entries) list.add(entry);
        tag.put(GuideProgressModel.ENTRIES, list);
        tag.putBoolean(GuideProgressModel.LEGACY_IMPORT_DONE, false);
        return tag;
    }

    @Test
    void missingOrEmptyTagStartsEmptyAndWritable()
    {
        GuideProgressNbt.Loaded missing = GuideProgressNbt.load(null);
        assertFalse(missing.readOnly());
        assertNull(missing.tagToCommit());
        assertFalse(missing.model().isReadOnly());

        GuideProgressNbt.Loaded empty = GuideProgressNbt.load(new CompoundTag());
        assertFalse(empty.readOnly());
        assertNull(empty.tagToCommit());
        assertEquals(0, empty.model().size());
    }

    @Test
    void legacyTagWithoutDataVersionMigratesOnAScratchCopy()
    {
        CompoundTag raw = document(null,
                entry(PACK, GUIDE, 1, 2, 1, false, true, "op-old"));
        assertFalse(raw.contains(SaveSchema.VERSION_KEY));

        GuideProgressNbt.Loaded loaded = GuideProgressNbt.load(raw);

        assertFalse(loaded.readOnly());
        assertNotNull(loaded.tagToCommit());
        assertEquals(1, loaded.tagToCommit().getInt(SaveSchema.VERSION_KEY));
        GuideProgressEntry entry = loaded.model().entry(key());
        assertEquals(2, entry.revision());
        assertEquals(1, entry.lastPage());
        assertTrue(entry.skipped());
        assertFalse(raw.contains(SaveSchema.VERSION_KEY),
                "the original player tag is not modified by the load");
    }

    @Test
    void futureVersionIsReadOnlyAndNeverReplaced()
    {
        CompoundTag raw = document(2, entry(PACK, GUIDE, 1, 1, 0, false, false, ""));
        raw.putInt("future_field", 7);

        GuideProgressNbt.Loaded loaded = GuideProgressNbt.load(raw);

        assertTrue(loaded.readOnly());
        assertNull(loaded.tagToCommit());
        assertTrue(loaded.model().isReadOnly());
        assertEquals(0, loaded.model().size());
        assertEquals(2, raw.getInt(SaveSchema.VERSION_KEY));
        assertEquals(7, raw.getInt("future_field"));
    }

    @Test
    void wrongEntryTypeOrMissingFieldIsReadOnly()
    {
        CompoundTag wrongType = new CompoundTag();
        wrongType.putInt(SaveSchema.VERSION_KEY, 1);
        ListTag list = new ListTag();
        list.add(StringTag.valueOf("not a compound"));
        wrongType.put(GuideProgressModel.ENTRIES, list);
        GuideProgressNbt.Loaded wrong = GuideProgressNbt.load(wrongType);
        assertTrue(wrong.readOnly());
        assertNull(wrong.tagToCommit());

        CompoundTag missingField = new CompoundTag();
        missingField.putInt(SaveSchema.VERSION_KEY, 1);
        CompoundTag partial = entry(PACK, GUIDE, 1, 0, 0, false, false, "");
        partial.remove(GuideProgressModel.GUIDE_ID);
        ListTag partialList = new ListTag();
        partialList.add(partial);
        missingField.put(GuideProgressModel.ENTRIES, partialList);
        GuideProgressNbt.Loaded missing = GuideProgressNbt.load(missingField);
        assertTrue(missing.readOnly());
        assertNull(missing.tagToCommit());

        // String fields must really be strings; numeric tags are not accepted.
        CompoundTag wrongScalarEntry = entry(PACK, GUIDE, 1, 0, 0, false, false, "");
        wrongScalarEntry.putInt(GuideProgressModel.PACK_ID, 4);
        CompoundTag wrongScalar = document(1, wrongScalarEntry);
        assertTrue(GuideProgressNbt.load(wrongScalar).readOnly());
    }

    @Test
    void malformedLegacyTagIsNotStampedByAccident()
    {
        CompoundTag raw = document(null, entry("BadPack", GUIDE, 1, 0, 0, false, false, ""));

        GuideProgressNbt.Loaded loaded = GuideProgressNbt.load(raw);

        assertTrue(loaded.readOnly());
        assertNull(loaded.tagToCommit(),
                "a failed parse must not return a migrated copy to commit");
        assertFalse(raw.contains(SaveSchema.VERSION_KEY));
    }

    @Test
    void encodeLoadRoundTripPreservesFieldsAndLegacyMarker()
    {
        GuideProgressModel model = new GuideProgressModel();
        model.apply(key(), 4, 0, "op-1", GuideAction.PAGE, 1, false, false);
        model.apply(key(), 4, 1, "op-2", GuideAction.PAGE, 2, false, false);
        model.apply(key(), 4, 2, "op-3", GuideAction.COMPLETE, 3, true, false);
        model.apply(new GuideProgressKey(PACK, "other_guide", 2), 4, 0, "op-4",
                GuideAction.PAGE, 1, false, false);
        model.importLegacy(java.util.List.of(new GuideProgressModel.LegacyEntry(
                new GuideProgressKey(PACK, "imported_guide", 1), 1, false, true)));

        CompoundTag encoded = GuideProgressNbt.encode(model);
        assertEquals(1, encoded.getInt(SaveSchema.VERSION_KEY));
        assertTrue(encoded.getBoolean(GuideProgressModel.LEGACY_IMPORT_DONE));
        ListTag entries = encoded.getList(GuideProgressModel.ENTRIES, 10);
        assertEquals(3, entries.size());

        GuideProgressNbt.Loaded loaded = GuideProgressNbt.load(encoded);
        assertFalse(loaded.readOnly());
        assertNull(loaded.tagToCommit(), "an already current tag needs no migration commit");
        assertEquals(3, loaded.model().size());
        assertEquals(3, loaded.model().entry(key()).lastPage());
        assertTrue(loaded.model().entry(key()).completed());
        assertEquals("op-3", loaded.model().entry(key()).lastOpId());
        assertTrue(loaded.model().legacyImportDone());
        assertTrue(loaded.model().entry(new GuideProgressKey(PACK, "imported_guide", 1)).skipped());
    }
}
