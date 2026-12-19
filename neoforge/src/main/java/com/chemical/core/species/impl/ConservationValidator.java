package com.chemical.core.species.impl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Conservation gate for stoichiometric data: total mass, every element and
 * formal charge must balance between the reactant and product sides.
 *
 * <p>Pure Java and unit-agnostic: amounts are moles, molar masses must use the
 * same mass unit as the caller (legacy substance data uses grams), element
 * counts are integer atom counts from the formula parser. The class does not
 * parse formulas itself; the data layer resolves each species to a
 * {@link Component} (the legacy bridge uses {@code FormulaParser} and
 * {@code SubstanceManager}).</p>
 *
 * <p>Data with a violation must be rejected by the loading path or reported as
 * a problem by {@code tools/audit_data.py}; nothing here silently clamps or
 * repairs.</p>
 */
public final class ConservationValidator
{
    /** Default relative tolerance (2 %) for mass and element comparisons. */
    public static final double DEFAULT_RELATIVE_TOLERANCE = 0.02;

    private ConservationValidator()
    {
    }

    public enum Kind
    {
        MASS,
        ELEMENT,
        CHARGE,
        UNKNOWN_SPECIES,
        INVALID_FORMULA,
        INVALID_AMOUNT
    }

    public record Violation(Kind kind, String message)
    {
        public Violation
        {
            if (kind == null) throw new IllegalArgumentException("violation kind");
            if (message == null || message.isBlank()) throw new IllegalArgumentException("violation message");
        }

        @Override
        public String toString()
        {
            return kind + ": " + message;
        }
    }

    public record Report(List<Violation> violations)
    {
        public Report
        {
            violations = violations == null ? List.of() : List.copyOf(violations);
        }

        public boolean conserved()
        {
            return violations.isEmpty();
        }

        public boolean has(Kind kind)
        {
            for (Violation violation : violations)
                if (violation.kind() == kind) return true;
            return false;
        }

        public List<Violation> of(Kind kind)
        {
            List<Violation> out = new ArrayList<>();
            for (Violation violation : violations)
                if (violation.kind() == kind) out.add(violation);
            return out;
        }

        public String summary()
        {
            if (violations.isEmpty()) return "conserved";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < violations.size(); i++)
            {
                if (i > 0) sb.append("; ");
                sb.append(violations.get(i));
            }
            return sb.toString();
        }
    }

    /**
     * One species participating in a reaction.
     *
     * @param speciesId    stable id (message only)
     * @param formula      formula for messages
     * @param elements     integer atom counts parsed from the formula
     * @param molarMass    grams (or any consistent mass unit) per mole
     * @param moles        amount, mol
     * @param formalCharge charge per formula unit (0 when no structure is authored)
     */
    public record Component(String speciesId,
                            String formula,
                            Map<String, Integer> elements,
                            double molarMass,
                            double moles,
                            int formalCharge)
    {
        public Component
        {
            if (speciesId == null || speciesId.isBlank())
                throw new IllegalArgumentException("species id must not be blank");
            if (formula == null) throw new IllegalArgumentException("formula must not be null");
            if (elements == null) throw new IllegalArgumentException("elements must not be null");
            elements = Map.copyOf(elements);
            if (!Double.isFinite(molarMass) || molarMass <= 0)
                throw new IllegalArgumentException("molar mass must be finite and > 0: " + molarMass);
            if (!Double.isFinite(moles) || moles < 0)
                throw new IllegalArgumentException("moles must be finite and >= 0: " + moles);
        }
    }

    public static Report check(Collection<Component> reactants, Collection<Component> products)
    {
        return check(reactants, products, DEFAULT_RELATIVE_TOLERANCE);
    }

    /**
     * Checks mass, element and charge balance.
     *
     * @param relativeTolerance allowed relative deviation for mass and each
     *                          element (0..1); charge balance is exact up to
     *                          1e-9 mol of elementary charges
     */
    public static Report check(Collection<Component> reactants,
                               Collection<Component> products,
                               double relativeTolerance)
    {
        if (reactants == null) throw new IllegalArgumentException("reactants must not be null");
        if (products == null) throw new IllegalArgumentException("products must not be null");
        if (!Double.isFinite(relativeTolerance) || relativeTolerance < 0 || relativeTolerance >= 1)
            throw new IllegalArgumentException("relative tolerance must be within [0, 1): " + relativeTolerance);

        List<Violation> violations = new ArrayList<>();
        Map<String, Double> leftElements = new LinkedHashMap<>();
        Map<String, Double> rightElements = new LinkedHashMap<>();
        double leftMass = 0;
        double rightMass = 0;
        double leftCharge = 0;
        double rightCharge = 0;
        double leftMoles = 0;
        double rightMoles = 0;

        for (Component component : reactants)
        {
            if (component == null) throw new IllegalArgumentException("null reactant component");
            leftMass += component.moles() * component.molarMass();
            leftCharge += component.moles() * component.formalCharge();
            leftMoles += component.moles();
            accumulate(leftElements, component);
        }
        for (Component component : products)
        {
            if (component == null) throw new IllegalArgumentException("null product component");
            rightMass += component.moles() * component.molarMass();
            rightCharge += component.moles() * component.formalCharge();
            rightMoles += component.moles();
            accumulate(rightElements, component);
        }

        compareMass(leftMass, rightMass, relativeTolerance, violations);

        Set<String> elementNames = new LinkedHashSet<>();
        elementNames.addAll(leftElements.keySet());
        elementNames.addAll(rightElements.keySet());
        for (String element : elementNames)
        {
            double l = leftElements.getOrDefault(element, 0.0);
            double r = rightElements.getOrDefault(element, 0.0);
            double scale = Math.max(Math.max(l, r), 1e-12);
            if (Math.abs(l - r) / scale > relativeTolerance)
                violations.add(new Violation(Kind.ELEMENT, String.format(Locale.ROOT,
                        "element %s not conserved: %.9g mol left, %.9g mol right (%.2f%% off)",
                        element, l, r, 100.0 * Math.abs(l - r) / scale)));
        }

        double chargeScale = Math.max(leftMoles + rightMoles, 1.0);
        double chargeDiff = Math.abs(leftCharge - rightCharge);
        if (chargeDiff > 1e-9 * chargeScale)
            violations.add(new Violation(Kind.CHARGE, String.format(Locale.ROOT,
                    "charge not conserved: %.9g mol e- left, %.9g mol e- right", leftCharge, rightCharge)));

        return new Report(violations);
    }

    private static void accumulate(Map<String, Double> totals, Component component)
    {
        for (Map.Entry<String, Integer> entry : component.elements().entrySet())
        {
            int count = entry.getValue();
            if (count <= 0) continue;
            totals.merge(entry.getKey(), component.moles() * count, Double::sum);
        }
    }

    private static void compareMass(double left, double right, double tolerance, List<Violation> violations)
    {
        double scale = Math.max(Math.max(left, right), 1e-12);
        double relative = Math.abs(left - right) / scale;
        if (relative > tolerance)
            violations.add(new Violation(Kind.MASS, String.format(Locale.ROOT,
                    "mass not conserved: %.9g left, %.9g right (%.2f%% off)", left, right, 100.0 * relative)));
    }
}
