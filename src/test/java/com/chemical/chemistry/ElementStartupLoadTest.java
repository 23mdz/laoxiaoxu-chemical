package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.core.species.impl.SpeciesExtras;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V14 client fix: the real startup load path must install the whole element
 * table, not just the authored substances. Headless JUnit has no FML
 * {@code ModList}, so this exercises the classpath fallback of
 * {@link ElementRegistry} and {@link SubstanceManager}; the Forge mod-file
 * route is asserted by the headless Forge selftest ({@code elementData} in
 * {@code ChemistrySelfTest}).
 *
 * <p>SubstanceManager is process-wide state, so the pre-test catalogue is
 * restored in a finally block; other suites keep seeing only their own
 * fixtures.</p>
 */
class ElementStartupLoadTest
{
    @Test
    void startupPathLoadsSixtyElementsSixtyTwoRecordsAnd270Substances()
    {
        Map<String, Substance> beforeIds = new LinkedHashMap<>();
        Map<String, SpeciesExtras> beforeExtras = new LinkedHashMap<>();
        Map<String, String> beforeFormulaOwners = new LinkedHashMap<>();
        for (Substance substance : SubstanceManager.all())
        {
            beforeIds.put(substance.id(), substance);
            beforeExtras.put(substance.id(),
                    SubstanceManager.extras(substance.id()).orElse(SpeciesExtras.EMPTY));
            beforeFormulaOwners.putIfAbsent(
                    SubstanceManager.normalizeFormula(substance.formula()),
                    SubstanceManager.byFormula(substance.formula())
                            .map(Substance::id).orElse(null));
        }
        try
        {
            SubstanceManager.loadBuiltin();

            ElementRegistry.LoadReport elements = ElementRegistry.lastLoadReport();
            assertTrue(elements.ok(), () -> "element errors: " + elements.errors());
            assertEquals(60, elements.elements());
            assertEquals(60, ElementRegistry.size());

            SubstanceLayersRegistry.LoadReport layers = SubstanceLayersRegistry.lastLoadReport();
            assertTrue(layers.ok(), () -> "element substance errors: " + layers.errors());
            assertEquals(60, layers.elements());
            assertEquals(62, layers.substances());
            assertEquals(62, SubstanceLayersRegistry.size());

            ElementSubstances.LoadReport adapter = ElementSubstances.lastLoadReport();
            assertTrue(adapter.ok(), () -> "element adapter errors: " + adapter.errors());
            assertEquals(62, adapter.registered());
            assertEquals(0, adapter.skipped());

            assertEquals(270, SubstanceManager.all().size(),
                    "208 authored substances + 62 element substances = 270");
            assertEquals(270, SubstanceManager.sorted().size());
            assertEquals(62, SubstanceManager.all().stream()
                    .filter(substance -> substance.hasFlag(ElementSubstances.ELEMENT_FLAG))
                    .count());
            assertTrue(SubstanceManager.get("element_fe").isPresent());
            assertTrue(SubstanceManager.get("oxygen_dioxygen").isPresent());
            assertTrue(SubstanceManager.get("water").isPresent());
        }
        finally
        {
            restore(beforeIds, beforeExtras, beforeFormulaOwners);
        }
    }

    private static void restore(Map<String, Substance> beforeIds,
                                Map<String, SpeciesExtras> beforeExtras,
                                Map<String, String> beforeFormulaOwners)
    {
        List<String> added = new ArrayList<>();
        for (Substance substance : SubstanceManager.all())
            if (!beforeIds.containsKey(substance.id())) added.add(substance.id());
        for (String id : added) SubstanceManager.remove(id);

        // loadBuiltin() overwrote any same-id fixture; register the pre-test
        // objects again, with formula owners last so byFormula() is restored.
        List<Substance> nonOwners = new ArrayList<>();
        List<Substance> owners = new ArrayList<>();
        for (Substance substance : beforeIds.values())
        {
            String formula = SubstanceManager.normalizeFormula(substance.formula());
            if (substance.id().equals(beforeFormulaOwners.get(formula))) owners.add(substance);
            else nonOwners.add(substance);
        }
        for (Substance substance : nonOwners)
            SubstanceManager.register(substance, beforeExtras.get(substance.id()));
        for (Substance substance : owners)
            SubstanceManager.register(substance, beforeExtras.get(substance.id()));
    }
}
