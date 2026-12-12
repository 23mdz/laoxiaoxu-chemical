package com.chemical.item;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.menu.VariantMenu;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;

/**
 * P1.5 variant switching on the apparatus items.
 *
 * <p>A family item carries the family identity in the {@code apparatus} tag and
 * the selected legacy variant in {@code apparatus_variant}. Sneak + right-click
 * with such a stack in the main hand opens {@link VariantMenu}; picking an entry
 * sends one {@code VariantSelectC2S} and the server rewrites the NBT after it
 * validated that the variant belongs to the stack's family.</p>
 */
public final class ApparatusVariants
{
    private ApparatusVariants()
    {
    }

    /**
     * Family id of the stack's {@code apparatus} tag, provided that family
     * really has variants. Empty for a legacy / data-pack id without a family,
     * so those stacks keep the plain block-placement interaction.
     */
    public static Optional<String> familyOf(ItemStack stack)
    {
        if (stack == null || stack.isEmpty()) return Optional.empty();
        Optional<String> family = ApparatusRegistry.familyOf(GenericApparatusItem.idOf(stack));
        if (family.isEmpty() || ApparatusRegistry.variantsOf(family.get()).isEmpty())
            return Optional.empty();
        return family;
    }

    /** Family type of the stack, or empty when the stack has no family. */
    public static Optional<ApparatusType> familyType(ItemStack stack)
    {
        return familyOf(stack).flatMap(ApparatusRegistry::get);
    }

    /** Every legacy variant of the stack's family, in families.json order. */
    public static List<ApparatusType> variantsOf(ItemStack stack)
    {
        Optional<String> family = familyOf(stack);
        return family.isEmpty() ? List.of() : ApparatusRegistry.variantsOf(family.get());
    }

    /**
     * Family id owning the stack: the {@code apparatus} NBT tag of a runtime
     * item first, then the built-in apparatus id of the per-id
     * {@link VesselItem} / {@link GlasswareItem} (recipe results carry only the
     * {@code apparatus_variant} tag, never {@code apparatus}).
     */
    public static Optional<String> familyIdOf(ItemStack stack)
    {
        if (stack == null || stack.isEmpty()) return Optional.empty();
        Optional<String> fromTag = ApparatusRegistry.familyOf(GenericApparatusItem.idOf(stack));
        if (fromTag.isPresent()) return fromTag;
        if (stack.getItem() instanceof VesselItem vessel)
            return ApparatusRegistry.familyOf(vessel.getApparatusId());
        if (stack.getItem() instanceof GlasswareItem glassware)
            return ApparatusRegistry.familyOf(glassware.getApparatusId());
        return Optional.empty();
    }

    /**
     * Variant named by the stack's {@code apparatus_variant} tag, but only when
     * it really belongs to the stack's family. Empty means the stack shows the
     * family as-is (no tag, unknown tag or a tag outside the family).
     */
    public static Optional<ApparatusType> selectedVariant(ItemStack stack)
    {
        if (stack == null || stack.isEmpty()) return Optional.empty();
        String variant = currentVariant(stack);
        if (variant.isEmpty()) return Optional.empty();
        Optional<String> family = familyIdOf(stack);
        if (family.isEmpty()) return Optional.empty();
        for (ApparatusType candidate : ApparatusRegistry.variantsOf(family.get()))
            if (candidate.id().equals(variant)) return Optional.of(candidate);
        return Optional.empty();
    }

    /**
     * Display name of the selected variant, or {@code null} when the stack has
     * no applicable variant and must keep its item's own name. The bundled lang
     * key {@code item.chemical.<variant>} is reused; a data-pack variant without
     * a translation falls back to its English name.
     */
    @Nullable
    public static Component variantDisplayName(ItemStack stack)
    {
        Optional<ApparatusType> variant = selectedVariant(stack);
        return variant.map(type -> Component.translatableWithFallback(
                "item.chemical." + type.id(), type.nameEn())).orElse(null);
    }

    /**
     * Index of the selected variant inside the stack's family, used as the
     * {@code chemical:variant} item-model predicate. 0 is the family base and
     * also the value for a stack without an applicable variant.
     */
    public static int variantIndex(ItemStack stack)
    {
        if (stack == null || stack.isEmpty()) return 0;
        Optional<ApparatusType> selected = selectedVariant(stack);
        if (selected.isEmpty()) return 0;
        Optional<String> family = familyIdOf(stack);
        if (family.isEmpty()) return 0;
        List<ApparatusType> variants = ApparatusRegistry.variantsOf(family.get());
        for (int index = 0; index < variants.size(); index++)
            if (variants.get(index).id().equals(selected.get().id())) return index;
        return 0;
    }

    /** Variant id written on the stack; empty when the stack runs the family base. */
    public static String currentVariant(ItemStack stack)
    {
        return GenericApparatusItem.variantOf(stack);
    }

    /**
     * Variant that actually applies to the stack: the tag when it names one of
     * the family variants, otherwise the family base (its first variant), which
     * is what an un-tagged family stack renders and behaves as.
     */
    public static String effectiveVariant(ItemStack stack)
    {
        List<ApparatusType> variants = variantsOf(stack);
        if (variants.isEmpty()) return "";
        String tagged = currentVariant(stack);
        for (ApparatusType variant : variants)
            if (variant.id().equals(tagged)) return tagged;
        return variants.get(0).id();
    }

    /**
     * Writes {@code variantId} into the stack when it belongs to the stack's
     * family and resets the container seal, so a switched item never keeps the
     * sealed flag of the variant it came from. Returns false when the request
     * is not valid for this stack.
     */
    public static boolean applyVariant(ItemStack stack, String variantId)
    {
        if (variantId == null || variantId.isEmpty()) return false;
        List<ApparatusType> variants = variantsOf(stack);
        boolean member = variants.stream().anyMatch(variant -> variant.id().equals(variantId));
        if (!member) return false;

        CompoundTag tag = stack.getOrCreateTag();
        tag.putString(GenericApparatusItem.TAG_APPARATUS_VARIANT, variantId);
        if (tag.contains("container"))
        {
            CompoundTag container = tag.getCompound("container");
            container.putBoolean("sealed", false);
            tag.put("container", container);
        }
        return true;
    }

    private static boolean isApparatusItem(ItemStack stack)
    {
        return stack.getItem() instanceof GenericApparatusItem
                || stack.getItem() instanceof VesselItem
                || stack.getItem() instanceof GlasswareItem;
    }

    /**
     * Sneak + right-click handler shared by the apparatus items: with a family
     * stack in the main hand it opens the variant chooser instead of running the
     * item's normal use / block placement. Returns {@code null} when this is not
     * a variant-switch interaction, so the caller can fall back to its default
     * behaviour.
     */
    @Nullable
    public static InteractionResult handleSneakUse(Level level, @Nullable Player player)
    {
        if (level == null || player == null || !player.isSecondaryUseActive()) return null;
        ItemStack mainHand = player.getMainHandItem();
        if (!isApparatusItem(mainHand) || familyOf(mainHand).isEmpty()) return null;
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer)
            VariantMenu.open(serverPlayer, InteractionHand.MAIN_HAND);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /**
     * {@code Item.use} variant of {@link #handleSneakUse}: the game expects an
     * {@link InteractionResultHolder} there, so a handled interaction becomes the
     * usual client-success / server-consume pair.
     */
    @Nullable
    public static InteractionResultHolder<ItemStack> handleSneakUseResult(Level level, @Nullable Player player,
                                                                          InteractionHand hand)
    {
        InteractionResult menu = handleSneakUse(level, player);
        if (menu == null) return null;
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
    }
}
