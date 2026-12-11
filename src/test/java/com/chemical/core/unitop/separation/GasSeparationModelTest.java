package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the competitive Langmuir gas separation model.
 *
 * <p>Feed is 79/21 N2/O2 at 1 bar, 1 mol, 298.15 K on 1 kg of adsorbent with
 * qmax = 1 mol/kg. Affinities are 2e-5 Pa^-1 (N2) and 1e-5 Pa^-1 (O2), so N2
 * is preferentially adsorbed and O2 is enriched in the remaining gas.</p>
 */
class GasSeparationModelTest
{
    private static final SpeciesId N2 = new SpeciesId("nitrogen");
    private static final SpeciesId O2 = new SpeciesId("oxygen");

    private static final double PRESSURE_PA = 100_000.0;
    private static final double TEMPERATURE_K = 298.15;
    private static final double MASS_KG = 1.0;
    private static final double QMAX = 1.0;

    private static GasSeparationModel.Feed feed(double nitrogen, double oxygen)
    {
        Map<SpeciesId, Double> fractions = new LinkedHashMap<>();
        fractions.put(N2, nitrogen);
        fractions.put(O2, oxygen);
        return new GasSeparationModel.Feed(fractions, 1.0, TEMPERATURE_K);
    }

    private static GasSeparationModel.Adsorbent adsorbent(double nitrogenAffinity, double oxygenAffinity)
    {
        Map<SpeciesId, Double> affinity = new LinkedHashMap<>();
        affinity.put(N2, nitrogenAffinity);
        affinity.put(O2, oxygenAffinity);
        return new GasSeparationModel.Adsorbent(QMAX, affinity);
    }

    private static double sum(Map<SpeciesId, Double> values)
    {
        double total = 0.0;
        for (double value : values.values()) total += value;
        return total;
    }

    @Test
    void binaryFeedGasCompositionChangesAfterAdsorption()
    {
        GasSeparationModel.Result result = GasSeparationModel.separate(
                feed(0.79, 0.21), PRESSURE_PA, adsorbent(2.0e-5, 1.0e-5), MASS_KG);

        assertTrue(result.adsorbedMol().get(N2) > result.adsorbedMol().get(O2),
                "N2 has the higher affinity and must adsorb more");
        assertTrue(result.gasMoleFractions().get(O2) > 0.21,
                "O2 must be enriched in the remaining gas, got " + result.gasMoleFractions());
        assertTrue(result.gasMoleFractions().get(N2) < 0.79,
                "N2 must be depleted in the remaining gas, got " + result.gasMoleFractions());
        assertTrue(result.selectivity().get(N2) > result.selectivity().get(O2),
                "selectivity must follow the affinity difference: " + result.selectivity());
        assertEquals(1.0, sum(result.gasMoleFractions()), 1e-12);
    }

    @Test
    void higherAffinityIncreasesUptakeAndSelectivity()
    {
        GasSeparationModel.Result baseline = GasSeparationModel.separate(
                feed(0.79, 0.21), PRESSURE_PA, adsorbent(2.0e-5, 1.0e-5), MASS_KG);
        GasSeparationModel.Result stronger = GasSeparationModel.separate(
                feed(0.79, 0.21), PRESSURE_PA, adsorbent(2.0e-5, 3.0e-5), MASS_KG);

        assertTrue(stronger.adsorbedMol().get(O2) > baseline.adsorbedMol().get(O2),
                "higher O2 affinity must raise its adsorbed amount");
        assertTrue(stronger.selectivity().get(O2) > baseline.selectivity().get(O2),
                "higher O2 affinity must raise its selectivity");
        assertTrue(stronger.selectivity().get(O2) > stronger.selectivity().get(N2),
                "O2 must now be the selectively adsorbed component");
        assertTrue(stronger.gasMoleFractions().get(O2) < baseline.gasMoleFractions().get(O2),
                "the O2 gas fraction must drop when more O2 is adsorbed");
    }

    @Test
    void massIsConservedBetweenGasAndAdsorbedPhases()
    {
        GasSeparationModel.Result result = GasSeparationModel.separate(
                feed(0.79, 0.21), PRESSURE_PA, adsorbent(2.0e-5, 1.0e-5), MASS_KG);

        assertEquals(1.0, sum(result.adsorbedMol()) + sum(result.gasMol()), 1e-12,
                "total feed moles must equal gas plus adsorbed moles");
        assertEquals(0.79, result.adsorbedMol().get(N2) + result.gasMol().get(N2), 1e-12);
        assertEquals(0.21, result.adsorbedMol().get(O2) + result.gasMol().get(O2), 1e-12);
        assertTrue(result.saturation() > 0.0 && result.saturation() <= 1.0,
                "saturation must be a fraction of the capacity, got " + result.saturation());
        assertTrue(result.regenerationEnergyJ() > 0.0,
                "adsorbed gas must require a positive regeneration energy");
    }

    @Test
    void rejectsInvalidCompositionAndParameters()
    {
        Map<SpeciesId, Double> badSum = new LinkedHashMap<>();
        badSum.put(N2, 0.50);
        badSum.put(O2, 0.40);
        assertThrows(IllegalArgumentException.class,
                () -> new GasSeparationModel.Feed(badSum, 1.0, TEMPERATURE_K));

        Map<SpeciesId, Double> negative = new LinkedHashMap<>();
        negative.put(N2, -0.10);
        negative.put(O2, 1.10);
        assertThrows(IllegalArgumentException.class,
                () -> new GasSeparationModel.Feed(negative, 1.0, TEMPERATURE_K));

        assertThrows(IllegalArgumentException.class,
                () -> new GasSeparationModel.Adsorbent(0.0, Map.of(N2, 1.0e-5)));
        assertThrows(IllegalArgumentException.class,
                () -> GasSeparationModel.separate(feed(0.79, 0.21), PRESSURE_PA,
                        adsorbent(1.0e-5, 1.0e-5), 0.0));
    }
}
