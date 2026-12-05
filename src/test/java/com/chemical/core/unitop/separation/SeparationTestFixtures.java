package com.chemical.core.unitop.separation;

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
import com.chemical.core.thermo.impl.IdealEnthalpyService;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import com.chemical.core.thermo.impl.TableHeatCapacityModel;
import com.chemical.core.thermo.impl.ThermoProperties;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shared fixtures/assertions for the P3.5 separation tests. */
final class SeparationTestFixtures
{
    static final double ATM_PA = 101_325.0;
    static final double TEMPERATURE_0C_K = 273.15;
    static final double TEMPERATURE_20C_K = 293.15;
    static final double TEMPERATURE_60C_K = 333.15;
    static final double REFERENCE_TEMPERATURE_K = 298.15;

    static final SpeciesId WATER = new SpeciesId("water");
    static final SpeciesId ETHANOL = new SpeciesId("ethanol");
    static final SpeciesId NACL = new SpeciesId("sodium_chloride");
    static final SpeciesId KNO3 = new SpeciesId("potassium_nitrate");
    static final SpeciesId SUCROSE = new SpeciesId("sucrose");

    static final SpeciesId SOLUTE = new SpeciesId("test-solute");
    static final SpeciesId CARRIER = new SpeciesId("test-carrier");
    static final SpeciesId SOLVENT = new SpeciesId("test-solvent");
    static final SpeciesId SALT = new SpeciesId("test-salt");

    private static ThermoProperties bundledProperties;
    private static IdealEnthalpyService bundledEnthalpy;
    private static TableHeatCapacityModel bundledHeatCapacity;
    private static TableSolubilityModel bundledSolubility;

    private SeparationTestFixtures()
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

    static synchronized TableHeatCapacityModel heatCapacityModel()
    {
        if (bundledHeatCapacity == null) bundledHeatCapacity = new TableHeatCapacityModel(properties());
        return bundledHeatCapacity;
    }

    static synchronized TableSolubilityModel solubilityModel()
    {
        if (bundledSolubility == null) bundledSolubility = TableSolubilityModel.loadBundled();
        return bundledSolubility;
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

    static double moleFraction(MaterialStream stream, SpeciesId species)
    {
        double total = stream.totalMolarFlow();
        if (!(total > 0.0)) return 0.0;
        return stream.molarFlow(species) / total;
    }

    static void assertRelative(double expected, double actual, double relativeTolerance, String message)
    {
        double scale = Math.max(1.0e-12, Math.abs(expected));
        assertTrue(Math.abs(actual - expected) <= relativeTolerance * scale,
                message + ": expected " + expected + ", got " + actual
                        + " (relative tolerance " + relativeTolerance + ")");
    }

    static void assertFlowsEqual(Map<SpeciesId, Double> expected, MaterialStream actual,
                                 double tolerance, String message)
    {
        double expectedTotal = 0.0;
        for (double flow : expected.values()) expectedTotal += flow;
        for (Map.Entry<SpeciesId, Double> entry : expected.entrySet())
        {
            double toleranceForSpecies = Math.max(1.0e-12, tolerance * Math.max(1.0, expectedTotal));
            assertEquals(entry.getValue(), actual.molarFlow(entry.getKey()), toleranceForSpecies,
                    message + ": flow of " + entry.getKey());
        }
        assertEquals(expectedTotal, actual.totalMolarFlow(),
                Math.max(1.0e-12, tolerance * Math.max(1.0, expectedTotal)), message + ": total flow");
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

    /** Mutable test rig: input/output streams, inventory and parameters for one device. */
    static final class Rig
    {
        final ArrayInventory inventory = new ArrayInventory();
        final Map<String, MaterialStream> inputs = new LinkedHashMap<>();
        final Map<String, ArrayMaterialStream> outputs = new LinkedHashMap<>();
        final Map<String, Double> parameters = new LinkedHashMap<>();

        Rig input(String port, ArrayMaterialStream stream)
        {
            inputs.put(port, stream);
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
            return new DeviceContext(device.id(), dtSeconds, new LinkedHashMap<>(inputs),
                    new LinkedHashMap<>(outputs), inventory, new LinkedHashMap<>(parameters));
        }

        void evaluate(FlowDevice device, double dtSeconds) throws DeviceException
        {
            device.evaluate(context(device, dtSeconds));
        }
    }

    /**
     * Stub enthalpy service with explicit per-phase formation enthalpies and
     * heat capacities. Used where the tier-1 ideal service has no solid data:
     * {@code latentHeatJPerMol(species, from, to, T)} is exactly
     * {@code h_to(T) - h_from(T)}.
     */
    static final class StubEnthalpy implements ThermoApi.EnthalpyService
    {
        private final Map<SpeciesId, Double> liquidFormation = new LinkedHashMap<>();
        private final Map<SpeciesId, Double> liquidCp = new LinkedHashMap<>();
        private final Map<SpeciesId, Double> solidFormation = new LinkedHashMap<>();
        private final Map<SpeciesId, Double> solidCp = new LinkedHashMap<>();
        private final Map<SpeciesId, Double> gasFormation = new LinkedHashMap<>();
        private final Map<SpeciesId, Double> gasCp = new LinkedHashMap<>();

        StubEnthalpy liquid(SpeciesId species, double formationJPerMol, double cpJPerMolK)
        {
            liquidFormation.put(species, formationJPerMol);
            liquidCp.put(species, cpJPerMolK);
            return this;
        }

        StubEnthalpy solid(SpeciesId species, double formationJPerMol, double cpJPerMolK)
        {
            solidFormation.put(species, formationJPerMol);
            solidCp.put(species, cpJPerMolK);
            return this;
        }

        StubEnthalpy gas(SpeciesId species, double formationJPerMol, double cpJPerMolK)
        {
            gasFormation.put(species, formationJPerMol);
            gasCp.put(species, cpJPerMolK);
            return this;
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
            Phase normalized = phase == Phase.AQUEOUS ? Phase.LIQUID : phase;
            Map<SpeciesId, Double> formation = switch (normalized)
            {
                case LIQUID -> liquidFormation;
                case SOLID -> solidFormation;
                case GAS -> gasFormation;
                default -> null;
            };
            Map<SpeciesId, Double> capacities = switch (normalized)
            {
                case LIQUID -> liquidCp;
                case SOLID -> solidCp;
                case GAS -> gasCp;
                default -> null;
            };
            if (formation == null || capacities == null || !formation.containsKey(species)
                    || !capacities.containsKey(species))
                throw MissingThermoDataException.of(species, "stub enthalpy", "no " + phase
                        + " enthalpy data at " + temperatureK + " K");
            return formation.get(species) + capacities.get(species) * (temperatureK - REFERENCE_TEMPERATURE_K);
        }

        @Override
        public double latentHeatJPerMol(SpeciesId species, Phase from, Phase to, double temperatureK)
        {
            return molarEnthalpyJPerMol(species, to, temperatureK, ATM_PA)
                    - molarEnthalpyJPerMol(species, from, temperatureK, ATM_PA);
        }

        @Override
        public double enthalpyJ(Inventory inventory)
        {
            double total = 0.0;
            for (SpeciesId species : inventory.components())
            {
                total += inventory.amount(species) * molarEnthalpyJPerMol(species, inventory.phase(),
                        inventory.temperatureK(), inventory.pressurePa());
            }
            return total;
        }

        @Override
        public double enthalpyFlowW(MaterialStream stream)
        {
            double total = 0.0;
            for (SpeciesId species : stream.components())
            {
                total += stream.molarFlow(species) * molarEnthalpyJPerMol(species, stream.phase(),
                        stream.temperatureK(), stream.pressurePa());
            }
            return total;
        }
    }

    /** Stub heat capacity model with one cp per species regardless of phase. */
    static final class StubHeatCapacity implements ThermoApi.HeatCapacityModel
    {
        private final Map<SpeciesId, Double> capacities = new LinkedHashMap<>();

        StubHeatCapacity species(SpeciesId species, double cpJPerMolK)
        {
            capacities.put(species, cpJPerMolK);
            return this;
        }

        @Override
        public OptionalDouble cpJPerMolK(SpeciesId species, Phase phase, double temperatureK)
        {
            Double value = capacities.get(species);
            if (value == null) return OptionalDouble.empty();
            return OptionalDouble.of(value);
        }
    }

    /** Stub crystallisation model with a caller-supplied (possibly faulty) balance. */
    static final class StubCrystallization implements ThermoApi.CrystallizationModel
    {
        @FunctionalInterface
        interface Balance
        {
            ThermoApi.CrystallizationModel.CrystallizationResult crystallize(
                    Map<SpeciesId, Double> feedMoleFractions, double temperatureK, double pressurePa,
                    double feedMoles);
        }

        private final Balance balance;

        StubCrystallization(Balance balance)
        {
            this.balance = balance;
        }

        @Override
        public CrystallizationResult crystallize(Map<SpeciesId, Double> feedMoleFractions,
                                                 double temperatureK, double pressurePa, double feedMoles)
        {
            return balance.crystallize(feedMoleFractions, temperatureK, pressurePa, feedMoles);
        }
    }

    /** Stub dryer model with a caller-supplied (possibly faulty) result. */
    static final class StubDryer implements ThermoApi.DryerModel
    {
        @FunctionalInterface
        interface Drying
        {
            ThermoApi.DryerModel.DryerResult dry(Map<SpeciesId, Double> wetMoles, double inletTemperatureK,
                                                 double pressurePa, double heatDutyW,
                                                 double residenceSeconds);
        }

        private final Drying drying;

        StubDryer(Drying drying)
        {
            this.drying = drying;
        }

        @Override
        public DryerResult dry(Map<SpeciesId, Double> wetMoles, double inletTemperatureK, double pressurePa,
                               double heatDutyW, double residenceSeconds)
        {
            return drying.dry(wetMoles, inletTemperatureK, pressurePa, heatDutyW, residenceSeconds);
        }
    }

    /** A solubility model that always reports "no data". */
    static final class NoSolubilityData implements ThermoApi.SolubilityModel
    {
        @Override
        public OptionalDouble saturatedMoleFraction(SpeciesId solute, double temperatureK,
                                                    Map<SpeciesId, Double> solventMoleFractions)
        {
            return OptionalDouble.empty();
        }
    }
}
