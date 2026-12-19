package com.chemical.neoforge;

import net.minecraft.ChatFormatting;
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
        NeoApparatusData.Type type = NeoApparatusData.get(apparatusId);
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
    }

    private static String sizes(NeoApparatusData.Type type)
    {
        if (type.capacities().isEmpty()) return "";
        return " (" + type.capacities() + ")";
    }
}
