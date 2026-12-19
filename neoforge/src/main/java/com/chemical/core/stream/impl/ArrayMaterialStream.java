package com.chemical.core.stream.impl;

import com.chemical.core.Units;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;

/**
 * Array-backed {@link MutableMaterialStream}: a dense growable species vector
 * plus scalar temperature (K), pressure (Pa) and phase.
 *
 * <p>Reads ({@link #molarFlow}, {@link #totalMolarFlow}, temperature, pressure,
 * phase) never allocate. {@link #components()} returns a stable, allocation-free
 * view; only constructing its iterator allocates. Composition mutations grow the
 * internal arrays on demand, so a stream can be used before the species set is
 * known (important for the flowsheet solver's first pass).</p>
 *
 * <p>Invalid values are rejected, never clamped: negative/non-finite flows,
 * non-positive temperatures, negative/non-finite pressures and null phases all
 * throw {@link IllegalArgumentException}.</p>
 */
public final class ArrayMaterialStream implements MutableMaterialStream
{
    /** Default stream temperature: 298.15 K. */
    public static final double DEFAULT_TEMPERATURE_K = 298.15;
    /** Default stream pressure: 101325 Pa. */
    public static final double DEFAULT_PRESSURE_PA = 101_325.0;

    private static final int INITIAL_CAPACITY = 4;

    private SpeciesId[] species = new SpeciesId[INITIAL_CAPACITY];
    private double[] molarFlow = new double[INITIAL_CAPACITY];
    private int size;

    private double temperatureK = DEFAULT_TEMPERATURE_K;
    private double pressurePa = DEFAULT_PRESSURE_PA;
    private Phase phase = Phase.LIQUID;

    private final ComponentView componentView = new ComponentView();

    public ArrayMaterialStream()
    {
    }

    /** Pre-seeds the species slots with zero flow, keeping a stable order. */
    public ArrayMaterialStream(Collection<SpeciesId> knownSpecies)
    {
        if (knownSpecies == null) throw new IllegalArgumentException("knownSpecies must not be null");
        for (SpeciesId id : knownSpecies) indexOrAdd(Objects.requireNonNull(id, "species id"));
    }

    /** Copy of composition and state of another stream. */
    public ArrayMaterialStream(MaterialStream source)
    {
        copyFrom(source);
    }

    private int indexOf(SpeciesId id)
    {
        for (int i = 0; i < size; i++)
        {
            if (species[i].equals(id)) return i;
        }
        return -1;
    }

    private int indexOrAdd(SpeciesId id)
    {
        int existing = indexOf(id);
        if (existing >= 0) return existing;
        if (size == species.length) grow();
        species[size] = id;
        molarFlow[size] = 0.0;
        return size++;
    }

    private void grow()
    {
        int capacity = species.length * 2;
        species = Arrays.copyOf(species, capacity);
        molarFlow = Arrays.copyOf(molarFlow, capacity);
    }

    private static double requireFlow(double molPerSecond, String what)
    {
        Units.requireFinite(molPerSecond, what);
        if (molPerSecond < 0.0)
            throw new IllegalArgumentException(what + " must be >= 0, got " + molPerSecond);
        return molPerSecond;
    }

    @Override
    public SpeciesId speciesAt(int index)
    {
        if (index < 0 || index >= size)
            throw new IndexOutOfBoundsException("species index " + index + " outside 0.." + (size - 1));
        return species[index];
    }

    @Override
    public int componentCount()
    {
        return size;
    }

    @Override
    public double molarFlow(SpeciesId id)
    {
        Objects.requireNonNull(id, "species");
        int index = indexOf(id);
        return index < 0 ? 0.0 : molarFlow[index];
    }

    @Override
    public double totalMolarFlow()
    {
        double total = 0.0;
        for (int i = 0; i < size; i++) total += molarFlow[i];
        return total;
    }

    @Override
    public Collection<SpeciesId> components()
    {
        return componentView;
    }

    @Override
    public double temperatureK()
    {
        return temperatureK;
    }

    @Override
    public double pressurePa()
    {
        return pressurePa;
    }

    @Override
    public Phase phase()
    {
        return phase;
    }

    @Override
    public void setMolarFlow(SpeciesId id, double molPerSecond)
    {
        Objects.requireNonNull(id, "species");
        requireFlow(molPerSecond, "molar flow");
        if (molPerSecond == 0.0)
        {
            int index = indexOf(id);
            if (index >= 0) molarFlow[index] = 0.0;
            return;
        }
        // resolve the slot first: indexOrAdd grows the arrays, and reading the
        // molarFlow field before the call would keep pointing at the old array
        int index = indexOrAdd(id);
        molarFlow[index] = molPerSecond;
    }

    @Override
    public void addMolarFlow(SpeciesId id, double molPerSecond)
    {
        Objects.requireNonNull(id, "species");
        Units.requireFinite(molPerSecond, "molar flow delta");
        if (molPerSecond == 0.0) return;
        int index = indexOf(id);
        if (index < 0)
        {
            if (molPerSecond < 0.0)
                throw new IllegalArgumentException("resulting molar flow would be negative");
            setMolarFlow(id, molPerSecond);
            return;
        }
        double updated = molarFlow[index] + molPerSecond;
        Units.requireFinite(updated, "molar flow");
        if (updated < 0.0)
            throw new IllegalArgumentException("resulting molar flow must be >= 0, got " + updated);
        molarFlow[index] = updated;
    }

    @Override
    public void setTemperatureK(double kelvin)
    {
        temperatureK = Units.requireKelvin(kelvin, "stream temperature");
    }

    @Override
    public void setPressurePa(double pascals)
    {
        Units.requireFinite(pascals, "stream pressure");
        if (pascals < 0.0)
            throw new IllegalArgumentException("stream pressure must be >= 0 Pa, got " + pascals);
        pressurePa = pascals;
    }

    @Override
    public void setPhase(Phase phase)
    {
        this.phase = Objects.requireNonNull(phase, "phase");
    }

    /**
     * Zeroes every component flow but keeps the known species slots and the
     * current T/P/phase, so a stream can be reused for the next solve pass.
     */
    @Override
    public void clear()
    {
        Arrays.fill(molarFlow, 0.0);
    }

    /** Copies the non-zero composition and fluid state from {@code source}. */
    public void copyFrom(MaterialStream source)
    {
        Objects.requireNonNull(source, "source stream");
        clear();
        for (SpeciesId id : source.components())
        {
            double flow = source.molarFlow(id);
            if (flow != 0.0) setMolarFlow(id, flow);
        }
        setTemperatureK(source.temperatureK());
        setPressurePa(source.pressurePa());
        setPhase(source.phase());
    }

    /** Copies the full state (composition + T/P/phase) without touching the species slots. */
    public void copyStateFrom(MaterialStream source)
    {
        copyFrom(source);
    }

    @Override
    public String toString()
    {
        StringBuilder builder = new StringBuilder("ArrayMaterialStream{");
        for (int i = 0; i < size; i++)
        {
            if (i > 0) builder.append(", ");
            builder.append(species[i]).append('=').append(molarFlow[i]).append(" mol/s");
        }
        return builder.append(", T=").append(temperatureK)
                .append(" K, P=").append(pressurePa)
                .append(" Pa, phase=").append(phase)
                .append('}').toString();
    }

    /** Live read-only view of the non-zero composition in stable slot order. */
    private final class ComponentView implements Collection<SpeciesId>
    {
        @Override
        public Iterator<SpeciesId> iterator()
        {
            return new Iterator<>()
            {
                private int cursor = -1;
                private int next = advance();

                private int advance()
                {
                    int candidate = cursor + 1;
                    while (candidate < size && molarFlow[candidate] == 0.0) candidate++;
                    return candidate;
                }

                @Override
                public boolean hasNext()
                {
                    return next < size;
                }

                @Override
                public SpeciesId next()
                {
                    if (next >= size) throw new NoSuchElementException();
                    cursor = next;
                    SpeciesId id = species[cursor];
                    next = advance();
                    return id;
                }
            };
        }

        @Override
        public int size()
        {
            int count = 0;
            for (int i = 0; i < size; i++)
            {
                if (molarFlow[i] != 0.0) count++;
            }
            return count;
        }

        @Override
        public boolean isEmpty()
        {
            for (int i = 0; i < size; i++)
            {
                if (molarFlow[i] != 0.0) return false;
            }
            return true;
        }

        @Override
        public boolean contains(Object o)
        {
            return o instanceof SpeciesId id && molarFlow(id) != 0.0;
        }

        @Override
        public Object[] toArray()
        {
            Object[] array = new Object[size()];
            int at = 0;
            for (int i = 0; i < size; i++)
            {
                if (molarFlow[i] != 0.0) array[at++] = species[i];
            }
            return array;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T[] toArray(T[] array)
        {
            int count = size();
            T[] target = array.length >= count ? array : (T[]) java.lang.reflect.Array.newInstance(
                    array.getClass().getComponentType(), count);
            int at = 0;
            for (int i = 0; i < size; i++)
            {
                if (molarFlow[i] != 0.0) target[at++] = (T) species[i];
            }
            if (target.length > count) target[count] = null;
            return target;
        }

        @Override
        public boolean add(SpeciesId id)
        {
            throw new UnsupportedOperationException("read-only view");
        }

        @Override
        public boolean remove(Object o)
        {
            throw new UnsupportedOperationException("read-only view");
        }

        @Override
        public boolean containsAll(Collection<?> collection)
        {
            for (Object element : collection)
            {
                if (!contains(element)) return false;
            }
            return true;
        }

        @Override
        public boolean addAll(Collection<? extends SpeciesId> collection)
        {
            throw new UnsupportedOperationException("read-only view");
        }

        @Override
        public boolean removeAll(Collection<?> collection)
        {
            throw new UnsupportedOperationException("read-only view");
        }

        @Override
        public boolean retainAll(Collection<?> collection)
        {
            throw new UnsupportedOperationException("read-only view");
        }

        @Override
        public void clear()
        {
            throw new UnsupportedOperationException("read-only view");
        }
    }
}
