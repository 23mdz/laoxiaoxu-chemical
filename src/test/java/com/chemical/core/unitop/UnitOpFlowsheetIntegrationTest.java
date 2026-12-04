package com.chemical.core.unitop;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.impl.CompiledFlowsheet;
import com.chemical.core.flowsheet.impl.PortGraphBuilder;
import com.chemical.core.flowsheet.impl.SequentialSolver;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.HeaterDevice;
import com.chemical.core.unitop.impl.MixerDevice;
import com.chemical.core.unitop.impl.PumpDevice;
import com.chemical.core.unitop.impl.SplitterDevice;
import com.chemical.core.unitop.impl.TankDevice;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.chemical.core.unitop.UnitOpTestFixtures.ATM_PA;
import static com.chemical.core.unitop.UnitOpTestFixtures.ETHANOL;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER;
import static com.chemical.core.unitop.UnitOpTestFixtures.enthalpyService;
import static com.chemical.core.unitop.UnitOpTestFixtures.flows;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertRelative;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end test that the concrete unit operations satisfy the frozen
 * {@code FlowDevice} contract and can be driven by the existing
 * {@link SequentialSolver} through the normal device contexts.
 */
class UnitOpFlowsheetIntegrationTest
{
    @Test
    void deviceChainConservesMaterialThroughTheSequentialSolver()
    {
        SourceDevice waterSource = new SourceDevice("water_source", 320.0,
                UnitOpTestFixtures.stream(Phase.LIQUID, 320.0, ATM_PA, flows(WATER, 1.0)));
        SourceDevice ethanolSource = new SourceDevice("ethanol_source", 340.0,
                UnitOpTestFixtures.stream(Phase.LIQUID, 340.0, ATM_PA, flows(ETHANOL, 1.0)));
        MixerDevice mixer = new MixerDevice("mixer", 2);
        HeaterDevice heater = new HeaterDevice("heater", enthalpyService(), 500.0);
        PumpDevice pump = new PumpDevice("pump", 20_000.0);
        SplitterDevice splitter = new SplitterDevice("splitter", 0.4, 0.6);
        TankDevice firstTank = new TankDevice("tank_a", 100.0);
        TankDevice secondTank = new TankDevice("tank_b", 100.0);

        PortGraphBuilder builder = new PortGraphBuilder();
        builder.addDevice(waterSource).addDevice(ethanolSource)
                .addDevice(mixer).addDevice(heater).addDevice(pump)
                .addDevice(splitter).addDevice(firstTank).addDevice(secondTank);
        builder.connect("water_feed", "water_source", "out", "mixer", "in0")
                .connect("ethanol_feed", "ethanol_source", "out", "mixer", "in1")
                .connect("mix_out", "mixer", "out", "heater", "in")
                .connect("heater_out", "heater", "out", "pump", "in")
                .connect("pump_out", "pump", "out", "splitter", "in")
                .connect("split_0", "splitter", "out0", "tank_a", "in")
                .connect("split_1", "splitter", "out1", "tank_b", "in");
        PortGraphBuilder.BuildResult buildResult = builder.build();
        assertTrue(buildResult.valid(), "topology must be valid: " + buildResult.diagnostics());
        CompiledFlowsheet flowsheet = buildResult.requireFlowsheet();

        SequentialSolver solver = new SequentialSolver();
        double totalSeconds = 0.0;
        for (int step = 0; step < 5; step++)
        {
            SolveReport report = solver.solve(flowsheet, 1.0);
            assertTrue(report.converged(), "solve failed: " + report);
            totalSeconds += 1.0;
        }

        // 2 mol/s through the chain for 5 s = 10 mol, split 40/60 into the tanks.
        Inventory first = solver.inventory(flowsheet, "tank_a").orElseThrow();
        Inventory second = solver.inventory(flowsheet, "tank_b").orElseThrow();
        assertEquals(4.0, first.totalAmount(), 1.0e-9, "40% branch holdup");
        assertEquals(6.0, second.totalAmount(), 1.0e-9, "60% branch holdup");
        assertEquals(10.0, first.totalAmount() + second.totalAmount(), 1.0e-9,
                "total mass balance over the whole chain");
        assertRelative(2.0, first.amount(WATER), 1.0e-9, "tank_a water");
        assertRelative(2.0, first.amount(ETHANOL), 1.0e-9, "tank_a ethanol");
        assertRelative(3.0, second.amount(WATER), 1.0e-9, "tank_b water");
        assertRelative(3.0, second.amount(ETHANOL), 1.0e-9, "tank_b ethanol");

        assertNotNull(solver.lastStreamTable().stream("pump_out").orElse(null),
                "the solver exposes every solved edge stream");
        double pumpOutletPressure = solver.lastStreamTable().stream("pump_out").orElseThrow().pressurePa();
        assertEquals(ATM_PA + 20_000.0, pumpOutletPressure, 1.0e-6, "pump head is visible on the solved stream");
        double heaterOutletTemperature = solver.lastStreamTable().stream("heater_out").orElseThrow().temperatureK();
        assertTrue(heaterOutletTemperature > 330.0 && heaterOutletTemperature < 340.0,
                "heater outlet temperature stays in the physically expected band: " + heaterOutletTemperature);
    }

    /** Minimal pure-Java source device used to feed the chain. */
    private static final class SourceDevice implements FlowDevice
    {
        private final String id;
        private final ArrayMaterialStream material;

        SourceDevice(String id, double unusedTemperatureK, ArrayMaterialStream material)
        {
            this.id = id;
            this.material = material;
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public List<PortSpec> ports()
        {
            return List.of(new PortSpec("out", PortType.LIQUID, PortDirection.OUT, 0.0, false));
        }

        @Override
        public void evaluate(DeviceContext context) throws DeviceException
        {
            MutableMaterialStream out = context.outputStreams().get("out");
            if (out == null) return;
            out.clear();
            for (SpeciesId species : material.components())
                out.setMolarFlow(species, material.molarFlow(species));
            out.setTemperatureK(material.temperatureK());
            out.setPressurePa(material.pressurePa());
            out.setPhase(material.phase());
        }
    }
}
