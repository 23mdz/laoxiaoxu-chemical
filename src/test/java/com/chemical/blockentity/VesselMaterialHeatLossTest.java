package com.chemical.blockentity;

import com.chemical.chemistry.MaterialRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V2.2: the shell material's conductivity factor multiplies the vessel's
 * environmental heat loss and stacks with the P5.4 polymer-insulation block.
 *
 * <p>Only the pure parts of {@link VesselBlockEntity} are exercised (no level,
 * no server tick): the combined/clamped multiplier, the continuous ODE
 * boundary correction and one legacy exponential cooling step. That keeps the
 * whole material-thermal contract assertable in a plain JUnit JVM.</p>
 */
class VesselMaterialHeatLossTest
{
    private static final double EPS = 1e-9;
    /** {@code VesselBlockEntity.coolingRate()} base with no condenser attached. */
    private static final double BASE_COOLING_RATE = 0.05;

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
    void combinedMultiplierStacksInsulationAndShellMaterial()
    {
        // glass reference: no material change
        assertEquals(1.0, VesselBlockEntity.environmentHeatLossFactor(false, "beaker"), EPS);
        // steel loses 1.8x, teflon 0.9x, ceramic 1.1x (apparatus ids from materials.json)
        assertEquals(1.8, VesselBlockEntity.environmentHeatLossFactor(false, "pump"), EPS);
        assertEquals(0.9, VesselBlockEntity.environmentHeatLossFactor(false, "valve"), EPS);
        assertEquals(1.1, VesselBlockEntity.environmentHeatLossFactor(false, "mortar"), EPS);
        // the P5.4 insulation block is a second multiplier on the same product
        assertEquals(0.5, VesselBlockEntity.environmentHeatLossFactor(true, "beaker"), EPS);
        assertEquals(0.45, VesselBlockEntity.environmentHeatLossFactor(true, "valve"), EPS);
        assertEquals(0.9, VesselBlockEntity.environmentHeatLossFactor(true, "pump"), EPS);
        assertEquals(0.55, VesselBlockEntity.environmentHeatLossFactor(true, "mortar"), EPS);
    }

    @Test
    void combinedMultiplierIsClampedToQuarterAndTwo()
    {
        assertEquals(0.25, VesselBlockEntity.MIN_ENVIRONMENT_HEAT_LOSS_FACTOR, EPS);
        assertEquals(2.0, VesselBlockEntity.MAX_ENVIRONMENT_HEAT_LOSS_FACTOR, EPS);
        assertEquals(0.25, VesselBlockEntity.clampEnvironmentHeatLossFactor(0.01), EPS,
                "below the floor the multiplier stops at 0.25");
        assertEquals(2.0, VesselBlockEntity.clampEnvironmentHeatLossFactor(3.5), EPS,
                "above the ceiling the multiplier stops at 2.0");
        assertEquals(1.0, VesselBlockEntity.clampEnvironmentHeatLossFactor(Double.NaN), EPS,
                "a corrupt factor falls back to the glass reference");
        assertEquals(0.45, VesselBlockEntity.clampEnvironmentHeatLossFactor(0.45), EPS,
                "an in-range product is not altered");
        // every real material x insulation combination stays inside the clamp
        for (String apparatus : new String[] {"beaker", "pump", "valve", "mortar"})
        {
            for (boolean adjacent : new boolean[] {false, true})
            {
                double factor = VesselBlockEntity.environmentHeatLossFactor(adjacent, apparatus);
                assertTrue(factor >= VesselBlockEntity.MIN_ENVIRONMENT_HEAT_LOSS_FACTOR
                                && factor <= VesselBlockEntity.MAX_ENVIRONMENT_HEAT_LOSS_FACTOR,
                        "combined factor out of clamp for " + apparatus + "/" + adjacent);
            }
        }
    }

    @Test
    void glassAndSteelCoolFromSixtyToFortyCAtDifferentTickCounts()
    {
        int glassTicks = ticksToFortyCelsius("beaker");
        int steelTicks = ticksToFortyCelsius("pump");

        // 60 -> 40 C: 40 x 0.95^n < 20 needs 14 ticks for glass, 8 for steel (0.91^n).
        assertEquals(14, glassTicks, "glass reference cooling 60 -> 40 C");
        assertEquals(8, steelTicks, "steel loses heat 1.8x faster, so it reaches 40 C sooner");
        assertTrue(steelTicks < glassTicks,
                "low-conductivity materials must keep a vessel warm longer than steel");
    }

    @Test
    void odeBoundaryPathScalesTheAmbientLossByTheCombinedFactor()
    {
        double capacity = 1000.0; // J/K: arbitrary, the correction is linear in 1/C
        double glass = VesselBlockEntity.thermalAmbientLossCorrectionC(60.0,
                VesselBlockEntity.environmentHeatLossFactor(false, "beaker"), capacity);
        double steel = VesselBlockEntity.thermalAmbientLossCorrectionC(60.0,
                VesselBlockEntity.environmentHeatLossFactor(false, "pump"), capacity);
        double insulatedSteel = VesselBlockEntity.thermalAmbientLossCorrectionC(60.0,
                VesselBlockEntity.environmentHeatLossFactor(true, "pump"), capacity);

        assertEquals(0.0, glass, EPS, "the ODE boundary correction is zero at the glass reference");
        // (1 - 1.8) x 1.5 W/K x 40 K x 0.05 s / 1000 J/K = -0.0024 C per tick
        assertEquals(-0.0024, steel, 1e-12, "steel removes extra ambient energy each tick");
        // insulated steel: 0.5 x 1.8 = 0.9 -> (1 - 0.9) x 3.0 / 1000 = +0.0003 C per tick
        assertEquals(0.0003, insulatedSteel, 1e-12, "insulation cancels part of the steel loss");
        assertTrue(steel < glass && glass < insulatedSteel,
                "the ODE boundary path must use the same combined multiplier as the simple path");
    }

    /** Runs the pure legacy cooling step (target 20 C) until the temperature reaches 40 C. */
    private static int ticksToFortyCelsius(String apparatusId)
    {
        double factor = VesselBlockEntity.environmentHeatLossFactor(false, apparatusId);
        double temperature = 60.0;
        int ticks = 0;
        while (temperature > 40.0 && ticks < 200)
        {
            temperature = VesselBlockEntity.simpleCoolingStep(temperature,
                    VesselBlockEntity.ROOM_TEMPERATURE, BASE_COOLING_RATE, factor);
            ticks++;
        }
        return ticks;
    }
}
