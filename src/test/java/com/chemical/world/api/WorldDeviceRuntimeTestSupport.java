package com.chemical.world.api;

import com.chemical.TestBootstrap;
import com.chemical.api.NamespacedId;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Shared fixtures for the P4b-1 world-device runtime tests. */
final class WorldDeviceRuntimeTestSupport
{
    static final NamespacedId DEVICE_ID = NamespacedId.parse("testindustry:retort");
    static final int RUNTIME_DATA_VERSION = 1;

    private WorldDeviceRuntimeTestSupport()
    {
    }

    static void bootstrap() throws ReflectiveOperationException
    {
        TestBootstrap.bootstrapOnce();
    }

    static WorldDeviceSpi.Descriptor descriptor()
    {
        return WorldDeviceTestSupport.descriptor("testindustry", "retort");
    }

    /** Declares and binds the shared test descriptor in the static facade registry. */
    static WorldDeviceSpi.Descriptor declareAndBind()
    {
        WorldDeviceSpi.Descriptor device = descriptor();
        WorldDevices.register(device);
        WorldDeviceRegistry.BindReport report =
                WorldDevices.bind(WorldDeviceTestSupport.FakeProbe.accepting(device));
        if (!report.allBound())
        {
            throw new IllegalStateException("test device did not bind: " + report);
        }
        return device;
    }

    static CompoundTag payload()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt("count", 7);
        tag.putString("label", "retort");
        return tag;
    }

    static CompoundTag readyTag(WorldDeviceSpi device, int runtimeDataVersion,
                                CompoundTag data)
    {
        CompoundTag tag = new CompoundTag();
        WorldDeviceNbt.save(tag, device, runtimeDataVersion, data);
        return tag;
    }

    static TestEntity entity(WorldDeviceRuntime runtime)
    {
        return new TestEntity(() -> runtime);
    }

    static TestEntity entity(Supplier<WorldDeviceRuntime> runtimeSupplier)
    {
        return new TestEntity(runtimeSupplier);
    }

    /** Recording runtime with explicit failure controls. */
    static final class FakeRuntime implements WorldDeviceRuntime
    {
        final List<String> events = new ArrayList<>();
        int loadCalls;
        int saveCalls;
        int tickCalls;
        int placedCalls;
        int onLoadCalls;
        int unloadCalls;
        int removedCalls;
        int menuCalls;
        int actionCalls;
        CompoundTag payload = new CompoundTag();
        CompoundTag loadedData;
        int loadedVersion = -1;
        WorldDeviceLifecycle seenLifecycle;
        NamespacedId seenDeviceId;
        boolean seenServerSide;
        BlockPos seenPos;
        WorldDeviceContext capturedContext;
        boolean tickMarksDirty;
        boolean returnNullSave;
        RuntimeException loadError;
        RuntimeException onLoadError;
        RuntimeException placedError;
        RuntimeException tickError;
        RuntimeException saveError;
        RuntimeException unloadError;
        RuntimeException removedError;
        RuntimeException menuError;
        RuntimeException actionError;
        WorldDeviceActionEnvelope seenAction;

        @Override
        public void onPlaced(WorldDeviceContext context)
        {
            events.add("onPlaced");
            placedCalls++;
            capture(context);
            if (placedError != null)
            {
                throw placedError;
            }
        }

        @Override
        public void onLoad(WorldDeviceContext context)
        {
            events.add("onLoad");
            onLoadCalls++;
            capture(context);
            if (onLoadError != null)
            {
                throw onLoadError;
            }
        }

        @Override
        public void onUnload(WorldDeviceContext context)
        {
            events.add("onUnload");
            unloadCalls++;
            capture(context);
            if (unloadError != null)
            {
                throw unloadError;
            }
        }

        @Override
        public void onRemoved(WorldDeviceContext context)
        {
            events.add("onRemoved");
            removedCalls++;
            capture(context);
            if (removedError != null)
            {
                throw removedError;
            }
        }

        @Override
        public void tick(WorldDeviceContext context)
        {
            events.add("tick");
            tickCalls++;
            capture(context);
            if (tickMarksDirty)
            {
                context.markDirty();
            }
            if (tickError != null)
            {
                throw tickError;
            }
        }

        @Override
        public CompoundTag save(WorldDeviceContext context)
        {
            events.add("save");
            saveCalls++;
            capture(context);
            if (saveError != null)
            {
                throw saveError;
            }
            return returnNullSave ? null : payload.copy();
        }

        @Override
        public void load(CompoundTag data, int runtimeDataVersion, WorldDeviceContext context)
        {
            events.add("load");
            loadCalls++;
            loadedData = data == null ? null : data.copy();
            loadedVersion = runtimeDataVersion;
            capture(context);
            if (loadError != null)
            {
                throw loadError;
            }
        }

        @Override
        public void onMenuOpened(WorldDeviceContext context)
        {
            events.add("onMenuOpened");
            menuCalls++;
            capture(context);
            if (menuError != null)
            {
                throw menuError;
            }
        }

        @Override
        public void onAction(WorldDeviceActionEnvelope envelope, WorldDeviceContext context)
        {
            events.add("onAction");
            actionCalls++;
            seenAction = envelope;
            capture(context);
            if (actionError != null)
            {
                throw actionError;
            }
        }

        private void capture(WorldDeviceContext context)
        {
            capturedContext = context;
            seenLifecycle = context.lifecycle();
            seenDeviceId = context.deviceId();
            seenServerSide = context.serverSide();
            seenPos = context.pos();
        }
    }

    /** Headless base block entity: null type and a caller-supplied runtime supplier. */
    static final class TestEntity extends WorldDeviceBlockEntity
    {
        private final Supplier<WorldDeviceRuntime> runtimeSupplier;
        int dirtyCount;

        TestEntity(Supplier<WorldDeviceRuntime> runtimeSupplier)
        {
            this(null, new BlockPos(1, 2, 3), Blocks.AIR.defaultBlockState(), DEVICE_ID,
                    RUNTIME_DATA_VERSION, runtimeSupplier);
        }

        TestEntity(BlockEntityType<?> type, BlockPos pos, BlockState state,
                   NamespacedId deviceId, int runtimeDataVersion,
                   Supplier<WorldDeviceRuntime> runtimeSupplier)
        {
            super(type, pos, state, deviceId, runtimeDataVersion);
            this.runtimeSupplier = runtimeSupplier;
        }

        @Override
        protected WorldDeviceRuntime createRuntime()
        {
            return runtimeSupplier.get();
        }

        @Override
        public void setChanged()
        {
            dirtyCount++;
            super.setChanged();
        }
    }
}
