package com.chemical.command;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V6 {@code /chemical stats}: the pure report formatting. The world scan only
 * fills {@link ChemicalCommands.NetworkStatsView} from the existing
 * NetworkScheduler getters; the line contract is asserted here headlessly.
 */
class NetworkStatsFormatTest
{
    @Test
    void formatsEveryCounterWithStableUnits()
    {
        ChemicalCommands.NetworkStatsView view =
                new ChemicalCommands.NetworkStatsView(3, 12, 7, 12345L, 42L, 600L);
        List<String> lines = ChemicalCommands.networkStatsLines("minecraft:overworld", view);
        assertEquals(7, lines.size(), "header + six counter lines");
        assertTrue(lines.get(0).contains("minecraft:overworld"), lines.get(0));
        assertTrue(lines.get(1).contains("networks: 3"), lines.get(1));
        assertTrue(lines.get(2).contains("devices: 12 (7 active)"), lines.get(2));
        assertTrue(lines.get(3).contains("last tick cost: 12345 ns"), lines.get(3));
        assertTrue(lines.get(4).contains("total scans: 42"), lines.get(4));
        assertTrue(lines.get(5).contains("total ticks: 600"), lines.get(5));
        assertTrue(lines.get(6).contains("avg: 12.345 us"), lines.get(6));
    }

    @Test
    void zeroCountersStayReadable()
    {
        ChemicalCommands.NetworkStatsView view =
                new ChemicalCommands.NetworkStatsView(0, 0, 0, 0L, 0L, 0L);
        List<String> lines = ChemicalCommands.networkStatsLines(null, view);
        assertTrue(lines.get(0).contains("unknown dimension"), lines.get(0));
        assertTrue(lines.get(2).contains("devices: 0 (0 active)"), lines.get(2));
        assertTrue(lines.get(3).contains("last tick cost: 0 ns"), lines.get(3));
        assertTrue(lines.get(6).contains("avg: 0.000 us"), lines.get(6));
    }
}
