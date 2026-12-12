package com.chemical.reaction;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.block.HeatingMantleBlock;
import com.chemical.block.MagneticStirrerBlock;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.IChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Reaction-engine view of a {@link VesselBlockEntity}: resolves the flags a
 * vessel supports from its apparatus type, its mounted attachments and the
 * machines below it (heating mantle, magnetic stirrer, lit alcohol lamp).
 */
public final class VesselReactionHost implements ReactionEngine.Host
{
    private final VesselBlockEntity vessel;

    public VesselReactionHost(VesselBlockEntity vessel)
    {
        this.vessel = vessel;
    }

    @Override
    public IChemicalContainer getContainer()
    {
        return vessel.getContainer();
    }

    @Override
    public Level getLevel()
    {
        return vessel.getLevel();
    }

    @Override
    public BlockPos getBlockPos()
    {
        return vessel.getBlockPos();
    }

    /** V2.1: the shell material is resolved from the placed apparatus id. */
    @Override
    public String apparatusId()
    {
        return vessel.getApparatusId();
    }

    @Override
    public boolean supports(String flag)
    {
        Level level = getLevel();
        if (level == null) return false;

        // stage 3: a vessel with a condenser/column + adjacent receiver uses the
        // continuous network path instead of the one-shot unit-operation reaction
        if (flag.equals("NETWORK_DISTILL"))
            return com.chemical.apparatus.network.nodes.DistillationNode.isNetworkDistilling(vessel);
        if (flag.equals("NETWORK_FILTER"))
            return com.chemical.apparatus.network.nodes.FilterNode.isNetworkFiltering(vessel);
        if (flag.equals("NETWORK_SEPARATE"))
            return com.chemical.apparatus.network.nodes.SeparatorNode.isNetworkSeparating(vessel);

        BlockState below = level.getBlockState(getBlockPos().below());

        if (flag.equals("HEATER"))
        {
            if (below.getBlock() instanceof HeatingMantleBlock
                    || below.getBlock() instanceof MagneticStirrerBlock)
                return vessel.isHeatedByMachine();
            if (level.getBlockEntity(getBlockPos().below()) instanceof VesselBlockEntity heater)
                return heater.isAlcoholLamp() && heater.isLampHeated() && heater.hasFuel();
            return vessel.isLampHeated();
        }
        if (flag.equals("STIRRER") && below.getBlock() instanceof MagneticStirrerBlock)
            return true;

        var type = vessel.getVesselType();
        if (type != null && type.hasFlag(flag)) return true;
        for (String attachment : vessel.getAttachments())
            if (ApparatusRegistry.get(attachment).map(a -> a.hasFlag(flag)).orElse(false))
                return true;
        return false;
    }

    @Override
    public boolean isHeated()
    {
        // "requires_heat" means a mantle / hotplate / lamp is actually running,
        // not that the liquid happens to be warm from an earlier exotherm
        return vessel.hasExternalHeatSource();
    }

    @Override
    public boolean isStirring()
    {
        return vessel.isStirredByMachine();
    }

    @Override
    public boolean sandboxEnabled()
    {
        return vessel.isSandboxEnabled();
    }

    @Override
    public IChemicalContainer dosingSource()
    {
        return vessel.hasDosingFunnel() ? vessel.getDosingBuffer() : null;
    }

    @Override
    public double doseMlPerTick()
    {
        return vessel.getDoseMlPerTick();
    }

    /**
     * Effective heater power for the ODE kernel. An explicit power slider wins;
     * a target temperature is turned into a proportional controller so an ODE
     * vessel inside a mantle still reaches its set point (the block-side thermal
     * model is disabled while the kernel integrates, so this is the only path).
     * Redstone control is applied through the machine's effective values, so a
     * switch with signal 0 really means "heater off" in the ODE path too.
     */
    @Override
    public double heaterPowerWatts()
    {
        Level level = getLevel();
        if (level == null) return 0;
        var machine = com.chemical.blockentity.MachineSettingsBlockEntity.below(level, getBlockPos());
        if (machine.isPresent())
        {
            int explicit = machine.get().effectivePowerWatts();
            if (explicit > 0) return explicit;
            if (machine.get().isHeatingActive())
            {
                double target = machine.get().effectiveTargetTemperature();
                double current = vessel.getContainer().getTemperature();
                if (current < target - 0.5)
                    return Math.min(2000.0, 40.0 * (target - current));
            }
            return 0;
        }
        // an alcohol lamp (below or the vessel itself) is a fixed heat source
        return vessel.hasExternalHeatSource() ? 300.0 : 0.0;
    }

    @Override
    public double coolantTemperatureK()
    {
        var jacket = adjacentJacket();
        return jacket == null ? com.chemical.ChemConstants.STANDARD_TEMPERATURE_K
                : jacket.getCoolant().getTemperature() + com.chemical.ChemConstants.KELVIN_OFFSET;
    }

    @Override
    public double coolantFlowLPerS()
    {
        var jacket = adjacentJacket();
        return jacket == null ? 0.0 : jacket.getCoolantFlowLPerS();
    }

    /**
     * Extra pressure from an adjacent compressor (kPa). Kept for hosts and
     * tests that want the vessel-side value; the ODE kernel reads the same
     * number from the container (the compressor writes it there), so no extra
     * plumbing is needed in {@link ReactionEngine}.
     */
    public double pressureBoostKpa()
    {
        return vessel.getContainer().getPressureBoostKpa();
    }

    private com.chemical.blockentity.CoolingJacketBlockEntity adjacentJacket()
    {
        Level level = getLevel();
        if (level == null) return null;
        for (var dir : net.minecraft.core.Direction.values())
            if (level.getBlockEntity(getBlockPos().relative(dir))
                    instanceof com.chemical.blockentity.CoolingJacketBlockEntity jacket) return jacket;
        return null;
    }

    /** Highest condenser efficiency among mounted condenser/column attachments (0 = none). */
    @Override
    public double condenserEfficiency()
    {
        double best = 0.0;
        for (String id : vessel.getAttachments())
        {
            var type = ApparatusRegistry.get(id).orElse(null);
            if (type == null) continue;
            String shape = type.shape();
            if ("condenser".equals(shape) || "column".equals(shape))
                best = Math.max(best, type.condensingEfficiency());
        }
        return best;
    }
}
