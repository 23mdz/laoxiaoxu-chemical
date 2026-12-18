package com.chemical.testindustry.block;

import com.chemical.TestBootstrap;
import com.chemical.testindustry.TestIndustryIds;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03 persistence evidence for the addon block entity: a save tag is written
 * by {@code saveWithoutMetadata()}, the original instance is dropped and a
 * fresh instance reloads it through {@code load(CompoundTag)} - the same
 * unload/reload path a chunk save uses. Malformed and future tags must never
 * produce out-of-range gameplay state.
 */
class RetortBlockEntityNbtTest
{
    @BeforeAll
    static void bootstrapVanillaRegistries() throws ReflectiveOperationException
    {
        TestBootstrap.bootstrapOnce();
    }

    private static RetortBlockEntity newEntity()
    {
        // Package-private test constructor: no Forge block-entity registry needed.
        return new RetortBlockEntity(null, new BlockPos(4, 5, 6), Blocks.AIR.defaultBlockState());
    }

    @Test
    void saveDropAndReloadRoundTripsEveryField()
    {
        RetortBlockEntity saved = newEntity();
        saved.setMode(2);
        saved.setChargePermille(750);
        saved.setCompletedBatches(3);
        saved.setLastTemperatureC(123.45);
        saved.addCompletedResearch("chemical_test_industry:retort_basics");
        saved.addCompletedResearch("chemical_test_industry:retort_feed");
        saved.addCompletedResearch("chemical:not_owned_by_the_addon");
        assertEquals(List.of("chemical_test_industry:retort_basics",
                "chemical_test_industry:retort_feed"), saved.completedResearch());

        CompoundTag tag = saved.saveWithoutMetadata();
        assertEquals(RetortBlockEntity.DATA_VERSION, tag.getInt(RetortBlockEntity.TAG_DATA_VERSION));
        assertEquals(2, tag.getInt(RetortBlockEntity.TAG_MODE));
        assertEquals(750, tag.getInt(RetortBlockEntity.TAG_CHARGE_PERMILLE));
        assertEquals(3, tag.getInt(RetortBlockEntity.TAG_COMPLETED_BATCHES));
        assertEquals(123.45, tag.getDouble(RetortBlockEntity.TAG_LAST_TEMPERATURE_C), 1.0e-9);

        RetortBlockEntity reloaded = newEntity();
        reloaded.load(tag);
        assertEquals(2, reloaded.mode());
        assertEquals(750, reloaded.chargePermille());
        assertEquals(3, reloaded.completedBatches());
        assertEquals(123.45, reloaded.lastTemperatureC(), 1.0e-9);
        assertEquals(List.of("chemical_test_industry:retort_basics",
                "chemical_test_industry:retort_feed"), reloaded.completedResearch());

        // A second save after the reload must be byte-for-byte stable at the
        // field level (the tag is the durable contract, not object identity).
        CompoundTag second = reloaded.saveWithoutMetadata();
        assertEquals(tag.getInt("data_version"), second.getInt("data_version"));
        assertEquals(tag.getInt("mode"), second.getInt("mode"));
        assertEquals(tag.getInt("charge_permille"), second.getInt("charge_permille"));
        assertEquals(tag.getInt("completed_batches"), second.getInt("completed_batches"));
        assertEquals(tag.getDouble("last_temperature_c"), second.getDouble("last_temperature_c"), 0.0);
        assertEquals(tag.get("completed_research"), second.get("completed_research"));
    }

    @Test
    void malformedValuesAreClampedAndForeignResearchIsDropped()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt(RetortBlockEntity.TAG_DATA_VERSION, 1);
        tag.putInt(RetortBlockEntity.TAG_MODE, 99);
        tag.putInt(RetortBlockEntity.TAG_CHARGE_PERMILLE, -5);
        tag.putInt(RetortBlockEntity.TAG_COMPLETED_BATCHES, -9);
        tag.putDouble(RetortBlockEntity.TAG_LAST_TEMPERATURE_C, Double.NaN);
        ListTag research = new ListTag();
        research.add(StringTag.valueOf(""));
        research.add(StringTag.valueOf("not a namespaced id"));
        research.add(StringTag.valueOf("chemical:stolen"));
        research.add(StringTag.valueOf("chemical_test_industry:retort_basics"));
        research.add(StringTag.valueOf("chemical_test_industry:retort_basics"));
        tag.put(RetortBlockEntity.TAG_COMPLETED_RESEARCH, research);

        RetortBlockEntity entity = newEntity();
        entity.load(tag);
        assertEquals(RetortBlockEntity.MAX_MODE, entity.mode());
        assertEquals(0, entity.chargePermille());
        assertEquals(0, entity.completedBatches());
        assertEquals(RetortBlockEntity.DEFAULT_TEMPERATURE_C, entity.lastTemperatureC(), 0.0);
        assertEquals(List.of("chemical_test_industry:retort_basics"), entity.completedResearch());
    }

    @Test
    void emptyAndFutureTagsFallBackToSafeDefaults()
    {
        RetortBlockEntity empty = newEntity();
        empty.load(new CompoundTag());
        assertEquals(0, empty.mode());
        assertEquals(0, empty.chargePermille());
        assertEquals(0, empty.completedBatches());
        assertEquals(RetortBlockEntity.DEFAULT_TEMPERATURE_C, empty.lastTemperatureC(), 0.0);
        assertTrue(empty.completedResearch().isEmpty());

        CompoundTag future = new CompoundTag();
        future.putInt(RetortBlockEntity.TAG_DATA_VERSION, RetortBlockEntity.DATA_VERSION + 1);
        future.putInt(RetortBlockEntity.TAG_MODE, 2);
        future.putInt(RetortBlockEntity.TAG_COMPLETED_BATCHES, 7);
        RetortBlockEntity entity = newEntity();
        entity.load(future);
        assertEquals(0, entity.mode(), "unknown future layout must not be misread");
        assertEquals(0, entity.completedBatches());
        assertFalse(entity.completedResearch().contains(TestIndustryIds.SUBSTANCE_DISTILLATE));
    }
}
