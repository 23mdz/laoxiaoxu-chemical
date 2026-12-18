package com.chemical.multiblock;

import com.chemical.client.MultiblockScreen;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.core.multiblock.MultiblockUiModel;
import com.chemical.menu.MultiblockMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V9-a.1 headless menu tests: the slotless menu builds with its position, the
 * action gate mirrors the server rules (button id, server side, non-spectator,
 * 64-block range, state/pattern count) and the screen class keeps its
 * {@code MenuScreens} constructor.
 */
class MultiblockMenuTest
{
    @Test
    void menuBuildsHeadlessWithPositionAndNoSlots()
    {
        BlockPos pos = new BlockPos(7, 8, 9);
        MultiblockMenu menu = new MultiblockMenu(null, 12, null, pos);
        assertEquals(12, menu.containerId);
        assertEquals(pos, menu.blockPos);
        assertTrue(menu.slots.isEmpty(), "the multiblock screen exposes no item slots");
        assertTrue(menu.quickMoveStack(null, 0).isEmpty());
        assertNull(menu.currentView(), "no client block entity -> no view yet");
        assertFalse(menu.stillValid(null));
    }

    @Test
    void buttonIdsMatchTheUiModelAndTheVanillaChannel()
    {
        assertEquals(MultiblockUiModel.Action.ASSEMBLE.buttonId(), MultiblockMenu.BUTTON_ASSEMBLE);
        assertEquals(MultiblockUiModel.Action.DISASSEMBLE.buttonId(), MultiblockMenu.BUTTON_DISASSEMBLE);
        assertEquals(MultiblockUiModel.Action.SELECT_NEXT.buttonId(), MultiblockMenu.BUTTON_SELECT_NEXT);
        assertEquals(MultiblockUiModel.Action.VALIDATE.buttonId(), MultiblockMenu.BUTTON_VALIDATE);
        assertEquals(0, MultiblockMenu.BUTTON_ASSEMBLE);
        assertEquals(1, MultiblockMenu.BUTTON_DISASSEMBLE);
        assertEquals(2, MultiblockMenu.BUTTON_SELECT_NEXT);
        assertEquals(3, MultiblockMenu.BUTTON_VALIDATE);
    }

    @Test
    void actionGateMirrorsServerRules()
    {
        // valid assemble / validate
        assertTrue(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_ASSEMBLE, 16.0, true, false,
                MultiblockState.IDLE, 2));
        assertTrue(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_VALIDATE, 0.0, true, false,
                MultiblockState.FORMED, 1));
        // state gating
        assertFalse(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_DISASSEMBLE, 0.0, true, false,
                MultiblockState.IDLE, 2), "disassemble is disabled while IDLE");
        assertFalse(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_ASSEMBLE, 0.0, true, false,
                MultiblockState.FORMED, 2), "assemble is disabled while FORMED");
        assertTrue(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_DISASSEMBLE, 0.0, true, false,
                MultiblockState.FORMED, 2));
        assertTrue(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_DISASSEMBLE, 0.0, true, false,
                MultiblockState.UNLOADED, 2));
        // pattern cycling
        assertTrue(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_SELECT_NEXT, 0.0, true, false,
                MultiblockState.IDLE, 2));
        assertFalse(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_SELECT_NEXT, 0.0, true, false,
                MultiblockState.FORMED, 2));
        assertFalse(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_SELECT_NEXT, 0.0, true, false,
                MultiblockState.UNLOADED, 2));
        assertFalse(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_SELECT_NEXT, 0.0, true, false,
                MultiblockState.IDLE, 1), "a single loaded pattern has nothing to cycle to");
        // permission gate
        assertFalse(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_ASSEMBLE, 0.0, false, false,
                MultiblockState.IDLE, 2), "client side must never act");
        assertFalse(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_ASSEMBLE, 0.0, true, true,
                MultiblockState.IDLE, 2), "spectators must never act");
        assertFalse(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_ASSEMBLE, 64.01, true, false,
                MultiblockState.IDLE, 2));
        assertTrue(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_ASSEMBLE, 64.0, true, false,
                MultiblockState.IDLE, 2));
        assertFalse(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_ASSEMBLE, Double.NaN, true, false,
                MultiblockState.IDLE, 2));
        // unknown button ids are ignored
        assertFalse(MultiblockMenu.canHandle(4, 0.0, true, false, MultiblockState.IDLE, 2));
        assertFalse(MultiblockMenu.canHandle(-1, 0.0, true, false, MultiblockState.IDLE, 2));
        assertFalse(MultiblockMenu.canHandle(MultiblockMenu.BUTTON_VALIDATE, 0.0, false, false,
                MultiblockState.IDLE, 2));
    }

    @Test
    void screenClassKeepsItsMenuScreensConstructor() throws Exception
    {
        Constructor<MultiblockScreen> constructor = MultiblockScreen.class.getDeclaredConstructor(
                MultiblockMenu.class, Inventory.class, Component.class);
        assertTrue(Modifier.isPublic(constructor.getModifiers()));
        assertEquals(MultiblockScreen.class, constructor.getDeclaringClass());
    }
}
