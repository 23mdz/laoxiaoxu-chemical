package com.chemical.apparatus.network.nodes;

import com.chemical.ChemicalMod;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.AzeotropeRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.IChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.Level;

import java.util.Set;

/**
 * Continuous distillation for a vessel that has a condenser/column mounted and
 * a receiver vessel next to it. Runs on network ticks (every 10 ticks) instead
 * of the one-shot {@code op:distill}; when this path is active the engine's
 * distill reaction is skipped so liquid is never moved twice.
 */
public final class DistillationNode
{
    public static final int STEP_TICKS = 10;
    public static final double MAX_GRAMS_PER_STEP = 2.0;
    private static final double COLUMN_REFLUX = 0.6;

    private static int overflowEvents;
    private static boolean overflowLogged;

    private DistillationNode()
    {
    }

    public static int overflowEvents()
    {
        return overflowEvents;
    }

    public static void resetForTests()
    {
        overflowEvents = 0;
        overflowLogged = false;
    }

    /** True when the vessel is a network distillation node with somewhere to put the distillate. */
    public static boolean isNetworkDistilling(VesselBlockEntity vessel)
    {
        if (!hasDistillationHardware(vessel)) return false;
        VesselBlockEntity receiver = receiver(vessel);
        if (receiver != null && receiver.getContainer().getFreeVolume() > 1e-6) return true;
        var pipe = adjacentPipe(vessel);
        return pipe != null && pipe.getBuffer().getFreeVolume() > 1e-6;
    }

    /** True when a condenser or fractionating column is mounted. */
    private static boolean hasDistillationHardware(VesselBlockEntity vessel)
    {
        Set<NodeRole> roles = NodeRole.rolesOf(vessel.getAttachments());
        return roles.contains(NodeRole.CONDENSER) || roles.contains(NodeRole.COLUMN);
    }

    /** Receiver next to the vessel (first adjacent vessel with capacity). */
    public static VesselBlockEntity receiver(VesselBlockEntity vessel)
    {
        Level level = vessel.getLevel();
        if (level == null) return null;
        for (Direction dir : Direction.values())
        {
            BlockPos pos = vessel.getBlockPos().relative(dir);
            if (level.getBlockEntity(pos) instanceof VesselBlockEntity other
                    && other != vessel && other.getContainer().getCapacity() > 0)
                return other;
        }
        return null;
    }

    /** Adjacent pipe buffer that can receive the distillate. */
    public static com.chemical.blockentity.PipeBlockEntity adjacentPipe(VesselBlockEntity vessel)
    {
        Level level = vessel.getLevel();
        if (level == null) return null;
        for (var dir : net.minecraft.core.Direction.values())
        {
            var pos = vessel.getBlockPos().relative(dir);
            if (level.getBlockEntity(pos) instanceof com.chemical.blockentity.PipeBlockEntity pipe)
                return pipe;
        }
        return null;
    }

    /** Network tick entry point (throttled to one step per 10 ticks). */
    public static void tick(Level level, VesselBlockEntity vessel)
    {
        if (level == null || level.isClientSide) return;
        if (level.getGameTime() % STEP_TICKS != 0) return;
        step(level, vessel);
    }

    /** One physical distillation step. Returns grams of the light fraction moved. */
    public static int step(Level level, VesselBlockEntity vessel)
    {
        if (level == null || level.isClientSide) return 0;
        Set<NodeRole> roles = NodeRole.rolesOf(vessel.getAttachments());
        if (!roles.contains(NodeRole.CONDENSER) && !roles.contains(NodeRole.COLUMN)) return 0;
        VesselBlockEntity receiver = receiver(vessel);
        IChemicalContainer target = null;
        if (receiver != null && receiver.getContainer().getFreeVolume() > 1e-6)
            target = receiver.getContainer();
        else
        {
            var pipe = adjacentPipe(vessel);
            if (pipe != null && pipe.getBuffer().getFreeVolume() > 1e-6)
                target = pipe.getBuffer();
        }
        if (target == null) return 0;

        IChemicalContainer source = vessel.getContainer();
        String candidate = lowestBoilingLiquid(source);
        if (candidate == null) return 0;
        var substance = SubstanceManager.getOrFallback(candidate);
        if (source.getTemperature() < substance.boilingC()) return 0;

        double rate = MAX_GRAMS_PER_STEP * condenserEfficiency(vessel);
        if (roles.contains(NodeRole.COLUMN)) rate *= COLUMN_REFLUX;

        double take = Math.min(rate, source.getMass(candidate));
        double waterTake = 0.0;
        var azeotrope = AzeotropeRegistry.get(candidate);
        double water = source.getMass("water");
        if (azeotrope.isPresent() && water > 0)
        {
            double f = azeotrope.get().fraction();
            waterTake = take * (1 - f) / f;
            if (waterTake > water)
            {
                waterTake = water;
                take = waterTake * f / (1 - f);
            }
            take = Math.min(take, source.getMass(candidate));
        }
        if (take <= 0) return 0;

        double got = source.extract(candidate, take);
        double leftover = target.insert(candidate, got);
        double gotWater = 0;
        double leftoverWater = 0;
        if (waterTake > 0)
        {
            gotWater = source.extract("water", waterTake);
            leftoverWater = target.insert("water", gotWater);
        }
        if (leftover + leftoverWater > 1e-6)
        {
            // never destroy the distillate: whatever the target cannot hold goes
            // back into the boiling flask (the old path silently dropped it)
            if (leftover > 1e-9) source.insert(candidate, leftover);
            if (leftoverWater > 1e-9) source.insert("water", leftoverWater);
            spill(level, vessel, leftover + leftoverWater);
        }
        vessel.setChanged();
        return (int) Math.round(got - leftover);
    }

    /** Visible spill when a distilling receiver is full (mass is preserved above). */
    private static void spill(Level level, VesselBlockEntity vessel, double grams)
    {
        if (grams <= 1e-6) return;
        overflowEvents++;
        if (overflowEvents % 100 == 1)
            ChemicalMod.LOGGER.warn("Distillation receiver full: {} g could not be collected (kept in the flask)",
                    String.format("%.2f", grams));
        com.chemical.chemistry.Effects.particle(level, ParticleTypes.CLOUD,
                vessel.getBlockPos().getX() + 0.5, vessel.getBlockPos().getY() + 0.9,
                vessel.getBlockPos().getZ() + 0.5, 0, 0.06, 0);
    }

    private static String lowestBoilingLiquid(IChemicalContainer container)
    {
        String best = null;
        double bestBoiling = Double.MAX_VALUE;
        for (String id : container.getContents().keySet())
        {
            var substance = SubstanceManager.getOrFallback(id);
            if (substance.state() != com.chemical.api.SubstanceState.LIQUID) continue;
            if (container.getMass(id) <= 0) continue;
            if (substance.boilingC() < bestBoiling)
            {
                bestBoiling = substance.boilingC();
                best = id;
            }
        }
        return best;
    }

    /** Best condensing efficiency among condenser/column pieces (1.0 = none). */
    public static double condenserEfficiency(VesselBlockEntity vessel)
    {
        double best = 0.0;
        boolean found = false;
        for (String id : vessel.getAttachments())
        {
            var type = ApparatusRegistry.get(id);
            if (type.isEmpty()) continue;
            String shape = type.get().shape();
            if ("condenser".equals(shape) || "column".equals(shape))
            {
                best = Math.max(best, type.get().condensingEfficiency());
                found = true;
            }
        }
        return found ? best : 1.0;
    }
}
