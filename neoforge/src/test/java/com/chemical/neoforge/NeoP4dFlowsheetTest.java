package com.chemical.neoforge;

import com.chemical.ChemConstants;
import com.chemical.core.flowsheet.FlowsheetApi;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.flowsheet.impl.SequentialSolver;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.ThermoProperties;
import com.chemical.core.unitop.UnitOpApi;
import com.chemical.core.unitop.impl.HeaterDevice;
import com.chemical.core.unitop.impl.PumpDevice;
import com.chemical.core.unitop.impl.TankDevice;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P4d: the ported pure-Java flowsheet/unit-operation subset and the
 * tank -> pump -> heater -> reactor sink line. Files copied from 1.20.1 are
 * checked byte-for-byte against the root sources; the remaining tests stay
 * Minecraft-free like the earlier P4 test classes.
 */
class NeoP4dFlowsheetTest
{
    private static final SpeciesId WATER = NeoFlowsheetLine.WATER;
    private static final SpeciesId ETHANOL = new SpeciesId("ethanol");
    private static final double DT = ChemConstants.TICK_SECONDS;
    private static NeoThermo thermo;

    private static synchronized NeoThermo thermo()
    {
        if (thermo == null)
        {
            Map<String, Double> molarMasses = new LinkedHashMap<>();
            for (var substance : NeoTestData.substances().values())
                molarMasses.put(substance.id(), substance.molarMass());
            thermo = NeoThermo.load(ThermoProperties.loadBundled(),
                    json("/data/chemical/azeotropes/water.json"),
                    json("/data/chemical/thermo/builtin.json"),
                    molarMasses);
        }
        return thermo;
    }

    private static JsonObject json(String path)
    {
        InputStream stream = NeoP4dFlowsheetTest.class.getResourceAsStream(path);
        assertNotNull(stream, "resource " + path);
        return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static String read(Path path)
    {
        try
        {
            return Files.readString(path, StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + path.toAbsolutePath(), e);
        }
    }

    private static Inventory tank(double waterMoles)
    {
        Inventory inventory = StreamApi.newInventory();
        if (waterMoles > 0.0) inventory.setAmount(WATER, waterMoles);
        return inventory;
    }

    private static NeoFlowsheetLine line(ReactorFeedCapture capture, boolean withThermo)
    {
        return new NeoFlowsheetLine(NeoFlowsheetLine.waterFeed(capture::addWater), withThermo
                ? thermo().enthalpyService() : null, NeoFlowsheetLine.TANK_CAPACITY_MOLES);
    }

    private static final class ReactorFeedCapture
    {
        private double waterMoles;
        private double lastTemperatureK = Double.NaN;

        void addWater(double moles)
        {
            waterMoles += moles;
        }

        double waterMoles()
        {
            return waterMoles;
        }

        double lastTemperatureK()
        {
            return lastTemperatureK;
        }
    }

    // ------------------------------------------------------- copied sources ----

    @Test
    void portedFlowsheetAndUnitOpSourcesMatchRootByteForByte()
    {
        List<String> files = List.of(
                "core/flowsheet/FlowsheetApi.java",
                "core/flowsheet/impl/CompiledFlowsheet.java",
                "core/flowsheet/impl/DeviceContextFactory.java",
                "core/flowsheet/impl/DirtyState.java",
                "core/flowsheet/impl/PortGraphBuilder.java",
                "core/flowsheet/impl/RecycleSolver.java",
                "core/flowsheet/impl/SequentialSolver.java",
                "core/unitop/UnitOpApi.java",
                "core/unitop/impl/AbstractFlowDevice.java",
                "core/unitop/impl/CompressorDevice.java",
                "core/unitop/impl/EnthalpyTemperatureSolver.java",
                "core/unitop/impl/HeaterDevice.java",
                "core/unitop/impl/MixerDevice.java",
                "core/unitop/impl/PumpDevice.java",
                "core/unitop/impl/SplitterDevice.java",
                "core/unitop/impl/TankDevice.java",
                "core/unitop/impl/UnitOpDiagnostics.java",
                "core/unitop/impl/UnitOpException.java");
        for (String relative : files)
        {
            Path root = Path.of("..", "src", "main", "java", "com", "chemical", relative);
            Path neo = Path.of("src", "main", "java", "com", "chemical", relative);
            assertEquals(read(root), read(neo), relative);
        }
    }

    // ------------------------------------------------------ unit-op registry ----

    @Test
    void unitOpRegistryExposesFiveBuiltins()
    {
        assertEquals(List.of("chemical.mixer", "chemical.splitter", "chemical.pump",
                "chemical.tank", "chemical.compressor"), UnitOpApi.builtinModelIds());
        for (String id : UnitOpApi.builtinModelIds())
            assertTrue(UnitOpApi.isBuiltinModelId(id));
        assertTrue(UnitOpApi.createDevice("chemical.pump", "p", Map.of()) instanceof PumpDevice);
        assertTrue(UnitOpApi.createDevice("chemical.tank", "t", Map.of()) instanceof TankDevice);
        assertEquals(1, UnitOpApi.createDevice("chemical.mixer", "m",
                Map.of(UnitOpApi.PARAM_MIXER_INLET_COUNT, 1.0)).ports().stream()
                .filter(port -> port.direction() == FlowsheetApi.PortDirection.IN).count());
    }

    @Test
    void unitOpRegistryRejectsUnknownModelAndInvalidParameters()
    {
        assertThrows(IllegalArgumentException.class,
                () -> UnitOpApi.createDevice("chemical.unknown", "x", Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> UnitOpApi.createDevice("chemical.pump", "p", Map.of("head_pa", -1.0)));
        assertThrows(IllegalArgumentException.class,
                () -> UnitOpApi.createDevice("chemical.tank", "t", Map.of("capacity_mol", 0.0)));
        assertThrows(IllegalArgumentException.class,
                () -> new PumpDevice("p", Double.NaN));
    }

    // ---------------------------------------------------------- topology ----

    @Test
    void compileRejectsDuplicateDeviceIds()
    {
        PumpDevice first = new PumpDevice("dup", 100_000.0);
        PumpDevice second = new PumpDevice("dup", 100_000.0);
        assertThrows(IllegalArgumentException.class,
                () -> FlowsheetApi.compile(List.of(first, second), List.of()));
    }

    @Test
    void validateTopologyReportsUnknownPortAndCompileFails()
    {
        TankDevice tank = new TankDevice("tank", 1000.0);
        PumpDevice pump = new PumpDevice("pump", 100_000.0);
        List<PortEdge> edges = List.of(
                new PortEdge("bad", "tank", "out", "pump", "missing"));
        List<Diagnostic> diagnostics = FlowsheetApi.validateTopology(List.of(tank, pump), edges);
        assertFalse(diagnostics.isEmpty());
        assertTrue(diagnostics.stream().anyMatch(d -> d.deviceId() != null
                && d.deviceId().equals("pump")), diagnostics.toString());
        assertThrows(IllegalArgumentException.class,
                () -> FlowsheetApi.compile(List.of(tank, pump), edges));
    }

    @Test
    void lineTopologyHasTankPumpHeaterReactor()
    {
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine withHeater = line(capture, true);
        Flowsheet sheet = withHeater.flowsheet();
        assertEquals(4, sheet.devices().size());
        assertEquals(3, sheet.edges().size());
        assertEquals(NeoFlowsheetLine.HEATER_ID, sheet.device(NeoFlowsheetLine.HEATER_ID).orElseThrow().id());
        assertEquals(NeoFlowsheetLine.REACTOR_ID,
                sheet.device(NeoFlowsheetLine.REACTOR_ID).orElseThrow().id());
        assertTrue(withHeater.heaterEnabled());
        assertTrue(FlowsheetApi.validateTopology(sheet.devices(), sheet.edges()).isEmpty());

        NeoFlowsheetLine noHeater = line(new ReactorFeedCapture(), false);
        assertEquals(3, noHeater.flowsheet().devices().size());
        assertEquals(2, noHeater.flowsheet().edges().size());
        assertFalse(noHeater.heaterEnabled());
        assertTrue(FlowsheetApi.validateTopology(noHeater.flowsheet().devices(),
                noHeater.flowsheet().edges()).isEmpty());
    }

    // ---------------------------------------------------------- pumping ----

    @Test
    void pumpUnitConservesMolesAndRaisesPressure()
    {
        TankDevice tank = new TankDevice("tank", 1000.0, 0.0);
        PumpDevice pump = new PumpDevice("pump", 100_000.0);
        TankDevice sink = new TankDevice("sink", 1000.0, 0.0);
        List<PortEdge> edges = List.of(
                new PortEdge("tank-pump", "tank", "out", "pump", "in"),
                new PortEdge("pump-sink", "pump", "out", "sink", "in"));
        Flowsheet sheet = FlowsheetApi.compile(List.of(tank, pump, sink), edges);
        SequentialSolver solver = new SequentialSolver();
        solver.setParameter("pump", PumpDevice.PARAMETER_RUNNING, 0.0);
        assertTrue(solver.solve(sheet, DT).converged());
        Inventory holdup = solver.inventory(sheet, "tank").orElseThrow();
        holdup.setAmount(WATER, 10.0);
        solver.clearParameters();
        solver.setParameter("tank", TankDevice.PARAMETER_OUTLET_FLOW, 5.0);
        solver.setParameter("pump", PumpDevice.PARAMETER_RUNNING, 1.0);
        SolveReport report = solver.solve(sheet, DT);
        assertTrue(report.converged());
        assertEquals(9.75, holdup.amount(WATER), 1e-12);
        Inventory sinkHoldup = solver.inventory(sheet, "sink").orElseThrow();
        assertEquals(0.25, sinkHoldup.amount(WATER), 1e-12);
        MaterialStream out = solver.streamTable(sheet).stream("pump-sink").orElseThrow();
        assertEquals(5.0, out.totalMolarFlow(), 1e-12);
        assertEquals(0.25, out.molarFlow(WATER) * DT, 1e-12);
        assertEquals(101_325.0 + 100_000.0, out.pressurePa(), 1e-9);
        assertEquals(Phase.LIQUID, out.phase());
    }

    @Test
    void pumpDryRunIsReportedAsDiagnostic()
    {
        TankDevice tank = new TankDevice("tank", 1000.0, 0.0);
        PumpDevice pump = new PumpDevice("pump", 100_000.0);
        Flowsheet sheet = FlowsheetApi.compile(List.of(tank, pump),
                List.of(new PortEdge("e", "tank", "out", "pump", "in")));
        SequentialSolver solver = new SequentialSolver();
        solver.setParameter("pump", PumpDevice.PARAMETER_RUNNING, 0.0);
        assertTrue(solver.solve(sheet, DT).converged());
        solver.setParameter("pump", PumpDevice.PARAMETER_RUNNING, 1.0);
        SolveReport report = solver.solve(sheet, DT);
        assertEquals(SolveStatus.DEVICE_FAILED, report.status());
        assertFalse(report.converged());
        assertFalse(report.diagnostics().isEmpty());
        assertEquals(UnitOpDiagnostics.PUMP_DRY_RUN, report.diagnostics().get(0).code());
    }

    @Test
    void lineMovesQuarterMolePerTickLikeLegacyPump()
    {
        assertEquals(0.25, NeoDeviceLogic.PUMP_MOL_PER_TICK, 0.0);
        assertEquals(5.0, NeoFlowsheetLine.FEED_MOL_PER_SECOND, 0.0);
        assertEquals(NeoDeviceLogic.PUMP_MOL_PER_TICK, NeoFlowsheetLine.feedMolPerTick(), 1e-12);
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine line = line(capture, false);
        Inventory tank = tank(10.0);
        SolveReport report = line.step(tank, DT, true, 0.0);
        assertTrue(report.converged());
        assertEquals(0.25, line.lastMovedMoles(), 1e-12);
        assertEquals(0.25, capture.waterMoles(), 1e-12);
        assertEquals(9.75, tank.amount(WATER), 1e-12);
        assertEquals(5.0, line.lastStreamTotalFlow(), 1e-12);
    }

    @Test
    void lineConservesMatterOverTwentyTicks()
    {
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine line = line(capture, true);
        Inventory tank = tank(100.0);
        double moved = 0.0;
        for (int tick = 0; tick < 20; tick++)
        {
            SolveReport report = line.step(tank, DT, true, NeoFlowsheetLine.heaterDutyW(false));
            assertTrue(report.converged(), "tick " + tick);
            moved += line.lastMovedMoles();
        }
        assertEquals(5.0, moved, 1e-9);
        assertEquals(5.0, capture.waterMoles(), 1e-9);
        assertEquals(95.0, tank.amount(WATER), 1e-9);
        assertEquals(100.0, tank.amount(WATER) + capture.waterMoles(), 1e-9);
    }

    @Test
    void lineStopsAtEmptyTankWithoutDryRunFailure()
    {
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine line = line(capture, true);
        Inventory tank = tank(0.3);
        assertTrue(line.step(tank, DT, true, 0.0).converged());
        assertEquals(0.25, line.lastMovedMoles(), 1e-12);
        assertTrue(line.step(tank, DT, true, 0.0).converged());
        assertEquals(0.05, line.lastMovedMoles(), 1e-12);
        assertEquals(0.0, tank.totalAmount(), 1e-12);
        assertTrue(line.step(tank, DT, true, 0.0).converged());
        assertEquals(0.0, line.lastMovedMoles(), 0.0);
        assertEquals(0.0, line.lastStreamTotalFlow(), 0.0);
        assertEquals(0.3, capture.waterMoles(), 1e-12);
        assertEquals(SolveStatus.CONVERGED, line.lastReport().status());
    }

    @Test
    void linePumpOffHoldsTankAndStopsFlow()
    {
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine line = line(capture, true);
        Inventory tank = tank(10.0);
        SolveReport report = line.step(tank, DT, false, 2_000.0);
        assertTrue(report.converged());
        assertEquals(10.0, tank.amount(WATER), 0.0);
        assertEquals(0.0, capture.waterMoles(), 0.0);
        assertEquals(0.0, line.lastMovedMoles(), 0.0);
        assertEquals(0.0, line.lastStreamTotalFlow(), 0.0);
        assertEquals(298.15, line.lastStreamTemperatureK(), 1e-9);
    }

    // ------------------------------------------------------- heater unitop ----

    @Test
    void heaterUnitRaisesTemperatureAndClosesEnergyBalance()
    {
        TankDevice tank = new TankDevice("tank", 1000.0, 0.0);
        ThermoApi.EnthalpyService enthalpy = thermo().enthalpyService();
        HeaterDevice heater = new HeaterDevice("heater", enthalpy, 0.0);
        TankDevice sink = new TankDevice("sink", 1000.0, 0.0);
        Flowsheet sheet = FlowsheetApi.compile(List.of(tank, heater, sink),
                List.of(new PortEdge("tank-heater", "tank", "out", "heater", "in"),
                        new PortEdge("heater-sink", "heater", "out", "sink", "in")));
        SequentialSolver solver = new SequentialSolver();
        assertTrue(solver.solve(sheet, DT).converged());
        Inventory holdup = solver.inventory(sheet, "tank").orElseThrow();
        holdup.setAmount(WATER, 10.0);
        solver.setParameter("tank", TankDevice.PARAMETER_OUTLET_FLOW, 5.0);
        solver.setParameter("heater", HeaterDevice.PARAMETER_DUTY, 2_000.0);
        SolveReport report = solver.solve(sheet, DT);
        assertTrue(report.converged());
        MaterialStream out = solver.streamTable(sheet).stream("heater-sink").orElseThrow();
        double outT = out.temperatureK();
        assertTrue(outT > 298.15, "heater outlet must be warmer, got " + outT);
        double hIn = enthalpy.molarEnthalpyJPerMol(WATER, Phase.LIQUID, 298.15, 101_325.0);
        double hOut = enthalpy.molarEnthalpyJPerMol(WATER, Phase.LIQUID, outT, out.pressurePa());
        assertEquals(2_000.0, 5.0 * (hOut - hIn), 1e-3);
    }

    @Test
    void lineHeaterRaisesStreamTemperatureAndClosesEnergyBalance()
    {
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine line = line(capture, true);
        Inventory tank = tank(10.0);
        SolveReport report = line.step(tank, DT, true, NeoFlowsheetLine.HEATER_DUTY_W);
        assertTrue(report.converged());
        double outT = line.lastStreamTemperatureK();
        assertTrue(outT > 298.15, "heater outlet must be warmer, got " + outT);
        assertTrue(outT < 310.0, "5 mol/s water at 2 kW must not flash, got " + outT);
        ThermoApi.EnthalpyService enthalpy = thermo().enthalpyService();
        double hIn = enthalpy.molarEnthalpyJPerMol(WATER, Phase.LIQUID, 298.15, 101_325.0);
        double hOut = enthalpy.molarEnthalpyJPerMol(WATER, Phase.LIQUID, outT,
                line.lastStreamPressurePa());
        assertEquals(2_000.0, 5.0 * (hOut - hIn), 1e-3);
        assertEquals(2_000.0, line.lastDutyW(), 0.0);
        assertEquals(101_325.0 + 100_000.0, line.lastStreamPressurePa(), 1e-9);
        assertEquals(0.25, capture.waterMoles(), 1e-12);
    }

    @Test
    void lineHeaterZeroDutyKeepsInletTemperature()
    {
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine line = line(capture, true);
        Inventory tank = tank(10.0);
        tank.setTemperatureK(310.0);
        tank.setPressurePa(200_000.0);
        SolveReport report = line.step(tank, DT, true, 0.0);
        assertTrue(report.converged());
        assertEquals(310.0, line.lastStreamTemperatureK(), 1e-6);
        assertEquals(300_000.0, line.lastStreamPressurePa(), 1e-9);
        assertEquals(310.0, tank.temperatureK(), 1e-9);
        assertEquals(0.0, line.lastDutyW(), 0.0);
    }

    @Test
    void lineWithoutThermoStillPumpsTankToReactor()
    {
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine line = line(capture, false);
        Inventory tank = tank(10.0);
        SolveReport report = line.step(tank, DT, true, NeoFlowsheetLine.HEATER_DUTY_W);
        assertTrue(report.converged());
        assertFalse(line.heaterEnabled());
        assertEquals(0.25, capture.waterMoles(), 1e-12);
        assertEquals(9.75, tank.amount(WATER), 1e-12);
        assertEquals(298.15, line.lastStreamTemperatureK(), 1e-9);
        assertEquals(0.0, line.lastDutyW(), 0.0);
    }

    @Test
    void lineHeaterFailureLeavesTankUntouchedAndReactorUnfed()
    {
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine line = line(capture, true);
        Inventory tank = tank(10.0);
        SolveReport report = line.step(tank, DT, true, 1.0e9);
        assertFalse(report.converged());
        assertEquals(SolveStatus.DEVICE_FAILED, report.status());
        assertFalse(report.diagnostics().isEmpty());
        String code = report.diagnostics().get(0).code();
        assertTrue(code.equals(UnitOpDiagnostics.THERMO_UNAVAILABLE)
                || code.equals(UnitOpDiagnostics.TEMPERATURE_NOT_BRACKETED), code);
        assertEquals(10.0, tank.amount(WATER), 0.0);
        assertEquals(0.0, capture.waterMoles(), 0.0);
        assertEquals(0.0, line.lastMovedMoles(), 0.0);
        assertEquals(SolveStatus.DEVICE_FAILED, line.lastReport().status());
    }

    @Test
    void lineRejectsUnsupportedSpeciesWithoutPartialTransfer()
    {
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine line = line(capture, true);
        Inventory tank = tank(10.0);
        tank.setAmount(ETHANOL, 1.0);
        SolveReport report = line.step(tank, DT, true, 0.0);
        assertFalse(report.converged());
        assertEquals("UNSUPPORTED_SPECIES", report.diagnostics().get(0).code());
        assertEquals(0.0, capture.waterMoles(), 0.0);
        assertEquals(10.0, tank.amount(WATER), 0.0);
        assertEquals(1.0, tank.amount(ETHANOL), 0.0);
    }

    @Test
    void linePropagatesTankStateToStream()
    {
        ReactorFeedCapture capture = new ReactorFeedCapture();
        NeoFlowsheetLine line = line(capture, true);
        Inventory tank = tank(10.0);
        tank.setTemperatureK(315.0);
        tank.setPressurePa(150_000.0);
        tank.setPhase(Phase.LIQUID);
        SolveReport report = line.step(tank, DT, true, 0.0);
        assertTrue(report.converged());
        assertEquals(315.0, line.lastStreamTemperatureK(), 1e-6);
        assertEquals(250_000.0, line.lastStreamPressurePa(), 1e-9);
        assertEquals(315.0, tank.temperatureK(), 1e-9);
        assertEquals(150_000.0, tank.pressurePa(), 1e-9);
    }

    @Test
    void waterFeedIsStrictAndMantleDrivesHeaterDuty()
    {
        AtomicReference<Double> receiver = new AtomicReference<>(0.0);
        NeoFlowsheetLine.ReactorFeed feed = NeoFlowsheetLine.waterFeed(v -> receiver.set(v));
        assertTrue(feed.supports(WATER));
        assertFalse(feed.supports(ETHANOL));
        feed.accept(WATER, 0.25, 300.0);
        assertEquals(0.25, receiver.get(), 0.0);
        assertThrows(IllegalArgumentException.class, () -> feed.accept(ETHANOL, 1.0, 300.0));
        assertEquals(2_000.0, NeoFlowsheetLine.heaterDutyW(true), 0.0);
        assertEquals(0.0, NeoFlowsheetLine.heaterDutyW(false), 0.0);
    }

    // --------------------------------------------------------- device NBT ----

    @Test
    void tankNbtLegacyWaterFieldIsSanitizedAndClamped()
    {
        assertEquals(0.0, NeoDeviceNbt.decodeMovedMoles(-1.0), 0.0);
        Inventory loaded = NeoDeviceNbt.decodeTank(123.456, Map.of(), 1000.0);
        assertEquals(123.456, loaded.amount(WATER), 1e-12);
        assertEquals(298.15, loaded.temperatureK(), 0.0);
        assertEquals(101_325.0, loaded.pressurePa(), 0.0);
        assertEquals(Phase.LIQUID, loaded.phase());
        assertEquals(1000.0, NeoDeviceNbt.decodeTank(2_000.0, Map.of(), 1000.0).amount(WATER), 0.0);
        assertEquals(0.0, NeoDeviceNbt.decodeTank(-50.0, Map.of(), 1000.0).amount(WATER), 0.0);
        assertEquals(0.0, NeoDeviceNbt.decodeTank(Double.NaN, Map.of(), 1000.0).amount(WATER), 0.0);
        assertEquals(0.0, NeoDeviceNbt.decodeTank(10.0, Map.of(), 0.0).amount(WATER), 0.0);
    }

    @Test
    void tankNbtExtrasRespectCapacityAndSkipInvalidEntries()
    {
        Map<String, Double> extras = new LinkedHashMap<>();
        extras.put("water", 5.0);
        extras.put("ethanol", 50.0);
        extras.put("benzene", 200.0);
        extras.put("negative", -2.0);
        extras.put("broken", Double.NaN);
        extras.put(" ", 3.0);
        Inventory loaded = NeoDeviceNbt.decodeTank(900.0, extras, 1000.0);
        assertEquals(900.0, loaded.amount(WATER), 0.0);
        assertEquals(50.0, loaded.amount(ETHANOL), 0.0);
        assertEquals(50.0, loaded.amount(new SpeciesId("benzene")), 0.0);
        assertEquals(1000.0, loaded.totalAmount(), 1e-9);
        assertEquals(0.0, loaded.amount(new SpeciesId("negative")), 0.0);
        assertEquals(0.0, loaded.amount(new SpeciesId("broken")), 0.0);
    }

    @Test
    void tankNbtEncodesWaterLegacyFieldAndExtrasRoundTrip()
    {
        Inventory source = StreamApi.newInventory();
        source.setAmount(WATER, 900.0);
        source.setAmount(ETHANOL, 50.0);
        source.setAmount(new SpeciesId("benzene"), 10.0);
        assertEquals(900.0, NeoDeviceNbt.encodeWaterMoles(source), 0.0);
        Map<String, Double> extras = NeoDeviceNbt.encodeTankExtras(source);
        assertEquals(Map.of("ethanol", 50.0, "benzene", 10.0), extras);
        Inventory decoded = NeoDeviceNbt.decodeTank(
                NeoDeviceNbt.encodeWaterMoles(source), extras, 1000.0);
        assertEquals(900.0, decoded.amount(WATER), 0.0);
        assertEquals(50.0, decoded.amount(ETHANOL), 0.0);
        assertEquals(10.0, decoded.amount(new SpeciesId("benzene")), 0.0);
        assertEquals(960.0, decoded.totalAmount(), 1e-9);
    }

    @Test
    void tankNbtNewFormatWithoutLegacyWaterLoadsExtras()
    {
        Inventory loaded = NeoDeviceNbt.decodeTank(0.0, Map.of("ethanol", 25.0), 1000.0);
        assertEquals(0.0, loaded.amount(WATER), 0.0);
        assertEquals(25.0, loaded.amount(ETHANOL), 0.0);
        assertTrue(NeoDeviceNbt.encodeTankExtras(loaded).containsKey("ethanol"));
        assertFalse(NeoDeviceNbt.encodeTankExtras(loaded).containsKey("water"));
    }

    @Test
    void pumpNbtCountersAreSanitized()
    {
        assertEquals("active", NeoDeviceNbt.TAG_ACTIVE);
        assertEquals("ticks", NeoDeviceNbt.TAG_TICKS);
        assertEquals("movedMoles", NeoDeviceNbt.TAG_MOVED_MOLES);
        assertEquals("waterMoles", NeoDeviceNbt.TAG_WATER_MOLES);
        assertEquals("speciesMoles", NeoDeviceNbt.TAG_SPECIES_MOLES);
        assertEquals(12.5, NeoDeviceNbt.decodeMovedMoles(12.5), 0.0);
        assertEquals(0.0, NeoDeviceNbt.decodeMovedMoles(-3.0), 0.0);
        assertEquals(0.0, NeoDeviceNbt.decodeMovedMoles(Double.NaN), 0.0);
        assertEquals(0.0, NeoDeviceNbt.decodeMovedMoles(Double.POSITIVE_INFINITY), 0.0);
        assertEquals(42L, NeoDeviceNbt.decodeTicks(42L));
        assertEquals(0L, NeoDeviceNbt.decodeTicks(-1L));
    }
}
