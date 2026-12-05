package com.chemical.core.sandbox;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Atom constraint of a functional-group/substructure pattern.
 *
 * <p>A pattern atom is matched against a hydrogen-normalized host atom:
 * element set (empty = any element), formal-charge range, implicit-hydrogen
 * range and host degree range (number of adjacent atoms, not bond-order sum).
 * Patterns are data and can be created in code with {@link Builder} or loaded
 * from JSON via {@link PatternJson}; there is deliberately no closed enum of
 * functional groups.</p>
 */
public record PatternAtom(String label,
                          Set<String> elements,
                          IntRange charge,
                          IntRange implicitHydrogens,
                          IntRange degree)
{
    public PatternAtom
    {
        if (label == null || label.isBlank())
            throw new SandboxException("pattern atom label must not be blank");
        if (label.indexOf('|') >= 0 || label.indexOf(';') >= 0 || label.indexOf(',') >= 0)
            throw new SandboxException("pattern atom label must not contain '|', ';' or ',': " + label);
        if (charge == null) throw new SandboxException("charge range must not be null");
        if (implicitHydrogens == null) throw new SandboxException("implicit hydrogen range must not be null");
        if (degree == null) throw new SandboxException("degree range must not be null");
        TreeSet<String> canonical = new TreeSet<>();
        if (elements != null)
        {
            for (String element : elements)
            {
                if (element == null || element.isBlank())
                    throw new SandboxException("pattern atom " + label + " has a blank element constraint");
                canonical.add(ElementTable.canonicalSymbol(element));
            }
        }
        elements = Collections.unmodifiableSet(new LinkedHashSet<>(canonical));
    }

    public static Builder builder(String label)
    {
        return new Builder(label);
    }

    public static PatternAtom any(String label)
    {
        return builder(label).build();
    }

    public boolean matches(Atom atom, int hostDegree)
    {
        if (!elements.isEmpty() && !elements.contains(atom.element())) return false;
        if (!charge.contains(atom.formalCharge())) return false;
        if (!implicitHydrogens.contains(atom.implicitHydrogens())) return false;
        return degree.contains(hostDegree);
    }

    @Override
    public String toString()
    {
        return label + "{" + (elements.isEmpty() ? "any" : String.join("/", elements))
                + " q" + charge + " h" + implicitHydrogens + " d" + degree + '}';
    }

    /** Fluent builder; omitted constraints mean "any". */
    public static final class Builder
    {
        private final String label;
        private Set<String> elements = Set.of();
        private IntRange charge = IntRange.any();
        private IntRange implicitHydrogens = IntRange.any();
        private IntRange degree = IntRange.any();

        private Builder(String label)
        {
            this.label = label;
        }

        public Builder element(String element)
        {
            if (element == null || element.isBlank())
                throw new SandboxException("element constraint must not be blank");
            this.elements = Set.of(element);
            return this;
        }

        public Builder elements(String... values)
        {
            if (values == null || values.length == 0)
                throw new SandboxException("elements constraint must not be empty");
            Set<String> set = new TreeSet<>();
            for (String value : values)
            {
                if (value == null || value.isBlank())
                    throw new SandboxException("element constraint must not be blank");
                set.add(value);
            }
            this.elements = set;
            return this;
        }

        public Builder anyElement()
        {
            this.elements = Set.of();
            return this;
        }

        public Builder charge(int value)
        {
            this.charge = IntRange.of(value);
            return this;
        }

        public Builder chargeRange(int min, int max)
        {
            this.charge = IntRange.between(min, max);
            return this;
        }

        public Builder anyCharge()
        {
            this.charge = IntRange.any();
            return this;
        }

        public Builder implicitHydrogens(int value)
        {
            this.implicitHydrogens = IntRange.of(value);
            return this;
        }

        public Builder implicitHydrogens(int min, int max)
        {
            this.implicitHydrogens = IntRange.between(min, max);
            return this;
        }

        public Builder anyImplicitHydrogens()
        {
            this.implicitHydrogens = IntRange.any();
            return this;
        }

        public Builder degree(int value)
        {
            this.degree = IntRange.of(value);
            return this;
        }

        public Builder degreeRange(int min, int max)
        {
            this.degree = IntRange.between(min, max);
            return this;
        }

        public Builder anyDegree()
        {
            this.degree = IntRange.any();
            return this;
        }

        public PatternAtom build()
        {
            return new PatternAtom(label, elements, charge, implicitHydrogens, degree);
        }
    }
}
