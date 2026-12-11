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
import org.junit.jupiter.api.function.Executable;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoasterDeviceTest
{
    private static final SpeciesId CALCIUM_CARBONATE = RoasterDevice.CALCIUM_CARBONATE;
    private static final SpeciesId CALCIUM_OXIDE = RoasterDevice.CALCIUM_OXIDE;
    private static final SpeciesId CARBON_DIOXIDE = RoasterDevice.CARBON_DIOXIDE;
    private static final SpeciesId NITROGEN = new SpeciesId("nitrogen");

    private static final double ATM_PA = 101_325.0;
    private static final double SOLID_FLOW = 1.0;
    private static final double NITROGEN_FLOW = 1.0;
    private static final double CO2_FEED_FLOW = 0.02;
    private static final double HOT_TEMPERATURE_K = 1100.0;
    private static final double COLD_TEMPERATURE_K = 900.0;

    private static ArrayMaterialStream stream(Phase phase, double temperatureK, double pressurePa,
                                              Map<SpeciesId, Double> flows)
    {
        ArrayMaterialStream stream = new ArrayMaterialStream();
        for (Map.Entry<SpeciesId, Double> entry : flows.entrySet())
            stream.setMolarFlow(entry.getKey(), entry.getValue());
        stream.setTemperatureK(temperatureK);
        stream.setPressurePa(pressurePa);
        stream.setPhase(phase);
        return stream;
    }

    private static void assertDiagnostic(String code, Executable action)
    {
        DeviceException error = assertThrows(DeviceException.class, action);
        assertEquals(code, error.diagnosticCode(), error.getMessage());
    }

    @Test
    void higherTemperatureDecomposesMoreCarbonate() throws Exception
    {
        Rig hotRig = new Rig().temperature(HOT_TEMPERATURE_K);
        RoasterDevice hot = new RoasterDevice("roaster");
        hotRig.evaluate(hot);

        Rig coldRig = new Rig().temperature(COLD_TEMPERATURE_K);
        RoasterDevice cold = new RoasterDevice("roaster");
        coldRig.evaluate(cold);

        double hotConversion = hot.lastResult().conversion();
        double coldConversion = cold.lastResult().conversion();
        assertTrue(hotConversion > coldConversion,
                "higher temperature must decompose more: " + hotConversion + " vs " + coldConversion);
        assertTrue(coldConversion > 0.0, "900 K should still decompose some carbonate: " + coldConversion);
        assertTrue(hotConversion < 1.0, "the conversion must stay below full conversion: " + hotConversion);
        assertTrue(hot.lastResult().rateConstantPerSecond() > cold.lastResult().rateConstantPerSecond(),
                "k(T) must rise with temperature");
        assertEquals(HOT_TEMPERATURE_K, hot.lastResult().temperatureK(), 0.0);
        assertEquals(COLD_TEMPERATURE_K, cold.lastResult().temperatureK(), 0.0);
    }

    @Test
    void producedCarbonDioxideEqualsDecomposedCarbonate() throws Exception
    {
        Rig rig = new Rig();
        RoasterDevice device = new RoasterDevice("roaster");
        rig.evaluate(device);

        double conversion = device.lastResult().conversion();
        double decomposed = device.lastResult().decomposedMolPerSecond();
        assertTrue(decomposed > 0.0, "some carbonate must decompose: " + device.lastResult());
        assertEquals(SOLID_FLOW * conversion, decomposed, 1.0e-12,
                "decomposed moles follow the carbonate feed and conversion");

        assertEquals(CO2_FEED_FLOW + decomposed, rig.offgas.molarFlow(CARBON_DIOXIDE), 1.0e-12,
                "one mole of CO2 per decomposed mole");
        assertEquals(decomposed, rig.solidOut.molarFlow(CALCIUM_OXIDE), 1.0e-12,
                "one mole of CaO per decomposed mole");
        assertEquals(SOLID_FLOW - decomposed, rig.solidOut.molarFlow(CALCIUM_CARBONATE), 1.0e-12,
                "the undecomposed carbonate leaves in the solid product");
        assertEquals(NITROGEN_FLOW, rig.offgas.molarFlow(NITROGEN), 1.0e-12,
                "the sweep gas passes through unchanged");

        assertEquals(Phase.SOLID, rig.solidOut.phase());
        assertEquals(Phase.GAS, rig.offgas.phase());
        assertEquals(HOT_TEMPERATURE_K, rig.solidOut.temperatureK(), 0.0);
        assertEquals(HOT_TEMPERATURE_K, rig.offgas.temperatureK(), 0.0);
        assertEquals(ATM_PA, rig.solidOut.pressurePa(), 0.0);
        assertEquals(ATM_PA, rig.offgas.pressurePa(), 0.0);
    }

    @Test
    void invalidParametersAreReported()
    {
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().segments(0).evaluate(new RoasterDevice("roaster")));
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().temperature(0.0).evaluate(new RoasterDevice("roaster")));
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().rateConstant(0.0).evaluate(new RoasterDevice("roaster")));
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().activationEnergy(-1.0).evaluate(new RoasterDevice("roaster")));
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().o2Partial(-1.0).evaluate(new RoasterDevice("roaster")));
    }

    /** Minimal device context rig for the roaster test. */
    private static final class Rig
    {
        final ArrayMaterialStream solidIn = stream(Phase.SOLID, 298.15, ATM_PA,
                Map.of(CALCIUM_CARBONATE, SOLID_FLOW));
        final ArrayMaterialStream gasIn = stream(Phase.GAS, 298.15, ATM_PA,
                Map.of(NITROGEN, NITROGEN_FLOW, CARBON_DIOXIDE, CO2_FEED_FLOW));
        final ArrayMaterialStream solidOut = new ArrayMaterialStream();
        final ArrayMaterialStream offgas = new ArrayMaterialStream();
        final Map<String, Double> parameters = new LinkedHashMap<>();

        Rig()
        {
            temperature(HOT_TEMPERATURE_K);
            parameters.put(RoasterDevice.PARAMETER_SEGMENT_COUNT, 4.0);
            parameters.put(RoasterDevice.PARAMETER_SOLIDS_HOLDUP, 10.0);
            parameters.put(RoasterDevice.PARAMETER_RATE_CONSTANT, 1.0e6);
            parameters.put(RoasterDevice.PARAMETER_ACTIVATION_ENERGY, 120_000.0);
        }

        Rig temperature(double value)
        {
            parameters.put(RoasterDevice.PARAMETER_TEMPERATURE, value);
            return this;
        }

        Rig segments(int value)
        {
            parameters.put(RoasterDevice.PARAMETER_SEGMENT_COUNT, (double) value);
            return this;
        }

        Rig rateConstant(double value)
        {
            parameters.put(RoasterDevice.PARAMETER_RATE_CONSTANT, value);
            return this;
        }

        Rig activationEnergy(double value)
        {
            parameters.put(RoasterDevice.PARAMETER_ACTIVATION_ENERGY, value);
            return this;
        }

        Rig o2Partial(double value)
        {
            parameters.put(RoasterDevice.PARAMETER_O2_PARTIAL, value);
            return this;
        }

        void evaluate(RoasterDevice device) throws DeviceException
        {
            Map<String, MaterialStream> inputs = new LinkedHashMap<>();
            inputs.put(RoasterDevice.PORT_SOLID_IN, solidIn);
            inputs.put(RoasterDevice.PORT_GAS_IN, gasIn);
            Map<String, MutableMaterialStream> outputs = new LinkedHashMap<>();
            outputs.put(RoasterDevice.PORT_SOLID_OUT, solidOut);
            outputs.put(RoasterDevice.PORT_OFFGAS, offgas);
            device.evaluate(new DeviceContext(device.id(), 1.0, inputs, outputs,
                    new ArrayInventory(), parameters));
        }
    }
}
