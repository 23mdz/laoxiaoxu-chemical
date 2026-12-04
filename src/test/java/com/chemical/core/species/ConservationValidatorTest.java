package com.chemical.core.species;

import com.chemical.core.species.impl.ConservationValidator;
import com.chemical.core.species.impl.ConservationValidator.Component;
import com.chemical.core.species.impl.ConservationValidator.Kind;
import com.chemical.core.species.impl.ConservationValidator.Report;
import com.chemical.core.species.impl.ConservationValidator.Violation;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.1: mass, element and charge conservation gate (positive and negative
 * cases). Components are built directly so the check is tested without any
 * Minecraft/registry dependency.
 */
class ConservationValidatorTest
{
    private static Component component(String id, String formula, Map<String, Integer> elements,
                                       double molarMass, double moles, int charge)
    {
        return new Component(id, formula, elements, molarMass, moles, charge);
    }

    @Test
    void balancedCombustionIsConserved()
    {
        // CH4 + 2 O2 -> CO2 + 2 H2O
        List<Component> reactants = List.of(
                component("methane", "CH4", Map.of("C", 1, "H", 4), 16.04, 1.0, 0),
                component("oxygen", "O2", Map.of("O", 2), 32.00, 2.0, 0));
        List<Component> products = List.of(
                component("carbon_dioxide", "CO2", Map.of("C", 1, "O", 2), 44.01, 1.0, 0),
                component("water", "H2O", Map.of("H", 2, "O", 1), 18.02, 2.0, 0));

        Report report = ConservationValidator.check(reactants, products);
        assertTrue(report.conserved(), report.summary());
        assertEquals("conserved", report.summary());
    }

    @Test
    void missingProductIsReportedAsMassAndElementViolation()
    {
        List<Component> reactants = List.of(
                component("methane", "CH4", Map.of("C", 1, "H", 4), 16.04, 1.0, 0),
                component("oxygen", "O2", Map.of("O", 2), 32.00, 2.0, 0));
        // only one water instead of two: H and mass are short
        List<Component> products = List.of(
                component("carbon_dioxide", "CO2", Map.of("C", 1, "O", 2), 44.01, 1.0, 0),
                component("water", "H2O", Map.of("H", 2, "O", 1), 18.02, 1.0, 0));

        Report report = ConservationValidator.check(reactants, products);
        assertFalse(report.conserved());
        assertTrue(report.has(Kind.MASS), report.summary());
        assertTrue(report.has(Kind.ELEMENT), report.summary());
        assertTrue(report.summary().contains("H"), report.summary());
    }

    @Test
    void elementMismatchWithNonZeroMassIsReported()
    {
        // O2 -> S: molar masses are close (32.00 vs 32.06) but the elements differ
        List<Component> reactants = List.of(component("oxygen", "O2", Map.of("O", 2), 32.00, 1.0, 0));
        List<Component> products = List.of(component("sulfur", "S", Map.of("S", 1), 32.06, 1.0, 0));

        Report report = ConservationValidator.check(reactants, products);
        assertFalse(report.conserved());
        assertTrue(report.has(Kind.ELEMENT), report.summary());
        assertFalse(report.has(Kind.MASS), report.summary());
    }

    @Test
    void chargeBalanceIsChecked()
    {
        // Na+ + Cl- -> NaCl
        List<Component> reactants = List.of(
                component("sodium_ion", "Na", Map.of("Na", 1), 22.99, 1.0, 1),
                component("chloride_ion", "Cl", Map.of("Cl", 1), 35.45, 1.0, -1));
        List<Component> products = List.of(
                component("sodium_chloride", "NaCl", Map.of("Na", 1, "Cl", 1), 58.44, 1.0, 0));
        assertTrue(ConservationValidator.check(reactants, products).conserved());

        // the same atoms but the charge disappears: must be reported
        List<Component> neutralProducts = List.of(
                component("sodium_chloride", "NaCl", Map.of("Na", 1, "Cl", 1), 58.44, 1.0, 0));
        List<Component> chargedOnly = List.of(
                component("sodium_ion", "Na", Map.of("Na", 1), 22.99, 1.0, 1),
                component("chloride_ion", "Cl", Map.of("Cl", 1), 35.45, 1.0, 0));
        Report report = ConservationValidator.check(chargedOnly, neutralProducts);
        assertFalse(report.conserved());
        assertTrue(report.has(Kind.CHARGE), report.summary());
        assertFalse(report.has(Kind.ELEMENT), report.summary());
    }

    @Test
    void toleranceIsConfigurable()
    {
        List<Component> reactants = List.of(component("a", "A", Map.of("A", 1), 100.0, 1.0, 0));
        List<Component> products = List.of(component("b", "A", Map.of("A", 1), 100.0, 1.01, 0));

        assertTrue(ConservationValidator.check(reactants, products, 0.02).conserved());
        Report strict = ConservationValidator.check(reactants, products, 0.005);
        assertTrue(strict.has(Kind.MASS), strict.summary());
    }

    @Test
    void invalidComponentsAndArgumentsAreRejected()
    {
        assertThrows(IllegalArgumentException.class,
                () -> new Component("x", "X", Map.of("X", 1), 0.0, 1.0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new Component("x", "X", Map.of("X", 1), 1.0, -1.0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new Component("x", "X", Map.of("X", 1), 1.0, Double.NaN, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ConservationValidator.check(null, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> ConservationValidator.check(List.of(), List.of(), 1.5));
        assertThrows(IllegalArgumentException.class, () -> new Violation(null, "x"));
        assertThrows(IllegalArgumentException.class, () -> new Violation(Kind.MASS, " "));
    }

    @Test
    void reportIsImmutable()
    {
        Report report = new Report(List.of(new Violation(Kind.MASS, "off")));
        assertEquals(1, report.violations().size());
        assertThrows(UnsupportedOperationException.class,
                () -> report.violations().add(new Violation(Kind.MASS, "other")));
        assertTrue(report.has(Kind.MASS));
        assertFalse(report.has(Kind.CHARGE));
        assertEquals(1, report.of(Kind.MASS).size());
        assertTrue(report.of(Kind.CHARGE).isEmpty());
    }

    @Test
    void emptySidesAreNotAutomaticallyConserved()
    {
        Collection<Component> empty = List.of();
        Report report = ConservationValidator.check(empty, empty);
        assertTrue(report.conserved());
        Report missingProducts = ConservationValidator.check(
                List.of(component("a", "A", Map.of("A", 1), 10.0, 1.0, 0)), empty);
        assertTrue(missingProducts.has(Kind.MASS));
    }
}
