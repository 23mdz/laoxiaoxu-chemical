package com.chemical.item;

import com.chemical.core.effect.DrugMetabolism;
import com.chemical.core.effect.EffectRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * V1.3a medication: one right-click swallows the whole tablet.
 *
 * <p>NBT contract (all optional):</p>
 * <ul>
 *   <li>{@code drug_id} — a drug id from {@code data/chemical/effects/drugs.json}</li>
 *   <li>{@code mass_g} — how much active substance the tablet contains, in grams</li>
 *   <li>{@code dose} — grams actually ingested per use (defaults to {@code mass_g})</li>
 * </ul>
 *
 * <p>An untagged stack falls back to the first authored drug and its declared
 * tablet mass, so the creative-tab entry is usable. The dose decides the level
 * (0.1 g resolution) and tolerance/addiction accumulate across doses; the
 * effects themselves are applied server-side by {@link DrugState}.</p>
 */
public class MedicationItem extends Item
{
    /** NBT key of the drug id from the effect table. */
    public static final String TAG_DRUG_ID = "drug_id";
    /** NBT key of the tablet's active mass in grams. */
    public static final String TAG_MASS_G = "mass_g";
    /** NBT key of the ingested dose per use in grams. */
    public static final String TAG_DOSE = "dose";

    public MedicationItem(Properties properties)
    {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand)
    {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.success(stack);
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResultHolder.pass(stack);

        String drugId = drugId(stack);
        double dose = doseGrams(stack);
        Optional<DrugState.DoseReport> report = DrugState.dose(serverPlayer, drugId, dose);
        if (report.isEmpty())
        {
            player.displayClientMessage(Component.translatable("chemical.medication.invalid",
                    Component.translatable("chemical.drug." + drugId)), true);
            return InteractionResultHolder.fail(stack);
        }
        stack.shrink(1);
        // V1.3b: an effective antibiotic dose is also one infection course.
        if (report.get().levels().containsKey("antibiotic"))
            InfectionState.treatWithAntibiotic(serverPlayer);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag)
    {
        super.appendHoverText(stack, level, tooltip, flag);
        String drugId = drugId(stack);
        Optional<EffectRegistry.Drug> drug = EffectRegistry.drug(drugId);
        if (drug.isPresent())
        {
            tooltip.add(Component.translatable("chemical.medication.tooltip.drug",
                            Component.translatable("chemical.drug." + drug.get().id()),
                            DrugMetabolism.formatGrams(doseGrams(stack)))
                    .withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.translatable("chemical.medication.tooltip.mass",
                            DrugMetabolism.formatGrams(massGrams(stack)))
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        else
        {
            tooltip.add(Component.translatable("chemical.medication.tooltip.unknown", drugId)
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        tooltip.add(Component.translatable("chemical.medication.tooltip.hint")
                .withStyle(ChatFormatting.DARK_GRAY));
    }

    /** Drug id of a stack, falling back to the first authored drug. */
    public static String drugId(ItemStack stack)
    {
        EffectRegistry.loadBuiltin();
        if (stack.hasTag())
        {
            String id = stack.getTag().getString(TAG_DRUG_ID);
            if (!id.isBlank()) return id.trim();
        }
        String fallback = EffectRegistry.defaultDrugId();
        return fallback == null ? "" : fallback;
    }

    /** Active mass of the tablet in grams (0.1 g resolution). */
    public static double massGrams(ItemStack stack)
    {
        EffectRegistry.loadBuiltin();
        if (stack.hasTag() && stack.getTag().contains(TAG_MASS_G))
            return DrugMetabolism.roundDose(stack.getTag().getDouble(TAG_MASS_G));
        Optional<EffectRegistry.Drug> drug = EffectRegistry.drug(drugId(stack));
        return drug.map(EffectRegistry.Drug::tabletMassG).orElse(0.5);
    }

    /** Dose ingested per use in grams; defaults to the tablet's full mass. */
    public static double doseGrams(ItemStack stack)
    {
        if (stack.hasTag() && stack.getTag().contains(TAG_DOSE))
            return DrugMetabolism.roundDose(stack.getTag().getDouble(TAG_DOSE));
        return massGrams(stack);
    }
}
