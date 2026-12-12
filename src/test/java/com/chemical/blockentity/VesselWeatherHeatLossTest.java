package com.chemical.blockentity;

import com.chemical.chemistry.MaterialRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * V6: weather (rain / thunder) multiplies a sky-exposed vessel's environmental
 * heat loss and stacks with the P5.4 insulation block and the V2.2 shell
 * material before the shared clamp.
 *
 * <p>Only the pure contract is exercised: {@link VesselBlockEntity#weatherFactor}
 * (all four rain/thunder combinations) and the combined multiplier. The
 * exposure branch (server level + {@code canSeeSky}) is thin and cannot be
 * asserted without a real level.</p>
 */
class VesselWeatherHeatLossTest
{
    private static final double EPS = 1e-9;

    @BeforeEach
    void loadBundledTable()
    {
        MaterialRegistry.reload();
    }

    @AfterAll
    static void restoreBundledTable()
    {
        MaterialRegistry.reload();
    }

    @Test
    void weatherFactorCoversAllFourRainAndThunderCombinations()
    {
        assertEquals(1.0, VesselBlockEntity.weatherFactor(false, false), EPS,
                "dry weather leaves the heat loss unchanged");
        assertEquals(1.25, VesselBlockEntity.weatherFactor(true, false), EPS,
                "rain multiplies the loss by 1.25");
        assertEquals(1.5, VesselBlockEntity.weatherFactor(false, true), EPS,
                "a thunder flag alone already counts as a storm");
        assertEquals(1.5, VesselBlockEntity.weatherFactor(true, true), EPS,
                "thunder wins over the rain flag (vanilla also reports rain in a storm)");
    }

    @Test
    void weatherStacksWithInsulationAndMaterialThenClamps()
    {
        // glass reference: only the weather changes
        assertEquals(1.25, VesselBlockEntity.environmentHeatLossFactor(false, "beaker", 1.25), EPS);
        // steel 1.8 x thunder 1.5 = 2.7, so the shared clamp stops at 2.0
        assertEquals(2.0, VesselBlockEntity.environmentHeatLossFactor(false, "pump", 1.5), EPS);
        // insulated teflon in rain: 0.5 x 0.9 x 1.25 = 0.5625
        assertEquals(0.5625, VesselBlockEntity.environmentHeatLossFactor(true, "valve", 1.25), EPS);
        // the dry overload is the old two-argument contract
        assertEquals(VesselBlockEntity.environmentHeatLossFactor(false, "beaker"),
                VesselBlockEntity.environmentHeatLossFactor(false, "beaker", 1.0), EPS);
        // a corrupt weather value can never poison the temperature update
        assertEquals(1.0, VesselBlockEntity.clampEnvironmentHeatLossFactor(Double.NaN), EPS);
    }
}
