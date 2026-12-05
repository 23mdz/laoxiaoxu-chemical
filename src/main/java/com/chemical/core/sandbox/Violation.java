package com.chemical.core.sandbox;

/**
 * One structured problem found while validating a graph, a reaction balance or
 * a template application. Violations are data (not exceptions) so callers can
 * collect all problems of one candidate before deciding what to reject.
 */
public record Violation(Kind kind, String message)
{
    public enum Kind
    {
        /** Malformed graph/template definition (should normally have thrown earlier). */
        INVALID_GRAPH,
        /** Element is not in the sandbox element table; formula/mass cannot be computed. */
        UNKNOWN_ELEMENT,
        /** Atom violates the common-valence electron/coordination rules. */
        VALENCE,
        /** Left/right element counts differ. */
        ELEMENT_IMBALANCE,
        /** Left/right mass differs beyond tolerance (e.g. isotope/bookkeeping error). */
        MASS_IMBALANCE,
        /** Left/right total formal charge differs. */
        CHARGE_IMBALANCE,
        /** A product/byproduct graph has no atoms. */
        EMPTY_STRUCTURE,
        /** A template bond add/remove/order edit could not be applied. */
        BOND_EDIT,
        /** A template atom edit could not be applied. */
        ATOM_EDIT,
        /** Template metadata is internally inconsistent at application time. */
        TEMPLATE,
        /** Template application conditions were not met. */
        CONDITION
    }

    public Violation
    {
        if (kind == null) throw new SandboxException("violation kind must not be null");
        if (message == null || message.isBlank())
            throw new SandboxException("violation message must not be blank");
    }

    @Override
    public String toString()
    {
        return kind + ": " + message;
    }
}
