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
            boolean pushed = false;
            var network = PipeNetwork.scan(level, pos);
            for (var entry : network.entrySet())
            {
                BlockPos otherPos = entry.getKey();
                if (otherPos.equals(pos)) continue;
                if (!(level.getBlockEntity(otherPos) instanceof PumpBlockEntity other)) continue;
                if (level.getBlockState(otherPos).getValue(PumpBlock.EXTRACT)) continue;
                if (other.tank.getFreeVolume() <= 1e-6) continue;
                ContainerTransfer.move(pump.tank, other.tank, true);
                other.setChanged();
                pushed = true;
                if (pump.tank.isEmpty()) break;
            }
            if (!pushed)
            {
                // pressure dead-end: fluid slowly escapes from any open pipe end
                if (pump.tickCounter % 30 == 0)
                {
                    for (BlockPos end : PipeNetwork.openEnds(level, pos))
                    {
                        if (pump.tank.isEmpty()) break;
                        pump.tank.extract(pump.tank.getContents().keySet().iterator().next(), 1.0);
                        level.addParticle(net.minecraft.core.particles.ParticleTypes.DRIPPING_WATER,
                                end.getX() + 0.5, end.getY() - 0.4, end.getZ() + 0.5, 0, -0.05, 0);
                    }
                }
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
