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

import java.util.Locale;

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
    private final double[] pendingMoles = new double[NeoReactorEngine.SPECIES_IDS.size()];
    private boolean hasPending;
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
        lastStatus = "reactor[" + pos.toShortString() + "] in=" + f3(be.getInputMoles())
                + "mol out=" + f3(be.getOutputMoles())
                + "mol T=" + f1(be.temperatureK) + "K ticks=" + be.ticks
                + " ethanol=" + f3(be.getEthanolMoles())
                + " acetic_acid=" + f3(be.getAceticAcidMoles())
                + " ethyl_acetate=" + f3(be.getEthylAcetateMoles())
                + " water=" + f3(be.getWaterMoles());
        if ((be.ticks & 20L) == 0L) be.setChanged();
    }

    private NeoReactorEngine ensureEngine()
    {
        if (engine != null) return engine;
        if (engineFailed) return null;
        if (NeoData.loadCount() == 0) return null;
        NeoReactorEngine created = NeoData.newReactorEngine();
        if (created == null)
        {
            engineFailed = true;
            return null;
        }
        engine = created;
        if (hasPending)
        {
            for (int i = 0; i < pendingMoles.length; i++)
                engine.setMoles(NeoReactorEngine.SPECIES_IDS.get(i), pendingMoles[i]);
            hasPending = false;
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
            pendingMoles[speciesIndex(NeoReactorEngine.ETHANOL)] += batches;
            pendingMoles[speciesIndex(NeoReactorEngine.ACETIC_ACID)] += batches;
            hasPending = true;
        }
        setChanged();
    }

    public void addFeed(double batches)
    {
        addInput(batches);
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
            pendingMoles[speciesIndex(NeoReactorEngine.WATER)] += moles;
            hasPending = true;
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
        if (engine != null) return engine.moles(id);
        return hasPending ? pendingMoles[speciesIndex(id)] : 0.0;
    }

    private static int speciesIndex(String id)
    {
        int index = NeoReactorEngine.SPECIES_IDS.indexOf(id);
        if (index < 0) throw new IllegalArgumentException("unknown reactor species " + id);
        return index;
    }

    public double getTemperatureK()
    {
        return temperatureK;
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
        return "reactor[" + worldPosition.toShortString() + "] in=" + f3(getInputMoles())
                + "mol out=" + f3(getOutputMoles()) + "mol T=" + f1(temperatureK)
                + "K ticks=" + ticks
                + " ethanol=" + f3(getEthanolMoles())
                + " acetic_acid=" + f3(getAceticAcidMoles())
                + " ethyl_acetate=" + f3(getEthylAcetateMoles())
                + " water=" + f3(getWaterMoles());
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
        double[] values = {safe(ethanol), safe(aceticAcid), safe(ethylAcetate), safe(water)};
        if (engine != null)
        {
            for (int i = 0; i < values.length; i++)
                engine.setMoles(NeoReactorEngine.SPECIES_IDS.get(i), values[i]);
            hasPending = false;
        }
        else
        {
            System.arraycopy(values, 0, pendingMoles, 0, values.length);
            hasPending = true;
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
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        double loadedTemperature = tag.getDouble("temperatureK");
        temperatureK = Double.isFinite(loadedTemperature) && loadedTemperature > 0.0
                ? loadedTemperature : 298.15;
        ticks = Math.max(0L, tag.getLong("ticks"));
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
