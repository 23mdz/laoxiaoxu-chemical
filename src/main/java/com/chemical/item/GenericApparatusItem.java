package com.chemical.item;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.common.capabilities.ICapabilityProvider;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Generic block item for runtime-defined apparatus. The apparatus id travels in
 * the item NBT ({@code apparatus}) and is copied into the block entity on
 * placement, so no per-apparatus item registration is required.
 */
public class GenericApparatusItem extends BlockItem
{
    public static final String TAG_APPARATUS = "apparatus";

    public GenericApparatusItem(Block block)
    {
        super(block, new Item.Properties().stacksTo(1));
    }

    public static String idOf(ItemStack stack)
    {
        CompoundTag tag = stack.getTag();
        return tag == null ? "" : tag.getString(TAG_APPARATUS);
    }

    /** Stack of a runtime apparatus with a specific capacity variant. */
    public static ItemStack createStack(String apparatusId, int capacity)
    {
        ItemStack stack = ContainerItemBehavior.makeStack(apparatusId, capacity);
        if (stack.getItem() instanceof GenericApparatusItem)
            stack.getOrCreateTag().putString(TAG_APPARATUS, apparatusId);
        return stack;
    }

    public static ApparatusType typeOf(ItemStack stack)
    {
        return ApparatusRegistry.getOrFallback(idOf(stack));
    }

    @Override
    public ICapabilityProvider initCapabilities(ItemStack stack, @Nullable CompoundTag nbt)
    {
        ApparatusType type = typeOf(stack);
        return ContainerItemBehavior.provider(stack, type.defaultCapacity(), type.hasFlag("SEALED"));
    }

    @Override
    @Nullable
    public CompoundTag getShareTag(ItemStack stack)
    {
        CompoundTag tag = super.getShareTag(stack);
        if (tag == null) tag = new CompoundTag();
        ContainerItemBehavior.writeShareTag(stack, tag);
        return tag;
    }

    @Override
    public void readShareTag(ItemStack stack, @Nullable CompoundTag nbt)
    {
        super.readShareTag(stack, nbt);
        ContainerItemBehavior.readShareTag(stack, nbt);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag)
    {
        try
        {
            ContainerItemBehavior.appendHoverText(stack, typeOf(stack), tooltip);
        }
        catch (RuntimeException e)
        {
            // a malformed / legacy item must not crash the tooltip renderer
            com.chemical.ChemicalMod.LOGGER.warn("Tooltip fault for {} - showing the plain line", stack, e);
        }
    }
}
