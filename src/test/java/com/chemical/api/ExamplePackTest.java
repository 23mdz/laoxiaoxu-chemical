package com.chemical.api;

import com.chemical.content.ExamplePack;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExamplePackTest
{
    @TempDir
    Path temp;

    @BeforeEach
    void resetBefore()
    {
        ChemicalApi.reset();
    }

    @AfterEach
    void resetAfter()
    {
        ChemicalApi.reset();
    }

    @Test
    void loadsExamplePackThroughThePublicApi()
    {
        ExamplePack.LoadedPack pack = ExamplePack.load(ExamplePackTestSupport.examplePack());
        assertEquals("chemical_examplepack", pack.packId());
        assertEquals("examplepack", pack.owner());
        assertEquals(SchemaVersion.contentPack(3), pack.contentPackSchema());
        assertEquals(ApiVersion.parse("1.1.0"), pack.apiVersion());
        assertEquals(List.of("examplepack:demo_coolant", "examplepack:demo_coolant_vapor"),
                pack.substanceIds());
        assertEquals(List.of("examplepack:demo_heater"), pack.deviceIds());
        assertEquals(List.of("examplepack:demo_coolant_vaporization"), pack.recipeIds());
        assertEquals(SolverSpi.BUILTIN_SEQUENTIAL_ID, pack.solverId());
        assertFalse(pack.hasWarnings(), pack.warnings()::toString);

        assertEquals(BuiltinSubstances.COUNT + 2, ChemicalApi.substances().size());
        NamespacedId coolant = NamespacedId.parse("examplepack:demo_coolant");
        SubstanceOwnership.Definition definition = ChemicalApi.substances().require(coolant);
        assertEquals("examplepack", definition.owner());
        assertEquals("C3H8O2", definition.attribute("formula"));
        assertEquals("liquid", definition.attribute("state"));
        assertEquals("Demo Coolant (example)", definition.attribute("name_en"));
        assertEquals("示例冷却液", definition.attribute("name_zh"));
        assertEquals("gas", ChemicalApi.substances()
                .require(NamespacedId.parse("examplepack:demo_coolant_vapor"))
                .attribute("state"));

        assertEquals(1, ChemicalApi.devices().size());
        DeviceSpi device = ChemicalApi.devices().require(
                NamespacedId.parse("examplepack:demo_heater"));
        assertInstanceOf(DeviceSpi.Descriptor.class, device);
        assertEquals("examplepack", device.owner());
        assertEquals(2, device.ports().size());
        assertEquals(new PortSpec("in", PortType.LIQUID, PortDirection.IN, 100.0, false),
                device.ports().get(0));
        assertEquals(new PortSpec("out", PortType.LIQUID, PortDirection.OUT, 100.0, false),
                device.ports().get(1));
        assertEquals(Set.of("tick", "heater", "examplepack:controlled"), device.capabilities());
        assertEquals(SolverSpi.BUILTIN_SEQUENTIAL_ID, pack.solverId());
    }

    @Test
    void loadsIntoExplicitRegistriesWithoutTouchingSharedState()
    {
        SubstanceOwnership.Registry substances = new SubstanceOwnership.Registry();
        DeviceSpi.Registry devices = new DeviceSpi.Registry();
        SolverSpi.Registry solvers = new SolverSpi.Registry();
        solvers.register(new SolverSpi.BuiltinSequential());
        ExamplePack.LoadedPack pack = ExamplePack.load(
                ExamplePackTestSupport.examplePack(), substances, devices, solvers);
        assertEquals(2, substances.size());
        assertEquals(1, devices.size());
        assertEquals(1, solvers.size());
        assertEquals(2, pack.substanceIds().size());
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size());
        assertEquals(0, ChemicalApi.devices().size());
        assertEquals(1, ChemicalApi.solvers().size());
    }

    @Test
    void loadingTwiceRejectsDuplicatesAndKeepsTheFirstRegistration()
    {
        ExamplePack.load(ExamplePackTestSupport.examplePack());
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ExamplePack.load(ExamplePackTestSupport.examplePack()));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, error.code());
        assertTrue(error.reason().contains("already registered"), error.reason());
        assertTrue(error.getMessage().contains("fix:"), error.getMessage());
        assertEquals(BuiltinSubstances.COUNT + 2, ChemicalApi.substances().size());
        assertEquals(1, ChemicalApi.devices().size());
        assertEquals(1, ChemicalApi.solvers().size());
    }

    @Test
    void unknownSchemaVersionIsRejectedBeforeAnyRegistration() throws IOException
    {
        Path copy = ExamplePackTestSupport.copyTo(temp.resolve("schema5"));
        ExamplePackTestSupport.replaceText(copy.resolve("pack.json"),
                "\"schema_version\": 3", "\"schema_version\": 5");
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ExamplePack.load(copy));
        assertEquals(ApiContractException.Code.UNSUPPORTED_SCHEMA, error.code());
        assertEquals("schema_version", error.field());
        assertTrue(error.getMessage().contains("supported content-pack schemas"), error.getMessage());
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size());
        assertEquals(0, ChemicalApi.devices().size());
    }

    @Test
    void incompatibleApiVersionIsRejectedBeforeAnyRegistration() throws IOException
    {
        Path copy = ExamplePackTestSupport.copyTo(temp.resolve("api2"));
        ExamplePackTestSupport.replaceText(copy.resolve("pack.json"),
                "\"api_version\": \"1.0.0\"", "\"api_version\": \"2.0.0\"");
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ExamplePack.load(copy));
        assertEquals(ApiContractException.Code.UNSUPPORTED_API_VERSION, error.code());
        assertEquals("api_version", error.field());
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size());
        assertEquals(0, ChemicalApi.devices().size());
    }

    @Test
    void foreignNamespaceIsRejectedWithOwnerLocation() throws IOException
    {
        Path copy = ExamplePackTestSupport.copyTo(temp.resolve("foreign"));
        ExamplePackTestSupport.replaceText(copy.resolve("substances.json"),
                "\"id\": \"examplepack:demo_coolant\"", "\"id\": \"other:demo_coolant\"");
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ExamplePack.load(copy));
        assertEquals(ApiContractException.Code.INVALID_OWNER, error.code());
        assertTrue(error.field().endsWith(".id"), error.field());
        assertTrue(error.reason().contains("other"), error.reason());
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size());
        assertEquals(0, ChemicalApi.devices().size());
    }

    @Test
    void duplicateAgainstExistingDeviceRollsBackNewSubstances() throws IOException
    {
        ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                "examplepack:demo_heater", "examplepack", List.of(), Set.of("preexisting")));
        Path copy = ExamplePackTestSupport.copyTo(temp.resolve("rollback"));
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ExamplePack.load(copy));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, error.code());
        assertEquals("device.id", error.field());
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size(),
                "substances registered before the failing device must be rolled back");
        assertEquals(1, ChemicalApi.devices().size());
        assertEquals(Set.of("preexisting"), ChemicalApi.devices()
                .require(NamespacedId.parse("examplepack:demo_heater")).capabilities());
        assertEquals(1, ChemicalApi.solvers().size());
    }

    @Test
    void schemaMismatchBetweenPackAndContentManifestIsRejected() throws IOException
    {
        Path copy = ExamplePackTestSupport.copyTo(temp.resolve("mismatch"));
        ExamplePackTestSupport.replaceText(copy.resolve("pack.json"),
                "\"schema_version\": 3", "\"schema_version\": 2");
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ExamplePack.load(copy));
        assertEquals(ApiContractException.Code.INVALID_PACK, error.code());
        assertTrue(error.field().contains("schema_version"), error.field());
        assertTrue(error.reason().contains("schema"), error.reason());
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size());
        assertEquals(0, ChemicalApi.devices().size());
    }

    @Test
    void malformedDevicePortIsRejectedWithFileLocation() throws IOException
    {
        Path copy = ExamplePackTestSupport.copyTo(temp.resolve("badport"));
        ExamplePackTestSupport.replaceText(copy.resolve("devices.json"),
                "\"type\": \"LIQUID\"", "\"type\": \"PLASMA\"");
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ExamplePack.load(copy));
        assertEquals(ApiContractException.Code.INVALID_PACK, error.code());
        assertTrue(error.field().contains("devices.json:devices[0].ports[0].type"), error.field());
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size());
        assertEquals(0, ChemicalApi.devices().size());
    }

    @Test
    void examplePackFilesAreReadOnlyDataWithoutHazardFlags() throws IOException
    {
        Path dir = ExamplePackTestSupport.examplePack();
        for (String file : List.of("pack.json", "content_pack.json", "substances.json",
                "reactions.json", "devices.json", "ExampleDevice.java", "README.md"))
            assertTrue(Files.isRegularFile(dir.resolve(file)), file);
        String substances = Files.readString(dir.resolve("substances.json"));
        assertFalse(substances.contains("\"toxic\""));
        assertFalse(substances.contains("\"flammable\""));
        assertFalse(substances.contains("\"explosive\""));
        String readme = Files.readString(dir.resolve("README.md"));
        assertTrue(readme.contains("危险") || readme.toLowerCase().contains("hazard"));
    }
}
