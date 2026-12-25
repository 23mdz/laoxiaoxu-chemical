package com.chemical.item;

import com.chemical.TestBootstrap;
import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.content.SubstanceActiveFilter;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-4 safety for old containers while the internal official-substance filter
 * hides the definition of a stored official substance: the NBT still loads with
 * its stored ids and mass, and the item tooltip resolves the P3b-1 placeholder
 * instead of throwing.
 */
class SubstanceFilterContainerTooltipTest
{
    @BeforeAll
    static void bootstrapVanillaRegistries() throws ReflectiveOperationException
    {
        TestBootstrap.bootstrapOnce();
    }

    @Test
    void legacyContainerNbtAndTooltipStaySafeWhenOfficialSubstanceIsHidden()
    {
        SubstanceManager.Snapshot before = SubstanceManager.snapshot();
        try
        {
            SubstanceManager.register(new Substance("ethanol", "C2H5OH",
                    "Ethanol", "乙醇", SubstanceState.LIQUID, 0xFFEEEEEE,
                    0.789, 46.07, -114.0, 78.0, Set.of("flammable")));
            SimpleChemicalContainer source = new SimpleChemicalContainer(500);
            assertEquals(0.0, source.insert("ethanol", 50.0), 1.0e-12);
            CompoundTag containerTag = source.serializeNBT();

            SimpleChemicalContainer loaded = assertDoesNotThrow(
                    () -> SimpleChemicalContainer.fromNbt(containerTag, 500));
            assertEquals(50.0, loaded.getMass("ethanol"), 1.0e-9);
            assertEquals(Set.of("ethanol"), loaded.getContents().keySet());

            ItemStack stack = new ItemStack(Items.STONE);
            stack.getOrCreateTag().put("container", containerTag.copy());

            SubstanceActiveFilter.setOfficialFilterEnabledForTests(true);
            assertTrue(SubstanceManager.get("ethanol").isEmpty(),
                    "the stored official definition is hidden from the active view");
            assertTrue(SubstanceManager.getOrFallback("ethanol").hasFlag("placeholder"));

            List<Component> tooltip = new ArrayList<>();
            assertDoesNotThrow(() -> ContainerItemBehavior.appendHoverText(
                    stack, ApparatusRegistry.PLACEHOLDER, tooltip));
            assertFalse(tooltip.isEmpty(), "the tooltip still renders for an old container");
            assertEquals("ethanol", stack.getTagElement("container")
                            .getList("contents", Tag.TAG_COMPOUND).getCompound(0).getString("id"),
                    "the stored substance key is not rewritten");
        }
        finally
        {
            SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
            SubstanceManager.restore(before);
        }
    }
}
