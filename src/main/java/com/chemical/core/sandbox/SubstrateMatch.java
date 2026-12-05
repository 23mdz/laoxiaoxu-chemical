package com.chemical.core.sandbox;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One substrate-slot match inside a {@link ReactionSite}.
 *
 * <p>{@link #atoms()} maps pattern labels to atom indices of the matched
 * reactant's hydrogen-normalized graph; {@link #originalAtoms()} maps the same
 * labels back to the atom indices of the graph the caller supplied
 * ({@link Reactant#graph()}). The union-graph indices used internally by the
 * transformation are intentionally not public API.</p>
 */
public final class SubstrateMatch
{
    private final String slotKey;
    private final int reactantIndex;
    private final Map<String, Integer> atoms;
    private final Map<String, Integer> originalAtoms;
    private final Map<String, Integer> unionAtoms;

    SubstrateMatch(String slotKey,
                   int reactantIndex,
                   Map<String, Integer> atoms,
                   Map<String, Integer> originalAtoms,
                   Map<String, Integer> unionAtoms)
    {
        if (slotKey == null || slotKey.isBlank())
            throw new SandboxException("substrate match slot key must not be blank");
        if (reactantIndex < 0)
            throw new SandboxException("substrate match reactant index must be >= 0");
        this.slotKey = slotKey;
        this.reactantIndex = reactantIndex;
        this.atoms = Collections.unmodifiableMap(new LinkedHashMap<>(atoms));
        this.originalAtoms = Collections.unmodifiableMap(new LinkedHashMap<>(originalAtoms));
        this.unionAtoms = Collections.unmodifiableMap(new LinkedHashMap<>(unionAtoms));
    }

    public String slotKey()
    {
        return slotKey;
    }

    public int reactantIndex()
    {
        return reactantIndex;
    }

    /** Pattern label -> normalized atom index inside the matched reactant. */
    public Map<String, Integer> atoms()
    {
        return atoms;
    }

    /** Pattern label -> original atom index inside the caller-supplied reactant graph. */
    public Map<String, Integer> originalAtoms()
    {
        return originalAtoms;
    }

    public int atom(String patternLabel)
    {
        Integer index = atoms.get(patternLabel);
        if (index == null)
            throw new SandboxException("slot '" + slotKey + "' match has no pattern atom '" + patternLabel + "'");
        return index;
    }

    public int originalAtom(String patternLabel)
    {
        Integer index = originalAtoms.get(patternLabel);
        if (index == null)
            throw new SandboxException("slot '" + slotKey + "' match has no pattern atom '" + patternLabel + "'");
        return index;
    }

    Map<String, Integer> unionAtoms()
    {
        return unionAtoms;
    }

    @Override
    public String toString()
    {
        return slotKey + "@reactant" + reactantIndex + atoms;
    }
}
