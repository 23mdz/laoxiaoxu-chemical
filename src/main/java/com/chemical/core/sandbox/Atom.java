package com.chemical.core.sandbox;

/**
 * One atom of a sandbox molecular graph.
 *
 * @param element          canonical element symbol (case-insensitive input)
 * @param formalCharge     formal charge, e.g. +1 for ammonium nitrogen
 * @param implicitHydrogens number of hydrogens attached but not materialized as
 *                          separate atoms; explicit terminal H atoms may be
 *                          folded into this value by {@link HydrogenNormalizer}
 * @param massNumber       optional isotope mass number, {@code 0} means
 *                          natural/unspecified
 */
public record Atom(String element, int formalCharge, int implicitHydrogens, int massNumber)
{
    public Atom
    {
        if (element == null || element.isBlank())
            throw new SandboxException("atom element must not be blank");
        element = ElementTable.canonicalSymbol(element);
        if (implicitHydrogens < 0)
            throw new SandboxException("implicit hydrogen count must be >= 0, got " + implicitHydrogens);
        if (massNumber < 0)
            throw new SandboxException("mass number must be >= 0 (0 = natural abundance), got " + massNumber);
    }

    public static Atom of(String element)
    {
        return new Atom(element, 0, 0, 0);
    }

    public static Atom of(String element, int formalCharge)
    {
        return new Atom(element, formalCharge, 0, 0);
    }

    public static Atom of(String element, int formalCharge, int implicitHydrogens)
    {
        return new Atom(element, formalCharge, implicitHydrogens, 0);
    }

    public static Atom of(String element, int formalCharge, int implicitHydrogens, int massNumber)
    {
        return new Atom(element, formalCharge, implicitHydrogens, massNumber);
    }

    public Atom withFormalCharge(int charge)
    {
        return new Atom(element, charge, implicitHydrogens, massNumber);
    }

    public Atom withImplicitHydrogens(int hydrogens)
    {
        return new Atom(element, formalCharge, hydrogens, massNumber);
    }

    public Atom withMassNumber(int isotope)
    {
        return new Atom(element, formalCharge, implicitHydrogens, isotope);
    }

    public boolean isHydrogen()
    {
        return element.equals("H");
    }

    @Override
    public String toString()
    {
        StringBuilder text = new StringBuilder(element);
        if (massNumber > 0) text.append('-').append(massNumber);
        if (formalCharge != 0) text.append(formalCharge > 0 ? "+" : "").append(formalCharge);
        if (implicitHydrogens > 0) text.append('H').append(implicitHydrogens > 1 ? implicitHydrogens : "");
        return text.toString();
    }
}
