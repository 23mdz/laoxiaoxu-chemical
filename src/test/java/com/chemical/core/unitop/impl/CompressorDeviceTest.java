package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompressorDeviceTest
{
    private static final SpeciesId NITROGEN = new SpeciesId("nitrogen");
    private static final double FLOW = 1.0;
    private static final double INLET_TEMPERATURE_K = 300.0;
    private static final double INLET_PRESSURE_PA = 101_325.0;
    private static final double CP_J_PER_MOL_K = 29.1;
    private static final double GAMMA = 1.4;

    private static CompressorDevice compressor()
    {
        return new CompressorDevice("compressor");
    }

    @Test
    void isentropicEfficiencyRaisesOutletTemperatureAndPower() throws Exception
    {
        Rig idealRig = new Rig().ratio(3.0).efficiency(1.0);
        CompressorDevice ideal = compressor();
        idealRig.evaluate(ideal);

        Rig realRig = new Rig().ratio(3.0).efficiency(0.8);
        CompressorDevice real = compressor();
        realRig.evaluate(real);

        double isentropicFactor = Math.pow(3.0, (GAMMA - 1.0) / GAMMA) - 1.0;
        double idealOutlet = INLET_TEMPERATURE_K * (1.0 + isentropicFactor);
        double realOutlet = INLET_TEMPERATURE_K * (1.0 + isentropicFactor / 0.8);

        assertEquals(idealOutlet, idealRig.out.temperatureK(), 1e-9);
        assertEquals(realOutlet, realRig.out.temperatureK(), 1e-9);
        assertTrue(realRig.out.temperatureK() > idealRig.out.temperatureK(),
                "an imperfect compressor must have the hotter outlet");

        double idealPower = FLOW * CP_J_PER_MOL_K * (idealRig.out.temperatureK() - INLET_TEMPERATURE_K);
        double realPower = FLOW * CP_J_PER_MOL_K * (realRig.out.temperatureK() - INLET_TEMPERATURE_K);
        assertEquals(idealPower, ideal.lastPowerW(), 1e-9);
        assertEquals(realPower, real.lastPowerW(), 1e-9);
        assertEquals(idealPower / 0.8, real.lastPowerW(), 1e-9,
                "power must follow the actual temperature rise, not divide by eta a second time");
        assertTrue(real.lastPowerW() > ideal.lastPowerW());
        assertEquals(FLOW, realRig.out.molarFlow(NITROGEN), 1e-15);
        assertEquals(FLOW, realRig.out.totalMolarFlow(), 1e-15);
    }

    @Test
    void outletPressureIsInletPressureTimesRatio() throws Exception
    {
        Rig rig = new Rig().ratio(2.5).efficiency(1.0);
        rig.evaluate(compressor());

        assertEquals(INLET_PRESSURE_PA * 2.5, rig.out.pressurePa(), 1e-9);

        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().ratio(0.8).evaluate(compressor()));
    }

    @Test
    void rejectsInvalidIsentropicEfficiency()
    {
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().efficiency(0.0).evaluate(compressor()));
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().efficiency(1.5).evaluate(compressor()));
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().efficiency(Double.NaN).evaluate(compressor()));
    }

    private static void assertDiagnostic(String expectedCode, RunnableWithDeviceException body)
    {
        DeviceException exception = assertThrows(DeviceException.class, body::run);
        assertEquals(expectedCode, exception.diagnosticCode(), exception.getMessage());
    }

    @FunctionalInterface
    private interface RunnableWithDeviceException
    {
        void run() throws DeviceException;
    }

    /** One compressor rig: gas stream, output stream and the device parameters. */
    private static final class Rig
    {
        private final ArrayMaterialStream in = new ArrayMaterialStream();
        private final ArrayMaterialStream out = new ArrayMaterialStream();
        private final Map<String, Double> parameters = new LinkedHashMap<>();

        Rig()
        {
            in.setPhase(Phase.GAS);
            in.setTemperatureK(INLET_TEMPERATURE_K);
            in.setPressurePa(INLET_PRESSURE_PA);
            in.setMolarFlow(NITROGEN, FLOW);
            parameters.put(CompressorDevice.PARAMETER_INLET_TEMPERATURE, INLET_TEMPERATURE_K);
            parameters.put(CompressorDevice.PARAMETER_CP, CP_J_PER_MOL_K);
            parameters.put(CompressorDevice.PARAMETER_GAMMA, GAMMA);
        }

        Rig ratio(double value)
        {
            parameters.put(CompressorDevice.PARAMETER_PRESSURE_RATIO, value);
            return this;
        }

        Rig efficiency(double value)
        {
            parameters.put(CompressorDevice.PARAMETER_ISENTROPIC_EFFICIENCY, value);
            return this;
        }

        void evaluate(CompressorDevice device) throws DeviceException
        {
            Map<String, MaterialStream> inputs = new LinkedHashMap<>();
            inputs.put(CompressorDevice.PORT_GAS_IN, in);
            Map<String, MutableMaterialStream> outputs = new LinkedHashMap<>();
            outputs.put(CompressorDevice.PORT_GAS_OUT, out);
            device.evaluate(new DeviceContext(device.id(), 1.0, inputs, outputs,
                    new ArrayInventory(), parameters));
        }
    }
}
