package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.impl.CompiledFlowsheet;
import com.chemical.core.flowsheet.impl.PortGraphBuilder;
import com.chemical.core.flowsheet.impl.SequentialSolver;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;

import java.util.Map;
import java.util.OptionalDouble;

/**
 * Minimal, runnable example of the public extension API, kept under the test
 * source tree so it is compiled and exercised by CI. It demonstrates the whole
 * chain that {@code com.chemical.api.package-info} describes in prose:
 * implement a {@link DeviceModelProvider}, register it, obtain a
 * provider-created {@link FlowDevice}, solve a small flowsheet with the
 * production sequential solver, and query a property provider through
 * {@link ApiExtensions#property}.
 *
 * <p>The example starts with {@link ApiExtensions#reset()} so it produces the
 * same result regardless of which ServiceLoader extensions the classpath
 * contributed. Real add-ons normally keep the classpath registrations and only
 * call {@link ApiExtensions#registerDeviceModel(DeviceModelProvider)} for
 * models they create programmatically.</p>
 */
public final class ApiUsageExample
{
    private ApiUsageExample()
    {
    }

    /**
     * Runs the example end to end.
     *
     * @return total molar flow at the heater outlet, mol/s
     */
    public static double run()
    {
        // 1. Implement + register the device model (see ConstantHeaterModel).
        ApiExtensions.reset();
        if (!ApiExtensions.registerDeviceModel(new ConstantHeaterModel()))
            throw new IllegalStateException("device model was not registered");

        DeviceModelProvider model = ApiExtensions.deviceModel(ConstantHeaterModel.MODEL_ID)
                .orElseThrow(() -> new IllegalStateException("model not found after registration"));
        FlowDevice heater = model.create("heater",
                Map.of(ConstantHeaterModel.PARAM_TARGET_TEMPERATURE, 350.0));

        // 2. Register + query a property provider.
        ApiExtensions.registerPropertyProvider(new TestPropertyProvider());
        OptionalDouble heatCapacity = ApiExtensions.property(
                new SpeciesId(TestPropertyProvider.SPECIES_ID),
                TestPropertyProvider.PROPERTY, 298.15, 101_325.0);
        if (heatCapacity.isEmpty())
            throw new IllegalStateException("property provider was not consulted");

        // 3. The provider-created device participates in a normal flowsheet.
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
        if (!report.converged())
            throw new IllegalStateException("solve failed: " + report);

        MaterialStream outlet = solver.streamTable(flowsheet)
                .stream("heater-sink")
                .orElseThrow(() -> new IllegalStateException("missing outlet stream"));
        if (outlet.temperatureK() != 350.0)
            throw new IllegalStateException(
                    "provider device did not run: outlet temperature " + outlet.temperatureK());
        return outlet.totalMolarFlow();
    }

    public static void main(String[] args)
    {
        System.out.println("heater outlet total flow = " + run() + " mol/s");
    }
}
