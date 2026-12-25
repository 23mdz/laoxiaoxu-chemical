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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * P1.8c/P3b-2: creative tabs list the active apparatus families only.
 *
 * <p>The 71 legacy variant items stay registered so old saves and recipes keep
 * loading, but every stack whose apparatus id is not an active family is
 * removed from the tab's entry map before Forge copies it into the tab. The
 * registration shell is used for the item lookup, so the rule also holds when
 * no family is active at all: an empty active family set hides every apparatus
 * stack instead of letting the legacy items leak through. The event is fired
 * on the mod bus, once per tab, on the logical client.</p>
 */
@Mod.EventBusSubscriber(modid = ChemicalMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ApparatusCreativeTabFilter
{
    private ApparatusCreativeTabFilter() {}

    @SubscribeEvent
    public static void onBuildCreativeTabContents(BuildCreativeModeTabContentsEvent event)
    {
        Set<String> familyIds = ApparatusVisibility.activeFamilyIds();
        // Map every registered shell item to its apparatus id. The active
        // catalog is not used here: an inactive (or filtered) family still has
        // its item in the tab/search and must be hidden, not skipped.
        Map<Item, String> apparatusItems = new LinkedHashMap<>();
        for (ApparatusType type : ApparatusRegistry.registrationCatalog())
        {
            Item item = ChemicalRegistries.apparatusItem(type.id());
            if (item == null || item instanceof GenericApparatusItem) continue;
            apparatusItems.put(item, type.id());
        }

        // Capacity variants carry NBT, so an ItemStack key is item + tag: remove
        // the actual entry keys instead of a plain new ItemStack(item), which
        // would only match untagged stacks.
        List<ItemStack> hidden = new ArrayList<>();
        for (Map.Entry<ItemStack, CreativeModeTab.TabVisibility> entry : event.getEntries())
            if (isHidden(entry.getKey(), apparatusItems, familyIds)) hidden.add(entry.getKey());
        for (ItemStack stack : hidden) event.getEntries().remove(stack);

        if (!hidden.isEmpty())
            ChemicalMod.LOGGER.info("Creative tab '{}': hid {} non-family apparatus stacks ({} shell ids, {} active families)",
                    event.getTab().getDisplayName().getString(), hidden.size(),
                    apparatusItems.size(), familyIds.size());
    }

    /**
     * A stack is hidden when its apparatus id is not an active family.
     * Runtime-defined apparatus share {@link GenericApparatusItem}, so there the
     * {@code apparatus} NBT identifies the id instead of the item itself.
     */
    private static boolean isHidden(ItemStack stack, Map<Item, String> apparatusItems,
                                    Set<String> familyIds)
    {
        String id = "";
        if (stack.getItem() instanceof GenericApparatusItem)
            id = GenericApparatusItem.idOf(stack);
        if (id.isEmpty()) id = apparatusItems.getOrDefault(stack.getItem(), "");
        return ApparatusVisibility.isHiddenForListing(id, familyIds);
    }
}
