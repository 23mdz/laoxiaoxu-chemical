package com.chemical.core.sandbox;

/**
 * One atom-state mutation of a reaction template, expressed in product
 * atom-label space. Implicit-hydrogen deltas are the normal way to model
 * substitution/elimination without materializing every hydrogen as an atom.
 */
public sealed interface AtomEdit permits AtomEdit.ChangeImplicitHydrogens, AtomEdit.ChangeFormalCharge
{
    String atom();

    /** Add {@code delta} to the atom's implicit hydrogen count (may be negative). */
    record ChangeImplicitHydrogens(String atom, int delta) implements AtomEdit
    {
        public ChangeImplicitHydrogens
        {
            requireAtom(atom);
        }
    }

    /** Add {@code delta} to the atom's formal charge. */
    record ChangeFormalCharge(String atom, int delta) implements AtomEdit
    {
        public ChangeFormalCharge
        {
            requireAtom(atom);
        }
    }

    private static void requireAtom(String atom)
    {
        if (atom == null || atom.isBlank())
            throw new SandboxException("atom edit target must not be blank");
    }
}
