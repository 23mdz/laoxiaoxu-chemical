package com.chemical.core.stream.impl;

import com.chemical.core.Units;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;

import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;

/**
 * Array-backed {@link Inventory}: a holdup in mol (never a stream, never a
 * flow). Temperature (K), pressure (Pa) and phase are carried alongside.
 *
 * <p>Amounts are validated, not clamped: negative or non-finite
 * {@link #add}, {@link #remove} and {@link #setAmount} arguments throw
 * {@link IllegalArgumentException}. {@link #remove} never goes below zero; it
 * returns the amount actually removed. Mass/element balances are the caller's
 * responsibility (this class only stores moles).</p>
 */
public final class ArrayInventory implements Inventory
{
    /** Default holdup temperature: 298.15 K. */
    public static final double DEFAULT_TEMPERATURE_K = 298.15;
    /** Default holdup pressure: 101325 Pa. */
    public static final double DEFAULT_PRESSURE_PA = 101_325.0;

    private static final int INITIAL_CAPACITY = 4;

    private SpeciesId[] species = new SpeciesId[INITIAL_CAPACITY];
    private double[] amount = new double[INITIAL_CAPACITY];
    private int size;

    private double temperatureK = DEFAULT_TEMPERATURE_K;
    private double pressurePa = DEFAULT_PRESSURE_PA;
    private Phase phase = Phase.LIQUID;

    private final ComponentView componentView = new ComponentView();

    public ArrayInventory()
    {
    }

    /** Pre-seeds the species slots with zero amount, keeping a stable order. */
    public ArrayInventory(Collection<SpeciesId> knownSpecies)
    {
        if (knownSpecies == null) throw new IllegalArgumentException("knownSpecies must not be null");
        for (SpeciesId id : knownSpecies) indexOrAdd(Objects.requireNonNull(id, "species id"));
    }

    /** Copies composition and state from another inventory. */
    public ArrayInventory(Inventory source)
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
        amount[size] = 0.0;
        return size++;
    }

    private void grow()
    {
        int capacity = species.length * 2;
        species = Arrays.copyOf(species, capacity);
        amount = Arrays.copyOf(amount, capacity);
    }

    private static double requireMol(double mol, String what)
    {
        Units.requireFinite(mol, what);
        if (mol < 0.0) throw new IllegalArgumentException(what + " must be >= 0, got " + mol);
        return mol;
    }

    @Override
    public double amount(SpeciesId id)
    {
        Objects.requireNonNull(id, "species");
        int index = indexOf(id);
        return index < 0 ? 0.0 : amount[index];
    }

    @Override
    public void add(SpeciesId id, double mol)
    {
        Objects.requireNonNull(id, "species");
        requireMol(mol, "amount to add");
        if (mol == 0.0) return;
        int index = indexOrAdd(id);
        double updated = amount[index] + mol;
        Units.requireFinite(updated, "inventory amount");
        amount[index] = updated;
    }

    @Override
    public double remove(SpeciesId id, double mol)
    {
        Objects.requireNonNull(id, "species");
        requireMol(mol, "amount to remove");
        int index = indexOf(id);
        if (index < 0) return 0.0;
        double available = amount[index];
        if (available <= 0.0 || mol == 0.0) return 0.0;
        double removed = Math.min(available, mol);
        amount[index] = available - removed;
        return removed;
    }

    @Override
    public void setAmount(SpeciesId id, double mol)
    {
        Objects.requireNonNull(id, "species");
        requireMol(mol, "inventory amount");
        if (mol == 0.0)
        {
            int index = indexOf(id);
            if (index >= 0) amount[index] = 0.0;
            return;
        }
        // resolve the slot first: indexOrAdd grows the arrays, and reading the
        // amount field before the call would keep pointing at the old array
        int index = indexOrAdd(id);
        amount[index] = mol;
    }

    @Override
    public double totalAmount()
    {
        double total = 0.0;
        for (int i = 0; i < size; i++) total += amount[i];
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
    public void setTemperatureK(double kelvin)
    {
        temperatureK = Units.requireKelvin(kelvin, "inventory temperature");
    }

    @Override
    public double pressurePa()
    {
        return pressurePa;
    }

    @Override
    public void setPressurePa(double pascals)
    {
        Units.requireFinite(pascals, "inventory pressure");
        if (pascals < 0.0)
            throw new IllegalArgumentException("inventory pressure must be >= 0 Pa, got " + pascals);
        pressurePa = pascals;
    }

    @Override
    public Phase phase()
    {
        return phase;
    }

    @Override
    public void setPhase(Phase phase)
    {
        this.phase = Objects.requireNonNull(phase, "phase");
    }

    /** Zeroes every component amount but keeps species slots and T/P/phase. */
    @Override
    public void clear()
    {
        Arrays.fill(amount, 0.0);
    }

    /** Copies the non-zero composition and fluid state from {@code source}. */
    public void copyFrom(Inventory source)
    {
        Objects.requireNonNull(source, "source inventory");
        clear();
        for (SpeciesId id : source.components())
        {
            double mol = source.amount(id);
            if (mol != 0.0) setAmount(id, mol);
        }
        setTemperatureK(source.temperatureK());
        setPressurePa(source.pressurePa());
        setPhase(source.phase());
    }

    @Override
    public String toString()
    {
        StringBuilder builder = new StringBuilder("ArrayInventory{");
        for (int i = 0; i < size; i++)
        {
            if (i > 0) builder.append(", ");
            builder.append(species[i]).append('=').append(amount[i]).append(" mol");
        }
        return builder.append(", T=").append(temperatureK)
                .append(" K, P=").append(pressurePa)
                .append(" Pa, phase=").append(phase)
                .append('}').toString();
    }

    /** Live read-only view of the non-zero holdup in stable slot order. */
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
                    while (candidate < size && amount[candidate] == 0.0) candidate++;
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
                if (amount[i] != 0.0) count++;
            }
            return count;
        }

        @Override
        public boolean isEmpty()
        {
            for (int i = 0; i < size; i++)
            {
                if (amount[i] != 0.0) return false;
            }
            return true;
        }

        @Override
        public boolean contains(Object o)
        {
            return o instanceof SpeciesId id && amount(id) != 0.0;
        }

        @Override
        public Object[] toArray()
        {
            Object[] array = new Object[size()];
            int at = 0;
            for (int i = 0; i < size; i++)
            {
                if (amount[i] != 0.0) array[at++] = species[i];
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
                if (amount[i] != 0.0) target[at++] = (T) species[i];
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
