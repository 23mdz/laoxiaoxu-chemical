package com.chemical.world.api;

import com.chemical.api.ApiContractException;
import com.chemical.api.NamespacedId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P4a declaration-phase ownership and duplicate tests. */
class WorldDeviceDeclarationTest
{
    private static final String OWNER = "testindustry";

    private static void assertCode(ApiContractException.Code code, Executable action)
    {
        ApiContractException error = assertThrows(ApiContractException.class, action);
        assertEquals(code, error.code(), error.getMessage());
    }

    @Test
    void descriptorExposesIdentityResourcesAndActions()
    {
        WorldDeviceActionCodec<byte[]> open =
                WorldDeviceTestSupport.actionCodec("testindustry:open", 2);
        WorldDeviceSpi.Descriptor descriptor = WorldDeviceTestSupport.descriptor(
                "testindustry:retort", OWNER, 3,
                "retort", "retort_item", "retort_be", "retort_menu",
                "testindustry:retort", List.of(open));

        assertEquals("testindustry:retort", descriptor.id());
        assertEquals(OWNER, descriptor.owner());
        assertEquals(3, descriptor.protocolVersion());
        assertEquals("testindustry:retort", descriptor.deviceTypeId());
        assertEquals(NamespacedId.parse("testindustry:retort"),
                descriptor.resources().block());
        assertEquals(NamespacedId.parse("testindustry:retort_item"),
                descriptor.resources().item());
        assertEquals(NamespacedId.parse("testindustry:retort_be"),
                descriptor.resources().blockEntityType());
        assertEquals(NamespacedId.parse("testindustry:retort_menu"),
                descriptor.resources().menu());
        assertEquals(List.of(open), descriptor.actions());
        assertThrows(UnsupportedOperationException.class, () -> descriptor.actions().clear());
    }

    @Test
    void malformedDeviceIdsAreRejected()
    {
        WorldDeviceResources resources = WorldDeviceTestSupport.resources(OWNER, "retort");
        for (String id : List.of("testindustry", "testindustry:", ":retort",
                "testindustry:a:b", "TestIndustry:retort", "testindustry:Retort",
                "testindustry:retort space"))
        {
            assertCode(ApiContractException.Code.INVALID_ID,
                    () -> new WorldDeviceSpi.Descriptor(id, OWNER, 1, resources, null));
        }
    }

    @Test
    void ownerMustEqualTheIdNamespace()
    {
        assertCode(ApiContractException.Code.INVALID_OWNER,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", "otherowner",
                        1, WorldDeviceTestSupport.resources(OWNER, "retort"), null));
    }

    @Test
    void reservedNamespacesAreRejected()
    {
        for (String owner : List.of("chemical", "minecraft", "forge", "config",
                "neoforge", "fml"))
        {
            assertCode(ApiContractException.Code.INVALID_OWNER,
                    () -> new WorldDeviceSpi.Descriptor(owner + ":retort", owner, 1,
                            WorldDeviceTestSupport.resources(owner, "retort"), null));
        }
    }

    @Test
    void registryRevalidatesCustomImplementations()
    {
        WorldDeviceRegistry registry = new WorldDeviceRegistry();
        assertCode(ApiContractException.Code.INVALID_OWNER,
                () -> registry.declare(new WorldDeviceTestSupport.StubDevice(
                        "testindustry:retort", "otherowner", 1, null,
                        WorldDeviceTestSupport.resources(OWNER, "retort"), List.of())));
        assertCode(ApiContractException.Code.INVALID_OWNER,
                () -> registry.declare(new WorldDeviceTestSupport.StubDevice(
                        "chemical:retort", "chemical", 1, null,
                        WorldDeviceTestSupport.resources("chemical", "retort"), List.of())));
        assertCode(ApiContractException.Code.INVALID_ID,
                () -> registry.declare(new WorldDeviceTestSupport.StubDevice(
                        "retort", OWNER, 1, null,
                        WorldDeviceTestSupport.resources(OWNER, "retort"), List.of())));
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> registry.declare(new WorldDeviceTestSupport.StubDevice(
                        "testindustry:retort", OWNER, 1, null,
                        WorldDeviceTestSupport.resources(OWNER, "retort"), null)));
        assertEquals(0, registry.size());
    }

    @Test
    void nullDeviceIsRejected()
    {
        WorldDeviceRegistry registry = new WorldDeviceRegistry();
        assertCode(ApiContractException.Code.INVALID_DEFINITION, () -> registry.declare(null));
    }

    @Test
    void duplicateDeviceIdIsRejectedAndFirstWins()
    {
        WorldDeviceRegistry registry = new WorldDeviceRegistry();
        WorldDeviceSpi first = WorldDeviceTestSupport.descriptor(OWNER, "retort");
        WorldDeviceSpi second = WorldDeviceTestSupport.descriptor(
                "testindustry:retort", OWNER, 1,
                "other", "other", "other", "other", null, List.of());
        assertSame(first, registry.declare(first));
        assertCode(ApiContractException.Code.DUPLICATE_ID, () -> registry.declare(second));
        assertEquals(1, registry.size());
        assertSame(first, registry.require(NamespacedId.parse("testindustry:retort")));
        assertFalse(registry.find(NamespacedId.parse("testindustry:other")).isPresent());
    }

    @Test
    void duplicateBlockItemBlockEntityAndMenuClaimsRejectLaterDeclaration()
    {
        String[] kinds = {"block", "item", "blockEntityType", "menu"};
        for (String kind : kinds)
        {
            WorldDeviceRegistry registry = new WorldDeviceRegistry();
            WorldDeviceSpi first = WorldDeviceTestSupport.descriptor(
                    "testindustry:first", OWNER, 1,
                    "shared", "shared_item", "shared_be", "shared_menu",
                    null, List.of());
            registry.declare(first);
            WorldDeviceSpi second = WorldDeviceTestSupport.descriptor(
                    "testindustry:second", OWNER, 1,
                    "block".equals(kind) ? "shared" : "second",
                    "item".equals(kind) ? "shared_item" : "second_item",
                    "blockEntityType".equals(kind) ? "shared_be" : "second_be",
                    "menu".equals(kind) ? "shared_menu" : "second_menu",
                    null, List.of());
            ApiContractException error = assertThrows(ApiContractException.class,
                    () -> registry.declare(second));
            assertEquals(ApiContractException.Code.DUPLICATE_ID, error.code(), kind);
            assertTrue(error.field().contains(kind == null ? "" : fieldName(kind)),
                    "unexpected field for " + kind + ": " + error.field());
            assertEquals(1, registry.size(), kind);
            assertFalse(registry.find(NamespacedId.parse("testindustry:second")).isPresent(),
                    kind);
            assertSame(first, registry.require(NamespacedId.parse("testindustry:first")));
        }
    }

    private static String fieldName(String kind)
    {
        return switch (kind)
        {
            case "block" -> "resource.block";
            case "item" -> "resource.item";
            case "blockEntityType" -> "resource.blockEntityType";
            default -> "resource.menu";
        };
    }

    @Test
    void resourceNamespacesMustMatchTheOwner()
    {
        NamespacedId own = NamespacedId.parse("testindustry:retort");
        NamespacedId foreign = NamespacedId.parse("otherowner:retort");
        List<WorldDeviceResources> resources = List.of(
                new WorldDeviceResources(foreign, own, own, own),
                new WorldDeviceResources(own, foreign, own, own),
                new WorldDeviceResources(own, own, foreign, own),
                new WorldDeviceResources(own, own, own, foreign));
        for (WorldDeviceResources candidate : resources)
        {
            assertCode(ApiContractException.Code.INVALID_OWNER,
                    () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 1,
                            candidate, null));
        }
    }

    @Test
    void protocolMustBePositive()
    {
        WorldDeviceResources resources = WorldDeviceTestSupport.resources(OWNER, "retort");
        assertCode(ApiContractException.Code.INVALID_VERSION,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 0,
                        resources, null));
        assertCode(ApiContractException.Code.INVALID_VERSION,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, -1,
                        resources, null));
    }

    @Test
    void optionalDeviceTypeBindingMustBeOwnedAndWellFormed()
    {
        WorldDeviceResources resources = WorldDeviceTestSupport.resources(OWNER, "retort");
        assertCode(ApiContractException.Code.INVALID_OWNER,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 1,
                        resources, "otherowner:retort"));
        assertCode(ApiContractException.Code.INVALID_ID,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 1,
                        resources, "retort"));
        WorldDeviceSpi.Descriptor valid = new WorldDeviceSpi.Descriptor(
                "testindustry:retort", OWNER, 1, resources, "testindustry:retort");
        assertEquals("testindustry:retort", valid.deviceTypeId());
        assertTrue(valid.actions().isEmpty());
    }

    @Test
    void actionCodecsAreValidatedAtDeclaration()
    {
        WorldDeviceResources resources = WorldDeviceTestSupport.resources(OWNER, "retort");
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 1,
                        resources, null, null));
        assertCode(ApiContractException.Code.DUPLICATE_ID,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 1,
                        resources, null, List.of(
                                WorldDeviceTestSupport.actionCodec("testindustry:open", 1),
                                WorldDeviceTestSupport.actionCodec("testindustry:open", 2))));
        assertCode(ApiContractException.Code.INVALID_OWNER,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 1,
                        resources, null, List.of(
                                WorldDeviceTestSupport.actionCodec("otherowner:open", 1))));
        assertCode(ApiContractException.Code.INVALID_VERSION,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 1,
                        resources, null, List.of(
                                WorldDeviceTestSupport.actionCodec("testindustry:open", 0))));
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 1,
                        resources, null, List.of(WorldDeviceTestSupport.actionCodec(
                                "testindustry:open", 1,
                                WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES + 1))));
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 1,
                        resources, null, List.of(
                                WorldDeviceTestSupport.actionCodec("testindustry:open", 1, 0))));

        WorldDeviceActionCodec<byte[]> nullId = new WorldDeviceActionCodec<>()
        {
            @Override
            public NamespacedId actionId()
            {
                return null;
            }

            @Override
            public int codecVersion()
            {
                return 1;
            }

            @Override
            public byte[] encode(byte[] value)
            {
                return value;
            }

            @Override
            public byte[] decode(byte[] payload)
            {
                return payload;
            }
        };
        assertCode(ApiContractException.Code.INVALID_ID,
                () -> new WorldDeviceSpi.Descriptor("testindustry:retort", OWNER, 1,
                        resources, null, List.of(nullId)));
    }

    @Test
    void validDeclarationStartsInDeclaredState()
    {
        WorldDeviceRegistry registry = new WorldDeviceRegistry();
        WorldDeviceSpi device = WorldDeviceTestSupport.descriptor(OWNER, "retort");
        registry.declare(device);
        assertEquals(WorldDeviceRegistry.State.DECLARED,
                registry.stateOf(NamespacedId.parse("testindustry:retort")));
        assertTrue(registry.failureOf(NamespacedId.parse("testindustry:retort")).isEmpty());
    }
}
