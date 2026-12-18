package com.chemical.multiblock;

import com.chemical.apparatus.multiblock.MultiblockNbt;
import com.chemical.blockentity.BlockEntitySave;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.core.save.MigrationReport;
import com.chemical.core.save.SaveCategory;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-a NBT codec and the additive multiblock save category. */
class MultiblockSaveTest
{
    @Test
    void blockTagRoundTrip()
    {
        CompoundTag root = new CompoundTag();
        MultiblockNbt.write(root, "chemical:large_reactor", MultiblockState.FORMED, "cstr_reactor");
        assertTrue(root.contains("multiblock", CompoundTag.TAG_COMPOUND));
        MultiblockNbt.Structure structure = MultiblockNbt.read(root);
        assertEquals("chemical:large_reactor", structure.patternId());
        assertEquals(MultiblockState.FORMED, structure.persistedState());
        assertEquals("cstr_reactor", structure.baseKind());
    }

    @Test
    void transientUnloadedStateIsNeverPersisted()
    {
        CompoundTag root = new CompoundTag();
        MultiblockNbt.write(root, "chemical:large_reactor", MultiblockState.UNLOADED, "cstr_reactor");
        assertEquals("idle", root.getCompound("multiblock").getString("state"));
        assertEquals(MultiblockState.IDLE, MultiblockNbt.read(root).persistedState());
    }

    @Test
    void missingOrMalformedStructureFieldsDegradeSafely()
    {
        MultiblockNbt.Structure empty = MultiblockNbt.read(new CompoundTag());
        assertNull(empty.patternId());
        assertEquals(MultiblockState.IDLE, empty.persistedState());
        assertEquals("cstr_reactor", empty.baseKind());

        CompoundTag root = new CompoundTag();
        CompoundTag mb = new CompoundTag();
        mb.putString("pattern", "test:" + "a".repeat(200));
        mb.putString("state", "weird");
        mb.putString("base_kind", "process_tank");
        mb.putInt("x", 1);
        root.put("multiblock", mb);
        MultiblockNbt.Structure structure = MultiblockNbt.read(root);
        assertNull(structure.patternId(), "over-long pattern ids are ignored");
        assertEquals(MultiblockState.IDLE, structure.persistedState());
        assertEquals("cstr_reactor", structure.baseKind());

        mb.putString("pattern", "not an id");
        assertNull(MultiblockNbt.read(root).patternId());
    }

    @Test
    void itemTagCarriesPatternBaseKindAndVersion()
    {
        CompoundTag processData = new CompoundTag();
        processData.putInt("kind", 0);
        processData.put("container", new CompoundTag());
        MultiblockNbt.writeItem(processData, "chemical:large_reactor", "distillation_column");
        assertEquals(BlockEntitySave.currentVersion(SaveCategory.MULTIBLOCK),
                processData.getInt("data_version"));
        assertTrue(MultiblockNbt.itemVersionSupported(processData));
        MultiblockNbt.Structure structure = MultiblockNbt.readItem(processData);
        assertEquals("chemical:large_reactor", structure.patternId());
        assertEquals("distillation_column", structure.baseKind());
        assertEquals(MultiblockState.IDLE, structure.persistedState(), "a dropped item is always idle");

        processData.putInt("data_version", 999);
        assertFalse(MultiblockNbt.itemVersionSupported(processData));
        assertTrue(MultiblockNbt.itemVersionSupported(new CompoundTag()));
    }

    @Test
    void multiblockSchemaIsAdditiveAndTheLegacyRegistryIsUnchanged()
    {
        assertEquals("multiblock", SaveCategory.MULTIBLOCK.id());
        assertEquals(5, BlockEntitySave.registry().size(), "the five legacy categories stay untouched");
        assertEquals(1, BlockEntitySave.multiblockRegistry().size());
        assertTrue(BlockEntitySave.registry().schema(SaveCategory.MULTIBLOCK).isEmpty());
        assertTrue(BlockEntitySave.multiblockRegistry().schema(SaveCategory.MULTIBLOCK).isPresent());
        assertEquals(2, BlockEntitySave.currentVersion(SaveCategory.MULTIBLOCK));
        assertEquals(2, BlockEntitySave.currentVersion(SaveCategory.CONTINUOUS_PROCESS));
        CompoundTag tag = new CompoundTag();
        BlockEntitySave.stamp(SaveCategory.MULTIBLOCK, tag);
        assertEquals(2, tag.getInt("data_version"));
    }

    @Test
    void legacyMultiblockTagGetsDefaultsAndClamps()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt("kind", 0);
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", 5_000_000);
        tag.put("container", container);
        CompoundTag settings = new CompoundTag();
        settings.putDouble("target_temperature_c", Double.NaN);
        settings.putDouble("stage_count", 50_000.0);
        tag.put("settings", settings);
        CompoundTag mb = new CompoundTag();
        mb.putString("pattern", "chemical:large_reactor");
        mb.putString("state", "formed");
        mb.putString("base_kind", "bogus_kind");
        tag.put("multiblock", mb);

        MigrationReport report = BlockEntitySave.migrate(SaveCategory.MULTIBLOCK, tag);
        assertTrue(report.ok(), report.toString());
        assertTrue(report.legacyTag(), "a tag without data_version is legacy v1");
        assertTrue(report.migrated());
        assertEquals(2, tag.getInt("data_version"));
        assertEquals(1_000_000, tag.getCompound("container").getInt("capacity"));
        assertFalse(tag.getCompound("settings").contains("target_temperature_c"),
                "non-finite setting is removed");
        assertEquals(100.0, tag.getCompound("settings").getDouble("stage_count"), 0.0);
        assertTrue(tag.getCompound("settings").contains("segment_count"), "P3.5 defaults are filled");
        assertEquals("cstr_reactor", tag.getCompound("multiblock").getString("base_kind"));
        assertEquals("formed", tag.getCompound("multiblock").getString("state"));
        assertEquals("chemical:large_reactor", tag.getCompound("multiblock").getString("pattern"));
    }

    @Test
    void legacyMultiblockStateIsNormalisedAndBadPatternDropped()
    {
        CompoundTag tag = new CompoundTag();
        CompoundTag mb = new CompoundTag();
        mb.putString("pattern", "not a valid id");
        mb.putString("state", "unloaded");
        mb.putString("base_kind", "process_tank");
        tag.put("multiblock", mb);
        MigrationReport report = BlockEntitySave.migrate(SaveCategory.MULTIBLOCK, tag);
        assertTrue(report.ok(), report.toString());
        assertEquals("idle", tag.getCompound("multiblock").getString("state"));
        assertEquals("cstr_reactor", tag.getCompound("multiblock").getString("base_kind"));
        assertFalse(tag.getCompound("multiblock").contains("pattern"));
    }

    @Test
    void futureMultiblockVersionLeavesTheTagUntouched()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt("data_version", 999);
        tag.putString("marker", "keep-me");
        CompoundTag mb = new CompoundTag();
        mb.putString("pattern", "chemical:large_reactor");
        mb.putString("state", "formed");
        mb.putString("base_kind", "cstr_reactor");
        tag.put("multiblock", mb);
        CompoundTag before = tag.copy();
        MigrationReport report = BlockEntitySave.migrate(SaveCategory.MULTIBLOCK, tag);
        assertFalse(report.ok());
        assertTrue(report.errors().stream().anyMatch(issue -> "FUTURE_VERSION".equals(issue.code())),
                report.errors().toString());
        assertEquals(before, tag, "a future save must be left byte-for-byte intact");
    }

    @Test
    void defaultStringStatusIsFilledOnMigration()
    {
        CompoundTag tag = new CompoundTag();
        MigrationReport report = BlockEntitySave.migrate(SaveCategory.MULTIBLOCK, tag);
        assertTrue(report.ok(), report.toString());
        assertEquals("idle", tag.getString("status"));
    }
}
