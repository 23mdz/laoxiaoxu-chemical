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
 * V20 P4h2 block item of a device with a read-only screen (the legacy
 * {@code process_heater}). The control-hint tooltip lines come from
 * {@link NeoClientGui#controlTooltipKeys}, so en_us and zh_cn stay in sync.
 */
public class NeoDeviceItem extends BlockItem
{
    private final String deviceId;

    public NeoDeviceItem(Block block, Item.Properties properties, String deviceId)
    {
        super(block, properties);
        this.deviceId = deviceId;
    }

    public String deviceId()
    {
        return deviceId;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag)
    {
        super.appendHoverText(stack, context, tooltip, flag);
        for (String key : NeoClientGui.controlTooltipKeys(deviceId))
            tooltip.add(Component.translatable(key).withStyle(ChatFormatting.GRAY));
    }
}
