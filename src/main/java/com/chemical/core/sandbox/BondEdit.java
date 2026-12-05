package com.chemical.core.sandbox;

/**
 * One bond mutation of a reaction template, expressed in <em>product</em>
 * atom-label space. Edits are applied in declaration order, so a template may
 * remove a bond and later add/order another one deterministically.
 */
public sealed interface BondEdit permits BondEdit.Add, BondEdit.Remove, BondEdit.SetOrder
{
    String first();

    String second();

    /** Add a bond that must not already exist. */
    record Add(String first, String second, int order) implements BondEdit
    {
        public Add
        {
            requireEndpoints(first, second);
            if (order < 1 || order > 3)
                throw new SandboxException("added bond order must be 1..3, got " + order);
        }
    }

    /** Remove a bond that must currently exist. */
    record Remove(String first, String second) implements BondEdit
    {
        public Remove
        {
            requireEndpoints(first, second);
        }
    }

    /** Change the order of a bond that must currently exist. */
    record SetOrder(String first, String second, int order) implements BondEdit
    {
        public SetOrder
        {
            requireEndpoints(first, second);
            if (order < 1 || order > 3)
                throw new SandboxException("bond order change must be 1..3, got " + order);
        }
    }

    private static void requireEndpoints(String first, String second)
    {
        if (first == null || first.isBlank())
            throw new SandboxException("bond edit first label must not be blank");
        if (second == null || second.isBlank())
            throw new SandboxException("bond edit second label must not be blank");
        if (first.equals(second))
            throw new SandboxException("bond edit endpoints must differ: " + first);
    }
}
