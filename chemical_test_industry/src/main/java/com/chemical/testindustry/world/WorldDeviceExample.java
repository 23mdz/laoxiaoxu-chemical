package com.chemical.testindustry.world;

import com.chemical.api.NamespacedId;
import com.chemical.testindustry.TestIndustryIds;
import com.chemical.testindustry.TestIndustryRegistries;
import com.chemical.world.api.WorldDeviceRegistry;
import com.chemical.world.api.WorldDeviceSpi;
import com.chemical.world.api.WorldDevices;

import java.util.List;
import java.util.Optional;

/**
 * Minimal third-party world-device example of {@code chemical_test_industry}
 * (ADR-001 D7, P4b-2b).
 *
 * <p>Everything here belongs to the addon's own mod id
 * {@code chemical_test_industry}: the block, item, block entity and menu are
 * registered by {@link TestIndustryRegistries} with the addon's own
 * {@code DeferredRegister}s, and the device id and action id live in the same
 * namespace. The platform never registers any of these objects and never claims
 * the addon namespace; it only validates and binds the declaration.</p>
 *
 * <h2>Wiring</h2>
 * <ol>
 *   <li>{@link com.chemical.testindustry.TestIndustryMod} calls
 *       {@link #declare()} during mod construction. This is the declaration
 *       phase, before any common setup runs, so the platform binding phase can
 *       see the device regardless of the order of the per-mod common setup
 *       events.</li>
 *   <li>{@link #descriptor()} builds the {@link WorldDeviceSpi} from the real
 *       {@code RegistryObject}s returned by the addon's own
 *       {@code DeferredRegister}. Only their declared ids are read; nothing is
 *       registered or mutated by the descriptor.</li>
 *   <li>The platform's common setup (in the Chemical base mod) validates the
 *       declared ids against the frozen Forge registries and binds the device.
 *       The example logs its final binding state after load completes.</li>
 *   <li>The block entity {@link WorldDeviceExampleBlockEntity} subclasses the
 *       platform {@code WorldDeviceBlockEntity} and supplies
 *       {@link WorldDeviceExampleRuntime}; the block
 *       {@link WorldDeviceExampleBlock} subclasses {@code WorldDeviceBlock} and
 *       opens the addon-owned {@link WorldDeviceExampleMenu} through the
 *       platform menu helper. The client screen is registered by
 *       {@code ClientSetup}.</li>
 * </ol>
 *
 * <h2>Deliberate choices</h2>
 * <ul>
 *   <li>The declaration is world-only: {@code deviceTypeId} is {@code null}.
 *       The existing pure {@code DeviceSpi} {@code chemical_test_industry:retort}
 *       stays registered by the addon in common setup; binding it here would
 *       depend on the relative order of the Chemical and addon common-setup
 *       listeners, which Forge runs in parallel. A pure type can be bound when
 *       the addon registers it before the platform binding phase.</li>
 *   <li>The example registers one action codec,
 *       {@link WorldDeviceExampleActionCodec}, owned by the same namespace. The
 *       client screen only sends an intent through the platform action channel;
 *       the server validates owner, distance, interaction rights, device state,
 *       codec version, payload size and rate limit before the runtime sees it.</li>
 *   <li>Headless JUnit covers declaration, ownership, duplicate rejection,
 *       binding against a fake registry probe, lifecycle, menu helper policy,
 *       action authorization and exception isolation. Real Forge registration,
 *       placement and binding are exercised only in a dev server started with
 *       {@code -Ptestindustry} (see {@code TestIndustrySmoke}); a plain JUnit
 *       JVM has no frozen Forge registries and must not be reported as in-game
 *       verification.</li>
 * </ul>
 */
public final class WorldDeviceExample
{
    /** Protocol version carried in the NBT envelope of the example device. */
    public static final int PROTOCOL_VERSION = 1;
    /** Lowest level the example runtime accepts. */
    public static final int MIN_LEVEL = 0;
    /** Highest level the example runtime accepts. */
    public static final int MAX_LEVEL = 3;

    private static final NamespacedId DEVICE_ID =
            NamespacedId.parse(TestIndustryIds.WORLD_DEVICE_EXAMPLE);
    private static final NamespacedId ACTION_ID =
            NamespacedId.parse(TestIndustryIds.WORLD_DEVICE_ACTION_SET_LEVEL);

    private WorldDeviceExample()
    {
    }

    /** Declared device id, {@code chemical_test_industry:example_device}. */
    public static NamespacedId deviceId()
    {
        return DEVICE_ID;
    }

    /** Owned action id, {@code chemical_test_industry:set_level}. */
    public static NamespacedId actionId()
    {
        return ACTION_ID;
    }

    /** Singleton codec of {@link #actionId()}. */
    public static WorldDeviceExampleActionCodec actionCodec()
    {
        return WorldDeviceExampleActionCodec.instance();
    }

    /**
     * Descriptor built from the addon's real Forge {@code RegistryObject}s.
     * The block/item/block-entity/menu ids are all
     * {@code chemical_test_industry:example_device} and the owner equals the
     * addon mod id.
     */
    public static WorldDeviceSpi.Descriptor descriptor()
    {
        return WorldDeviceSpi.Descriptor.fromRegistryObjects(
                TestIndustryIds.WORLD_DEVICE_EXAMPLE,
                TestIndustryIds.MOD_ID,
                PROTOCOL_VERSION,
                TestIndustryRegistries.EXAMPLE_DEVICE_BLOCK,
                TestIndustryRegistries.EXAMPLE_DEVICE_ITEM,
                TestIndustryRegistries.EXAMPLE_DEVICE_BLOCK_ENTITY,
                TestIndustryRegistries.EXAMPLE_DEVICE_MENU,
                null,
                List.of(actionCodec()));
    }

    /**
     * Declares the example device exactly once. Safe to call again after the
     * first declaration (for example from a reload-safe path); the existing
     * declaration is returned instead of throwing a duplicate-id error.
     */
    public static WorldDeviceSpi declare()
    {
        Optional<WorldDeviceSpi> existing = WorldDevices.find(DEVICE_ID);
        return existing.orElseGet(() -> WorldDevices.register(descriptor()));
    }

    /** Current diagnostic entry, or empty when the device was never declared. */
    public static Optional<WorldDeviceRegistry.Entry> binding()
    {
        return WorldDevices.registry().entry(DEVICE_ID);
    }

    /** True only after the platform binding phase accepted this device. */
    public static boolean bound()
    {
        return binding().map(WorldDeviceRegistry.Entry::bound).orElse(false);
    }
}
