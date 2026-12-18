package com.chemical.api;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.Collection;

/**
 * Public, simple {@link MutableMaterialStream} for headless flowsheets
 * (V17.1, acceptance report R-I4).
 *
 * <p>This is a thin, stable facade over Chemical's array-backed stream
 * implementation (constructed through {@link StreamApi#newMaterialStream()}).
 * It stores a molar flow per species plus temperature (K), pressure (Pa) and
 * phase; invalid values (negative/non-finite flows, non-positive temperature,
 * negative pressure, null phase) are rejected rather than clamped. A stream
 * is a flow in mol/s and is never a holdup; use {@link SimpleInventory} for
 * amounts in mol.</p>
 */
public final class SimpleMaterialStream implements MutableMaterialStream
{
    /** Default temperature of a new stream, K. */
    public static final double DEFAULT_TEMPERATURE_K = 298.15;
    /** Default pressure of a new stream, Pa. */
    public static final double DEFAULT_PRESSURE_PA = 101_325.0;

    private final MutableMaterialStream delegate;

    /** Creates an empty stream with the default temperature, pressure and phase. */
    public SimpleMaterialStream()
    {
        this.delegate = StreamApi.newMaterialStream();
    }

    /** Creates an empty stream with pre-seeded component order. */
    public SimpleMaterialStream(Collection<SpeciesId> knownSpecies)
    {
        this.delegate = StreamApi.newMaterialStream(knownSpecies);
    }

    /** Creates a copy of another stream's composition and state. */
    public SimpleMaterialStream(MaterialStream source)
    {
        this.delegate = StreamApi.copyMaterialStream(source);
    }

    @Override
    public SpeciesId speciesAt(int index)
    {
        return delegate.speciesAt(index);
    }

    @Override
    public int componentCount()
    {
        return delegate.componentCount();
    }

    @Override
    public double molarFlow(SpeciesId species)
    {
        return delegate.molarFlow(species);
    }

    @Override
    public double totalMolarFlow()
    {
        return delegate.totalMolarFlow();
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
    public double pressurePa()
    {
        return delegate.pressurePa();
    }

    @Override
    public Phase phase()
    {
        return delegate.phase();
    }

    @Override
    public void setMolarFlow(SpeciesId species, double molPerSecond)
    {
        delegate.setMolarFlow(species, molPerSecond);
    }

    @Override
    public void addMolarFlow(SpeciesId species, double molPerSecond)
    {
        delegate.addMolarFlow(species, molPerSecond);
    }

    @Override
    public void setTemperatureK(double kelvin)
    {
        delegate.setTemperatureK(kelvin);
    }

    @Override
    public void setPressurePa(double pascals)
    {
        delegate.setPressurePa(pascals);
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
