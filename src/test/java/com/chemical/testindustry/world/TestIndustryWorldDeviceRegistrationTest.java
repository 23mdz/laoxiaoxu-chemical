package com.chemical.testindustry.world;

import com.chemical.TestBootstrap;
import com.chemical.api.ApiContractException;
import com.chemical.api.NamespacedId;
import com.chemical.testindustry.TestIndustryIds;
import com.chemical.testindustry.TestIndustryRegistries;
import com.chemical.world.api.WorldDeviceBlock;
import com.chemical.world.api.WorldDeviceBlockEntity;
import com.chemical.world.api.WorldDeviceRegistry;
import com.chemical.world.api.WorldDeviceResources;
import com.chemical.world.api.WorldDeviceRuntime;
import com.chemical.world.api.WorldDeviceSpi;
import com.chemical.world.api.WorldDevices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4b-2b cross-mod evidence: the independent {@code chemical_test_industry}
 * addon declares a world device from its own Forge {@code RegistryObject}s
 * under its own mod id/namespace, the platform never references or claims that
 * namespace, duplicates are rejected without overwriting, and a second test
 * namespace binds independently. These tests run headlessly with a fake
 * registry probe; real Forge binding is the dev-server smoke, not this JUnit.
 */
class TestIndustryWorldDeviceRegistrationTest
{
    private static final NamespacedId OTHER_ID = NamespacedId.parse("othermod:device");
    private static final NamespacedId OTHER_CLAIM_ID =
            NamespacedId.parse("chemical_test_industry:other_example");

    @BeforeAll
    static void bootstrapVanillaRegistries() throws ReflectiveOperationException
    {
        TestBootstrap.bootstrapOnce();
    }

    @BeforeEach
    void clearRegistry()
    {
        WorldDevices.clear();
    }

    @AfterEach
    void cleanRegistry()
    {
        WorldDevices.clear();
    }

    @Test
    void descriptorUsesTheAddonsOwnRegistryObjectsAndNamespace()
    {
        WorldDeviceSpi.Descriptor descriptor = WorldDeviceExample.descriptor();

        assertEquals("chemical_test_industry:example_device", descriptor.id());
        assertEquals(TestIndustryIds.MOD_ID, descriptor.owner());
        assertEquals(1, descriptor.protocolVersion());
        assertTrue(descriptor.deviceTypeId() == null,
                "the example is world-only; the pure retort type is registered later in common setup");
        WorldDeviceResources resources = descriptor.resources();
        assertEquals(TestIndustryWorldDeviceFixtures.RESOURCE_ID, resources.block());
        assertEquals(resources.block(), resources.item());
        assertEquals(resources.block(), resources.blockEntityType());
        assertEquals(resources.block(), resources.menu());
        assertEquals("chemical_test_industry:example_device", resources.block().toString());

        // The ids really come from the addon's own DeferredRegister RegistryObjects.
        assertEquals("chemical_test_industry:example_device",
                TestIndustryRegistries.EXAMPLE_DEVICE_BLOCK.getId().toString());
        assertEquals("chemical_test_industry:example_device",
                TestIndustryRegistries.EXAMPLE_DEVICE_ITEM.getId().toString());
        assertEquals("chemical_test_industry:example_device",
                TestIndustryRegistries.EXAMPLE_DEVICE_BLOCK_ENTITY.getId().toString());
        assertEquals("chemical_test_industry:example_device",
                TestIndustryRegistries.EXAMPLE_DEVICE_MENU.getId().toString());

        assertEquals(1, descriptor.actions().size());
        WorldDeviceExampleActionCodec codec = WorldDeviceExample.actionCodec();
        assertSame(codec, descriptor.actions().get(0));
        assertEquals(NamespacedId.parse("chemical_test_industry:set_level"), codec.actionId());
        assertEquals(descriptor.owner(), codec.actionId().namespace());
        assertEquals(1, codec.codecVersion());
        assertEquals(1, codec.maxPayloadBytes());
        assertTrue(descriptor.actions().stream()
                .allMatch(action -> action.actionId().namespace().equals(descriptor.owner())));

        WorldDeviceSpi declared = WorldDeviceExample.declare();
        assertSame(declared, WorldDevices.require(WorldDeviceExample.deviceId()));
        assertSame(declared, WorldDeviceExample.declare(),
                "declaring twice must return the existing declaration, not throw");
        assertEquals(1, WorldDevices.size());
        assertEquals(WorldDeviceRegistry.State.DECLARED,
                WorldDevices.registry().stateOf(WorldDeviceExample.deviceId()));
        assertFalse(WorldDeviceExample.bound(), "declaration alone must not mark the device bound");
    }

    @Test
    void addonClassesUseThePlatformBaseAndRuntimeContracts()
    {
        assertTrue(WorldDeviceBlock.class.isAssignableFrom(WorldDeviceExampleBlock.class));
        assertTrue(WorldDeviceBlockEntity.class.isAssignableFrom(
                WorldDeviceExampleBlockEntity.class));
        assertTrue(WorldDeviceRuntime.class.isAssignableFrom(
                WorldDeviceExampleRuntime.class));
        WorldDeviceExampleBlockEntity entity = TestIndustryWorldDeviceFixtures.exampleEntity();
        assertEquals(WorldDeviceExample.deviceId(), entity.deviceId());
        assertEquals(WorldDeviceExampleBlockEntity.RUNTIME_DATA_VERSION,
                entity.runtimeDataVersion());
    }

    @Test
    void duplicateIdAndDuplicateResourceClaimsAreRejectedWithoutOverwriting()
    {
        WorldDeviceSpi declared = WorldDeviceExample.declare();

        ApiContractException duplicateId = assertThrows(ApiContractException.class,
                () -> WorldDevices.register(WorldDeviceExample.descriptor()));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, duplicateId.code());
        assertSame(declared, WorldDevices.require(WorldDeviceExample.deviceId()));
        assertEquals(1, WorldDevices.size());

        WorldDeviceSpi.Descriptor claim = new WorldDeviceSpi.Descriptor(
                OTHER_CLAIM_ID.toString(), TestIndustryIds.MOD_ID, 1,
                new WorldDeviceResources(
                        TestIndustryWorldDeviceFixtures.RESOURCE_ID,
                        NamespacedId.parse("chemical_test_industry:other_item"),
                        NamespacedId.parse("chemical_test_industry:other_be"),
                        NamespacedId.parse("chemical_test_industry:other_menu")),
                null, List.of());
        ApiContractException duplicateResource = assertThrows(ApiContractException.class,
                () -> WorldDevices.register(claim));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, duplicateResource.code());
        assertTrue(WorldDevices.find(OTHER_CLAIM_ID).isEmpty(),
                "the rejected later declaration must leave no partial entry");
        assertSame(declared, WorldDevices.require(WorldDeviceExample.deviceId()));
        assertEquals(1, WorldDevices.size());
    }

    @Test
    void aForeignOwnerCannotClaimTheAddonResourcesAndReservedNamespacesStayClosed()
    {
        ApiContractException foreignOwner = assertThrows(ApiContractException.class,
                () -> new WorldDeviceSpi.Descriptor("othermod:device", "othermod", 1,
                        new WorldDeviceResources(
                                TestIndustryWorldDeviceFixtures.RESOURCE_ID,
                                TestIndustryWorldDeviceFixtures.RESOURCE_ID,
                                TestIndustryWorldDeviceFixtures.RESOURCE_ID,
                                TestIndustryWorldDeviceFixtures.RESOURCE_ID),
                        null, List.of()));
        assertEquals(ApiContractException.Code.INVALID_OWNER, foreignOwner.code());

        NamespacedId chemicalId = NamespacedId.parse("chemical:example_device");
        ApiContractException reserved = assertThrows(ApiContractException.class,
                () -> new WorldDeviceSpi.Descriptor("chemical:example_device", "chemical", 1,
                        new WorldDeviceResources(chemicalId, chemicalId, chemicalId, null),
                        null, List.of()));
        assertEquals(ApiContractException.Code.INVALID_OWNER, reserved.code());
        assertTrue(WorldDevices.find(chemicalId).isEmpty());
    }

    @Test
    void twoNamespacesBindIndependentlyAndOneFailureDoesNotAffectTheOther()
    {
        WorldDeviceExample.declare();
        WorldDeviceSpi.Descriptor other = otherModDevice();
        WorldDevices.register(other);

        WorldDeviceRegistry.BindReport missingBlock =
                WorldDevices.bind(probeFor(OTHER_ID));
        assertFalse(missingBlock.allBound());
        assertEquals(1, missingBlock.bound());
        assertEquals(1, missingBlock.unavailable());
        assertEquals(WorldDeviceRegistry.State.UNAVAILABLE,
                WorldDevices.registry().stateOf(WorldDeviceExample.deviceId()));
        assertEquals(WorldDeviceRegistry.BindFailure.MISSING_BLOCK,
                WorldDevices.registry().failureOf(WorldDeviceExample.deviceId()).orElseThrow());
        assertEquals(WorldDeviceRegistry.State.BOUND,
                WorldDevices.registry().stateOf(OTHER_ID));
        assertFalse(WorldDeviceExample.bound());

        Set<NamespacedId> both = Set.of(TestIndustryWorldDeviceFixtures.RESOURCE_ID, OTHER_ID);
        WorldDeviceRegistry.BindReport ownerMissing = WorldDevices.bind(
                new TestIndustryWorldDeviceFixtures.ExampleProbe(both, both, both, both,
                        Set.of(TestIndustryIds.MOD_ID)));
        assertEquals(WorldDeviceRegistry.BindFailure.OWNER_NOT_LOADED,
                WorldDevices.registry().failureOf(WorldDeviceExample.deviceId()).orElseThrow());
        assertEquals(WorldDeviceRegistry.State.BOUND,
                WorldDevices.registry().stateOf(OTHER_ID),
                "re-binding must not disturb the other mod's device");

        WorldDeviceRegistry.BindReport allBound = WorldDevices.bind(probeFor(OTHER_ID,
                TestIndustryWorldDeviceFixtures.RESOURCE_ID));
        assertTrue(allBound.allBound(), allBound.toString());
        assertEquals(2, allBound.bound());
        assertTrue(WorldDeviceExample.bound());
        assertEquals(WorldDeviceRegistry.State.BOUND, WorldDevices.registry().stateOf(OTHER_ID));
    }

    @Test
    void platformSourcesNeverReferenceOrClaimTheAddonNamespace() throws IOException
    {
        Path root = Path.of("src", "main", "java", "com", "chemical");
        assertTrue(Files.isDirectory(root), "platform source root missing: " + root.toAbsolutePath());
        List<String> violations = new ArrayList<>();
        int scanned = 0;
        try (Stream<Path> stream = Files.walk(root))
        {
            for (Path file : stream.filter(path -> path.toString().endsWith(".java"))
                    .sorted().toList())
            {
                scanned++;
                String text = Files.readString(file, StandardCharsets.UTF_8);
                if (text.contains(TestIndustryIds.MOD_ID))
                {
                    violations.add(root.relativize(file).toString().replace('\\', '/'));
                }
            }
        }
        assertTrue(scanned > 50, "source scan found only " + scanned + " platform files");
        assertTrue(violations.isEmpty(),
                "the platform must not register, name or claim the addon namespace: "
                        + String.join(", ", violations));
    }

    private static WorldDeviceSpi.Descriptor otherModDevice()
    {
        return new WorldDeviceSpi.Descriptor(OTHER_ID.toString(), "othermod", 1,
                new WorldDeviceResources(OTHER_ID, OTHER_ID, OTHER_ID, OTHER_ID),
                null, List.of());
    }

    private static TestIndustryWorldDeviceFixtures.ExampleProbe probeFor(
            NamespacedId... extraIds)
    {
        java.util.Set<NamespacedId> resources = new java.util.HashSet<>(Set.of(extraIds));
        return new TestIndustryWorldDeviceFixtures.ExampleProbe(resources, resources,
                resources, resources, Set.of());
    }
}
