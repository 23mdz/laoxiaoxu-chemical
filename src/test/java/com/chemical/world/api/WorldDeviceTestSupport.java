package com.chemical.world.api;

import com.chemical.api.NamespacedId;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Shared fixtures for the P4a world-device JUnit tests. */
final class WorldDeviceTestSupport
{
    private WorldDeviceTestSupport()
    {
    }

    static WorldDeviceResources resources(String owner, String path)
    {
        NamespacedId id = NamespacedId.parse(owner + ":" + path);
        return new WorldDeviceResources(id, id, id, id);
    }

    static WorldDeviceResources distinctResources(String owner, String block, String item,
                                                  String blockEntityType, String menu)
    {
        return new WorldDeviceResources(
                NamespacedId.parse(owner + ":" + block),
                item == null ? null : NamespacedId.parse(owner + ":" + item),
                NamespacedId.parse(owner + ":" + blockEntityType),
                menu == null ? null : NamespacedId.parse(owner + ":" + menu));
    }

    static WorldDeviceSpi.Descriptor descriptor(String owner, String path)
    {
        return new WorldDeviceSpi.Descriptor(owner + ":" + path, owner, 1,
                resources(owner, path), null);
    }

    static WorldDeviceSpi.Descriptor descriptor(String id, String owner, int protocol,
                                                String block, String item,
                                                String blockEntityType, String menu,
                                                String deviceTypeId,
                                                List<WorldDeviceActionCodec<?>> actions)
    {
        return new WorldDeviceSpi.Descriptor(id, owner, protocol,
                distinctResources(owner, block, item, blockEntityType, menu),
                deviceTypeId, actions);
    }

    static WorldDeviceActionCodec<byte[]> actionCodec(String actionId, int version)
    {
        return actionCodec(actionId, version, WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES);
    }

    static WorldDeviceActionCodec<byte[]> actionCodec(String actionId, int version,
                                                      int maxPayloadBytes)
    {
        NamespacedId id = NamespacedId.parse(actionId);
        return new WorldDeviceActionCodec<>()
        {
            @Override
            public NamespacedId actionId()
            {
                return id;
            }

            @Override
            public int codecVersion()
            {
                return version;
            }

            @Override
            public int maxPayloadBytes()
            {
                return maxPayloadBytes;
            }

            @Override
            public byte[] encode(byte[] value)
            {
                return value == null ? new byte[0] : value.clone();
            }

            @Override
            public byte[] decode(byte[] payload)
            {
                return payload == null ? new byte[0] : payload.clone();
            }
        };
    }

    /** Mutable descriptor used to prove the registry re-validates its input. */
    static final class StubDevice implements WorldDeviceSpi
    {
        private final String id;
        private final String owner;
        private final int protocolVersion;
        private final String deviceTypeId;
        private final WorldDeviceResources resources;
        private List<WorldDeviceActionCodec<?>> actions;

        StubDevice(String id, String owner, int protocolVersion, String deviceTypeId,
                   WorldDeviceResources resources, List<WorldDeviceActionCodec<?>> actions)
        {
            this.id = id;
            this.owner = owner;
            this.protocolVersion = protocolVersion;
            this.deviceTypeId = deviceTypeId;
            this.resources = resources;
            this.actions = actions;
        }

        void setActions(List<WorldDeviceActionCodec<?>> actions)
        {
            this.actions = actions;
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public String owner()
        {
            return owner;
        }

        @Override
        public int protocolVersion()
        {
            return protocolVersion;
        }

        @Override
        public String deviceTypeId()
        {
            return deviceTypeId;
        }

        @Override
        public WorldDeviceResources resources()
        {
            return resources;
        }

        @Override
        public List<WorldDeviceActionCodec<?>> actions()
        {
            return actions;
        }
    }

    /** In-memory binding probe with explicit failure controls. */
    static final class FakeProbe implements WorldDeviceBindingProbe
    {
        final Set<NamespacedId> blocks = new HashSet<>();
        final Set<NamespacedId> items = new HashSet<>();
        final Set<NamespacedId> blockEntityTypes = new HashSet<>();
        final Set<NamespacedId> menus = new HashSet<>();
        final Set<String> unsupportedRelations = new HashSet<>();
        final Set<NamespacedId> throwingBlocks = new HashSet<>();
        boolean ownerLoaded = true;

        static FakeProbe accepting(WorldDeviceSpi... devices)
        {
            FakeProbe probe = new FakeProbe();
            for (WorldDeviceSpi device : devices)
            {
                probe.accept(device);
            }
            return probe;
        }

        FakeProbe accept(WorldDeviceSpi device)
        {
            WorldDeviceResources resources = device.resources();
            blocks.add(resources.block());
            blockEntityTypes.add(resources.blockEntityType());
            if (resources.item() != null)
            {
                items.add(resources.item());
            }
            if (resources.menu() != null)
            {
                menus.add(resources.menu());
            }
            return this;
        }

        FakeProbe rejectRelation(NamespacedId blockEntityType, NamespacedId block)
        {
            unsupportedRelations.add(blockEntityType + "->" + block);
            return this;
        }

        FakeProbe throwOnBlock(NamespacedId block)
        {
            throwingBlocks.add(block);
            return this;
        }

        @Override
        public boolean blockExists(NamespacedId block)
        {
            if (throwingBlocks.contains(block))
            {
                throw new IllegalStateException("probe exploded " + "x".repeat(2000));
            }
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
            return !unsupportedRelations.contains(blockEntityType + "->" + block);
        }

        @Override
        public boolean ownerLoaded(String owner)
        {
            return ownerLoaded;
        }
    }
}
