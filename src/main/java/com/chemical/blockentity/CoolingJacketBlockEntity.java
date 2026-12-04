package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.IApparatusConfigurable;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.apparatus.network.NetworkPorts;
import com.chemical.apparatus.network.NodeKind;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cooling jacket (stage P0). A placeable block with six TUBE ports and a
 * 500 mL coolant buffer: a pump pushes water through it, and it continuously
 * removes heat from adjacent vessels while coolant remains. Water is not
 * consumed; the warm coolant leaves through the same through-flow that feeds
 * the jacket, so coolant circulation is the limiting factor for keeping a
 * reaction inside its thermal window.
 */
public class CoolingJacketBlockEntity extends BlockEntity implements NetworkNode, IApparatusConfigurable
{
    public static final int COOLANT_ML = 500;
    /** Heat transfer coefficient, W per K between vessel and coolant. */
    public static final double UA_W_PER_K = 180.0;
    /** Tick duration in seconds. */
    private static final double DT = com.chemical.ChemConstants.TICK_SECONDS;
    /** Coolant is not allowed to boil in the simplified model. */
    public static final double MAX_COOLANT_C = 99.0;

    private final SimpleChemicalContainer coolant = new SimpleChemicalContainer(COOLANT_ML);
    private int tickCounter;
    /** Recent coolant inflow in L/s (set by the network when it feeds this jacket). */
    private double coolantFlowLPerS;
    /** Last coolant temperature that was written to disk (dirty latch). */
    private double lastPersistedTemperature = 20.0;
    /** Last snapshot pushed to clients (dashboard sync). */
    private int lastSyncSignature;

    public CoolingJacketBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.COOLING_JACKET_BLOCK_ENTITY.get(), pos, state);
    }

    public IChemicalContainer getCoolant()
    {
        return coolant;
    }

    /** Coolant NBT for the dropped jacket item (so breaking it is not a loss). */
    public CompoundTag saveCoolant()
    {
        return coolant.serializeNBT();
    }

    public void loadFromItem(CompoundTag tag)
    {
        if (tag != null)
        {
            coolant.deserializeNBT(tag);
            lastPersistedTemperature = coolant.getTemperature();
        }
    }

    public double getCoolantFlowLPerS()
    {
        return coolantFlowLPerS;
    }

    /**
     * Called by the flow pass when coolant enters. The coolant temperature is
     * blended by the network pass; this only keeps the dashboard flow figure.
     */
    public void noteInflow(double millilitres)
    {
        if (millilitres <= 0) return;
        coolantFlowLPerS = millilitres * 0.02; // mL per 50 ms tick -> L/s
    }

    public static void tick(Level level, BlockPos pos, BlockState state, CoolingJacketBlockEntity jacket)
    {
        if (level.isClientSide) return;
        jacket.tickCounter++;
        jacket.coolantFlowLPerS *= 0.9;
        jacket.updatePumpCirculation(level);
        jacket.exchangeHeat(level);
        if (jacket.tickCounter % 20 == 0)
        {
            int signature = jacket.stateSignature();
            if (signature != jacket.lastSyncSignature)
            {
                jacket.lastSyncSignature = signature;
                level.sendBlockUpdated(pos, state, state, 3);
            }
        }
    }

    private int stateSignature()
    {
        return (int) Math.round(coolant.getMass("water") * 10.0)
                ^ (int) Math.round(coolant.getTemperature() * 2.0)
                ^ (int) Math.round(coolantFlowLPerS * 100.0);
    }

    /**
     * Removes heat from adjacent vessels every tick. The joules actually moved
     * are bounded by the coolant's remaining capacity up to
     * {@link #MAX_COOLANT_C}, so boiling coolant can no longer cool for free.
     */
    private void exchangeHeat(Level level)
    {
        double water = coolant.getMass("water");
        if (water <= 1e-6) return;
        double coolantTemperature = coolant.getTemperature();
        if (coolantTemperature >= MAX_COOLANT_C - 1e-3) return;
        double coolantCapacity = com.chemical.chemistry.EnergyBalance.heatCapacity(coolant);
        if (coolantCapacity <= 1e-9) return;
        for (Direction dir : Direction.values())
        {
            var pos = worldPosition.relative(dir);
            if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel)) continue;
            // an ODE reaction takes the coolant as a kernel boundary condition;
            // exchanging heat here as well cooled the vessel twice
            if (vessel.getEngine().isOdeActive()) continue;
            double vesselTemperature = vessel.getContainer().getTemperature();
            double heat = UA_W_PER_K * (vesselTemperature - coolantTemperature);
            if (heat <= 0) continue;
            double vesselCapacity = com.chemical.chemistry.EnergyBalance.heatCapacity(vessel.getContainer());
            if (vesselCapacity <= 1e-9) continue;
            double joules = Math.min(heat * DT, (MAX_COOLANT_C - coolantTemperature) * coolantCapacity);
            if (joules <= 1e-9) break;
            vessel.getContainer().setTemperature(Math.max(0.0, vesselTemperature - joules / vesselCapacity));
            coolant.setTemperature(coolantTemperature + joules / coolantCapacity);
            coolantTemperature = coolant.getTemperature();
            // the vessel's own tick pushes its state; only latch the jacket
            if (Math.abs(coolantTemperature - lastPersistedTemperature) >= 0.5)
            {
                lastPersistedTemperature = coolantTemperature;
                setChanged();
            }
        }
    }

    /**
     * A running pump next to the jacket circulates the coolant even when the
     * player never wires up a tube network (and even in the default EXTRACT
     * mode, where the pump would otherwise just drain the jacket). The jacket
     * keeps its own coolant mass; the pump tank only supplies fresh, cold
     * makeup water whose heat is blended into the jacket by mass, so the
     * coolant actually returns to the pump-side tank temperature instead of
     * warming up until it stops cooling. Flow and temperature never subtract
     * from the network inflow figure: the higher of the two wins.
     */
    private void updatePumpCirculation(Level level)
    {
        if (coolant.getMass("water") <= 1e-6) return;
        boolean exchanged = false;
        for (Direction dir : Direction.values())
        {
            if (!(level.getBlockEntity(worldPosition.relative(dir)) instanceof PumpBlockEntity pump)) continue;
            // redstone-controlled pumps must drive the jacket loop with their
            // effective speed, not the configured one (P2-E2)
            int rpm = pump.effectiveSpeedRpm();
            if (rpm <= 0) continue;
            // a 300 RPM pump drives the nominal 2 L/s jacket loop
            coolantFlowLPerS = Math.max(coolantFlowLPerS, Math.min(2.0, rpm * 2.0 / 300.0));
            if (exchanged) continue;
            IChemicalContainer tank = pump.getTank();
            double tankWater = tank.getMass("water");
            if (tankWater <= 1e-6) continue;
            double got = tank.extract("water", Math.min(10.0, tankWater));
            if (got <= 1e-9) continue;
            exchanged = true;
            // replace the removed amount thermally, not volumetrically: the
            // jacket stays at its own fill level (a real loop is closed)
            double coolantMass = coolant.getMass("water");
            double coolantTemperature = coolant.getTemperature();
            coolant.setTemperature((coolantTemperature * coolantMass
                    + tank.getTemperature() * got) / (coolantMass + got));
            setChanged();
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
        return NodeKind.JACKET.label();
    }

    @Override
    public NodeKind kind()
    {
        return NodeKind.JACKET;
    }

    @Override
    public List<NetworkPort> getPorts()
    {
        return NetworkPorts.tubeFaces(level, worldPosition);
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
        lastPersistedTemperature = coolant.getTemperature();
        lastSyncSignature = stateSignature();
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
