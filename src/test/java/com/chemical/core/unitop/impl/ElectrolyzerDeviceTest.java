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

class ElectrolyzerDeviceTest
{
    private static final SpeciesId WATER = new SpeciesId("water");
    private static final SpeciesId SODIUM_CHLORIDE = new SpeciesId("sodium_chloride");
    private static final SpeciesId CHLORINE = new SpeciesId("chlorine");
    private static final SpeciesId HYDROGEN = new SpeciesId("hydrogen");
    private static final SpeciesId SODIUM_HYDROXIDE = new SpeciesId("sodium_hydroxide");

    private static final double CURRENT_A = 1.0;
    private static final double VOLTAGE_V = 3.0;
    private static final double DT_SECONDS = 1.0;
    private static final double BRINE_FLOW = 10.0;

    private static ElectrolyzerDevice electrolyser()
    {
        return new ElectrolyzerDevice("cell");
    }

    @Test
    void oneCoulombProducesStoichiometricGasesAndSodiumHydroxide() throws Exception
    {
        Rig rig = new Rig().efficiency(1.0).membraneNaFraction(0.5);
        ElectrolyzerDevice device = electrolyser();
        rig.evaluate(device);

        ElectrolyzerDevice.ElectronLedger ledger = device.lastLedger();
        double electrons = CURRENT_A * DT_SECONDS / ElectrolyzerDevice.FARADAY_C_PER_MOL;
        assertEquals(CURRENT_A * DT_SECONDS, ledger.chargeCoulombs(), 1e-15);
        assertEquals(electrons, ledger.electronsMol(), 1e-18);
        assertEquals(CURRENT_A * DT_SECONDS, ledger.faradaicChargeCoulombs(), 1e-15);
        assertEquals(electrons / 2.0, ledger.chlorineMol(), 1e-18);
        assertEquals(electrons / 2.0, ledger.hydrogenMol(), 1e-18);
        assertEquals(electrons * 0.5, ledger.sodiumHydroxideMol(), 1e-18);
        assertEquals(CURRENT_A * DT_SECONDS * VOLTAGE_V, ledger.electricEnergyJ(), 1e-15);

        assertEquals(electrons / 2.0,
                rig.out(ElectrolyzerDevice.PORT_ANODE_GAS_OUT).molarFlow(CHLORINE), 1e-18);
        assertEquals(0.0,
                rig.out(ElectrolyzerDevice.PORT_ANODE_GAS_OUT).molarFlow(HYDROGEN), 0.0);
        assertEquals(electrons / 2.0,
                rig.out(ElectrolyzerDevice.PORT_CATHODE_GAS_OUT).molarFlow(HYDROGEN), 1e-18);
        assertEquals(0.0,
                rig.out(ElectrolyzerDevice.PORT_CATHODE_GAS_OUT).molarFlow(CHLORINE), 0.0);
        assertEquals(electrons * 0.5,
                rig.out(ElectrolyzerDevice.PORT_CATHODE_LIQUID_OUT).molarFlow(SODIUM_HYDROXIDE), 1e-18);
    }

    @Test
    void lowerFaradaicEfficiencyReducesProducts() throws Exception
    {
        ElectrolyzerDevice full = electrolyser();
        new Rig().efficiency(1.0).membraneNaFraction(0.5).evaluate(full);
        ElectrolyzerDevice.ElectronLedger fullLedger = full.lastLedger();

        Rig reducedRig = new Rig().efficiency(0.8).membraneNaFraction(0.5);
        ElectrolyzerDevice reduced = electrolyser();
        reducedRig.evaluate(reduced);
        ElectrolyzerDevice.ElectronLedger reducedLedger = reduced.lastLedger();

        assertEquals(0.8, reducedLedger.faradaicChargeCoulombs(), 1e-15);
        assertEquals(fullLedger.electronsMol(), reducedLedger.electronsMol(), 1e-18,
                "the charge passed (and thus n_e) does not depend on the faradaic efficiency");
        assertEquals(0.8 * fullLedger.chlorineMol(), reducedLedger.chlorineMol(), 1e-18);
        assertEquals(0.8 * fullLedger.hydrogenMol(), reducedLedger.hydrogenMol(), 1e-18);
        assertEquals(0.8 * fullLedger.sodiumHydroxideMol(),
                reducedLedger.sodiumHydroxideMol(), 1e-18);
        assertEquals(0.8 * fullLedger.chlorineMol() / DT_SECONDS,
                reducedRig.out(ElectrolyzerDevice.PORT_ANODE_GAS_OUT).molarFlow(CHLORINE), 1e-18);
        assertEquals(0.8 * fullLedger.hydrogenMol() / DT_SECONDS,
                reducedRig.out(ElectrolyzerDevice.PORT_CATHODE_GAS_OUT).molarFlow(HYDROGEN), 1e-18);
    }

    @Test
    void rejectsInvalidFaradaicEfficiency()
    {
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().efficiency(0.0).evaluate(electrolyser()));
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().efficiency(1.5).evaluate(electrolyser()));
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> new Rig().efficiency(Double.NaN).evaluate(electrolyser()));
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

    /** One electrolyser rig: brine feed, six outputs and the device parameters. */
    private static final class Rig
    {
        private final ArrayMaterialStream brine = new ArrayMaterialStream();
        private final Map<String, ArrayMaterialStream> outputs = new LinkedHashMap<>();
        private final Map<String, Double> parameters = new LinkedHashMap<>();

        Rig()
        {
            brine.setPhase(Phase.LIQUID);
            brine.setTemperatureK(298.15);
            brine.setPressurePa(101_325.0);
            brine.setMolarFlow(WATER, BRINE_FLOW);
            brine.setMolarFlow(SODIUM_CHLORIDE, BRINE_FLOW);
            for (String port : new String[] {
                    ElectrolyzerDevice.PORT_ANODE_LIQUID_OUT,
                    ElectrolyzerDevice.PORT_ANODE_GAS_OUT,
                    ElectrolyzerDevice.PORT_CATHODE_LIQUID_OUT,
                    ElectrolyzerDevice.PORT_CATHODE_GAS_OUT,
                    ElectrolyzerDevice.PORT_DEPLETED_BRINE_OUT})
                outputs.put(port, new ArrayMaterialStream());
            parameters.put(ElectrolyzerDevice.PARAMETER_CURRENT, CURRENT_A);
            parameters.put(ElectrolyzerDevice.PARAMETER_VOLTAGE, VOLTAGE_V);
            parameters.put(ElectrolyzerDevice.PARAMETER_FARADAIC_EFFICIENCY, 1.0);
            parameters.put(ElectrolyzerDevice.PARAMETER_MEMBRANE_NA_FRACTION, 1.0);
        }

        Rig efficiency(double value)
        {
            parameters.put(ElectrolyzerDevice.PARAMETER_FARADAIC_EFFICIENCY, value);
            return this;
        }

        Rig membraneNaFraction(double value)
        {
            parameters.put(ElectrolyzerDevice.PARAMETER_MEMBRANE_NA_FRACTION, value);
            return this;
        }

        ArrayMaterialStream out(String port)
        {
            ArrayMaterialStream stream = outputs.get(port);
            if (stream == null) throw new IllegalStateException("unknown output port " + port);
            return stream;
        }

        void evaluate(ElectrolyzerDevice device) throws DeviceException
        {
            Map<String, MaterialStream> inputs = new LinkedHashMap<>();
            inputs.put(ElectrolyzerDevice.PORT_BRINE_IN, brine);
            Map<String, MutableMaterialStream> outputMap = new LinkedHashMap<>(outputs);
            device.evaluate(new DeviceContext(device.id(), DT_SECONDS, inputs, outputMap,
                    new ArrayInventory(), parameters));
        }
    }
}
