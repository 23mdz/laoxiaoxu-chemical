package com.chemical.core.stream;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.impl.ArrayInventory;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArrayInventoryTest
{
    private static final SpeciesId WATER = new SpeciesId("water");
    private static final SpeciesId ETHANOL = new SpeciesId("ethanol");

    @Test
    void newInventoryIsEmptyWithDefaults()
    {
        ArrayInventory inventory = new ArrayInventory();
        assertEquals(0.0, inventory.totalAmount(), 0.0);
        assertTrue(inventory.components().isEmpty());
        assertEquals(0.0, inventory.amount(WATER), 0.0);
        assertEquals(ArrayInventory.DEFAULT_TEMPERATURE_K, inventory.temperatureK());
        assertEquals(ArrayInventory.DEFAULT_PRESSURE_PA, inventory.pressurePa());
        assertEquals(Phase.LIQUID, inventory.phase());
    }

    @Test
    void addSetAndTotalAmounts()
    {
        ArrayInventory inventory = new ArrayInventory();
        inventory.add(WATER, 2.0);
        inventory.add(WATER, 0.5);
        inventory.setAmount(ETHANOL, 4.0);

        assertEquals(2.5, inventory.amount(WATER), 0.0);
        assertEquals(4.0, inventory.amount(ETHANOL), 0.0);
        assertEquals(6.5, inventory.totalAmount(), 1e-15);
        assertEquals(List.of(WATER, ETHANOL), new ArrayList<>(inventory.components()));

        inventory.setAmount(WATER, 0.0);
        assertEquals(0.0, inventory.amount(WATER), 0.0);
        assertEquals(1, inventory.components().size());
    }

    @Test
    void removeNeverGoesNegativeAndReturnsActuallyRemoved()
    {
        ArrayInventory inventory = new ArrayInventory();
        inventory.add(WATER, 2.0);

        assertEquals(0.75, inventory.remove(WATER, 0.75), 0.0);
        assertEquals(1.25, inventory.amount(WATER), 0.0);
        assertEquals(1.25, inventory.remove(WATER, 100.0), 0.0);
        assertEquals(0.0, inventory.amount(WATER), 0.0);
        assertEquals(0.0, inventory.remove(WATER, 1.0), 0.0);
        assertEquals(0.0, inventory.remove(ETHANOL, 1.0), 0.0);
        assertEquals(0.0, inventory.totalAmount(), 0.0);
    }

    @Test
    void negativeOrNonFiniteAmountsAreRejected()
    {
        ArrayInventory inventory = new ArrayInventory();
        assertThrows(IllegalArgumentException.class, () -> inventory.add(WATER, -1.0));
        assertThrows(IllegalArgumentException.class, () -> inventory.add(WATER, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> inventory.remove(WATER, -1.0));
        assertThrows(IllegalArgumentException.class, () -> inventory.remove(WATER, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> inventory.setAmount(WATER, -1.0));
        assertThrows(IllegalArgumentException.class,
                () -> inventory.setAmount(WATER, Double.POSITIVE_INFINITY));
        assertThrows(NullPointerException.class, () -> inventory.add(null, 1.0));
    }

    @Test
    void temperaturePressureAndPhaseAreValidated()
    {
        ArrayInventory inventory = new ArrayInventory();
        inventory.setTemperatureK(373.15);
        inventory.setPressurePa(250_000.0);
        inventory.setPhase(Phase.GAS);
        assertEquals(373.15, inventory.temperatureK(), 0.0);
        assertEquals(250_000.0, inventory.pressurePa(), 0.0);
        assertEquals(Phase.GAS, inventory.phase());

        assertThrows(IllegalArgumentException.class, () -> inventory.setTemperatureK(0.0));
        assertThrows(IllegalArgumentException.class, () -> inventory.setTemperatureK(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> inventory.setPressurePa(-0.5));
        assertThrows(IllegalArgumentException.class, () -> inventory.setPressurePa(Double.NaN));
        assertThrows(NullPointerException.class, () -> inventory.setPhase(null));
    }

    @Test
    void clearAndCopyFromWork()
    {
        ArrayInventory inventory = new ArrayInventory();
        inventory.add(WATER, 3.0);
        inventory.setTemperatureK(350.0);
        inventory.setPressurePa(120_000.0);

        ArrayInventory copy = new ArrayInventory(inventory);
        assertEquals(3.0, copy.amount(WATER), 0.0);
        assertEquals(350.0, copy.temperatureK(), 0.0);
        assertEquals(120_000.0, copy.pressurePa(), 0.0);

        inventory.clear();
        assertEquals(0.0, inventory.totalAmount(), 0.0);
        assertTrue(inventory.components().isEmpty());
        assertEquals(350.0, inventory.temperatureK(), 0.0);
    }
}
