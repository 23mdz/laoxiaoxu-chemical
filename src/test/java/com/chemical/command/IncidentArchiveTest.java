package com.chemical.command;

import com.chemical.item.IncidentReport;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V6 {@code /chemical incidents}: the read-only archive formatting. The world
 * scan is thin; the empty/non-empty line contract is asserted headlessly.
 */
class IncidentArchiveTest
{
    @Test
    void emptyNearbyListExplainsWhatTheArchiveIs()
    {
        List<String> lines = IncidentArchive.lines(List.of());
        assertEquals(2, lines.size(), "header + hint");
        assertTrue(lines.get(0).contains("0 of 0"), lines.get(0));
        assertTrue(lines.get(0).contains("32 blocks"), lines.get(0));
        assertTrue(lines.get(0).contains("read-only"), lines.get(0));
        assertTrue(lines.get(1).contains("no incident report item nearby"), lines.get(1));
    }

    @Test
    void nullListIsHandledLikeEmpty()
    {
        List<String> lines = IncidentArchive.lines(null);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("0 of 0"), lines.get(0));
    }

    @Test
    void nearestReportIsOneCompactLine()
    {
        IncidentReport report = new IncidentReport(1200L, 1.0, 2.0, 3.0, 450.5, 1199,
                "beaker", 85.0, "water", 300.0, "overpressure", List.of());
        List<String> lines = IncidentArchive.lines(
                List.of(new IncidentArchive.Found(report, 12.34)));
        assertEquals(2, lines.size(), "header + one row");
        assertTrue(lines.get(0).contains("1 of 1"), lines.get(0));
        String row = lines.get(1);
        assertTrue(row.contains("12.3 m"), row);
        assertTrue(row.contains("tick 1200"), row);
        assertTrue(row.contains("cause overpressure"), row);
        assertTrue(row.contains("peak 450.5 kPa"), row);
        assertTrue(row.contains("beaker"), row);
        assertTrue(row.contains("water"), row);
    }

    @Test
    void archiveCapsAtTenReportsAndSaysHowManyWereSkipped()
    {
        IncidentReport report = new IncidentReport(1L, 0.0, 0.0, 0.0, 0.0, -1,
                "", 0.0, "", 300.0, "unknown", List.of());
        List<IncidentArchive.Found> found = new ArrayList<>();
        for (int i = 0; i < 12; i++) found.add(new IncidentArchive.Found(report, i + 1.0));
        List<String> lines = IncidentArchive.lines(found);
        assertEquals(1 + IncidentArchive.MAX_REPORTS + 1, lines.size(), "header + 10 rows + tail");
        assertTrue(lines.get(0).contains("10 of 12"), lines.get(0));
        assertTrue(lines.get(lines.size() - 1).contains("2 more report(s) not shown"),
                lines.get(lines.size() - 1));
    }
}
