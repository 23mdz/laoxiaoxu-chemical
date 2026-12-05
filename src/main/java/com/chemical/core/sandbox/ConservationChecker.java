package com.chemical.core.sandbox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Element, mass and formal-charge balance gate for graph reactions.
 *
 * <p>Counts include implicit hydrogens ({@link MolecularFormula} semantics).
 * Mass is computed from {@link MolecularGraph#molarMass()} so explicit isotope
 * mass numbers are respected; a reaction that changes an isotope label while
 * keeping element counts equal is still rejected by the mass check.</p>
 *
 * <p>The checker is symmetric: reactants and products are plain graph lists.
 * It does not do stoichiometric coefficients, conversion or thermodynamics.</p>
 */
public final class ConservationChecker
{
    public static final double DEFAULT_RELATIVE_TOLERANCE = 1e-9;

    private ConservationChecker()
    {
    }

    public static Report check(List<MolecularGraph> reactants, List<MolecularGraph> products)
    {
        return check(reactants, products, DEFAULT_RELATIVE_TOLERANCE);
    }

    public static Report check(List<MolecularGraph> reactants,
                               List<MolecularGraph> products,
                               double relativeTolerance)
    {
        if (reactants == null) throw new SandboxException("reactants must not be null");
        if (products == null) throw new SandboxException("products must not be null");
        if (!(relativeTolerance >= 0.0) || !Double.isFinite(relativeTolerance))
            throw new SandboxException("relative tolerance must be finite and >= 0, got " + relativeTolerance);
        List<Violation> violations = new ArrayList<>();

        Map<String, Integer> leftElements = elementCounts(reactants);
        Map<String, Integer> rightElements = elementCounts(products);
        TreeSet<String> symbols = new TreeSet<>();
        symbols.addAll(leftElements.keySet());
        symbols.addAll(rightElements.keySet());
        for (String symbol : symbols)
        {
            int left = leftElements.getOrDefault(symbol, 0);
            int right = rightElements.getOrDefault(symbol, 0);
            if (left != right)
            {
                violations.add(new Violation(Violation.Kind.ELEMENT_IMBALANCE,
                        "element " + symbol + ": reactants " + left + ", products " + right));
            }
        }

        int leftCharge = totalCharge(reactants);
        int rightCharge = totalCharge(products);
        if (leftCharge != rightCharge)
        {
            violations.add(new Violation(Violation.Kind.CHARGE_IMBALANCE,
                    "total formal charge: reactants " + leftCharge + ", products " + rightCharge));
        }

        try
        {
            double leftMass = totalMass(reactants);
            double rightMass = totalMass(products);
            double scale = Math.max(1.0, Math.max(Math.abs(leftMass), Math.abs(rightMass)));
            if (Math.abs(leftMass - rightMass) > relativeTolerance * scale)
            {
                violations.add(new Violation(Violation.Kind.MASS_IMBALANCE,
                        "mass: reactants " + leftMass + " g/mol, products " + rightMass + " g/mol"));
            }
        }
        catch (SandboxException exception)
        {
            violations.add(new Violation(Violation.Kind.UNKNOWN_ELEMENT, exception.getMessage()));
        }
        return new Report(List.copyOf(violations));
    }

    private static Map<String, Integer> elementCounts(List<MolecularGraph> graphs)
    {
        Map<String, Integer> counts = new TreeMap<>();
        for (MolecularGraph graph : graphs)
        {
            if (graph == null) throw new SandboxException("reaction side contains a null graph");
            for (Atom atom : graph.atoms())
            {
                counts.merge(atom.element(), 1, Integer::sum);
                if (atom.implicitHydrogens() > 0)
                    counts.merge("H", atom.implicitHydrogens(), Integer::sum);
            }
        }
        return counts;
    }

    private static int totalCharge(List<MolecularGraph> graphs)
    {
        int charge = 0;
        for (MolecularGraph graph : graphs)
            for (Atom atom : graph.atoms()) charge += atom.formalCharge();
        return charge;
    }

    private static double totalMass(List<MolecularGraph> graphs)
    {
        double mass = 0.0;
        for (MolecularGraph graph : graphs) mass += graph.molarMass();
        return mass;
    }

    public record Report(List<Violation> violations)
    {
        public Report
        {
            violations = violations == null ? List.of() : List.copyOf(violations);
        }

        public boolean balanced()
        {
            return violations.isEmpty();
        }

        public List<Violation> violations()
        {
            return violations;
        }
    }
}
