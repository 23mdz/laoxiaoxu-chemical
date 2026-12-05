package com.chemical.core.polymer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable engineering description of one polymer substance.
 *
 * <p>The descriptor is intentionally a <em>model</em>, not a laboratory report.
 * Every molecular-weight number carries a {@link Basis} that says where it came
 * from:</p>
 * <ul>
 *   <li>{@link Basis#MEASURED}: a value that a data pack author wants to treat
 *       as a measured number (the loader cannot verify this);</li>
 *   <li>{@link Basis#DERIVED}: computed from another declared value (for
 *       example Mn = DP * repeat-unit molar mass);</li>
 *   <li>{@link Basis#ESTIMATED}: gameplay estimate, deliberately round and not
 *       presented as experimental accuracy.</li>
 * </ul>
 *
 * <p>Mn and Mw are derived from {@code degreeOfPolymerization} and
 * {@code polydispersityIndex}:
 * {@code Mn = DP * repeatUnitMolarMass} and {@code Mw = Mn * PDI}. There is no
 * separate measured Mn/Mw input in the shipped data, so the shipped
 * descriptors are marked {@link Basis#ESTIMATED}. The arithmetic itself is
 * exact and tested; the estimate marker prevents the game from pretending the
 * number was measured by GPC.</p>
 *
 * <p>This class is plain Java (no Minecraft types) so it can be unit tested
 * without a game instance.</p>
 */
public final class PolymerDescriptor
{
    /** How trustworthy a declared / computed molecular-weight value is. */
    public enum Basis
    {
        /** Declared as measured by the data author. */
        MEASURED,
        /** Computed exactly from other declared values. */
        DERIVED,
        /** Gameplay / typical-value estimate, not experimental precision. */
        ESTIMATED;

        public static Basis parse(String raw)
        {
            if (raw == null || raw.isBlank())
                throw new IllegalArgumentException("molecular-weight basis is missing");
            try
            {
                return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            }
            catch (IllegalArgumentException e)
            {
                throw new IllegalArgumentException("unknown molecular-weight basis '" + raw
                        + "' (expected MEASURED, DERIVED or ESTIMATED)");
            }
        }

        /** True when the value was not declared as a measurement. */
        public boolean isComputedOrEstimated()
        {
            return this != MEASURED;
        }
    }

    /**
     * Nominal mechanical properties. Values are typical order-of-magnitude
     * numbers, never a grade specification; {@code basis} says so.
     */
    public record Mechanical(double tensileStrengthMpa,
                             double elongationAtBreakPercent,
                             double youngsModulusMpa,
                             Basis basis)
    {
        public Mechanical
        {
            requireFiniteNonNegative("tensile strength (MPa)", tensileStrengthMpa);
            requireFiniteNonNegative("elongation at break (%)", elongationAtBreakPercent);
            requireFiniteNonNegative("Young's modulus (MPa)", youngsModulusMpa);
            Objects.requireNonNull(basis, "mechanical basis");
        }
    }

    /** Available end-of-life routes plus a short note for the tooltip/docs. */
    public record Recycling(Set<RecyclingRoute> routes, String note)
    {
        public Recycling
        {
            Objects.requireNonNull(routes, "recycling routes");
            if (routes.isEmpty())
                throw new IllegalArgumentException("a polymer must declare at least one recycling route");
            routes = Collections.unmodifiableSet(new LinkedHashSet<>(routes));
            note = note == null ? "" : note.trim();
        }

        public boolean supports(RecyclingRoute route)
        {
            return routes.contains(route);
        }
    }

    private final String substanceId;
    private final PolymerCategory category;
    private final String monomerId;
    private final String repeatUnitFormula;
    private final double repeatUnitMolarMassGPerMol;
    private final double averageDegreeOfPolymerization;
    private final double polydispersityIndex;
    private final double crosslinkFraction;
    private final double glassTransitionCelsius;
    private final double densityGPerCm3;
    private final Mechanical mechanical;
    private final Set<ProcessingMethod> processing;
    private final Recycling recycling;
    private final Basis mnBasis;
    private final Basis mwBasis;
    private final Basis pdiBasis;
    private final String note;

    private PolymerDescriptor(Builder builder)
    {
        this.substanceId = requireText("substance id", builder.substanceId);
        this.category = Objects.requireNonNull(builder.category, "polymer category");
        this.monomerId = requireText("monomer id", builder.monomerId);
        this.repeatUnitFormula = requireText("repeat-unit formula", builder.repeatUnitFormula);
        this.repeatUnitMolarMassGPerMol = requireFinitePositive("repeat-unit molar mass",
                builder.repeatUnitMolarMassGPerMol);
        this.averageDegreeOfPolymerization = requireFiniteAtLeast("degree of polymerization",
                builder.averageDegreeOfPolymerization, 1.0);
        this.polydispersityIndex = requireFiniteAtLeast("polydispersity index (PDI)",
                builder.polydispersityIndex, 1.0);
        this.crosslinkFraction = requireFiniteRange("crosslink fraction", builder.crosslinkFraction,
                0.0, 1.0);
        if (category.requiresCrosslink() && crosslinkFraction <= 0.0)
            throw new IllegalArgumentException("thermoset '" + substanceId
                    + "' must declare a positive crosslink fraction");
        this.glassTransitionCelsius = requireFiniteRange("glass transition temperature",
                builder.glassTransitionCelsius, -273.15, 1000.0);
        this.densityGPerCm3 = requireFiniteRange("density", builder.densityGPerCm3, 1.0e-6, 25.0);
        this.mechanical = Objects.requireNonNull(builder.mechanical, "mechanical properties");
        if (builder.processing == null || builder.processing.isEmpty())
            throw new IllegalArgumentException("polymer '" + substanceId
                    + "' must declare at least one processing method");
        this.processing = Collections.unmodifiableSet(new LinkedHashSet<>(builder.processing));
        this.recycling = Objects.requireNonNull(builder.recycling, "recycling properties");
        this.mnBasis = Objects.requireNonNull(builder.mnBasis, "Mn basis");
        this.mwBasis = Objects.requireNonNull(builder.mwBasis, "Mw basis");
        this.pdiBasis = Objects.requireNonNull(builder.pdiBasis, "PDI basis");
        this.note = builder.note == null ? "" : builder.note.trim();
        if (molecularWeightsEstimated() && note.isEmpty())
            throw new IllegalArgumentException("polymer '" + substanceId
                    + "' marks its molecular weight as estimated but carries no note");
    }

    // ------------------------------------------------------------- accessors

    /** Substance id this descriptor belongs to (e.g. {@code polyethylene}). */
    public String substanceId()
    {
        return substanceId;
    }

    public PolymerCategory category()
    {
        return category;
    }

    /** Id of the monomer the polymer is built from (e.g. {@code ethene}). */
    public String monomerId()
    {
        return monomerId;
    }

    /** Formula of one repeat unit (e.g. {@code C2H4}). */
    public String repeatUnitFormula()
    {
        return repeatUnitFormula;
    }

    public double repeatUnitMolarMassGPerMol()
    {
        return repeatUnitMolarMassGPerMol;
    }

    /** Average number of repeat units per chain (model value). */
    public double averageDegreeOfPolymerization()
    {
        return averageDegreeOfPolymerization;
    }

    /** PDI declared by the data (Mw/Mn ratio). */
    public double polydispersityIndex()
    {
        return polydispersityIndex;
    }

    /** Mn computed as DP * repeat-unit molar mass, in g/mol. */
    public double numberAverageMolarMassGPerMol()
    {
        return averageDegreeOfPolymerization * repeatUnitMolarMassGPerMol;
    }

    /** Mw computed as Mn * PDI, in g/mol. */
    public double weightAverageMolarMassGPerMol()
    {
        return numberAverageMolarMassGPerMol() * polydispersityIndex;
    }

    /** PDI recomputed from the two averages; equals {@link #polydispersityIndex()}. */
    public double computedPolydispersityIndex()
    {
        double mn = numberAverageMolarMassGPerMol();
        return mn > 0.0 ? weightAverageMolarMassGPerMol() / mn : Double.NaN;
    }

    /** 0 = linear, 1 = fully crosslinked network. */
    public double crosslinkFraction()
    {
        return crosslinkFraction;
    }

    public double glassTransitionCelsius()
    {
        return glassTransitionCelsius;
    }

    public double densityGPerCm3()
    {
        return densityGPerCm3;
    }

    public Mechanical mechanical()
    {
        return mechanical;
    }

    public Set<ProcessingMethod> processing()
    {
        return processing;
    }

    public Recycling recycling()
    {
        return recycling;
    }

    public Basis numberAverageBasis()
    {
        return mnBasis;
    }

    public Basis weightAverageBasis()
    {
        return mwBasis;
    }

    public Basis polydispersityBasis()
    {
        return pdiBasis;
    }

    /** Human-readable provenance note; may be empty for measured data. */
    public String note()
    {
        return note;
    }

    /** True when at least one of Mn/Mw/PDI is not declared as measured. */
    public boolean molecularWeightsEstimated()
    {
        return mnBasis.isComputedOrEstimated()
                || mwBasis.isComputedOrEstimated()
                || pdiBasis.isComputedOrEstimated();
    }

    /** Compact provenance line for logs / tooltips. */
    public String molecularWeightProvenance()
    {
        return "Mn=" + mnBasis + ", Mw=" + mwBasis + ", PDI=" + pdiBasis;
    }

    public boolean isCrosslinked()
    {
        return crosslinkFraction > 0.0;
    }

    /** Immutable deep copy of the declared definitions. */
    public List<String> processingIds()
    {
        List<String> ids = new ArrayList<>();
        for (ProcessingMethod method : processing) ids.add(method.id());
        return List.copyOf(ids);
    }

    public Optional<RecyclingRoute> route(RecyclingRoute candidate)
    {
        return recycling.supports(candidate) ? Optional.of(candidate) : Optional.empty();
    }

    public Builder toBuilder()
    {
        return new Builder(substanceId)
                .category(category)
                .monomer(monomerId)
                .repeatUnit(repeatUnitFormula, repeatUnitMolarMassGPerMol)
                .degreeOfPolymerization(averageDegreeOfPolymerization)
                .polydispersity(polydispersityIndex)
                .molecularWeightBasis(mnBasis, mwBasis, pdiBasis)
                .crosslinkFraction(crosslinkFraction)
                .glassTransitionCelsius(glassTransitionCelsius)
                .densityGPerCm3(densityGPerCm3)
                .mechanical(mechanical)
                .processing(processing)
                .recycling(recycling)
                .note(note);
    }

    @Override
    public boolean equals(Object other)
    {
        if (this == other) return true;
        if (!(other instanceof PolymerDescriptor that)) return false;
        return substanceId.equals(that.substanceId);
    }

    @Override
    public int hashCode()
    {
        return substanceId.hashCode();
    }

    @Override
    public String toString()
    {
        return "PolymerDescriptor[" + substanceId + ", " + category
                + ", monomer=" + monomerId + ", DP=" + averageDegreeOfPolymerization
                + ", PDI=" + polydispersityIndex + ", Mn=" + numberAverageMolarMassGPerMol()
                + " g/mol, Mw=" + weightAverageMolarMassGPerMol() + " g/mol, "
                + molecularWeightProvenance() + "]";
    }

    // --------------------------------------------------------------- builder

    public static Builder builder(String substanceId)
    {
        return new Builder(substanceId);
    }

    /** Mutable builder; {@link #build()} validates and freezes the descriptor. */
    public static final class Builder
    {
        private final String substanceId;
        private PolymerCategory category = PolymerCategory.THERMOPLASTIC;
        private String monomerId;
        private String repeatUnitFormula;
        private double repeatUnitMolarMassGPerMol;
        private double averageDegreeOfPolymerization;
        private double polydispersityIndex = 1.0;
        private double crosslinkFraction;
        private double glassTransitionCelsius;
        private double densityGPerCm3;
        private Mechanical mechanical;
        private Set<ProcessingMethod> processing = Set.of();
        private Recycling recycling;
        private Basis mnBasis = Basis.ESTIMATED;
        private Basis mwBasis = Basis.ESTIMATED;
        private Basis pdiBasis = Basis.ESTIMATED;
        private String note = "";

        private Builder(String substanceId)
        {
            this.substanceId = substanceId;
        }

        public Builder category(PolymerCategory value)
        {
            this.category = value;
            return this;
        }

        public Builder monomer(String value)
        {
            this.monomerId = value;
            return this;
        }

        public Builder repeatUnit(String formula, double molarMassGPerMol)
        {
            this.repeatUnitFormula = formula;
            this.repeatUnitMolarMassGPerMol = molarMassGPerMol;
            return this;
        }

        public Builder degreeOfPolymerization(double value)
        {
            this.averageDegreeOfPolymerization = value;
            return this;
        }

        public Builder polydispersity(double value)
        {
            this.polydispersityIndex = value;
            return this;
        }

        /** Sets all three molecular-weight bases to the same value. */
        public Builder molecularWeightBasis(Basis basis)
        {
            this.mnBasis = basis;
            this.mwBasis = basis;
            this.pdiBasis = basis;
            return this;
        }

        public Builder molecularWeightBasis(Basis mn, Basis mw, Basis pdi)
        {
            this.mnBasis = mn;
            this.mwBasis = mw;
            this.pdiBasis = pdi;
            return this;
        }

        public Builder crosslinkFraction(double value)
        {
            this.crosslinkFraction = value;
            return this;
        }

        public Builder glassTransitionCelsius(double value)
        {
            this.glassTransitionCelsius = value;
            return this;
        }

        public Builder densityGPerCm3(double value)
        {
            this.densityGPerCm3 = value;
            return this;
        }

        public Builder mechanical(Mechanical value)
        {
            this.mechanical = value;
            return this;
        }

        public Builder processing(Set<ProcessingMethod> value)
        {
            this.processing = value;
            return this;
        }

        public Builder recycling(Recycling value)
        {
            this.recycling = value;
            return this;
        }

        public Builder note(String value)
        {
            this.note = value;
            return this;
        }

        public PolymerDescriptor build()
        {
            return new PolymerDescriptor(this);
        }
    }

    // ------------------------------------------------------------ validation

    private static String requireText(String field, String value)
    {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }

    private static double requireFinitePositive(String field, double value)
    {
        return requireFiniteRange(field, value, 1.0e-12, Double.MAX_VALUE);
    }

    private static double requireFiniteNonNegative(String field, double value)
    {
        return requireFiniteRange(field, value, 0.0, Double.MAX_VALUE);
    }

    private static double requireFiniteAtLeast(String field, double value, double minimum)
    {
        return requireFiniteRange(field, value, minimum, Double.MAX_VALUE);
    }

    private static double requireFiniteRange(String field, double value, double minimum,
                                             double maximum)
    {
        if (!Double.isFinite(value) || value < minimum || value > maximum)
            throw new IllegalArgumentException(field + " out of range: " + value
                    + " (expected " + minimum + " .. " + maximum + ")");
        return value;
    }
}
