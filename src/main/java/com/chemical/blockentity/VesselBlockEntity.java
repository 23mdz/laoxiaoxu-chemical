package com.chemical.blockentity;

import com.chemical.block.VesselBlock;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.ReactionEngine;
import com.chemical.reaction.VesselReactionHost;
import com.chemical.apparatus.PortRegistry;
import com.chemical.apparatus.PortType;
import com.chemical.apparatus.SealState;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.apparatus.network.NetworkScheduler;
import net.minecraft.core.Direction;
import java.util.LinkedHashMap;
import java.util.Map;
import com.chemical.ChemicalRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A placed piece of apparatus: stores its {@link SimpleChemicalContainer},
 * mounted attachments, temperature and runs the {@link ReactionEngine}.
 *
 * <p>Temperature converges towards 250 C when a heat source is present
 * (heating mantle below, a lit alcohol lamp below, or the vessel itself
 * acting as a lit alcohol lamp) and cools back to 20 C otherwise. An
 * alcohol-lamp vessel burns ethanol as fuel while lit.</p>
 */
public class VesselBlockEntity extends BlockEntity implements NetworkNode,
        com.chemical.apparatus.IApparatusConfigurable
{
    public static final double ROOM_TEMPERATURE = 20.0;
    public static final double HEATING_TEMPERATURE = 250.0;

    private final SimpleChemicalContainer container = new SimpleChemicalContainer(500);
    private final SimpleChemicalContainer dosingBuffer = new SimpleChemicalContainer(500);
    private double doseMlPerTick = 5.0;
    private final ReactionEngine engine = new ReactionEngine(new VesselReactionHost(this));
    /** Snapshot fields for the reactor panel (synced from the server). */
    private double simDTdt;
    private String simMain = "";
    private String simPhase = "";
    private final java.util.List<String> simEntryIds = new java.util.ArrayList<>();
    private final java.util.List<Double> simEntryMoles = new java.util.ArrayList<>();
    private final java.util.List<String> simRateIds = new java.util.ArrayList<>();
    private final java.util.List<Double> simRates = new java.util.ArrayList<>();
    private double simFunnelMl;
    private double simFunnelDose;
    private double simCoolantTempC;
    private double simCoolantFlow;
    /** Set once if the engine throws, so the log is not spammed every tick. */
    private boolean engineFaultLogged;
    /** Signature of the last snapshot sent to clients (incremental sync, stage 6). */
    private int lastSyncSignature;
    /** Number of snapshots sent (self-test/diagnostics). */
    private int syncCount;
    private final List<String> attachments = new ArrayList<>();
    private String apparatusId = "";
    private int tickCounter;
    private boolean lampLit;
    /** Deferred chunk-sync flag: sync at most every 20 ticks. */
    private boolean needsSync;

    /** Requests a chunk save/packet, throttled by the ticker. */
    /** Marks the vessel for the next incremental snapshot (commands/self-tests). */
    public void requestSync()
    {
        markForSync();
    }

    private void markForSync()
    {
        needsSync = true;
    }

    public VesselBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.VESSEL_BLOCK_ENTITY.get(), pos, state);
        container.setSealed(false);
    }

    // ------------------------------------------------------------- access ----

    public IChemicalContainer getDosingBuffer()
    {
        return dosingBuffer;
    }

    /** True when a dropping / pressure-equalising funnel is mounted. */
    public boolean hasDosingFunnel()
    {
        for (String attachment : attachments)
            if ("drop_funnel".equals(attachment) || "pressure_equalizing_funnel".equals(attachment))
                return true;
        return false;
    }

    public double getDoseMlPerTick()
    {
        return doseMlPerTick;
    }

    public void setDoseMlPerTick(double value)
    {
        doseMlPerTick = Math.max(0.0, Math.min(50.0, value));
        setChanged();
    }

    /** Moves up to the configured rate from the funnel reservoir into the vessel. */
    private void doseTick()
    {
        if (engine.isOdeActive()) return; // the ODE adapter injects the funnel as a source term
        if (doseMlPerTick <= 0 || dosingBuffer.isEmpty() || !hasDosingFunnel()) return;
        double budget = doseMlPerTick;
        boolean moved = false;
        for (String id : new ArrayList<>(dosingBuffer.getContents().keySet()))
        {
            if (budget <= 1e-9) break;
            double grams = Math.min(budget, dosingBuffer.getMass(id));
            if (grams <= 1e-9) continue;
            double got = com.chemical.chemistry.FluidTransport.move(dosingBuffer, container, id, grams);
            if (got > 1e-9)
            {
                budget -= got;
                moved = true;
            }
        }
        if (moved) markForSync();
    }

    public IChemicalContainer getContainer()
    {
        return container;
    }

    public ReactionEngine getEngine()
    {
        return engine;
    }

    public com.chemical.apparatus.ApparatusType getVesselType()
    {
        String id = apparatusId;
        if (id.isEmpty())
            id = getBlockState().getBlock().getDescriptionId().replace("block.chemical.", "");
        return com.chemical.apparatus.ApparatusRegistry.get(id).orElse(null);
    }

    public String getApparatusId()
    {
        return apparatusId;
    }

    /** Substance ids currently held that no longer exist in the registry. */
    public List<String> missingContentIds()
    {
        List<String> missing = new ArrayList<>();
        for (String id : container.getContents().keySet())
            if (com.chemical.chemistry.SubstanceManager.get(id).isEmpty()) missing.add(id);
        return missing;
    }

    public boolean hasMissingContent()
    {
        return !missingContentIds().isEmpty();
    }

    /** Removes substances whose definition was deleted; returns how many ids were cleared. */
    public int clearMissingContent()
    {
        List<String> missing = missingContentIds();
        for (String id : missing)
            container.extract(id, container.getMass(id));
        if (!missing.isEmpty())
        {
            setChanged();
            markForSync();
        }
        return missing.size();
    }

    public double getSimDTdt()
    {
        return simDTdt;
    }

    public String getSimMain()
    {
        return simMain;
    }

    public String getSimPhase()
    {
        return simPhase;
    }

    public java.util.List<String> getSimEntryIds()
    {
        return simEntryIds;
    }

    public java.util.List<Double> getSimEntryMoles()
    {
        return simEntryMoles;
    }

    public java.util.List<String> getSimRateIds()
    {
        return simRateIds;
    }

    public java.util.List<Double> getSimRates()
    {
        return simRates;
    }

    public double getSimFunnelMl()
    {
        return simFunnelMl;
    }

    public double getSimFunnelDose()
    {
        return simFunnelDose;
    }

    public double getSimCoolantTempC()
    {
        return simCoolantTempC;
    }

    public double getSimCoolantFlow()
    {
        return simCoolantFlow;
    }

    /** True when the apparatus definition still exists (content pack may delete it). */
    public boolean isTypeKnown()
    {
        return com.chemical.apparatus.ApparatusRegistry.get(apparatusId).isPresent();
    }

    /** Never-null type for UI/rendering (placeholder for deleted apparatus). */
    public com.chemical.apparatus.ApparatusType getTypeOrPlaceholder()
    {
        return com.chemical.apparatus.ApparatusRegistry.getOrFallback(apparatusId);
    }

    public boolean isAlcoholLamp()
    {
        return "alcohol_lamp".equals(apparatusId);
    }

    public boolean isLampHeated()
    {
        return lampLit;
    }

    public void setLampHeated(boolean lampLit)
    {
        this.lampLit = lampLit;
        setChanged();
    }

    /** The alcohol lamp burns ethanol as fuel. */
    public boolean hasFuel()
    {
        return container.getMass("ethanol") > 0;
    }

    // --------------------------------------------------------- attachments ----

    /** Number of necks this vessel can fit with attachments (multi-neck flask = 3). */
    public int ports()
    {
        var type = getVesselType();
        if (type == null) return 1;
        return "multi_flask".equals(type.shape()) ? 3 : 1;
    }

    public List<String> getAttachments()
    {
        return attachments;
    }

    public void addAttachment(String attachmentId)
    {
        attachments.add(attachmentId);
        updatePortSeal();
        if (com.chemical.apparatus.ApparatusRegistry.get(attachmentId)
                .map(t -> t.hasFlag("SEALED")).orElse(false))
            container.setSealed(true);
        setChanged();
    }

    /** Removes and returns the last attachment, or null. */
    @Nullable
    public String detachLast()
    {
        if (attachments.isEmpty()) return null;
        String id = attachments.remove(attachments.size() - 1);
        updatePortSeal();
        if (com.chemical.apparatus.ApparatusRegistry.get(id)
                .map(t -> t.hasFlag("SEALED")).orElse(false))
            container.setSealed(false);
        setChanged();
        return id;
    }

    // ----------------------------------------------------------------- tick ----

    public static void tick(Level level, BlockPos pos, BlockState state, VesselBlockEntity be)
    {
        if (level.isClientSide) return;

        // idle vessels do nothing at all
        if (be.container.isEmpty() && be.attachments.isEmpty() && !be.lampLit
                && !be.hasHeatSource() && be.container.getTemperature() <= ROOM_TEMPERATURE + 0.5)
            return;

        be.tickCounter++;
        be.updateTemperature();
        if (be.tickCounter % 5 == 0) be.conductHeat();
        be.updatePressureBoost();
        be.updatePortSeal();
        be.doseTick();
        if (be.isAlcoholLamp() && be.lampLit)
            be.burnFuel();
        if (be.tickCounter % 10 == 0)
            be.runReactionTick(level);
        if (be.tickCounter % 6 == 0)
            be.emitVisualEffects(level);
        if (be.needsSync && be.tickCounter % 20 == 0)
        {
            be.needsSync = false;
            be.setChanged();
            be.sendIncrementalSync(level);
        }
    }

    /** Turns {@link com.chemical.chemistry.VisualState} effects into particles (server only). */
    private void emitVisualEffects(Level level)
    {
        if (level == null || level.isClientSide) return;
        var effects = com.chemical.chemistry.VisualState.effects(
                container, engine.getActiveReaction(), hasCondenser());
        if (effects.isEmpty()) return;
        BlockPos pos = worldPosition;
        var rand = level.random;
        for (var effect : effects)
        {
            switch (effect)
            {
                case BUBBLING -> level.addParticle(ParticleTypes.BUBBLE,
                        pos.getX() + 0.3 + rand.nextDouble() * 0.4, pos.getY() + 0.55,
                        pos.getZ() + 0.3 + rand.nextDouble() * 0.4, 0, 0.08, 0);
                case REFLUX -> level.addParticle(ParticleTypes.DRIPPING_WATER,
                        pos.getX() + 0.5, pos.getY() + 1.4, pos.getZ() + 0.5, 0, -0.05, 0);
                case PRECIPITATE -> level.addParticle(ParticleTypes.SNOWFLAKE,
                        pos.getX() + 0.2 + rand.nextDouble() * 0.6, pos.getY() + 0.6,
                        pos.getZ() + 0.2 + rand.nextDouble() * 0.6, 0, -0.03, 0);
            }
        }
    }

    /** True when a condenser or column is mounted (reflux / condensation). */
    private boolean hasCondenser()
    {
        for (String id : attachments)
        {
            String shape = com.chemical.apparatus.ApparatusRegistry.getOrFallback(id).shape();
            if ("condenser".equals(shape) || "column".equals(shape)) return true;
        }
        return false;
    }

    /** Recomputes whether the neck assembly leaks and mirrors it into the container. */
    public void updatePortSeal()
    {
        container.setSealLeaking(getPortSeal() == SealState.LEAK);
    }

    /** Current seal state of the mounted pieces against this vessel's neck. */
    public SealState getPortSeal()
    {
        return PortRegistry.sealOf(apparatusId, attachments);
    }

    /**
     * Heat conduction to adjacent vessels (stage 5): energy flows towards the
     * heat-capacity weighted mean temperature. Symmetric and energy conserving;
     * the pair is handled once (lower position acts).
     */
    private void conductHeat()
    {
        if (level == null || level.isClientSide) return;
        double ca = com.chemical.chemistry.EnergyBalance.heatCapacity(container);
        if (ca <= 0) return;
        for (Direction dir : Direction.values())
        {
            BlockPos np = worldPosition.relative(dir);
            if (!(level.getBlockEntity(np) instanceof VesselBlockEntity other)) continue;
            if (worldPosition.compareTo(np) > 0) continue;
            double cb = com.chemical.chemistry.EnergyBalance.heatCapacity(other.getContainer());
            if (cb <= 0) continue;
            double ta = container.getTemperature();
            double tb = other.getContainer().getTemperature();
            if (Math.abs(ta - tb) < 0.5) continue;
            double mean = (ta * ca + tb * cb) / (ca + cb);
            container.setTemperature(ta + (mean - ta) * 0.1);
            other.getContainer().setTemperature(tb + (mean - tb) * 0.1);
            markForSync();
        }
    }

    /**
     * Sends a block update only when the synced snapshot actually changed
     * (stage 6 incremental sync): idle or unchanged vessels do not spam packets.
     */
    private void sendIncrementalSync(Level level)
    {
        int signature = syncSignature();
        if (signature == lastSyncSignature) return;
        lastSyncSignature = signature;
        syncCount++;
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    /** Cheap signature of everything {@link #getUpdateTag()} carries. */
    private int syncSignature()
    {
        int result = container.serializeNBT().hashCode();
        result = 31 * result + Long.hashCode(Math.round(container.getTemperature() * 2.0));
        result = 31 * result + Boolean.hashCode(container.isSealed());
        result = 31 * result + (engine.getActiveReaction() == null ? 0 : engine.getActiveReaction().hashCode());
        result = 31 * result + Long.hashCode(Math.round(engine.getProgress() * 100.0f));
        result = 31 * result + attachments.size();
        return result;
    }

    /** Snapshots sent so far (diagnostics / self-test). */
    public int syncCount()
    {
        return syncCount;
    }

    /** Applies the compressor below as a pressure boost (sealed vessels only). */
    private void updatePressureBoost()
    {
        double boost = 0.0;
        if (level != null && container.isSealed())
        {
            if (level.getBlockEntity(worldPosition.below()) instanceof com.chemical.blockentity.CompressorBlockEntity c
                    && c.isActive())
                boost = com.chemical.blockentity.CompressorBlockEntity.TARGET_PRESSURE_KPA;
        }
        if (Math.abs(container.getPressureBoostKpa() - boost) > 0.5)
        {
            container.setPressureBoostKpa(boost);
            markForSync();
        }
    }

    /** Drives the temperature towards the current heat target (legacy or thermal model). */
    private void updateTemperature()
    {
        if (useThermalModel())
        {
            double before = container.getTemperature();
            double target = heatTarget();
            double power = machinePowerWatts();
            double next = com.chemical.chemistry.ThermalModel.step(container, target, power, 0.05);
            if (Math.abs(next - before) > 0.05) markForSync();
            container.setTemperature(next);
            return;
        }
        double target = heatTarget();
        double temp = container.getTemperature();
        double next = temp + (target - temp) * coolingRate();
        if (Math.abs(next - temp) > 0.05) markForSync();
        container.setTemperature(Math.abs(next - target) < 0.5 ? target : next);
    }

    /** True when an explicit power or a cooling jacket makes the continuous model meaningful. */
    private boolean useThermalModel()
    {
        if (machinePowerWatts() > 0) return true;
        if (level == null) return false;
        for (Direction dir : Direction.values())
            if (level.getBlockEntity(worldPosition.relative(dir))
                    instanceof com.chemical.blockentity.CoolingJacketBlockEntity) return true;
        return false;
    }

    /** Explicit heater power from the machine below (0 = legacy target mode). */
    private double machinePowerWatts()
    {
        if (level == null) return 0;
        return com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition)
                .map(m -> (double) m.getPowerWatts()).orElse(0.0);
    }

    /**
     * Convergence rate towards the heat target; condensers add cooling that
     * scales with their condensing efficiency (stage 5 condenser cooling).
     */
    private double coolingRate()
    {
        double rate = 0.05;
        for (String attachment : attachments)
        {
            var type = com.chemical.apparatus.ApparatusRegistry.get(attachment);
            if (type.isEmpty()) continue;
            var t = type.get();
            if (t.hasFlag("CONDENSES")) rate += 0.02 * Math.max(0.0, t.condensingEfficiency());
        }
        return Math.min(0.2, rate);
    }

    /** Target temperature: machine setting below, alcohol lamp, or ambient. */
    private double heatTarget()
    {
        if (isHeatedByMachine())
            return machineTarget();
        return hasHeatSource() ? HEATING_TEMPERATURE : ROOM_TEMPERATURE;
    }

    /** True when a heating mantle / stirring hotplate below is set to heat. */
    public boolean isHeatedByMachine()
    {
        if (level == null) return false;
        var belowState = level.getBlockState(worldPosition.below());
        boolean mantle = belowState.getBlock() instanceof com.chemical.block.HeatingMantleBlock;
        boolean stirrer = belowState.getBlock() instanceof com.chemical.block.MagneticStirrerBlock;
        if (!mantle && !stirrer) return false;
        // machines placed by older versions have no BE yet: legacy default heats
        return com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition)
                .map(com.chemical.blockentity.MachineSettingsBlockEntity::isHeating)
                .orElse(true);
    }

    private double machineTarget()
    {
        var machine = level == null ? java.util.Optional.<com.chemical.blockentity.MachineSettingsBlockEntity>empty()
                : com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition);
        if (machine.isPresent()) return machine.get().getTargetTemperature();
        return level != null && level.getBlockState(worldPosition.below()).getBlock()
                instanceof com.chemical.block.MagneticStirrerBlock ? 120.0 : HEATING_TEMPERATURE;
    }

    /** Reaction progress 0..1 for the status screen. */
    public float getReactionProgress()
    {
        return engine.getProgress();
    }

    /** Active reaction id, or empty string. */
    public String getActiveReaction()
    {
        return engine.getActiveReaction() == null ? "" : engine.getActiveReaction();
    }

    /** Stirring speed from the magnetic hotplate below, in RPM (0 = idle). */
    public int getStirRpm()
    {
        if (level == null) return 0;
        if (!(level.getBlockState(worldPosition.below()).getBlock()
                instanceof com.chemical.block.MagneticStirrerBlock)) return 0;
        // legacy machine without a BE keeps stirring at the old default speed
        return com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition)
                .map(com.chemical.blockentity.MachineSettingsBlockEntity::getRpm)
                .orElse(300);
    }

    /** True when the machine below actually stirs. */
    public boolean isStirredByMachine()
    {
        return getStirRpm() > 0;
    }

    /** Mantle below, lit alcohol lamp below, or self as a lit lamp. */
    private boolean hasHeatSource()
    {
        if (level == null) return false;
        if (isHeatedByMachine()) return true;
        if (level.getBlockEntity(worldPosition.below()) instanceof VesselBlockEntity below)
            return below.isAlcoholLamp() && below.lampLit && below.hasFuel();
        return lampLit;
    }

    /** Consumes ethanol while the lamp burns (about 6 minutes per 100 mL). */
    private void burnFuel()
    {
        container.extract("ethanol", 0.02);
        if (level != null && tickCounter % 20 == 0)
            level.addParticle(ParticleTypes.FLAME,
                    worldPosition.getX() + 0.5, worldPosition.getY() + 0.9, worldPosition.getZ() + 0.5,
                    0, 0.02, 0);
        markForSync();
    }

    private void runReactionTick(Level level)
    {
        Optional<com.chemical.reaction.Reaction> finished;
        try
        {
            finished = engine.tick();
        }
        catch (RuntimeException e)
        {
            // a broken datapack / legacy container must never kill the server tick
            if (!engineFaultLogged)
            {
                engineFaultLogged = true;
                com.chemical.ChemicalMod.LOGGER.error("Reaction engine fault at {} - the vessel keeps its contents",
                        worldPosition, e);
            }
            return;
        }
        if (finished.isPresent())
        {
            level.addParticle(ParticleTypes.HAPPY_VILLAGER,
                    worldPosition.getX() + 0.5, worldPosition.getY() + 1.2, worldPosition.getZ() + 0.5, 0, 0.2, 0);
            setChanged();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
        if (engine.getActiveReaction() != null) markForSync();
        if (container.getTemperature() > 60 && !container.isEmpty() && tickCounter % 30 == 0)
        {
            // gentle bubbling while heating
            level.addParticle(ParticleTypes.BUBBLE,
                    worldPosition.getX() + 0.3 + level.random.nextDouble() * 0.4,
                    worldPosition.getY() + 0.6,
                    worldPosition.getZ() + 0.3 + level.random.nextDouble() * 0.4,
                    0, 0.05, 0);
        }
    }

    // ----------------------------------------------------------- placement ----

    /** Called on placement: adopts the item's capacity, contents and attachments. */
    public void loadFromItem(ItemStack stack)
    {
        if (stack.getItem() instanceof com.chemical.item.VesselItem vi)
            apparatusId = vi.getApparatusId();
        else if (stack.getItem() instanceof com.chemical.item.GenericApparatusItem)
            apparatusId = com.chemical.item.GenericApparatusItem.idOf(stack);
        CompoundTag c = stack.getTagElement("container");
        if (c != null)
        {
            container.deserializeNBT(c);
            if (level != null && !level.isClientSide)
                level.setBlock(worldPosition, getBlockState().setValue(VesselBlock.SIZE, sizeFor(container.getCapacity())), 3);
        }
        CompoundTag whole = stack.getTag();
        attachments.clear();
        if (whole != null && whole.contains("attachments"))
        {
            net.minecraft.nbt.ListTag list = whole.getList("attachments", net.minecraft.nbt.Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) attachments.add(list.getString(i));
        }
    }

    /** Capacity -> SIZE blockstate (1..5), so bigger variants look bigger. */
    public int sizeFor(int capacity)
    {
        var type = getVesselType();
        if (type == null) return 3;
        int idx = type.allCapacities().indexOf(capacity);
        return idx >= 0 ? Math.min(5, idx + 1) : 3;
    }

    public void saveToItem(ItemStack stack)
    {
        stack.getOrCreateTag().put("container", container.serializeNBT());
        stack.getOrCreateTag().putString("apparatus", apparatusId);
        // equipment is not stored in the item: it is dropped when the vessel is
        // dismantled (VesselBlock.onRemove), so attachments depend on the block
    }

    // -------------------------------------------------------------- persist ----

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        if (tag.contains("container")) container.deserializeNBT(tag.getCompound("container"));
        if (tag.contains("apparatus")) apparatusId = tag.getString("apparatus");
        if (tag.contains("lampLit")) lampLit = tag.getBoolean("lampLit");
        if (tag.contains("engine")) engine.load(tag.getCompound("engine"));
        if (tag.contains("dosing")) dosingBuffer.deserializeNBT(tag.getCompound("dosing"));
        if (tag.contains("dose")) doseMlPerTick = tag.getDouble("dose");
        if (tag.contains("simDTdt")) simDTdt = tag.getDouble("simDTdt");
        if (tag.contains("simMain")) simMain = tag.getString("simMain");
        if (tag.contains("simPhase")) simPhase = tag.getString("simPhase");
        if (tag.contains("simMoles"))
        {
            simEntryIds.clear();
            simEntryMoles.clear();
            net.minecraft.nbt.ListTag moles = tag.getList("simMoles", net.minecraft.nbt.Tag.TAG_COMPOUND);
            for (int i = 0; i < moles.size(); i++)
            {
                simEntryIds.add(moles.getCompound(i).getString("id"));
                simEntryMoles.add(moles.getCompound(i).getDouble("mol"));
            }
        }
        if (tag.contains("simRates"))
        {
            simRateIds.clear();
            simRates.clear();
            net.minecraft.nbt.ListTag rates = tag.getList("simRates", net.minecraft.nbt.Tag.TAG_COMPOUND);
            for (int i = 0; i < rates.size(); i++)
            {
                simRateIds.add(rates.getCompound(i).getString("id"));
                simRates.add(rates.getCompound(i).getDouble("rate"));
            }
        }
        if (tag.contains("simFunnel"))
        {
            simFunnelMl = tag.getCompound("simFunnel").getDouble("ml");
            simFunnelDose = tag.getCompound("simFunnel").getDouble("dose");
        }
        if (tag.contains("simCoolant"))
        {
            simCoolantTempC = tag.getCompound("simCoolant").getDouble("temp");
            simCoolantFlow = tag.getCompound("simCoolant").getDouble("flow");
        }
        attachments.clear();
        if (tag.contains("attachments"))
        {
            net.minecraft.nbt.ListTag list = tag.getList("attachments", net.minecraft.nbt.Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) attachments.add(list.getString(i));
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.put("container", container.serializeNBT());
        tag.putString("apparatus", apparatusId);
        tag.putBoolean("lampLit", lampLit);
        tag.put("engine", engine.save());
        tag.put("dosing", dosingBuffer.serializeNBT());
        tag.putDouble("dose", doseMlPerTick);
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        for (String a : attachments) list.add(net.minecraft.nbt.StringTag.valueOf(a));
        tag.put("attachments", list);
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        tag.put("container", container.serializeNBT());
        tag.putString("apparatus", apparatusId);
        tag.putBoolean("lampLit", lampLit);
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        for (String a : attachments) list.add(net.minecraft.nbt.StringTag.valueOf(a));
        tag.put("attachments", list);
        tag.putFloat("reactionProgress", engine.getProgress());
        tag.putString("activeReaction", engine.getActiveReaction() == null ? "" : engine.getActiveReaction());
        tag.putString("reactionPhase", engine.getPhase());
        tag.putDouble("simDTdt", engine.getLastOdeDtPerTickK());
        tag.putString("simMain", engine.getLastOdePrimaryId().isEmpty()
                ? (engine.getActiveReaction() == null ? "" : engine.getActiveReaction())
                : engine.getLastOdePrimaryId());
        tag.putString("simPhase", engine.getPhase());
        net.minecraft.nbt.ListTag moles = new net.minecraft.nbt.ListTag();
        int count = 0;
        for (var entry : container.getContents().entrySet())
        {
            if (count++ >= 12) break;
            var substance = com.chemical.chemistry.SubstanceManager.get(entry.getKey());
            if (substance.isEmpty() || substance.get().molarMass() <= 0) continue;
            net.minecraft.nbt.CompoundTag item = new net.minecraft.nbt.CompoundTag();
            item.putString("id", entry.getKey());
            item.putDouble("mol", entry.getValue() / substance.get().molarMass());
            moles.add(item);
        }
        tag.put("simMoles", moles);
        net.minecraft.nbt.ListTag rates = new net.minecraft.nbt.ListTag();
        int rateCount = 0;
        for (var entry : engine.getLastOdeRatesMolPerTick().entrySet())
        {
            if (rateCount++ >= 6) break;
            net.minecraft.nbt.CompoundTag item = new net.minecraft.nbt.CompoundTag();
            item.putString("id", entry.getKey());
            item.putDouble("rate", entry.getValue());
            rates.add(item);
        }
        tag.put("simRates", rates);
        if (hasDosingFunnel())
        {
            net.minecraft.nbt.CompoundTag funnel = new net.minecraft.nbt.CompoundTag();
            funnel.putDouble("ml", dosingBuffer.getTotalVolume());
            funnel.putDouble("dose", doseMlPerTick);
            funnel.putDouble("capacity", dosingBuffer.getCapacity());
            tag.put("simFunnel", funnel);
        }
        var jacket = adjacentJacket();
        if (jacket != null)
        {
            net.minecraft.nbt.CompoundTag coolant = new net.minecraft.nbt.CompoundTag();
            coolant.putDouble("temp", jacket.getCoolant().getTemperature());
            coolant.putDouble("flow", jacket.getCoolantFlowLPerS());
            coolant.putDouble("ml", jacket.getCoolant().getTotalVolume());
            tag.put("simCoolant", coolant);
        }
        return tag;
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
        return "vessel";
    }

    @Override
    public List<NetworkPort> getPorts()
    {
        List<NetworkPort> ports = new ArrayList<>(6);
        if (level == null) return ports;
        boolean sealed = container.isSealed();
        for (Direction dir : Direction.values())
        {
            var next = level.getBlockState(worldPosition.relative(dir));
            boolean connects = next.getBlock() instanceof com.chemical.block.PipeBlock
                    || next.getBlock() instanceof com.chemical.block.PumpBlock
                    || next.getBlock() instanceof com.chemical.block.VesselBlock
                    || next.getBlock() instanceof com.chemical.block.CoolingJacketBlock;
            ports.add(NetworkPort.of(dir, PortType.TUBE,
                    sealed ? SealState.SEALED : SealState.OPEN, connects));
        }
        return ports;
    }

    @Override
    public void onNetworkTick(ApparatusNetwork network)
    {
        com.chemical.apparatus.network.behavior.NetworkNodeBehaviorRegistry.tick(this, network);
    }

    @Override
    public List<String> behaviorIds()
    {
        List<String> ids = new ArrayList<>(getTypeOrPlaceholder().behaviors());
        for (String attachment : attachments)
        {
            var type = com.chemical.apparatus.ApparatusRegistry.get(attachment);
            if (type.isPresent())
                ids.addAll(com.chemical.apparatus.network.behavior.NetworkNodeBehaviorRegistry.idsFromFlags(type.get()));
        }
        return new ArrayList<>(new java.util.LinkedHashSet<>(ids));
    }

    @Override
    public Map<String, String> getNodeState()
    {
        Map<String, String> state = new LinkedHashMap<>();
        state.put("apparatus", apparatusId);
        state.put("temp", String.format("%.1f", container.getTemperature()));
        state.put("sealed", Boolean.toString(container.isSealed()));
        state.put("contents", Integer.toString(container.getContents().size()));
        state.put("attachments", Integer.toString(attachments.size()));
        state.put("seal", getPortSeal().name());
        return state;
    }

    @Override
    public com.chemical.container.IChemicalContainer flowContainer()
    {
        return container;
    }

    @Override
    public net.minecraft.world.InteractionResult configure(net.minecraft.world.level.Level level,
                                                          BlockPos pos,
                                                          net.minecraft.world.entity.player.Player player,
                                                          net.minecraft.world.InteractionHand hand)
    {
        if (level.isClientSide) return net.minecraft.world.InteractionResult.SUCCESS;
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer,
                    new net.minecraft.world.SimpleMenuProvider(
                            (id, inv, p) -> new com.chemical.menu.ReactorMenu(id, inv, pos),
                            net.minecraft.network.chat.Component.translatable("chemical.reactor.title")),
                    buf -> buf.writeBlockPos(pos));
        return net.minecraft.world.InteractionResult.CONSUME;
    }

    private com.chemical.blockentity.CoolingJacketBlockEntity adjacentJacket()
    {
        if (level == null) return null;
        for (Direction dir : Direction.values())
            if (level.getBlockEntity(worldPosition.relative(dir))
                    instanceof com.chemical.blockentity.CoolingJacketBlockEntity jacket) return jacket;
        return null;
    }

    public boolean isNetworkActive()
    {
        return !container.isEmpty() || isHeatedByMachine() || hasHeatSource()
                || container.getTemperature() > ROOM_TEMPERATURE + 0.5;
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        if (level != null && !level.isClientSide)
            NetworkScheduler.invalidate(level, worldPosition);
        updatePortSeal();
    }

    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
