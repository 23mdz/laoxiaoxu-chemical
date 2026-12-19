package com.chemical.neoforge;

import com.chemical.ChemConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * V20 P3 reactor block entity. The P1 first-order surrogate is replaced by the
 * ported simulation kernel: the migrated {@code esterification} data is mapped
 * to a {@link NeoReactorEngine} (forward + reverse ODE steps) and advanced with
 * the ported {@link com.chemical.sim.Rk4Solver} once per server tick.
 *
 * <p>Species inventory: ethanol, acetic acid, ethyl acetate and water. NBT
 * fields are {@code ethanolMoles}, {@code aceticAcidMoles},
 * {@code ethylAcetateMoles}, {@code waterMoles}, {@code temperatureK} and
 * {@code ticks}. Older P1/P2 saves ({@code inputMoles} only) migrate that water
 * pool into {@code waterMoles}; the old surrogate {@code outputMoles} has no
 * species meaning and is dropped.</p>
 */
public class NeoReactorBlockEntity extends BlockEntity implements MenuProvider
{
    private NeoReactorEngine engine;
    private boolean engineFailed;
    private final Map<String, Double> pendingMoles = new LinkedHashMap<>();
    private String networkId = NeoReactorEngine.NETWORK_ESTERIFICATION;
    private double temperatureK = 298.15;
    private long ticks;
    private static volatile String lastStatus = "no reactor ticked yet";

    private final ContainerData dataAccess = new ContainerData()
    {
        @Override
        public int get(int index)
        {
            return switch (index)
            {
                case 0 -> milli(getInputMoles());
                case 1 -> milli(getOutputMoles());
                case 2 -> centi(temperatureK);
                case 3 -> (int) Math.min(Integer.MAX_VALUE, Math.max(0L, ticks));
                case 4 -> milli(getEthanolMoles());
                case 5 -> milli(getAceticAcidMoles());
                case 6 -> milli(getEthylAcetateMoles());
                case 7 -> milli(getWaterMoles());
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value)
        {
            // Data-slot writes only happen on the client menu copy.
        }

        @Override
        public int getCount()
        {
            return NeoReactorMenu.DATA_COUNT;
        }
    };

    public NeoReactorBlockEntity(BlockPos pos, BlockState state)
    {
        super(NeoContent.REACTOR_BE.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, NeoReactorBlockEntity be)
    {
        if (level.isClientSide) return;
        be.temperatureK = NeoDeviceLogic.coolReactor(be.temperatureK);
        be.ticks++;
        NeoReactorEngine eng = be.ensureEngine();
        if (eng != null)
        {
            eng.setTemperatureK(be.temperatureK);
            eng.tick(ChemConstants.TICK_SECONDS);
            // The kernel's reaction enthalpy feeds back into the stored
            // temperature; external cooling/mantle heat still act next tick.
            be.temperatureK = eng.temperatureK();
        }
        lastStatus = be.status();
        if ((be.ticks & 20L) == 0L) be.setChanged();
    }

    private NeoReactorEngine ensureEngine()
    {
        if (engine != null) return engine;
        if (engineFailed) return null;
        if (NeoData.loadCount() == 0) return null;
        NeoReactorEngine created = NeoData.newReactorEngine(networkId);
        if (created == null)
        {
            engineFailed = true;
            return null;
        }
        engine = created;
        if (!pendingMoles.isEmpty())
        {
            for (Map.Entry<String, Double> entry : pendingMoles.entrySet())
                if (engine.hasSpecies(entry.getKey()))
                    engine.setMoles(entry.getKey(), entry.getValue());
            pendingMoles.clear();
        }
        return engine;
    }

    /** Adds one or more data batches (about 1 mol ethanol + 1 mol acetic acid each). */
    public void addInput(double batches)
    {
        if (!(batches > 0.0) || !Double.isFinite(batches)) return;
        NeoReactorEngine eng = ensureEngine();
        if (eng != null)
        {
            eng.chargeFeed(batches);
        }
        else
        {
            chargePrimaryPending(batches);
        }
        setChanged();
    }

    public void addFeed(double batches)
    {
        addInput(batches);
    }

    /** Adds one batch of the named feed step; false when the network has no such feed. */
    public boolean chargeReaction(String feedKey, double batches)
    {
        if (feedKey == null || !(batches > 0.0) || !Double.isFinite(batches)) return false;
        NeoReactorEngine eng = ensureEngine();
        if (eng != null)
        {
            if (!eng.hasFeed(feedKey)) return false;
            eng.chargeReaction(feedKey, batches);
            setChanged();
            return true;
        }
        Map<String, Double> feed = NeoData.networkFeeds(networkId).get(feedKey);
        if (feed == null || feed.isEmpty()) return false;
        for (Map.Entry<String, Double> entry : feed.entrySet())
            pendingMoles.merge(entry.getKey(), batches * entry.getValue(), Double::sum);
        setChanged();
        return true;
    }

    private void chargePrimaryPending(double batches)
    {
        String key = NeoData.primaryFeedKey(networkId);
        Map<String, Double> feed = key == null || key.isEmpty()
                ? Map.of() : NeoData.networkFeeds(networkId).getOrDefault(key, Map.of());
        if (feed.isEmpty() && NeoReactorEngine.NETWORK_ESTERIFICATION.equals(networkId))
        {
            // Before the server data pack loads, keep the P3 pending semantics.
            pendingMoles.merge(NeoReactorEngine.ETHANOL, batches, Double::sum);
            pendingMoles.merge(NeoReactorEngine.ACETIC_ACID, batches, Double::sum);
            return;
        }
        for (Map.Entry<String, Double> entry : feed.entrySet())
            pendingMoles.merge(entry.getKey(), batches * entry.getValue(), Double::sum);
    }

    /** Network name of this reactor ({@code esterification}, {@code multi}, {@code channels}). */
    public String networkId()
    {
        return networkId;
    }

    /**
     * Switches the reactor to another probed network, keeping the amounts of
     * species both networks share. Returns false for an unknown network name.
     */
    public boolean setNetwork(String id)
    {
        if (id == null || !NeoReactorEngine.NETWORK_IDS.contains(id)) return false;
        if (id.equals(networkId)) return true;
        Map<String, Double> snapshot = speciesMolesSnapshot();
        networkId = id;
        engine = null;
        engineFailed = false;
        pendingMoles.clear();
        NeoReactorEngine created = NeoData.newReactorEngine(networkId);
        if (created != null)
        {
            for (Map.Entry<String, Double> entry : snapshot.entrySet())
                if (created.hasSpecies(entry.getKey()))
                    created.setMoles(entry.getKey(), entry.getValue());
            engine = created;
        }
        else
        {
            engineFailed = true;
            pendingMoles.putAll(snapshot);
        }
        setChanged();
        return true;
    }

    /** Snapshot of every species known to the current engine or pending map. */
    public Map<String, Double> speciesMolesSnapshot()
    {
        if (engine != null) return engine.speciesMoles();
        return new LinkedHashMap<>(pendingMoles);
    }

    /** Pump-to-reactor water input entry point (water is solved as a species). */
    public void addWaterInput(double moles)
    {
        if (!(moles > 0.0) || !Double.isFinite(moles)) return;
        NeoReactorEngine eng = ensureEngine();
        if (eng != null)
        {
            eng.addWater(moles);
        }
        else
        {
            pendingMoles.merge(NeoReactorEngine.WATER, moles, Double::sum);
        }
        setChanged();
    }

    /** Read-only water inventory used by the P2b pump line and tests. */
    public double getWaterInput()
    {
        return getWaterMoles();
    }

    public double getWaterMoles()
    {
        return storedMoles(NeoReactorEngine.WATER);
    }

    public double getEthanolMoles()
    {
        return storedMoles(NeoReactorEngine.ETHANOL);
    }

    public double getAceticAcidMoles()
    {
        return storedMoles(NeoReactorEngine.ACETIC_ACID);
    }

    public double getEthylAcetateMoles()
    {
        return storedMoles(NeoReactorEngine.ETHYL_ACETATE);
    }

    /** Total reactant inventory (ethanol + acetic acid). */
    public double getInputMoles()
    {
        return getEthanolMoles() + getAceticAcidMoles();
    }

    /** Product output (ethyl acetate). */
    public double getOutputMoles()
    {
        return getEthylAcetateMoles();
    }

    private double storedMoles(String id)
    {
        if (engine != null) return engine.hasSpecies(id) ? engine.moles(id) : 0.0;
        return pendingMoles.getOrDefault(id, 0.0);
    }

    /**
     * V20 P4b: total mass of the currently stored species in grams. Before the
     * server data pack has loaded, pending moles are converted with the ported
     * molar masses.
     */
    public double totalMassGrams()
    {
        if (engine != null) return engine.totalMassGrams();
        double total = 0.0;
        for (Map.Entry<String, Double> entry : pendingMoles.entrySet())
        {
            var substance = NeoData.substanceTable().substance(entry.getKey());
            if (substance != null) total += entry.getValue() * substance.molarMass();
        }
        return total;
    }

    public double getTemperatureK()
    {
        return temperatureK;
    }

    /** V20 P4c: reaction heat power of the engine's last derivative, W (positive = released into the vessel). */
    public double reactionPowerW()
    {
        return engine == null ? 0.0 : engine.reactionPowerW();
    }

    /** V20 P4c: heat capacity of the current holdup from the kernel Cp values, J/K. */
    public double heatCapacityJPerK()
    {
        return engine == null ? 0.0 : engine.heatCapacityJPerK();
    }

    /** V20 P4c: true when the engine's energy balance uses the loaded thermo Cp source. */
    public boolean usesThermoCp()
    {
        return engine != null && engine.hasHeatCapacitySource();
    }

    /** V20 P4c: species whose Cp was refreshed from thermo data on the engine's last tick. */
    public int thermoCpUpdated()
    {
        return engine == null ? 0 : engine.lastThermoCpCount();
    }

    public void setTemperatureK(double kelvin)
    {
        if (!Double.isFinite(kelvin)) return;
        temperatureK = Math.max(0.0, kelvin);
        if (engine != null) engine.setTemperatureK(temperatureK);
        setChanged();
    }

    /** Moves this reactor's temperature toward a target by a fraction of the gap. */
    public void heatToward(double targetK, double fraction)
    {
        temperatureK = NeoDeviceLogic.approach(temperatureK, targetK, fraction);
        setChanged();
    }

    public String status()
    {
        StringBuilder text = new StringBuilder("reactor[")
                .append(worldPosition.toShortString())
                .append("] net=").append(networkId)
                .append(" in=").append(f3(getInputMoles()))
                .append("mol out=").append(f3(getOutputMoles()))
                .append("mol T=").append(f1(temperatureK))
                .append("K ticks=").append(ticks)
                .append(" ethanol=").append(f3(getEthanolMoles()))
                .append(" acetic_acid=").append(f3(getAceticAcidMoles()))
                .append(" ethyl_acetate=").append(f3(getEthylAcetateMoles()))
                .append(" water=").append(f3(getWaterMoles()));
        for (Map.Entry<String, Double> entry : speciesMolesSnapshot().entrySet())
        {
            if (NeoReactorEngine.SPECIES_IDS.contains(entry.getKey())) continue;
            text.append(' ').append(entry.getKey()).append('=').append(f3(entry.getValue()));
        }
        return text.toString();
    }

    public static String lastStatus()
    {
        return lastStatus;
    }

    @Override
    public Component getDisplayName()
    {
        return Component.translatable("block.chemical.reactor");
    }

    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player)
    {
        return new NeoReactorMenu(containerId, playerInventory, worldPosition, dataAccess);
    }

    private static int milli(double moles)
    {
        return scaled(moles, 1000.0);
    }

    private static int centi(double kelvin)
    {
        return scaled(kelvin, 100.0);
    }

    private static int scaled(double value, double factor)
    {
        if (!Double.isFinite(value) || value <= 0.0) return 0;
        double scaled = value * factor;
        if (scaled >= Integer.MAX_VALUE) return Integer.MAX_VALUE;
        return (int) Math.round(scaled);
    }

    private static String f1(double value)
    {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String f3(double value)
    {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private void loadMoles(double ethanol, double aceticAcid, double ethylAcetate, double water)
    {
        Map<String, Double> values = new LinkedHashMap<>();
        values.put(NeoReactorEngine.ETHANOL, safe(ethanol));
        values.put(NeoReactorEngine.ACETIC_ACID, safe(aceticAcid));
        values.put(NeoReactorEngine.ETHYL_ACETATE, safe(ethylAcetate));
        values.put(NeoReactorEngine.WATER, safe(water));
        loadSpecies(values);
    }

    /** Replaces the species inventory with {@code values}; missing species become zero. */
    private void loadSpecies(Map<String, Double> values)
    {
        if (engine != null)
        {
            for (String id : engine.speciesIds())
                engine.setMoles(id, values.getOrDefault(id, 0.0));
        }
        else
        {
            pendingMoles.clear();
            pendingMoles.putAll(values);
        }
    }

    private static double safe(double value)
    {
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.putDouble("ethanolMoles", storedMoles(NeoReactorEngine.ETHANOL));
        tag.putDouble("aceticAcidMoles", storedMoles(NeoReactorEngine.ACETIC_ACID));
        tag.putDouble("ethylAcetateMoles", storedMoles(NeoReactorEngine.ETHYL_ACETATE));
        tag.putDouble("waterMoles", storedMoles(NeoReactorEngine.WATER));
        tag.putDouble("temperatureK", temperatureK);
        tag.putLong("ticks", ticks);
        tag.putString("network", networkId);
        CompoundTag speciesTag = new CompoundTag();
        for (Map.Entry<String, Double> entry : speciesMolesSnapshot().entrySet())
            speciesTag.putDouble(entry.getKey(), entry.getValue());
        tag.put("species", speciesTag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        double loadedTemperature = tag.getDouble("temperatureK");
        temperatureK = Double.isFinite(loadedTemperature) && loadedTemperature > 0.0
                ? loadedTemperature : 298.15;
        ticks = Math.max(0L, tag.getLong("ticks"));
        String loadedNetwork = tag.getString("network");
        if (!loadedNetwork.isBlank() && NeoReactorEngine.NETWORK_IDS.contains(loadedNetwork)
                && !loadedNetwork.equals(networkId))
        {
            networkId = loadedNetwork;
            engine = null;
            engineFailed = false;
            pendingMoles.clear();
        }
        CompoundTag speciesTag = tag.getCompound("species");
        if (!speciesTag.getAllKeys().isEmpty())
        {
            Map<String, Double> values = new LinkedHashMap<>();
            for (String key : speciesTag.getAllKeys())
                values.put(key, safe(speciesTag.getDouble(key)));
            loadSpecies(values);
            return;
        }
        boolean hasSpecies = tag.contains("ethanolMoles") || tag.contains("aceticAcidMoles")
                || tag.contains("ethylAcetateMoles") || tag.contains("waterMoles");
        if (hasSpecies)
        {
            loadMoles(tag.getDouble("ethanolMoles"), tag.getDouble("aceticAcidMoles"),
                    tag.getDouble("ethylAcetateMoles"), tag.getDouble("waterMoles"));
        }
        else if (tag.contains("inputMoles"))
        {
            // P1/P2 saves stored the pump water feed in inputMoles; keep it as
            // water. The old surrogate outputMoles has no species meaning.
            loadMoles(0.0, 0.0, 0.0, tag.getDouble("inputMoles"));
        }
        else
        {
            loadMoles(0.0, 0.0, 0.0, 0.0);
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries)
    {
        CompoundTag tag = new CompoundTag();
        saveAdditional(tag, registries);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
