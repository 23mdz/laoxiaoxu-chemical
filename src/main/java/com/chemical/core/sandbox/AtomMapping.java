package com.chemical.core.sandbox;

/**
 * Explicit template atom mapping: a matched substrate pattern atom is retained
 * in the product under a product label. Substrate atoms declared by a matched
 * pattern but absent from the mapping are consumed (removed with their bonds);
 * their elements must be accounted for by byproducts, which is enforced by the
 * element/mass conservation gate at application time.
 */
public record AtomMapping(String substrateAtom, String productAtom)
{
    public AtomMapping
    {
        if (substrateAtom == null || substrateAtom.isBlank())
            throw new SandboxException("mapping substrate atom label must not be blank");
        if (productAtom == null || productAtom.isBlank())
            throw new SandboxException("mapping product atom label must not be blank");
    }
}
