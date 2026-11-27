package com.chemical.item;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.nbt.CompoundTag;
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
 * Block item for placeable apparatus. Carries the same container NBT as
 * {@link GlasswareItem}; the placed block adopts its capacity and contents.
 */
public class VesselItem extends BlockItem
{
    private final String apparatusId;

    public VesselItem(Block block, String apparatusId)
    {
        super(block, new Item.Properties().stacksTo(1));
        this.apparatusId = apparatusId;
    }

    public ApparatusType getType()
    {
        return ApparatusRegistry.getOrThrow(apparatusId);
    }

    public String getApparatusId()
    {
        return apparatusId;
    }

    @Override
    public ICapabilityProvider initCapabilities(ItemStack stack, @Nullable CompoundTag nbt)
    {
        return ContainerItemBehavior.provider(stack, getType().defaultCapacity(), getType().hasFlag("SEALED"));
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
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<net.minecraft.network.chat.Component> tooltip, TooltipFlag flag)
    {
        ContainerItemBehavior.appendHoverText(stack, getType(), tooltip);
    }

    public static ItemStack createStack(String apparatusId, int capacity)
    {
        var ro = com.chemical.ChemicalRegistries.VESSEL_ITEMS.get(apparatusId);
        if (ro == null || !ro.isPresent())
            throw new IllegalStateException("vessel not registered: " + apparatusId);
        ItemStack stack = new ItemStack(ro.get());
        stack.getOrCreateTag();
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", capacity);
        container.putDouble("temperature", 20.0);
        container.putBoolean("sealed", ApparatusRegistry.getOrThrow(apparatusId).hasFlag("SEALED"));
        stack.getTag().put("container", container);
        return stack;
    }
}
