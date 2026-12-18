package com.chemical.neoforge;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V20 P2b: pure-logic tests for the tank/pump/reactor/mantle device line. */
class NeoDeviceLogicTest
{
    @Test
    void pumpMovesFiveMolesPerSecond()
    {
        double moved = 0.0;
        for (int tick = 0; tick < 20; tick++)
            moved += NeoDeviceLogic.pumpTransfer(1000.0, NeoDeviceLogic.PUMP_MOL_PER_TICK);
        assertEquals(5.0, moved, 1e-9);
    }

    @Test
    void pumpNeverMovesMoreThanTankHolds()
    {
        assertEquals(1.0, NeoDeviceLogic.pumpTransfer(1.0, 5.0), 0.0);
        assertEquals(0.0, NeoDeviceLogic.pumpTransfer(0.0, 5.0), 0.0);
    }

    @Test
    void pumpRejectsNegativeAndNonFiniteAmounts()
    {
        assertEquals(0.0, NeoDeviceLogic.pumpTransfer(-1.0, 5.0), 0.0);
        assertEquals(0.0, NeoDeviceLogic.pumpTransfer(10.0, -5.0), 0.0);
        assertEquals(0.0, NeoDeviceLogic.pumpTransfer(Double.NaN, 5.0), 0.0);
        assertEquals(0.0, NeoDeviceLogic.pumpTransfer(10.0, Double.POSITIVE_INFINITY), 0.0);
    }

    @Test
    void tankAddStopsAtCapacity()
    {
        assertEquals(1000.0, NeoDeviceLogic.addTankWater(950.0, 100.0,
                NeoDeviceLogic.TANK_CAPACITY_MOLES), 0.0);
        assertEquals(1000.0, NeoDeviceLogic.addTankWater(1000.0, 100.0,
                NeoDeviceLogic.TANK_CAPACITY_MOLES), 0.0);
        assertEquals(100.0, NeoDeviceLogic.addTankWater(0.0, 100.0,
                NeoDeviceLogic.TANK_CAPACITY_MOLES), 0.0);
    }

    @Test
    void tankRejectsInvalidAndNegativeWater()
    {
        assertEquals(250.0, NeoDeviceLogic.addTankWater(250.0, -100.0, 1000.0), 0.0);
        assertEquals(250.0, NeoDeviceLogic.addTankWater(250.0, Double.NaN, 1000.0), 0.0);
        assertEquals(0.0, NeoDeviceLogic.clampWater(-50.0, 1000.0), 0.0);
        assertEquals(1000.0, NeoDeviceLogic.clampWater(5000.0, 1000.0), 0.0);
    }

    @Test
    void mantleHeatsTowardFourHundredKelvin()
    {
        double temperature = 298.15;
        for (int tick = 0; tick < 200; tick++)
        {
            temperature = NeoDeviceLogic.coolReactor(temperature);
            temperature = NeoDeviceLogic.approach(temperature, NeoDeviceLogic.MANTLE_TARGET_K,
                    NeoDeviceLogic.MANTLE_HEAT_FRACTION);
        }
        assertTrue(temperature > 390.0, "temperature after 10 s should be near 400 K");
        assertTrue(temperature <= NeoDeviceLogic.MANTLE_TARGET_K, "mantle must not overshoot target");
    }

    @Test
    void mantleConvergesWithinFiveKelvinAndNeverOvershoots()
    {
        double temperature = 298.15;
        for (int tick = 0; tick < 1000; tick++)
        {
            temperature = NeoDeviceLogic.coolReactor(temperature);
            temperature = NeoDeviceLogic.approach(temperature, NeoDeviceLogic.MANTLE_TARGET_K,
                    NeoDeviceLogic.MANTLE_HEAT_FRACTION);
        }
        assertTrue(temperature > 395.0 && temperature <= 400.0);
        assertEquals(400.0, NeoDeviceLogic.approach(390.0, 400.0, 1.0), 0.0);
    }

    @Test
    void approachRejectsInvalidFractions()
    {
        assertEquals(350.0, NeoDeviceLogic.approach(350.0, 400.0, 0.0), 0.0);
        assertEquals(350.0, NeoDeviceLogic.approach(350.0, 400.0, Double.NaN), 0.0);
        assertEquals(350.0, NeoDeviceLogic.approach(350.0, 400.0, -1.0), 0.0);
    }

    @Test
    void reactorCoolingStaysUnchanged()
    {
        assertEquals(323.15 + (350.0 - 323.15) * 0.998,
                NeoDeviceLogic.coolReactor(350.0), 1e-12);
        assertEquals(323.15, NeoDeviceLogic.coolReactor(323.15), 1e-12);
    }
}
