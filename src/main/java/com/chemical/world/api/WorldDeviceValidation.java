package com.chemical.world.api;

import com.chemical.api.ApiContractException;
import com.chemical.api.NamespacedId;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure declaration validation shared by the descriptor and the registry.
 *
 * <p>No Minecraft or Forge type is referenced here, so every ownership rule
 * can be exercised by plain JUnit. The registry re-runs these checks instead
 * of trusting a descriptor.</p>
 */
final class WorldDeviceValidation
{
    /** Maximum length of a bound failure message exposed to diagnostics. */
    static final int MAX_FAILURE_MESSAGE_LENGTH = 512;

    /**
     * Namespaces a third-party world device may not own. The {@code chemical}
     * namespace is reserved for the base mod's official content; the others
     * belong to the loader, Minecraft or configuration. The public registry
     * never registers a device in one of them.
     */
    private static final Set<String> RESERVED_OWNERS = Set.of(
            "chemical", "minecraft", "forge", "config", "neoforge", "fml");

    private WorldDeviceValidation()
    {
    }

    /**
     * Validated action list plus its id index. The index is built from the
     * validated ids so a later lookup never trusts a mutable codec accessor.
     */
    record Actions(List<WorldDeviceActionCodec<?>> codecs,
                   Map<NamespacedId, WorldDeviceActionCodec<?>> byId)
    {
    }

    static NamespacedId requireDeclaration(String id, String owner, int protocolVersion,
                                           String deviceTypeId, WorldDeviceResources resources)
    {
        NamespacedId parsedId = NamespacedId.parse(id);
        if (owner == null || !NamespacedId.isValidNamespace(owner))
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                    owner, "world_device.owner",
                    "owner must match [a-z][a-z0-9_]{1,63} (a Forge mod id)",
                    "pass the id of the mod that owns the block and item");
        }
        if (!parsedId.ownedBy(owner))
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                    parsedId.toString(), "world_device.owner",
                    "device id '" + parsedId + "' is not owned by '" + owner + "'",
                    "make the id namespace and owner the same mod id");
        }
        if (RESERVED_OWNERS.contains(owner))
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                    owner, "world_device.owner",
                    "namespace '" + owner + "' is reserved and not available to world devices",
                    "register under your own mod id; the platform never claims another namespace");
        }
        if (protocolVersion < 1)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                    String.valueOf(protocolVersion), "world_device.protocol",
                    "protocol version must be >= 1",
                    "start at protocol 1 and increase it when the wire contract changes");
        }
        if (resources == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    parsedId.toString(), "world_device.resources",
                    "resources must not be null",
                    "declare the block and block entity type keys");
        }
        requireResource(owner, resources.block(), "world_device.resource.block");
        requireResource(owner, resources.item(), "world_device.resource.item");
        requireResource(owner, resources.blockEntityType(),
                "world_device.resource.blockEntityType");
        requireResource(owner, resources.menu(), "world_device.resource.menu");
        if (deviceTypeId != null)
        {
            NamespacedId typeId = NamespacedId.parse(deviceTypeId);
            if (!typeId.ownedBy(owner))
            {
                throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                        typeId.toString(), "world_device.deviceTypeId",
                        "device type '" + typeId + "' is outside owner '" + owner + "'",
                        "bind a pure DeviceSpi whose id is in your mod namespace");
            }
        }
        return parsedId;
    }

    private static void requireResource(String owner, NamespacedId resource, String field)
    {
        if (resource == null)
        {
            return; // optional item/menu; required entries are non-null by construction
        }
        if (!resource.ownedBy(owner))
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                    resource.toString(), field,
                    "resource '" + resource + "' is outside owner '" + owner + "'",
                    "register this resource under your own mod id");
        }
    }

    static Actions requireActions(String owner, List<WorldDeviceActionCodec<?>> actions)
    {
        if (actions == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "world_device.actions",
                    "actions must not be null",
                    "return an empty list when the device declares no actions");
        }
        List<WorldDeviceActionCodec<?>> codecs = new ArrayList<>();
        Map<NamespacedId, WorldDeviceActionCodec<?>> byId = new LinkedHashMap<>();
        Set<NamespacedId> seen = new LinkedHashSet<>();
        for (int index = 0; index < actions.size(); index++)
        {
            WorldDeviceActionCodec<?> codec = actions.get(index);
            String field = "world_device.actions[" + index + "]";
            if (codec == null)
            {
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        "<null>", field, "action codec must not be null",
                        "remove the null entry or register a real codec");
            }
            NamespacedId actionId;
            int codecVersion;
            int maxPayload;
            try
            {
                actionId = codec.actionId();
                if (actionId == null)
                {
                    throw new ApiContractException(ApiContractException.Code.INVALID_ID,
                            "<null>", field + ".actionId", "action id must not be null",
                            "return a namespace:path action id");
                }
                codecVersion = codec.codecVersion();
                maxPayload = codec.maxPayloadBytes();
            }
            catch (ApiContractException error)
            {
                throw error;
            }
            catch (RuntimeException error)
            {
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        field, field,
                        "action codec accessor threw "
                                + error.getClass().getSimpleName() + ": "
                                + bounded(error.getMessage()),
                        "make actionId(), codecVersion() and maxPayloadBytes() side-effect free");
            }
            if (!actionId.ownedBy(owner))
            {
                throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                        actionId.toString(), field + ".actionId",
                        "action '" + actionId + "' is outside owner '" + owner + "'",
                        "name the action '" + owner + ".<action>'");
            }
            if (codecVersion < 1)
            {
                throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                        String.valueOf(codecVersion), field + ".codecVersion",
                        "codec version must be >= 1",
                        "start at codec version 1");
            }
            if (maxPayload < 1 || maxPayload > WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES)
            {
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        String.valueOf(maxPayload), field + ".maxPayloadBytes",
                        "payload limit must be between 1 and "
                                + WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES + " bytes",
                        "use the platform 8 KiB ceiling or a smaller positive limit");
            }
            if (!seen.add(actionId))
            {
                throw new ApiContractException(ApiContractException.Code.DUPLICATE_ID,
                        actionId.toString(), field + ".actionId",
                        "action id '" + actionId + "' is declared twice for one device",
                        "give every action of one device a unique id");
            }
            codecs.add(codec);
            byId.put(actionId, codec);
        }
        return new Actions(List.copyOf(codecs), Map.copyOf(byId));
    }

    static String bounded(String message)
    {
        if (message == null)
        {
            return "";
        }
        if (message.length() <= MAX_FAILURE_MESSAGE_LENGTH)
        {
            return message;
        }
        return message.substring(0, MAX_FAILURE_MESSAGE_LENGTH - 3) + "...";
    }

    static boolean isReserved(String owner)
    {
        return owner != null && RESERVED_OWNERS.contains(owner);
    }
}
