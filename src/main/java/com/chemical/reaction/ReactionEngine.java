package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.IChemicalContainer;
import com.chemical.chemistry.SubstanceManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Optional;

/**
 * Runs data-driven reactions/operations inside a vessel. One reaction at a
 * time. The host supplies the container, environment facts (heat, stir,
 * flags) and a place where gases escape when the vessel is not sealed.
 */
public class ReactionEngine
{
    /** World-facing side of the vessel. */
    public interface Host
    {
        IChemicalContainer getContainer();

        Level getLevel();

        BlockPos getBlockPos();

        /** True when the host supports this flag (apparatus flag / attachment / machine below). */
        boolean supports(String flag);

        /** True when the host is actively heated. */
        boolean isHeated();

        /** True when the host is actively stirred. */
        boolean isStirring();
    }

    private final Host host;
    private String activeReaction;
    private int progress;
    private int totalDuration;
    /** Cached match: re-evaluated only on content/temperature changes. */
    private Reaction matched;
    private double matchedAtTemp = Double.NaN;
    private int ticksSinceMatch;

    public ReactionEngine(Host host)
    {
        this.host = host;
    }

    public String getActiveReaction()
    {
        return activeReaction;
    }

    public float getProgress()
    {
        return totalDuration <= 0 ? 0 : (float) progress / totalDuration;
    }

    /** Advance one tick. Returns the reaction that finished, if any. */
    public Optional<Reaction> tick()
    {
        IChemicalContainer container = host.getContainer();
        if (container.isEmpty())
        {
            reset();
            matched = null;
            return Optional.empty();
        }

        Reaction reaction = refreshMatch(container);
        if (reaction == null)
        {
            reset();
            return Optional.empty();
        }
        if (!reaction.id().equals(activeReaction))
        {
            activeReaction = reaction.id();
            progress = 0;
            totalDuration = Math.max(1, reaction.durationTicks());
        }
        progress++;
        if (progress < totalDuration)
            return Optional.empty();

        boolean ok = execute(reaction);
        reset();
        return ok ? Optional.of(reaction) : Optional.empty();
    }

    /**
     * Re-resolves the matching reaction only when contents changed, the
     * temperature moved, or a periodic safety re-check is due (machines like
     * the stirrer can be added/removed without touching the container).
     */
    private Reaction refreshMatch(IChemicalContainer container)
    {
        boolean contentChanged = container instanceof com.chemical.container.SimpleChemicalContainer sc
                && sc.consumeDirty();
        double temp = container.getTemperature();
        boolean tempShift = Double.isNaN(matchedAtTemp) || Math.abs(temp - matchedAtTemp) >= 3.0;
        ticksSinceMatch++;
        if (matched == null || contentChanged || tempShift || ticksSinceMatch >= 60)
        {
            matched = findMatching();
            matchedAtTemp = temp;
            ticksSinceMatch = 0;
        }
        return matched;
    }

    private boolean execute(Reaction reaction)
    {
        IChemicalContainer container = host.getContainer();
        if ("filter".equals(reaction.op()))
            return runFiltration();
        if ("extract".equals(reaction.op()))
            return runExtraction();

        boolean ok = true;
        for (Reaction.Amount input : reaction.inputs())
            if (container.getMass(input.id()) < input.grams() - 1e-6) ok = false;
        for (Reaction.Amount catalyst : reaction.catalysts())
            if (container.getMass(catalyst.id()) < catalyst.grams() - 1e-6) ok = false;
        if (!ok) return false;

        for (Reaction.Amount input : reaction.inputs())
            container.extract(input.id(), input.grams());
        for (Reaction.Amount output : reaction.outputs())
            applyOutput(container, output);
        return true;
    }

    /** Moves every liquid into an adjacent vessel; solids stay behind. */
    private boolean runFiltration()
    {
        IChemicalContainer container = host.getContainer();
        IChemicalContainer neighbor = findNeighborVessel();
        if (neighbor == null || neighbor.getFreeVolume() <= 1e-6) return false;

        boolean hasSolid = container.getContents().keySet().stream()
                .map(SubstanceManager::getOrThrow)
                .anyMatch(s -> s.state() == SubstanceState.SOLID);
        boolean hasLiquid = container.getContents().keySet().stream()
                .map(SubstanceManager::getOrThrow)
                .anyMatch(s -> s.state() == SubstanceState.LIQUID);
        if (!hasSolid || !hasLiquid) return false;

        double moved = com.chemical.container.ContainerTransfer.move(container, neighbor, true);
        return moved > 0;
    }

    /** Moves every non-water liquid into an adjacent vessel (extraction). */
    private boolean runExtraction()
    {
        IChemicalContainer container = host.getContainer();
        IChemicalContainer neighbor = findNeighborVessel();
        if (neighbor == null || neighbor.getFreeVolume() <= 1e-6) return false;

        boolean hasExtractable = container.getContents().keySet().stream()
                .filter(id -> !"water".equals(id))
                .map(SubstanceManager::getOrThrow)
                .anyMatch(s -> s.state() == SubstanceState.LIQUID);
        boolean hasWater = container.getContents().containsKey("water");
        if (!hasExtractable || !hasWater) return false;

        double moved = 0;
        for (String id : new java.util.ArrayList<>(container.getContents().keySet()))
        {
            if ("water".equals(id)) continue;
            var s = SubstanceManager.getOrThrow(id);
            if (s.state() != SubstanceState.LIQUID) continue;
            moved += moveOne(container, neighbor, id);
        }
        return moved > 0;
    }

    private double moveOne(IChemicalContainer from, IChemicalContainer to, String id)
    {
        double free = to.getFreeVolume();
        if (free <= 1e-6) return 0;
        double perGram = SubstanceManager.getOrThrow(id).volumeOf(1.0);
        double take = Math.min(from.getMass(id), free / perGram);
        if (take <= 0) return 0;
        double got = from.extract(id, take);
        double leftover = to.insert(id, got);
        if (leftover > 0) from.insert(id, leftover);
        return got - leftover;
    }

    private void applyOutput(IChemicalContainer container, Reaction.Amount output)
    {
        Substance s = SubstanceManager.getOrThrow(output.id());
        switch (output.route())
        {
            case "leak" ->
            {
                if (s.state() == SubstanceState.GAS && container.isSealed())
                    container.insert(output.id(), output.grams());
                else
                    leak(s, output.grams());
            }
            case "neighbor" ->
            {
                IChemicalContainer neighbor = findNeighborVessel();
                if (neighbor != null && neighbor.getFreeVolume() >= s.volumeOf(output.grams()))
                    neighbor.insert(output.id(), output.grams());
                else if (s.state() == SubstanceState.GAS && !container.isSealed())
                    leak(s, output.grams());
                else
                    container.insert(output.id(), output.grams());
            }
            default ->
            {
                if (s.state() == SubstanceState.GAS && !container.isSealed())
                    leak(s, output.grams());
                else
                    container.insert(output.id(), output.grams());
            }
        }
    }

    /** Finds a vessel next to this one. */
    private IChemicalContainer findNeighborVessel()
    {
        Level level = host.getLevel();
        BlockPos pos = host.getBlockPos();
        if (level == null) return null;
        for (Direction dir : Direction.values())
        {
            BlockEntity be = level.getBlockEntity(pos.relative(dir));
            if (be instanceof com.chemical.blockentity.VesselBlockEntity vessel)
                return vessel.getContainer();
        }
        return null;
    }

    private void leak(Substance gas, double grams)
    {
        Level level = host.getLevel();
        BlockPos pos = host.getBlockPos();
        if (level == null || level.isClientSide) return;

        // gas collection: adjacent sealed gas containers catch what they can
        double remaining = grams;
        for (Direction dir : Direction.values())
        {
            if (remaining <= 1e-6) break;
            BlockEntity be = level.getBlockEntity(pos.relative(dir));
            if (!(be instanceof com.chemical.blockentity.VesselBlockEntity vessel)) continue;
            var type = vessel.getVesselType();
            boolean gasContainer = type != null && (type.hasFlag("GAS_CONTAINER")
                    || vessel.getContainer().isSealed());
            if (!gasContainer) continue;
            IChemicalContainer c = vessel.getContainer();
            if (c.getFreeVolume() <= 1e-6) continue;
            double fits = Math.min(remaining, c.getFreeVolume() / gas.volumeOf(1.0));
            double leftover = c.insert(gas.id(), fits);
            remaining -= (fits - leftover);
            vessel.setChanged();
        }
        if (remaining > 1e-6)
            GasEffects.leak(level, pos, gas, remaining);
    }

    private Reaction findMatching()
    {
        IChemicalContainer container = host.getContainer();
        for (Reaction r : ReactionRegistry.all())
        {
            boolean vesselOk = r.vesselFlags().isEmpty() || r.vesselFlags().stream().anyMatch(host::supports);
            if (!vesselOk) continue;
            if (container.getTemperature() < r.minTemperature()) continue;
            if (r.requiresHeat() && !host.isHeated()) continue;
            if (r.requiresStir() && !host.isStirring()) continue;
            if (r.requiresSealed() && !container.isSealed()) continue;

            if ("filter".equals(r.op()))
            {
                boolean hasSolid = container.getContents().keySet().stream()
                        .map(SubstanceManager::getOrThrow)
                        .anyMatch(s -> s.state() == SubstanceState.SOLID);
                boolean hasLiquid = container.getContents().keySet().stream()
                        .map(SubstanceManager::getOrThrow)
                        .anyMatch(s -> s.state() == SubstanceState.LIQUID);
                if (hasSolid && hasLiquid) return r;
                continue;
            }
            if ("extract".equals(r.op()))
            {
                boolean hasWater = container.getContents().containsKey("water");
                boolean hasOther = container.getContents().keySet().stream()
                        .filter(id -> !"water".equals(id))
                        .map(SubstanceManager::getOrThrow)
                        .anyMatch(s -> s.state() == SubstanceState.LIQUID);
                if (hasWater && hasOther) return r;
                continue;
            }

            boolean inputsOk = true;
            for (Reaction.Amount input : r.inputs())
                if (container.getMass(input.id()) < input.grams() - 1e-6) inputsOk = false;
            for (Reaction.Amount catalyst : r.catalysts())
                if (container.getMass(catalyst.id()) < catalyst.grams() - 1e-6) inputsOk = false;
            if (inputsOk) return r;
        }
        return null;
    }

    private void reset()
    {
        activeReaction = null;
        progress = 0;
        totalDuration = 0;
    }

    /** Gas leak visuals + hazards. Called server-side. */
    public static final class GasEffects
    {
        private GasEffects()
        {
        }

        public static void leak(Level level, BlockPos pos, Substance gas, double grams)
        {
            int particles = (int) Math.min(30, 5 + grams / 10);
            for (int i = 0; i < particles; i++)
            {
                double dx = level.random.nextDouble() * 0.6 - 0.3;
                double dz = level.random.nextDouble() * 0.6 - 0.3;
                level.addParticle(net.minecraft.core.particles.ParticleTypes.CLOUD,
                        pos.getX() + 0.5 + dx, pos.getY() + 1.0, pos.getZ() + 0.5 + dz,
                        dx * 0.2, 0.02 + level.random.nextDouble() * 0.03, dz * 0.2);
            }
            if (gas.hasFlag("toxic") || gas.hasFlag("corrosive"))
            {
                double radius = 4.0;
                for (var player : level.players())
                {
                    if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) < radius * radius)
                    {
                        player.hurt(level.damageSources().magic(), (float) Math.min(4.0, 1.0 + grams / 20));
                        if (gas.hasFlag("toxic") && level.random.nextInt(3) == 0)
                            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                                    net.minecraft.world.effect.MobEffects.POISON, 100, 0));
                    }
                }
            }
            else if (gas.hasFlag("flammable"))
            {
                for (int i = 0; i < particles; i++)
                    level.addParticle(net.minecraft.core.particles.ParticleTypes.FLAME,
                            pos.getX() + 0.5 + level.random.nextDouble() - 0.5,
                            pos.getY() + 1.0 + level.random.nextDouble() * 0.3,
                            pos.getZ() + 0.5 + level.random.nextDouble() - 0.5,
                            0, 0.01, 0);
            }
        }
    }
}
