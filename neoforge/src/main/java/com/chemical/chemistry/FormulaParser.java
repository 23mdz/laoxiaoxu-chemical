package com.chemical.chemistry;

import com.chemical.api.SubstanceState;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Parses chemical formulas like "H2O", "C2H5OH", "Ca(OH)2", "CuSO4·5H2O"
 * into elemental compositions and guesses the aggregation state of unknown
 * formulas.
 *
 * <p>State annotations written as a trailing group ("HCl(aq)", "H2O(l)",
 * "CO2(g)") are accepted and ignored: they describe the physical state, not
 * the composition, so "HCl(aq)" parses as HCl. Only the annotation words are
 * skipped; any other non-element group is still rejected.</p>
 */
public final class FormulaParser
{
    private FormulaParser()
    {
    }

    /** Physical-state annotations that may appear as a parenthesised group. */
    private static final Set<String> STATE_ANNOTATIONS = Set.of("s", "l", "g", "aq", "solid", "liquid", "gas", "aqueous");

    public record Composition(Map<String, Integer> elements, double molarMass)
    {
        public int count(String element)
        {
            return elements.getOrDefault(element, 0);
        }
    }

    /** Standard atomic masses (g/mol). */
    public static final Map<String, Double> MASSES = Map.ofEntries(
            Map.entry("H", 1.008), Map.entry("He", 4.0026), Map.entry("Li", 6.94),
            Map.entry("Be", 9.0122), Map.entry("B", 10.81), Map.entry("C", 12.011),
            Map.entry("N", 14.007), Map.entry("O", 15.999), Map.entry("F", 18.998),
            Map.entry("Ne", 20.180), Map.entry("Na", 22.990), Map.entry("Mg", 24.305),
            Map.entry("Al", 26.982), Map.entry("Si", 28.085), Map.entry("P", 30.974),
            Map.entry("S", 32.06), Map.entry("Cl", 35.45), Map.entry("Ar", 39.948),
            Map.entry("K", 39.098), Map.entry("Ca", 40.078), Map.entry("Ti", 47.867),
            Map.entry("Cr", 51.996), Map.entry("Mn", 54.938), Map.entry("Fe", 55.845),
            Map.entry("Co", 58.933), Map.entry("Ni", 58.693), Map.entry("Cu", 63.546),
            Map.entry("Zn", 65.38), Map.entry("As", 74.922), Map.entry("Se", 78.971),
            Map.entry("Br", 79.904), Map.entry("Kr", 83.798), Map.entry("Sr", 87.62),
            Map.entry("Mo", 95.95), Map.entry("Ag", 107.87), Map.entry("Cd", 112.41),
            Map.entry("Sn", 118.71), Map.entry("Sb", 121.76), Map.entry("Te", 127.60),
            Map.entry("I", 126.90), Map.entry("Xe", 131.29), Map.entry("Ba", 137.33),
            Map.entry("W", 183.84), Map.entry("Pt", 195.08), Map.entry("Au", 196.97),
            Map.entry("Hg", 200.59), Map.entry("Pb", 207.2), Map.entry("Bi", 208.98),
            Map.entry("Rn", 222.0), Map.entry("U", 238.03)
    );

    /** Boiling points of elements at 1 atm (celsius), for state guessing. */    private static final Map<String, Double> ELEMENT_BP = Map.ofEntries(
            Map.entry("He", -268.9), Map.entry("Ne", -246.1), Map.entry("Ar", -185.8),
            Map.entry("Kr", -153.4), Map.entry("Xe", -108.1), Map.entry("Rn", -61.8),
            Map.entry("H", -252.9), Map.entry("N", -195.8), Map.entry("O", -183.0),
            Map.entry("F", -188.1), Map.entry("Cl", -34.0), Map.entry("Br", 58.8),
            Map.entry("I", 184.3), Map.entry("P", 280.5), Map.entry("S", 444.6),
            Map.entry("Hg", 356.7)
    );

    /** Melting points of a few liquid-at-RT elements (celsius). */
    private static final Map<String, Double> ELEMENT_MP = Map.ofEntries(
            Map.entry("Hg", -38.8), Map.entry("Br", -7.2), Map.entry("Cs", 28.4),
            Map.entry("Ga", 29.8), Map.entry("Rb", 39.3), Map.entry("P", 44.1)
    );

    /** Common compounds that are gases at 25 C / 1 atm. */
    private static final Set<String> GAS_FORMULAS = Set.of(
            "H2", "O2", "O3", "N2", "Cl2", "F2", "CO", "CO2", "NH3", "CH4",
            "C2H2", "C2H4", "C2H6", "C3H8", "C4H10", "HCL", "H2S", "SO2",
            "NO", "NO2", "N2O", "CH2O", "CH3CL", "C2H5CL", "HF", "HCN", "PH3"
    );

    /** Common organic liquids at 25 C / 1 atm. */
    private static final Set<String> LIQUID_FORMULAS = Set.of(
            "H2O", "CH3OH", "C2H5OH", "C3H7OH", "C4H9OH", "CH3COOH", "C6H6",
            "C7H8", "C8H10", "C3H6O", "C4H10O", "C4H8O2", "C6H14", "C5H12",
            "H2SO4", "HNO3", "H3PO4", "CH3COCH3", "C3H8O3", "C6H5CL", "C2H4O2"
    );

    /** Formulas longer than this are rejected instead of being parsed. */
    private static final int MAX_FORMULA_LENGTH = 512;
    /** Deepest parenthesis nesting accepted (guards the recursive parser). */
    private static final int MAX_NESTING = 16;
    /** Different elements accepted in one formula. */
    private static final int MAX_ELEMENTS = 128;

    /**
     * Parses a formula string. Supports parentheses, counts and hydrates
     * (the "·5H2O" part is folded into the composition).
     */
    public static Composition parse(String formula)
    {
        if (formula == null) throw new IllegalArgumentException("null formula");
        if (formula.length() > MAX_FORMULA_LENGTH)
            throw new IllegalArgumentException("formula too long (" + formula.length() + ")");
        String cleaned = formula.replace(" ", "").replace("·", ".").replace("*", ".");
        Map<String, Integer> elements = new LinkedHashMap<>();
        int dotIdx = cleaned.indexOf('.');
        if (dotIdx >= 0)
        {
            parsePart(cleaned.substring(0, dotIdx), elements, 0);
            if (dotIdx + 1 < cleaned.length())
            {
                int n = 1;
                int j = dotIdx + 1;
                if (j < cleaned.length() && Character.isDigit(cleaned.charAt(j)))
                {
                    int start = j;
                    while (j < cleaned.length() && Character.isDigit(cleaned.charAt(j))) j++;
                    n = Integer.parseInt(cleaned.substring(start, j));
                }
                Map<String, Integer> rest = new LinkedHashMap<>();
                parsePart(cleaned.substring(j), rest, 0);
                merge(elements, rest, n);
            }
            return compositionOf(elements);
        }
        parsePart(cleaned, elements, 0);
        return compositionOf(elements);
    }

    private static void parsePart(String s, Map<String, Integer> out, int depth)
    {
        if (depth > MAX_NESTING)
            throw new IllegalArgumentException("formula nested too deeply (" + depth + ")");
        if (out.size() > MAX_ELEMENTS)
            throw new IllegalArgumentException("formula has too many elements");
        int i = 0;
        int n = s.length();
        while (i < n)
        {
            char c = s.charAt(i);
            if (c == '(')
            {
                int open = 1;
                int j = i + 1;
                while (j < n && open > 0)
                {
                    if (s.charAt(j) == '(') open++;
                    else if (s.charAt(j) == ')') open--;
                    j++;
                }
                if (open != 0) throw new IllegalArgumentException("unbalanced parentheses: " + s);
                String inner = s.substring(i + 1, j - 1);
                int mult = 1;
                if (j < n && Character.isDigit(s.charAt(j)))
                {
                    int start = j;
                    while (j < n && Character.isDigit(s.charAt(j))) j++;
                    mult = Integer.parseInt(s.substring(start, j));
                }
                if (isStateAnnotation(inner))
                {
                    // "(aq)"/"(l)"/... describes the phase; it carries no atoms
                    if (mult != 1) throw new IllegalArgumentException("state annotation cannot have a multiplier: " + inner + mult);
                    i = j;
                    continue;
                }
                Map<String, Integer> sub = new LinkedHashMap<>();
                parsePart(inner, sub, depth + 1);
                merge(out, sub, mult);
                i = j;
            }
            else if (Character.isUpperCase(c))
            {
                int j = i + 1;
                if (j < n && Character.isLowerCase(s.charAt(j))) j++;
                String el = s.substring(i, j);
                if (!MASSES.containsKey(el)) throw new IllegalArgumentException("unknown element: " + el);
                int count = 1;
                if (j < n && Character.isDigit(s.charAt(j)))
                {
                    int start = j;
                    while (j < n && Character.isDigit(s.charAt(j))) j++;
                    count = Integer.parseInt(s.substring(start, j));
                }
                out.merge(el, count, Integer::sum);
                i = j;
            }
            else
            {
                throw new IllegalArgumentException("unexpected character '" + c + "' in " + s);
            }
        }
    }

    private static boolean isStateAnnotation(String inner)
    {
        return STATE_ANNOTATIONS.contains(inner.trim().toLowerCase(java.util.Locale.ROOT));
    }

    private static void merge(Map<String, Integer> target, Map<String, Integer> src, int mult)
    {
        src.forEach((k, v) -> target.merge(k, v * mult, Integer::sum));
    }

    private static Composition compositionOf(Map<String, Integer> elements)
    {
        double mass = 0;
        for (var e : elements.entrySet()) mass += MASSES.get(e.getKey()) * e.getValue();
        return new Composition(Map.copyOf(elements), mass);
    }

    /**
     * Guesses the state of a formula that is not in the substance registry.
     * Known gas/liquid tables first, then element boiling points, then
     * simple heuristics (metals -> solid, small organic C/H/O -> liquid).
     */
    public static SubstanceState guessState(String formula, Composition comp)
    {
        String f = formula.replace(" ", "").toUpperCase();
        if (GAS_FORMULAS.contains(f)) return SubstanceState.GAS;
        if (LIQUID_FORMULAS.contains(f)) return SubstanceState.LIQUID;
        if (comp.elements().size() == 1)
        {
            String el = comp.elements().keySet().iterator().next();
            Double bp = ELEMENT_BP.get(el);
            if (bp != null && bp < 25) return SubstanceState.GAS;
            Double mp = ELEMENT_MP.get(el);
            if (mp != null && mp < 25) return SubstanceState.LIQUID;
            return SubstanceState.SOLID;
        }
        boolean hasMetal = comp.elements().keySet().stream()
                .anyMatch(el -> !Set.of("H", "C", "N", "O", "F", "Cl", "Br", "I", "S", "P").contains(el));
        if (hasMetal) return SubstanceState.SOLID;
        double mm = comp.molarMass();
        if (mm < 30 && comp.count("H") >= 2) return SubstanceState.GAS;
        if (mm < 300 && comp.count("O") >= 1) return SubstanceState.LIQUID;
        return SubstanceState.SOLID;
    }
}
