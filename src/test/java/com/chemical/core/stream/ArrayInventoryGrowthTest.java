package com.chemical.core.stream;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.impl.ArrayInventory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Regression cover for the array-backed inventory growth path.
 *
 * <p>{@code setAmount} used to read the {@code amount} field before
 * {@code indexOrAdd} had a chance to grow it, so adding a fifth species (the
 * default capacity is four) threw {@code ArrayIndexOutOfBoundsException}. That
 * blocked every continuous CSTR state with more than four components, which is
 * the normal case for a catalysed organic reaction.</p>
 */
class ArrayInventoryGrowthTest
{
    @Test
    void setAmountGrowsPastTheInitialFourSlots()
    {
        ArrayInventory inventory = new ArrayInventory();
        for (int index = 0; index < 9; index++)
            inventory.setAmount(new SpeciesId("species-" + index), index + 1.0);
        assertEquals(9, inventory.components().size());
        for (int index = 0; index < 9; index++)
            assertEquals(index + 1.0, inventory.amount(new SpeciesId("species-" + index)), 1.0e-12);
        assertEquals(45.0, inventory.totalAmount(), 1.0e-12);
    }

    @Test
    void setAmountOverwritesWithoutGrowing()
    {
        ArrayInventory inventory = new ArrayInventory();
        SpeciesId a = new SpeciesId("a");
        SpeciesId b = new SpeciesId("b");
        inventory.setAmount(a, 1.0);
        inventory.setAmount(b, 2.0);
        inventory.setAmount(a, 5.0);
        assertEquals(5.0, inventory.amount(a), 1.0e-12);
        assertEquals(2.0, inventory.amount(b), 1.0e-12);
        assertEquals(2, inventory.components().size());
    }
}
