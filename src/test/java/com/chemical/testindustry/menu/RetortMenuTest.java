package com.chemical.testindustry.menu;

import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.SimpleContainerData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03 GUI menu evidence: the custom menu builds headless with an injected
 * menu type and container data, exposes its block position, has no item slots
 * and reads the synced data slots. The client screen is compiled but was not
 * launched in V17 (recorded as unverified).
 */
class RetortMenuTest
{
    @Test
    void menuBuildsWithPositionAndFiveSyncedDataSlots()
    {
        SimpleContainerData data = new SimpleContainerData(RetortMenu.DATA_COUNT);
        data.set(RetortMenu.DATA_MODE, 2);
        data.set(RetortMenu.DATA_CHARGE_PERMILLE, 640);
        data.set(RetortMenu.DATA_BATCHES, 4);
        data.set(RetortMenu.DATA_TEMPERATURE_CENTI, 25_050);
        data.set(RetortMenu.DATA_RESEARCH, 2);
        BlockPos pos = new BlockPos(7, 8, 9);

        RetortMenu menu = new RetortMenu(null, 12, null, pos, data);
        assertEquals(12, menu.containerId);
        assertEquals(pos, menu.blockPos());
        assertEquals(RetortMenu.DATA_COUNT, menu.dataCount());
        assertEquals(2, menu.mode());
        assertEquals(640, menu.chargePermille());
        assertEquals(4, menu.completedBatches());
        assertEquals(250.5, menu.temperatureC(), 0.0);
        assertEquals(2, menu.researchCount());
        assertTrue(menu.slots.isEmpty(), "the retort panel exposes no item slots");
        assertTrue(menu.quickMoveStack(null, 0).isEmpty());
    }
}
