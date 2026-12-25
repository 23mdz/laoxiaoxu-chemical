package com.chemical.world.api;

import com.chemical.api.ApiContractException;
import com.chemical.api.NamespacedId;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Forge registry implementation of {@link WorldDeviceBindingProbe}.
 *
 * <p>This class is part of the Minecraft-facing bridge and only reads the
 * Forge registries; it never registers a block, item, block entity or menu.
 * The platform's own registries are read through {@link ForgeRegistries} and
 * the owning mod is checked with {@link ModList}.</p>
 *
 * <p><strong>Verification boundary:</strong> calling any method requires a
 * bootstrapped, frozen Forge registry, which a plain JUnit JVM does not have.
 * P4a compiles this adapter and tests the pure binding rules with fake probes;
 * the real-registry path is verified only in a dedicated Forge server (P4b).
 * {@code BlockEntityType} does not expose its instantiated class, so the
 * base-class relation is checked when a block entity is loaded by the P4b
 * base; this probe checks the block/block-entity-type relation that the
 * registry exposes.</p>
 */
public final class ForgeWorldDeviceBindingProbe implements WorldDeviceBindingProbe
{
    /** Shared stateless instance. */
    public static final ForgeWorldDeviceBindingProbe INSTANCE =
            new ForgeWorldDeviceBindingProbe();

    private ForgeWorldDeviceBindingProbe()
    {
    }

    @Override
    public boolean blockExists(NamespacedId block)
    {
        return ForgeRegistries.BLOCKS.getValue(location(block)) != null;
    }

    @Override
    public boolean itemExists(NamespacedId item)
    {
        return ForgeRegistries.ITEMS.getValue(location(item)) != null;
    }

    @Override
    public boolean blockEntityTypeExists(NamespacedId blockEntityType)
    {
        return ForgeRegistries.BLOCK_ENTITY_TYPES.getValue(location(blockEntityType)) != null;
    }

    @Override
    public boolean menuTypeExists(NamespacedId menu)
    {
        return ForgeRegistries.MENU_TYPES.getValue(location(menu)) != null;
    }

    @Override
    public boolean blockEntityTypeSupportsBlock(NamespacedId blockEntityType, NamespacedId block)
    {
        BlockEntityType<?> type =
                ForgeRegistries.BLOCK_ENTITY_TYPES.getValue(location(blockEntityType));
        Block value = ForgeRegistries.BLOCKS.getValue(location(block));
        return type != null && value != null && type.isValid(value.defaultBlockState());
    }

    @Override
    public boolean ownerLoaded(String owner)
    {
        return ModList.get().isLoaded(owner);
    }

    private static ResourceLocation location(NamespacedId id)
    {
        ResourceLocation location = ResourceLocation.tryBuild(id.namespace(), id.path());
        if (location == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_ID,
                    id.toString(), "world_device.resource",
                    "resource id is not a valid Minecraft resource location",
                    "use lower-case namespace:path ids");
        }
        return location;
    }
}
