package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.IChemicalContainer;
import com.chemical.chemistry.SubstanceManager;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Optional;

/**
 * Runs data-driven reactions inside a vessel. One reaction at a time.
 * The host supplies the container, environment facts (heat, stir, flags)
 * and a place where gases escape to when the vessel is not sealed.
 */
public class ReactionEngine
{
    /** World-facing side of the vessel. */
    public interface Host
    {
        IChemicalContainer getContainer();

        Level getLevel();

        BlockPos getBlockPos();

        /** True when the host supports this flag (apparatus flag / heating mantle...). */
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
            return Optional.empty();
        }

        Reaction reaction = findMatching();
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

        // consume inputs, produce outputs
        boolean ok = true;
        for (Reaction.Amount input : reaction.inputs())
        {
            if (container.getMass(input.id()) < input.grams() - 1e-6) ok = false;
        }
        for (Reaction.Amount catalyst : reaction.catalysts())
        {
            if (container.getMass(catalyst.id()) < catalyst.grams() - 1e-6) ok = false;
        }
        if (ok)
        {
            for (Reaction.Amount input : reaction.inputs())
                container.extract(input.id(), input.grams());
            for (Reaction.Amount output : reaction.outputs())
                applyOutput(container, output);
        }
        reset();
        return ok ? Optional.of(reaction) : Optional.empty();
    }

    private void applyOutput(IChemicalContainer container, Reaction.Amount output)
    {
        Substance s = SubstanceManager.getOrThrow(output.id());
        if (s.state() == SubstanceState.GAS && !container.isSealed())
        {
            // gas escapes: leak into the world with effects
            leak(s, output.grams());
            return;
        }
        container.insert(output.id(), output.grams());
    }

    private void leak(Substance gas, double grams)
    {
        Level level = host.getLevel();
        BlockPos pos = host.getBlockPos();
        if (level == null || level.isClientSide) return;
        GasEffects.leak(level, pos, gas, grams);
    }

    private Reaction findMatching()
    {
        IChemicalContainer container = host.getContainer();
        for (Reaction r : ReactionRegistry.all())
        {
            boolean vesselOk = r.vesselFlags().isEmpty() || r.vesselFlags().stream().anyMatch(host::supports);
            if (!vesselOk) continue;
            if (host.getContainer().getTemperature() < r.minTemperature()) continue;
            if (r.requiresHeat() && !host.isHeated()) continue;
            if (r.requiresStir() && !host.isStirring()) continue;
            if (r.requiresSealed() && !container.isSealed()) continue;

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

    /** Gas leak visuals + hazards. Called server-side; effects must be world-facing. */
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
            // hazard effects for nearby players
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
