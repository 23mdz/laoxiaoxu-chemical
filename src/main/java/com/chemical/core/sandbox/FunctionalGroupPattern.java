package com.chemical.core.sandbox;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Named, immutable substructure/functional-group pattern.
 *
 * <p>Patterns are open data: build them in code with {@link #builder(String,
 * String)} or load them from JSON ({@link PatternJson}). There is no fixed
 * enum of functional groups; adding a new group means adding a pattern
 * definition, not a Java enum value.</p>
 */
public final class FunctionalGroupPattern
{
    private final String id;
    private final String name;
    private final String description;
    private final List<PatternAtom> atoms;
    private final List<PatternBond> bonds;
    private final Map<String, PatternAtom> atomsByLabel;
    private final Map<LabelPair, PatternBond> bondsByLabelPair;

    public FunctionalGroupPattern(String id,
                                   String name,
                                   String description,
                                   List<PatternAtom> atoms,
                                   List<PatternBond> bonds)
    {
        if (id == null || id.isBlank())
            throw new SandboxException("pattern id must not be blank");
        if (name == null || name.isBlank())
            throw new SandboxException("pattern name must not be blank");
        if (atoms == null || atoms.isEmpty())
            throw new SandboxException("pattern '" + id + "' must declare at least one atom");
        this.id = id;
        this.name = name;
        this.description = description == null ? "" : description;
        this.atoms = List.copyOf(atoms);
        this.bonds = bonds == null ? List.of() : List.copyOf(bonds);

        Map<String, PatternAtom> byLabel = new LinkedHashMap<>();
        for (PatternAtom atom : this.atoms)
        {
            if (atom == null) throw new SandboxException("pattern '" + id + "' contains a null atom");
            if (byLabel.put(atom.label(), atom) != null)
                throw new SandboxException("pattern '" + id + "' declares duplicate atom label '" + atom.label() + "'");
        }
        this.atomsByLabel = Collections.unmodifiableMap(byLabel);

        Map<LabelPair, PatternBond> byPair = new HashMap<>();
        for (PatternBond bond : this.bonds)
        {
            if (bond == null) throw new SandboxException("pattern '" + id + "' contains a null bond");
            if (!byLabel.containsKey(bond.first()))
                throw new SandboxException("pattern '" + id + "' bond references unknown atom '" + bond.first() + "'");
            if (!byLabel.containsKey(bond.second()))
                throw new SandboxException("pattern '" + id + "' bond references unknown atom '" + bond.second() + "'");
            LabelPair pair = new LabelPair(bond.first(), bond.second());
            if (byPair.put(pair, bond) != null)
                throw new SandboxException("pattern '" + id + "' declares duplicate bond " + pair);
        }
        this.bondsByLabelPair = Collections.unmodifiableMap(byPair);
    }

    public static Builder builder(String id, String name)
    {
        return new Builder(id, name);
    }

    public static Builder builder(String id)
    {
        return new Builder(id, id);
    }

    public String id()
    {
        return id;
    }

    public String name()
    {
        return name;
    }

    public String description()
    {
        return description;
    }

    public List<PatternAtom> atoms()
    {
        return atoms;
    }

    public List<PatternBond> bonds()
    {
        return bonds;
    }

    public Set<String> labels()
    {
        return atomsByLabel.keySet();
    }

    public Optional<PatternAtom> atom(String label)
    {
        return Optional.ofNullable(atomsByLabel.get(label));
    }

    public Optional<PatternBond> bond(String first, String second)
    {
        return Optional.ofNullable(bondsByLabelPair.get(new LabelPair(first, second)));
    }

    /** Number of pattern bonds incident to a label (used for matching order only). */
    public int patternDegree(String label)
    {
        int degree = 0;
        for (PatternBond bond : bonds)
            if (bond.first().equals(label) || bond.second().equals(label)) degree++;
        return degree;
    }

    @Override
    public boolean equals(Object other)
    {
        if (this == other) return true;
        if (!(other instanceof FunctionalGroupPattern pattern)) return false;
        return id.equals(pattern.id)
                && name.equals(pattern.name)
                && description.equals(pattern.description)
                && atoms.equals(pattern.atoms)
                && bonds.equals(pattern.bonds);
    }

    @Override
    public int hashCode()
    {
        int result = id.hashCode();
        result = 31 * result + name.hashCode();
        result = 31 * result + description.hashCode();
        result = 31 * result + atoms.hashCode();
        result = 31 * result + bonds.hashCode();
        return result;
    }

    @Override
    public String toString()
    {
        return "Pattern{" + id + ", atoms=" + atoms.size() + ", bonds=" + bonds.size() + '}';
    }

    private record LabelPair(String first, String second)
    {
        private LabelPair
        {
            if (first.compareTo(second) > 0)
            {
                String swap = first;
                first = second;
                second = swap;
            }
        }
    }

    /** Fluent pattern builder with validation at {@link #build()}. */
    public static final class Builder
    {
        private final String id;
        private String name;
        private String description = "";
        private final List<PatternAtom> atoms = new ArrayList<>();
        private final List<PatternBond> bonds = new ArrayList<>();

        private Builder(String id, String name)
        {
            this.id = id;
            this.name = name;
        }

        public Builder description(String value)
        {
            this.description = value == null ? "" : value;
            return this;
        }

        public Builder atom(PatternAtom atom)
        {
            if (atom == null) throw new SandboxException("pattern atom must not be null");
            atoms.add(atom);
            return this;
        }

        public Builder atom(PatternAtom.Builder atom)
        {
            return atom(atom.build());
        }

        public Builder atom(String label, String element)
        {
            return atom(PatternAtom.builder(label).element(element).build());
        }

        public Builder bond(String first, String second, int... orders)
        {
            bonds.add(PatternBond.of(first, second, orders));
            return this;
        }

        public FunctionalGroupPattern build()
        {
            return new FunctionalGroupPattern(id, name, description, atoms, bonds);
        }
    }
}
