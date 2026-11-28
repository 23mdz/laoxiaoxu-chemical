package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import com.chemical.block.PumpBlock;
import com.chemical.container.ContainerTransfer;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.PortType;
import com.chemical.apparatus.SealState;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.apparatus.network.NetworkScheduler;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
public class PumpBlockEntity extends BlockEntity implements NetworkNode,
        com.chemical.apparatus.IApparatusConfigurable
{
    /** Default pump speed when no machine below sets one. */
    public static final int DEFAULT_RPM = 300;
    /** Flow budget at {@link #DEFAULT_RPM}, in mL per network tick. */
    public static final double BASE_ML_PER_TICK = 50.0;

    private final com.chemical.container.WaterTank tank = new com.chemical.container.WaterTank(1000);
    private int tickCounter;
    /** Speed used when no machine below provides one (NBT persisted). */
    private int speedRpm = DEFAULT_RPM;

    public PumpBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.PUMP_BLOCK_ENTITY.get(), pos, state);
    }

    public IChemicalContainer getTank()
    {
        return tank;
    }

    /**
     * Fills the tank from one water bucket: exactly 1000 mL when the tank is
     * empty. Returns false when less than 999 mL are free, so the caller can
     * keep the bucket instead of wasting it.
     */
    public boolean fillFromWaterBucket()
    {
        if (tank.getFreeVolume() < 999.0) return false;
        tank.insert("water", 1000.0);
        setChanged();
        return true;
    }

    /** Speed in RPM: a machine below overrides the built-in setting. */
    public int getSpeedRpm()
    {
        if (level != null)
        {
            var machine = MachineSettingsBlockEntity.below(level, worldPosition);
            if (machine.isPresent() && machine.get().getRpm() > 0) return machine.get().getRpm();
        }
        return speedRpm;
    }

    public void setSpeedRpm(int rpm)
    {
        int clamped = Math.max(0, Math.min(1200, rpm));
        if (clamped == speedRpm) return;
        speedRpm = clamped;
        setChanged();
    }

    /** Liquid budget for the network flow pass, scaled by RPM. */
    public double transferBudgetMl()
    {
        return Math.min(400.0, BASE_ML_PER_TICK * getSpeedRpm() / (double) DEFAULT_RPM);
    }

    public static void tick(Level level, BlockPos pos, BlockState state, PumpBlockEntity pump)
    {
        if (level.isClientSide) return;
        if (++pump.tickCounter % 10 != 0) return;

        boolean extract = state.getValue(PumpBlock.EXTRACT);
        double budget = pump.transferBudgetMl() * 2.0;
        // water-only self-priming: standing next to water slowly fills the tank
        if (pump.tank.getFreeVolume() > 1e-6)
        {
            for (Direction dir : Direction.values())
            {
                var fluid = level.getBlockState(pos.relative(dir)).getFluidState();
                if (fluid.is(net.minecraft.tags.FluidTags.WATER))
                {
                    pump.tank.insert("water", Math.min(20.0, pump.tank.getFreeVolume()));
                    pump.setChanged();
                    break;
                }
            }
        }
        for (Direction dir : Direction.values())
        {
            if (budget <= 1e-9) break;
            var pos2 = pos.relative(dir);
            if (!(level.getBlockEntity(pos2) instanceof VesselBlockEntity vessel)) continue;
            IChemicalContainer v = vessel.getContainer();
            double moved = extract
                    ? moveLimited(v, pump.tank, budget)
                    : moveLimited(pump.tank, v, budget);
            if (moved > 1e-9)
            {
                budget -= moved;
                vessel.setChanged();
                pump.setChanged();
            }
        }
    }

    /** Moves any substance up to {@code maxGrams}, mass conserving. */
    private static double moveLimited(IChemicalContainer from, IChemicalContainer to, double maxGrams)
    {
        double moved = 0;
        for (String id : new ArrayList<>(from.getContents().keySet()))
        {
            if (moved >= maxGrams) break;
            double budget = Math.min(maxGrams - moved, from.getMass(id));
            if (budget <= 1e-9) continue;
            double taken = from.extract(id, budget);
            double leftover = to.insert(id, taken);
            if (leftover > 1e-9) from.insert(id, leftover);
            moved += taken - leftover;
        }
        return moved;
    }

    @Override
    public net.minecraft.world.InteractionResult configure(net.minecraft.world.level.Level level,
                                                          BlockPos pos,
                                                          net.minecraft.world.entity.player.Player player,
                                                          net.minecraft.world.InteractionHand hand)
    {
        if (level.isClientSide) return net.minecraft.world.InteractionResult.SUCCESS;
        level.sendBlockUpdated(pos, getBlockState(), getBlockState(), 3);
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer,
                    new net.minecraft.world.SimpleMenuProvider(
                            (id, inv, p) -> new com.chemical.menu.StatusMenu(id, inv, pos),
                            net.minecraft.network.chat.Component.translatable("chemical.status.title")),
                    buf -> buf.writeBlockPos(pos));
        return net.minecraft.world.InteractionResult.CONSUME;
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        tag.put("tank", tank.serializeNBT());
        tag.putInt("speed_rpm", speedRpm);
        return tag;
    }

    @Override
    public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
    }

    // ------------------------------------------------------- network node ----

    @Override
    public BlockPos getNodePos()
    {
        return worldPosition;
    }

    @Override
    public Level getNodeLevel()
    {
        return level;
    }

    @Override
    public String getNodeKind()
    {
        return "pump";
    }

    @Override
    public List<NetworkPort> getPorts()
    {
        List<NetworkPort> ports = new ArrayList<>(6);
        if (level == null) return ports;
        for (Direction dir : Direction.values())
        {
            var next = level.getBlockState(worldPosition.relative(dir));
            boolean connects = next.getBlock() instanceof com.chemical.block.PipeBlock
                    || next.getBlock() instanceof com.chemical.block.PumpBlock
                    || next.getBlock() instanceof com.chemical.block.VesselBlock
                    || next.getBlock() instanceof com.chemical.block.CoolingJacketBlock;
            ports.add(NetworkPort.of(dir, PortType.TUBE, SealState.OPEN, connects));
        }
        return ports;
    }

    @Override
    public void onNetworkTick(ApparatusNetwork network)
    {
        // stage 1 keeps the existing pump tick untouched
    }

    @Override
    public Map<String, String> getNodeState()
    {
        Map<String, String> state = new LinkedHashMap<>();
        state.put("tank", tank.getContents().isEmpty() ? "empty" : tank.getContents().toString());
        state.put("extract", Boolean.toString(level != null && level.getBlockState(worldPosition)
                .getValue(PumpBlock.EXTRACT)));
        return state;
    }

    @Override
    public com.chemical.container.IChemicalContainer flowContainer()
    {
        return tank;
    }

    @Override
    public boolean isNetworkActive()
    {
        return !tank.isEmpty()
                || (level != null && level.getBlockState(worldPosition).getValue(PumpBlock.EXTRACT));
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        if (level != null && !level.isClientSide)
            NetworkScheduler.invalidate(level, worldPosition);
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        if (tag.contains("tank")) tank.deserializeNBT(tag.getCompound("tank"));
        if (tag.contains("speed_rpm")) speedRpm = tag.getInt("speed_rpm");
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.put("tank", tank.serializeNBT());
        tag.putInt("speed_rpm", speedRpm);
    }
}
