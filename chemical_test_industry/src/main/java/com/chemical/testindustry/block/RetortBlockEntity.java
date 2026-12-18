package com.chemical.testindustry.block;

import com.chemical.api.DeviceSpi;
import com.chemical.api.NamespacedId;
import com.chemical.testindustry.TestIndustryIds;
import com.chemical.testindustry.TestIndustryRegistries;
import com.chemical.testindustry.device.RetortDevice;
import com.chemical.testindustry.menu.RetortMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Block entity of the addon retort: persists its state to NBT and is the
 * runtime adapter that drives the public {@code DeviceSpi.tick} callback.
 *
 * <p>NBT shape: {@code data_version=1} plus {@code mode},
 * {@code charge_permille}, {@code completed_batches},
 * {@code last_temperature_c} and the independent {@code completed_research}
 * list. Every value is clamped or sanitized on load so an old, hand-edited or
 * future save cannot inject out-of-range state; unknown future
 * {@code data_version} values are ignored instead of misread.</p>
 */
public class RetortBlockEntity extends BlockEntity implements MenuProvider
{
    /** Current NBT layout version. */
    public static final int DATA_VERSION = 1;
    /** NBT key of the layout version. */
    public static final String TAG_DATA_VERSION = "data_version";
    /** NBT key of the mode. */
    public static final String TAG_MODE = "mode";
    /** NBT key of the charge in permille. */
    public static final String TAG_CHARGE_PERMILLE = "charge_permille";
    /** NBT key of the completed batch count. */
    public static final String TAG_COMPLETED_BATCHES = "completed_batches";
    /** NBT key of the last temperature in degrees Celsius. */
    public static final String TAG_LAST_TEMPERATURE_C = "last_temperature_c";
    /** NBT key of the independent research progress list. */
    public static final String TAG_COMPLETED_RESEARCH = "completed_research";

    /** Lowest valid mode index. */
    public static final int MIN_MODE = 0;
    /** Highest valid mode index. */
    public static final int MAX_MODE = 2;
    /** Maximum charge in permille. */
    public static final int MAX_CHARGE_PERMILLE = 1000;
    /** Maximum number of research ids kept in NBT. */
    public static final int MAX_RESEARCH_IDS = 64;
    /** Lowest accepted temperature, degrees Celsius. */
    public static final double MIN_TEMPERATURE_C = -50.0;
    /** Highest accepted temperature, degrees Celsius. */
    public static final double MAX_TEMPERATURE_C = 1000.0;
    /** Default temperature, degrees Celsius. */
    public static final double DEFAULT_TEMPERATURE_C = 20.0;

    private int mode;
    private int chargePermille;
    private int completedBatches;
    private double lastTemperatureC = DEFAULT_TEMPERATURE_C;
    private final List<String> completedResearch = new ArrayList<>();
    private final RetortDevice runtimeDevice = new RetortDevice();

    /** Production constructor used by the block entity type. */
    public RetortBlockEntity(BlockPos pos, BlockState state)
    {
        this(TestIndustryRegistries.RETORT_BLOCK_ENTITY.get(), pos, state);
    }

    /**
     * Type-injected constructor used by tests to build a headless instance
     * without the Forge block-entity registry.
     */
    RetortBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state)
    {
        super(type, pos, state);
    }

    // ------------------------------------------------------------ persistence ----

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.putInt(TAG_DATA_VERSION, DATA_VERSION);
        tag.putInt(TAG_MODE, mode);
        tag.putInt(TAG_CHARGE_PERMILLE, chargePermille);
        tag.putInt(TAG_COMPLETED_BATCHES, completedBatches);
        tag.putDouble(TAG_LAST_TEMPERATURE_C, lastTemperatureC);
        ListTag research = new ListTag();
        for (String id : completedResearch) research.add(StringTag.valueOf(id));
        tag.put(TAG_COMPLETED_RESEARCH, research);
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        int version = tag.contains(TAG_DATA_VERSION) ? tag.getInt(TAG_DATA_VERSION) : 1;
        if (version < 1 || version > DATA_VERSION)
        {
            // Unknown layout: keep safe defaults rather than misreading fields.
            mode = MIN_MODE;
            chargePermille = 0;
            completedBatches = 0;
            lastTemperatureC = DEFAULT_TEMPERATURE_C;
            completedResearch.clear();
            return;
        }
        mode = clamp(tag.contains(TAG_MODE) ? tag.getInt(TAG_MODE) : MIN_MODE, MIN_MODE, MAX_MODE);
        chargePermille = clamp(tag.contains(TAG_CHARGE_PERMILLE) ? tag.getInt(TAG_CHARGE_PERMILLE) : 0,
                0, MAX_CHARGE_PERMILLE);
        completedBatches = Math.max(0,
                tag.contains(TAG_COMPLETED_BATCHES) ? tag.getInt(TAG_COMPLETED_BATCHES) : 0);
        double temperature = tag.contains(TAG_LAST_TEMPERATURE_C)
                ? tag.getDouble(TAG_LAST_TEMPERATURE_C) : DEFAULT_TEMPERATURE_C;
        lastTemperatureC = Double.isFinite(temperature)
                ? clamp(temperature, MIN_TEMPERATURE_C, MAX_TEMPERATURE_C) : DEFAULT_TEMPERATURE_C;
        completedResearch.clear();
        ListTag research = tag.getList(TAG_COMPLETED_RESEARCH, Tag.TAG_STRING);
        for (int i = 0; i < research.size() && completedResearch.size() < MAX_RESEARCH_IDS; i++)
        {
            String raw = research.getString(i);
            if (isOwnedResearchId(raw) && !completedResearch.contains(raw)) completedResearch.add(raw);
        }
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        return saveWithoutMetadata();
    }

    @Nullable
    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    // ------------------------------------------------------------- runtime ----

    /** Server tick adapter: drives the public {@code DeviceSpi.tick} callback. */
    public static void serverTick(Level level, BlockPos pos, BlockState state, RetortBlockEntity retort)
    {
        if (level == null || level.isClientSide) return;
        int previousCharge = retort.chargePermille;
        int previousBatches = retort.completedBatches;
        try
        {
            retort.runtimeDevice.tick(new DeviceSpi.TickContext(TestIndustryIds.DEVICE_RETORT,
                    0.05, level.getGameTime(), Map.of("powerW", powerForMode(retort.mode))));
        }
        catch (Exception error)
        {
            return;
        }
        double energy = retort.runtimeDevice.energyJ();
        retort.chargePermille = (int) Math.min(MAX_CHARGE_PERMILLE,
                Math.max(0L, Math.round(energy / 30.0)));
        retort.lastTemperatureC = DEFAULT_TEMPERATURE_C + retort.mode * 40.0
                + retort.chargePermille * 0.1;
        if (retort.chargePermille >= MAX_CHARGE_PERMILLE)
        {
            retort.chargePermille = 0;
            retort.completedBatches++;
            retort.runtimeDevice.reset();
            retort.lastTemperatureC = DEFAULT_TEMPERATURE_C + retort.mode * 40.0;
        }
        if (retort.chargePermille != previousCharge || retort.completedBatches != previousBatches)
            retort.setChanged();
    }

    private static double powerForMode(int mode)
    {
        return switch (mode)
        {
            case 0 -> 400.0;
            case 1 -> 800.0;
            default -> 1200.0;
        };
    }

    // ------------------------------------------------------------- menu ----

    @Override
    public Component getDisplayName()
    {
        return Component.translatable("container.chemical_test_industry.retort");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory inventory, Player player)
    {
        return new RetortMenu(TestIndustryRegistries.RETORT_MENU.get(), containerId, inventory,
                getBlockPos(), createContainerData());
    }

    /** Live view of the block-entity fields for menu data slots. */
    public ContainerData createContainerData()
    {
        return new ContainerData()
        {
            @Override
            public int get(int index)
            {
                return switch (index)
                {
                    case RetortMenu.DATA_MODE -> mode;
                    case RetortMenu.DATA_CHARGE_PERMILLE -> chargePermille;
                    case RetortMenu.DATA_BATCHES -> completedBatches;
                    case RetortMenu.DATA_TEMPERATURE_CENTI -> (int) Math.round(lastTemperatureC * 100.0);
                    case RetortMenu.DATA_RESEARCH -> completedResearch.size();
                    default -> 0;
                };
            }

            @Override
            public void set(int index, int value)
            {
                switch (index)
                {
                    case RetortMenu.DATA_MODE -> mode = clamp(value, MIN_MODE, MAX_MODE);
                    case RetortMenu.DATA_CHARGE_PERMILLE -> chargePermille =
                            clamp(value, 0, MAX_CHARGE_PERMILLE);
                    case RetortMenu.DATA_BATCHES -> completedBatches = Math.max(0, value);
                    case RetortMenu.DATA_TEMPERATURE_CENTI -> lastTemperatureC =
                            clamp(value / 100.0, MIN_TEMPERATURE_C, MAX_TEMPERATURE_C);
                    case RetortMenu.DATA_RESEARCH ->
                    {
                        // Research progress is server-owned; data slots are read-only here.
                    }
                    default ->
                    {
                    }
                }
            }

            @Override
            public int getCount()
            {
                return RetortMenu.DATA_COUNT;
            }
        };
    }

    // ----------------------------------------------------------- accessors ----

    /** Current mode, 0..2. */
    public int mode()
    {
        return mode;
    }

    /** Sets and clamps the mode. */
    public void setMode(int value)
    {
        mode = clamp(value, MIN_MODE, MAX_MODE);
    }

    /** Cycles MANUAL -> BOOST -> HI_POWER -> MANUAL. */
    public void toggleMode()
    {
        mode = (mode + 1) % (MAX_MODE + 1);
        setChanged();
    }

    /** Charge in permille, 0..1000. */
    public int chargePermille()
    {
        return chargePermille;
    }

    /** Sets and clamps the charge. */
    public void setChargePermille(int value)
    {
        chargePermille = clamp(value, 0, MAX_CHARGE_PERMILLE);
    }

    /** Number of completed batches. */
    public int completedBatches()
    {
        return completedBatches;
    }

    /** Sets the completed batch count (never negative). */
    public void setCompletedBatches(int value)
    {
        completedBatches = Math.max(0, value);
    }

    /** Last temperature, degrees Celsius. */
    public double lastTemperatureC()
    {
        return lastTemperatureC;
    }

    /** Sets and clamps the last temperature. */
    public void setLastTemperatureC(double value)
    {
        lastTemperatureC = Double.isFinite(value)
                ? clamp(value, MIN_TEMPERATURE_C, MAX_TEMPERATURE_C) : DEFAULT_TEMPERATURE_C;
    }

    /** Immutable view of the independent research progress. */
    public List<String> completedResearch()
    {
        return List.copyOf(completedResearch);
    }

    /** Records one addon-owned research id (other namespaces are ignored). */
    public void addCompletedResearch(String id)
    {
        if (isOwnedResearchId(id) && !completedResearch.contains(id)
                && completedResearch.size() < MAX_RESEARCH_IDS)
            completedResearch.add(id);
    }

    /** Removes all independent research progress. */
    public void clearCompletedResearch()
    {
        completedResearch.clear();
    }

    private static boolean isOwnedResearchId(String raw)
    {
        if (raw == null || raw.isBlank()) return false;
        try
        {
            return NamespacedId.parse(raw).namespace().equals(TestIndustryIds.OWNER);
        }
        catch (RuntimeException error)
        {
            return false;
        }
    }

    private static int clamp(int value, int min, int max)
    {
        return Math.max(min, Math.min(max, value));
    }

    private static double clamp(double value, double min, double max)
    {
        return Math.max(min, Math.min(max, value));
    }
}
