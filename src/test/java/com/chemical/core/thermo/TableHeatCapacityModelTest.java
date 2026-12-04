package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.impl.IdealEnthalpyService;
import com.chemical.core.thermo.impl.TableHeatCapacityModel;
import com.chemical.core.thermo.impl.ThermoDataLoader;
import com.chemical.core.thermo.impl.ThermoProperties;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TableHeatCapacityModelTest
{
    private final TableHeatCapacityModel model =
            new TableHeatCapacityModel(ThermoTestFixtures.properties());

    @Test
    void bundledLiquidHeatCapacitiesAreReturnedInJPerMolK()
    {
        assertEquals(75.3, model.cpJPerMolK(ThermoTestFixtures.WATER, Phase.LIQUID, 298.15).orElseThrow(), 1.0e-12);
        assertEquals(112.3, model.cpJPerMolK(ThermoTestFixtures.ETHANOL, Phase.LIQUID, 300.0).orElseThrow(), 1.0e-12);
        assertEquals(135.7, model.cpJPerMolK(ThermoTestFixtures.BENZENE, Phase.LIQUID, 300.0).orElseThrow(), 1.0e-12);
        assertEquals(157.0, model.cpJPerMolK(ThermoTestFixtures.TOLUENE, Phase.LIQUID, 300.0).orElseThrow(), 1.0e-12);
        assertEquals(168.9, model.cpJPerMolK(ThermoTestFixtures.ETHYL_ACETATE, Phase.LIQUID, 300.0).orElseThrow(), 1.0e-12);
    }

    @Test
    void aqueousUsesTheLiquidTable()
    {
        OptionalDouble aqueous = model.cpJPerMolK(ThermoTestFixtures.WATER, Phase.AQUEOUS, 298.15);
        assertTrue(aqueous.isPresent());
        assertEquals(75.3, aqueous.getAsDouble(), 1.0e-12);
    }

    @Test
    void outOfRangeAndMissingDataReturnEmptyWithoutClamping()
    {
        assertTrue(model.cpJPerMolK(ThermoTestFixtures.WATER, Phase.LIQUID, 373.1500001).isEmpty());
        assertTrue(model.cpJPerMolK(ThermoTestFixtures.WATER, Phase.LIQUID, 250.0).isEmpty());
        assertTrue(model.cpJPerMolK(ThermoTestFixtures.WATER, Phase.GAS, 300.0).isEmpty());
        assertTrue(model.cpJPerMolK(ThermoTestFixtures.WATER, Phase.SOLID, 270.0).isEmpty());
        assertTrue(model.cpJPerMolK(new SpeciesId("unobtainium"), Phase.LIQUID, 300.0).isEmpty());
        assertTrue(model.cpJPerMolK((SpeciesId) null, Phase.LIQUID, 300.0).isEmpty());
        assertTrue(model.cpJPerMolK(ThermoTestFixtures.WATER, null, 300.0).isEmpty());
        assertTrue(model.cpJPerMolK(ThermoTestFixtures.WATER, Phase.LIQUID, Double.NaN).isEmpty());
        assertTrue(model.cpJPerMolK(ThermoTestFixtures.WATER, Phase.LIQUID, -1.0).isEmpty());
    }

    @Test
    void benzeneLiquidTableStartsAboveItsMeltingPoint()
    {
        // 278.64 K is the NIST melting point; the liquid table starts at 278.7 K.
        assertTrue(model.cpJPerMolK(ThermoTestFixtures.BENZENE, Phase.LIQUID, 278.64).isEmpty());
        assertTrue(model.cpJPerMolK(ThermoTestFixtures.BENZENE, Phase.LIQUID, 278.7).isPresent());
    }

    @Test
    void linearHeatCapacityFormIsIntegratedExactly()
    {
        ThermoPropertyDataFixture fixture = aPlusBTFixture();
        OptionalDouble cp = fixture.heatCapacityModel.cpJPerMolK(fixture.species, Phase.LIQUID, 350.0);
        assertTrue(cp.isPresent());
        assertEquals(77.0, cp.getAsDouble(), 1.0e-12);

        double formation = -100000.0;
        double expected = formation + 70.0 * (350.0 - 298.15)
                + 0.5 * 0.02 * (350.0 * 350.0 - 298.15 * 298.15);
        double actual = fixture.enthalpyService.molarEnthalpyJPerMol(fixture.species, Phase.LIQUID, 350.0, 101325.0);
        assertEquals(expected, actual, 1.0e-9);

        double enthalpyDifference = actual
                - fixture.enthalpyService.molarEnthalpyJPerMol(fixture.species, Phase.LIQUID, 298.15, 101325.0);
        assertEquals(expected - formation, enthalpyDifference, 1.0e-9);
        assertFalse(Double.isNaN(enthalpyDifference));
    }

    private static ThermoPropertyDataFixture aPlusBTFixture()
    {
        JsonObject json = JsonParser.parseString("""
                {
                  "schema": 1,
                  "species": "synthetic",
                  "properties": {
                    "liquid_heat_capacity": {
                      "form": "a_plus_bT", "a": 70.0, "b": 0.02, "unit": "J/(mol*K)",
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
        ThermoProperties properties = new ThermoProperties(
                List.of(ThermoDataLoader.parseSpecies(json, "synthetic-cp.json")));
        return new ThermoPropertyDataFixture(new SpeciesId("synthetic"), properties);
    }

    private static final class ThermoPropertyDataFixture
    {
        final SpeciesId species;
        final ThermoProperties properties;
        final TableHeatCapacityModel heatCapacityModel;
        final IdealEnthalpyService enthalpyService;

        ThermoPropertyDataFixture(SpeciesId species, ThermoProperties properties)
        {
            this.species = species;
            this.properties = properties;
            this.heatCapacityModel = new TableHeatCapacityModel(properties);
            this.enthalpyService = new IdealEnthalpyService(properties);
        }
    }
}
