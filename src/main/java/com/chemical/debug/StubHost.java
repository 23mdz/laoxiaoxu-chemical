package com.chemical.debug;

import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.ReactionEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.Set;

/**
 * Reaction-engine host used by the headless self-tests: a plain container
 * plus a flag set, with no world behind it. The thermal scenario knobs are
 * exposed as chainable setters so a test can describe a cooling jacket, a
 * dropping funnel or an explicit heater without a world.
 */
public final class StubHost implements ReactionEngine.Host
{
    public final SimpleChemicalContainer container;
    public final Set<String> flags;
    public IChemicalContainer neighbor;
    public boolean heated = true;
    public boolean stirring = false;
    public double condenserEfficiency = 0.0;
    /** Explicit heater power fed to the ODE kernel, W. */
    public double heaterPowerWatts = 0.0;
    /** Coolant inlet temperature fed to the ODE kernel, K. */
    public double coolantTemperatureK = 293.15;
    /** Coolant flow fed to the ODE kernel, L/s. */
    public double coolantFlowLPerS = 0.0;
    /** Dropping-funnel reservoir, or null when no funnel is mounted. */
    public IChemicalContainer dosingSource = null;
    /** Dropping-funnel rate in mL per game tick. */
    public double doseMlPerTick = 0.0;

    public StubHost(SimpleChemicalContainer container, Set<String> flags)
    {
        this.container = container;
        this.flags = flags;
    }

    public StubHost withStirring(boolean value)
    {
        this.stirring = value;
        return this;
    }

    public StubHost withHeated(boolean value)
    {
        this.heated = value;
        return this;
    }

    public StubHost withNeighbor(IChemicalContainer container)
    {
        this.neighbor = container;
        return this;
    }

    public StubHost withCondenserEfficiency(double value)
    {
        this.condenserEfficiency = value;
        return this;
    }

    public StubHost withHeaterPower(double watts)
    {
        this.heaterPowerWatts = Math.max(0.0, watts);
        return this;
    }

    public StubHost withCoolantTemperature(double kelvin)
    {
        this.coolantTemperatureK = kelvin;
        return this;
    }

    public StubHost withCoolantFlow(double litresPerSecond)
    {
        this.coolantFlowLPerS = Math.max(0.0, litresPerSecond);
        return this;
    }

    public StubHost withDosingSource(IChemicalContainer source)
    {
        this.dosingSource = source;
        return this;
    }

    public StubHost withDoseMlPerTick(double millilitresPerTick)
    {
        this.doseMlPerTick = Math.max(0.0, millilitresPerTick);
        return this;
    }

    public ReactionEngine engine()
    {
        return new ReactionEngine(this);
    }

    /** Runs the engine for a number of ticks. */
    public void run(ReactionEngine engine, int ticks)
    {
        for (int i = 0; i < ticks; i++) engine.tick();
    }

    @Override
    public IChemicalContainer getContainer()
    {
        return container;
    }

    @Override
    public Level getLevel()
    {
        return null;
    }

    @Override
    public BlockPos getBlockPos()
    {
        return BlockPos.ZERO;
    }

    @Override
    public boolean supports(String flag)
    {
        return flags.contains(flag);
    }

    @Override
    public boolean isHeated()
    {
        return heated;
    }

    @Override
    public boolean isStirring()
    {
        return stirring;
    }

    @Override
    public IChemicalContainer neighborContainer()
    {
        return neighbor;
    }

    @Override
    public double condenserEfficiency()
    {
        return condenserEfficiency;
    }

    @Override
    public double heaterPowerWatts()
    {
        return heaterPowerWatts;
    }

    @Override
    public double coolantTemperatureK()
    {
        return coolantTemperatureK;
    }

    @Override
    public double coolantFlowLPerS()
    {
        return coolantFlowLPerS;
    }

    @Override
    public IChemicalContainer dosingSource()
    {
        return dosingSource;
    }

    @Override
    public double doseMlPerTick()
    {
        return doseMlPerTick;
    }
}
