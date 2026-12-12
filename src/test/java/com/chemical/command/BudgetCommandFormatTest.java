package com.chemical.command;

import com.chemical.chemistry.quality.BudgetGovernor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Quality §4 C {@code /chemical budgets}: the pure report formatting. The world
 * path only fills {@link BudgetGovernor.View} rows from the governor; the line
 * contract (one row per system, max/avg/degraded visible) is asserted here
 * headlessly.
 */
class BudgetCommandFormatTest
{
    @Test
    void formatsEverySystemWithMaxAverageAndDegraded()
    {
        List<BudgetGovernor.View> views = List.of(
                new BudgetGovernor.View("puddle", 0.20, 0.031, 0.020, 42, 0, false, 1.0),
                new BudgetGovernor.View("network", 0.40, 0.550, 0.600, 7, 7, true, 0.5));
        List<String> lines = ChemicalCommands.budgetLines(views, 2.0);
        assertEquals(3, lines.size(), "header + two system rows");
        assertTrue(lines.get(0).contains("Chemical tick budgets"), lines.get(0));
        assertTrue(lines.get(0).contains("total max 2.00"), lines.get(0));
        assertTrue(lines.get(1).contains("puddle"), lines.get(1));
        assertTrue(lines.get(1).contains("0.20"), lines.get(1));
        assertTrue(lines.get(1).contains("0.031"), lines.get(1));
        assertTrue(lines.get(1).contains("degraded no"), lines.get(1));
        assertTrue(lines.get(1).contains("factor 1.00"), lines.get(1));
        assertTrue(lines.get(2).contains("network"), lines.get(2));
        assertTrue(lines.get(2).contains("0.40"), lines.get(2));
        assertTrue(lines.get(2).contains("degraded YES"), lines.get(2));
        assertTrue(lines.get(2).contains("factor 0.50"), lines.get(2));
        assertTrue(lines.get(2).contains("samples 7"), lines.get(2));
    }

    @Test
    void emptyGovernorStillPrintsTheHeader()
    {
        List<String> lines = ChemicalCommands.budgetLines(List.of(), 2.0);
        assertEquals(1, lines.size(), "a fresh governor only has the header");
        assertTrue(lines.get(0).contains("total max 2.00"), lines.get(0));
        assertEquals(1, ChemicalCommands.budgetLines(null, 2.0).size(),
                "a null view list degrades to the header instead of throwing");
    }
}
