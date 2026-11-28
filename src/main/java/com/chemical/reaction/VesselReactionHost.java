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
        BlockState below = level.getBlockState(getBlockPos().below());

        if (flag.equals("HEATER"))
        {
            if (below.getBlock() instanceof HeatingMantleBlock)
                return com.chemical.blockentity.MachineSettingsBlockEntity.below(level, getBlockPos())
                        .map(com.chemical.blockentity.MachineSettingsBlockEntity::isHeating).orElse(true);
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
}
