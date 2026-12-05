package com.chemical.core.sandbox;

/**
 * One bond between two atom indices of a {@link MolecularGraph}. Endpoints are
 * normalized so that {@code first < second}; bond order is 1..3 (aromatic rings
 * are authored as alternating single/double bonds, matching the P3 species
 * data convention).
 */
public record Bond(int first, int second, int order)
{
    public Bond
    {
        if (first < 0 || second < 0)
            throw new SandboxException("bond endpoints must be >= 0, got " + first + "-" + second);
        if (first == second)
            throw new SandboxException("bond endpoints must differ, got " + first + "-" + second);
        if (order < 1 || order > 3)
            throw new SandboxException("bond order must be 1..3, got " + order);
        if (first > second)
        {
            int swap = first;
            first = second;
            second = swap;
        }
    }

    public static Bond of(int first, int second, int order)
    {
        return new Bond(first, second, order);
    }

    public int other(int atom)
    {
        if (atom == first) return second;
        if (atom == second) return first;
        throw new SandboxException("atom " + atom + " is not an endpoint of bond " + first + "-" + second);
    }
}
