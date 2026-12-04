package com.chemical.core.unitop;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.IdealEnergyBalanceModel;
import com.chemical.core.thermo.impl.IdealEnthalpyService;
import com.chemical.core.thermo.impl.RaoultVleModel;
import com.chemical.core.thermo.impl.ThermoProperties;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shared fixtures/assertions for the P3.4 unit-operation tests. */
final class UnitOpTestFixtures
{
    static final double ATM_PA = 101_325.0;
    static final double WATER_CP_J_PER_MOL_K = 75.3;
    static final double TOLERANCE = 1.0e-9;

    static final SpeciesId WATER = new SpeciesId("water");
    static final SpeciesId ETHANOL = new SpeciesId("ethanol");
    static final SpeciesId TEST_A = new SpeciesId("test-a");
    static final SpeciesId TEST_B = new SpeciesId("test-b");

    private static ThermoProperties bundledProperties;
    private static IdealEnthalpyService bundledEnthalpy;
    private static IdealEnergyBalanceModel bundledEnergyBalance;
    private static RaoultVleModel bundledVle;

    private UnitOpTestFixtures()
    {
    }

    static synchronized ThermoProperties properties()
    {
        if (bundledProperties == null) bundledProperties = ThermoProperties.loadBundled();
        return bundledProperties;
    }

    static synchronized IdealEnthalpyService enthalpyService()
    {
        if (bundledEnthalpy == null) bundledEnthalpy = new IdealEnthalpyService(properties());
        return bundledEnthalpy;
    }

    static synchronized IdealEnergyBalanceModel energyBalanceModel()
    {
        if (bundledEnergyBalance == null) bundledEnergyBalance = new IdealEnergyBalanceModel(properties());
        return bundledEnergyBalance;
    }

    static synchronized RaoultVleModel vleModel()
    {
        if (bundledVle == null) bundledVle = new RaoultVleModel(properties());
        return bundledVle;
    }

    static LinkedHashMap<SpeciesId, Double> flows(Object... pairs)
    {
        if (pairs.length % 2 != 0) throw new IllegalArgumentException("expected species/value pairs");
        LinkedHashMap<SpeciesId, Double> flows = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2)
            flows.put((SpeciesId) pairs[index], ((Number) pairs[index + 1]).doubleValue());
        return flows;
    }

    static ArrayMaterialStream stream(Phase phase, double temperatureK, double pressurePa,
                                      Map<SpeciesId, Double> componentFlows)
    {
        ArrayMaterialStream stream = new ArrayMaterialStream();
        stream.setTemperatureK(temperatureK);
        stream.setPressurePa(pressurePa);
        stream.setPhase(phase);
        for (Map.Entry<SpeciesId, Double> entry : componentFlows.entrySet())
            stream.setMolarFlow(entry.getKey(), entry.getValue());
        return stream;
    }

    static ArrayInventory inventory(Phase phase, double temperatureK, double pressurePa,
                                     Map<SpeciesId, Double> amounts)
    {
        ArrayInventory inventory = new ArrayInventory();
        inventory.setTemperatureK(temperatureK);
        inventory.setPressurePa(pressurePa);
        inventory.setPhase(phase);
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
            inventory.setAmount(entry.getKey(), entry.getValue());
        return inventory;
    }

    /** Raw stream double that may carry invalid values so device validation can be tested. */
    static MaterialStream invalidStream(Phase phase, double temperatureK, double pressurePa,
                                        Map<SpeciesId, Double> componentFlows)
    {
        return new RawStream(phase, temperatureK, pressurePa, componentFlows);
    }
    private record RawStream(Phase phase, double temperatureK, double pressurePa,
                             Map<SpeciesId, Double> componentFlows) implements MaterialStream
    {
        @Override
        public SpeciesId speciesAt(int index)
        {
            return componentFlows.keySet().stream().toList().get(index);
        }

        @Override
        public int componentCount()
        {
            return componentFlows.size();
        }

        @Override
        public double molarFlow(SpeciesId species)
        {
            return componentFlows.getOrDefault(species, 0.0);
        }

        @Override
        public double totalMolarFlow()
        {
            double total = 0.0;
            for (double flow : componentFlows.values()) total += flow;
            return total;
        }

        @Override
        public Collection<SpeciesId> components()
        {
            return componentFlows.keySet();
        }

        @Override
        public double temperatureK()
        {
            return temperatureK;
        }

        @Override
        public double pressurePa()
        {
            return pressurePa;
        }

        @Override
        public Phase phase()
        {
            return phase;
        }
    }

    static void assertFlowsEqual(Map<SpeciesId, Double> expected, MaterialStream actual,
                                 double tolerance, String message)
    {
        double expectedTotal = 0.0;
        for (double flow : expected.values()) expectedTotal += flow;
        for (Map.Entry<SpeciesId, Double> entry : expected.entrySet())
        {
            double expectedFlow = entry.getValue();
            double toleranceForSpecies = Math.max(1.0e-12, tolerance * Math.max(1.0, expectedTotal));
            assertEquals(expectedFlow, actual.molarFlow(entry.getKey()), toleranceForSpecies,
                    message + ": flow of " + entry.getKey());
        }
        assertEquals(expectedTotal, actual.totalMolarFlow(),
                Math.max(1.0e-12, tolerance * Math.max(1.0, expectedTotal)), message + ": total flow");
    }

    static void assertRelative(double expected, double actual, double relativeTolerance, String message)
    {
        double scale = Math.max(1.0e-12, Math.abs(expected));
        assertTrue(Math.abs(actual - expected) <= relativeTolerance * scale,
                message + ": expected " + expected + ", got " + actual
                        + " (relative tolerance " + relativeTolerance + ")");
    }

    /** Asserts that {@code body} fails with the given diagnostic code. */
    static DeviceException assertDiagnostic(String expectedCode, RunnableWithDeviceException body)
    {
        DeviceException exception = assertThrows(DeviceException.class, body::run);
        assertEquals(expectedCode, exception.diagnosticCode(),
                "unexpected diagnostic: " + exception.getMessage());
        return exception;
    }

    @FunctionalInterface
    interface RunnableWithDeviceException
    {
        void run() throws DeviceException;
    }

    /** Mutable test rig: input/output streams, holdup and parameters for one device. */
    static final class Rig
    {
        final ArrayInventory inventory;
        final Map<String, ArrayMaterialStream> inputs = new LinkedHashMap<>();
        final Map<String, MaterialStream> rawInputs = new LinkedHashMap<>();
        final Map<String, ArrayMaterialStream> outputs = new LinkedHashMap<>();
        final Map<String, Double> parameters = new LinkedHashMap<>();

        Rig()
        {
            this(new ArrayInventory());
        }

        Rig(ArrayInventory inventory)
        {
            this.inventory = inventory;
        }

        Rig input(String port, ArrayMaterialStream stream)
        {
            inputs.put(port, stream);
            return this;
        }

        /** Registers a stream double that may carry invalid values. */
        Rig invalidInput(String port, Phase phase, double temperatureK, double pressurePa,
                         Map<SpeciesId, Double> componentFlows)
        {
            rawInputs.put(port, invalidStream(phase, temperatureK, pressurePa, componentFlows));
            return this;
        }

        Rig output(String... ports)
        {
            for (String port : ports) outputs.put(port, new ArrayMaterialStream());
            return this;
        }

        Rig param(String name, double value)
        {
            parameters.put(name, value);
            return this;
        }

        ArrayMaterialStream out(String port)
        {
            ArrayMaterialStream stream = outputs.get(port);
            if (stream == null) throw new IllegalStateException("no output stream registered for '" + port + "'");
            return stream;
        }

        DeviceContext context(FlowDevice device, double dtSeconds)
        {
            Map<String, MaterialStream> inputMap = new LinkedHashMap<>(rawInputs);
            inputMap.putAll(inputs);
            Map<String, MutableMaterialStream> outputMap = new LinkedHashMap<>(outputs);
            return new DeviceContext(device.id(), dtSeconds, inputMap, outputMap, inventory,
                    new LinkedHashMap<>(parameters));
        }

        void evaluate(FlowDevice device, double dtSeconds) throws DeviceException
        {
            device.evaluate(context(device, dtSeconds));
        }

        double holdup(SpeciesId species)
        {
            return inventory.amount(species);
        }
    }

    /**
     * Minimal thermodynamic stub for the CSTR tests. It is deliberately a full
     * enthalpy/energy model (formation enthalpy plus constant Cp), so energy
     * conservation and reaction heat can be checked without depending on the
     * bundled dataset.
     */
    static final class StubThermo implements ThermoApi.EnthalpyService, ThermoApi.EnergyBalanceModel
    {
        static final double REFERENCE_TEMPERATURE_K = 298.15;

        private final Map<SpeciesId, Double> heatCapacities = new LinkedHashMap<>();
        private final Map<SpeciesId, Double> formationEnthalpies = new LinkedHashMap<>();
        private double defaultHeatCapacity = 100.0;

        StubThermo heatCapacity(SpeciesId species, double cpJPerMolK)
        {
            heatCapacities.put(species, cpJPerMolK);
            return this;
        }

        StubThermo formationEnthalpy(SpeciesId species, double joulesPerMol)
        {
            formationEnthalpies.put(species, joulesPerMol);
            return this;
        }

        StubThermo defaultHeatCapacity(double cpJPerMolK)
        {
            defaultHeatCapacity = cpJPerMolK;
            return this;
        }

        private double cp(SpeciesId species)
        {
            return heatCapacities.getOrDefault(species, defaultHeatCapacity);
        }

        private double formation(SpeciesId species)
        {
            return formationEnthalpies.getOrDefault(species, 0.0);
        }

        @Override
        public double referenceTemperatureK()
        {
            return REFERENCE_TEMPERATURE_K;
        }

        @Override
        public double molarEnthalpyJPerMol(SpeciesId species, Phase phase, double temperatureK,
                                           double pressurePa)
        {
            return formation(species) + cp(species) * (temperatureK - REFERENCE_TEMPERATURE_K);
        }

        @Override
        public double latentHeatJPerMol(SpeciesId species, Phase from, Phase to, double temperatureK)
        {
            return 0.0;
        }

        @Override
        public double enthalpyJ(Inventory inventory)
        {
            double total = 0.0;
            for (SpeciesId species : inventory.components())
                total += inventory.amount(species)
                        * molarEnthalpyJPerMol(species, inventory.phase(), inventory.temperatureK(),
                        inventory.pressurePa());
            return total;
        }

        @Override
        public double enthalpyFlowW(MaterialStream stream)
        {
            double total = 0.0;
            for (SpeciesId species : stream.components())
                total += stream.molarFlow(species)
                        * molarEnthalpyJPerMol(species, stream.phase(), stream.temperatureK(),
                        stream.pressurePa());
            return total;
        }

        @Override
        public double internalEnergyJ(Inventory inventory)
        {
            return enthalpyJ(inventory);
        }

        @Override
        public double heatCapacityJPerK(Inventory inventory)
        {
            double total = 0.0;
            for (SpeciesId species : inventory.components())
                total += inventory.amount(species) * cp(species);
            return total;
        }

        @Override
        public double dInternalEnergyDt(Collection<MaterialStream> inletStreams,
                                        Collection<MaterialStream> outletStreams,
                                        double externalHeatW, double shaftWorkW)
        {
            double net = 0.0;
            for (MaterialStream stream : inletStreams) net += enthalpyFlowW(stream);
            for (MaterialStream stream : outletStreams) net -= enthalpyFlowW(stream);
            return net + externalHeatW - shaftWorkW;
        }
    }
}
