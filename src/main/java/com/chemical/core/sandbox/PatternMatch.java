package com.chemical.core.sandbox;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One successful match of a {@link FunctionalGroupPattern} into a
 * hydrogen-normalized host graph.
 *
 * <p>{@link #atoms()} maps pattern atom labels to atom indices of the
 * normalized host; use {@link HydrogenNormalizer.Normalization#originalIndex}
 * when reporting indices of the structure the caller supplied.</p>
 */
public record PatternMatch(String patternId, String patternName, Map<String, Integer> atoms)
{
    public PatternMatch
    {
        if (patternId == null || patternId.isBlank())
            throw new SandboxException("pattern match id must not be blank");
        if (patternName == null || patternName.isBlank())
            throw new SandboxException("pattern match name must not be blank");
        if (atoms == null) throw new SandboxException("pattern match atom map must not be null");
        atoms = Collections.unmodifiableMap(new LinkedHashMap<>(atoms));
    }

    public int atom(String label)
    {
        Integer index = atoms.get(label);
        if (index == null)
            throw new SandboxException("pattern '" + patternId + "' has no atom label '" + label + "'");
        return index;
    }

    /** Distinct host atom indices of this match, sorted ascending. */
    public List<Integer> indices()
    {
        return atoms.values().stream().distinct().sorted().toList();
    }

    @Override
    public String toString()
    {
        return patternId + atoms;
    }
}
