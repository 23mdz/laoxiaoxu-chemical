package com.chemical.container;

/**
 * Pump tank: the cooling pump is a water-only device. Any attempt to insert a
 * different substance is rejected by returning the whole amount as leftover.
 */
public class WaterTank extends SimpleChemicalContainer
{
    public WaterTank(int capacity)
    {
        super(capacity);
    }

    @Override
    public double insert(String substanceId, double grams)
    {
        if (!"water".equals(substanceId)) return grams;
        return super.insert(substanceId, grams);
    }
}
