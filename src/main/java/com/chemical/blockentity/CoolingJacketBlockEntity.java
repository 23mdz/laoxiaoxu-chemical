package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.IApparatusConfigurable;
import com.chemical.apparatus.PortType;
import com.chemical.apparatus.SealState;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cooling jacket (stage P0). A placeable block with six TUBE ports and a
 * 500 mL coolant buffer: a pump pushes water through it, and it continuously
 * removes heat from adjacent vessels while coolant remains. Water is consumed
 * (evaporated) proportionally to the removed heat, which makes coolant flow the
 * limiting factor for keeping a reaction inside its thermal window.
 */
public class CoolingJacketBlockEntity extends BlockEntity implements NetworkNode, IApparatusConfigurable
{
    public static final int COOLANT_ML = 500;
    /** Heat transfer coefficient, W per K between vessel and coolant. */
    public static final double UA_W_PER_K = 180.0;
    /** Tick duration in seconds. */
    private static final double DT = 0.05;

    private final SimpleChemicalContainer coolant = new SimpleChemicalContainer(COOLANT_ML);
    private int tickCounter;
    /** Recent coolant inflow in L/s (set by the network when it feeds this jacket). */
    private double coolantFlowLPerS;

    public CoolingJacketBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.COOLING_JACKET_BLOCK_ENTITY.get(), pos, state);
    }

    public IChemicalContainer getCoolant()
    {
        return coolant;
    }

    public double getCoolantFlowLPerS()
    {
        return coolantFlowLPerS;
    }

    /** Called by the flow pass when coolant enters; keeps the loop boundary fresh. */
    public void noteInflow(double millilitres, double sourceTemperatureC)
    {
        if (millilitres <= 0) return;
        coolantFlowLPerS = millilitres * 0.02; // mL per 50 ms tick -> L/s
        double mass = coolant.getMass("water");
        if (mass > 1e-9)
            coolant.setTemperature((coolant.getTemperature() * mass + sourceTemperatureC * millilitres)
                    / (mass + millilitres));
    }

    public static void tick(Level level, BlockPos pos, BlockState state, CoolingJacketBlockEntity jacket)
    {
        if (level.isClientSide) return;
        jacket.tickCounter++;
        jacket.coolantFlowLPerS *= 0.9;
        if (jacket.tickCounter % 2 == 0) jacket.exchangeHeat(level);
    }

    /** Removes heat from adjacent vessels; coolant is consumed as it evaporates. */
    private void exchangeHeat(Level level)
    {
        double water = coolant.getMass("water");
        if (water <= 1e-6) return;
        double coolantTemperature = coolant.getTemperature();
        for (Direction dir : Direction.values())
        {
            var pos = worldPosition.relative(dir);
            if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel)) continue;
            double vesselTemperature = vessel.getContainer().getTemperature();
            double heat = UA_W_PER_K * (vesselTemperature - coolantTemperature);
            if (heat <= 0) continue;
            double vesselCapacity = com.chemical.chemistry.EnergyBalance.heatCapacity(vessel.getContainer());
            double coolantCapacity = com.chemical.chemistry.EnergyBalance.heatCapacity(coolant);
            if (vesselCapacity <= 1e-9 || coolantCapacity <= 1e-9) continue;

            vessel.getContainer().setTemperature(Math.max(0.0, vesselTemperature - heat * DT / vesselCapacity));
            coolant.setTemperature(Math.min(99.0, coolantTemperature + heat * DT / coolantCapacity));
            double evaporated = Math.min(water, heat * DT / com.chemical.chemistry.ThermalModel.WATER_LATENT_HEAT_J_PER_G);
            if (evaporated > 0) coolant.extract("water", evaporated);
            vessel.setChanged();
            setChanged();
            water = coolant.getMass("water");
            if (water <= 1e-6) break;
        }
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
        return "jacket";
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
        // heat exchange runs on the block tick so it also works without a network
    }

    @Override
    public Map<String, String> getNodeState()
    {
        Map<String, String> state = new LinkedHashMap<>();
        state.put("coolant", String.format("%.0f mL %.1f C",
                coolant.getMass("water"), coolant.getTemperature()));
        return state;
    }

    @Override
    public boolean isNetworkActive()
    {
        return !coolant.isEmpty();
    }

    @Override
    public IChemicalContainer flowContainer()
    {
        return coolant;
    }

    @Override
    public InteractionResult configure(Level level, BlockPos pos, Player player, InteractionHand hand)
    {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        level.sendBlockUpdated(pos, getBlockState(), getBlockState(), 3);
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer,
                    new net.minecraft.world.SimpleMenuProvider(
                            (id, inv, p) -> new com.chemical.menu.StatusMenu(id, inv, pos),
                            Component.translatable("chemical.status.title")),
                    buf -> buf.writeBlockPos(pos));
        return InteractionResult.CONSUME;
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        tag.put("coolant", coolant.serializeNBT());
        tag.putDouble("flow", coolantFlowLPerS);
        return tag;
    }

    @Override
    public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
    }

    // -------------------------------------------------------------- persist ----

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        if (tag.contains("coolant")) coolant.deserializeNBT(tag.getCompound("coolant"));
        if (tag.contains("flow")) coolantFlowLPerS = tag.getDouble("flow");
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.put("coolant", coolant.serializeNBT());
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        if (level != null && !level.isClientSide)
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, worldPosition);
    }
}
