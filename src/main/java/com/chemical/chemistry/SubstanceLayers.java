package com.chemical.chemistry;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * V14-03: the five layers of a pure-element material, kept as separate value
 * objects instead of one flat substance row:
 *
 * <ol>
 *   <li><b>element definition</b> &mdash; {@link ElementRegistry.Element}
 *       (symbol, atomic number, names, category, period, group);</li>
 *   <li><b>elemental substance</b> &mdash; {@link ElementalSubstance}, one
 *       record per simple substance/allotrope (graphite and diamond are two
 *       records of element C; O2 and O3 are two records of element O);</li>
 *   <li><b>structure</b> &mdash; {@link Structure}, either a molecular graph
 *       ({@link StructureKind#MOLECULAR}) or a crystal description
 *       ({@link StructureKind#CRYSTAL});</li>
 *   <li><b>physical properties</b> &mdash; {@link PhysicalProperties} and
 *       {@link Property} (density, melting/boiling point, heat capacity, ...);</li>
 *   <li><b>estimation status</b> &mdash; {@link Evidence} with
 *       {@link EstimationStatus#LITERATURE}, {@link EstimationStatus#ESTIMATED}
 *       or {@link EstimationStatus#UNKNOWN} plus the source text.</li>
 * </ol>
 *
 * <p>Every fact layer carries its own evidence, so a literature density and an
 * estimated melting point can live in the same substance without pretending
 * both are equally certain. Auto-generated defaults use
 * {@link StructureKind#UNKNOWN}, {@link PhysicalProperties#none()} and
 * {@link EstimationStatus#UNKNOWN}; explicit data is how a real structure is
 * supplied. {@link SubstanceLayersRegistry} owns loading, default generation
 * and overrides.</p>
 */
public final class SubstanceLayers
{
    /** Canonical property names understood by {@link PhysicalProperties} helpers. */
    public static final String DENSITY = "density";
    public static final String MELTING_POINT = "melting_point";
    public static final String BOILING_POINT = "boiling_point";
    public static final String HEAT_CAPACITY = "heat_capacity";

    private static final String ELEMENT_SYMBOL_PATTERN = "[A-Z][a-z]{0,2}";

    private SubstanceLayers()
    {
    }

    /** Layer 5: how much a fact is trusted. */
    public enum EstimationStatus
    {
        /** Taken from literature/handbook data. */
        LITERATURE,
        /** Derived or interpolated; not a direct literature value. */
        ESTIMATED,
        /** No value known. Never guess a number to fill this. */
        UNKNOWN;

        public static Optional<EstimationStatus> fromJson(String raw)
        {
            if (raw == null || raw.isBlank()) return Optional.empty();
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (EstimationStatus status : values())
            {
                if (status.name().equals(normalized)) return Optional.of(status);
            }
            return Optional.empty();
        }
    }

    /**
     * Layer 5: an estimation status together with the source it came from. A
     * LITERATURE/ESTIMATED record must say where it came from; only UNKNOWN may
     * omit the source.
     */
    public record Evidence(EstimationStatus status, String source)
    {
        public Evidence
        {
            if (status == null) throw new IllegalArgumentException("estimation status must not be null");
            source = source == null ? "" : source.trim();
            if (status != EstimationStatus.UNKNOWN && source.isEmpty())
                throw new IllegalArgumentException("status " + status + " requires a non-blank source");
        }

        public static Evidence unknown(String source)
        {
            return new Evidence(EstimationStatus.UNKNOWN, source);
        }

        public boolean isUnknown()
        {
            return status == EstimationStatus.UNKNOWN;
        }
    }

    /** Layer 3: molecular graph, crystal description or explicitly unknown. */
    public enum StructureKind
    {
        MOLECULAR,
        CRYSTAL,
        UNKNOWN;

        public static Optional<StructureKind> fromJson(String raw)
        {
            if (raw == null || raw.isBlank()) return Optional.empty();
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (StructureKind kind : values())
            {
                if (kind.name().equals(normalized)) return Optional.of(kind);
            }
            return Optional.empty();
        }
    }

    /** One bond in a {@link StructureKind#MOLECULAR} atom list. */
    public record Bond(int first, int second, int order)
    {
        public Bond
        {
            if (first < 0 || second < 0)
                throw new IllegalArgumentException("bond atom indexes must be >= 0");
            if (first == second)
                throw new IllegalArgumentException("bond must connect two different atoms");
            if (order < 1 || order > 3)
                throw new IllegalArgumentException("bond order must be between 1 and 3, got " + order);
        }
    }

    /**
     * Layer 3: a structure description. Molecular structures use {@code atoms}
     * (element symbols) plus optional indexed {@code bonds}; crystals use
     * {@code crystalSystem}; UNKNOWN carries no structural claim.
     */
    public record Structure(StructureKind kind,
                            List<String> atoms,
                            List<Bond> bonds,
                            String crystalSystem,
                            String description,
                            Evidence evidence)
    {
        public Structure
        {
            if (kind == null) throw new IllegalArgumentException("structure kind must not be null");
            List<String> normalizedAtoms = new ArrayList<>();
            if (atoms != null)
            {
                for (String atom : atoms)
                {
                    if (atom == null || !atom.trim().matches(ELEMENT_SYMBOL_PATTERN))
                        throw new IllegalArgumentException("structure atom '" + atom + "' is not an element symbol");
                    normalizedAtoms.add(atom.trim());
                }
            }
            atoms = List.copyOf(normalizedAtoms);
            bonds = bonds == null ? List.of() : List.copyOf(bonds);
            crystalSystem = crystalSystem == null ? "" : crystalSystem.trim();
            description = description == null ? "" : description.trim();
            if (evidence == null) throw new IllegalArgumentException("structure evidence must not be null");

            switch (kind)
            {
                case MOLECULAR ->
                {
                    if (atoms.isEmpty())
                        throw new IllegalArgumentException("molecular structure needs at least one atom");
                    for (Bond bond : bonds)
                    {
                        if (bond.first() >= atoms.size() || bond.second() >= atoms.size())
                            throw new IllegalArgumentException("bond " + bond + " is outside the "
                                    + atoms.size() + " atom(s)");
                    }
                }
                case CRYSTAL ->
                {
                    if (crystalSystem.isEmpty())
                        throw new IllegalArgumentException("crystal structure needs a crystal_system");
                }
                case UNKNOWN ->
                {
                }
            }
        }

        public static Structure unknown(String source)
        {
            return new Structure(StructureKind.UNKNOWN, List.of(), List.of(), "", "",
                    Evidence.unknown(source));
        }

        public boolean isKnown()
        {
            return kind != StructureKind.UNKNOWN;
        }

        public int atomCount()
        {
            return atoms.size();
        }

        public int bondCount()
        {
            return bonds.size();
        }
    }

    /** One measured/estimated physical property value. */
    public record Property(String name, double value, String unit, Evidence evidence)
    {
        public Property
        {
            if (name == null || name.isBlank())
                throw new IllegalArgumentException("property name must not be blank");
            name = name.trim().toLowerCase(Locale.ROOT);
            if (!Double.isFinite(value))
                throw new IllegalArgumentException("property '" + name + "' must have a finite value");
            if (unit == null || unit.isBlank())
                throw new IllegalArgumentException("property '" + name + "' needs a unit");
            unit = unit.trim();
            if (evidence == null)
                throw new IllegalArgumentException("property '" + name + "' needs evidence");
        }
    }

    /** Layer 4: the physical-property table of one elemental substance. */
    public record PhysicalProperties(List<Property> properties)
    {
        public PhysicalProperties
        {
            properties = properties == null ? List.of() : List.copyOf(properties);
            Set<String> names = new HashSet<>();
            for (Property property : properties)
            {
                if (!names.add(property.name()))
                    throw new IllegalArgumentException("duplicate physical property '" + property.name() + "'");
            }
        }

        public static PhysicalProperties none()
        {
            return new PhysicalProperties(List.of());
        }

        public static PhysicalProperties of(Property... properties)
        {
            return new PhysicalProperties(properties == null ? List.of() : List.of(properties));
        }

        public boolean isEmpty()
        {
            return properties.isEmpty();
        }

        public List<Property> all()
        {
            return properties;
        }

        public Optional<Property> find(String name)
        {
            if (name == null || name.isBlank()) return Optional.empty();
            String wanted = name.trim().toLowerCase(Locale.ROOT);
            for (Property property : properties)
            {
                if (property.name().equals(wanted)) return Optional.of(property);
            }
            return Optional.empty();
        }

        public Optional<Property> density()
        {
            return find(DENSITY);
        }

        public Optional<Property> meltingPoint()
        {
            return find(MELTING_POINT);
        }

        public Optional<Property> boilingPoint()
        {
            return find(BOILING_POINT);
        }

        public Optional<Property> heatCapacity()
        {
            return find(HEAT_CAPACITY);
        }

        public OptionalDouble value(String name)
        {
            Optional<Property> property = find(name);
            return property.isPresent() ? OptionalDouble.of(property.get().value()) : OptionalDouble.empty();
        }
    }

    /** Where a layer-2 record came from: authored data or the default generator. */
    public enum Origin
    {
        DATA,
        GENERATED
    }

    /**
     * Layer 2: one simple substance/allotrope of an element. This record only
     * references its layer-1 element by symbol; it does not duplicate atomic
     * number or names from the element definition. Layers 3-5 are attached as
     * separate objects, and {@code generated} flags a placeholder registered by
     * default generation so a consumer never mistakes it for a complete model.
     */
    public record ElementalSubstance(String id,
                                     String elementSymbol,
                                     String formula,
                                     String name,
                                     String nameZh,
                                     String allotrope,
                                     Structure structure,
                                     PhysicalProperties properties,
                                     Evidence evidence,
                                     Origin origin)
    {
        public ElementalSubstance
        {
            if (id == null || !id.trim().matches("[a-z][a-z0-9_]*"))
                throw new IllegalArgumentException("substance id must be lower-case snake_case, got '" + id + "'");
            id = id.trim();
            if (elementSymbol == null || !elementSymbol.trim().matches(ELEMENT_SYMBOL_PATTERN))
                throw new IllegalArgumentException("element symbol '" + elementSymbol + "' is not valid");
            elementSymbol = elementSymbol.trim();
            formula = requiredText(formula, "formula");
            name = requiredText(name, "name");
            nameZh = requiredText(nameZh, "name_zh");
            allotrope = allotrope == null ? "" : allotrope.trim().toLowerCase(Locale.ROOT);
            if (structure == null) throw new IllegalArgumentException("structure layer must not be null");
            if (properties == null) throw new IllegalArgumentException("properties layer must not be null");
            if (evidence == null) throw new IllegalArgumentException("estimation layer must not be null");
            if (origin == null) throw new IllegalArgumentException("origin must not be null");
        }

        public boolean generated()
        {
            return origin == Origin.GENERATED;
        }

        public boolean dataBacked()
        {
            return origin == Origin.DATA;
        }
    }

    private static String requiredText(String value, String field)
    {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }
}
