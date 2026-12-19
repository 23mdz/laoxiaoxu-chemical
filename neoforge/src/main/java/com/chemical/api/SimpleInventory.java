package com.chemical.api;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi;
import com.chemical.core.stream.StreamApi.Inventory;

import java.util.Collection;

/**
 * Public, simple {@link Inventory} for headless flowsheets (V17.1,
 * acceptance report R-I4).
 *
 * <p>This is a thin, stable facade over Chemical's array-backed inventory
 * implementation (constructed through {@link StreamApi#newInventory()}). It
 * holds amounts in mol (never a flow) plus temperature (K), pressure (Pa) and
 * phase. Negative or non-finite amounts are rejected; {@link #remove} never
 * goes below zero and returns the amount actually removed.</p>
 */
public final class SimpleInventory implements Inventory
{
    /** Default holdup temperature, K. */
    public static final double DEFAULT_TEMPERATURE_K = 298.15;
    /** Default holdup pressure, Pa. */
    public static final double DEFAULT_PRESSURE_PA = 101_325.0;

    private final Inventory delegate;

    /** Creates an empty inventory with the default state. */
    public SimpleInventory()
    {
        this.delegate = StreamApi.newInventory();
    }

    /** Creates an empty inventory with pre-seeded component order. */
    public SimpleInventory(Collection<SpeciesId> knownSpecies)
    {
        this.delegate = StreamApi.newInventory(knownSpecies);
    }

    /** Creates a copy of another inventory's amounts and state. */
    public SimpleInventory(Inventory source)
    {
        this.delegate = StreamApi.copyInventory(source);
    }

    @Override
    public double amount(SpeciesId species)
    {
        return delegate.amount(species);
    }

    @Override
    public void add(SpeciesId species, double mol)
    {
        delegate.add(species, mol);
    }

    @Override
    public double remove(SpeciesId species, double mol)
    {
        return delegate.remove(species, mol);
    }

    @Override
    public void setAmount(SpeciesId species, double mol)
    {
        delegate.setAmount(species, mol);
    }

    @Override
    public double totalAmount()
    {
        return delegate.totalAmount();
    }

    @Override
    public Collection<SpeciesId> components()
    {
        return delegate.components();
    }

    @Override
    public double temperatureK()
    {
        return delegate.temperatureK();
    }

    @Override
    public void setTemperatureK(double kelvin)
    {
        delegate.setTemperatureK(kelvin);
    }

    @Override
    public double pressurePa()
    {
        return delegate.pressurePa();
    }

    @Override
    public void setPressurePa(double pascals)
    {
        delegate.setPressurePa(pascals);
    }

    @Override
    public Phase phase()
    {
        return delegate.phase();
    }

    @Override
    public void setPhase(Phase phase)
    {
        delegate.setPhase(phase);
    }

    @Override
    public void clear()
    {
        delegate.clear();
    }
}
