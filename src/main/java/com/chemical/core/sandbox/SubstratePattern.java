package com.chemical.core.sandbox;

/**
 * One substrate slot of a reaction template: a named substructure pattern plus
 * an optional reactant-index restriction.
 *
 * <p>{@code reactantIndex >= 0} means the slot only matches the reactant at that
 * position in the list passed to
 * {@link MolecularGraphTransformation#apply(ReactionTemplate, java.util.List)}.
 * {@code -1} means "any reactant". Every matched slot must map entirely into a
 * single reactant graph; a pattern never spans two separate reactants.</p>
 */
public record SubstratePattern(String key, FunctionalGroupPattern pattern, int reactantIndex)
{
    public SubstratePattern
    {
        if (key == null || key.isBlank())
            throw new SandboxException("substrate slot key must not be blank");
        if (pattern == null)
            throw new SandboxException("substrate slot '" + key + "' pattern must not be null");
        if (reactantIndex < -1)
            throw new SandboxException("substrate slot '" + key + "' reactant index must be >= -1");
    }

    public static SubstratePattern of(String key, FunctionalGroupPattern pattern)
    {
        return new SubstratePattern(key, pattern, -1);
    }

    public static SubstratePattern of(String key, FunctionalGroupPattern pattern, int reactantIndex)
    {
        return new SubstratePattern(key, pattern, reactantIndex);
    }

    public boolean matchesAnyReactant()
    {
        return reactantIndex < 0;
    }
}
