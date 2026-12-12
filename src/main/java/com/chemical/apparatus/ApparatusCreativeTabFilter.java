package com.chemical.apparatus;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.item.GenericApparatusItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * P1.8c: creative tabs list the 36 apparatus families only.
 *
 * <p>The 71 legacy variant items stay registered so old saves and recipes keep
 * loading, but every stack of a non-family apparatus item is removed from the
 * tab's entry map before Forge copies it into the tab. The event is fired on
 * the mod bus, once per tab, on the logical client.</p>
 */
@Mod.EventBusSubscriber(modid = ChemicalMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ApparatusCreativeTabFilter
{
    private ApparatusCreativeTabFilter() {}

    @SubscribeEvent
    public static void onBuildCreativeTabContents(BuildCreativeModeTabContentsEvent event)
    {
        Set<String> familyIds = new HashSet<>();
        for (ApparatusType family : ApparatusRegistry.families()) familyIds.add(family.id());
        if (familyIds.isEmpty()) return;

        Set<Item> legacyItems = new LinkedHashSet<>();
        for (ApparatusType type : ApparatusRegistry.sorted())
        {
            if (familyIds.contains(type.id())) continue;
            Item item = ChemicalRegistries.apparatusItem(type.id());
            if (item != null) legacyItems.add(item);
        }
        if (legacyItems.isEmpty()) return;

        // Capacity variants carry NBT, so an ItemStack key is item + tag: remove
        // the actual entry keys instead of a plain new ItemStack(item), which
        // would only match untagged stacks.
        List<ItemStack> hidden = new ArrayList<>();
        for (Map.Entry<ItemStack, CreativeModeTab.TabVisibility> entry : event.getEntries())
            if (isLegacy(entry.getKey(), legacyItems, familyIds)) hidden.add(entry.getKey());
        for (ItemStack stack : hidden) event.getEntries().remove(stack);

        if (!hidden.isEmpty())
            ChemicalMod.LOGGER.info("Creative tab '{}': hid {} legacy apparatus stacks ({} legacy items); {} families remain",
                    event.getTab().getDisplayName().getString(), hidden.size(), legacyItems.size(), familyIds.size());
    }

    /**
     * A stack is legacy when its item belongs to a non-family apparatus id.
     * Runtime-defined apparatus share {@link GenericApparatusItem}, so there the
     * {@code apparatus} NBT identifies the family instead of the item itself.
     */
    private static boolean isLegacy(ItemStack stack, Set<Item> legacyItems, Set<String> familyIds)
    {
        if (stack.getItem() instanceof GenericApparatusItem)
        {
            String id = GenericApparatusItem.idOf(stack);
            if (!id.isEmpty()) return !familyIds.contains(id);
        }
        return legacyItems.contains(stack.getItem());
    }
}
