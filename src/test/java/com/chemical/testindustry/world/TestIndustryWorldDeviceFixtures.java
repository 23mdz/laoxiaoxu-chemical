package com.chemical.testindustry.world;

import com.chemical.api.NamespacedId;
import com.chemical.testindustry.TestIndustryIds;
import com.chemical.world.api.WorldDeviceBindingProbe;
import com.chemical.world.api.WorldDeviceRegistry;
import com.chemical.world.api.WorldDeviceSpi;
import com.chemical.world.api.WorldDevices;
import com.chemical.world.network.WorldDeviceActionDispatcher;
import com.chemical.world.network.WorldDeviceActionNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

import java.util.Set;
import java.util.UUID;

/**
 * Shared fixtures for the P4b-2b cross-mod world-device tests: the real
 * {@code chemical_test_industry} example device plus a second test-mod fixture
 * in a different namespace.
 */
final class TestIndustryWorldDeviceFixtures
{
    static final NamespacedId DEVICE_ID = WorldDeviceExample.deviceId();
    static final NamespacedId ACTION_ID = WorldDeviceExample.actionId();
    static final NamespacedId RESOURCE_ID =
            NamespacedId.parse(TestIndustryIds.WORLD_DEVICE_EXAMPLE);
    static final BlockPos POS = new BlockPos(3, 4, 5);
    static final UUID PLAYER =
            UUID.fromString("00000000-0000-0000-0000-000000000002");

    private TestIndustryWorldDeviceFixtures()
    {
    }

    /** Declares the example and binds it with a probe that mirrors its registrations. */
    static WorldDeviceSpi declareAndBind()
    {
        WorldDeviceSpi device = WorldDeviceExample.declare();
        WorldDeviceRegistry.BindReport report =
                WorldDevices.bind(ExampleProbe.accepting());
        if (!report.allBound())
        {
            throw new IllegalStateException("example device did not bind: " + report);
        }
        return device;
    }

    /** Headless block entity instance (no Forge block-entity registry). */
    static WorldDeviceExampleBlockEntity exampleEntity()
    {
        return exampleEntity(POS);
    }

    static WorldDeviceExampleBlockEntity exampleEntity(BlockPos pos)
    {
        return new WorldDeviceExampleBlockEntity(null, pos, Blocks.AIR.defaultBlockState());
    }

    /** Block entity with a counting {@code setChanged()} for mark-dirty assertions. */
    static final class CountingEntity extends WorldDeviceExampleBlockEntity
    {
        int dirtyCount;

        CountingEntity()
        {
            super(null, POS, Blocks.AIR.defaultBlockState());
        }

        @Override
        public void setChanged()
        {
            dirtyCount++;
            super.setChanged();
        }
    }

    static WorldDeviceActionNetwork.Request request(NamespacedId actionId, int codecVersion,
                                                    byte[] payload)
    {
        return request(DEVICE_ID, POS, actionId, codecVersion, payload);
    }

    static WorldDeviceActionNetwork.Request request(NamespacedId deviceId, BlockPos pos,
                                                    NamespacedId actionId, int codecVersion,
                                                    byte[] payload)
    {
        return new WorldDeviceActionNetwork.Request(deviceId, pos, actionId, codecVersion,
                payload);
    }

    static WorldDeviceActionDispatcher.Caller caller(boolean online, double distanceSq,
                                                     boolean mayInteract)
    {
        return new WorldDeviceActionDispatcher.Caller(online, distanceSq, mayInteract);
    }

    /**
     * Fake registry probe containing only the resources declared by the addon.
     * It never touches the real Forge registries.
     */
    static final class ExampleProbe implements WorldDeviceBindingProbe
    {
        private final Set<NamespacedId> blocks;
        private final Set<NamespacedId> items;
        private final Set<NamespacedId> blockEntityTypes;
        private final Set<NamespacedId> menus;
        private final Set<String> unloadedOwners;

        ExampleProbe(Set<NamespacedId> blocks, Set<NamespacedId> items,
                     Set<NamespacedId> blockEntityTypes, Set<NamespacedId> menus,
                     Set<String> unloadedOwners)
        {
            this.blocks = blocks;
            this.items = items;
            this.blockEntityTypes = blockEntityTypes;
            this.menus = menus;
            this.unloadedOwners = Set.copyOf(unloadedOwners);
        }

        static ExampleProbe accepting()
        {
            return new ExampleProbe(Set.of(RESOURCE_ID), Set.of(RESOURCE_ID),
                    Set.of(RESOURCE_ID), Set.of(RESOURCE_ID), Set.of());
        }

        @Override
        public boolean blockExists(NamespacedId block)
        {
            return blocks.contains(block);
        }

        @Override
        public boolean itemExists(NamespacedId item)
        {
            return items.contains(item);
        }

        @Override
        public boolean blockEntityTypeExists(NamespacedId blockEntityType)
        {
            return blockEntityTypes.contains(blockEntityType);
        }

        @Override
        public boolean menuTypeExists(NamespacedId menu)
        {
            return menus.contains(menu);
        }

        @Override
        public boolean blockEntityTypeSupportsBlock(NamespacedId blockEntityType,
                                                    NamespacedId block)
        {
            return blockEntityTypes.contains(blockEntityType) && blocks.contains(block);
        }

        @Override
        public boolean ownerLoaded(String owner)
        {
            return !unloadedOwners.contains(owner);
        }
    }
}
