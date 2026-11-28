package com.chemical.block;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.item.GlasswareItem;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Creative-only dispenser: type a molecular formula and receive a bottle
 * filled with that substance. The state (solid/liquid/gas) is decided
 * automatically from the registry or a heuristic.
 */
public class FormulaBlock extends Block
{
    public FormulaBlock()
    {
        super(Properties.of().strength(-1.0f, 3600000.0f).sound(SoundType.AMETHYST).noOcclusion());
    }

    /** Block items (pipes, vessels, ...) must be placeable against the dispenser. */
    public static boolean shouldOpen(net.minecraft.world.item.ItemStack held)
    {
        return !(held.getItem() instanceof net.minecraft.world.item.BlockItem);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit)
    {
        if (!shouldOpen(player.getItemInHand(hand)))
            return InteractionResult.PASS;
        if (!player.getAbilities().instabuild)
        {
            if (!level.isClientSide)
                player.displayClientMessage(Component.translatable("chemical.msg.creative_only"), true);
            return InteractionResult.FAIL;
        }
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer)
        {
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer,
                    new SimpleMenuProvider(
                            (id, inv, p) -> new com.chemical.menu.FormulaMenu(id, inv, pos),
                            Component.translatable("chemical.formula.title")),
                    buf -> buf.writeBlockPos(pos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Server-side: parse the formula, resolve the substance, hand out a bottle. */
    public static void handleFormula(ServerPlayer player, BlockPos pos, String formula, double purityPercent)
    {
        if (player == null) return;
        Level level = player.level();
        if (!(level.getBlockState(pos).getBlock() instanceof FormulaBlock)) return;

        String cleaned = formula.trim();
        if (cleaned.isEmpty())
        {
            player.displayClientMessage(Component.translatable("chemical.msg.bad_formula"), true);
            return;
        }

        Substance substance;
        boolean guessed = false;
        try
        {
            var resolved = com.chemical.chemistry.SubstanceResolver.resolve(cleaned);
            if (resolved.isPresent())
            {
                substance = resolved.get();
            }
            else
            {
                // no id / name / formula match: fall back to formula parsing
                substance = SubstanceManager.getOrGuess(cleaned);
                guessed = true;
            }
        }
        catch (Exception e)
        {
            player.displayClientMessage(Component.translatable("chemical.msg.bad_formula"), true);
            ChemicalMod.LOGGER.warn("bad formula '{}': {}", cleaned, e.getMessage());
            return;
        }

        ItemStack bottle = com.chemical.util.ContainerItemBehavior.makeStack("reagent_bottle", 500);
        var cap = bottle.getCapability(com.chemical.container.ChemicalContainerCapability.CAPABILITY).orElse(null);
        if (cap == null)
        {
            player.displayClientMessage(Component.translatable("chemical.msg.bad_formula"), true);
            return;
        }
        double grams;
        if (substance.state() == SubstanceState.GAS)
        {
            grams = 500.0 / Substance.GAS_MOLAR_VOLUME_ML * substance.molarMass();
            cap.setSealed(true);
        }
        else if (substance.state() == SubstanceState.LIQUID)
        {
            grams = 400.0 * substance.density();
        }
        else
        {
            grams = 150.0 * substance.density();
        }
        cap.insert(substance.id(), grams); // write-through: already persisted to NBT
        double purity = Math.max(0.0, Math.min(100.0, purityPercent)) / 100.0;
        if (purity < 0.999)
            cap.setPurity(substance.id(), purity);

        if (!player.getInventory().add(bottle))
            player.drop(bottle, false);
        player.containerMenu.broadcastChanges();

        player.displayClientMessage(Component.translatable("chemical.msg.gave_substance",
                        Component.translatable("chemical.substance." + substance.id()),
                        Component.translatable("chemical.state." + substance.state().name().toLowerCase())),
                false);
        if (guessed)
            player.displayClientMessage(Component.translatable("chemical.msg.guessed_substance"), false);
        if (purity < 0.999)
            player.displayClientMessage(Component.translatable("chemical.msg.gave_purity",
                    String.format("%.0f", purity * 100)), false);
    }
}
