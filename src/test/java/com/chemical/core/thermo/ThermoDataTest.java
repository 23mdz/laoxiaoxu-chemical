package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import com.chemical.core.thermo.impl.ThermoDataLoader;
import com.chemical.core.thermo.impl.ThermoProperties;
import com.chemical.core.thermo.impl.ThermoPropertyData;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThermoDataTest
{
    private static final List<String> REQUIRED_SPECIES =
            List.of("water", "ethanol", "ethyl_acetate", "benzene", "toluene");

    @Test
    void bundledDatasetLoadsRequiredSpeciesWithFullProvenance()
    {
        ThermoProperties properties = ThermoTestFixtures.properties();
        assertEquals(REQUIRED_SPECIES.size(), properties.size());
        for (String id : REQUIRED_SPECIES)
        {
            ThermoPropertyData data = properties.find(new SpeciesId(id)).orElseThrow();
            assertEquals(id, data.species().value());

            ThermoPropertyData.HeatCapacity cp = data.liquidHeatCapacity();
            assertEquals(ThermoPropertyData.CP_UNIT, cp.unit());
            assertTrue(cp.validMinK() > 0.0 && cp.validMaxK() > cp.validMinK(), id + " Cp range");
            assertTrue(cp.validMinK() <= ThermoPropertyData.REFERENCE_TEMPERATURE_K, id + " Cp must cover 298.15 K");
            assertFalse(cp.source().isBlank(), id + " Cp source");
            assertFalse(cp.uncertainty().isBlank(), id + " Cp uncertainty");

            ThermoPropertyData.Antoine antoine = data.antoine();
            assertEquals(ThermoPropertyData.ANTOINE_UNIT, antoine.unit());
            assertTrue(antoine.validMaxK() > antoine.validMinK(), id + " Antoine range");
            assertFalse(antoine.source().isBlank(), id + " Antoine source");
            assertTrue(antoine.estimate(), id + " Antoine is a correlation (estimate flag)");

            ThermoPropertyData.Vaporization vaporization = data.vaporization();
            assertEquals(ThermoPropertyData.VAPORIZATION_UNIT, vaporization.unit());
            assertTrue(vaporization.anchorCount() >= 2, id + " has at least two vaporisation anchors");
            assertTrue(vaporization.validMinK() >= ThermoPropertyData.REFERENCE_TEMPERATURE_K,
                    id + " vaporisation must cover the reference temperature");
            assertFalse(vaporization.source().isBlank(), id + " vaporisation source");

            ThermoPropertyData.Formation formation = data.formation();
            assertEquals(Phase.LIQUID, formation.phase());
            assertEquals(ThermoPropertyData.FORMATION_UNIT, formation.unit());
            assertEquals(ThermoPropertyData.REFERENCE_TEMPERATURE_K, formation.referenceTemperatureK(), 0.0);
            assertFalse(formation.source().isBlank(), id + " formation source");
        }
    }

    @Test
    void waterDataMatchesIndependentlyKnownValues()
    {
        ThermoPropertyData water = ThermoTestFixtures.properties().require(ThermoTestFixtures.WATER);
        assertEquals(75.3, water.liquidHeatCapacity().a(), 1.0e-12);
        assertEquals(4.6543, water.antoine().a(), 1.0e-12);
        assertEquals(1435.264, water.antoine().b(), 1.0e-12);
        assertEquals(-64.848, water.antoine().c(), 1.0e-12);
        assertEquals(43990.0, water.vaporization().anchorLatentHeatJPerMol()[0], 1.0e-12);
        assertEquals(40660.0, water.vaporization().anchorLatentHeatJPerMol()[1], 1.0e-12);
        assertEquals(-285830.0, water.formation().deltaHJPerMol(), 1.0e-12);
    }

    @Test
    void formationEnthalpiesHaveExpectedSignsAndMagnitudes()
    {
        ThermoProperties properties = ThermoTestFixtures.properties();
        assertTrue(properties.require(ThermoTestFixtures.BENZENE).formation().deltaHJPerMol() > 0.0);
        assertTrue(properties.require(ThermoTestFixtures.TOLUENE).formation().deltaHJPerMol() > 0.0);
        assertTrue(properties.require(ThermoTestFixtures.WATER).formation().deltaHJPerMol() < -280_000.0);
        assertTrue(properties.require(ThermoTestFixtures.ETHANOL).formation().deltaHJPerMol() < -270_000.0);
        assertTrue(properties.require(ThermoTestFixtures.ETHYL_ACETATE).formation().deltaHJPerMol() < -470_000.0);
    }

    @Test
    void unknownSpeciesIsAbsentInsteadOfPlaceholder()
    {
        Optional<ThermoPropertyData> absent = ThermoTestFixtures.properties().find(new SpeciesId("unobtainium"));
        assertTrue(absent.isEmpty());
    }

    @Test
    void missingSourceIsRejected()
    {
        JsonObject json = minimalSpecies();
        json.getAsJsonObject("properties").getAsJsonObject("antoine").remove("source");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ThermoDataLoader.parseSpecies(json, "missing-source.json"));
        assertTrue(error.getMessage().contains("source"), error.getMessage());
    }

    @Test
    void missingEstimateFlagIsRejected()
    {
        JsonObject json = minimalSpecies();
        json.getAsJsonObject("properties").getAsJsonObject("vaporization").remove("estimate");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ThermoDataLoader.parseSpecies(json, "missing-estimate.json"));
        assertTrue(error.getMessage().contains("estimate"), error.getMessage());
    }

    @Test
    void wrongUnitIsRejected()
    {
        JsonObject json = minimalSpecies();
        json.getAsJsonObject("properties").getAsJsonObject("liquid_heat_capacity").addProperty("unit", "J/mol");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ThermoDataLoader.parseSpecies(json, "wrong-unit.json"));
        assertTrue(error.getMessage().contains("unit"), error.getMessage());
    }

    @Test
    void invertedValidityRangeIsRejected()
    {
        JsonObject json = minimalSpecies();
        JsonObject cp = json.getAsJsonObject("properties").getAsJsonObject("liquid_heat_capacity");
        cp.addProperty("valid_min_k", 500.0);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ThermoDataLoader.parseSpecies(json, "inverted-range.json"));
        assertTrue(error.getMessage().contains("valid_max_k"), error.getMessage());
    }

    @Test
    void vaporisationRangeMustMatchAnchors()
    {
        JsonObject json = minimalSpecies();
        JsonObject vaporization = json.getAsJsonObject("properties").getAsJsonObject("vaporization");
        vaporization.addProperty("valid_min_k", 240.0);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ThermoDataLoader.parseSpecies(json, "anchor-mismatch.json"));
        assertTrue(error.getMessage().contains("anchor endpoints"), error.getMessage());
    }

    @Test
    void unsupportedCpFormIsRejected()
    {
        JsonObject json = minimalSpecies();
        json.getAsJsonObject("properties").getAsJsonObject("liquid_heat_capacity").addProperty("form", "polynomial");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ThermoDataLoader.parseSpecies(json, "bad-cp-form.json"));
        assertTrue(error.getMessage().contains("unsupported form"), error.getMessage());
    }

    @Test
    void duplicateSpeciesIsRejected()
    {
        ThermoPropertyData data = ThermoDataLoader.parseSpecies(minimalSpecies(), "synthetic.json");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new ThermoProperties(List.of(data, data)));
        assertTrue(error.getMessage().contains("duplicate"), error.getMessage());
    }

    @Test
    void unsupportedSchemaIsRejected()
    {
        JsonObject json = minimalSpecies();
        json.addProperty("schema", 99);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ThermoDataLoader.parseSpecies(json, "future-schema.json"));
        assertTrue(error.getMessage().contains("unsupported schema"), error.getMessage());
    }

    @Test
    void missingSpeciesRequireThrowsExplicitDataException()
    {
        MissingThermoDataException error = assertThrows(MissingThermoDataException.class,
                () -> ThermoTestFixtures.properties().require(new SpeciesId("unobtainium")));
        assertTrue(error.getMessage().contains("unobtainium"), error.getMessage());
    }

    private static JsonObject minimalSpecies()
    {
        return JsonParser.parseString("""
                {
                  "schema": 1,
                  "species": "synthetic",
                  "properties": {
                    "liquid_heat_capacity": {
                      "form": "constant", "a": 70.0, "unit": "J/(mol*K)",
                      "source": "unit-test", "valid_min_k": 250.0, "valid_max_k": 400.0,
                      "confidence": 1.0, "uncertainty": "exact", "estimate": false
                    },
                    "antoine": {
                      "form": "log10(P_bar) = A - B/(C + T_K)",
                      "A": 4.0, "B": 1000.0, "C": -50.0, "unit": "log10(P/bar), T/K",
                      "source": "unit-test", "valid_min_k": 250.0, "valid_max_k": 400.0,
                      "confidence": 1.0, "uncertainty": "exact", "estimate": true
                    },
                    "vaporization": {
                      "form": "linear_between_anchors",
                      "anchors": [
                        {"temperature_k": 250.0, "delta_h_vap_j_per_mol": 30000.0},
                        {"temperature_k": 400.0, "delta_h_vap_j_per_mol": 25000.0}
                      ],
                      "unit": "J/mol", "source": "unit-test",
                      "valid_min_k": 250.0, "valid_max_k": 400.0,
                      "confidence": 1.0, "uncertainty": "exact", "estimate": false
                    },
                    "formation_enthalpy": {
                      "phase": "LIQUID", "reference_temperature_k": 298.15,
                      "delta_h_f_j_per_mol": -100000.0, "unit": "J/mol",
                      "source": "unit-test", "confidence": 1.0,
                      "uncertainty": "exact", "estimate": false
                    }
                  }
                }
                """).getAsJsonObject();
    }
}
