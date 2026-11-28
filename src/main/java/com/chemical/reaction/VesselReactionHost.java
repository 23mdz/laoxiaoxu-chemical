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
        return vessel.getContainer().getTemperature() > 60;
    }

    @Override
    public boolean isStirring()
    {
        return vessel.isStirredByMachine();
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

    @Override
    public double heaterPowerWatts()
    {
        Level level = getLevel();
        if (level == null) return 0;
        return com.chemical.blockentity.MachineSettingsBlockEntity.below(level, getBlockPos())
                .map(machine -> (double) machine.getPowerWatts()).orElse(0.0);
    }

    @Override
    public double coolantTemperatureK()
    {
        var jacket = adjacentJacket();
        return jacket == null ? 293.15 : jacket.getCoolant().getTemperature() + 273.15;
    }

    @Override
    public double coolantFlowLPerS()
    {
        var jacket = adjacentJacket();
        return jacket == null ? 0.0 : jacket.getCoolantFlowLPerS();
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
