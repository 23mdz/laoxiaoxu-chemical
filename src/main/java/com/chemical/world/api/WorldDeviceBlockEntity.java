package com.chemical.world.api;

import com.chemical.api.NamespacedId;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;
import java.util.Optional;

/**
 * Platform base block entity of a world device (ADR-001 D7, P4b).
 *
 * <p>An add-on subclasses this class, registers the concrete block entity
 * type, block and item with its own {@code DeferredRegister} under its own
 * mod id, and returns its {@link WorldDeviceRuntime} from
 * {@link #createRuntime()}. The platform never registers the add-on objects
 * and never claims the add-on namespace.</p>
 *
 * <p>The base owns the server tick, {@code markDirty} forwarding, lifecycle
 * callbacks and exception isolation. It resolves the bound descriptor from
 * {@link WorldDevices#registry()} by device id. In a real Forge server the
 * registry key of the block entity type and of the block state is also
 * compared with the declared resources; a mismatch makes the device
 * unavailable (NBT preserved, runtime never called). A {@code null} type is
 * accepted only so plain headless JUnit can construct the base; Forge always
 * passes the registered type.</p>
 *
 * <h2>NBT</h2>
 * {@link #load(CompoundTag)} and {@link #saveAdditional(CompoundTag)} use the
 * versioned {@link WorldDeviceNbt} envelope. The base snapshots the original
 * tag and, whenever the device is unavailable, failed, or the envelope is
 * legacy/future/mismatched/malformed, writes the original keys back untouched
 * and never calls the runtime. A healthy device asks the runtime for its
 * payload and writes it through {@link WorldDeviceNbt#save}, which preserves
 * unknown top-level keys and unknown envelope fields.</p>
 *
 * <p>Add-ons that need an explicit legacy adapter can override
 * {@link #load(CompoundTag)}: migrate the old tag in place (for example with
 * {@link WorldDeviceNbt#adoptLegacy}) and call {@code super.load(tag)}. The
 * P4b-1 base by itself never guesses legacy data.</p>
 */
public abstract class WorldDeviceBlockEntity extends BlockEntity
{
    private final NamespacedId deviceId;
    private final int runtimeDataVersion;
    private final WorldDeviceRuntimeHost host;

    /**
     * @param type               registered block entity type; {@code null} only in headless tests
     * @param pos                block position
     * @param state              block state
     * @param deviceId           bound world device id declared with {@link WorldDevices}
     * @param runtimeDataVersion add-on payload version, at least 1
     */
    protected WorldDeviceBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state,
                                     NamespacedId deviceId, int runtimeDataVersion)
    {
        super(type, pos, state);
        if (deviceId == null)
        {
            throw new IllegalArgumentException("deviceId must not be null");
        }
        if (runtimeDataVersion < 1)
        {
            throw new IllegalArgumentException("runtimeDataVersion must be >= 1");
        }
        this.deviceId = deviceId;
        this.runtimeDataVersion = runtimeDataVersion;
        Resolution resolution = resolve(type, state, deviceId);
        this.host = new WorldDeviceRuntimeHost(resolution.device, deviceId,
                runtimeDataVersion, this::createRuntime, new ContextSource(), resolution.reason);
    }

    /**
     * Creates the add-on runtime for this block entity.
     *
     * <p>Called lazily on the first lifecycle callback (after construction has
     * finished), at most once. Returning {@code null} or throwing a
     * {@link RuntimeException} disables the device and records a failure.</p>
     */
    protected abstract WorldDeviceRuntime createRuntime();

    /** Device id this block entity was constructed for. */
    public final NamespacedId deviceId()
    {
        return deviceId;
    }

    /** Add-on payload version declared by this block entity. */
    public final int runtimeDataVersion()
    {
        return runtimeDataVersion;
    }

    /** Current runtime lifecycle state. */
    public final WorldDeviceLifecycle lifecycleState()
    {
        return host.state();
    }

    /** True once a failure disabled ticking. */
    public final boolean tickDisabled()
    {
        return host.tickDisabled();
    }

    /** Bounded failure records, oldest first (at most {@link WorldDeviceFailure#MAX_RECORDED}). */
    public final List<WorldDeviceFailure> failures()
    {
        return host.failures();
    }

    /** Total number of failures recorded for this block entity. */
    public final long failureCount()
    {
        return host.failureCount();
    }

    /** Category of the last envelope load attempt, or {@code null} before one. */
    public final WorldDeviceNbt.LoadStatus lastLoadStatus()
    {
        return host.lastLoadStatus();
    }

    /** Category of the last written save attempt, or {@code null} before one. */
    public final WorldDeviceNbt.SaveStatus lastSaveStatus()
    {
        return host.lastSaveStatus();
    }

    /** The bound descriptor, or empty when the device is unavailable. */
    public final Optional<WorldDeviceSpi> boundDevice()
    {
        return Optional.ofNullable(host.device());
    }

    /** True while the device is bound and its runtime is READY or ACTIVE. */
    public final boolean usable()
    {
        return host.usable();
    }

    /**
     * Server tick entry point. Client-side calls are ignored. Forge installs
     * this through {@link WorldDeviceBlock#getTicker}.
     */
    public static void serverTick(Level level, BlockPos pos, BlockState state,
                                  WorldDeviceBlockEntity blockEntity)
    {
        if (level == null || level.isClientSide)
        {
            return;
        }
        blockEntity.tickServer();
    }

    /** Ticks the runtime once; ignored on a client level or when disabled. */
    public final void tickServer()
    {
        Level level = getLevel();
        if (level != null && level.isClientSide)
        {
            return;
        }
        host.tick();
    }

    /**
     * Menu-open callback entry point. The platform menu helper
     * ({@link WorldDeviceMenus#openMenu}) calls this only after its
     * distance/interaction/availability checks and a successful add-on menu
     * open; the runtime callback is isolated by the host.
     */
    public final void notifyMenuOpened()
    {
        host.onMenuOpened();
    }

    /**
     * Dispatches one server-validated action envelope to the runtime. The
     * network dispatcher performs the online/distance/permission/ownership/
     * version/rate checks first; this method only re-checks that the envelope
     * targets this device and that the device is READY or ACTIVE.
     *
     * @return true only when the runtime {@code onAction} callback completed
     *         without throwing; failures are recorded and isolated
     */
    public final boolean notifyAction(WorldDeviceActionEnvelope envelope)
    {
        if (envelope == null || !deviceId.equals(envelope.deviceId()))
        {
            return false;
        }
        return host.onAction(envelope);
    }

    /** Called by {@link WorldDeviceBlock#setPlacedBy}; not part of the add-on API. */
    void notifyPlaced()
    {
        host.onPlaced();
    }

    /** Called by {@link WorldDeviceBlock#onRemove}; not part of the add-on API. */
    void notifyBlockRemoved()
    {
        host.onRemoved();
    }

    @Override
    public void load(CompoundTag tag)
    {
        CompoundTag incoming = tag == null ? new CompoundTag() : tag;
        super.load(incoming);
        host.load(incoming);
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        host.save(tag);
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        host.onLoad();
    }

    @Override
    public void onChunkUnloaded()
    {
        host.onUnload();
        super.onChunkUnloaded();
    }

    @Override
    public void setRemoved()
    {
        host.removedFromLevel();
        super.setRemoved();
    }

    private static Resolution resolve(BlockEntityType<?> type, BlockState state,
                                      NamespacedId deviceId)
    {
        Optional<WorldDeviceRegistry.Entry> found = WorldDevices.registry().entry(deviceId);
        if (found.isEmpty())
        {
            return new Resolution(null, "device '" + deviceId + "' is not declared");
        }
        WorldDeviceRegistry.Entry entry = found.get();
        if (!entry.bound())
        {
            return new Resolution(null, "device '" + deviceId + "' is not bound (registry state "
                    + entry.state() + ")");
        }
        WorldDeviceSpi device = entry.device();
        if (type == null)
        {
            return new Resolution(device, "");
        }
        try
        {
            WorldDeviceResources resources = device.resources();
            if (resources == null)
            {
                return new Resolution(null, "device '" + deviceId
                        + "' has no declared resources");
            }
            NamespacedId actualType =
                    namespaced(ForgeRegistries.BLOCK_ENTITY_TYPES.getKey(type));
            if (!resources.blockEntityType().equals(actualType))
            {
                return new Resolution(null, "block entity type '" + actualType
                        + "' does not match declared '"
                        + resources.blockEntityType() + "'");
            }
            Block block = state == null ? null : state.getBlock();
            NamespacedId actualBlock =
                    namespaced(block == null ? null : ForgeRegistries.BLOCKS.getKey(block));
            if (!resources.block().equals(actualBlock))
            {
                return new Resolution(null, "block '" + actualBlock
                        + "' does not match declared '" + resources.block() + "'");
            }
        }
        catch (RuntimeException error)
        {
            return new Resolution(null, "Forge registry binding check failed: "
                    + error.getClass().getSimpleName());
        }
        return new Resolution(device, "");
    }

    private static NamespacedId namespaced(ResourceLocation location)
    {
        if (location == null)
        {
            return null;
        }
        return new NamespacedId(location.getNamespace(), location.getPath());
    }

    private record Resolution(WorldDeviceSpi device, String reason)
    {
    }

    private final class ContextSource implements WorldDeviceRuntimeHost.Source
    {
        @Override
        public Level level()
        {
            return getLevel();
        }

        @Override
        public BlockPos pos()
        {
            return getBlockPos();
        }

        @Override
        public BlockState state()
        {
            return getBlockState();
        }

        @Override
        public boolean isClientSide()
        {
            Level level = getLevel();
            return level != null && level.isClientSide;
        }

        @Override
        public void markDirty()
        {
            setChanged();
        }
    }
}
