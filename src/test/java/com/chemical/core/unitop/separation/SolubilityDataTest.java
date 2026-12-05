package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

import static com.chemical.core.unitop.separation.SeparationTestFixtures.KNO3;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.NACL;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.SUCROSE;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.WATER;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.solubilityModel;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dataset/loader tests for {@code data/chemical/properties/solubility}: the
 * published mass solubility must be converted exactly, the required provenance
 * must be present, and out-of-range or malformed data must fail explicitly.
 */
class SolubilityDataTest
{
    @Test
    void bundledDatasetHasTheThreeRequiredTables()
    {
        TableSolubilityModel model = solubilityModel();
        SolubilityDataset dataset = model.dataset();
        assertEquals(3, dataset.size(), "NaCl, KNO3 and sucrose tables are bundled");
        assertTrue(dataset.find(NACL, WATER).isPresent(), "sodium chloride table");
        assertTrue(dataset.find(KNO3, WATER).isPresent(), "potassium nitrate table");
        assertTrue(dataset.find(SUCROSE, WATER).isPresent(), "sucrose table");
    }

    @Test
    void everyTableCarriesSourceUnitRangeAndConfidence()
    {
        for (SolubilityDataset.Entry entry : solubilityModel().dataset().entries())
        {
            String where = entry.solute() + " in " + entry.solvent();
            assertEquals(SolubilityDataset.UNIT_GRAMS_PER_100G_SOLVENT, entry.unit(), where + ": unit");
            assertFalse(entry.source().isBlank(), where + ": source");
            assertFalse(entry.uncertainty().isBlank(), where + ": uncertainty");
            assertTrue(entry.confidence() > 0.0 && entry.confidence() <= 1.0, where + ": confidence");
            assertTrue(entry.validMinK() < entry.validMaxK(), where + ": validity range");
            assertTrue(entry.points().size() >= 3, where + ": measured points");
            assertEquals(SolubilityDataset.UNIT_GRAMS_PER_MOL, entry.soluteMolarMass().unit(),
                    where + ": solute molar mass unit");
            assertFalse(entry.soluteMolarMass().source().isBlank(), where + ": solute molar mass source");
            assertFalse(entry.solventMolarMass().source().isBlank(), where + ": solvent molar mass source");
            for (SolubilityDataset.Point point : entry.points())
                assertTrue(point.temperatureK() >= entry.validMinK()
                        && point.temperatureK() <= entry.validMaxK(), where + ": point inside range");
        }
    }

    @Test
    void sodiumChlorideMoleFractionAt20CIsConvertedFromThePublishedValue()
    {
        SolubilityDataset.Entry entry = solubilityModel().dataset().find(NACL, WATER).orElseThrow();
        SolubilityDataset.Point point = entry.points().get(2);
        assertEquals(SeparationTestFixtures.TEMPERATURE_20C_K, point.temperatureK(), 1.0e-12);
        assertEquals(36.0, point.gramsPer100g(), 1.0e-12, "published 20 degC value");

        double expected = expectedMoleFraction(36.0, entry.soluteMolarMass().gramsPerMol(),
                entry.solventMolarMass().gramsPerMol());
        double actual = entry.saturatedMoleFraction(SeparationTestFixtures.TEMPERATURE_20C_K).orElseThrow();
        assertEquals(expected, actual, 1.0e-14, "x = (s/M_s)/(s/M_s + 100/M_w)");
    }

    @Test
    void solubilityMoleFractionIncreasesWithTemperature()
    {
        for (SolubilityDataset.Entry entry : solubilityModel().dataset().entries())
        {
            double cold = entry.saturatedMoleFraction(entry.validMinK()).orElseThrow();
            double middle = entry.saturatedMoleFraction(0.5 * (entry.validMinK() + entry.validMaxK()))
                    .orElseThrow();
            double hot = entry.saturatedMoleFraction(entry.validMaxK()).orElseThrow();
            assertTrue(cold < middle && middle < hot,
                    entry.solute() + " solubility must rise monotonically with temperature, got "
                            + cold + " / " + middle + " / " + hot);
        }
    }

    @Test
    void interpolationUsesThePublishedMassValueLinearly()
    {
        SolubilityDataset.Entry entry = solubilityModel().dataset().find(KNO3, WATER).orElseThrow();
        double midpoint = entry.gramsPer100gAt(298.15).orElseThrow();
        assertEquals(0.5 * (31.6 + 45.8), midpoint, 1.0e-12,
                "30 degC interpolation is linear in the published g/100 g value");
        double expected = expectedMoleFraction(midpoint, entry.soluteMolarMass().gramsPerMol(),
                entry.solventMolarMass().gramsPerMol());
        assertEquals(expected, entry.saturatedMoleFraction(298.15).orElseThrow(), 1.0e-14);
    }

    @Test
    void outOfRangeTemperatureReturnsEmpty()
    {
        SolubilityDataset.Entry entry = solubilityModel().dataset().find(NACL, WATER).orElseThrow();
        assertTrue(entry.saturatedMoleFraction(250.0).isEmpty(), "below the measured window");
        assertTrue(entry.saturatedMoleFraction(400.0).isEmpty(), "above the measured window");
    }

    @Test
    void unknownSolventReturnsEmptyInsteadOfGuessing()
    {
        TableSolubilityModel model = solubilityModel();
        LinkedHashMap<SpeciesId, Double> ethanol = new LinkedHashMap<>();
        ethanol.put(SeparationTestFixtures.ETHANOL, 1.0);
        assertTrue(model.saturatedMoleFraction(NACL, 293.15, ethanol).isEmpty(),
                "no NaCl-ethanol table is bundled");

        LinkedHashMap<SpeciesId, Double> mixed = new LinkedHashMap<>();
        mixed.put(WATER, 0.5);
        mixed.put(SeparationTestFixtures.ETHANOL, 0.5);
        assertTrue(model.saturatedMoleFraction(NACL, 293.15, mixed).isEmpty(),
                "no table covers a mixed solvent");

        LinkedHashMap<SpeciesId, Double> pureWater = new LinkedHashMap<>();
        pureWater.put(WATER, 1.0);
        assertTrue(model.saturatedMoleFraction(NACL, 293.15, pureWater).isPresent());
    }

    @Test
    void unknownSoluteReturnsEmpty()
    {
        assertTrue(solubilityModel().saturatedMoleFractionInPureSolvent(SeparationTestFixtures.SALT, WATER,
                293.15).isEmpty(), "unbundled solute has no table");
        Optional<SolubilityDataset.Entry> entry = solubilityModel().entry(SeparationTestFixtures.SALT, WATER);
        assertTrue(entry.isEmpty(), "unbundled solute has no entry");
    }

    @Test
    void loaderRejectsDeclaredRangeBeyondTheMeasuredPoints()
    {
        JsonObject json = minimalEntryJson();
        json.getAsJsonObject("temperature_range_k").addProperty("min", 250.0);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> SolubilityDataLoader.parseEntry(json, "test.json"));
        assertTrue(exception.getMessage().contains("must lie inside"), exception.getMessage());
    }

    @Test
    void loaderRejectsMissingSource()
    {
        JsonObject json = minimalEntryJson();
        json.remove("source");
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> SolubilityDataLoader.parseEntry(json, "test.json"));
        assertTrue(exception.getMessage().contains("missing string 'source'"), exception.getMessage());
    }

    @Test
    void loaderRejectsWrongUnit()
    {
        JsonObject json = minimalEntryJson();
        json.addProperty("unit", "g/L");
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> SolubilityDataLoader.parseEntry(json, "test.json"));
        assertTrue(exception.getMessage().contains("unit must be"), exception.getMessage());
    }

    @Test
    void loaderRejectsNonAscendingPoints()
    {
        JsonObject json = minimalEntryJson();
        json.getAsJsonArray("points").get(1).getAsJsonObject().addProperty("temperature_k", 270.0);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> SolubilityDataLoader.parseEntry(json, "test.json"));
        assertTrue(exception.getMessage().contains("strictly ascending"), exception.getMessage());
    }

    @Test
    void loaderRejectsTooFewPoints()
    {
        JsonObject json = minimalEntryJson();
        json.getAsJsonArray("points").remove(2);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> SolubilityDataLoader.parseEntry(json, "test.json"));
        assertTrue(exception.getMessage().contains("at least 3"), exception.getMessage());
    }

    @Test
    void loaderReportsMissingReferencedFile()
    {
        JsonObject index = JsonParser.parseString("{\"schema\":1,\"files\":[\"missing.json\"]}").getAsJsonObject();
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> SolubilityDataLoader.load(index, name -> null));
        assertTrue(exception.getMessage().contains("was not found"), exception.getMessage());
    }

    @Test
    void datasetRejectsDuplicateSoluteSolventTables()
    {
        SolubilityDataset.Entry entry = solubilityModel().dataset().find(NACL, WATER).orElseThrow();
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> new SolubilityDataset(List.of(entry, entry)));
        assertTrue(exception.getMessage().contains("duplicate"), exception.getMessage());
    }

    @Test
    void solubilityModelExposesTheBundledEntryForTheCrystalliser()
    {
        Optional<SolubilityDataset.Entry> entry = solubilityModel().entry(KNO3, WATER);
        assertTrue(entry.isPresent());
        assertEquals(KNO3, entry.get().solute());
        assertEquals(WATER, entry.get().solvent());
        assertNotNull(entry.get().source());
        OptionalDouble saturated = entry.get().saturatedMoleFraction(SeparationTestFixtures.TEMPERATURE_60C_K);
        assertTrue(saturated.isPresent());
        assertTrue(saturated.getAsDouble() > 0.1 && saturated.getAsDouble() < 0.2,
                "KNO3 saturated mole fraction at 60 degC is about 0.164");
    }

    private static double expectedMoleFraction(double gramsPer100g, double soluteMolarMass,
                                               double solventMolarMass)
    {
        double soluteMoles = gramsPer100g / soluteMolarMass;
        double solventMoles = 100.0 / solventMolarMass;
        return soluteMoles / (soluteMoles + solventMoles);
    }

    private static JsonObject minimalEntryJson()
    {
        return JsonParser.parseString("""
                {
                  "schema": 1,
                  "solute": "sodium_chloride",
                  "solvent": "water",
                  "property": "solubility_in_water",
                  "unit": "g_solute_per_100g_solvent",
                  "temperature_range_k": {"min": 273.15, "max": 373.15},
                  "molar_masses": {
                    "solute": {"value": 58.44, "unit": "g/mol", "source": "test", "confidence": 0.99,
                               "estimate": false},
                    "solvent": {"value": 18.0153, "unit": "g/mol", "source": "test", "confidence": 0.99,
                                "estimate": false}
                  },
                  "points": [
                    {"temperature_k": 273.15, "value": 35.7},
                    {"temperature_k": 293.15, "value": 36.0},
                    {"temperature_k": 373.15, "value": 39.8}
                  ],
                  "source": "test table",
                  "uncertainty": "test uncertainty",
                  "confidence": 0.85,
                  "estimate": false
                }
                """).getAsJsonObject();
    }
}
