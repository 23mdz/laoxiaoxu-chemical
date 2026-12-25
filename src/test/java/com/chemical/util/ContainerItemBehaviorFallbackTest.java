package com.chemical.util;

import com.chemical.TestBootstrap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-1 container-item fallback: a missing Forge item (disabled/deleted
 * apparatus definition) resolves to {@link ItemStack#EMPTY} instead of throwing.
 * The public {@code makeStack} resolves the Forge item first; the package-private
 * overload is the same code path with the item supplied, so this headless test
 * covers the guard without constructing {@code ChemicalRegistries}.
 */
class ContainerItemBehaviorFallbackTest
{
    @BeforeAll
    static void bootstrapVanillaRegistries() throws ReflectiveOperationException
    {
        TestBootstrap.bootstrapOnce();
    }

    @Test
    void missingItemReturnsAnEmptyStackWithoutThrowing()
    {
        ItemStack stack = assertDoesNotThrow(
                () -> ContainerItemBehavior.makeStack("p3b_missing_apparatus", 100, null));
        assertSame(ItemStack.EMPTY, stack);
        assertTrue(stack.isEmpty());
    }

    @Test
    void presentItemStillBuildsTheHistoricalContainerStack()
    {
        ItemStack stack = assertDoesNotThrow(
                () -> ContainerItemBehavior.makeStack("p3b_missing_apparatus", 100, Items.STONE));
        assertFalse(stack.isEmpty());
        CompoundTag tag = stack.getTag();
        assertEquals("p3b_missing_apparatus",
                tag.getString(ContainerItemBehavior.TAG_APPARATUS),
                "the runtime id is still stamped, so the stack survives a round trip");
        CompoundTag container = tag.getCompound("container");
        assertEquals(100, container.getInt("capacity"));
        assertEquals(20.0, container.getDouble("temperature"), 1.0e-9);
    }
}
