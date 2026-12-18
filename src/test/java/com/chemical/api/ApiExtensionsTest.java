package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.flowsheet.impl.CompiledFlowsheet;
import com.chemical.core.flowsheet.impl.PortGraphBuilder;
import com.chemical.core.flowsheet.impl.SequentialSolver;
import com.chemical.core.species.SpeciesApi.PropertyProvider;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end tests of the public extension registry. They use the real test
 * extensions declared in
 * {@code src/test/resources/META-INF/services/com.chemical.api.DeviceModelProvider}
 * and
 * {@code src/test/resources/META-INF/services/com.chemical.core.species.SpeciesApi$PropertyProvider},
 * and the production {@link SequentialSolver}, so ServiceLoader discovery,
 * provider-created devices and failure isolation are all exercised for real.
 */
class ApiExtensionsTest
{
    @BeforeEach
    void reloadExtensions()
    {
        ApiExtensions.reload();
    }

    @AfterEach
    void clearExtensions()
    {
        ApiExtensions.reset();
    }

    @Test
    void serviceLoaderDiscoversDeviceModelAndPropertyProvider()
    {
        ExtensionReport report = ApiExtensions.report();
        List<String> expectedModels = new java.util.ArrayList<>(ApiExtensions.builtinDeviceModelIds());
        expectedModels.add(ConstantHeaterModel.MODEL_ID);
        assertEquals(expectedModels, report.loadedDeviceModels(), report::toString);
        assertEquals(1, report.loadedPropertyProviders(), report::toString);
        assertFalse(report.truncated(), report::toString);
        assertEquals(ApiExtensions.builtinDeviceModelIds().size() + 2,
                report.loadedExtensions(), report::toString);

        DeviceModelProvider discovered = ApiExtensions.deviceModel(ConstantHeaterModel.MODEL_ID)
                .orElseThrow(() -> new AssertionError("device model was not discovered"));
        assertTrue(discovered instanceof ConstantHeaterModel);

        assertTrue(ApiExtensions.deviceModel(" " + ConstantHeaterModel.MODEL_ID.toUpperCase() + " ").isPresent(),
                "lookup should trim and lower-case the model id");

        boolean propertyProviderDiscovered = ApiExtensions.propertyProviders().stream()
                .anyMatch(provider -> provider instanceof TestPropertyProvider);
        assertTrue(propertyProviderDiscovered,
                "property provider from META-INF/services was not discovered: "
                        + ApiExtensions.propertyProviders());
    }

    @Test
    void propertyQueryUsesDiscoveredProvider()
    {
        OptionalDouble value = ApiExtensions.property(
                new SpeciesId(TestPropertyProvider.SPECIES_ID), TestPropertyProvider.PROPERTY,
                298.15, 101_325.0);
        assertTrue(value.isPresent(), "discovered property provider was not queried");
        assertEquals(TestPropertyProvider.VALUE, value.getAsDouble(), 1.0e-12);

        assertTrue(ApiExtensions.property(new SpeciesId("test.unknown"),
                TestPropertyProvider.PROPERTY, 298.15, 101_325.0).isEmpty(),
                "unknown species must stay absent");
        assertTrue(ApiExtensions.property(new SpeciesId(TestPropertyProvider.SPECIES_ID),
                TestPropertyProvider.PROPERTY, TestPropertyProvider.MAX_TEMPERATURE_K + 50.0, 101_325.0).isEmpty(),
                "outside the declared validity range the value must be absent");
        assertTrue(ApiExtensions.report().failures().isEmpty(),
                "a well-behaved provider must not create failures");
    }

    @Test
    void customDeviceModelEvaluatesInsideSequentialSolver()
    {
        DeviceModelProvider provider = ApiExtensions.deviceModel(ConstantHeaterModel.MODEL_ID)
                .orElseThrow();
        FlowDevice heater = provider.create("heater",
                Map.of(ConstantHeaterModel.PARAM_TARGET_TEMPERATURE, 355.0));

        CompiledFlowsheet flowsheet = new PortGraphBuilder()
                .addDevice(ApiTestFixtures.feed("feed"))
                .addDevice(heater)
                .addDevice(ApiTestFixtures.sink("sink"))
                .connect("feed-heater", "feed", "out", "heater", "in")
                .connect("heater-sink", "heater", "out", "sink", "in")
                .build()
                .requireFlowsheet();

        SequentialSolver solver = new SequentialSolver();
        SolveReport report = solver.solve(flowsheet, ApiTestFixtures.DT);
        assertEquals(SolveStatus.CONVERGED, report.status(), report::toString);

        MaterialStream outlet = solver.streamTable(flowsheet).stream("heater-sink")
                .orElseThrow(() -> new AssertionError("missing outlet stream"));
        assertEquals(ApiTestFixtures.FEED_A, outlet.molarFlow(ApiTestFixtures.A), 1.0e-12);
        assertEquals(ApiTestFixtures.FEED_B, outlet.molarFlow(ApiTestFixtures.B), 1.0e-12);
        assertEquals(ApiTestFixtures.FEED_A + ApiTestFixtures.FEED_B, outlet.totalMolarFlow(), 1.0e-12);
        assertEquals(355.0, outlet.temperatureK(), 1.0e-9,
                "the provider-created device did not write its outlet stream");
        assertEquals(ApiTestFixtures.FEED_PRESSURE_PA, outlet.pressurePa(), 0.0);
    }

    @Test
    void manualRegistrationWinsAndDuplicateIsReported()
    {
        ApiExtensions.reset();
        assertEquals(ApiExtensions.builtinDeviceModelIds(), ApiExtensions.deviceModelIds());
        assertTrue(ApiExtensions.deviceModel(ConstantHeaterModel.MODEL_ID).isEmpty());

        DeviceModelProvider first = new ConstantHeaterModel();
        assertTrue(ApiExtensions.registerDeviceModel(first));
        assertSame(first, ApiExtensions.deviceModel(ConstantHeaterModel.MODEL_ID).orElseThrow());

        assertFalse(ApiExtensions.registerDeviceModel(new ConstantHeaterModel()),
                "a duplicate model id must not replace the first registration");
        assertSame(first, ApiExtensions.deviceModel(ConstantHeaterModel.MODEL_ID).orElseThrow());
        assertTrue(ApiExtensions.report().failures().stream()
                        .anyMatch(failure -> failure.extensionId().equals(ConstantHeaterModel.MODEL_ID)
                                && failure.message().contains("duplicate")),
                ApiExtensions.report()::toString);
    }

    @Test
    void blankAndInvalidIdsAreRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> ApiExtensions.registerDeviceModel(null));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.registerDeviceModel(providerWithId("   ")));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.registerDeviceModel(providerWithId("Bad Id!")));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.registerDeviceModel(providerWithId("a".repeat(65))));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.registerDeviceModel(brokenIdProvider()));

        assertThrows(IllegalArgumentException.class, () -> ApiExtensions.deviceModel(null));
        assertThrows(IllegalArgumentException.class, () -> ApiExtensions.deviceModel(""));
        assertThrows(IllegalArgumentException.class, () -> ApiExtensions.deviceModel("bad id!"));

        assertThrows(IllegalArgumentException.class, () -> ApiExtensions.registerPropertyProvider(null));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.property(null, "heat_capacity", 298.15, 101_325.0));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.property(ApiTestFixtures.A, "  ", 298.15, 101_325.0));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.property(ApiTestFixtures.A, "x", Double.NaN, 101_325.0));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.property(ApiTestFixtures.A, "x", 298.15, -1.0));
    }

    @Test
    void throwingPropertyProvidersAreIsolatedAndTheReportIsBounded()
    {
        ApiExtensions.reset();
        for (int i = 0; i < ExtensionReport.MAX_FAILURES + 8; i++)
        {
            // PropertyProvider is a functional interface: one lambda per bad provider.
            ApiExtensions.registerPropertyProvider((species, property, temperatureK, pressurePa) ->
            {
                throw new IllegalStateException("property provider failure");
            });
        }
        ApiExtensions.registerPropertyProvider(
                (species, property, temperatureK, pressurePa) -> OptionalDouble.of(42.0));

        OptionalDouble value = ApiExtensions.property(new SpeciesId("test.isolated"),
                "test.isolated_property", 298.15, 101_325.0);
        assertEquals(42.0, value.orElseThrow(), 0.0,
                "a throwing provider must not stop later providers");

        ExtensionReport report = ApiExtensions.report();
        assertEquals(ExtensionReport.MAX_FAILURES, report.failures().size(),
                "failure list must be bounded: " + report);
        assertTrue(report.truncated(), "truncation flag must be set: " + report);
        assertTrue(report.hasFailures());
        assertTrue(report.failures().stream()
                        .allMatch(failure -> failure.message().contains("threw")),
                report::toString);
    }

    @Test
    void nonFinitePropertyValuesAreSkippedAndReported()
    {
        ApiExtensions.reset();
        ApiExtensions.registerPropertyProvider(
                (species, property, temperatureK, pressurePa) -> OptionalDouble.of(Double.NaN));
        ApiExtensions.registerPropertyProvider(
                (species, property, temperatureK, pressurePa) -> OptionalDouble.of(Double.POSITIVE_INFINITY));
        ApiExtensions.registerPropertyProvider(
                (species, property, temperatureK, pressurePa) -> OptionalDouble.of(7.5));

        OptionalDouble value = ApiExtensions.property(new SpeciesId("test.value"),
                "test.value_property", 298.15, 101_325.0);
        assertEquals(7.5, value.orElseThrow(), 0.0);

        ExtensionReport report = ApiExtensions.report();
        assertEquals(2, report.failures().size(), report::toString);
        assertTrue(report.failures().stream()
                        .allMatch(failure -> failure.message().contains("non-finite")),
                report::toString);
    }

    @Test
    void reloadAndResetAreIdempotent()
    {
        ExtensionReport first = ApiExtensions.reload();
        ExtensionReport second = ApiExtensions.reload();
        assertEquals(first.loadedDeviceModels(), second.loadedDeviceModels());
        assertEquals(first.loadedPropertyProviders(), second.loadedPropertyProviders());
        assertEquals(first.failures(), second.failures());
        assertEquals(ApiExtensions.deviceModelIds(), first.loadedDeviceModels());

        ApiExtensions.reset();
        assertEquals(ApiExtensions.builtinDeviceModelIds(), ApiExtensions.deviceModelIds());
        assertTrue(ApiExtensions.deviceModel(ConstantHeaterModel.MODEL_ID).isEmpty());
        assertTrue(ApiExtensions.propertyProviders().isEmpty());
        assertFalse(ApiExtensions.report().hasFailures());
        assertEquals(0, ApiExtensions.report().loadedPropertyProviders());

        ApiExtensions.reset();
        assertEquals(ApiExtensions.builtinDeviceModelIds(), ApiExtensions.deviceModelIds(),
                "reset must stay idempotent and keep the built-in models");

        ApiExtensions.reload();
        assertTrue(ApiExtensions.deviceModel(ConstantHeaterModel.MODEL_ID).isPresent(),
                "reload after reset must rediscover classpath extensions");
        assertEquals(1, ApiExtensions.report().loadedPropertyProviders());
    }

    @Test
    void minimalExampleRunsEndToEnd()
    {
        double outletFlow = ApiUsageExample.run();
        assertEquals(ApiTestFixtures.FEED_A + ApiTestFixtures.FEED_B, outletFlow, 1.0e-12);
    }

    // ---------------------------------------------------------------- stubs --

    private static DeviceModelProvider providerWithId(String modelId)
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
                throw new UnsupportedOperationException("stub provider");
            }
        };
    }

    private static DeviceModelProvider brokenIdProvider()
    {
        return new DeviceModelProvider()
        {
            @Override
            public String modelId()
            {
                throw new IllegalStateException("modelId exploded");
            }

            @Override
            public FlowDevice create(String deviceId, Map<String, Double> parameters)
            {
                throw new UnsupportedOperationException("stub provider");
            }
        };
    }
}
