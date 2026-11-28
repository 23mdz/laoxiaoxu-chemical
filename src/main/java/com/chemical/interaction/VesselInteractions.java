package com.chemical.interaction;

import com.chemical.ChemicalRegistries;
import com.chemical.api.SubstanceState;
import com.chemical.block.VesselBlock;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.ContainerTransfer;
import com.chemical.container.IChemicalContainer;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.item.GlasswareItem;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.util.LazyOptional;

import java.util.Map;

/**
 * All right-click behaviour of a placed vessel, one method per interaction.
 * {@link VesselBlock#use} dispatches here in a fixed order; each method
 * returns null when the held item is not meant for it.
 */
public final class VesselInteractions
{
    private VesselInteractions()
    {
    }

    /**
     * A held empty block item (vessel, pipe, machine) must fall through to
     * vanilla placement instead of being swallowed by the pour/scoop code.
     */
    public static boolean yieldsToPlacement(ItemStack held, IChemicalContainer heldContainer)
    {
        return held.getItem() instanceof net.minecraft.world.item.BlockItem
                && (heldContainer == null || heldContainer.isEmpty());
    }

    public static InteractionResult handle(Level level, BlockPos pos, Player player, InteractionHand hand)
    {
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel))
            return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        LazyOptional<IChemicalContainer> heldCap = held.getCapability(ChemicalContainerCapability.CAPABILITY);
        IChemicalContainer heldContainer = heldCap.orElse(null);

        if (yieldsToPlacement(held, heldContainer))
            return InteractionResult.PASS;

        if (level.isClientSide)
            return (heldContainer != null || isIndicator(held) || held.getItem() instanceof GlasswareItem)
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;

        InteractionResult result;
        result = detachOrSeal(level, pos, player, vessel, held);
        if (result != null) return result;
        result = toggleAlcoholLamp(level, pos, player, vessel, held);
        if (result != null) return result;
        result = attach(level, pos, player, vessel, held);
        if (result != null) return result;
        result = testPh(level, player, vessel, held);
        if (result != null) return result;
        result = measureDensity(level, player, vessel, held);
        if (result != null) return result;
        result = transfer(level, pos, player, vessel, held, heldContainer);
        if (result != null) return result;
        return measure(level, player, vessel, held);
    }

    // ------------------------------------------------------- interactions ----

    /** Sneak + bare hand: remove the last attachment, else toggle the seal. */
    private static InteractionResult detachOrSeal(Level level, BlockPos pos, Player player,
                                                  VesselBlockEntity vessel, ItemStack held)
    {
        if (!player.isShiftKeyDown() || !held.isEmpty()) return null;
        String detached = vessel.detachLast();
        if (detached != null)
        {
            Item item = ChemicalRegistries.apparatusItem(detached);
            if (item != null && !player.getInventory().add(new ItemStack(item)))
                player.drop(new ItemStack(item), false);
            syncVessel(level, pos, vessel);
            level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 1f, 1f);
            player.displayClientMessage(Component.translatable("chemical.msg.detached",
                    Component.translatable("item.chemical." + detached)), true);
        }
        else
        {
            boolean nowSealed = !vessel.getContainer().isSealed();
            vessel.getContainer().setSealed(nowSealed);
            syncVessel(level, pos, vessel);
            player.displayClientMessage(Component.translatable(nowSealed
                    ? "chemical.msg.sealed" : "chemical.msg.unsealed"), true);
        }
        return InteractionResult.SUCCESS;
    }

    /** Right-click with the alcohol lamp: light/extinguish the flame. */
    private static InteractionResult toggleAlcoholLamp(Level level, BlockPos pos, Player player,
                                                       VesselBlockEntity vessel, ItemStack held)
    {
        if (!(held.getItem() instanceof GlasswareItem glass) || !glass.getApparatusId().equals("alcohol_lamp"))
            return null;
        boolean now = !vessel.isLampHeated();
        vessel.setLampHeated(now);
        level.playSound(null, pos, SoundEvents.FIRECHARGE_USE, SoundSource.BLOCKS, 1f, 1f);
        player.displayClientMessage(Component.translatable(now
                ? "chemical.msg.lamp_on" : "chemical.msg.lamp_off"), true);
        return InteractionResult.SUCCESS;
    }

    /** Right-click with an ATTACH item: mount it on a free neck. */
    private static InteractionResult attach(Level level, BlockPos pos, Player player,
                                            VesselBlockEntity vessel, ItemStack held)
    {
        if (!(held.getItem() instanceof GlasswareItem glass) || !glass.getType().hasFlag("ATTACH"))
            return null;
        if (vessel.getAttachments().size() >= vessel.ports())
        {
            player.displayClientMessage(Component.translatable("chemical.msg.no_port"), true);
            return InteractionResult.SUCCESS;
        }
        vessel.addAttachment(glass.getApparatusId());
        if (!player.getAbilities().instabuild) held.shrink(1);
        syncVessel(level, pos, vessel);
        level.playSound(null, pos, SoundEvents.ITEM_FRAME_PLACE, SoundSource.BLOCKS, 1f, 1f);
        player.displayClientMessage(Component.translatable("chemical.msg.attached",
                Component.translatable("item.chemical." + glass.getApparatusId())), true);
        return InteractionResult.SUCCESS;
    }

    /** Indicator papers / indicator droppers estimate the pH. */
    private static InteractionResult testPh(Level level, Player player, VesselBlockEntity vessel, ItemStack held)
    {
        if (!(held.getItem() instanceof GlasswareItem glass) || !isIndicator(held))
            return null;
        var indicator = com.chemical.chemistry.Indicators.get(glass.getApparatusId());
        if (indicator.isPresent())
        {
            String colour = com.chemical.chemistry.Indicators.colourOf(indicator.get(), vessel.getContainer());
            player.displayClientMessage(Component.translatable("chemical.msg.indicator_colour",
                            Component.translatable("item.chemical." + glass.getApparatusId()),
                            Component.translatable("chemical.indicator." + colour)),
                    false);
            com.chemical.chemistry.PhCalculator.estimate(vessel.getContainer()).ifPresent(pH ->
                    player.displayClientMessage(Component.translatable("chemical.msg.ph",
                            String.format("%.2f", pH)), false));
            level.playSound(null, vessel.getBlockPos(), SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.5f, 1.6f);
            return InteractionResult.SUCCESS;
        }
        pHResult ph = estimatePh(vessel.getContainer());
        player.displayClientMessage(Component.translatable("chemical.msg.indicator",
                        Component.translatable("item.chemical." + glass.getApparatusId()),
                        Component.translatable(ph.key())),
                false);
        return InteractionResult.SUCCESS;
    }

    /** Hydrometer / saccharimeter read density or sugar concentration. */
    private static InteractionResult measureDensity(Level level, Player player, VesselBlockEntity vessel, ItemStack held)
    {
        if (!(held.getItem() instanceof GlasswareItem glass)) return null;
        String id = glass.getApparatusId();
        if (!id.equals("hydrometer") && !id.equals("saccharimeter")) return null;
        String densest = densestLiquid(vessel.getContainer());
        if (densest == null)
        {
            player.displayClientMessage(Component.translatable("chemical.msg.no_liquid"), true);
            return InteractionResult.SUCCESS;
        }
        var s = SubstanceManager.getOrFallback(densest);
        if (id.equals("saccharimeter") && vessel.getContainer().getMass("sucrose") > 0)
        {
            double conc = vessel.getContainer().getMass("sucrose")
                    / Math.max(1, vessel.getContainer().getTotalVolume()) * 1000;
            player.displayClientMessage(Component.translatable("chemical.msg.sugar",
                    String.format("%.1f", conc)), false);
        }
        else
        {
            player.displayClientMessage(Component.translatable("chemical.msg.density",
                    Component.translatable("chemical.substance." + densest),
                    String.format("%.3f", s.density())), false);
        }
        return InteractionResult.SUCCESS;
    }

    /** Pour in / scoop out / titrate / draw off a layer, via any container item. */
    private static InteractionResult transfer(Level level, BlockPos pos, Player player,
                                              VesselBlockEntity vessel, ItemStack held, IChemicalContainer heldContainer)
    {
        if (heldContainer == null) return null;
        if (heldContainer.getCapacity() <= 0)
        {
            player.displayClientMessage(Component.translatable("chemical.msg.no_capacity"), true);
            return InteractionResult.SUCCESS;
        }
        IChemicalContainer vesselContainer = vessel.getContainer();
        if (vesselContainer.getCapacity() <= 0)
        {
            player.displayClientMessage(Component.translatable("chemical.msg.no_capacity"), true);
            return InteractionResult.SUCCESS;
        }

        // burette: precise 1 mL additions with pH feedback (titration)
        if (held.getItem() instanceof GlasswareItem glass && isBurette(glass.getApparatusId())
                && !heldContainer.isEmpty())
        {
            String first = heldContainer.getContents().keySet().iterator().next();
            // glass stopcocks cannot hold alkali, rubber tubes cannot hold acid
            boolean incompatible = ("acid_burette".equals(glass.getApparatusId())
                    && SubstanceManager.getOrFallback(first).hasFlag("base"))
                    || ("alkali_burette".equals(glass.getApparatusId())
                    && SubstanceManager.getOrFallback(first).hasFlag("acid"));
            if (incompatible)
            {
                player.displayClientMessage(Component.translatable("chemical.msg.burette_incompatible"), true);
                return InteractionResult.SUCCESS;
            }
            double perGram = SubstanceManager.getOrFallback(first).volumeOf(1.0);
            double take = Math.min(heldContainer.getMass(first), 1.0 / perGram);
            var before = com.chemical.chemistry.PhCalculator.estimate(vesselContainer);
            double got = heldContainer.extract(first, take);
            vesselContainer.insert(first, got);
            syncVessel(level, pos, vessel);
            syncInventory(player);
            var after = com.chemical.chemistry.PhCalculator.estimate(vesselContainer);
            String phText = after.isPresent() ? String.format("%.2f", after.getAsDouble()) : "--";
            var crossed = com.chemical.chemistry.Titration.endpointCrossing(
                    before, after, com.chemical.chemistry.Titration.STRONG_ACID_BASE_TARGET);
            if (crossed.isPresent())
                player.displayClientMessage(Component.translatable("chemical.msg.endpoint",
                        String.format("%.2f", crossed.getAsDouble())), false);
            player.displayClientMessage(Component.translatable("chemical.msg.titrate",
                            String.format("%.3f", got * perGram), phText),
                    true);
            level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.6f, 1.6f);
            return InteractionResult.SUCCESS;
        }

        // pour in when the held container has something and the vessel has room
        if (!heldContainer.isEmpty())
        {
            String incoming = heaviestSubstance(heldContainer);
            double incomingPurity = incoming == null ? 0 : heldContainer.getPurity(incoming);
            double heat = incoming == null ? 0
                    : com.chemical.chemistry.DilutionSafety.heatDelta(incoming, incomingPurity, vesselContainer);
            boolean dangerous = incoming != null && com.chemical.chemistry.DilutionSafety
                    .waterIntoConcentratedAcid(incoming, incomingPurity, vesselContainer);

            double moved = ContainerTransfer.move(heldContainer, vesselContainer, false);
            if (moved > 0)
            {
                if (heat > 0)
                {
                    double newTemp = Math.min(300, vesselContainer.getTemperature() + heat);
                    vesselContainer.setTemperature(newTemp);
                    level.addParticle(net.minecraft.core.particles.ParticleTypes.SMOKE,
                            pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, 0, 0.05, 0);
                }
                if (dangerous)
                {
                    player.displayClientMessage(Component.translatable("chemical.msg.dilution_danger"), false);
                    level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 1f, 0.6f);
                    player.hurt(player.damageSources().magic(), 1.0f);
                }
                else if (heat > 0)
                {
                    player.displayClientMessage(Component.translatable("chemical.msg.dilution_heat",
                            String.format("%.0f", vesselContainer.getTemperature())), false);
                }
                level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 1f, 1f);
                syncVessel(level, pos, vessel);
                syncInventory(player);
                player.displayClientMessage(Component.translatable("chemical.msg.poured_in",
                        String.format("%.1f", moved)), true);
                return InteractionResult.SUCCESS;
            }
            if (heldContainer.getFreeVolume() <= 1e-6 || vesselContainer.isEmpty())
            {
                player.displayClientMessage(Component.translatable("chemical.msg.target_full"), true);
                return InteractionResult.SUCCESS;
            }
            // fall through: pouring impossible but the vessel has contents to scoop
        }

        // scoop out when the vessel has contents and the held container has room
        if (!vesselContainer.isEmpty() && heldContainer.getFreeVolume() > 1e-6)
        {
            // separating funnel: draw off the densest liquid layer first
            if (vessel.getVesselType() != null && vessel.getVesselType().hasFlag("SEPARATES"))
            {
                String densest = densestLiquid(vesselContainer);
                if (densest != null)
                {
                    double perGram = SubstanceManager.getOrFallback(densest).volumeOf(1.0);
                    double take = Math.min(vesselContainer.getMass(densest), heldContainer.getFreeVolume() / perGram);
                    double got = vesselContainer.extract(densest, take);
                    heldContainer.insert(densest, got);
                    if (got > 0)
                    {
                        level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 1f, 1f);
                        syncVessel(level, pos, vessel);
                        syncInventory(player);
                        player.displayClientMessage(Component.translatable("chemical.msg.scooped",
                                String.format("%.1f", got)), true);
                    }
                    return InteractionResult.SUCCESS;
                }
            }
            double moved = ContainerTransfer.move(vesselContainer, heldContainer, false);
            if (moved > 0)
            {
                level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 1f, 1f);
                syncVessel(level, pos, vessel);
                syncInventory(player);
                player.displayClientMessage(Component.translatable("chemical.msg.scooped",
                        String.format("%.1f", moved)), true);
                return InteractionResult.SUCCESS;
            }
        }
        player.displayClientMessage(Component.translatable("chemical.msg.no_transfer",
                String.format("%.1f", heldContainer.getTotalVolume()),
                String.format("%.1f", vesselContainer.getFreeVolume())), true);
        return InteractionResult.SUCCESS;
    }

    /** Bare hand: report volume, temperature, contents and mounted attachments. */
    private static InteractionResult measure(Level level, Player player, VesselBlockEntity vessel, ItemStack held)
    {
        if (!held.isEmpty()) return null;
        IChemicalContainer c = vessel.getContainer();
        player.displayClientMessage(Component.translatable("chemical.msg.measure",
                        String.format("%.1f", c.getTotalVolume()), c.getCapacity(),
                        String.format("%.1f", c.getTemperature()),
                        c.isSealed() ? "Sealed" : "Open"),
                false);
        for (Map.Entry<String, Double> e : c.getContents().entrySet())
        {
            player.displayClientMessage(Component.literal(" - ").append(
                            Component.translatable("chemical.substance." + e.getKey()))
                    .append(": " + String.format("%.2f g / %.1f mL, %.1f g/L, %.0f%%",
                            e.getValue(), c.getVolume(e.getKey()),
                            c.getConcentration(e.getKey()), c.getPurity(e.getKey()) * 100)),
                    false);
        }
        if (!vessel.getAttachments().isEmpty())
            player.displayClientMessage(Component.translatable("chemical.msg.ports",
                    vessel.getAttachments().size(), vessel.ports()), false);
        com.chemical.chemistry.PhCalculator.estimate(c).ifPresent(pH ->
                player.displayClientMessage(Component.translatable("chemical.msg.ph",
                        String.format("%.2f", pH)), false));
        double pressure = com.chemical.chemistry.PressureModel.pressureKpa(c);
        if (pressure > 1e-6)
            player.displayClientMessage(Component.translatable("chemical.msg.pressure",
                    String.format("%.1f", pressure)), false);
        return InteractionResult.SUCCESS;
    }

    /** Notifies clients about a changed vessel (contents render + tooltips). */
    private static void syncVessel(Level level, BlockPos pos, VesselBlockEntity vessel)
    {
        vessel.setChanged();
        level.sendBlockUpdated(pos, vessel.getBlockState(), vessel.getBlockState(), 3);
    }

    /** Pushes changed held-item NBT to the client (tooltips, slots). */
    private static void syncInventory(Player player)
    {
        player.containerMenu.broadcastChanges();
    }

    private static boolean isIndicator(ItemStack held)
    {
        if (!(held.getItem() instanceof GlasswareItem glass)) return false;
        return switch (glass.getApparatusId())
        {
            case "litmus_paper", "phenolphthalein", "methyl_orange" -> true;
            default -> false;
        };
    }

    private static boolean isBurette(String apparatusId)
    {
        return apparatusId.equals("burette") || apparatusId.endsWith("_burette");
    }

    private record pHResult(String key)
    {
    }

    private static pHResult estimatePh(IChemicalContainer vessel)
    {
        boolean acid = false;
        boolean base = false;
        for (String id : vessel.getContents().keySet())
        {
            var s = SubstanceManager.getOrFallback(id);
            if (s.hasFlag("acid")) acid = true;
            if (s.hasFlag("base")) base = true;
        }
        if (acid && base) return new pHResult("chemical.ph.buffer");
        if (acid) return new pHResult("chemical.ph.acid");
        if (base) return new pHResult("chemical.ph.base");
        return new pHResult("chemical.ph.neutral");
    }

    /** The substance with the largest mass in a container, or null. */
    private static String heaviestSubstance(IChemicalContainer container)
    {
        String best = null;
        double bestMass = 0;
        for (Map.Entry<String, Double> e : container.getContents().entrySet())
            if (e.getValue() > bestMass)
            {
                bestMass = e.getValue();
                best = e.getKey();
            }
        return best;
    }

    /** The densest liquid in the container, or null. */
    private static String densestLiquid(IChemicalContainer vessel)
    {
        String best = null;
        double bestDensity = -1;
        for (String id : vessel.getContents().keySet())
        {
            var s = SubstanceManager.getOrFallback(id);
            if (s.state() != SubstanceState.LIQUID) continue;
            if (s.density() > bestDensity)
            {
                bestDensity = s.density();
                best = id;
            }
        }
        return best;
    }
}

