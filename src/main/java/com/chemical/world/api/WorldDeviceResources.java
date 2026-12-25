package com.chemical.world.api;

import com.chemical.api.ApiContractException;
import com.chemical.api.NamespacedId;

/**
 * Forge registry keys owned by one world device declaration.
 *
 * <p>All non-null entries must live in the device owner's namespace; that
 * check needs the owner and is done by
 * {@link WorldDeviceRegistry#declare(WorldDeviceSpi)} and the
 * {@link WorldDeviceSpi.Descriptor} constructors. {@code block} and
 * {@code blockEntityType} are required; {@code item} and {@code menu} are
 * optional. The platform never registers any of these keys itself: the add-on
 * creates them with its own {@code DeferredRegister} and mod id.</p>
 *
 * @param block           required block registry key
 * @param item            optional block item registry key
 * @param blockEntityType required block-entity-type registry key
 * @param menu            optional menu-type registry key
 */
public record WorldDeviceResources(NamespacedId block, NamespacedId item,
                                   NamespacedId blockEntityType, NamespacedId menu)
{
    /** Validates the required entries; namespaces are checked against the owner later. */
    public WorldDeviceResources
    {
        if (block == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "world_device.resource.block",
                    "a world device must declare a block key",
                    "pass the block registry key created by your own DeferredRegister");
        }
        if (blockEntityType == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "world_device.resource.blockEntityType",
                    "a world device must declare a block entity type key",
                    "pass the block entity type key created by your own DeferredRegister");
        }
    }

    /** Resources without an item or menu key. */
    public WorldDeviceResources(NamespacedId block, NamespacedId blockEntityType)
    {
        this(block, null, blockEntityType, null);
    }
}
