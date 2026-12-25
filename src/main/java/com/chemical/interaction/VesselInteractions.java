package com.chemical.interaction;

import com.chemical.ChemicalRegistries;
import com.chemical.api.SubstanceState;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.block.VesselBlock;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.ContainerTransfer;
import com.chemical.container.IChemicalContainer;
import com.chemical.chemistry.MeasurementPrecision;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.item.GenericApparatusItem;
import com.chemical.item.GlasswareItem;
import com.chemical.item.VesselItem;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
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
     * A held block item with no chemical container capability (pipe, machine,
     * decorative apparatus, plain vanilla block) must fall through to vanilla
     * placement instead of being swallowed by the pour/scoop code.
     *
     * <p>Container block items (bottles, pipettes, burettes, vessel items) are
     * deliberately not yielded here any more: an empty one must be able to
     * scoop from a filled vessel. When there is nothing to scoop, {@link
     * #transfer} returns null and {@link #handle} falls through to
     * {@link InteractionResult#PASS}, so the item can still be placed.</p>
     */
    public static boolean yieldsToPlacement(ItemStack held, IChemicalContainer heldContainer)
    {
        return held.getItem() instanceof BlockItem && heldContainer == null;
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
        {
            // indicators and handheld glassware produce a server-side readout
            // or attach to the neck: the client reports a handled click
            if (isIndicator(held) || isAttachable(held)
                    || (heldContainer == null && held.getItem() instanceof GlasswareItem))
                return InteractionResult.SUCCESS;
            if (heldContainer == null)
                return InteractionResult.PASS;
            // an empty container on an empty vessel has nothing to scoop: the
            // server returns PASS to let vanilla placement run, so the client
            // must not consume the click either
            if (heldContainer.isEmpty() && vessel.getContainer().isEmpty()
                    && held.getItem() instanceof BlockItem)
                return InteractionResult.PASS;
            return InteractionResult.SUCCESS;
        }
        InteractionResult result;
        result = detachOrSeal(level, pos, player, vessel, held);
        if (result != null) return result;
        result = toggleAlcoholLamp(level, pos, player, vessel, held);
        if (result != null) return result;
        result = attach(level, pos, player, vessel, held);
        if (result != null) return result;
        // sneak + a filled container asks how much to pour instead of emptying it
        if (player.isShiftKeyDown() && heldContainer != null && !heldContainer.isEmpty())
        {
            if (level.isClientSide) return InteractionResult.SUCCESS;
            if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer
                    && openPourChooser(serverPlayer, pos, hand))
                return InteractionResult.SUCCESS;
            return InteractionResult.PASS;
        }
        // V2.4: an empty container on a filled vessel asks how much to scoop
        // out, the mirror of the pour chooser above. The self-test fake player
        // cannot receive a screen, so it keeps the fill-to-capacity path in
        // transfer() and the B6 interaction assertions still cover that.
        if (heldContainer != null && heldContainer.getCapacity() > 0 && heldContainer.isEmpty()
                && !vessel.getContainer().isEmpty()
                && player instanceof net.minecraft.server.level.ServerPlayer serverPlayer
                && !(player instanceof net.minecraftforge.common.util.FakePlayer))
        {
            if (openScoopChooser(serverPlayer, pos, hand))
                return InteractionResult.SUCCESS;
        }
        result = testPh(level, player, vessel, held);
        if (result != null) return result;
        result = measureDensity(level, player, vessel, held);
        if (result != null) return result;
        result = transfer(level, pos, player, vessel, held, heldContainer);
        if (result != null) return result;
        result = grind(level, pos, player, vessel, held);
        if (result != null) return result;
        result = openStatus(level, pos, player, vessel, held);
        // never return null to the block: a right click with an ordinary item
        // (water bucket, stick, tool) must simply fall through
        return result == null ? InteractionResult.PASS : result;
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
            if (item != null)
            {
                ItemStack dropped = new ItemStack(item);
                // a charged dropping funnel keeps the reagent it held
                if (isDosingFunnel(detached) && !vessel.getDosingBuffer().isEmpty())
                {
                    var container = dropped.getCapability(ChemicalContainerCapability.CAPABILITY)
                            .resolve().orElse(null);
                    if (container != null)
                        ContainerTransfer.move(vessel.getDosingBuffer(), container, false);
                }
                if (!player.getInventory().add(dropped))
                    player.drop(dropped, false);
            }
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

    /**
     * Right-click an alcohol lamp with an empty hand: light/extinguish the
     * flame. The lamp is a placeable vessel (its item is a block item), so the
     * old GlasswareItem check could never match and the lamp was unlightable.
     */
    private static InteractionResult toggleAlcoholLamp(Level level, BlockPos pos, Player player,
                                                       VesselBlockEntity vessel, ItemStack held)
    {
        if (!vessel.isAlcoholLamp() || !held.isEmpty()) return null;
        boolean now = !vessel.isLampHeated();
        vessel.setLampHeated(now);
        syncVessel(level, pos, vessel);
        level.playSound(null, pos, SoundEvents.FIRECHARGE_USE, SoundSource.BLOCKS, 1f, 1f);
        player.displayClientMessage(Component.translatable(now
                ? "chemical.msg.lamp_on" : "chemical.msg.lamp_off"), true);
        return InteractionResult.SUCCESS;
    }

    /**
     * Right-click with an ATTACH item: mount it on a free neck.
     *
     * <p>The item kind is not decisive any more: the family split makes a
     * thermometer a {@code chemical:gauge} glassware stack and a dropping
     * funnel a {@code chemical:separating_funnel} vessel stack, so the type is
     * resolved from the stack's variant / family instead of the item class.
     * The mounted id is the resolved variant (e.g. {@code thermometer}), which
     * is what the shape / port / redstone checks expect.</p>
     */
    private static InteractionResult attach(Level level, BlockPos pos, Player player,
                                            VesselBlockEntity vessel, ItemStack held)
    {
        String attachmentId = apparatusIdOf(held);
        ApparatusType attachmentType = ApparatusRegistry.get(attachmentId).orElse(null);
        if (attachmentType == null || !attachmentType.hasFlag("ATTACH"))
            return null;
        if (vessel.getAttachments().size() >= vessel.ports())
        {
            player.displayClientMessage(Component.translatable("chemical.msg.no_port"), true);
            return InteractionResult.SUCCESS;
        }
        vessel.addAttachment(attachmentId);
        // a charged dropping funnel pours its reservoir into the vessel's
        if (isDosingFunnel(attachmentId))
        {
            var heldContainer = held.getCapability(ChemicalContainerCapability.CAPABILITY)
                    .resolve().orElse(null);
            if (heldContainer != null && !heldContainer.isEmpty())
                ContainerTransfer.move(heldContainer, vessel.getDosingBuffer(), false);
        }
        if (!player.getAbilities().instabuild) held.shrink(1);
        syncVessel(level, pos, vessel);
        level.playSound(null, pos, SoundEvents.ITEM_FRAME_PLACE, SoundSource.BLOCKS, 1f, 1f);
        player.displayClientMessage(Component.translatable("chemical.msg.attached",
                Component.translatable("item.chemical." + attachmentId)), true);
        return InteractionResult.SUCCESS;
    }

    /** True when the held stack resolves to an ATTACH variant. */
    private static boolean isAttachable(ItemStack held)
    {
        return ApparatusRegistry.get(apparatusIdOf(held))
                .map(type -> type.hasFlag("ATTACH")).orElse(false);
    }

    /**
     * Indicator papers / indicator droppers estimate the pH.
     *
     * <p>Phenolphthalein and methyl orange are PLACEABLE apparatus with a
     * capacity, so their items are {@link VesselItem}s (never
     * {@link GlasswareItem}s). Resolving the id through {@link #apparatusIdOf}
     * makes the pH branch reachable for every indicator item kind.</p>
     */
    private static InteractionResult testPh(Level level, Player player, VesselBlockEntity vessel, ItemStack held)
    {
        if (!isIndicator(held)) return null;
        String id = apparatusIdOf(held);
        var indicator = com.chemical.chemistry.Indicators.get(id);
        if (indicator.isPresent())
        {
            String colour = com.chemical.chemistry.Indicators.colourOf(indicator.get(), vessel.getContainer());
            player.displayClientMessage(Component.translatable("chemical.msg.indicator_colour",
                            Component.translatable("item.chemical." + id),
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
                        Component.translatable("item.chemical." + id),
                        Component.translatable(ph.key())),
                false);
        return InteractionResult.SUCCESS;
    }

    /**
     * Hydrometer / saccharimeter read density or sugar concentration. The id
     * is resolved through {@link #apparatusIdOf} for uniformity with the other
     * apparatus interactions (both are handheld today, but a placeable variant
     * must not silently lose the readout).
     */
    private static InteractionResult measureDensity(Level level, Player player, VesselBlockEntity vessel, ItemStack held)
    {
        String id = apparatusIdOf(held);
        if (!com.chemical.apparatus.ApparatusInteractionRules.isDensityInstrument(id)) return null;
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

        // burette: precise 1 mL additions with pH feedback (titration).
        // A burette is a placeable vessel, so its item is a VesselItem (never a
        // GlasswareItem): resolve the apparatus id from any item kind, or the
        // whole titration branch is unreachable and the burette just pours.
        String heldId = apparatusIdOf(held);
        if (isBurette(heldId) && !heldContainer.isEmpty())
        {
            String first = heldContainer.getContents().keySet().iterator().next();
            // glass stopcocks cannot hold alkali, rubber tubes cannot hold acid
            boolean incompatible = ("acid_burette".equals(heldId)
                    && SubstanceManager.getOrFallback(first).hasFlag("base"))
                    || ("alkali_burette".equals(heldId)
                    && SubstanceManager.getOrFallback(first).hasFlag("acid"));
            if (incompatible)
            {
                player.displayClientMessage(Component.translatable("chemical.msg.burette_incompatible"), true);
                return InteractionResult.SUCCESS;
            }
            double perGram = SubstanceManager.getOrFallback(first).volumeOf(1.0);
            if (perGram <= 1e-12)
            {
                player.displayClientMessage(Component.translatable("chemical.msg.no_transfer",
                        String.format("%.1f", heldContainer.getTotalVolume()),
                        String.format("%.1f", vesselContainer.getFreeVolume())), true);
                return InteractionResult.SUCCESS;
            }
            double take = Math.min(heldContainer.getMass(first), 1.0 / perGram);
            var before = com.chemical.chemistry.PhCalculator.estimate(vesselContainer);
            double got = heldContainer.extract(first, take);
            // the vessel may be full: whatever does not fit goes back into the
            // burette instead of being deleted
            double leftover = vesselContainer.insert(first, got);
            if (leftover > 1e-9) heldContainer.insert(first, leftover);
            double addedMl = (got - leftover) * perGram;
            var after = com.chemical.chemistry.PhCalculator.estimate(vesselContainer);
            // P4.3b: the vessel owns the cumulative session (target pH 7.0), so
            // a drop after the endpoint stays volume-only and the readout
            // survives a block-entity reload (NBT round-trip)
            var endpoint = vessel.recordTitration(addedMl, before, after);
            syncVessel(level, pos, vessel);
            syncInventory(player);
            var indicator = titrationIndicator(vessel);
            Component phReadout = phComponent(indicator, after);
            if (endpoint.isPresent())
            {
                player.displayClientMessage(Component.translatable("chemical.msg.endpoint",
                        phComponent(indicator, endpoint.getAsDouble())), false);
            }
            player.displayClientMessage(Component.translatable("chemical.msg.titrate",
                            String.format("%.3f", addedMl), phReadout),
                    true);
            Component endpointSuffix = vessel.hasTitrationEndpoint()
                    ? Component.translatable("chemical.msg.titration_endpoint",
                            String.format("%.1f", vessel.getTitrationEndpointMl()))
                    : Component.literal("");
            player.displayClientMessage(Component.translatable("chemical.msg.titration_total",
                    String.format("%.1f", vessel.getTitrationMl()), phReadout, endpointSuffix), false);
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

            if (vessel.hasDosingFunnel() && vessel.getDosingBuffer().getFreeVolume() > 1e-6)
            {
                double charged = ContainerTransfer.move(heldContainer, vessel.getDosingBuffer(), false);
                if (charged > 0)
                {
                    syncVessel(level, pos, vessel);
                    syncInventory(player);
                    player.displayClientMessage(Component.translatable("chemical.msg.funnel_charged",
                            String.format("%.1f", charged), String.format("%.1f", vessel.getDoseMlPerTick())), false);
                    level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.6f, 1.4f);
                    return InteractionResult.SUCCESS;
                }
            }
            double moved = ContainerTransfer.move(heldContainer, vesselContainer, false);
            if (moved > 0)
            {
                if (heat > 0)
                {
                    double newTemp = Math.min(300, vesselContainer.getTemperature() + heat);
                    vesselContainer.setTemperature(newTemp);
                    com.chemical.chemistry.Effects.particle(level, net.minecraft.core.particles.ParticleTypes.SMOKE,
                            pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, 0, 0.05, 0);
                }
                if (dangerous)
                {
                    player.displayClientMessage(Component.translatable("chemical.msg.dilution_danger"), false);
                    level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 1f, 0.6f);
                    player.hurt(com.chemical.chemistry.ChemicalDamage.chemicalBurn(level), 1.0f);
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
                        if (vesselContainer.isEmpty()) vessel.resetTitration();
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
                if (vesselContainer.isEmpty()) vessel.resetTitration();
                level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 1f, 1f);
                syncVessel(level, pos, vessel);
                syncInventory(player);
                player.displayClientMessage(Component.translatable("chemical.msg.scooped",
                        String.format("%.1f", moved)), true);
                return InteractionResult.SUCCESS;
            }
        }
        // nothing poured or scooped: an empty container block item on an empty
        // vessel is a placement click, so fall through to vanilla placement
        // instead of swallowing the click (B6)
        if (heldContainer.isEmpty() && vesselContainer.isEmpty()
                && held.getItem() instanceof BlockItem)
            return null;
        player.displayClientMessage(Component.translatable("chemical.msg.no_transfer",
                String.format("%.1f", heldContainer.getTotalVolume()),
                String.format("%.1f", vesselContainer.getFreeVolume())), true);
        return InteractionResult.SUCCESS;
    }

    /**
     * Opens the amount chooser for the given hand when that hand holds a filled
     * chemical container and the block at {@code pos} is a vessel. Also used by
     * the {@code /chemical debug pour} command so the screen can be exercised
     * without relying on sneak input.
     */
    public static boolean openPourChooser(net.minecraft.server.level.ServerPlayer player,
                                          BlockPos pos, InteractionHand hand)
    {
        if (!(player.level().getBlockEntity(pos) instanceof VesselBlockEntity vessel)) return false;
        IChemicalContainer held = player.getItemInHand(hand)
                .getCapability(ChemicalContainerCapability.CAPABILITY).resolve().orElse(null);
        if (held == null || held.isEmpty()) return false;
        net.minecraftforge.network.NetworkHooks.openScreen(player,
                new net.minecraft.world.SimpleMenuProvider(
                        (id, inv, p) -> new com.chemical.menu.PourMenu(id, inv, pos, hand,
                                com.chemical.menu.PourMenu.MODE_POUR_IN),
                        Component.translatable("chemical.pour.title")),
                buf ->
                {
                    buf.writeBlockPos(pos);
                    buf.writeVarInt(hand.ordinal());
                    buf.writeByte(com.chemical.menu.PourMenu.MODE_POUR_IN);
                });
        return true;
    }

    /**
     * Opens the amount chooser in scoop-out mode for the given hand when that
     * hand holds an empty container and the block at {@code pos} is a filled
     * vessel (V2.4). The source of the transfer is the vessel container, the
     * target is the held container.
     */
    public static boolean openScoopChooser(net.minecraft.server.level.ServerPlayer player,
                                           BlockPos pos, InteractionHand hand)
    {
        if (!(player.level().getBlockEntity(pos) instanceof VesselBlockEntity vessel)) return false;
        IChemicalContainer held = player.getItemInHand(hand)
                .getCapability(ChemicalContainerCapability.CAPABILITY).resolve().orElse(null);
        if (held == null || held.getCapacity() <= 0 || !held.isEmpty()) return false;
        if (vessel.getContainer().isEmpty()) return false;
        net.minecraftforge.network.NetworkHooks.openScreen(player,
                new net.minecraft.world.SimpleMenuProvider(
                        (id, inv, p) -> new com.chemical.menu.PourMenu(id, inv, pos, hand,
                                com.chemical.menu.PourMenu.MODE_SCOOP_OUT),
                        Component.translatable("chemical.pour.title_scoop")),
                buf ->
                {
                    buf.writeBlockPos(pos);
                    buf.writeVarInt(hand.ordinal());
                    buf.writeByte(com.chemical.menu.PourMenu.MODE_SCOOP_OUT);
                });
        return true;
    }

    /**
     * Pours a chosen volume (mL) from the held container into the vessel: the
     * mix is moved proportionally so the composition of a mixture survives, the
     * amount is clamped to the held volume and the vessel's free volume, and the
     * assay of the source is carried over. Returns the millilitres moved.
     */
    public static double pourMillilitres(Level level, BlockPos pos, Player player,
                                         InteractionHand hand, double millilitres)
    {
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel)) return 0;
        if (!(millilitres > 1e-6)) return 0;
        ItemStack held = player.getItemInHand(hand);
        IChemicalContainer heldContainer = held.getCapability(ChemicalContainerCapability.CAPABILITY)
                .resolve().orElse(null);
        if (heldContainer == null || heldContainer.getCapacity() <= 0) return 0;
        IChemicalContainer vesselContainer = vessel.getContainer();
        if (vesselContainer.getCapacity() <= 0) return 0;
        if (heldContainer.isEmpty())
        {
            player.displayClientMessage(Component.translatable("chemical.msg.target_empty"), true);
            return 0;
        }

        double heldMl = heldContainer.getTotalVolume();
        // P4.2: a metrology instrument can only deliver its own graduation. A
        // measuring cylinder reads coarse (5 mL), a pipette fine (0.1 mL) and a
        // burette micro (0.02 mL); plain bottles/beakers have no tier and keep
        // the exact requested amount.
        MeasurementPrecision precision = MeasurementPrecision
                .forApparatus(apparatusIdOf(held));
        double measuredMl = precision == null ? millilitres : precision.quantize(millilitres);
        double budgetMl = Math.min(measuredMl, heldMl);
        budgetMl = Math.min(budgetMl, vesselContainer.getFreeVolume());
        if (budgetMl <= 1e-6)
        {
            player.displayClientMessage(Component.translatable("chemical.msg.target_full"), true);
            return 0;
        }
        double fraction = heldMl > 1e-9 ? Math.min(1.0, budgetMl / heldMl) : 0;
        if (fraction <= 1e-9) return 0;

        double remainingMl = budgetMl;
        double movedMl = 0;
        for (Map.Entry<String, Double> entry : new java.util.ArrayList<>(heldContainer.getContents().entrySet()))
        {
            if (remainingMl <= 1e-9) break;
            String id = entry.getKey();
            double perGram = SubstanceManager.getOrFallback(id).volumeOf(1.0);
            if (perGram <= 1e-12) continue;
            double availableMl = entry.getValue() * perGram;
            double takeMl = Math.min(availableMl * fraction, remainingMl);
            if (takeMl <= 1e-9) continue;
            double grams = takeMl / perGram;
            double sourcePurity = heldContainer.getPurity(id);
            double existing = vesselContainer.getMass(id);
            double existingPurity = existing > 0 ? vesselContainer.getPurity(id) : sourcePurity;
            double got = com.chemical.chemistry.FluidTransport.move(heldContainer, vesselContainer, id, grams);
            if (got <= 1e-9) continue;
            if (sourcePurity < 1.0 - 1e-9)
            {
                double total = existing + got;
                if (total > 1e-12)
                    vesselContainer.setPurity(id, (existingPurity * existing + sourcePurity * got) / total);
            }
            double gotMl = got * perGram;
            movedMl += gotMl;
            remainingMl -= gotMl;
        }
        if (movedMl <= 1e-6) return 0;
        syncVessel(level, pos, vessel);
        syncInventory(player);
        level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 1f, 1f);
        player.displayClientMessage(Component.translatable("chemical.msg.poured_amount",
                String.format("%.1f", movedMl)), true);
        return movedMl;
    }

    /**
     * V2.4 precise scoop-out: moves a chosen volume (mL) from the vessel into
     * the held container, the exact mirror of {@link #pourMillilitres}. The
     * amount is clamped to the vessel's volume and the held container's free
     * capacity, the mix is moved proportionally so the composition survives,
     * and assay / ground state / temperature travel with the material. An
     * empty source or a full target is refused without moving anything.
     * Returns the millilitres moved.
     */
    public static double scoopMillilitres(Level level, BlockPos pos, Player player,
                                          InteractionHand hand, double millilitres)
    {
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel)) return 0;
        if (!(millilitres > 1e-6)) return 0;
        ItemStack held = player.getItemInHand(hand);
        IChemicalContainer target = held.getCapability(ChemicalContainerCapability.CAPABILITY)
                .resolve().orElse(null);
        if (target == null || target.getCapacity() <= 0) return 0;
        IChemicalContainer source = vessel.getContainer();
        if (source.getCapacity() <= 0) return 0;
        if (source.isEmpty())
        {
            player.displayClientMessage(Component.translatable("chemical.msg.source_empty"), true);
            return 0;
        }
        if (target.getFreeVolume() <= 1e-6)
        {
            player.displayClientMessage(Component.translatable("chemical.msg.target_full"), true);
            return 0;
        }

        double movedMl = ScoopTransfer.scoop(source, target, millilitres);
        if (movedMl <= 1e-6)
        {
            player.displayClientMessage(Component.translatable("chemical.msg.target_full"), true);
            return 0;
        }
        if (source.isEmpty()) vessel.resetTitration();
        syncVessel(level, pos, vessel);
        syncInventory(player);
        level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 1f, 1f);
        player.displayClientMessage(Component.translatable("chemical.msg.scooped_amount",
                String.format("%.1f", movedMl)), true);
        return movedMl;
    }

    /**
     * Bare hand on a mortar: grinds every solid in it to a powder, which makes
     * the solid dissolve in a merely warm solvent (see
     * {@code ReactionEngine.runDissolution}). With nothing new to grind the
     * click falls through to the reactor panel.
     */
    private static InteractionResult grind(Level level, BlockPos pos, Player player,
                                           VesselBlockEntity vessel, ItemStack held)
    {
        if (!held.isEmpty()
                || !com.chemical.apparatus.ApparatusInteractionRules.isMortar(vessel.getApparatusId()))
            return null;
        IChemicalContainer container = vessel.getContainer();
        int ground = 0;
        for (String id : new java.util.ArrayList<>(container.getContents().keySet()))
        {
            if (SubstanceManager.getOrFallback(id).state() != SubstanceState.SOLID) continue;
            if (container.isGround(id)) continue;
            container.setGround(id, true);
            ground++;
        }
        if (ground == 0) return null;
        syncVessel(level, pos, vessel);
        level.playSound(null, pos, SoundEvents.GRINDSTONE_USE, SoundSource.BLOCKS, 0.8f, 1.2f);
        player.displayClientMessage(Component.translatable("chemical.msg.mortar_ground", ground), true);
        return InteractionResult.SUCCESS;
    }

    /** Empty hand (not sneaking): open the reactor status screen. */
    private static InteractionResult openStatus(Level level, BlockPos pos, Player player,
                                                VesselBlockEntity vessel, ItemStack held)
    {
        if (!held.isEmpty()) return null;
        if (!level.isClientSide && player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
        {
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer,
                    new net.minecraft.world.SimpleMenuProvider(
                            (id, inv, p) -> new com.chemical.menu.ReactorMenu(id, inv, pos),
                            Component.translatable("chemical.reactor.title")),
                    buf -> buf.writeBlockPos(pos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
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

    /**
     * Indicator items, resolved by apparatus id: {@code litmus_paper} is
     * handheld glassware while the phenolphthalein / methyl orange droppers are
     * placeable {@link VesselItem}s, so an {@code instanceof GlasswareItem}
     * check would silently disable the pH branch for both droppers.
     */
    private static boolean isIndicator(ItemStack held)
    {
        return com.chemical.apparatus.ApparatusInteractionRules.isIndicator(apparatusIdOf(held));
    }

    /**
     * Behaviour id of a held apparatus, whatever kind of item carries it:
     * handheld glassware, a placeable vessel item (burette) or the generic
     * runtime apparatus item (id in NBT). The stack's {@code
     * apparatus_variant} tag wins when it belongs to the item's family, and a
     * bare family id falls back to its base variant, so a recipe result
     * {@code chemical:gauge + apparatus_variant:"thermometer"} is treated as a
     * thermometer again instead of as the family id. Empty when the item is not
     * an apparatus item.
     */
    private static String apparatusIdOf(ItemStack stack)
    {
        Item item = stack.getItem();
        String id;
        if (item instanceof GlasswareItem glass) id = glass.getApparatusId();
        else if (item instanceof VesselItem vessel) id = vessel.getApparatusId();
        else if (item instanceof GenericApparatusItem) id = GenericApparatusItem.idOf(stack);
        else return "";
        if (id.isEmpty()) return "";
        String variant = GenericApparatusItem.variantOf(stack);
        if (!variant.isEmpty())
        {
            var family = ApparatusRegistry.familyOf(id);
            if (family.isPresent()
                    && ApparatusRegistry.familyOf(variant).map(family.get()::equals).orElse(false))
                return variant;
        }
        return ApparatusRegistry.baseVariantOf(id);
    }

    private static boolean isBurette(String apparatusId)
    {
        return com.chemical.apparatus.ApparatusInteractionRules.isBurette(apparatusId);
    }

    /** Attachments that act as the vessel's dropping funnel reservoir. */
    private static boolean isDosingFunnel(String apparatusId)
    {
        return com.chemical.apparatus.ApparatusInteractionRules.isDosingFunnel(apparatusId);
    }

    private record pHResult(String key)
    {
    }

    /**
     * P4.3b: indicator whose transition colours the titration pH readout.
     * A placed indicator vessel or a mounted indicator wins, then an indicator
     * substance inside the vessel; with none of them the phenolphthalein
     * default is used. Litmus is registered as {@code litmus_paper}.
     */
    private static com.chemical.chemistry.Indicators.Indicator titrationIndicator(VesselBlockEntity vessel)
    {
        String[] priority = {"litmus_paper", "litmus", "phenolphthalein", "methyl_orange"};
        for (String id : priority)
        {
            if (id.equals(vessel.getApparatusId()) || vessel.getAttachments().contains(id))
                return indicatorOrDefault(id);
        }
        for (String id : priority)
        {
            if (vessel.getContainer().getMass(id) > 0) return indicatorOrDefault(id);
        }
        return indicatorOrDefault("phenolphthalein");
    }

    /** Registry indicator, or a builtin-shaped fallback for a headless host. */
    private static com.chemical.chemistry.Indicators.Indicator indicatorOrDefault(String id)
    {
        String resolved = "litmus".equals(id) ? "litmus_paper" : id;
        var indicator = com.chemical.chemistry.Indicators.get(resolved);
        if (indicator.isPresent()) return indicator.get();
        return switch (resolved)
        {
            case "litmus_paper" -> new com.chemical.chemistry.Indicators.Indicator(
                    resolved, "red", "blue", "purple", 7.0);
            case "methyl_orange" -> new com.chemical.chemistry.Indicators.Indicator(
                    resolved, "red", "yellow", "orange", 3.1);
            default -> new com.chemical.chemistry.Indicators.Indicator(
                    resolved, "colorless", "pink", "colorless", 8.2);
        };
    }

    /** pH text coloured by the indicator's transition (grey when not aqueous). */
    private static Component phComponent(com.chemical.chemistry.Indicators.Indicator indicator,
                                         java.util.OptionalDouble ph)
    {
        if (ph.isEmpty() || !Double.isFinite(ph.getAsDouble()))
            return Component.literal("--").withStyle(net.minecraft.ChatFormatting.GRAY);
        return phComponent(indicator, ph.getAsDouble());
    }

    /** pH text coloured by the indicator's transition. */
    private static Component phComponent(com.chemical.chemistry.Indicators.Indicator indicator, double ph)
    {
        String colour = com.chemical.chemistry.Indicators.colourAt(indicator, ph);
        net.minecraft.ChatFormatting formatting = switch (colour)
        {
            case "red" -> net.minecraft.ChatFormatting.RED;
            case "yellow" -> net.minecraft.ChatFormatting.YELLOW;
            case "blue" -> net.minecraft.ChatFormatting.BLUE;
            case "orange" -> net.minecraft.ChatFormatting.GOLD;
            case "purple" -> net.minecraft.ChatFormatting.DARK_PURPLE;
            case "violet", "pink" -> net.minecraft.ChatFormatting.LIGHT_PURPLE;
            case "green" -> net.minecraft.ChatFormatting.GREEN;
            default -> net.minecraft.ChatFormatting.GRAY; // colourless
        };
        return Component.literal(String.format("%.2f", ph)).withStyle(formatting);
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
