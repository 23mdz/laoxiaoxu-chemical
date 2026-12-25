package com.chemical.world.api;

import com.chemical.api.ApiContractException;
import com.chemical.api.NamespacedId;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.registries.RegistryObject;

/**
 * Forge-key adapter used only while constructing a descriptor. It never
 * touches a registry: it converts a key or registry-object name into the
 * platform's validated {@link NamespacedId}.
 */
final class WorldDeviceKeys
{
    private WorldDeviceKeys()
    {
    }

    static NamespacedId fromKey(ResourceKey<?> key, String field)
    {
        if (key == null)
        {
            // Optional calls pass null for an absent key; required ones are
            // rejected by WorldDeviceResources.
            return null;
        }
        return fromLocation(key.location(), field);
    }

    static NamespacedId fromObject(RegistryObject<?> object, String field)
    {
        if (object == null)
        {
            return null;
        }
        ResourceLocation location = object.getId();
        if (location == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", field,
                    "registry object has no declared id",
                    "pass a RegistryObject returned by your DeferredRegister.register(...)");
        }
        return fromLocation(location, field);
    }

    private static NamespacedId fromLocation(ResourceLocation location, String field)
    {
        try
        {
            return new NamespacedId(location.getNamespace(), location.getPath());
        }
        catch (ApiContractException error)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_ID,
                    location.toString(), field,
                    "registry key does not match the world-device id grammar: "
                            + (location.getNamespace() + ":" + location.getPath()),
                    "register the key under your mod id with a lower-case path");
        }
    }
}
