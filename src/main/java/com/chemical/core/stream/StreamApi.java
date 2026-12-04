package com.chemical.core.stream;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Collection;
import java.util.Optional;

/**
 * P3 material-flow contract. A stream is a flow (mol/s); a holdup is an
 * amount inside a device (mol). They are never the same object.
 */
public final class StreamApi
{
    private StreamApi()
    {
    }

    /** Immutable/read view of one material stream. All values in core units. */
    public interface MaterialStream
    {
        SpeciesId speciesAt(int index);

        int componentCount();

        /** Molar flow of one component, mol/s. */
        double molarFlow(SpeciesId species);

        /** Total molar flow, mol/s. */
        double totalMolarFlow();

        /** Components with non-zero flow, in stable order. */
        Collection<SpeciesId> components();

        double temperatureK();

        double pressurePa();

        Phase phase();
    }

    /** Mutable stream owned by one device output or recycle edge. */
    public interface MutableMaterialStream extends MaterialStream
    {
        void setMolarFlow(SpeciesId species, double molPerSecond);

        void addMolarFlow(SpeciesId species, double molPerSecond);

        void setTemperatureK(double kelvin);

        void setPressurePa(double pascals);

        void setPhase(Phase phase);

        void clear();
    }

    /** Material held inside one device or one theoretical stage, in mol. */
    public interface Inventory
    {
        double amount(SpeciesId species);

        void add(SpeciesId species, double mol);

        double remove(SpeciesId species, double mol);

        void setAmount(SpeciesId species, double mol);

        double totalAmount();

        Collection<SpeciesId> components();

        double temperatureK();

        void setTemperatureK(double kelvin);

        double pressurePa();

        void setPressurePa(double pascals);

        Phase phase();

        void setPhase(Phase phase);

        void clear();
    }

    /** Energy flow (heat duty or shaft power), W. Positive = into the device. */
    public record EnergyFlow(double watts)
    {
        public EnergyFlow
        {
            if (!Double.isFinite(watts)) throw new IllegalArgumentException("energy flow must be finite");
        }
    }

    /** Named stream collection used by reports, diagnostics and tests. */
    public interface StreamTable
    {
        Optional<MaterialStream> stream(String name);

        Collection<String> names();
    }
}
