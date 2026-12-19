package com.chemical.neoforge;

import com.chemical.api.ApiContractException;
import com.chemical.api.ApiExtensions;
import com.chemical.api.ApiVersion;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceModelProvider;
import com.chemical.api.DeviceSpi;
import com.chemical.api.ExtensionReport;
import com.chemical.api.FlowsheetBuilder;
import com.chemical.api.NamespacedId;
import com.chemical.api.SchemaVersion;
import com.chemical.api.SimpleInventory;
import com.chemical.api.SimpleMaterialStream;
import com.chemical.api.SolverSpi;
import com.chemical.api.SubstanceOwnership;
import com.chemical.core.flowsheet.FlowsheetApi;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.flowsheet.impl.SequentialSolver;
import com.chemical.core.species.SpeciesApi;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.unitop.UnitOpApi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P4f: the ported public API ({@code com.chemical.api}, 20 files copied
 * byte-for-byte from 1.20.1), ownership rules, SPI registries, headless
 * flowsheet builder, simple stream/inventory implementations and the built-in
 * example extension ({@link NeoApiExample}).
 *
 * <p>All tests are Minecraft-free; the API package itself has no Minecraft or
 * NeoForge imports, so the same code runs in JUnit and in the mod runtime.</p>
 */
class NeoP4fApiTest
{
    private static final SpeciesId WATER = new SpeciesId("water");
    private static final SpeciesId A = new SpeciesId("test.a");
    private static final SpeciesId B = new SpeciesId("test.b");
    private static final double DT = 0.05;

    @BeforeEach
    void resetBefore()
    {
        ChemicalApi.reset();
        ApiExtensions.reset();
    }

    @AfterEach
    void resetAfter()
    {
        ChemicalApi.reset();
        ApiExtensions.reset();
    }

    // ------------------------------------------------------------ helpers --

    private static String read(Path path)
    {
        try
        {
            return Files.readString(path, StandardCharsets.UTF_8);
        }
        catch (IOException error)
        {
            throw new AssertionError("cannot read " + path.toAbsolutePath(), error);
        }
    }

    private static PortSpec in(String name)
    {
        return new PortSpec(name, PortType.LIQUID, PortDirection.IN, 100.0, false);
    }

    private static PortSpec out(String name)
    {
        return new PortSpec(name, PortType.LIQUID, PortDirection.OUT, 100.0, false);
    }

    /** Constant water source with one OUT port named {@code "out"}. */
    private static FlowDevice source(String id)
    {
        return new FlowDevice()
        {
            private final List<PortSpec> ports = List.of(out("out"));

            @Override
            public String id()
            {
                return id;
            }

            @Override
            public List<PortSpec> ports()
            {
                return ports;
            }

            @Override
            public void evaluate(DeviceContext context) throws DeviceException
            {
                MutableMaterialStream stream = context.outputStreams().get("out");
                if (stream == null)
                    throw new DeviceException(id, "MISSING_PORT",
                            "source needs a connected 'out' port");
                stream.clear();
                stream.setMolarFlow(WATER, 2.0);
                stream.setTemperatureK(320.0);
                stream.setPressurePa(200_000.0);
                stream.setPhase(Phase.LIQUID);
            }
        };
    }

    /** Pass-through sink with one IN port named {@code "in"}. */
    private static FlowDevice sink(String id)
    {
        return new FlowDevice()
        {
            private final List<PortSpec> ports = List.of(in("in"));

            @Override
            public String id()
            {
                return id;
            }

            @Override
            public List<PortSpec> ports()
            {
                return ports;
            }

            @Override
            public void evaluate(DeviceContext context)
            {
                // The solver owns the streams; a sink intentionally does nothing.
            }
        };
    }

    private static SolverSpi testSolver(String id, String owner, boolean isDefault)
    {
        return new SolverSpi()
        {
            @Override
            public String id()
            {
                return id;
            }

            @Override
            public String owner()
            {
                return owner;
            }

            @Override
            public boolean isDefault()
            {
                return isDefault;
            }

            @Override
            public Set<String> capabilities()
            {
                return Set.of("sequential", "example");
            }

            @Override
            public SolveReport solve(Flowsheet flowsheet, double dtSeconds)
            {
                return new SequentialSolver().solve(flowsheet, dtSeconds);
            }
        };
    }

    private static DeviceModelProvider model(String modelId)
    {
        return new DeviceModelProvider()
        {
            @Override
            public String modelId()
            {
                return modelId;
            }

            @Override
            public FlowDevice create(String deviceId, Map<String, Double> parameters)
            {
                return source(deviceId);
            }
        };
    }

    // ------------------------------------------------------- ported sources --

    @Test
    void allTwentyApiSourcesMatchRootByteForByte()
    {
        Path root = Path.of("..", "src", "main", "java", "com", "chemical", "api");
        Path neo = Path.of("src", "main", "java", "com", "chemical", "api");
        List<String> names;
        try (Stream<Path> paths = Files.list(neo))
        {
            names = paths.filter(path -> path.getFileName().toString().endsWith(".java"))
                    .map(path -> path.getFileName().toString())
                    .sorted()
                    .toList();
        }
        catch (IOException error)
        {
            throw new AssertionError("cannot list " + neo.toAbsolutePath(), error);
        }
        assertEquals(20, names.size(), names::toString);
        assertEquals(Set.of(
                "ApiChecks.java", "ApiContractException.java", "ApiExtensions.java",
                "ApiVersion.java", "BuiltinDeviceModels.java", "BuiltinSubstances.java",
                "ChemicalApi.java", "DeviceModelProvider.java", "DeviceSpi.java",
                "ExtensionReport.java", "FlowsheetBuilder.java", "NamespacedId.java",
                "SchemaVersion.java", "SimpleInventory.java", "SimpleMaterialStream.java",
                "SolverSpi.java", "Substance.java", "SubstanceOwnership.java",
                "SubstanceState.java", "package-info.java"), Set.copyOf(names));
        for (String name : names)
        {
            String text = read(neo.resolve(name));
            assertEquals(read(root.resolve(name)), text, name);
            assertFalse(text.contains("net.minecraft"), "Minecraft type in " + name);
            assertFalse(text.contains("net.neoforged"), "NeoForge type in " + name);
            assertFalse(text.contains("net.minecraftforge"), "Forge type in " + name);
            assertFalse(text.contains("com.mojang"), "Mojang type in " + name);
        }
    }

    // ------------------------------------------------------------- version --

    @Test
    void apiVersionIsOneOneZeroAndEnforcesCompatibility()
    {
        assertEquals("1.1.0", ApiVersion.VERSION);
        assertEquals(1, ApiVersion.MAJOR);
        assertEquals(1, ApiVersion.MINOR);
        assertEquals(0, ApiVersion.PATCH);
        assertEquals(new ApiVersion.SemVer(1, 1, 0), ApiVersion.current());
        assertEquals("1.1.0", ChemicalApi.versionString());
        assertEquals(ChemicalApi.version(), ApiVersion.current());

        assertEquals(ApiVersion.current(), ApiVersion.requireCompatible("1.0.0"));
        assertEquals(ApiVersion.current(), ApiVersion.requireCompatible("1.1.0"));
        assertEquals(ApiVersion.current(), ChemicalApi.requireVersion("1.1.0"));
        assertTrue(ApiVersion.isCompatible("1.1.0"));
        assertFalse(ApiVersion.isCompatible("1.1.1"));
        assertFalse(ApiVersion.isCompatible("1.2.0"));
        assertFalse(ApiVersion.isCompatible("2.0.0"));

        ApiContractException missingMinor = assertThrows(ApiContractException.class,
                () -> ApiVersion.requireCompatible("1.2.0"));
        assertEquals(ApiContractException.Code.UNSUPPORTED_API_VERSION, missingMinor.code());
        assertEquals("api_version", missingMinor.field());
        assertEquals("1.2.0", missingMinor.identifier());

        ApiContractException newMajor = assertThrows(ApiContractException.class,
                () -> ChemicalApi.requireVersion("2.0.0"));
        assertEquals(ApiContractException.Code.UNSUPPORTED_API_VERSION, newMajor.code());

        ApiContractException invalid = assertThrows(ApiContractException.class,
                () -> ApiVersion.parse("v1.0.0"));
        assertEquals(ApiContractException.Code.INVALID_VERSION, invalid.code());
        assertThrows(ApiContractException.class, () -> ApiVersion.parse(null));
        assertTrue(new ApiVersion.SemVer(1, 2, 0).compareTo(new ApiVersion.SemVer(1, 1, 9)) > 0);
    }

    // ----------------------------------------------------------- ownership --

    @Test
    void builtinSubstancesArePreRegisteredAsChemicalOwned()
    {
        assertEquals(208, ChemicalApi.BUILTIN_SUBSTANCE_COUNT);
        assertEquals(208, ChemicalApi.substances().size());
        assertEquals(208, ChemicalApi.substances().definitions().size());

        NamespacedId water = NamespacedId.parse("chemical:water");
        SubstanceOwnership.Definition definition = ChemicalApi.substances().require(water);
        assertEquals("chemical", definition.owner());
        assertEquals("H2O", definition.attribute("formula"));
        assertEquals("liquid", definition.attribute("state"));
        assertNotNull(definition.attribute("name_en"));
        assertEquals(water, ChemicalApi.substances().definitions().get(0).id(),
                "built-in order starts with water");
        assertTrue(ChemicalApi.substances().find(NamespacedId.parse("chemical:ethanol")).isPresent());

        long chemicalOwned = ChemicalApi.substances().definitions().stream()
                .filter(entry -> entry.owner().equals(ChemicalApi.OWNER)).count();
        assertEquals(208, chemicalOwned);
        assertEquals(208, ChemicalApi.substances().definitions().stream()
                .map(SubstanceOwnership.Definition::id).distinct().count());
    }

    @Test
    void ownershipRejectsBaseDefinitionsInChemicalNamespace()
    {
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().register(SubstanceOwnership.Definition.of(
                        "chemical:demo_new", "chemical", Map.of("formula", "X"))));
        assertEquals(ApiContractException.Code.NOT_OWNED, error.code());
        assertEquals("chemical:demo_new", error.identifier());
        assertEquals("substance.id", error.field());
        assertTrue(error.remedy().contains("extend"), error.remedy());
        assertEquals(208, ChemicalApi.substances().size());
        assertTrue(ChemicalApi.substances().find(NamespacedId.parse("chemical:demo_new")).isEmpty());

        SubstanceOwnership.Definition addon = ChemicalApi.substances().register(
                SubstanceOwnership.Definition.of("examplepack:demo_coolant", "examplepack",
                        Map.of("formula", "C3H8O2", "state", "liquid")));
        assertEquals("examplepack", addon.owner());
        assertEquals(209, ChemicalApi.substances().size());
    }

    @Test
    void ownershipValidatesIdGrammarAndOwnerMismatch()
    {
        assertEquals("examplepack:demo_coolant",
                NamespacedId.parse("examplepack:demo_coolant").toString());
        assertEquals(new NamespacedId("examplepack", "demo_coolant"),
                NamespacedId.parse("examplepack:demo_coolant"));
        assertTrue(NamespacedId.parse("chemical:water").ownedBy("chemical"));
        assertFalse(NamespacedId.parse("chemical:water").ownedBy("examplepack"));
        assertTrue(NamespacedId.isValidNamespace("examplepack"));
        assertTrue(NamespacedId.isValidNamespace("chemical"));
        assertFalse(NamespacedId.isValidNamespace("ExamplePack"));
        assertFalse(NamespacedId.isValidNamespace("a"));
        assertFalse(NamespacedId.isValidNamespace(null));
        assertTrue(NamespacedId.parse("aa:b").compareTo(NamespacedId.parse("aa:c")) < 0);

        for (String bad : new String[]{"water", ":water", "examplepack:", "a:b:c",
                "ExamplePack:demo", "examplepack:Demo", "examplepack:demo x",
                "examplepack:/demo", "examplepack:..", " "})
        {
            ApiContractException error = assertThrows(ApiContractException.class,
                    () -> NamespacedId.parse(bad), bad);
            assertEquals(ApiContractException.Code.INVALID_ID, error.code(), bad);
        }
        assertThrows(ApiContractException.class, () -> NamespacedId.parse(null));
        assertThrows(ApiContractException.class, () -> new NamespacedId("examplepack", ""));

        ApiContractException mismatch = assertThrows(ApiContractException.class,
                () -> SubstanceOwnership.Definition.of("examplepack:demo_coolant", "otherpack",
                        Map.of("formula", "C3H8O2")));
        assertEquals(ApiContractException.Code.INVALID_OWNER, mismatch.code());
        assertEquals("examplepack:demo_coolant", mismatch.identifier());

        ApiContractException badAttribute = assertThrows(ApiContractException.class,
                () -> SubstanceOwnership.Definition.of("examplepack:demo_coolant", "examplepack",
                        Map.of("Formula", "C3H8O2")));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, badAttribute.code());
    }

    @Test
    void ownershipAllowsAddonExtensionsOfBuiltinWater()
    {
        NamespacedId water = NamespacedId.parse("chemical:water");
        SubstanceOwnership.Extension extension = SubstanceOwnership.extend(
                "chemical:water", "examplepack", Map.of("examplepack_grade", "reagent"));
        assertEquals("examplepack", extension.owner());
        assertEquals(Map.of("examplepack_grade", "reagent"), extension.attributes());
        assertEquals(208, ChemicalApi.substances().size(),
                "extending does not add a base definition");

        assertTrue(ChemicalApi.substances().extension(water, "examplepack").isPresent());
        assertEquals(1, ChemicalApi.substances().extensions(water).size());
        Map<String, String> effective = ChemicalApi.substances().effectiveAttributes(water);
        assertEquals("H2O", effective.get("formula"));
        assertEquals("reagent", effective.get("examplepack_grade"));
        assertEquals("liquid", effective.get("state"));

        ApiContractException immutable = assertThrows(ApiContractException.class,
                () -> SubstanceOwnership.extend("chemical:water", "examplepack",
                        Map.of("formula", "H2O2")));
        assertEquals(ApiContractException.Code.IMMUTABLE_BASE, immutable.code());

        ApiContractException unknown = assertThrows(ApiContractException.class,
                () -> SubstanceOwnership.extend("chemical:not_a_substance", "examplepack",
                        Map.of("examplepack_grade", "reagent")));
        assertEquals(ApiContractException.Code.UNKNOWN_ID, unknown.code());

        ApiContractException empty = assertThrows(ApiContractException.class,
                () -> SubstanceOwnership.extend("chemical:water", "examplepack", Map.of()));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, empty.code());

        ApiContractException notOwner = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().update(water, "examplepack",
                        Map.of("formula", "H2O2")));
        assertEquals(ApiContractException.Code.NOT_OWNED, notOwner.code());
        assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().remove(water, "examplepack"));
    }

    @Test
    void ownershipRejectsDuplicatesForeignUpdatesAndRemovals()
    {
        NamespacedId coolant = NamespacedId.parse("examplepack:demo_coolant");
        SubstanceOwnership.Definition definition = SubstanceOwnership.Definition.of(
                "examplepack:demo_coolant", "examplepack", Map.of("formula", "C3H8O2"));
        assertEquals(definition, ChemicalApi.substances().register(definition));
        assertEquals(209, ChemicalApi.substances().size());

        ApiContractException duplicate = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().register(definition));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, duplicate.code());
        assertEquals("examplepack:demo_coolant", duplicate.identifier());
        assertEquals(209, ChemicalApi.substances().size());

        SubstanceOwnership.Definition updated = ChemicalApi.substances().update(coolant,
                "examplepack", Map.of("formula", "C3H8O3", "state", "liquid"));
        assertEquals("C3H8O3", updated.attribute("formula"));
        assertEquals("C3H8O3", ChemicalApi.substances().require(coolant).attribute("formula"));

        ApiContractException foreignUpdate = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().update(coolant, "otherpack",
                        Map.of("formula", "C3H8O3")));
        assertEquals(ApiContractException.Code.NOT_OWNED, foreignUpdate.code());
        ApiContractException foreignRemove = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().remove(coolant, "otherpack"));
        assertEquals(ApiContractException.Code.NOT_OWNED, foreignRemove.code());
        assertEquals(209, ChemicalApi.substances().size());

        ChemicalApi.substances().remove(coolant, "examplepack");
        assertEquals(208, ChemicalApi.substances().size());
        assertTrue(ChemicalApi.substances().find(coolant).isEmpty());
        assertEquals(ApiContractException.Code.UNKNOWN_ID,
                assertThrows(ApiContractException.class,
                        () -> ChemicalApi.substances().require(coolant)).code());
    }

    // ---------------------------------------------------------------- SPI ----

    @Test
    void deviceSpiRegistersValidatesAndUnregistersOwnedTypes()
    {
        DeviceSpi device = new DeviceSpi.Descriptor("examplepack:demo_heater", "examplepack",
                List.of(in("in"), out("out")), Set.of("heater", "tick"), "chemical.pump");
        assertEquals("examplepack:demo_heater", device.id());
        assertEquals("examplepack", device.owner());
        assertEquals("chemical.pump", device.modelId());
        assertEquals(List.of("in", "out"),
                device.ports().stream().map(PortSpec::name).toList());
        assertEquals(Set.of("heater", "tick"), device.capabilities());

        ChemicalApi.devices().register(device);
        assertEquals(1, ChemicalApi.devices().size());
        assertEquals(1, ChemicalApi.devices().ids().size());
        assertTrue(ChemicalApi.devices().find(NamespacedId.parse("examplepack:demo_heater"))
                .isPresent());

        ApiContractException duplicate = assertThrows(ApiContractException.class,
                () -> ChemicalApi.devices().register(device));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, duplicate.code());

        ApiContractException wrongOwner = assertThrows(ApiContractException.class,
                () -> ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                        "examplepack:other_device", "otherpack")));
        assertEquals(ApiContractException.Code.INVALID_OWNER, wrongOwner.code());

        ApiContractException unknownModel = assertThrows(ApiContractException.class,
                () -> ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                        "examplepack:missing_model", "examplepack", List.of(), Set.of(),
                        "examplepack.unknown_model")));
        assertEquals(ApiContractException.Code.UNKNOWN_ID, unknownModel.code());

        ApiContractException foreignModel = assertThrows(ApiContractException.class,
                () -> new DeviceSpi.Descriptor("examplepack:foreign_model", "examplepack",
                        List.of(), Set.of(), "otherpack.model"));
        assertEquals(ApiContractException.Code.INVALID_OWNER, foreignModel.code());

        assertEquals(ApiContractException.Code.INVALID_DEFINITION,
                assertThrows(ApiContractException.class,
                        () -> new DeviceSpi.Descriptor("examplepack:bad_capability",
                                "examplepack", List.of(), Set.of("Heater"))).code());
        assertEquals(ApiContractException.Code.INVALID_DEFINITION,
                assertThrows(ApiContractException.class,
                        () -> new DeviceSpi.Descriptor("examplepack:duplicate_ports",
                                "examplepack", List.of(in("in"), in("in")), Set.of())).code());

        ApiContractException foreignRemove = assertThrows(ApiContractException.class,
                () -> ChemicalApi.devices().unregister(
                        NamespacedId.parse("examplepack:demo_heater"), "otherpack"));
        assertEquals(ApiContractException.Code.NOT_OWNED, foreignRemove.code());
        assertEquals(device, ChemicalApi.devices().unregister(
                NamespacedId.parse("examplepack:demo_heater"), "examplepack"));
        assertEquals(0, ChemicalApi.devices().size());
    }

    @Test
    void solverSpiRegistersAndRejectsSecondDefault()
    {
        assertEquals(1, ChemicalApi.solvers().size());
        SolverSpi builtin = ChemicalApi.solvers().defaultSolver().orElseThrow();
        assertEquals(SolverSpi.BUILTIN_SEQUENTIAL_ID, builtin.id());
        assertEquals("chemical", builtin.owner());
        assertEquals("1.0.0", builtin.version());
        assertTrue(builtin.isDefault());
        assertEquals(Set.of("sequential", "modular", "default"), builtin.capabilities());
        assertEquals(1, ChemicalApi.solvers().withCapabilities(Set.of("sequential")).size());

        SolverSpi addon = testSolver("examplepack:demo_solver", "examplepack", false);
        ChemicalApi.solvers().register(addon);
        assertEquals(2, ChemicalApi.solvers().size());
        assertEquals(addon, ChemicalApi.solvers().require(
                NamespacedId.parse("examplepack:demo_solver")));
        assertEquals(builtin, ChemicalApi.solvers().defaultSolver().orElseThrow(),
                "an add-on solver must not replace the built-in default");
        assertEquals(2, ChemicalApi.solvers().withCapabilities(Set.of("sequential")).size());
        assertEquals(1, ChemicalApi.solvers().withCapabilities(Set.of("modular")).size());
        assertTrue(ChemicalApi.solvers().withCapabilities(Set.of("not-a-capability")).isEmpty());

        ApiContractException secondDefault = assertThrows(ApiContractException.class,
                () -> ChemicalApi.solvers().register(
                        testSolver("examplepack:second_default", "examplepack", true)));
        assertEquals(ApiContractException.Code.DUPLICATE_DEFAULT, secondDefault.code());

        ApiContractException duplicate = assertThrows(ApiContractException.class,
                () -> ChemicalApi.solvers().register(addon));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, duplicate.code());

        ApiContractException foreignRemove = assertThrows(ApiContractException.class,
                () -> ChemicalApi.solvers().unregister(
                        NamespacedId.parse("chemical:sequential"), "examplepack"));
        assertEquals(ApiContractException.Code.NOT_OWNED, foreignRemove.code());

        SolverSpi badVersion = new SolverSpi()
        {
            @Override
            public String id()
            {
                return "examplepack:bad_version";
            }

            @Override
            public String owner()
            {
                return "examplepack";
            }

            @Override
            public String version()
            {
                return "1.0";
            }

            @Override
            public SolveReport solve(Flowsheet flowsheet, double dtSeconds)
            {
                return new SequentialSolver().solve(flowsheet, dtSeconds);
            }
        };
        ApiContractException invalidVersion = assertThrows(ApiContractException.class,
                () -> ChemicalApi.solvers().register(badVersion));
        assertEquals(ApiContractException.Code.INVALID_VERSION, invalidVersion.code());

        ApiContractException wrongOwner = assertThrows(ApiContractException.class,
                () -> ChemicalApi.solvers().register(
                        testSolver("examplepack:wrong_owner", "otherpack", false)));
        assertEquals(ApiContractException.Code.INVALID_OWNER, wrongOwner.code());

        assertEquals(addon, ChemicalApi.solvers().unregister(
                NamespacedId.parse("examplepack:demo_solver"), "examplepack"));
        assertEquals(1, ChemicalApi.solvers().size());
    }

    @Test
    void builtinDeviceModelsExposeFiveAndCreateDevices()
    {
        List<String> expected = List.of("chemical.mixer", "chemical.splitter",
                "chemical.pump", "chemical.tank", "chemical.compressor");
        assertEquals(expected, UnitOpApi.builtinModelIds());
        assertEquals(expected, ApiExtensions.builtinDeviceModelIds());
        assertEquals(expected, ApiExtensions.deviceModelIds(),
                "deviceModelIds() includes the built-in models");
        assertEquals(expected, ApiExtensions.report().loadedDeviceModels());
        assertEquals(0, ApiExtensions.report().loadedPropertyProviders());
        assertFalse(ApiExtensions.report().hasFailures());
        assertEquals(5, ApiExtensions.builtinDeviceModelProviders().size());
        assertEquals(5, ApiExtensions.deviceModelProviders().size());

        for (String modelId : expected)
        {
            assertTrue(ApiExtensions.deviceModel(modelId).isPresent(), modelId);
            assertTrue(ApiExtensions.builtinDeviceModel(modelId).isPresent(), modelId);
            assertEquals(modelId, ApiExtensions.deviceModel(modelId).orElseThrow().modelId());
        }

        FlowDevice mixer = ApiExtensions.deviceModel("chemical.mixer").orElseThrow()
                .create("mixer-1", Map.of("inlet_count", 3.0));
        assertEquals(List.of("in0", "in1", "in2", "out"),
                mixer.ports().stream().map(PortSpec::name).toList());
        assertEquals(5, ApiExtensions.deviceModel("chemical.splitter").orElseThrow()
                .create("splitter-1", Map.of("outlet_count", 4.0)).ports().size());
        assertEquals(2, ApiExtensions.deviceModel("chemical.pump").orElseThrow()
                .create("pump-1", Map.of()).ports().size());
        assertEquals(2, ApiExtensions.deviceModel("chemical.tank").orElseThrow()
                .create("tank-1", Map.of("capacity_mol", 10.0, "outlet_flow_mol_per_s", 1.0))
                .ports().size());
        assertEquals(3, ApiExtensions.deviceModel("chemical.compressor").orElseThrow()
                .create("compressor-1", Map.of()).ports().size());

        assertTrue(ApiExtensions.deviceModel("chemical.not_a_model").isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.deviceModel("chemical.mixer").orElseThrow()
                        .create("bad", Map.of("inlet_count", 0.0)));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.deviceModel("chemical.splitter").orElseThrow()
                        .create("bad", Map.of("outlet_count", 1.5)));

        assertFalse(ApiExtensions.registerDeviceModel(model("chemical.mixer")),
                "an add-on must not replace a built-in model");
        ExtensionReport report = ApiExtensions.report();
        assertTrue(report.failures().stream().anyMatch(failure ->
                        failure.extensionId().equals("chemical.mixer")
                                && failure.message().contains("reserved")),
                report::toString);
        assertEquals(expected, ApiExtensions.deviceModelIds());
    }

    @Test
    void apiExtensionsAcceptsAddonModelsProvidersAndIsolatesDuplicates()
    {
        assertEquals(5, ApiExtensions.deviceModelIds().size());
        assertTrue(ApiExtensions.propertyProviders().isEmpty());

        DeviceModelProvider provider = new NeoApiExample.DemoHeaterModel();
        assertTrue(ApiExtensions.registerDeviceModel(provider));
        assertEquals(6, ApiExtensions.deviceModelIds().size());
        assertTrue(ApiExtensions.deviceModelIds().contains(NeoApiExample.MODEL_ID));
        assertEquals(NeoApiExample.MODEL_ID, ApiExtensions.deviceModel(NeoApiExample.MODEL_ID)
                .orElseThrow().modelId());
        assertTrue(ApiExtensions.report().loadedDeviceModels().contains(NeoApiExample.MODEL_ID));
        assertFalse(ApiExtensions.report().hasFailures());

        assertFalse(ApiExtensions.registerDeviceModel(new NeoApiExample.DemoHeaterModel()),
                "a duplicate model id is rejected");
        assertTrue(ApiExtensions.report().hasFailures());
        assertTrue(ApiExtensions.report().failures().stream().anyMatch(failure ->
                failure.extensionId().equals(NeoApiExample.MODEL_ID)
                        && failure.message().contains("duplicate")),
                ApiExtensions.report()::toString);
        assertEquals(6, ApiExtensions.deviceModelIds().size());

        SpeciesApi.PropertyProvider properties = (species, property, temperatureK, pressurePa) ->
                species.value().equals("examplepack:demo_coolant")
                        && property.equals("examplepack.viscosity")
                        && temperatureK > 0.0 && pressurePa >= 0.0
                        ? OptionalDouble.of(0.0021)
                        : OptionalDouble.empty();
        ApiExtensions.registerPropertyProvider(properties);
        assertEquals(1, ApiExtensions.propertyProviders().size());
        assertEquals(OptionalDouble.of(0.0021), ApiExtensions.property(
                new SpeciesId("examplepack:demo_coolant"), "examplepack.viscosity",
                298.15, 101_325.0));
        assertTrue(ApiExtensions.property(new SpeciesId("water"), "examplepack.viscosity",
                298.15, 101_325.0).isEmpty());
        assertEquals(1, ApiExtensions.report().loadedPropertyProviders());
        assertEquals(7, ApiExtensions.report().loadedExtensions());

        ApiExtensions.reset();
        assertEquals(5, ApiExtensions.deviceModelIds().size());
        assertTrue(ApiExtensions.propertyProviders().isEmpty());
        assertFalse(ApiExtensions.report().hasFailures());
        assertTrue(ApiExtensions.deviceModel(NeoApiExample.MODEL_ID).isEmpty());
    }

    // --------------------------------------------------- simple stream/inv --

    @Test
    void simpleMaterialStreamImplementsTheContract()
    {
        SimpleMaterialStream stream = new SimpleMaterialStream();
        assertEquals(SimpleMaterialStream.DEFAULT_TEMPERATURE_K, stream.temperatureK(), 0.0);
        assertEquals(SimpleMaterialStream.DEFAULT_PRESSURE_PA, stream.pressurePa(), 0.0);
        assertEquals(Phase.LIQUID, stream.phase());
        assertEquals(0, stream.componentCount());
        assertEquals(0.0, stream.totalMolarFlow(), 0.0);

        stream.setMolarFlow(A, 2.0);
        stream.addMolarFlow(A, 1.0);
        stream.addMolarFlow(B, 0.5);
        assertEquals(3.0, stream.molarFlow(A), 0.0);
        assertEquals(0.5, stream.molarFlow(B), 0.0);
        assertEquals(3.5, stream.totalMolarFlow(), 0.0);
        assertEquals(2, stream.componentCount());
        assertEquals(List.of(A, B), List.copyOf(stream.components()));
        stream.setTemperatureK(350.0);
        stream.setPressurePa(200_000.0);
        stream.setPhase(Phase.GAS);

        SimpleMaterialStream copy = new SimpleMaterialStream(stream);
        assertEquals(3.0, copy.molarFlow(A), 0.0);
        assertEquals(3.5, copy.totalMolarFlow(), 0.0);
        assertEquals(350.0, copy.temperatureK(), 0.0);
        assertEquals(200_000.0, copy.pressurePa(), 0.0);
        assertEquals(Phase.GAS, copy.phase());
        copy.clear();
        assertEquals(0.0, copy.totalMolarFlow(), 0.0);
        assertEquals(3.0, stream.molarFlow(A), 0.0, "the copy is independent");

        MutableMaterialStream fromApi = StreamApi.newMaterialStream(List.of(A));
        fromApi.setMolarFlow(A, 1.25);
        MaterialStream copied = StreamApi.copyMaterialStream(fromApi);
        assertEquals(1.25, copied.molarFlow(A), 0.0);
        assertEquals(A, fromApi.speciesAt(0));

        assertThrows(IllegalArgumentException.class, () -> stream.setMolarFlow(A, -1.0));
        assertThrows(IllegalArgumentException.class, () -> stream.addMolarFlow(A, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> stream.setTemperatureK(0.0));
        assertThrows(IllegalArgumentException.class, () -> stream.setPressurePa(-1.0));
        assertThrows(NullPointerException.class, () -> stream.setPhase(null));
    }

    @Test
    void simpleInventoryImplementsTheContract()
    {
        SimpleInventory inventory = new SimpleInventory();
        assertEquals(SimpleInventory.DEFAULT_TEMPERATURE_K, inventory.temperatureK(), 0.0);
        assertEquals(SimpleInventory.DEFAULT_PRESSURE_PA, inventory.pressurePa(), 0.0);
        assertEquals(0.0, inventory.totalAmount(), 0.0);
        assertEquals(0, inventory.components().size());

        inventory.add(A, 2.5);
        inventory.add(A, 0.5);
        assertEquals(3.0, inventory.amount(A), 0.0);
        assertEquals(3.0, inventory.totalAmount(), 0.0);
        assertEquals(List.of(A), List.copyOf(inventory.components()));
        assertEquals(3.0, inventory.remove(A, 4.0), 0.0,
                "remove never goes below zero and returns the amount removed");
        assertEquals(0.0, inventory.totalAmount(), 0.0);
        inventory.setAmount(A, 1.25);
        inventory.setTemperatureK(310.0);
        inventory.setPressurePa(150_000.0);
        inventory.setPhase(Phase.LIQUID);

        SimpleInventory copy = new SimpleInventory(inventory);
        assertEquals(1.25, copy.amount(A), 0.0);
        assertEquals(310.0, copy.temperatureK(), 0.0);
        assertEquals(150_000.0, copy.pressurePa(), 0.0);
        assertEquals(Phase.LIQUID, copy.phase());
        copy.clear();
        assertEquals(0.0, copy.totalAmount(), 0.0);
        assertEquals(1.25, inventory.amount(A), 0.0, "the copy is independent");

        StreamApi.Inventory fromApi = StreamApi.newInventory();
        fromApi.add(B, 0.75);
        assertEquals(0.75, StreamApi.copyInventory(fromApi).amount(B), 0.0);

        assertThrows(IllegalArgumentException.class, () -> inventory.add(A, -1.0));
        assertThrows(IllegalArgumentException.class, () -> inventory.setAmount(A, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> inventory.remove(A, -1.0));
    }

    // ---------------------------------------------------------- flowsheets --

    @Test
    void flowsheetBuilderAssemblesValidatesAndSolves()
    {
        FlowDevice feed = source("feed");
        FlowDevice sink = sink("sink");
        FlowsheetBuilder builder = new FlowsheetBuilder()
                .addDevice(feed)
                .addDevice(sink)
                .connect("feed-sink", "feed", "out", "sink", "in");
        assertTrue(builder.validate().isEmpty(), builder.validate()::toString);
        assertEquals(2, builder.devices().size());
        assertEquals(1, builder.edges().size());
        assertEquals("feed-sink", builder.edges().get(0).edgeId());
        assertThrows(UnsupportedOperationException.class, () -> builder.devices().add(feed));

        Flowsheet sheet = builder.build();
        assertEquals(2, sheet.devices().size());
        assertEquals(1, sheet.edges().size());
        assertTrue(sheet.device("feed").isPresent());
        assertTrue(sheet.device("sink").isPresent());

        SolverSpi solver = ChemicalApi.solvers().defaultSolver().orElseThrow();
        SolveReport report = solver.solve(sheet, DT);
        assertEquals(SolveStatus.CONVERGED, report.status(), report.diagnostics()::toString);
        assertTrue(report.converged());
        SolveReport convenience = builder.solve(solver, DT);
        assertEquals(SolveStatus.CONVERGED, convenience.status());

        FlowDevice pump = ApiExtensions.builtinDeviceModel("chemical.pump").orElseThrow()
                .create("pump", Map.of("head_pa", 50_000.0));
        Flowsheet pumped = new FlowsheetBuilder()
                .addDevice(source("feed"))
                .addDevice(pump)
                .addDevice(sink("sink"))
                .connect("feed-pump", "feed", "out", "pump", "in")
                .connect("pump-sink", "pump", "out", "sink", "in")
                .build();
        assertEquals(3, pumped.devices().size());
        assertTrue(pumped.device("pump").isPresent());
        SolveReport pumpedReport = ChemicalApi.solvers().defaultSolver().orElseThrow()
                .solve(pumped, DT);
        assertEquals(SolveStatus.CONVERGED, pumpedReport.status(),
                pumpedReport.diagnostics()::toString);
    }

    @Test
    void flowsheetBuilderRejectsInvalidTopology()
    {
        FlowsheetBuilder unknownEdge = new FlowsheetBuilder()
                .addDevice(source("feed"))
                .connect("bad", "feed", "out", "missing", "in");
        List<Diagnostic> diagnostics = unknownEdge.validate();
        assertFalse(diagnostics.isEmpty());
        assertTrue(diagnostics.stream().anyMatch(diagnostic ->
                        diagnostic.message().contains("missing")
                                || diagnostic.code().contains("UNKNOWN")),
                diagnostics::toString);
        ApiContractException error = assertThrows(ApiContractException.class,
                unknownEdge::build);
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, error.code());
        assertTrue(error.getMessage().contains("topology"), error.getMessage());

        assertThrows(ApiContractException.class,
                () -> new FlowsheetBuilder().addDevice(null));
        assertThrows(ApiContractException.class,
                () -> new FlowsheetBuilder().connect((PortEdge) null));
        assertThrows(ApiContractException.class,
                () -> new FlowsheetBuilder().solve(null, DT));
        assertThrows(ApiContractException.class,
                () -> new FlowsheetBuilder().addDevice(source("feed"))
                        .connect("bad", "feed", "out", "missing", "in").build());

        FlowDevice feed = source("feed");
        FlowDevice sink = sink("sink");
        List<PortEdge> edges = List.of(new PortEdge("feed-sink", "feed", "out", "sink", "in"));
        assertTrue(FlowsheetApi.validateTopology(List.of(feed, sink), edges).isEmpty());
        Flowsheet sheet = FlowsheetApi.compile(List.of(feed, sink), edges);
        assertNotNull(sheet);
        assertEquals(2, sheet.devices().size());
        assertEquals(1, sheet.edges().size());
        assertThrows(IllegalArgumentException.class,
                () -> FlowsheetApi.compile(List.of(feed), edges));
        assertThrows(IllegalArgumentException.class, () -> FlowsheetApi.compile(null, edges));
        assertThrows(IllegalArgumentException.class,
                () -> FlowsheetApi.validateTopology(List.of(feed), null));
    }

    // ------------------------------------------------------------- example --

    @Test
    void exampleExtensionRegistersSubstanceDeviceSolverAndWaterExtension()
    {
        assertEquals(208, ChemicalApi.substances().size());
        assertEquals(0, ChemicalApi.devices().size());
        assertEquals(1, ChemicalApi.solvers().size());
        assertEquals(5, ApiExtensions.deviceModelIds().size());

        assertTrue(NeoApiExample.ensureRegistered(), "first call registers the example");
        assertFalse(NeoApiExample.ensureRegistered(), "second call is a no-op");

        SubstanceOwnership.Definition coolant = ChemicalApi.substances().require(
                NamespacedId.parse(NeoApiExample.SUBSTANCE_ID));
        assertEquals("examplepack", coolant.owner());
        assertEquals("C3H8O2", coolant.attribute("formula"));
        assertEquals("liquid", coolant.attribute("state"));
        assertEquals(209, ChemicalApi.substances().size());

        NamespacedId water = NamespacedId.parse(NeoApiExample.WATER_ID);
        SubstanceOwnership.Extension extension = ChemicalApi.substances()
                .extension(water, NeoApiExample.OWNER).orElseThrow();
        assertEquals(Map.of(NeoApiExample.WATER_EXTENSION_KEY,
                NeoApiExample.WATER_EXTENSION_VALUE), extension.attributes());
        assertEquals(NeoApiExample.WATER_EXTENSION_VALUE,
                ChemicalApi.substances().effectiveAttributes(water)
                        .get(NeoApiExample.WATER_EXTENSION_KEY));
        assertEquals("H2O", ChemicalApi.substances().effectiveAttributes(water).get("formula"));

        DeviceSpi device = ChemicalApi.devices().require(
                NamespacedId.parse(NeoApiExample.DEVICE_ID));
        assertEquals("examplepack", device.owner());
        assertEquals(NeoApiExample.MODEL_ID, device.modelId());
        assertEquals(List.of("in", "out"),
                device.ports().stream().map(PortSpec::name).toList());
        assertEquals(Set.of("heater", "tick"), device.capabilities());

        DeviceModelProvider model = ApiExtensions.deviceModel(NeoApiExample.MODEL_ID)
                .orElseThrow();
        assertEquals(NeoApiExample.MODEL_ID, model.modelId());
        assertEquals(6, ApiExtensions.deviceModelIds().size());
        assertEquals(6, ApiExtensions.report().loadedDeviceModels().size());

        SolverSpi solver = ChemicalApi.solvers().require(
                NamespacedId.parse(NeoApiExample.SOLVER_ID));
        assertEquals("examplepack", solver.owner());
        assertEquals("1.0.0", solver.version());
        assertFalse(solver.isDefault());
        assertTrue(solver.capabilities().contains(SolverSpi.CAPABILITY_SEQUENTIAL));
        assertEquals(2, ChemicalApi.solvers().size());
        assertEquals(SolverSpi.BUILTIN_SEQUENTIAL_ID,
                ChemicalApi.solvers().defaultSolver().orElseThrow().id());
    }

    @Test
    void exampleExtensionRunsItsBuilderLineThroughTheRegisteredSolver()
    {
        NeoApiExample.Demo demo = NeoApiExample.runDemo();
        assertTrue(demo.report().converged(), demo.report().diagnostics()::toString);
        assertEquals(SolveStatus.CONVERGED, demo.report().status());
        assertTrue(demo.solved());
        assertEquals(NeoApiExample.DEFAULT_TARGET_TEMPERATURE_K, demo.outletTemperatureK(), 1e-6);
        assertEquals(NeoApiExample.DEMO_FEED_MOL_PER_SECOND,
                demo.outletTotalMolarFlow(), 1e-9);
        assertEquals(NeoApiExample.DEMO_FEED_PRESSURE_PA + 100_000.0,
                demo.outletPressurePa(), 1e-6);
        assertTrue(demo.line().contains("solver=examplepack:demo_solver"), demo.line());
        assertTrue(demo.line().contains("status=CONVERGED"), demo.line());
        assertTrue(demo.line().contains("devices=4 edges=3"), demo.line());
        assertTrue(demo.line().contains("outlet_temperature_k=350.0000"), demo.line());
        assertTrue(demo.line().contains("outlet_total_mol_per_s=2.0000"), demo.line());

        FlowDevice heater = ApiExtensions.deviceModel(NeoApiExample.MODEL_ID).orElseThrow()
                .create("heater-360", Map.of(NeoApiExample.PARAM_TARGET_TEMPERATURE_K, 360.0));
        assertEquals("heater-360", heater.id());
        assertEquals(2, heater.ports().size());
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.deviceModel(NeoApiExample.MODEL_ID).orElseThrow()
                        .create("bad", Map.of(NeoApiExample.PARAM_TARGET_TEMPERATURE_K, -1.0)));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.deviceModel(NeoApiExample.MODEL_ID).orElseThrow()
                        .create(" ", Map.of()));

        FlowsheetBuilder builder = new FlowsheetBuilder()
                .addDevice(source("feed"))
                .addDevice(heater)
                .addDevice(sink("sink"))
                .connect("feed-heater", "feed", "out", "heater-360", "in")
                .connect("heater-sink", "heater-360", "out", "sink", "in");
        assertTrue(builder.validate().isEmpty(), builder.validate()::toString);
        SolveReport report = ChemicalApi.solvers()
                .require(NamespacedId.parse(NeoApiExample.SOLVER_ID))
                .solve(builder.build(), NeoApiExample.DEMO_DT_SECONDS);
        assertEquals(SolveStatus.CONVERGED, report.status(), report.diagnostics()::toString);
        assertEquals(3, builder.devices().size());
    }

    @Test
    void exampleStatusLinesReportVersionOwnershipAndRegistries()
    {
        List<String> lines = NeoApiExample.statusLines();
        assertEquals(5, lines.size(), lines::toString);
        assertEquals(lines, NeoApiExample.statusLines(), "status lines are stable and idempotent");
        assertEquals(209, ChemicalApi.substances().size(), "statusLines never re-registers");
        assertEquals(1, ChemicalApi.devices().size());
        assertEquals(2, ChemicalApi.solvers().size());

        assertTrue(lines.get(0).contains("api version=1.1.0"), lines.get(0));
        assertTrue(lines.get(0).contains("required=1.1.0"), lines.get(0));
        assertTrue(lines.get(0).contains("compatible=true"), lines.get(0));
        assertTrue(lines.get(0).contains("owner=chemical"), lines.get(0));
        assertTrue(lines.get(0).contains("versionString=1.1.0"), lines.get(0));

        assertTrue(lines.get(1).contains("ownership chemical=208 examplepack=1"), lines.get(1));
        assertTrue(lines.get(1).contains("extensions=1"), lines.get(1));
        assertTrue(lines.get(1).contains("reserved=chemical:*"), lines.get(1));
        assertTrue(lines.get(1).contains("extend"), lines.get(1));

        assertTrue(lines.get(2).contains("substances=209"), lines.get(2));
        assertTrue(lines.get(2).contains("devices=1"), lines.get(2));
        assertTrue(lines.get(2).contains("solvers=2"), lines.get(2));
        assertTrue(lines.get(2).contains("deviceModels=6"), lines.get(2));
        assertTrue(lines.get(2).contains("builtinModels=5"), lines.get(2));
        assertTrue(lines.get(2).contains("propertyProviders=0"), lines.get(2));
        assertTrue(lines.get(2).contains("loadedExtensions=6"), lines.get(2));
        assertTrue(lines.get(2).contains("failures=0"), lines.get(2));

        assertTrue(lines.get(3).contains("substance=examplepack:demo_coolant"), lines.get(3));
        assertTrue(lines.get(3).contains("device=examplepack:demo_heater"), lines.get(3));
        assertTrue(lines.get(3).contains("model=examplepack.demo_heater"), lines.get(3));
        assertTrue(lines.get(3).contains("solver=examplepack:demo_solver"), lines.get(3));
        assertTrue(lines.get(3).contains("extends=chemical:water(examplepack_grade=reagent)"),
                lines.get(3));

        assertTrue(lines.get(4).contains("solver=examplepack:demo_solver"), lines.get(4));
        assertTrue(lines.get(4).contains("converged=true"), lines.get(4));
        assertTrue(lines.get(4).contains("outlet_temperature_k=350.0000"), lines.get(4));
        assertTrue(lines.get(4).contains("outlet_total_mol_per_s=2.0000"), lines.get(4));

        String startup = NeoApiExample.startupLine();
        assertTrue(startup.startsWith("Chemical API 1.1.0 example extension examplepack:"), startup);
        assertTrue(startup.contains("substances=209"), startup);
        assertTrue(startup.contains("devices=1"), startup);
        assertTrue(startup.contains("solvers=2"), startup);
        assertTrue(startup.contains("deviceModels=6"), startup);
        assertTrue(startup.contains("converged=true"), startup);
    }

    @Test
    void schemaVersionAndExtensionReportExposeTheirContracts()
    {
        assertEquals(new SchemaVersion.Version(SchemaVersion.Kind.API, 1, 1, 0),
                SchemaVersion.api());
        assertEquals(SchemaVersion.Kind.CONTENT_PACK, SchemaVersion.contentPackCurrent().kind());
        assertEquals(1, SchemaVersion.CONTENT_PACK_MIN);
        assertEquals(3, SchemaVersion.CONTENT_PACK_MAX);
        assertEquals(SchemaVersion.CONTENT_PACK_MAX,
                SchemaVersion.contentPackCurrent().minor() + 1);
        assertTrue(SchemaVersion.isKnownContentPackSchema(1));
        assertTrue(SchemaVersion.isKnownContentPackSchema(3));
        assertFalse(SchemaVersion.isKnownContentPackSchema(0));
        assertFalse(SchemaVersion.isKnownContentPackSchema(4));
        assertEquals(new SchemaVersion.Version(SchemaVersion.Kind.CONTENT_PACK, 1, 2, 0),
                SchemaVersion.contentPack(3));
        assertTrue(SchemaVersion.contentPackCurrent()
                .isCompatibleWith(SchemaVersion.contentPack(1)));
        assertFalse(SchemaVersion.contentPack(1)
                .isCompatibleWith(SchemaVersion.contentPackCurrent()));
        SchemaVersion.Migration migration = SchemaVersion.migrationPlan(1);
        assertTrue(migration.changesVersion());
        assertFalse(migration.steps().isEmpty());
        assertFalse(SchemaVersion.migrationPlan(3).changesVersion());
        assertTrue(SchemaVersion.migrationPlan(3).steps().isEmpty());
        assertEquals(ApiContractException.Code.UNSUPPORTED_SCHEMA,
                assertThrows(ApiContractException.class,
                        () -> SchemaVersion.contentPack(4)).code());

        ExtensionReport empty = ExtensionReport.empty();
        assertEquals(0, empty.loadedExtensions());
        assertEquals(0, empty.loadedPropertyProviders());
        assertFalse(empty.hasFailures());
        assertEquals(32, ExtensionReport.MAX_FAILURES);
        ExtensionReport report = new ExtensionReport(List.of("examplepack.demo_heater"), 1,
                List.of(new ExtensionReport.Failure("device-model",
                        "examplepack.demo_heater", "duplicate")), false);
        assertEquals(2, report.loadedExtensions());
        assertTrue(report.hasFailures());
        assertTrue(report.failures().get(0).message().contains("duplicate"));
        assertThrows(IllegalArgumentException.class,
                () -> new ExtensionReport(List.of(), -1, List.of(), false));
    }
}
