package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.impl.BinaryPairData;
import com.chemical.core.thermo.impl.BinaryVleDataLoader;
import com.chemical.core.thermo.impl.BinaryVleDataset;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Strict-loader and provenance tests for data/chemical/properties/binary/*.json. */
class BinaryVleDataLoaderTest
{
    @Test
    void bundledDatasetCarriesAllFourPairsWithBothDirectionsAndProvenance()
    {
        BinaryVleDataset dataset = BinaryVleDataLoader.loadBundled();
        assertEquals(4, dataset.size(), "four bundled binary pairs");
        SpeciesId ethanol = new SpeciesId("ethanol");
        SpeciesId water = new SpeciesId("water");
        SpeciesId acetic = new SpeciesId("acetic_acid");
        SpeciesId benzene = new SpeciesId("benzene");
        SpeciesId toluene = new SpeciesId("toluene");
        SpeciesId ethylAcetate = new SpeciesId("ethyl_acetate");

        for (BinaryPairData pair : dataset.pairs())
        {
            assertTrue(pair.alpha() > 0.0 && pair.alpha() <= 1.0, pair.pairLabel() + " alpha");
            assertFalse(pair.source().isBlank(), pair.pairLabel() + " source");
            assertFalse(pair.uncertainty().isBlank(), pair.pairLabel() + " uncertainty");
            assertTrue(pair.confidence() >= 0.0 && pair.confidence() <= 1.0, pair.pairLabel() + " confidence");
            assertFalse(pair.firstToSecond().source().isBlank(), pair.pairLabel() + " forward source");
            assertFalse(pair.secondToFirst().source().isBlank(), pair.pairLabel() + " reverse source");
            assertTrue(pair.validMaxK() > pair.validMinK(), pair.pairLabel() + " validity range");
        }

        assertTrue(dataset.find(ethanol, water).isPresent());
        assertTrue(dataset.find(water, ethanol).isPresent(), "lookup is direction independent");
        assertEquals(dataset.find(ethanol, water).orElseThrow(), dataset.find(water, ethanol).orElseThrow());
        assertTrue(dataset.find(water, acetic).isPresent());
        assertTrue(dataset.find(benzene, toluene).isPresent());
        assertTrue(dataset.find(ethylAcetate, ethanol).isPresent());

        BinaryPairData aromatics = dataset.require(benzene, toluene);
        assertEquals(BinaryPairData.Model.IDEAL, aromatics.model(), "benzene-toluene is the ideal baseline");
        assertEquals(0.0, aromatics.firstToSecond().a(), 0.0);
        assertEquals(0.0, aromatics.secondToFirst().a(), 0.0);

        BinaryPairData alcoholWater = dataset.require(ethanol, water);
        assertEquals(BinaryPairData.Model.NRTL, alcoholWater.model());
        assertEquals(0.3, alcoholWater.alpha(), 0.0, "alpha = 0.3");
        assertTrue(alcoholWater.firstToSecond().b() != alcoholWater.secondToFirst().b(),
                "the two directions are asymmetric");
        assertEquals(11, alcoholWater.fit().pointCount(), "11 fit points, 3 held out");
        assertEquals("fit_in_project", alcoholWater.fit().kind());

        BinaryPairData ester = dataset.require(ethylAcetate, ethanol);
        assertEquals("single_point_calibration", ester.fit().kind());
        assertTrue(ester.estimate());

        BinaryPairData acid = dataset.require(water, acetic);
        assertEquals("provisional_estimate", acid.fit().kind());
        assertTrue(acid.confidence() <= 0.2, "the provisional pair must carry low confidence");
    }

    @Test
    void fitAndValidationAreSeparateObjects()
    {
        BinaryVleDataset dataset = BinaryVleDataLoader.loadBundled();
        List<BinaryVleDataset.ValidationPoint> independent = dataset.independentValidationPoints();
        assertEquals(4, independent.size(), "ethanol-water declares 1 azeotrope + 3 held-out points");
        assertEquals(1, independent.stream()
                .filter(point -> point.kind() == BinaryVleDataset.ValidationPoint.Kind.AZEOTROPE).count());
        assertEquals(3, independent.stream()
                .filter(point -> point.kind() == BinaryVleDataset.ValidationPoint.Kind.VLE_POINT).count());
        for (BinaryVleDataset.ValidationPoint point : independent)
        {
            assertTrue(point.independent(), "independent list must only contain independent points");
            assertTrue(point.temperatureToleranceK() > 0.0);
            assertTrue(point.compositionTolerance() > 0.0);
            assertFalse(point.source().isBlank());
        }
        assertEquals(11, dataset.require(new SpeciesId("ethanol"), new SpeciesId("water")).fit().pointCount(),
                "the azeotrope is not counted as a fit point");

        // The ester pair's azeotrope is a calibration anchor, not independent validation.
        assertEquals(1, dataset.validationPoints().size() - independent.size(),
                "only the ester anchor is declared non-independent");
        assertFalse(dataset.validationPoints().stream()
                .filter(point -> !point.independent())
                .findFirst().orElseThrow().independent());
    }

    @Test
    void energyFormIsConvertedExplicitlyAtLoadTime()
    {
        JsonObject json = ThermoTier2Fixtures.minimalPairJson("water", "ethanol");
        json.getAsJsonObject("directions")
                .add("water->ethanol", energyDirection(2000.0, "water->ethanol"));
        BinaryPairData pair = BinaryVleDataLoader.parsePair(json, "energy-form.json");

        // water is pair[0] -> firstToSecond carries the energy-form direction.
        assertEquals(0.0, pair.firstToSecond().a(), 0.0, "energy form has a = 0");
        assertEquals(2000.0 / ThermoTier2Fixtures.GAS_CONSTANT, pair.firstToSecond().b(), 1.0e-12,
                "b = g / R, converted exactly once in the loader");
    }

    @Test
    void mixingEnergyAndTauFormsIsRejected()
    {
        JsonObject json = ThermoTier2Fixtures.minimalPairJson("water", "ethanol");
        JsonObject direction = json.getAsJsonObject("directions").getAsJsonObject("water->ethanol");
        direction.addProperty("g_ij_j_per_mol", 1500.0);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> BinaryVleDataLoader.parsePair(json, "mixed-form.json"));
        assertTrue(error.getMessage().contains("never both"), error.getMessage());
    }

    @Test
    void missingDirectionIsRejected()
    {
        JsonObject json = ThermoTier2Fixtures.minimalPairJson("water", "ethanol");
        json.getAsJsonObject("directions").remove("ethanol->water");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> BinaryVleDataLoader.parsePair(json, "missing-direction.json"));
        assertTrue(error.getMessage().contains("ethanol->water"), error.getMessage());
    }

    @Test
    void invalidAlphaRangeAndInvertedTemperatureRangeAreRejected()
    {
        JsonObject badAlpha = ThermoTier2Fixtures.minimalPairJson("water", "ethanol");
        badAlpha.addProperty("alpha", 1.5);
        assertThrows(IllegalArgumentException.class,
                () -> BinaryVleDataLoader.parsePair(badAlpha, "bad-alpha.json"));

        JsonObject inverted = ThermoTier2Fixtures.minimalPairJson("water", "ethanol");
        inverted.getAsJsonObject("temperature_range_k").addProperty("min", 500.0);
        assertThrows(IllegalArgumentException.class,
                () -> BinaryVleDataLoader.parsePair(inverted, "inverted-range.json"));
    }

    @Test
    void wrongUnitAndMissingProvenanceAreRejected()
    {
        JsonObject wrongUnit = ThermoTier2Fixtures.minimalPairJson("water", "ethanol");
        wrongUnit.getAsJsonObject("units").addProperty("b", "J/mol");
        IllegalArgumentException unitError = assertThrows(IllegalArgumentException.class,
                () -> BinaryVleDataLoader.parsePair(wrongUnit, "wrong-unit.json"));
        assertTrue(unitError.getMessage().contains("units.b"), unitError.getMessage());

        JsonObject noDirectionSource = ThermoTier2Fixtures.minimalPairJson("water", "ethanol");
        noDirectionSource.getAsJsonObject("directions").getAsJsonObject("water->ethanol").remove("source");
        assertThrows(IllegalArgumentException.class,
                () -> BinaryVleDataLoader.parsePair(noDirectionSource, "missing-source.json"));

        JsonObject noFit = ThermoTier2Fixtures.minimalPairJson("water", "ethanol");
        noFit.remove("fit");
        assertThrows(IllegalArgumentException.class,
                () -> BinaryVleDataLoader.parsePair(noFit, "missing-fit.json"));
    }

    @Test
    void idealPairWithNonZeroTauIsRejected()
    {
        JsonObject json = ThermoTier2Fixtures.minimalPairJson("benzene", "toluene");
        json.addProperty("model", "ideal");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> BinaryVleDataLoader.parsePair(json, "ideal-nonzero.json"));
        assertTrue(error.getMessage().contains("tau = 0"), error.getMessage());
    }

    @Test
    void duplicatePairInOneDatasetIsRejected()
    {
        JsonObject json = ThermoTier2Fixtures.minimalPairJson("water", "ethanol");
        String indexText = """
                {"schema": 1, "files": ["a.json", "b.json"]}
                """;
        JsonObject index = JsonParser.parseString(indexText).getAsJsonObject();
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> BinaryVleDataLoader.load(index, name -> json));
        assertTrue(error.getMessage().contains("duplicate"), error.getMessage());
    }

    private static JsonObject energyDirection(double gJPerMol, String ignored)
    {
        return JsonParser.parseString("""
                {"g_ij_j_per_mol": %s, "source": "unit-test", "uncertainty": "exact", "confidence": 1.0}
                """.formatted(gJPerMol)).getAsJsonObject();
    }
}
