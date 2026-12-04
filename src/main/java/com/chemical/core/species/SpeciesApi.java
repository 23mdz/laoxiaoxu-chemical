package com.chemical.core.species;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * P3 species identity/property contract. Pure Java: no Minecraft imports.
 * Implementations live outside this package (data loader / tests).
 */
public final class SpeciesApi
{
    private SpeciesApi()
    {
    }

    /** Stable identity; never derived from names or formulas. */
    public record SpeciesId(String value)
    {
        public SpeciesId
        {
            if (value == null || value.isBlank())
                throw new IllegalArgumentException("species id must not be blank");
        }

        @Override
        public String toString()
        {
            return value;
        }
    }

    /** Distinct structural identity (isomer/stereo key); may equal the species id. */
    public record IsomerKey(String value)
    {
        public IsomerKey
        {
            if (value == null || value.isBlank())
                throw new IllegalArgumentException("isomer key must not be blank");
        }
    }

    public enum Phase
    {
        SOLID,
        LIQUID,
        GAS,
        AQUEOUS
    }

    /** Explicit functional-group tag; no automatic structure inference in P3. */
    public record FunctionalGroup(String name)
    {
        public FunctionalGroup
        {
            if (name == null || name.isBlank())
                throw new IllegalArgumentException("functional group name must not be blank");
            name = name.trim().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** Optional atom/bond graph, kept out of the per-tick hot path. */
    public interface MolecularGraph
    {
        List<Atom> atoms();

        List<Bond> bonds();
    }

    /** Atom identity for optional structure data. */
    public record Atom(String element, int formalCharge)
    {
        public Atom
        {
            if (element == null || element.isBlank())
                throw new IllegalArgumentException("element must not be blank");
        }
    }

    /** Bond between atom indices; order 1/2/3 (aromatic rings are authored as alternating orders). */
    public record Bond(int first, int second, int order)
    {
        public Bond
        {
            if (first < 0 || second < 0 || first == second)
                throw new IllegalArgumentException("bad bond endpoints " + first + "-" + second);
            if (order < 1 || order > 3)
                throw new IllegalArgumentException("bond order must be 1..3, got " + order);
        }
    }

    /**
     * One physical/thermodynamic property value with provenance. Missing data
     * must be represented by absence, not by a fabricated exact value.
     *
     * @param source       literature/book/estimate/game approximation
     * @param confidence   0..1 (author-provided, not a statistical claim)
     * @param estimate     true when the value is an estimate, not measured
     * @param temperatureMinK validity range, may be NaN when unbounded
     * @param temperatureMaxK validity range, may be NaN when unbounded
     */
    public record PropertyValue(String name,
                                double value,
                                String unit,
                                String source,
                                double confidence,
                                double temperatureMinK,
                                double temperatureMaxK,
                                boolean estimate)
    {
        public PropertyValue
        {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("property name");
            if (unit == null || unit.isBlank()) throw new IllegalArgumentException("property unit");
            if (source == null || source.isBlank()) throw new IllegalArgumentException("property source");
            if (!Double.isFinite(value)) throw new IllegalArgumentException("property value must be finite: " + value);
            if (!(confidence >= 0.0 && confidence <= 1.0))
                throw new IllegalArgumentException("confidence must be within 0..1: " + confidence);
            if (Double.isFinite(temperatureMinK) && Double.isFinite(temperatureMaxK)
                    && temperatureMaxK < temperatureMinK)
                throw new IllegalArgumentException("temperature range is inverted");
        }

        public boolean validAt(double temperatureK)
        {
            if (!Double.isFinite(temperatureK)) return false;
            if (Double.isFinite(temperatureMinK) && temperatureK < temperatureMinK) return false;
            if (Double.isFinite(temperatureMaxK) && temperatureK > temperatureMaxK) return false;
            return true;
        }
    }

    /** Immutable species record; graph/properties are optional for backward compatibility. */
    public record SpeciesDescriptor(SpeciesId id,
                                    String formula,
                                    Phase phase,
                                    Set<FunctionalGroup> functionalGroups,
                                    Optional<MolecularGraph> graph,
                                    Map<String, PropertyValue> properties)
    {
        public SpeciesDescriptor
        {
            if (id == null) throw new IllegalArgumentException("species id is required");
            if (phase == null) throw new IllegalArgumentException("phase is required");
            functionalGroups = functionalGroups == null ? Set.of() : Set.copyOf(functionalGroups);
            graph = graph == null ? Optional.empty() : graph;
            properties = properties == null ? Map.of() : Map.copyOf(properties);
        }

        public Optional<PropertyValue> property(String name)
        {
            return Optional.ofNullable(properties.get(name));
        }
    }

    /** Read-only catalog used by thermo, streams and unit operations. */
    public interface SpeciesCatalog
    {
        Optional<SpeciesDescriptor> find(SpeciesId id);

        Collection<SpeciesId> ids();

        default SpeciesDescriptor require(SpeciesId id)
        {
            return find(id).orElseThrow(() -> new IllegalArgumentException("unknown species " + id));
        }
    }

    /**
     * Property provider SPI: returns empty when the property is unknown or the
     * requested temperature/pressure falls outside the declared validity range.
     * Core code must not silently extrapolate.
     */
    public interface PropertyProvider
    {
        OptionalDouble property(SpeciesId species, String property, double temperatureK, double pressurePa);
    }
}
