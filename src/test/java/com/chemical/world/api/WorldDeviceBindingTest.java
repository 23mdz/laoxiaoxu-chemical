package com.chemical.world.api;

import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceModelProvider;
import com.chemical.api.DeviceSpi;
import com.chemical.api.NamespacedId;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P4a binding-phase resolution and failure-isolation tests. */
class WorldDeviceBindingTest
{
    private static final String OWNER = "testindustry";
    private static final NamespacedId RETORT = NamespacedId.parse("testindustry:retort");

    @BeforeEach
    void resetRegistries()
    {
        ChemicalApi.reset();
        ApiExtensions.reset();
    }

    @AfterEach
    void clearRegistries()
    {
        ChemicalApi.reset();
        ApiExtensions.reset();
    }

    private static WorldDeviceRegistry registryWith(WorldDeviceSpi... devices)
    {
        WorldDeviceRegistry registry = new WorldDeviceRegistry();
        for (WorldDeviceSpi device : devices)
        {
            registry.declare(device);
        }
        return registry;
    }

    private static void assertUnavailable(WorldDeviceRegistry registry,
                                          NamespacedId id,
                                          WorldDeviceRegistry.BindFailure expected)
    {
        assertEquals(WorldDeviceRegistry.State.UNAVAILABLE, registry.stateOf(id));
        assertEquals(Optional.of(expected), registry.failureOf(id));
    }

    @Test
    void bindMarksACompleteDeclarationBound()
    {
        WorldDeviceSpi device = WorldDeviceTestSupport.descriptor(OWNER, "retort");
        WorldDeviceRegistry registry = registryWith(device);
        WorldDeviceRegistry.BindReport report =
                registry.bind(WorldDeviceTestSupport.FakeProbe.accepting(device));
        assertTrue(report.allBound());
        assertEquals(1, report.bound());
        assertEquals(0, report.unavailable());
        assertEquals(WorldDeviceRegistry.State.BOUND, registry.stateOf(RETORT));
        assertSame(device, registry.require(RETORT));
        assertTrue(registry.failureOf(RETORT).isEmpty());
        assertEquals(1, report.entries().size());
        assertTrue(report.entries().get(0).bound());
    }

    @Test
    void optionalItemAndMenuMayBeAbsent()
    {
        NamespacedId id = NamespacedId.parse("testindustry:retort");
        WorldDeviceSpi device = new WorldDeviceSpi.Descriptor(
                "testindustry:retort", OWNER, 1,
                new WorldDeviceResources(NamespacedId.parse("testindustry:retort"),
                        NamespacedId.parse("testindustry:retort_be")),
                null);
        WorldDeviceRegistry registry = registryWith(device);
        WorldDeviceRegistry.BindReport report =
                registry.bind(WorldDeviceTestSupport.FakeProbe.accepting(device));
        assertTrue(report.allBound());
        assertEquals(WorldDeviceRegistry.State.BOUND, registry.stateOf(id));
    }

    @Test
    void missingBlockMarksOnlyThatDeviceUnavailable()
    {
        WorldDeviceSpi device = WorldDeviceTestSupport.descriptor(OWNER, "retort");
        WorldDeviceTestSupport.FakeProbe probe =
                WorldDeviceTestSupport.FakeProbe.accepting(device);
        probe.blocks.remove(device.resources().block());
        WorldDeviceRegistry registry = registryWith(device);
        WorldDeviceRegistry.BindReport report = registry.bind(probe);
        assertEquals(1, report.unavailable());
        assertUnavailable(registry, RETORT, WorldDeviceRegistry.BindFailure.MISSING_BLOCK);
    }

    @Test
    void missingItemBlockEntityAndMenuAreDistinguished()
    {
        WorldDeviceSpi device = WorldDeviceTestSupport.descriptor(OWNER, "retort");
        WorldDeviceTestSupport.FakeProbe itemProbe =
                WorldDeviceTestSupport.FakeProbe.accepting(device);
        itemProbe.items.remove(device.resources().item());
        WorldDeviceRegistry itemRegistry = registryWith(device);
        itemRegistry.bind(itemProbe);
        assertUnavailable(itemRegistry, RETORT,
                WorldDeviceRegistry.BindFailure.MISSING_ITEM);

        WorldDeviceTestSupport.FakeProbe beProbe =
                WorldDeviceTestSupport.FakeProbe.accepting(device);
        beProbe.blockEntityTypes.remove(device.resources().blockEntityType());
        WorldDeviceRegistry beRegistry = registryWith(device);
        beRegistry.bind(beProbe);
        assertUnavailable(beRegistry, RETORT,
                WorldDeviceRegistry.BindFailure.MISSING_BLOCK_ENTITY_TYPE);

        WorldDeviceTestSupport.FakeProbe menuProbe =
                WorldDeviceTestSupport.FakeProbe.accepting(device);
        menuProbe.menus.remove(device.resources().menu());
        WorldDeviceRegistry menuRegistry = registryWith(device);
        menuRegistry.bind(menuProbe);
        assertUnavailable(menuRegistry, RETORT,
                WorldDeviceRegistry.BindFailure.MISSING_MENU);
    }

    @Test
    void blockEntityTypeMustSupportTheDeclaredBlock()
    {
        WorldDeviceSpi device = WorldDeviceTestSupport.descriptor(OWNER, "retort");
        WorldDeviceTestSupport.FakeProbe probe =
                WorldDeviceTestSupport.FakeProbe.accepting(device);
        probe.rejectRelation(device.resources().blockEntityType(),
                device.resources().block());
        WorldDeviceRegistry registry = registryWith(device);
        registry.bind(probe);
        assertUnavailable(registry, RETORT,
                WorldDeviceRegistry.BindFailure.BLOCK_ENTITY_TYPE_MISMATCH);
    }

    @Test
    void ownerModMustBeLoaded()
    {
        WorldDeviceSpi device = WorldDeviceTestSupport.descriptor(OWNER, "retort");
        WorldDeviceTestSupport.FakeProbe probe =
                WorldDeviceTestSupport.FakeProbe.accepting(device);
        probe.ownerLoaded = false;
        WorldDeviceRegistry registry = registryWith(device);
        registry.bind(probe);
        assertUnavailable(registry, RETORT,
                WorldDeviceRegistry.BindFailure.OWNER_NOT_LOADED);
    }

    @Test
    void registeredPureDeviceTypeBinds()
    {
        ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                "testindustry:retort", OWNER, List.of(), Set.of()));
        WorldDeviceSpi device = WorldDeviceTestSupport.descriptor(
                "testindustry:retort", OWNER, 1,
                "retort", "retort_item", "retort_be", "retort_menu",
                "testindustry:retort", List.of());
        WorldDeviceRegistry registry = registryWith(device);
        assertTrue(registry.bind(WorldDeviceTestSupport.FakeProbe.accepting(device)).allBound());
        assertEquals(WorldDeviceRegistry.State.BOUND, registry.stateOf(RETORT));
    }

    @Test
    void pureDeviceTypeMustHaveItsModelRegisteredWhenDeclared()
    {
        String builtin = ApiExtensions.builtinDeviceModelIds().get(0);
        ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                "testindustry:retort", OWNER, List.of(), Set.of(), builtin));
        WorldDeviceSpi device = WorldDeviceTestSupport.descriptor(
                "testindustry:retort", OWNER, 1,
                "retort", "retort_item", "retort_be", "retort_menu",
                "testindustry:retort", List.of());
        WorldDeviceRegistry registry = registryWith(device);
        assertTrue(registry.bind(WorldDeviceTestSupport.FakeProbe.accepting(device)).allBound());

        ApiExtensions.registerDeviceModel(new DeviceModelProvider()
        {
            @Override
            public String modelId()
            {
                return "testindustry.probe_model";
            }

            @Override
            public FlowDevice create(String deviceId, Map<String, Double> parameters)
            {
                return null;
            }
        });
        ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                "testindustry:modeled", OWNER, List.of(), Set.of(),
                "testindustry.probe_model"));
        WorldDeviceSpi modeled = WorldDeviceTestSupport.descriptor(
                "testindustry:modeled", OWNER, 1,
                "modeled", "modeled_item", "modeled_be", "modeled_menu",
                "testindustry:modeled", List.of());
        WorldDeviceRegistry modeledRegistry = registryWith(modeled);
        assertTrue(modeledRegistry.bind(
                WorldDeviceTestSupport.FakeProbe.accepting(modeled)).allBound());
        ApiExtensions.reset();
        // The registry can be re-bound; the now-unregistered model makes it unavailable.
        modeledRegistry.bind(WorldDeviceTestSupport.FakeProbe.accepting(modeled));
        assertUnavailable(modeledRegistry, NamespacedId.parse("testindustry:modeled"),
                WorldDeviceRegistry.BindFailure.MISSING_DEVICE_MODEL);
    }

    @Test
    void missingPureDeviceTypeMarksWorldDeviceUnavailable()
    {
        WorldDeviceSpi device = WorldDeviceTestSupport.descriptor(
                "testindustry:retort", OWNER, 1,
                "retort", "retort_item", "retort_be", "retort_menu",
                "testindustry:ghost", List.of());
        WorldDeviceRegistry registry = registryWith(device);
        registry.bind(WorldDeviceTestSupport.FakeProbe.accepting(device));
        assertUnavailable(registry, RETORT,
                WorldDeviceRegistry.BindFailure.UNKNOWN_DEVICE_TYPE);
    }

    @Test
    void bindingFailureIsIsolatedAndRetryable()
    {
        WorldDeviceSpi first = WorldDeviceTestSupport.descriptor(
                "testindustry:first", OWNER, 1,
                "first", "first_item", "first_be", "first_menu", null,
                List.of(WorldDeviceTestSupport.actionCodec("testindustry:open", 1)));
        WorldDeviceSpi broken = WorldDeviceTestSupport.descriptor(
                "testindustry:broken", OWNER, 1,
                "broken", "broken_item", "broken_be", "broken_menu", null, List.of());
        WorldDeviceSpi third = WorldDeviceTestSupport.descriptor(
                "testindustry:third", OWNER, 1,
                "third", "third_item", "third_be", "third_menu", null, List.of());
        WorldDeviceRegistry registry = registryWith(first, broken, third);
        WorldDeviceTestSupport.FakeProbe probe =
                WorldDeviceTestSupport.FakeProbe.accepting(first, broken, third);
        probe.blocks.remove(broken.resources().block());
        WorldDeviceRegistry.BindReport report = registry.bind(probe);
        assertEquals(2, report.bound());
        assertEquals(1, report.unavailable());
        assertEquals(WorldDeviceRegistry.State.BOUND,
                registry.stateOf(NamespacedId.parse("testindustry:first")));
        assertEquals(WorldDeviceRegistry.State.BOUND,
                registry.stateOf(NamespacedId.parse("testindustry:third")));
        assertUnavailable(registry, NamespacedId.parse("testindustry:broken"),
                WorldDeviceRegistry.BindFailure.MISSING_BLOCK);
        assertFalse(registry.find(NamespacedId.parse("testindustry:broken")).isEmpty());
        assertTrue(registry.findAction(NamespacedId.parse("testindustry:first"),
                NamespacedId.parse("testindustry:open")).isPresent());

        probe.accept(broken);
        WorldDeviceRegistry.BindReport retry = registry.bind(probe);
        assertTrue(retry.allBound());
        assertEquals(3, retry.bound());
        assertTrue(registry.failureOf(NamespacedId.parse("testindustry:broken")).isEmpty());
    }

    @Test
    void probeExceptionIsIsolatedAndBounded()
    {
        WorldDeviceSpi first = WorldDeviceTestSupport.descriptor(OWNER, "first");
        WorldDeviceSpi broken = WorldDeviceTestSupport.descriptor(
                "testindustry:broken", OWNER, 1,
                "broken", "broken_item", "broken_be", "broken_menu", null, List.of());
        WorldDeviceSpi third = WorldDeviceTestSupport.descriptor(OWNER, "third");
        WorldDeviceRegistry registry = registryWith(first, broken, third);
        WorldDeviceTestSupport.FakeProbe probe =
                WorldDeviceTestSupport.FakeProbe.accepting(first, broken, third);
        probe.throwOnBlock(broken.resources().block());
        WorldDeviceRegistry.BindReport report = registry.bind(probe);
        assertEquals(2, report.bound());
        assertEquals(1, report.unavailable());
        assertUnavailable(registry, NamespacedId.parse("testindustry:broken"),
                WorldDeviceRegistry.BindFailure.PROBE_FAILURE);
        String message = registry.entry(NamespacedId.parse("testindustry:broken"))
                .orElseThrow().failureMessage();
        assertTrue(message.length() <= 512, "failure message was " + message.length());
        assertTrue(message.startsWith("binding probe threw"));
    }

    @Test
    void bindRevalidatesActionCodecs()
    {
        NamespacedId id = NamespacedId.parse("testindustry:retort");
        WorldDeviceTestSupport.StubDevice stub = new WorldDeviceTestSupport.StubDevice(
                "testindustry:retort", OWNER, 1, null,
                WorldDeviceTestSupport.resources(OWNER, "retort"),
                List.of(WorldDeviceTestSupport.actionCodec("testindustry:open", 1)));
        WorldDeviceRegistry registry = registryWith(stub);
        stub.setActions(List.of(
                WorldDeviceTestSupport.actionCodec("testindustry:open", 1),
                WorldDeviceTestSupport.actionCodec("testindustry:open", 2)));
        WorldDeviceTestSupport.FakeProbe probe =
                WorldDeviceTestSupport.FakeProbe.accepting(stub);
        registry.bind(probe);
        assertUnavailable(registry, id,
                WorldDeviceRegistry.BindFailure.INVALID_ACTION_CODEC);
    }

    @Test
    void pureDeviceSpiStaysUsableAlongsideWorldDevices()
    {
        DeviceSpi legacy = ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                "testindustry:legacy", OWNER, List.of(), Set.of("heater")));
        WorldDeviceSpi world = WorldDeviceTestSupport.descriptor(OWNER, "retort");
        WorldDeviceRegistry registry = registryWith(world);
        assertTrue(registry.bind(WorldDeviceTestSupport.FakeProbe.accepting(world)).allBound());
        assertSame(legacy, ChemicalApi.devices().require(
                NamespacedId.parse("testindustry:legacy")));
        assertEquals(List.of(NamespacedId.parse("testindustry:legacy")),
                ChemicalApi.devices().ids());
        assertEquals(Set.of("heater"), legacy.capabilities());
    }

    @Test
    void registryLookupRejectsUnknownId()
    {
        WorldDeviceRegistry registry = new WorldDeviceRegistry();
        NamespacedId unknown = NamespacedId.parse("testindustry:unknown");
        assertTrue(registry.find(unknown).isEmpty());
        assertTrue(registry.entry(unknown).isEmpty());
        assertEquals(Optional.empty(), registry.failureOf(unknown));
        com.chemical.api.ApiContractException error =
                org.junit.jupiter.api.Assertions.assertThrows(
                        com.chemical.api.ApiContractException.class,
                        () -> registry.require(unknown));
        assertEquals(com.chemical.api.ApiContractException.Code.UNKNOWN_ID, error.code());
        assertEquals(com.chemical.api.ApiContractException.Code.UNKNOWN_ID,
                org.junit.jupiter.api.Assertions.assertThrows(
                        com.chemical.api.ApiContractException.class,
                        () -> registry.stateOf(unknown)).code());
    }
}
