package com.chemical.world.api;

import com.chemical.api.NamespacedId;

import java.util.List;
import java.util.Optional;

/**
 * Static facade over the shared {@link WorldDeviceRegistry}.
 *
 * <p>{@link #register(WorldDeviceSpi)} is the declaration phase; call
 * {@link #bind(WorldDeviceBindingProbe)} after the Forge registries freeze.
 * Add-ons should use the same pattern as the ADR example:</p>
 *
 * <pre>{@code
 * WorldDevices.register(new WorldDeviceSpi.Descriptor(
 *         "testindustry:retort", "testindustry", 1,
 *         new WorldDeviceResources(
 *                 NamespacedId.parse("testindustry:retort"),
 *                 NamespacedId.parse("testindustry:retort"),
 *                 NamespacedId.parse("testindustry:retort"),
 *                 NamespacedId.parse("testindustry:retort")),
 *         "testindustry:retort", List.of()));
 * }</pre>
 *
 * <p>The facade never registers blocks, items, block entities or menus; the
 * add-on owns those Forge objects.</p>
 */
public final class WorldDevices
{
    private static final WorldDeviceRegistry REGISTRY = new WorldDeviceRegistry();

    private WorldDevices()
    {
    }

    /** Shared registry used by this facade and the P4b runtime. */
    public static WorldDeviceRegistry registry()
    {
        return REGISTRY;
    }

    /** Declares a world device; see {@link WorldDeviceRegistry#declare}. */
    public static WorldDeviceSpi register(WorldDeviceSpi device)
    {
        return REGISTRY.declare(device);
    }

    /** Binds all declared devices; see {@link WorldDeviceRegistry#bind}. */
    public static WorldDeviceRegistry.BindReport bind(WorldDeviceBindingProbe probe)
    {
        return REGISTRY.bind(probe);
    }

    /** Declared device by id, or empty when unknown. */
    public static Optional<WorldDeviceSpi> find(NamespacedId id)
    {
        return REGISTRY.find(id);
    }

    /** Declared device by id; throws {@code UNKNOWN_ID} when absent. */
    public static WorldDeviceSpi require(NamespacedId id)
    {
        return REGISTRY.require(id);
    }

    /** Declared devices in declaration order; immutable. */
    public static List<WorldDeviceSpi> all()
    {
        return REGISTRY.all();
    }

    /** Number of declared devices. */
    public static int size()
    {
        return REGISTRY.size();
    }

    /** Clears the shared registry; intended for tests and reload. */
    public static void clear()
    {
        REGISTRY.clear();
    }
}
