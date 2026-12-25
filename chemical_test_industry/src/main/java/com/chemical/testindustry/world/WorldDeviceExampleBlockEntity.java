package com.chemical.testindustry.world;

import com.chemical.testindustry.TestIndustryRegistries;
import com.chemical.world.api.WorldDeviceBlockEntity;
import com.chemical.world.api.WorldDeviceNbt;
import com.chemical.world.api.WorldDeviceRuntime;
import com.chemical.world.api.WorldDeviceSpi;
import com.chemical.world.api.WorldDevices;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Optional;

/**
 * Block entity of the minimal world-device example.
 *
 * <p>The addon registers the concrete block entity type itself in
 * {@link TestIndustryRegistries}. This class extends the platform
 * {@link WorldDeviceBlockEntity}, so the platform owns the server tick, the
 * lifecycle callbacks, exception isolation, {@code markDirty} forwarding and the
 * versioned NBT envelope. The addon only supplies
 * {@link WorldDeviceExampleRuntime} from {@link #createRuntime()} and the
 * addon-owned menu data view.</p>
 *
 * <h2>NBT</h2>
 * New saves use the platform envelope
 * {@code chemical_test_industry:example_device}, protocol 1, runtime data
 * version {@value #RUNTIME_DATA_VERSION} and the runtime payload. The
 * {@link #load(CompoundTag)} override is an <em>illustrative</em> legacy
 * adapter: a save written by a pre-SPI version of the block with top-level
 * {@code level}/{@code ticks} keys is migrated explicitly through
 * {@code WorldDeviceNbt.adoptLegacy} before the base reads it. The adapter runs
 * only when the device is bound; an unbound device, a future envelope and a
 * malformed envelope are left to the platform's preserve rules and are never
 * rewritten. A real add-on replaces the key names with its own historical ones.
 */
public class WorldDeviceExampleBlockEntity extends WorldDeviceBlockEntity
{
    /** Runtime payload version of the example device. */
    public static final int RUNTIME_DATA_VERSION = 1;

    /** Top-level legacy keys the illustrative adapter reads (kept by the platform). */
    static final String LEGACY_LEVEL_KEY = "level";
    static final String LEGACY_TICKS_KEY = "ticks";

    private final WorldDeviceExampleRuntime runtime = new WorldDeviceExampleRuntime();

    /** Production constructor used by the registered block entity type. */
    public WorldDeviceExampleBlockEntity(BlockPos pos, BlockState state)
    {
        this(TestIndustryRegistries.EXAMPLE_DEVICE_BLOCK_ENTITY.get(), pos, state);
    }

    /**
     * Type-injected constructor used by headless tests: no Forge block-entity
     * registry is required when the type is {@code null}.
     */
    WorldDeviceExampleBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state)
    {
        super(type, pos, state, WorldDeviceExample.deviceId(), RUNTIME_DATA_VERSION);
    }

    @Override
    protected WorldDeviceRuntime createRuntime()
    {
        return runtime;
    }

    /** The example runtime; package-private for the addon's headless tests. */
    WorldDeviceExampleRuntime runtime()
    {
        return runtime;
    }

    /** Current level, always in {@code [0, 3]}. */
    public int level()
    {
        return runtime.level();
    }

    /** Server ticks processed by this instance since the state was last loaded. */
    public int ticks()
    {
        return runtime.ticks();
    }

    @Override
    public void load(CompoundTag tag)
    {
        if (tag != null && !WorldDeviceNbt.hasEnvelope(tag)
                && (tag.contains(LEGACY_LEVEL_KEY) || tag.contains(LEGACY_TICKS_KEY)))
        {
            Optional<WorldDeviceSpi> device = boundDevice();
            if (device.isPresent())
            {
                CompoundTag payload = new CompoundTag();
                payload.putInt(WorldDeviceExampleRuntime.TAG_LEVEL,
                        WorldDeviceExampleRuntime.clampLevel(tag.getInt(LEGACY_LEVEL_KEY)));
                payload.putInt(WorldDeviceExampleRuntime.TAG_TICKS,
                        Math.max(0, tag.getInt(LEGACY_TICKS_KEY)));
                WorldDeviceNbt.adoptLegacy(tag, device.get(), RUNTIME_DATA_VERSION, payload);
            }
        }
        super.load(tag);
    }

    /**
     * Live server-side view for the addon menu's vanilla {@code ContainerData}
     * slots. The client menu uses its own {@code SimpleContainerData}; the
     * server remains authoritative and {@link #set(int, int)} is ignored.
     */
    public ContainerData createContainerData()
    {
        return new ContainerData()
        {
            @Override
            public int get(int index)
            {
                return switch (index)
                {
                    case WorldDeviceExampleMenu.DATA_LEVEL -> runtime.level();
                    case WorldDeviceExampleMenu.DATA_TICKS -> runtime.ticks();
                    default -> 0;
                };
            }

            @Override
            public void set(int index, int value)
            {
                // Server-owned state: client-provided data slots are never written back.
            }

            @Override
            public int getCount()
            {
                return WorldDeviceExampleMenu.DATA_COUNT;
            }
        };
    }
}
