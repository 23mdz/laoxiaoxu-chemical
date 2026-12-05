package com.chemical.core.sandbox;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Element composition, Hill formula and molar mass of a sandbox graph.
 *
 * <p>Explicit atoms and implicit hydrogens are both counted. Isotope mass
 * numbers do not change the element count (a deuterium atom still counts as H)
 * but affect {@link MolecularGraph#molarMass()}; use that method when isotope
 * mass balance matters.</p>
 *
 * <p>Hill ordering is used: C first, then H, then other elements alphabetically;
 * when carbon is absent all elements are alphabetical (so hydrogen chloride is
 * {@code ClH} in strict Hill notation).</p>
 */
public final class MolecularFormula
{
    private final Map<String, Integer> elements;
    private final int charge;

    private MolecularFormula(TreeMap<String, Integer> elements, int charge)
    {
        this.elements = Collections.unmodifiableMap(elements);
        this.charge = charge;
    }

    public static MolecularFormula of(MolecularGraph graph)
    {
        if (graph == null) throw new SandboxException("graph must not be null");
        TreeMap<String, Integer> counts = new TreeMap<>();
        int totalCharge = 0;
        for (Atom atom : graph.atoms())
        {
            counts.merge(atom.element(), 1, Integer::sum);
            if (atom.implicitHydrogens() > 0)
                counts.merge("H", atom.implicitHydrogens(), Integer::sum);
            totalCharge += atom.formalCharge();
        }
        return new MolecularFormula(counts, totalCharge);
    }

    public Map<String, Integer> elements()
    {
        return elements;
    }

    public int count(String element)
    {
        if (element == null) return 0;
        return elements.getOrDefault(ElementTable.canonicalSymbol(element), 0);
    }

    public int totalAtomCount()
    {
        int total = 0;
        for (int count : elements.values()) total += count;
        return total;
    }

    public int charge()
    {
        return charge;
    }

    public double molarMass()
    {
        double mass = 0.0;
        for (Map.Entry<String, Integer> entry : elements.entrySet())
            mass += ElementTable.atomicMass(entry.getKey()) * entry.getValue();
        return mass;
    }

    public String hillFormula()
    {
        StringBuilder formula = new StringBuilder();
        Integer carbon = elements.get("C");
        if (carbon != null)
        {
            append(formula, "C", carbon);
            Integer hydrogen = elements.get("H");
            if (hydrogen != null) append(formula, "H", hydrogen);
            for (Map.Entry<String, Integer> entry : elements.entrySet())
            {
                if (entry.getKey().equals("C") || entry.getKey().equals("H")) continue;
                append(formula, entry.getKey(), entry.getValue());
            }
        }
        else
        {
            for (Map.Entry<String, Integer> entry : elements.entrySet())
                append(formula, entry.getKey(), entry.getValue());
        }
        return formula.toString();
    }

    /** Hill formula with the total formal charge suffix, e.g. {@code "NH4+"}. */
    public String formulaWithCharge()
    {
        if (charge == 0) return hillFormula();
        if (charge == 1) return hillFormula() + "+";
        if (charge == -1) return hillFormula() + "-";
        return hillFormula() + (charge > 0 ? charge + "+" : (-charge) + "-");
    }

    private static void append(StringBuilder formula, String element, int count)
    {
        if (count <= 0) return;
        formula.append(element);
        if (count != 1) formula.append(count);
    }

    @Override
    public boolean equals(Object other)
    {
        if (this == other) return true;
        if (!(other instanceof MolecularFormula formula)) return false;
        return charge == formula.charge && elements.equals(formula.elements);
    }

    @Override
    public int hashCode()
    {
        return 31 * elements.hashCode() + charge;
    }

    @Override
    public String toString()
    {
        return formulaWithCharge();
    }
}
