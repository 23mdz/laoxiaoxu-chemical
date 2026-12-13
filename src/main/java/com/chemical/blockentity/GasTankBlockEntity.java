package com.chemical.blockentity;

import com.chemical.api.SubstanceState;
import com.chemical.chemistry.PressureModel;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * V7.6b: placeable gas storage tank.
 *
 * <p>The tank is a sealed {@link SimpleChemicalContainer} holding gases only.
 * The container keeps the mod's normal {@code SimpleChemicalContainer} layout
 * (mass per substance, purity, temperature, seal, compressor boost), and the
 * tank adds a rated pressure limit: the displayed pressure is the sealed
 * ideal-gas pressure of the contents ({@link PressureModel}) plus any boost,
 * clamped to the tank rating. A gas fill stops when the container is full or
 * when the pressure headroom of the rating is used up; both refuse paths return
 * the gas to the source so mass is conserved.</p>
 *
 * <p>The rated capacity and pressure come from
 * {@code data/chemical/apparatus/gas_tank.json} (defaults 5 L / 2000 kPa) and
 * can be overridden per tank by NBT, so an old save or a data pack keeps
 * working: every value is clamped into a sane range on the way in.</p>
 *
 * <p>Gas moves through the two ports {@code gas_in} and {@code gas_out}. The
 * inventory interaction (bottle in / bottle out) and the block status message
 * live in {@link com.chemical.block.GasTankBlock}; the pure transfer and codec
 * contract is static here so JUnit can pin it without a level.</p>
 */
public class GasTankBlockEntity extends BlockEntity
{
    /** Bundled tank rating: 5 L internal volume. */
    public static final int DEFAULT_CAPACITY_ML = 5000;
    /** Bundled tank rating: 2000 kPa design pressure. */
    public static final double DEFAULT_MAX_PRESSURE_KPA = 2000.0;
    /** Smallest capacity a malformed / data-pack value is clamped to. */
    public static final int MIN_CAPACITY_ML = 1;
    /** Largest capacity a malformed / data-pack value is clamped to. */
    public static final int MAX_CAPACITY_ML = 1_000_000;
    /** Smallest rated pressure a malformed / data-pack value is clamped to. */
    public static final double MIN_MAX_PRESSURE_KPA = 1.0;
    /** Largest rated pressure a malformed / data-pack value is clamped to. */
    public static final double MAX_MAX_PRESSURE_KPA = 100_000.0;
    /** The tank is placed at room temperature; NBT may change it later. */
    public static final double AMBIENT_TEMPERATURE_C = 20.0;
    /** Classpath location of the bundled tank rating. */
    public static final String CONFIG_RESOURCE = "data/chemical/apparatus/gas_tank.json";
    /** Ports every tank exposes (gas in / gas out). */
    public static final String PORT_GAS_IN = "gas_in";
    public static final String PORT_GAS_OUT = "gas_out";
    public static final List<String> PORTS = List.of(PORT_GAS_IN, PORT_GAS_OUT);

    /** NBT keys of the tank layer; the contents live in the nested container tag. */
    public static final String TAG_CONTAINER = "container";
    public static final String TAG_CAPACITY_ML = "tank_capacity_ml";
    public static final String TAG_MAX_PRESSURE_KPA = "tank_max_pressure_kpa";

    private static final double EPS = 1e-9;

    // ------------------------------------------------------------- data table ----

    private static boolean configLoaded;
    private static int configCapacityMl = DEFAULT_CAPACITY_ML;
    private static double configMaxPressureKpa = DEFAULT_MAX_PRESSURE_KPA;

    private final SimpleChemicalContainer container;
    private int capacityMl;
    private double maxPressureKpa;
    private int lastSyncSignature = Integer.MIN_VALUE;

    public GasTankBlockEntity(BlockPos pos, BlockState state)
    {
        super(com.chemical.ChemicalRegistries.GAS_TANK_BLOCK_ENTITY.get(), pos, state);
        this.capacityMl = configCapacityMl();
        this.maxPressureKpa = configMaxPressureKpa();
        this.container = new SimpleChemicalContainer(capacityMl);
        this.container.setSealed(true);
        this.container.setTemperature(AMBIENT_TEMPERATURE_C);
    }

    // ----------------------------------------------------------- data loading ----

    /**
     * Loads the bundled rating once. A missing or corrupt file keeps the in-code
     * defaults (5 L / 2000 kPa) and never breaks the game.
     */
    public static synchronized void loadConfig()
    {
        if (configLoaded) return;
        configLoaded = true;
        String json = readResource(CONFIG_RESOURCE);
        if (json == null)
        {
            warn("Gas tank data {} is missing; using {} mL / {} kPa",
                    CONFIG_RESOURCE, DEFAULT_CAPACITY_ML, DEFAULT_MAX_PRESSURE_KPA);
            return;
        }
        applyConfigJson(json, CONFIG_RESOURCE);
    }

    /** Clears the cached rating and reloads the bundled file. */
    public static synchronized void reloadConfig()
    {
        configLoaded = false;
        configCapacityMl = DEFAULT_CAPACITY_ML;
        configMaxPressureKpa = DEFAULT_MAX_PRESSURE_KPA;
        loadConfig();
    }

    /**
     * Applies a rating document (data pack / test). Values are clamped to the
     * documented ranges; a corrupt document is rejected and the previous rating
     * is kept, mirroring {@code MaterialRegistry}.
     *
     * @return true when the document was accepted
     */
    public static synchronized boolean applyConfigJson(String json, String where)
    {
        if (json == null) return false;
        try
        {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject())
                throw new IllegalArgumentException("root is not a JSON object");
            JsonObject root = parsed.getAsJsonObject();
            JsonElement capacityElement = root.get("capacity_ml");
            JsonElement pressureElement = root.get("max_pressure_kpa");
            if (capacityElement == null && pressureElement == null)
                throw new IllegalArgumentException("no capacity_ml / max_pressure_kpa");
            int capacity = capacityElement == null ? DEFAULT_CAPACITY_ML
                    : capacityElement.getAsInt();
            double pressure = pressureElement == null ? DEFAULT_MAX_PRESSURE_KPA
                    : pressureElement.getAsDouble();
            // validate everything before touching the live rating
            int clampedCapacity = clampCapacityMl(capacity);
            double clampedPressure = clampMaxPressureKpa(pressure);
            configCapacityMl = clampedCapacity;
            configMaxPressureKpa = clampedPressure;
            return true;
        }
        catch (RuntimeException e)
        {
            warn("Bad gas tank data {}: {}; keeping the previous rating", where, e.getMessage());
            return false;
        }
    }

    /** Bundled/default capacity in mL (config already clamped). */
    public static int configCapacityMl()
    {
        loadConfig();
        return configCapacityMl;
    }

    /** Bundled/default rated pressure in kPa (config already clamped). */
    public static double configMaxPressureKpa()
    {
        loadConfig();
        return configMaxPressureKpa;
    }

    /** Tank ports in data order; always gas in then gas out. */
    public static List<String> ports()
    {
        return PORTS;
    }

    public boolean hasGasIn()
    {
        return PORTS.contains(PORT_GAS_IN);
    }

    public boolean hasGasOut()
    {
        return PORTS.contains(PORT_GAS_OUT);
    }

    // ---------------------------------------------------------------- access ----

    public SimpleChemicalContainer getContainer()
    {
        return container;
    }

    public int getCapacityMl()
    {
        return capacityMl;
    }

    public void setCapacityMl(int capacity)
    {
        int clamped = clampCapacityMl(capacity);
        if (clamped == capacityMl) return;
        capacityMl = clamped;
        container.setCapacity(clamped);
        markTankChanged();
    }

    public double getMaxPressureKpa()
    {
        return maxPressureKpa;
    }

    public void setMaxPressureKpa(double kpa)
    {
        double clamped = clampMaxPressureKpa(kpa);
        if (Math.abs(clamped - maxPressureKpa) < EPS) return;
        maxPressureKpa = clamped;
        markTankChanged();
    }

    /** Displayed tank pressure in kPa: ideal gas + boost, clamped to the rating. */
    public double pressureKpa()
    {
        return pressureKpa(container, maxPressureKpa);
    }

    /** True when there is at least one gaseous substance inside. */
    public boolean hasGas()
    {
        return hasGas(container);
    }

    /** Draws gas from {@code source} into the tank; returns grams moved. */
    public double fillFrom(IChemicalContainer source)
    {
        return fill(container, source, maxPressureKpa);
    }

    /** Pushes gas from the tank into {@code target}; returns grams moved. */
    public double dischargeTo(IChemicalContainer target)
    {
        return discharge(container, target);
    }

    /** Comparator output 0..15 from the fill fraction. */
    public int fillSignal()
    {
        return fillSignalFor(container.getTotalVolume(), capacityMl);
    }

    /** Pure comparator contract: 0 when empty, 15 when at capacity. */
    public static int fillSignalFor(double totalVolumeMl, int capacityMl)
    {
        int capacity = clampCapacityMl(capacityMl);
        double fraction = Math.max(0.0, Math.min(1.0, totalVolumeMl / capacity));
        return (int) Math.round(fraction * 15.0);
    }

    /** Cheap signature of everything {@link #getUpdateTag()} carries. */
    public int syncSignature()
    {
        return syncSignature(capacityMl, maxPressureKpa, container);
    }

    /** Marks the tank dirty and pushes one update packet when its state changed. */
    public void markTankChanged()
    {
        setChanged();
        int signature = syncSignature();
        if (signature == lastSyncSignature) return;
        lastSyncSignature = signature;
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    // ------------------------------------------------------------- persistence ----

    public void saveToItem(ItemStack stack)
    {
        stack.getOrCreateTag().put(net.minecraft.world.item.BlockItem.BLOCK_ENTITY_TAG,
                saveWithoutMetadata());
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.merge(writeNbt(capacityMl, maxPressureKpa, container));
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        TankNbt data = readNbt(tag, capacityMl, maxPressureKpa);
        capacityMl = data.capacityMl();
        maxPressureKpa = data.maxPressureKpa();
        container.deserializeNBT(data.containerTag());
        // a placeable gas tank is always a sealed pressure vessel
        container.setSealed(true);
        container.setCapacity(capacityMl);
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        tag.merge(writeNbt(capacityMl, maxPressureKpa, container));
        return tag;
    }

    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    // ------------------------------------------------------------ pure codec ----

    /** One decoded tank save: the rating plus the nested container tag. */
    public record TankNbt(int capacityMl, double maxPressureKpa, CompoundTag containerTag)
    {
    }

    /**
     * Encodes a tank save. The container capacity is mirrored from the tank
     * rating so a hand-edited or legacy tag can never disagree with the block.
     */
    public static CompoundTag writeNbt(int capacityMl, double maxPressureKpa,
                                       IChemicalContainer container)
    {
        CompoundTag tag = new CompoundTag();
        int capacity = clampCapacityMl(capacityMl);
        tag.putInt(TAG_CAPACITY_ML, capacity);
        tag.putDouble(TAG_MAX_PRESSURE_KPA, clampMaxPressureKpa(maxPressureKpa));
        if (container instanceof SimpleChemicalContainer simple)
        {
            CompoundTag contents = simple.serializeNBT();
            contents.putInt("capacity", capacity);
            tag.put(TAG_CONTAINER, contents);
        }
        return tag;
    }

    /**
     * Decodes a tank save. Missing keys fall back to the supplied defaults, a
     * capacity inside the nested container is used when the explicit key is
     * absent, and every value is clamped, so a malformed tag can never produce
     * a negative capacity or a NaN pressure.
     */
    public static TankNbt readNbt(CompoundTag tag, int defaultCapacityMl,
                                  double defaultMaxPressureKpa)
    {
        int capacity = clampCapacityMl(defaultCapacityMl);
        double pressure = clampMaxPressureKpa(defaultMaxPressureKpa);
        CompoundTag contents = new CompoundTag();
        CompoundTag rawContents = tag == null ? null : tag.getCompound(TAG_CONTAINER);
        if (rawContents != null && !rawContents.isEmpty()) contents = rawContents.copy();
        if (tag != null && tag.contains(TAG_CAPACITY_ML))
            capacity = tag.getInt(TAG_CAPACITY_ML);
        else if (contents.contains("capacity"))
            capacity = contents.getInt("capacity");
        if (tag != null && tag.contains(TAG_MAX_PRESSURE_KPA))
            pressure = tag.getDouble(TAG_MAX_PRESSURE_KPA);
        capacity = clampCapacityMl(capacity);
        pressure = clampMaxPressureKpa(pressure);
        contents.putInt("capacity", capacity);
        return new TankNbt(capacity, pressure, contents);
    }

    // ------------------------------------------------------------- pure math ----

    public static int clampCapacityMl(int capacity)
    {
        return Math.max(MIN_CAPACITY_ML, Math.min(MAX_CAPACITY_ML, capacity));
    }

    public static double clampMaxPressureKpa(double kpa)
    {
        if (!Double.isFinite(kpa)) return DEFAULT_MAX_PRESSURE_KPA;
        return Math.max(MIN_MAX_PRESSURE_KPA, Math.min(MAX_MAX_PRESSURE_KPA, kpa));
    }

    /** Clamps a measured pressure to [0, rating]; non-finite values read 0. */
    public static double clampPressureKpa(double kpa, double maxPressureKpa)
    {
        if (!Double.isFinite(kpa) || kpa < 0) return 0.0;
        return Math.min(kpa, clampMaxPressureKpa(maxPressureKpa));
    }

    /** Sealed ideal-gas pressure of the contents plus boost, clamped to the rating. */
    public static double pressureKpa(IChemicalContainer container, double maxPressureKpa)
    {
        if (container == null) return 0.0;
        double raw = container.isSealed() ? PressureModel.pressureKpa(container) : 0.0;
        return clampPressureKpa(raw, maxPressureKpa);
    }

    /** True when {@code id} is a registered gaseous substance. */
    public static boolean isGas(String id)
    {
        return SubstanceManager.get(id)
                .map(substance -> substance.state() == SubstanceState.GAS)
                .orElse(false);
    }

    /** True when at least one gaseous substance is present (mass &gt; 0). */
    public static boolean hasGas(IChemicalContainer container)
    {
        if (container == null) return false;
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
            if (entry.getValue() > 0 && isGas(entry.getKey())) return true;
        return false;
    }

    /** True when a non-gaseous substance is present. */
    public static boolean hasNonGas(IChemicalContainer container)
    {
        if (container == null) return false;
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
            if (entry.getValue() > 0 && !isGas(entry.getKey())) return true;
        return false;
    }

    /** True when the container has no free volume left. */
    public static boolean isFull(IChemicalContainer container)
    {
        return container != null && container.getFreeVolume() <= EPS;
    }

    /** True when the container is at or above the given rated pressure. */
    public static boolean atPressureLimit(IChemicalContainer container, double maxPressureKpa)
    {
        double limit = clampMaxPressureKpa(maxPressureKpa);
        return pressureKpa(container, limit) >= limit - 1e-6;
    }

    /**
     * Moles that still fit before the rated pressure is reached, taking the
     * current contents, temperature and compressor boost into account. Zero
     * when there is no headroom at all.
     */
    public static double pressureHeadroomMoles(IChemicalContainer container, double maxPressureKpa)
    {
        if (container == null) return 0.0;
        double availableKpa = clampMaxPressureKpa(maxPressureKpa)
                - Math.max(0.0, container.getPressureBoostKpa());
        if (availableKpa <= 0) return 0.0;
        double freeMl = container.getFreeVolume();
        if (freeMl <= EPS) return 0.0;
        double kelvin = container.getTemperature() + 273.15;
        if (!(kelvin > 0)) kelvin = 1.0;
        double targetMoles = availableKpa * 1000.0 * (freeMl / 1_000_000.0)
                / (com.chemical.ChemConstants.GAS_CONSTANT * kelvin);
        return Math.max(0.0, targetMoles - PressureModel.gasMoles(container));
    }

    /**
     * Moves gaseous substances from {@code source} into {@code tank} until the
     * tank is full or reaches its rated pressure. Non-gas substances stay in
     * the source. Returns grams moved; the pump capacity limit, pressure limit
     * and insert() clamp all return leftovers to the source.
     */
    public static double fill(IChemicalContainer tank, IChemicalContainer source,
                              double maxPressureKpa)
    {
        if (tank == null || source == null) return 0.0;
        double moved = 0.0;
        for (String id : new ArrayList<>(source.getContents().keySet()))
        {
            if (!isGas(id)) continue;
            if (tank.getFreeVolume() <= EPS) break;
            double limit = Math.min(volumeLimitGrams(tank, id, source.getMass(id)),
                    pressureLimitGrams(tank, id, maxPressureKpa));
            if (limit <= EPS) continue;
            moved += moveGas(source, tank, id, limit);
        }
        return moved;
    }

    /**
     * Moves gaseous substances from {@code tank} into a sealed {@code target}.
     * Non-gas substances stay in the tank; an unsealed target is refused
     * because the gas would escape. Returns grams moved.
     */
    public static double discharge(IChemicalContainer tank, IChemicalContainer target)
    {
        if (tank == null || target == null || !target.isSealed()) return 0.0;
        double moved = 0.0;
        for (String id : new ArrayList<>(tank.getContents().keySet()))
        {
            if (!isGas(id)) continue;
            if (target.getFreeVolume() <= EPS) break;
            moved += moveGas(tank, target, id, target.getFreeVolume()
                    / Math.max(EPS, SubstanceManager.getOrFallback(id).volumeOf(1.0)));
        }
        return moved;
    }

    private static double volumeLimitGrams(IChemicalContainer tank, String id, double available)
    {
        if (!(available > EPS)) return 0.0;
        double perGram = SubstanceManager.getOrFallback(id).volumeOf(1.0);
        if (!(perGram > EPS)) return 0.0;
        return Math.min(available, tank.getFreeVolume() / perGram);
    }

    private static double pressureLimitGrams(IChemicalContainer tank, String id,
                                             double maxPressureKpa)
    {
        double headroomMoles = pressureHeadroomMoles(tank, maxPressureKpa);
        if (headroomMoles <= 0) return 0.0;
        double molarMass = SubstanceManager.getOrFallback(id).molarMass();
        if (!(molarMass > 0)) return 0.0;
        return headroomMoles * molarMass;
    }

    /**
     * Extracts and re-inserts one substance while carrying the assay, like
     * {@link com.chemical.container.ContainerTransfer#move}; leftovers are put
     * back into the source so no mass can be created or lost.
     */
    private static double moveGas(IChemicalContainer source, IChemicalContainer target,
                                  String id, double wanted)
    {
        double take = Math.min(source.getMass(id), wanted);
        if (take <= EPS) return 0.0;
        double sourcePurity = source.getPurity(id);
        double existing = target.getMass(id);
        double existingPurity = existing > 0 ? target.getPurity(id) : sourcePurity;
        double got = source.extract(id, take);
        double leftover = target.insert(id, got);
        if (leftover > 0) source.insert(id, leftover);
        double arrived = got - leftover;
        if (arrived <= EPS) return 0.0;
        if (sourcePurity < 1.0 - EPS)
        {
            double total = existing + arrived;
            if (total > EPS)
                target.setPurity(id, (existingPurity * existing + sourcePurity * arrived) / total);
        }
        return arrived;
    }

    /** Signature of the synced snapshot (capacity, rating, contents, pressure). */
    public static int syncSignature(int capacityMl, double maxPressureKpa,
                                    IChemicalContainer container)
    {
        int result = clampCapacityMl(capacityMl);
        result = 31 * result + Double.hashCode(Math.round(clampMaxPressureKpa(maxPressureKpa) * 10.0));
        if (container != null)
        {
            if (container instanceof SimpleChemicalContainer simple)
                result = 31 * result + simple.version();
            result = 31 * result + Long.hashCode(Math.round(container.getTemperature() * 2.0));
            result = 31 * result + Long.hashCode(Math.round(
                    pressureKpa(container, maxPressureKpa) * 10.0));
        }
        return result;
    }

    // ------------------------------------------------------------------ io ----

    @Nullable
    private static String readResource(String path)
    {
        try (InputStream stream = GasTankBlockEntity.class.getClassLoader().getResourceAsStream(path))
        {
            if (stream == null) return null;
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            warn("Could not read {}: {}", path, e.getMessage());
            return null;
        }
    }

    /** Logs through the mod logger when Forge is up; silent in pure JUnit. */
    private static void warn(String message, Object... args)
    {
        try
        {
            com.chemical.ChemicalMod.LOGGER.warn(message, args);
        }
        catch (Throwable ignored)
        {
            // pure-JUnit runs have no Forge logger
        }
    }
}
