package com.chemical.neoforge;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

import java.util.List;

/**
 * V20 P4e: block item of a ported apparatus. Its tooltip is data-driven from
 * the copied 1.20.1 apparatus catalog ({@link NeoApparatusData}): capacity,
 * selectable sizes, family and flags all come from
 * {@code assets/chemical/apparatus/*.json}.
 */
public class NeoApparatusItem extends BlockItem
{
    private final String apparatusId;

    public NeoApparatusItem(Block block, Item.Properties properties, String apparatusId)
    {
        super(block, properties);
        this.apparatusId = apparatusId;
    }

    public String apparatusId()
    {
        return apparatusId;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag)
    {
        super.appendHoverText(stack, context, tooltip, flag);
        NeoApparatusData.Type type = selectedType(stack);
        if (type == null) return;
        tooltip.add(Component.translatable(NeoClientGui.KEY_TOOLTIP_APPARATUS_ID, type.id())
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(NeoClientGui.KEY_TOOLTIP_APPARATUS_FAMILY,
                        type.family(), type.variants().size())
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(NeoClientGui.KEY_TOOLTIP_APPARATUS_CAPACITY,
                        type.capacity(), sizes(type))
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(NeoClientGui.KEY_TOOLTIP_APPARATUS_FLAGS,
                        String.join(", ", type.flags()))
                .withStyle(ChatFormatting.GRAY));
        // V20 P4h2: devices with a read-only screen advertise their controls
        // through localized lines (en_us/zh_cn), e.g. pump and heating_mantle.
        for (String key : NeoClientGui.controlTooltipKeys(apparatusId))
            tooltip.add(Component.translatable(key).withStyle(ChatFormatting.GRAY));
    }

    /**
     * V20 P4h1: a stack carrying legacy {@code apparatus_variant} data in its
     * {@code minecraft:custom_data} component (migrated recipe results do this)
     * shows the selected variant instead of the family's base apparatus. The
     * variant is only accepted when it belongs to the item's family.
     */
    private NeoApparatusData.Type selectedType(ItemStack stack)
    {
        NeoApparatusData.Type base = NeoApparatusData.get(apparatusId);
        if (base == null) return null;
        var customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData == null) return base;
        CompoundTag tag = customData.copyTag();
        if (!tag.contains("apparatus_variant", Tag.TAG_STRING)) return base;
        NeoApparatusData.Type variant = NeoApparatusData.get(tag.getString("apparatus_variant"));
        if (variant == null || variant.family() == null || !variant.family().equals(base.family())) return base;
        return variant;
    }

    private static String sizes(NeoApparatusData.Type type)
    {
        if (type.capacities().isEmpty()) return "";
        return " (" + type.capacities() + ")";
    }
}
