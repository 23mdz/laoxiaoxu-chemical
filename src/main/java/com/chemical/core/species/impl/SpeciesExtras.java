package com.chemical.core.species.impl;

import com.chemical.core.species.SpeciesApi.Atom;
import com.chemical.core.species.SpeciesApi.Bond;
import com.chemical.core.species.SpeciesApi.PropertyValue;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Optional per-species data that is not part of the legacy {@code Substance}
 * record: functional-group tags, an optional atom/bond graph and property
 * values with provenance.
 *
 * <p>Kept as a separate, immutable value object so old substance JSON (which
 * only declares id/formula/state/...) keeps loading unchanged: absence of the
 * new fields simply produces {@link #EMPTY}.</p>
 *
 * <p>Structural validation here is schema-level only (bond endpoints must
 * reference existing atoms, no duplicate bonds, no duplicate property names).
 * Checking the graph against the formula string needs the formula parser and
 * happens in the data-loading layer.</p>
 */
public record SpeciesExtras(List<String> functionalGroups,
                            List<Atom> atoms,
                            List<Bond> bonds,
                            List<PropertyValue> properties)
{
    public static final SpeciesExtras EMPTY = new SpeciesExtras(List.of(), List.of(), List.of(), List.of());

    public SpeciesExtras
    {
        functionalGroups = functionalGroups == null ? List.of() : List.copyOf(functionalGroups);
        atoms = atoms == null ? List.of() : List.copyOf(atoms);
        bonds = bonds == null ? List.of() : List.copyOf(bonds);
        properties = properties == null ? List.of() : List.copyOf(properties);

        for (String group : functionalGroups)
            if (group == null || group.isBlank())
                throw new IllegalArgumentException("functional group name must not be blank");

        if (!bonds.isEmpty())
        {
            if (atoms.isEmpty())
                throw new IllegalArgumentException("structure declares bonds but no atoms");
            Set<Long> seen = new LinkedHashSet<>();
            for (Bond bond : bonds)
            {
                if (bond.first() >= atoms.size() || bond.second() >= atoms.size())
                    throw new IllegalArgumentException("bond " + bond.first() + "-" + bond.second()
                            + " is outside the " + atoms.size() + " declared atoms");
                long key = pairKey(bond.first(), bond.second());
                if (!seen.add(key))
                    throw new IllegalArgumentException("duplicate bond " + bond.first() + "-" + bond.second());
            }
        }

        Map<String, PropertyValue> byName = new LinkedHashMap<>();
        for (PropertyValue property : properties)
        {
            if (property == null)
                throw new IllegalArgumentException("null property value");
            if (byName.put(property.name(), property) != null)
                throw new IllegalArgumentException("duplicate property '" + property.name() + "'");
        }
    }

    private static long pairKey(int a, int b)
    {
        int lo = Math.min(a, b);
        int hi = Math.max(a, b);
        return ((long) lo << 32) | (hi & 0xFFFFFFFFL);
    }

    public boolean hasStructure()
    {
        return !atoms.isEmpty();
    }

    /** Total formal charge of the declared structure; 0 when no structure is authored. */
    public int totalFormalCharge()
    {
        int total = 0;
        for (Atom atom : atoms) total += atom.formalCharge();
        return total;
    }

    /** Property access by name, for callers that only need a few values. */
    public java.util.Optional<PropertyValue> property(String name)
    {
        for (PropertyValue property : properties)
            if (property.name().equals(name)) return java.util.Optional.of(property);
        return java.util.Optional.empty();
    }
}
