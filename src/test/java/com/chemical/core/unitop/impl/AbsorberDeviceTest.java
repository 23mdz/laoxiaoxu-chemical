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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AbsorberDeviceTest
{
    private static final SpeciesId CO2 = new SpeciesId("carbon_dioxide");
    private static final SpeciesId NITROGEN = new SpeciesId("nitrogen");
    private static final SpeciesId WATER = new SpeciesId("water");

    private static final double ATM_PA = 101_325.0;
    private static final double GAS_TEMPERATURE_K = 300.0;
    private static final double SOLVENT_TEMPERATURE_K = 298.15;
    private static final double CO2_FLOW = 0.2;
    private static final double NITROGEN_FLOW = 0.8;
    private static final double WATER_FLOW = 10.0;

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

    private static AbsorberDevice absorber()
    {
        return new AbsorberDevice("absorber", CO2);
    }

    @Test
    void higherHenryConstantAbsorbsMoreSolute() throws Exception
    {
        Rig lowRig = new Rig().henry(1.0e-5).kla(1.0e-2);
        AbsorberDevice lowDevice = absorber();
        lowRig.evaluate(lowDevice);

        Rig highRig = new Rig().henry(4.0e-5).kla(1.0e-2);
        AbsorberDevice highDevice = absorber();
        highRig.evaluate(highDevice);

        double lowAbsorbed = lowDevice.lastResult().absorbedMolPerSecond();
        double highAbsorbed = highDevice.lastResult().absorbedMolPerSecond();
        assertTrue(highAbsorbed > lowAbsorbed,
                "larger solubility Henry constant must absorb more: " + lowAbsorbed + " vs " + highAbsorbed);

        assertEquals(CO2_FLOW - lowAbsorbed, lowRig.offgas.molarFlow(CO2), 1.0e-12);
        assertEquals(CO2_FLOW - highAbsorbed, highRig.offgas.molarFlow(CO2), 1.0e-12);
        assertEquals(lowAbsorbed, lowRig.richLiquid.molarFlow(CO2), 1.0e-12);
        assertEquals(highAbsorbed, highRig.richLiquid.molarFlow(CO2), 1.0e-12);
        assertTrue(highRig.offgas.molarFlow(CO2) < lowRig.offgas.molarFlow(CO2),
                "the offgas must be leaner for the more soluble gas");
    }

    @Test
    void higherKlaIncreasesAbsorbedAmount() throws Exception
    {
        Rig slowRig = new Rig().henry(1.0e-5).kla(5.0e-3);
        AbsorberDevice slowDevice = absorber();
        slowRig.evaluate(slowDevice);

        Rig fastRig = new Rig().henry(1.0e-5).kla(5.0e-2);
        AbsorberDevice fastDevice = absorber();
        fastRig.evaluate(fastDevice);

        double slowAbsorbed = slowDevice.lastResult().absorbedMolPerSecond();
        double fastAbsorbed = fastDevice.lastResult().absorbedMolPerSecond();
        assertTrue(fastAbsorbed > slowAbsorbed,
                "larger KLa must absorb more: " + slowAbsorbed + " vs " + fastAbsorbed);
        // Under the rate law N = KLa * H * p * V with C = 0, the two runs differ only by KLa.
        assertEquals(slowAbsorbed * 10.0, fastAbsorbed, 1.0e-12);
    }

    @Test
    void absorbsSoluteAndConservesEveryComponent() throws Exception
    {
        Rig rig = new Rig().henry(1.0e-4).kla(1.0e-2);
        AbsorberDevice device = absorber();
        rig.evaluate(device);

        double absorbed = device.lastResult().absorbedMolPerSecond();
        assertTrue(absorbed > 0.0, "some CO2 must be absorbed: " + device.lastResult());

        for (SpeciesId species : List.of(CO2, NITROGEN, WATER))
        {
            double input = rig.gasIn.molarFlow(species) + rig.solventIn.molarFlow(species);
            double output = rig.offgas.molarFlow(species) + rig.richLiquid.molarFlow(species);
            assertEquals(input, output, 1.0e-12, "material balance for " + species);
        }
        assertEquals(CO2_FLOW - absorbed, rig.offgas.molarFlow(CO2), 1.0e-12);
        assertEquals(absorbed, rig.richLiquid.molarFlow(CO2), 1.0e-12);
        assertEquals(NITROGEN_FLOW, rig.offgas.molarFlow(NITROGEN), 1.0e-12,
                "the inert carrier passes through unchanged");
        assertEquals(WATER_FLOW, rig.richLiquid.molarFlow(WATER), 1.0e-12,
                "the solvent inventory itself is not consumed");

        assertEquals(Phase.GAS, rig.offgas.phase());
        assertEquals(Phase.LIQUID, rig.richLiquid.phase());
        assertEquals(SOLVENT_TEMPERATURE_K, rig.offgas.temperatureK(), 0.0,
                "the absorber is isothermal at the contact temperature");
        assertEquals(SOLVENT_TEMPERATURE_K, rig.richLiquid.temperatureK(), 0.0);

        double pressureDrop = device.lastResult().pressureDropPa();
        assertTrue(pressureDrop > 0.0, "packing pressure drop must be reported");
        assertEquals(rig.gasIn.pressurePa() - pressureDrop, rig.offgas.pressurePa(), 1.0e-12);
        assertTrue(rig.offgas.pressurePa() < rig.gasIn.pressurePa(),
                "the offgas leaves below the operating pressure");
        assertEquals(rig.gasIn.pressurePa(), rig.richLiquid.pressurePa(), 1.0e-12);
    }

    /** Minimal device context rig for the absorber test. */
    private static final class Rig
    {
        final ArrayMaterialStream gasIn = stream(Phase.GAS, GAS_TEMPERATURE_K, ATM_PA,
                Map.of(CO2, CO2_FLOW, NITROGEN, NITROGEN_FLOW));
        final ArrayMaterialStream solventIn = stream(Phase.LIQUID, SOLVENT_TEMPERATURE_K, ATM_PA,
                Map.of(WATER, WATER_FLOW));
        final ArrayMaterialStream offgas = new ArrayMaterialStream();
        final ArrayMaterialStream richLiquid = new ArrayMaterialStream();
        final Map<String, Double> parameters = new LinkedHashMap<>();

        Rig henry(double value)
        {
            parameters.put(AbsorberDevice.PARAMETER_HENRY_CONSTANT, value);
            return this;
        }

        Rig kla(double value)
        {
            parameters.put(AbsorberDevice.PARAMETER_KLA_PER_S, value);
            return this;
        }

        void evaluate(AbsorberDevice device) throws DeviceException
        {
            Map<String, MaterialStream> inputs = new LinkedHashMap<>();
            inputs.put(AbsorberDevice.PORT_GAS_IN, gasIn);
            inputs.put(AbsorberDevice.PORT_SOLVENT_IN, solventIn);
            Map<String, MutableMaterialStream> outputs = new LinkedHashMap<>();
            outputs.put(AbsorberDevice.PORT_OFFGAS, offgas);
            outputs.put(AbsorberDevice.PORT_RICH_LIQUID, richLiquid);
            device.evaluate(new DeviceContext(device.id(), 1.0, inputs, outputs,
                    new ArrayInventory(), parameters));
        }
    }
}
