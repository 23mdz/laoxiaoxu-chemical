package com.chemical.multiblock;

import com.chemical.apparatus.multiblock.MultiblockNbt;
import com.chemical.blockentity.BlockEntitySave;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.core.save.MigrationReport;
import com.chemical.core.save.SaveCategory;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-b save contract: tower selection and the scaled capacity/stage settings survive migration. */
class MultiblockV9bSaveTest
{
    private static final String TOWER = "chemical:distillation_tower";

    @Test
    void towerControllerTagRoundTripKeepsPatternStateAndBaseKind()
    {
        CompoundTag root = new CompoundTag();
        MultiblockNbt.write(root, TOWER, MultiblockState.FORMED, "distillation_column");
        MultiblockNbt.Structure structure = MultiblockNbt.read(root);
        assertEquals(TOWER, structure.patternId());
        assertEquals(MultiblockState.FORMED, structure.persistedState());
        assertEquals("distillation_column", structure.baseKind());
    }

    @Test
    void towerItemTagRoundTripIsIdleAndKeepsDistillationKind()
    {
        CompoundTag processData = new CompoundTag();
        processData.putInt("kind", 9);
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", 8500);
        processData.put("container", container);
        CompoundTag settings = new CompoundTag();
        settings.putDouble("stage_count", 22.0);
        processData.put("settings", settings);
        MultiblockNbt.writeItem(processData, TOWER, "distillation_column");
        assertEquals(BlockEntitySave.currentVersion(SaveCategory.MULTIBLOCK),
                processData.getInt("data_version"));
        assertTrue(MultiblockNbt.itemVersionSupported(processData));
        MultiblockNbt.Structure structure = MultiblockNbt.readItem(processData);
        assertEquals(TOWER, structure.patternId());
        assertEquals("distillation_column", structure.baseKind());
        assertEquals(MultiblockState.IDLE, structure.persistedState());
        assertEquals(8500, processData.getCompound("container").getInt("capacity"));
        assertEquals(22.0, processData.getCompound("settings").getDouble("stage_count"), 0.0);
    }

    @Test
    void migrationKeepsTowerPatternAndTheScaledCapacityAndStageCount()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt("kind", 9);
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", 8500);
        tag.put("container", container);
        CompoundTag settings = new CompoundTag();
        settings.putDouble("stage_count", 22.0);
        settings.putDouble("input_stage", 11.0);
        tag.put("settings", settings);
        CompoundTag mb = new CompoundTag();
        mb.putString("pattern", TOWER);
        mb.putString("state", "formed");
        mb.putString("base_kind", "distillation_column");
        tag.put("multiblock", mb);

        MigrationReport report = BlockEntitySave.migrate(SaveCategory.MULTIBLOCK, tag);
        assertTrue(report.ok(), report.toString());
        assertEquals(2, tag.getInt("data_version"));
        assertEquals(8500, tag.getCompound("container").getInt("capacity"),
                "the per_interior capacity is a stored value, not recomputed at load");
        assertEquals(22.0, tag.getCompound("settings").getDouble("stage_count"), 0.0,
                "the per_shell_layer stage count is a stored setting, not recomputed at load");
        assertEquals(TOWER, tag.getCompound("multiblock").getString("pattern"));
        assertEquals("formed", tag.getCompound("multiblock").getString("state"));
        assertEquals("distillation_column", tag.getCompound("multiblock").getString("base_kind"));
    }

    @Test
    void migrationStillClampsTheScaledValuesLikeAnyOtherController()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt("kind", 9);
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", 5_000_000);
        tag.put("container", container);
        CompoundTag settings = new CompoundTag();
        settings.putDouble("stage_count", 50_000.0);
        tag.put("settings", settings);
        CompoundTag mb = new CompoundTag();
        mb.putString("pattern", TOWER);
        mb.putString("state", "formed");
        mb.putString("base_kind", "distillation_column");
        tag.put("multiblock", mb);
        MigrationReport report = BlockEntitySave.migrate(SaveCategory.MULTIBLOCK, tag);
        assertTrue(report.ok(), report.toString());
        assertEquals(1_000_000, tag.getCompound("container").getInt("capacity"));
        assertEquals(100.0, tag.getCompound("settings").getDouble("stage_count"), 0.0);
        assertEquals(TOWER, tag.getCompound("multiblock").getString("pattern"));
    }
}
