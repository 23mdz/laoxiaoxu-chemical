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
 * Generic block item for runtime-defined apparatus. The apparatus id travels in
 * the item NBT ({@code apparatus}) and is copied into the block entity on
 * placement, so no per-apparatus item registration is required.
 *
 * <p>P1.4 adds the family/variant split on top: {@code apparatus} holds the
 * family identity and the optional {@code apparatus_variant} tag holds the
 * legacy variant id whose shape / flags / behaviours apply. A legacy stack has
 * no variant tag, so {@link #typeOf(ItemStack)} keeps resolving the exact id it
 * always did.</p>
 */
public class GenericApparatusItem extends BlockItem
{
    public static final String TAG_APPARATUS = ContainerItemBehavior.TAG_APPARATUS;
    /** Legacy variant id of the family item; an empty string means "no variant". */
    public static final String TAG_APPARATUS_VARIANT = ContainerItemBehavior.TAG_APPARATUS_VARIANT;

    public GenericApparatusItem(Block block)
    {
        super(block, new Item.Properties().stacksTo(1));
    }

    public static String idOf(ItemStack stack)
    {
        CompoundTag tag = stack.getTag();
        return tag == null ? "" : tag.getString(TAG_APPARATUS);
    }

    public static String variantOf(ItemStack stack)
    {
        return variantOf(stack.getTag());
    }

    /**
     * NBT helper of {@link #variantOf(ItemStack)}: pure tag read, so the P1.4
     * variant rule is unit-testable without booting Minecraft.
     */
    public static String variantOf(@Nullable CompoundTag tag)
    {
        return ContainerItemBehavior.variantOf(tag);
    }

    /** Stack of a runtime apparatus with a specific capacity variant. */
    public static ItemStack createStack(String apparatusId, int capacity)
    {
        return withIdentity(ContainerItemBehavior.makeStack(apparatusId, capacity), apparatusId, "");
    }

    /**
     * Stack of {@code family} in a legacy {@code variant}: the family stays the
     * identity in {@code apparatus}, the variant goes to
     * {@link #TAG_APPARATUS_VARIANT} and drives shape / flags / behaviours
     * through {@link #typeOf(ItemStack)}. The container's sealed flag follows
     * the variant, so e.g. a stoppered test tube really starts sealed.
     */
    public static ItemStack createStack(String family, String variant, int capacity)
    {
        return withIdentity(ContainerItemBehavior.makeStack(itemIdFor(family, variant), capacity),
                family, variant);
    }

    /** Item that can carry the stack: the family's item, else the legacy variant's. */
    private static String itemIdFor(String family, String variant)
    {
        if (com.chemical.ChemicalRegistries.apparatusItem(family) != null) return family;
        return variant == null || variant.isEmpty() ? family : variant;
    }

    /** Writes the identity tags; a per-id (glassware / vessel) item is left untouched. */
    private static ItemStack withIdentity(ItemStack stack, String apparatusId, String variant)
    {
        if (!(stack.getItem() instanceof GenericApparatusItem)) return stack;
        CompoundTag tag = stack.getOrCreateTag();
        tag.putString(TAG_APPARATUS, apparatusId);
        if (variant == null || variant.isEmpty()) return stack;
        tag.putString(TAG_APPARATUS_VARIANT, variant);
        CompoundTag container = tag.getCompound("container");
        container.putBoolean("sealed", ApparatusRegistry.resolve(apparatusId, variant).hasFlag("SEALED"));
        tag.put("container", container);
        return stack;
    }

    /**
     * Exact variant first (its shape / flags / behaviours), the family (or the
     * exact legacy id) when the stack carries no variant.
     */
    public static ApparatusType typeOf(ItemStack stack)
    {
        return ApparatusRegistry.resolve(idOf(stack), variantOf(stack));
    }

    /**
     * P1.4b: a stack carrying {@code apparatus_variant} shows that variant's
     * name (e.g. "Graduated Test Tube"); the family name is kept when no variant
     * applies, and an explicit custom name still wins in
     * {@link ItemStack#getHoverName()}.
     */
    @Override
    public Component getName(ItemStack stack)
    {
        Component variantName = ApparatusVariants.variantDisplayName(stack);
        return variantName != null ? variantName : super.getName(stack);
    }

    /**
     * P1.5: sneak + right-click with a family stack in the main hand opens the
     * variant chooser; a plain right-click keeps placing the block.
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
