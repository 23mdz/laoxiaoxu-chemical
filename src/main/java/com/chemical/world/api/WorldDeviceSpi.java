package com.chemical.world.api;

import com.chemical.api.DeviceSpi;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.registries.RegistryObject;

import java.util.List;

/**
 * Contract of one world device: a namespaced id owned by one mod, an optional
 * pure-Java {@link DeviceSpi} type association, the Forge registry keys of the
 * block/item/block-entity/menu that the add-on itself registers, and the action
 * codecs the device owns.
 *
 * <p>This SPI never registers Forge objects. The add-on creates its block,
 * item, block entity type and menu type with its own {@code DeferredRegister}
 * and mod id; this descriptor only declares them so the platform can validate
 * and bind them after the Forge registries freeze. The pure
 * {@link DeviceSpi} contract is unchanged and remains usable without any
 * world device.</p>
 *
 * <p>Instances are usually built with {@link Descriptor}. A custom
 * implementation must satisfy the same ownership rules; the registry
 * re-validates every accessor at declaration time and never trusts the
 * descriptor.</p>
 *
 * @see DeviceSpi
 * @see WorldDeviceRegistry
 */
public interface WorldDeviceSpi
{
    /**
     * Stable device id in {@code namespace:path} form; the namespace is the
     * owning mod id.
     */
    String id();

    /** Mod id that owns the id's namespace and every resource key. */
    String owner();

    /** Positive protocol version carried in the NBT envelope. */
    int protocolVersion();

    /**
     * Optional id of the registered pure-Java {@link DeviceSpi} type backing
     * this world device, or {@code null} for a world-only device. If declared,
     * it must live in the owner's namespace and be registered (with its model,
     * if any) before binding.
     */
    default String deviceTypeId()
    {
        return null;
    }

    /** Forge registry keys declared by this device. */
    WorldDeviceResources resources();

    /** Action codecs owned by this device; defaults to none. */
    default List<WorldDeviceActionCodec<?>> actions()
    {
        return List.of();
    }

    /**
     * Data-only descriptor accepted by the registry.
     *
     * <p>The pure constructor takes {@link WorldDeviceResources}; the Forge
     * constructors convert {@link ResourceKey}s and
     * {@link RegistryObject#getId()} into the same namespaced ids. Both forms
     * validate the id, owner, reserved namespaces, protocol, resource
     * namespaces and action codecs immediately.</p>
     */
    final class Descriptor implements WorldDeviceSpi
    {
        private final String id;
        private final String owner;
        private final int protocolVersion;
        private final String deviceTypeId;
        private final WorldDeviceResources resources;
        private final List<WorldDeviceActionCodec<?>> actions;

        /**
         * Pure declaration constructor.
         *
         * @param id              {@code namespace:path} id owned by {@code owner}
         * @param owner           owning mod id, equal to the id namespace
         * @param protocolVersion positive protocol version
         * @param resources       required block/block-entity keys and optional item/menu
         * @param deviceTypeId    optional pure {@link DeviceSpi} id in the owner namespace
         * @param actions         action codecs; each action id must be in the owner namespace
         */
        public Descriptor(String id, String owner, int protocolVersion,
                          WorldDeviceResources resources, String deviceTypeId,
                          List<WorldDeviceActionCodec<?>> actions)
        {
            WorldDeviceValidation.requireDeclaration(id, owner, protocolVersion,
                    deviceTypeId, resources);
            this.id = id;
            this.owner = owner;
            this.protocolVersion = protocolVersion;
            this.deviceTypeId = deviceTypeId;
            this.resources = resources;
            this.actions = WorldDeviceValidation.requireActions(owner, actions).codecs();
        }

        /** Pure declaration without actions. */
        public Descriptor(String id, String owner, int protocolVersion,
                          WorldDeviceResources resources, String deviceTypeId)
        {
            this(id, owner, protocolVersion, resources, deviceTypeId, List.of());
        }

        /**
         * Forge-key declaration constructor.
         *
         * @param block           required block registry key
         * @param item            optional item registry key
         * @param blockEntityType required block entity type registry key
         * @param menu            optional menu type registry key
         */
        public Descriptor(String id, String owner, int protocolVersion,
                          ResourceKey<Block> block, ResourceKey<Item> item,
                          ResourceKey<? extends BlockEntityType<?>> blockEntityType,
                          ResourceKey<? extends MenuType<?>> menu,
                          String deviceTypeId, List<WorldDeviceActionCodec<?>> actions)
        {
            this(id, owner, protocolVersion,
                    new WorldDeviceResources(
                            WorldDeviceKeys.fromKey(block, "world_device.resource.block"),
                            WorldDeviceKeys.fromKey(item, "world_device.resource.item"),
                            WorldDeviceKeys.fromKey(blockEntityType,
                                    "world_device.resource.blockEntityType"),
                            WorldDeviceKeys.fromKey(menu, "world_device.resource.menu")),
                    deviceTypeId, actions);
        }

        /** Forge-key declaration without actions. */
        public Descriptor(String id, String owner, int protocolVersion,
                          ResourceKey<Block> block, ResourceKey<Item> item,
                          ResourceKey<? extends BlockEntityType<?>> blockEntityType,
                          ResourceKey<? extends MenuType<?>> menu,
                          String deviceTypeId)
        {
            this(id, owner, protocolVersion, block, item, blockEntityType, menu,
                    deviceTypeId, List.of());
        }

        /**
         * Builds a descriptor from the {@code RegistryObject}s returned by the
         * add-on's own {@code DeferredRegister}. The objects are never
         * registered or mutated here; only their declared ids are read.
         */
        public static Descriptor fromRegistryObjects(String id, String owner,
                                                     int protocolVersion,
                                                     RegistryObject<Block> block,
                                                     RegistryObject<Item> item,
                                                     RegistryObject<? extends BlockEntityType<?>> blockEntityType,
                                                     RegistryObject<? extends MenuType<?>> menu,
                                                     String deviceTypeId,
                                                     List<WorldDeviceActionCodec<?>> actions)
        {
            return new Descriptor(id, owner, protocolVersion,
                    new WorldDeviceResources(
                            WorldDeviceKeys.fromObject(block, "world_device.resource.block"),
                            WorldDeviceKeys.fromObject(item, "world_device.resource.item"),
                            WorldDeviceKeys.fromObject(blockEntityType,
                                    "world_device.resource.blockEntityType"),
                            WorldDeviceKeys.fromObject(menu, "world_device.resource.menu")),
                    deviceTypeId, actions);
        }

        /** Builds a descriptor from registry objects, without actions. */
        public static Descriptor fromRegistryObjects(String id, String owner,
                                                     int protocolVersion,
                                                     RegistryObject<Block> block,
                                                     RegistryObject<Item> item,
                                                     RegistryObject<? extends BlockEntityType<?>> blockEntityType,
                                                     RegistryObject<? extends MenuType<?>> menu,
                                                     String deviceTypeId)
        {
            return fromRegistryObjects(id, owner, protocolVersion, block, item,
                    blockEntityType, menu, deviceTypeId, List.of());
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

        @Override
        public String toString()
        {
            return "WorldDeviceSpi.Descriptor[" + id + ", owner=" + owner
                    + ", protocol=" + protocolVersion + "]";
        }
    }
}
