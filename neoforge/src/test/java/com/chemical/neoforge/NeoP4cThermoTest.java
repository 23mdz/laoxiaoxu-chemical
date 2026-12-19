package com.chemical.neoforge;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi.VleResult;
import com.chemical.core.thermo.impl.IdealEnthalpyService;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import com.chemical.core.thermo.impl.RaoultVleModel;
import com.chemical.core.thermo.impl.SinglePhaseFlashException;
import com.chemical.core.thermo.impl.ThermoDataLoader;
import com.chemical.core.thermo.impl.ThermoProperties;
import com.chemical.core.thermo.impl.VleConvergenceException;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P4c: the ported tier-1 thermodynamics (Antoine, Raoult VLE, Cp/enthalpy,
 * latent heat), the data-driven adapter and the reactor Cp/reaction-heat
 * coupling. Expected VLE numbers are the exact values asserted by the 1.20.1
 * {@code RaoultVleModelTest}/{@code AntoineVaporPressureModelTest}.
 */
class NeoP4cThermoTest
{
    private static final double ATM_PA = 101325.0;
    private static NeoThermo thermo;

    private static synchronized NeoThermo thermo()
    {
        if (thermo == null)
        {
            Map<String, Double> molarMasses = new LinkedHashMap<>();
            for (var substance : NeoTestData.substances().values())
                molarMasses.put(substance.id(), substance.molarMass());
            thermo = NeoThermo.load(ThermoProperties.loadBundled(),
                    json("/data/chemical/azeotropes/water.json"),
                    json("/data/chemical/thermo/builtin.json"),
                    molarMasses);
        }
        return thermo;
    }

    private static JsonObject json(String path)
    {
        InputStream stream = NeoP4cThermoTest.class.getResourceAsStream(path);
        assertNotNull(stream, "resource " + path);
        return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static String text(String path)
    {
        try (InputStream stream = NeoP4cThermoTest.class.getResourceAsStream(path))
        {
            assertNotNull(stream, "resource " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + path, e);
        }
    }

    private static Map<SpeciesId, Double> composition(String first, double firstFraction,
                                                      String second, double secondFraction)
    {
        Map<SpeciesId, Double> map = new LinkedHashMap<>();
        map.put(new SpeciesId(first), firstFraction);
        map.put(new SpeciesId(second), secondFraction);
        return map;
    }

    private static Map<SpeciesId, Double> composition(String species, double fraction)
    {
        Map<SpeciesId, Double> map = new LinkedHashMap<>();
        map.put(new SpeciesId(species), fraction);
        return map;
    }

    private static double sum(Map<SpeciesId, Double> fractions)
    {
        double total = 0.0;
        for (double value : fractions.values()) total += value;
        return total;
    }

    private static NeoThermo syntheticAPlusBT()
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
        return NeoThermo.load(properties, null, null, Map.of());
    }

    // ---------------------------------------------------------------- data ----

    @Test
    void thermoDatasetLoadsFiveSpeciesAndAzeotropes()
    {
        NeoThermo t = thermo();
        assertEquals(5, t.propertyCount());
        assertEquals(List.of("benzene", "ethanol", "ethyl_acetate", "toluene", "water"), t.propertyIds());
        assertEquals(10, t.azeotropes().size());
        assertEquals(13, t.specificHeatRowCount());
        assertEquals(13, t.specificHeatJPerMolK().size(), "every built-in specific-heat row has a molar mass");
        assertTrue(t.azeotropeSubstances().contains("ethanol"));
        assertFalse(t.isEmpty());
    }

    @Test
    void copiedThermoResourcesMatchRootByteForByte()
    {
        for (String relative : List.of(
                "properties/index.json", "properties/water.json", "properties/ethanol.json",
                "properties/ethyl_acetate.json", "properties/benzene.json", "properties/toluene.json",
                "azeotropes/water.json", "thermo/builtin.json"))
        {
            assertEquals(NeoTestData.rootResource("data/chemical/" + relative),
                    text("/data/chemical/" + relative), relative);
        }
    }

    // ------------------------------------------------------------- Antoine ----

    @Test
    void waterAntoineSaturationPressureAtBoilingPoint()
    {
        OptionalDouble psat = thermo().saturationPressurePa("water", 373.15);
        assertTrue(psat.isPresent());
        assertEquals(99750.8585, psat.getAsDouble(), 1.0e-3, "water Psat(373.15 K)");
        // The dataset declares a 3% design tolerance near 1 atm; actual fit deviation is -1.55%.
        assertEquals(ATM_PA, psat.getAsDouble(), ATM_PA * 0.02);
        double ethanol = thermo().saturationPressurePa("ethanol", 351.5).orElseThrow();
        assertEquals(ATM_PA, ethanol, ATM_PA * 0.03, "ethanol Psat(351.5 K)");
        double benzene = thermo().saturationPressurePa("benzene", 353.3).orElseThrow();
        assertEquals(ATM_PA, benzene, ATM_PA * 0.03, "benzene Psat(353.3 K)");
    }

    @Test
    void saturationPressureIsPascalsAndIncreasesMonotonically()
    {
        double waterAt300K = thermo().saturationPressurePa("water", 300.0).orElseThrow();
        assertTrue(waterAt300K > 2_000.0 && waterAt300K < 6_000.0,
                "water Psat(300 K) must be in pascals, got " + waterAt300K);
        double previous = 0.0;
        for (double temperatureK = 280.0; temperatureK <= 370.0; temperatureK += 10.0)
        {
            double current = thermo().saturationPressurePa("water", temperatureK).orElseThrow();
            assertTrue(current > previous, "water Psat must increase at " + temperatureK);
            previous = current;
        }
    }

    @Test
    void outOfRangeSaturationPressureReturnsEmptyAndNeverClamps()
    {
        NeoThermo t = thermo();
        assertTrue(t.saturationPressurePa("water", 255.89).isEmpty());
        assertTrue(t.saturationPressurePa("water", 255.9).isPresent());
        assertTrue(t.saturationPressurePa("water", 373.15).isPresent());
        assertTrue(t.saturationPressurePa("water", 373.65).isPresent());
        assertTrue(t.saturationPressurePa("water", 373.6500001).isEmpty());
        assertTrue(t.saturationPressurePa("ethanol", 292.76).isEmpty());
        assertTrue(t.saturationPressurePa("ethanol", 292.77).isPresent());
        assertTrue(t.saturationPressurePa("water", Double.NaN).isEmpty());
        assertTrue(t.saturationPressurePa("water", 0.0).isEmpty());
        assertTrue(t.saturationPressurePa("water", -5.0).isEmpty());
        assertTrue(t.saturationPressurePa("unobtainium", 300.0).isEmpty());
        assertTrue(t.saturationPressurePa(null, 300.0).isEmpty());
    }

    @Test
    void requireSaturationPressureRejectsOutOfRangeAndMissing()
    {
        MissingThermoDataException range = assertThrows(MissingThermoDataException.class,
                () -> thermo().vaporPressure().requireSaturationPressurePa(new SpeciesId("water"), 373.66));
        assertTrue(range.getMessage().contains("outside the declared validity range"), range.getMessage());
        assertTrue(range.getMessage().contains("refusing to extrapolate"), range.getMessage());
        assertEquals(new SpeciesId("water"), range.species());

        MissingThermoDataException absent = assertThrows(MissingThermoDataException.class,
                () -> thermo().vaporPressure().requireSaturationPressurePa(new SpeciesId("unobtainium"), 300.0));
        assertTrue(absent.getMessage().contains("unobtainium"), absent.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> thermo().vaporPressure().requireSaturationPressurePa(new SpeciesId("water"), Double.NaN));
    }

    // ----------------------------------------------------------- Raoult VLE ----

    @Test
    void pureWaterBubblePointAtReducedPressureMatchesRoot()
    {
        VleResult result = thermo().vleModel().bubblePoint(composition("water", 1.0), 80_000.0);
        assertEquals(366.9318894, result.temperatureK(), 1.0e-3);
        assertEquals(80_000.0, result.pressurePa(), 0.0);
        assertEquals(1.0, result.liquidMoleFractions().get(new SpeciesId("water")), 0.0);
        assertEquals(1.0, result.vapourMoleFractions().get(new SpeciesId("water")), 1.0e-12);
        assertEquals(80_000.0, thermo().saturationPressurePa("water", result.temperatureK()).orElseThrow(), 1.0e-6);
    }

    @Test
    void ethanolWaterBubblePointAtOneAtmosphere()
    {
        double[] liquidEthanol = {0.3, 0.5, 0.7};
        double[] expectedTemperatureK = {364.5580669, 359.9982976, 356.1870911};
        double[] expectedVapourEthanol = {0.4931961, 0.6946983, 0.8417781};
        double previousTemperature = Double.POSITIVE_INFINITY;
        for (int i = 0; i < liquidEthanol.length; i++)
        {
            double xEthanol = liquidEthanol[i];
            VleResult result = thermo().vleModel().bubblePoint(
                    composition("ethanol", xEthanol, "water", 1.0 - xEthanol), ATM_PA);
            assertTrue(result.temperatureK() > 351.5 && result.temperatureK() < 373.15,
                    "bubble point must lie between the pure boiling points: " + result.temperatureK());
            assertEquals(expectedTemperatureK[i], result.temperatureK(), 1.0e-3);
            assertEquals(xEthanol, result.liquidMoleFractions().get(new SpeciesId("ethanol")), 1.0e-12);
            double yEthanol = result.vapourMoleFractions().get(new SpeciesId("ethanol"));
            assertTrue(yEthanol > xEthanol, "ethanol must be enriched in the vapour at " + xEthanol);
            assertEquals(expectedVapourEthanol[i], yEthanol, 1.0e-6);
            assertEquals(1.0, sum(result.vapourMoleFractions()), 1.0e-12);
            assertEquals(1.0, sum(result.liquidMoleFractions()), 1.0e-12);
            assertTrue(result.temperatureK() < previousTemperature, "bubble temperature must fall with more ethanol");
            previousTemperature = result.temperatureK();
        }
    }

    @Test
    void bubbleAndDewAreConsistentRoundTrips()
    {
        RaoultVleModel vle = thermo().vleModel();
        VleResult bubble = vle.bubblePoint(composition("ethanol", 0.3, "water", 0.7), ATM_PA);
        VleResult dew = vle.dewPoint(bubble.vapourMoleFractions(), ATM_PA);
        assertEquals(bubble.temperatureK(), dew.temperatureK(), 1.0e-6);
        assertEquals(0.3, dew.liquidMoleFractions().get(new SpeciesId("ethanol")), 1.0e-6);
        assertEquals(0.7, dew.liquidMoleFractions().get(new SpeciesId("water")), 1.0e-6);

        VleResult binaryDew = vle.dewPoint(composition("ethanol", 0.5, "water", 0.5), ATM_PA);
        assertEquals(364.4143158, binaryDew.temperatureK(), 1.0e-3);
        assertEquals(0.3057337, binaryDew.liquidMoleFractions().get(new SpeciesId("ethanol")), 1.0e-6);
    }

    @Test
    void twoPhaseFlashSatisfiesTheMaterialBalance()
    {
        RaoultVleModel.Flash flash = thermo().vleModel().flashWithFraction(
                composition("ethanol", 0.5, "water", 0.5), 362.0, ATM_PA);
        assertEquals(0.4574371096, flash.vaporFraction(), 1.0e-6);
        VleResult result = flash.result();
        assertEquals(362.0, result.temperatureK(), 0.0);
        assertEquals(0.4074130738, result.liquidMoleFractions().get(new SpeciesId("ethanol")), 1.0e-6);
        assertEquals(0.6098166922, result.vapourMoleFractions().get(new SpeciesId("ethanol")), 1.0e-6);
        double beta = flash.vaporFraction();
        for (SpeciesId species : result.liquidMoleFractions().keySet())
        {
            double blended = beta * result.vapourMoleFractions().get(species)
                    + (1.0 - beta) * result.liquidMoleFractions().get(species);
            assertEquals(0.5, blended, 1.0e-9, "material balance for " + species);
        }
        assertEquals(1.0, sum(result.vapourMoleFractions()), 1.0e-12);
        assertEquals(1.0, sum(result.liquidMoleFractions()), 1.0e-12);
        VleResult plain = thermo().vleModel().flash(composition("ethanol", 0.5, "water", 0.5), 362.0, ATM_PA);
        assertEquals(result.vapourMoleFractions(), plain.vapourMoleFractions());
        assertEquals(result.liquidMoleFractions(), plain.liquidMoleFractions());
    }

    @Test
    void singlePhaseFlashIsReportedInsteadOfInventingASplit()
    {
        RaoultVleModel vle = thermo().vleModel();
        SinglePhaseFlashException subcooled = assertThrows(SinglePhaseFlashException.class,
                () -> vle.flashWithFraction(composition("ethanol", 0.5, "water", 0.5), 340.0, ATM_PA));
        assertEquals(SinglePhaseFlashException.State.SUBCOOLED_LIQUID, subcooled.state());
        assertTrue(subcooled.getMessage().contains("subcooled"), subcooled.getMessage());

        SinglePhaseFlashException superheated = assertThrows(SinglePhaseFlashException.class,
                () -> vle.flashWithFraction(composition("ethanol", 0.5, "water", 0.5), 366.0, ATM_PA));
        assertEquals(SinglePhaseFlashException.State.SUPERHEATED_VAPOUR, superheated.state());
        assertTrue(superheated.getMessage().contains("superheated"), superheated.getMessage());
    }

    @Test
    void vleOutsideDeclaredRangeFailsWithoutExtrapolation()
    {
        RaoultVleModel vle = thermo().vleModel();
        assertThrows(MissingThermoDataException.class,
                () -> vle.flashWithFraction(composition("ethanol", 0.5, "water", 0.5), 380.0, ATM_PA));
        VleConvergenceException unbracketed = assertThrows(VleConvergenceException.class,
                () -> vle.bubblePoint(composition("ethanol", 0.5, "water", 0.5), 500_000.0));
        assertTrue(unbracketed.getMessage().contains("bubble") || unbracketed.getMessage().contains("bracket"),
                unbracketed.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> vle.bubblePoint(composition("ethanol", 0.0, "water", 0.0), ATM_PA));
        assertThrows(IllegalArgumentException.class, () -> vle.bubblePoint(Map.of(), ATM_PA));
    }

    // ------------------------------------------------------- Cp / enthalpy ----

    @Test
    void constantCpSensibleEnthalpyIntegration()
    {
        NeoThermo t = thermo();
        assertEquals(1882.5, t.liquidSensibleEnthalpyJPerMol("water", 323.15), 1.0e-9);
        assertEquals(5647.5, t.liquidSensibleEnthalpyJPerMol("water", 373.15), 1.0e-9);
        IdealEnthalpyService enthalpy = t.enthalpyService();
        assertEquals(298.15, enthalpy.referenceTemperatureK(), 0.0);
        double liquid = enthalpy.molarEnthalpyJPerMol(new SpeciesId("water"), Phase.LIQUID, 323.15, ATM_PA);
        assertEquals(-285830.0 + 1882.5, liquid, 1.0e-9);
        // Out-of-range T fails instead of integrating past the declared Cp range.
        assertThrows(MissingThermoDataException.class,
                () -> t.liquidSensibleEnthalpyJPerMol("water", 380.0));
    }

    @Test
    void aPlusBtSensibleEnthalpyIntegration()
    {
        NeoThermo synthetic = syntheticAPlusBT();
        double expected = 70.0 * (330.0 - 298.15)
                + 0.5 * 0.02 * (330.0 * 330.0 - 298.15 * 298.15);
        assertEquals(expected, synthetic.liquidSensibleEnthalpyJPerMol("synthetic", 330.0), 1.0e-9);
        assertEquals(70.0 + 0.02 * 330.0, synthetic.cpJPerMolK("synthetic", 330.0), 1.0e-12);
        assertTrue(synthetic.cpSource("synthetic", 330.0).startsWith("tier1 properties"));
        assertThrows(MissingThermoDataException.class,
                () -> synthetic.liquidSensibleEnthalpyJPerMol("synthetic", 420.0));
    }

    @Test
    void latentHeatInterpolatesAndRefusesExtrapolation()
    {
        NeoThermo t = thermo();
        assertEquals(43990.0, t.latentHeatJPerMol("water", 298.15).orElseThrow(), 1.0e-9);
        assertEquals(40660.0, t.latentHeatJPerMol("water", 373.15).orElseThrow(), 1.0e-9);
        assertEquals(42880.0, t.latentHeatJPerMol("water", 323.15).orElseThrow(), 1.0e-9);
        assertEquals(41770.0, t.latentHeatJPerMol("water", 348.15).orElseThrow(), 1.0e-9);
        assertEquals(38560.0, t.latentHeatJPerMol("ethanol", 351.5).orElseThrow(), 1.0e-9);
        assertTrue(t.latentHeatJPerMol("water", 298.14).isEmpty());
        assertTrue(t.latentHeatJPerMol("water", 373.16).isEmpty());
        assertTrue(t.latentHeatJPerMol("unobtainium", 323.15).isEmpty());
        IdealEnthalpyService enthalpy = t.enthalpyService();
        assertEquals(42880.0, enthalpy.latentHeatJPerMol(new SpeciesId("water"), Phase.LIQUID, Phase.GAS, 323.15),
                1.0e-9);
        assertEquals(-42880.0, enthalpy.latentHeatJPerMol(new SpeciesId("water"), Phase.GAS, Phase.LIQUID, 323.15),
                1.0e-9);
        assertEquals(0.0, enthalpy.latentHeatJPerMol(new SpeciesId("water"), Phase.LIQUID, Phase.LIQUID, 323.15),
                0.0);
        assertThrows(MissingThermoDataException.class,
                () -> enthalpy.latentHeatJPerMol(new SpeciesId("water"), Phase.LIQUID, Phase.GAS, 280.0));
    }

    @Test
    void gasEnthalpyAddsLatentHeatAndAqueousReusesLiquid()
    {
        IdealEnthalpyService enthalpy = thermo().enthalpyService();
        double liquid = enthalpy.molarEnthalpyJPerMol(new SpeciesId("water"), Phase.LIQUID, 323.15, ATM_PA);
        double gas = enthalpy.molarEnthalpyJPerMol(new SpeciesId("water"), Phase.GAS, 323.15, ATM_PA);
        assertEquals(liquid + 42880.0, gas, 1.0e-9);
        double aqueous = enthalpy.molarEnthalpyJPerMol(new SpeciesId("water"), Phase.AQUEOUS, 323.15, ATM_PA);
        assertEquals(liquid, aqueous, 0.0, "AQUEOUS reuses the tier-1 liquid property set");
        assertThrows(MissingThermoDataException.class, () -> enthalpy.molarEnthalpyJPerMol(
                new SpeciesId("water"), Phase.SOLID, 323.15, ATM_PA));
        assertThrows(MissingThermoDataException.class, () -> enthalpy.molarEnthalpyJPerMol(
                new SpeciesId("unobtainium"), Phase.LIQUID, 323.15, ATM_PA));
    }

    // ------------------------------------------- specific heat / azeotropes ----

    @Test
    void specificHeatTableConvertsWithMolarMassAndFallsBack()
    {
        NeoThermo t = thermo();
        double aceticAcidMass = NeoTestData.substances().get("acetic_acid").molarMass();
        assertEquals(2.05 * aceticAcidMass, t.cpJPerMolK("acetic_acid", 340.0), 1.0e-12);
        assertTrue(t.cpSource("acetic_acid", 340.0).contains("thermo/builtin.json"));
        assertEquals(75.3, t.cpJPerMolK("water", 340.0), 1.0e-12);
        assertTrue(t.cpSource("water", 340.0).startsWith("tier1 properties"));
        // Water's tier-1 Cp range ends at 373.15 K; above it the built-in table is the only source.
        assertEquals(4.18 * NeoTestData.substances().get("water").molarMass(), t.cpJPerMolK("water", 400.0),
                1.0e-12);
        assertTrue(t.cpSource("water", 400.0).contains("thermo/builtin.json"));
        // Ethyl acetate has neither an in-range Cp nor a table row at 400 K: no guessed value.
        assertTrue(Double.isNaN(t.cpJPerMolK("ethyl_acetate", 400.0)));
        assertEquals("none", t.cpSource("ethyl_acetate", 400.0));
        assertTrue(Double.isNaN(t.cpJPerMolK("unobtainium", 340.0)));
        assertTrue(Double.isNaN(t.cpJPerMolK("water", Double.NaN)));
    }

    @Test
    void azeotropeTableIsLoadedAndReported()
    {
        NeoThermo.Azeotrope ethanol = thermo().azeotropes().stream()
                .filter(azeotrope -> azeotrope.substance().equals("ethanol")).findFirst().orElseThrow();
        assertEquals(0.956, ethanol.fraction(), 0.0);
        assertEquals(78.2, ethanol.boilingC(), 0.0);
        NeoThermo.Azeotrope thf = thermo().azeotropes().stream()
                .filter(azeotrope -> azeotrope.substance().equals("thf")).findFirst().orElseThrow();
        assertTrue(thf.source().contains("CRC"), thf.source());
        NeoThermo.Report report = thermo().vleReport("ethanol", 350.0);
        assertTrue(report.ok(), report.lines().toString());
        assertTrue(report.lines().stream().anyMatch(line ->
                line.contains("azeotrope with water: fraction=0.956 boiling=78.2 C")), report.lines().toString());
    }

    @Test
    void malformedThermoTablesAreRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> NeoThermo.parseAzeotropes(
                JsonParser.parseString("{}").getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () -> NeoThermo.parseAzeotropes(
                JsonParser.parseString("{\"azeotropes\":[{\"fraction\":0.5,\"boiling_c\":70.0}]}")
                        .getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () -> NeoThermo.parseAzeotropes(
                JsonParser.parseString("{\"azeotropes\":[{\"substance\":\"x\",\"fraction\":1.5,\"boiling_c\":70.0}]}")
                        .getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () -> NeoThermo.parseSpecificHeat(
                JsonParser.parseString("{\"thermo\":[{\"substance\":\"x\",\"specific_heat_j_per_g_K\":-1.0}]}")
                        .getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () -> NeoThermo.parseSpecificHeat(
                JsonParser.parseString("{\"thermo\":[{\"substance\":\"x\"}]}").getAsJsonObject()));
        assertTrue(NeoThermo.parseAzeotropes(null).isEmpty());
        assertTrue(NeoThermo.parseSpecificHeat(null).isEmpty());
    }

    // ------------------------------------------------------ command reports ----

    @Test
    void missingThermoDataIsNeverGuessed()
    {
        NeoThermo t = thermo();
        NeoThermo.Report missing = t.vleReport("unobtainium", 300.0);
        assertFalse(missing.ok());
        String message = missing.lines().get(0);
        assertTrue(message.contains("no tier-1 thermo data for 'unobtainium'"), message);
        assertTrue(message.contains("refusing to guess"), message);
        assertTrue(message.contains("water"), "the error names the available species: " + message);
        assertFalse(t.binaryVleReport("water", "unobtainium", 300.0).ok());
        assertFalse(t.binaryVleReport("water", "water", 300.0).ok());
        assertTrue(t.saturationPressurePa("unobtainium", 300.0).isEmpty());
        assertTrue(t.latentHeatJPerMol("unobtainium", 300.0).isEmpty());
        assertTrue(Double.isNaN(t.cpJPerMolK("unobtainium", 300.0)));
        assertThrows(MissingThermoDataException.class,
                () -> t.liquidSensibleEnthalpyJPerMol("unobtainium", 300.0));
    }

    @Test
    void vleCommandReportShowsWaterProperties()
    {
        NeoThermo.Report report = thermo().vleReport("water", 373.15);
        assertTrue(report.ok(), report.lines().toString());
        String all = String.join("\n", report.lines());
        assertTrue(all.contains("vle water at T=373.1500 K:"), all);
        assertTrue(all.contains("Psat=99750.85"), all);
        assertTrue(all.contains("valid [255.900, 373.650] K [ESTIMATED]"),
                "the water Antoine extension is flagged ESTIMATED: " + all);
        assertTrue(all.contains("normal boiling point at 101325 Pa"), all);
        assertTrue(all.contains("Cp(l)=75.3000 J/(mol*K)"), all);
        assertTrue(all.contains("H_liq(T)-H_liq(298.15 K)=5647.500 J/mol"), all);
        assertTrue(all.contains("latent heat (liquid->gas)=40660.000 J/mol"), all);
        assertTrue(all.contains("Hf_liq(298.15 K)=-285830.000 J/mol"), all);
    }

    @Test
    void binaryVleCommandReportShowsRaoultResults()
    {
        NeoThermo.Report report = thermo().binaryVleReport("ethanol", "water", 362.0);
        assertTrue(report.ok(), report.lines().toString());
        String all = String.join("\n", report.lines());
        assertTrue(all.contains("binary VLE ethanol/water at T=362.0000 K:"), all);
        assertTrue(all.contains("bubble pressure=109189.978 Pa"), all);
        assertTrue(all.contains("y_ethanol=0.694493"), all);
        assertTrue(all.contains("dew pressure=92668.346 Pa"), all);
        assertTrue(all.contains("bubble point at 101325 Pa: T=359.9983 K"), all);
        assertTrue(all.contains("vapour fraction=0.457437"), all);
    }

    @Test
    void vleCommandRejectsBadArguments()
    {
        NeoThermo t = thermo();
        assertFalse(t.vleReport(null, 300.0).ok());
        assertFalse(t.vleReport("", 300.0).ok());
        assertFalse(t.vleReport("water", 0.0).ok());
        assertFalse(t.vleReport("water", -1.0).ok());
        assertFalse(t.vleReport("water", Double.NaN).ok());
        assertFalse(t.vleReport("water", Double.POSITIVE_INFINITY).ok());
        NeoThermo.Report below = t.vleReport("water", 200.0);
        assertFalse(below.ok());
        String message = below.lines().get(0);
        assertTrue(message.contains("outside the declared validity range"), message);
        assertTrue(message.contains("refusing to extrapolate"), message);
        // An out-of-range Antoine temperature is a failed command, not a clamped value.
        assertFalse(t.vleReport("water", 373.66).ok());
        assertFalse(t.binaryVleReport("ethanol", "water", 380.0).ok());
    }

    // -------------------------------------------------------------- reactor ----

    @Test
    void reactorUsesThermoCpAndReactionHeat()
    {
        NeoReactorEngine engine = NeoReactorEngine.create(NeoTestData.reactions(), NeoTestData.substances());
        assertFalse(engine.hasHeatCapacitySource());
        engine.setHeatCapacitySource(thermo()::cpJPerMolK);
        assertTrue(engine.hasHeatCapacitySource());
        engine.setTemperatureK(340.0);
        engine.chargeFeed(1.0);
        engine.tick(0.05);
        assertEquals(4, engine.lastThermoCpCount(),
                "all four esterification species received a thermo Cp value at 340 K");

        double aceticCp = 2.05 * NeoTestData.substances().get("acetic_acid").molarMass();
        assertEquals(112.3, engine.molarHeatCapacity("ethanol"), 1.0e-12);
        assertEquals(75.3, engine.molarHeatCapacity("water"), 1.0e-12);
        assertEquals(168.9, engine.molarHeatCapacity("ethyl_acetate"), 1.0e-12);
        assertEquals(aceticCp, engine.molarHeatCapacity("acetic_acid"), 1.0e-12);

        double expectedCp = 0.0;
        for (String id : engine.speciesIds())
            expectedCp += engine.moles(id) * engine.molarHeatCapacity(id);
        assertEquals(expectedCp, engine.heatCapacityJPerK(), 1.0e-9,
                "the kernel holdup heat capacity must use the thermo Cp values");
        assertTrue(engine.reactionPowerW() > 0.0,
                "the kernel reports released reaction heat as positive power: " + engine.reactionPowerW());
        assertTrue(engine.temperatureK() > 340.0,
                "reaction heat must raise the vessel temperature: " + engine.temperatureK());
    }

    @Test
    void reactorKeepsDeclaredCpWithoutThermoSource()
    {
        NeoReactorEngine engine = NeoReactorEngine.create(NeoTestData.reactions(), NeoTestData.substances());
        engine.setTemperatureK(340.0);
        engine.chargeFeed(1.0);
        engine.tick(0.05);
        assertEquals(112.1, engine.molarHeatCapacity("ethanol"), 1.0e-12);
        assertEquals(123.4, engine.molarHeatCapacity("acetic_acid"), 1.0e-12);
        assertEquals(170.0, engine.molarHeatCapacity("ethyl_acetate"), 1.0e-12);
        assertEquals(0, engine.lastThermoCpCount());
        assertTrue(engine.hasHeatCapacitySource() == false);
    }

    @Test
    void reactorFallsBackToDeclaredConstantOutsideThermoRange()
    {
        NeoReactorEngine engine = NeoReactorEngine.create(NeoTestData.reactions(), NeoTestData.substances());
        engine.setHeatCapacitySource(thermo()::cpJPerMolK);
        engine.setTemperatureK(400.0);
        engine.chargeFeed(0.2);
        engine.tick(0.05);

        assertEquals(4.18 * NeoTestData.substances().get("water").molarMass(),
                engine.molarHeatCapacity("water"), 1.0e-12, "table Cp above the tier-1 range");
        assertEquals(2.44 * NeoTestData.substances().get("ethanol").molarMass(),
                engine.molarHeatCapacity("ethanol"), 1.0e-12, "table Cp above the tier-1 range");
        assertEquals(2.05 * NeoTestData.substances().get("acetic_acid").molarMass(),
                engine.molarHeatCapacity("acetic_acid"), 1.0e-12, "table Cp");
        assertEquals(170.0, engine.molarHeatCapacity("ethyl_acetate"), 1.0e-12,
                "no in-range property or table row: keep the declared constant, never guess");
    }

    @Test
    void heatCapacitySetterRejectsInvalidValues()
    {
        NeoReactorEngine engine = NeoReactorEngine.create(NeoTestData.reactions(), NeoTestData.substances());
        assertThrows(IllegalArgumentException.class, () -> engine.network().setMolarHeatCapacity(0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> engine.network().setMolarHeatCapacity(0, -1.0));
        assertThrows(IllegalArgumentException.class,
                () -> engine.network().setMolarHeatCapacity(0, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> engine.network().setMolarHeatCapacity(-1, 10.0));
        assertThrows(IllegalArgumentException.class, () -> engine.network().setMolarHeatCapacity(99, 10.0));
    }
}
