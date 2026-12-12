package com.chemical.command;

import com.chemical.item.IncidentReport;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * V6 read-only incident archive formatting: the compact one-line view of the
 * {@code incident_report} items lying near a player.
 *
 * <p>The world scan (entity lookup, distance sort) lives in
 * {@link ChemicalCommands}; this class only turns the collected reports into
 * chat lines, so the empty/non-empty contract is testable in a plain JUnit JVM
 * and the command can never modify a report stack.</p>
 */
public final class IncidentArchive
{
    /** Only reports inside this radius around the player are listed (blocks). */
    public static final double RADIUS_BLOCKS = 32.0;
    /** The archive shows at most this many (nearest) reports. */
    public static final int MAX_REPORTS = 10;

    /** One readable report plus its distance from the player, in blocks. */
    public record Found(IncidentReport report, double distanceBlocks)
    {
    }

    private IncidentArchive()
    {
    }

    /**
     * Builds the archive lines for the reports already sorted nearest-first.
     * Null entries and unreadable reports are skipped; an empty input yields a
     * header plus one hint line and never throws.
     */
    public static List<String> lines(List<Found> found)
    {
        List<Found> readable = new ArrayList<>();
        if (found != null)
        {
            for (Found entry : found)
                if (entry != null && entry.report() != null) readable.add(entry);
        }
        int shown = Math.min(readable.size(), MAX_REPORTS);
        List<String> lines = new ArrayList<>(shown + 2);
        lines.add("Chemical incident archive: " + shown + " of " + readable.size()
                + " report(s) within " + (int) RADIUS_BLOCKS + " blocks (read-only)");
        if (shown == 0)
        {
            lines.add("  no incident report item nearby: one drops at the blast centre of every accident");
            return List.copyOf(lines);
        }
        for (int index = 0; index < shown; index++)
        {
            Found entry = readable.get(index);
            IncidentReport report = entry.report();
            lines.add(String.format(Locale.ROOT,
                    "  #%d  %.1f m  tick %d  cause %s  peak %.1f kPa  %s  %s (%.1f C)",
                    index + 1, Math.max(0.0, entry.distanceBlocks()), report.time(), report.cause(),
                    report.peakPressureKpa(),
                    report.containerApparatus().isEmpty() ? "unknown" : report.containerApparatus(),
                    report.dominantSubstance().isEmpty() ? "empty" : report.dominantSubstance(),
                    report.temperatureC()));
        }
        if (readable.size() > shown)
            lines.add("  ... " + (readable.size() - shown) + " more report(s) not shown");
        return List.copyOf(lines);
    }
}
