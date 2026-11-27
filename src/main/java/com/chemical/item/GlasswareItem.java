package com.chemical.item;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.capabilities.ICapabilityProvider;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Generic handheld glassware item; container NBT is shared via
 * {@link ContainerItemBehavior}.
 */
public class GlasswareItem extends Item
{
    private final String apparatusId;

    public GlasswareItem(String apparatusId)
    {
        super(new Item.Properties().stacksTo(1));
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

    /** Creates a stack of the given apparatus with a specific capacity variant. */
    public static ItemStack createStack(String apparatusId, int capacity)
    {
        var ro = com.chemical.ChemicalRegistries.GLASSWARE.get(apparatusId);
        if (ro == null || !ro.isPresent())
            throw new IllegalStateException("glassware not registered: " + apparatusId);
        ItemStack stack = new ItemStack(ro.get());
        stack.getOrCreateTag();
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", capacity);
        container.putDouble("temperature", 20.0);
        container.putBoolean("sealed", ApparatusRegistry.getOrThrow(apparatusId).hasFlag("SEALED"));
        stack.getTag().put("container", container);
        return stack;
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
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag)
    {
        ContainerItemBehavior.appendHoverText(stack, getType(), tooltip);
    }
}
