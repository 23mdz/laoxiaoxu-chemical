package com.chemical.chemistry.quality;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Quality §4 C: the unified tick budget table. These tests load the shipped
 * {@code data/chemical/quality/budgets.json} through the class loader (so a
 * deleted/renamed document fails CI) and drive the parser with in-memory
 * documents for the missing-field / unknown-system / corrupt-document rules.
 */
class BudgetRegistryTest
{
    @BeforeEach
    void loadShippedTable()
    {
        BudgetRegistry.reload();
    }

    @AfterEach
    void restoreShippedTable()
    {
        BudgetRegistry.reload();
    }

    @Test
    void shippedJsonDeclaresAllSixSystems()
    {
        List<BudgetRegistry.Budget> systems = BudgetRegistry.systems();
        assertEquals(6, systems.size(), "six systems in the shipped table");
        assertEquals(BudgetRegistry.SYSTEM_IDS,
                systems.stream().map(BudgetRegistry.Budget::system).toList(),
                "data order is stable for the command output");
        assertEquals(2.0, BudgetRegistry.totalMaxMsPerTick(), 1e-9,
                "the whole server shares a 2.0 ms/tick budget");
        for (BudgetRegistry.Budget budget : systems)
        {
            assertTrue(budget.checkEnabled(), budget.system() + " has a positive budget");
            assertEquals(BudgetRegistry.DEFAULT_DEGRADE_AFTER_TICKS, budget.degradeAfterTicks(),
                    budget.system() + " uses the shipped degrade window");
            assertEquals(BudgetRegistry.DEFAULT_DEGRADE_FACTOR, budget.degradeFactor(), 1e-9,
                    budget.system() + " uses the shipped degrade factor");
        }
    }

    @Test
    void shippedDefaultsMatchTheDesignContract()
    {
        assertEquals(0.20, BudgetRegistry.budget("puddle").orElseThrow().maxMsPerTick(), 1e-9);
        assertEquals(0.15, BudgetRegistry.budget("explosion").orElseThrow().maxMsPerTick(), 1e-9);
        assertEquals(0.50, BudgetRegistry.budget("reaction").orElseThrow().maxMsPerTick(), 1e-9);
        assertEquals(0.20, BudgetRegistry.budget("hazard").orElseThrow().maxMsPerTick(), 1e-9);
        assertEquals(0.30, BudgetRegistry.budget("generator").orElseThrow().maxMsPerTick(), 1e-9);
        assertEquals(0.40, BudgetRegistry.budget("network").orElseThrow().maxMsPerTick(), 1e-9);
        assertTrue(BudgetRegistry.known("network"));
        assertFalse(BudgetRegistry.known("quark"));
    }

    @Test
    void missingFieldsFallBackToPerSystemDefaults()
    {
        assertTrue(BudgetRegistry.applyJson("""
                {"systems": {"puddle": {"max_ms_per_tick": 0.1}}}
                """, "test-partial"));
        BudgetRegistry.Budget puddle = BudgetRegistry.budget("puddle").orElseThrow();
        assertEquals(0.1, puddle.maxMsPerTick(), 1e-9, "the authored value wins");
        assertEquals(BudgetRegistry.DEFAULT_DEGRADE_AFTER_TICKS, puddle.degradeAfterTicks(),
                "a missing degrade_after_ticks falls back to the default");
        assertEquals(BudgetRegistry.DEFAULT_DEGRADE_FACTOR, puddle.degradeFactor(), 1e-9,
                "a missing degrade_factor falls back to the default");
        assertEquals(0.15, BudgetRegistry.budget("explosion").orElseThrow().maxMsPerTick(), 1e-9,
                "a system the document omits keeps its own default, not another system's");
    }

    @Test
    void unknownSystemRowsAreIgnored()
    {
        assertTrue(BudgetRegistry.applyJson("""
                {"systems": {"quark": {"max_ms_per_tick": 9.0}}}
                """, "test-unknown"));
        assertEquals(6, BudgetRegistry.systems().size(), "unknown systems are not appended");
        assertTrue(BudgetRegistry.budget("quark").isEmpty());
        assertEquals(0.20, BudgetRegistry.budget("puddle").orElseThrow().maxMsPerTick(), 1e-9,
                "the known rows still fall back to their defaults");
    }

    @Test
    void corruptDocumentKeepsThePreviousGoodTable()
    {
        assertTrue(BudgetRegistry.applyJson("""
                {"systems": {"puddle": {"max_ms_per_tick": 0.1}}}
                """, "test-good"));
        int generation = BudgetRegistry.generation();
        assertFalse(BudgetRegistry.applyJson("{ not json", "test-corrupt"));
        assertEquals(generation, BudgetRegistry.generation(), "a rejected document is not a new table");
        assertEquals(0.1, BudgetRegistry.budget("puddle").orElseThrow().maxMsPerTick(), 1e-9,
                "the last good table survives a corrupt reload");
        assertFalse(BudgetRegistry.applyJson("""
                {"systems": []}
                """, "test-no-object"));
        assertEquals(6, BudgetRegistry.systems().size(), "a malformed systems value keeps the table");
    }

    @Test
    void reloadRestoresTheShippedTable()
    {
        assertTrue(BudgetRegistry.applyJson("""
                {"systems": {"network": {"max_ms_per_tick": 0.9}}}
                """, "test-override"));
        assertEquals(0.9, BudgetRegistry.budget("network").orElseThrow().maxMsPerTick(), 1e-9);
        BudgetRegistry.reload();
        assertEquals(0.40, BudgetRegistry.budget("network").orElseThrow().maxMsPerTick(), 1e-9,
                "reload re-reads the shipped document");
        assertEquals(2.0, BudgetRegistry.totalMaxMsPerTick(), 1e-9);
    }

    @Test
    void zeroBudgetDisablesTheOverBudgetCheck()
    {
        assertTrue(BudgetRegistry.applyJson("""
                {"systems": {"hazard": {"max_ms_per_tick": 0.0}}}
                """, "test-zero"));
        BudgetRegistry.Budget hazard = BudgetRegistry.budget("hazard").orElseThrow();
        assertEquals(0.0, hazard.maxMsPerTick(), 1e-9);
        assertFalse(hazard.checkEnabled(), "a zero max means measure only, never degrade");
        assertEquals(2.0, BudgetRegistry.totalMaxMsPerTick(), 1e-9,
                "an omitted total keeps the 2.0 ms default");
    }
}
