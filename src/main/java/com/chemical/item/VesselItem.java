package com.chemical.item;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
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
        return ApparatusRegistry.getOrFallback(apparatusId);
    }

    public String getApparatusId()
    {
        return apparatusId;
    }

    /**
     * P1.4b: a stack carrying {@code apparatus_variant} shows that variant's
     * name; the family name is kept when no variant applies. Recipe results only
     * carry the variant tag, so the family comes from this item's apparatus id.
     */
    @Override
    public Component getName(ItemStack stack)
    {
        Component variantName = ApparatusVariants.variantDisplayName(stack);
        return variantName != null ? variantName : super.getName(stack);
    }

    @Override
    public ICapabilityProvider initCapabilities(ItemStack stack, @Nullable CompoundTag nbt)
    {
        return ContainerItemBehavior.provider(stack, getType().defaultCapacity(), getType().hasFlag("SEALED"));
    }

    /**
     * P1.5: sneak + right-click with a family stack in the main hand opens the
     * variant chooser; a plain right-click keeps placing the vessel block.
     */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand)
    {
        InteractionResultHolder<ItemStack> menu = ApparatusVariants.handleSneakUseResult(level, player, hand);
        return menu != null ? menu : super.use(level, player, hand);
    }

    @Override
    public InteractionResult useOn(UseOnContext context)
    {
        InteractionResult menu = ApparatusVariants.handleSneakUse(context.getLevel(), context.getPlayer());
        return menu != null ? menu : super.useOn(context);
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
        try
        {
            ContainerItemBehavior.appendHoverText(stack, getType(), tooltip);
        }
        catch (RuntimeException e)
        {
            // a malformed / legacy item must not crash the tooltip renderer
            com.chemical.ChemicalMod.LOGGER.warn("Tooltip fault for {} - showing the plain line", stack, e);
            tooltip.add(net.minecraft.network.chat.Component.translatable("chemical.tooltip.empty"));
        }
    }

    public static ItemStack createStack(String apparatusId, int capacity)
    {
        return com.chemical.util.ContainerItemBehavior.makeStack(apparatusId, capacity);
    }
}
