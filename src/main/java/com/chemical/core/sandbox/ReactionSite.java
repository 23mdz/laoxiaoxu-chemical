package com.chemical.core.sandbox;

import java.util.List;
import java.util.Optional;

/**
 * One complete assignment of a template's substrate slots to reactant atoms.
 * Sites are enumerated deterministically (slot order, then match order) and are
 * deduplicated only at the product level via canonical structure keys, because
 * symmetry-equivalent sites intentionally produce the same product.
 */
public record ReactionSite(int index, List<SubstrateMatch> matches)
{
    public ReactionSite
    {
        if (index < 0) throw new SandboxException("site index must be >= 0");
        matches = matches == null ? List.of() : List.copyOf(matches);
    }

    public Optional<SubstrateMatch> match(String slotKey)
    {
        for (SubstrateMatch match : matches)
            if (match.slotKey().equals(slotKey)) return Optional.of(match);
        return Optional.empty();
    }

    public SubstrateMatch require(String slotKey)
    {
        return match(slotKey).orElseThrow(() ->
                new SandboxException("site " + index + " has no match for slot '" + slotKey + "'"));
    }

    public int atom(String slotKey, String patternLabel)
    {
        return require(slotKey).atom(patternLabel);
    }

    public int originalAtom(String slotKey, String patternLabel)
    {
        return require(slotKey).originalAtom(patternLabel);
    }

    @Override
    public String toString()
    {
        return "ReactionSite{" + index + ", " + matches + '}';
    }
}
