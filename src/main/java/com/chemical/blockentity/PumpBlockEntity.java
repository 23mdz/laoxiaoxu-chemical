package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import com.chemical.block.PumpBlock;
import com.chemical.container.ContainerTransfer;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Pump block entity: an internal 1 L tank. EXTRACT mode pulls liquids/gases
 * from the vessel it faces and pushes them through the pipe network into any
 * INSERT-mode pump on the same network.
 */
public class PumpBlockEntity extends BlockEntity
{
    private final SimpleChemicalContainer tank = new SimpleChemicalContainer(1000);
    private int tickCounter;

    public PumpBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.PUMP_BLOCK_ENTITY.get(), pos, state);
    }

    public IChemicalContainer getTank()
    {
        return tank;
    }

    public static void tick(Level level, BlockPos pos, BlockState state, PumpBlockEntity pump)
    {
        if (level.isClientSide) return;
        if (++pump.tickCounter % 10 != 0) return;

        boolean extract = state.getValue(PumpBlock.EXTRACT);
        Direction facing = state.getValue(PumpBlock.FACING);

        if (level.getBlockEntity(pos.relative(facing)) instanceof VesselBlockEntity vessel)
        {
            IChemicalContainer v = vessel.getContainer();
            double moved;
            if (extract)
                moved = ContainerTransfer.move(v, pump.tank, true);
            else
                moved = ContainerTransfer.move(pump.tank, v, true);
            if (moved > 0) vessel.setChanged();
        }

        if (extract && !pump.tank.isEmpty())
        {
            for (BlockPos otherPos : PipeNetwork.findPumps(level, pos))
            {
                if (otherPos.equals(pos)) continue;
                if (!(level.getBlockEntity(otherPos) instanceof PumpBlockEntity other)) continue;
                if (level.getBlockState(otherPos).getValue(PumpBlock.EXTRACT)) continue;
                if (other.tank.getFreeVolume() <= 1e-6) continue;
                ContainerTransfer.move(pump.tank, other.tank, true);
                other.setChanged();
                if (pump.tank.isEmpty()) break;
            }
        }
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        if (tag.contains("tank")) tank.deserializeNBT(tag.getCompound("tank"));
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.put("tank", tank.serializeNBT());
    }
}
