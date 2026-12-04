package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.thermo.impl.IdealEnthalpyService;
import com.chemical.core.thermo.impl.RaoultVleModel;
import com.chemical.core.thermo.impl.ThermoProperties;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shared constants and minimal stream/inventory doubles for the thermo tests. */
final class ThermoTestFixtures
{
    static final double ATM_PA = 101325.0;
    static final double WATER_BOILING_POINT_K = 373.15;
    static final double ETHANOL_BOILING_POINT_K = 351.5;
    static final double BENZENE_BOILING_POINT_K = 353.3;
    static final double TOLUENE_BOILING_POINT_K = 383.8;

    static final SpeciesId WATER = new SpeciesId("water");
    static final SpeciesId ETHANOL = new SpeciesId("ethanol");
    static final SpeciesId ETHYL_ACETATE = new SpeciesId("ethyl_acetate");
    static final SpeciesId BENZENE = new SpeciesId("benzene");
    static final SpeciesId TOLUENE = new SpeciesId("toluene");

    private static ThermoProperties bundled;

    private ThermoTestFixtures()
    {
    }

    static synchronized ThermoProperties properties()
    {
        if (bundled == null) bundled = ThermoProperties.loadBundled();
        return bundled;
    }

    static IdealEnthalpyService enthalpyService()
    {
        return new IdealEnthalpyService(properties());
    }

    static RaoultVleModel vleModel()
    {
        return new RaoultVleModel(properties());
    }

    static Map<SpeciesId, Double> composition(SpeciesId first, double firstFraction,
                                              SpeciesId second, double secondFraction)
    {
        Map<SpeciesId, Double> map = new LinkedHashMap<>();
        map.put(first, firstFraction);
        map.put(second, secondFraction);
        return map;
    }

    static Map<SpeciesId, Double> composition(SpeciesId species, double fraction)
    {
        Map<SpeciesId, Double> map = new LinkedHashMap<>();
        map.put(species, fraction);
        return map;
    }

    static TestStream stream(Phase phase, double temperatureK, double pressurePa,
                             Map<SpeciesId, Double> molarFlows)
    {
        return new TestStream(phase, temperatureK, pressurePa, molarFlows);
    }

    static TestInventory inventory(Phase phase, double temperatureK, double pressurePa,
                                   Map<SpeciesId, Double> amounts)
    {
        return new TestInventory(phase, temperatureK, pressurePa, amounts);
    }

    static void assertRelative(double expected, double actual, double relativeTolerance, String message)
    {
        double denominator = Math.abs(expected);
        double tolerance = denominator < 1.0e-12 ? 1.0e-12 : denominator * relativeTolerance;
        assertTrue(Math.abs(actual - expected) <= tolerance,
                message + ": expected " + expected + ", got " + actual + " (tolerance " + tolerance + ")");
    }

    static final class TestStream implements MaterialStream
    {
        private final Map<SpeciesId, Double> flows;
        private final List<SpeciesId> components;
        private final double temperatureK;
        private final double pressurePa;
        private final Phase phase;

        TestStream(Phase phase, double temperatureK, double pressurePa, Map<SpeciesId, Double> flows)
        {
            this.flows = new LinkedHashMap<>(flows);
            this.components = List.copyOf(this.flows.keySet());
            this.temperatureK = temperatureK;
            this.pressurePa = pressurePa;
            this.phase = phase;
        }

        @Override
        public SpeciesId speciesAt(int index)
        {
            return components.get(index);
        }

        @Override
        public int componentCount()
        {
            return components.size();
        }

        @Override
        public double molarFlow(SpeciesId species)
        {
            return flows.getOrDefault(species, 0.0);
        }

        @Override
        public double totalMolarFlow()
        {
            double total = 0.0;
            for (double flow : flows.values()) total += flow;
            return total;
        }

        @Override
        public Collection<SpeciesId> components()
        {
            return components;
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

    static final class TestInventory implements Inventory
    {
        private final Map<SpeciesId, Double> amounts;
        private double temperatureK;
        private double pressurePa;
        private Phase phase;

        TestInventory(Phase phase, double temperatureK, double pressurePa, Map<SpeciesId, Double> amounts)
        {
            this.amounts = new LinkedHashMap<>(amounts);
            this.temperatureK = temperatureK;
            this.pressurePa = pressurePa;
            this.phase = phase;
        }

        @Override
        public double amount(SpeciesId species)
        {
            return amounts.getOrDefault(species, 0.0);
        }

        @Override
        public void add(SpeciesId species, double mol)
        {
            amounts.merge(species, mol, Double::sum);
        }

        @Override
        public double remove(SpeciesId species, double mol)
        {
            double current = amount(species);
            double removed = Math.min(current, mol);
            amounts.put(species, current - removed);
            return removed;
        }

        @Override
        public void setAmount(SpeciesId species, double mol)
        {
            amounts.put(species, mol);
        }

        @Override
        public double totalAmount()
        {
            double total = 0.0;
            for (double amount : amounts.values()) total += amount;
            return total;
        }

        @Override
        public Collection<SpeciesId> components()
        {
            return List.copyOf(amounts.keySet());
        }

        @Override
        public double temperatureK()
        {
            return temperatureK;
        }

        @Override
        public void setTemperatureK(double kelvin)
        {
            temperatureK = kelvin;
        }

        @Override
        public double pressurePa()
        {
            return pressurePa;
        }

        @Override
        public void setPressurePa(double pascals)
        {
            pressurePa = pascals;
        }

        @Override
        public Phase phase()
        {
            return phase;
        }

        @Override
        public void setPhase(Phase phase)
        {
            this.phase = phase;
        }

        @Override
        public void clear()
        {
            amounts.clear();
        }
    }

    static List<SpeciesId> list(SpeciesId... ids)
    {
        return new ArrayList<>(List.of(ids));
    }
}
