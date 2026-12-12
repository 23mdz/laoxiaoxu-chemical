package com.chemical.item;

import com.chemical.chemistry.hazard.ToxicClass;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2.8 incident report: the plain-Java data layer (NBT codec, curve
 * compression, summary lines) used by the report item.
 *
 * <p>The report is deliberately buildable from a plain value list, so it is
 * fully testable here. A literal {@code ItemStack} is not: constructing one
 * initializes the Minecraft registries, and this headless test task does not
 * boot the game. The report payload written by
 * {@code IncidentReportItem#createStack} is exactly {@code report.writeTo(new
 * CompoundTag())}, so the tests below cover that payload and the item stack
 * wrapper itself is covered by the in-world self-test.</p>
 */
class IncidentReportTest
{
    private static IncidentReport sample()
    {
        return new IncidentReport(1_200L, 12.5, 64.5, -8.5, 412.7, 1_200,
                "beaker", 21.3, "hcl", 300.0, "overpressure", curve());
    }

    /** 63 samples: 1 Hz over the 60 s window plus the detonation measurement. */
    private static List<IncidentReport.Point> curve()
    {
        List<IncidentReport.Point> points = new ArrayList<>();
        for (int index = 0; index <= 61; index++)
            points.add(new IncidentReport.Point(-61.0 + index, 380.0 + index * 0.5));
        points.add(new IncidentReport.Point(0.0, 412.7));
        return points;
    }

    // ------------------------------------------------------------- metadata ----

    @Test
    void roundTripsEveryMetadataField()
    {
        CompoundTag tag = sample().writeTo(new CompoundTag());
        IncidentReport read = IncidentReport.read(tag);
        assertTrue(read != null, "a written report must be readable");
        assertEquals(1_200L, read.time());
        assertEquals(12.5, read.x(), 0.0);
        assertEquals(64.5, read.y(), 0.0);
        assertEquals(-8.5, read.z(), 0.0);
        assertEquals(412.7, read.peakPressureKpa(), 1.0e-9);
        assertEquals(1_200, read.overpressureTick());
        assertEquals("beaker", read.containerApparatus());
        assertEquals(21.3, read.temperatureC(), 1.0e-9);
        assertEquals("hcl", read.dominantSubstance());
        assertEquals(300.0, read.limitKpa(), 1.0e-9);
        assertEquals("overpressure", read.cause());
        assertTrue(read.overpressured());
    }

    @Test
    void payloadCarriesTheMinimumIncidentKeys()
    {
        CompoundTag tag = sample().writeTo(new CompoundTag());
        assertTrue(tag.contains("incident", Tag.TAG_COMPOUND));
        CompoundTag incident = tag.getCompound("incident");
        for (String key : List.of("time", "x", "y", "z", "peak_pressure_kpa",
                "overpressure_tick", "container_apparatus", "trend"))
            assertTrue(incident.contains(key), "missing NBT key " + key);
        assertTrue(incident.contains("trend", Tag.TAG_COMPOUND));
        assertEquals(Tag.TAG_LONG, incident.get("time").getId());
        assertEquals(Tag.TAG_DOUBLE, incident.get("peak_pressure_kpa").getId());
        assertEquals(Tag.TAG_INT, incident.get("overpressure_tick").getId());
        assertEquals(Tag.TAG_STRING, incident.get("container_apparatus").getId());
    }

    @Test
    void missingOrForeignTagsReadAsNoReport()
    {
        assertNull(IncidentReport.read((CompoundTag) null));
        assertNull(IncidentReport.read(new CompoundTag()));
        CompoundTag wrongType = new CompoundTag();
        wrongType.putString("incident", "not a report");
        assertNull(IncidentReport.read(wrongType));
        CompoundTag missingTime = new CompoundTag();
        CompoundTag incident = new CompoundTag();
        incident.putDouble("x", 0.0);
        incident.putDouble("y", 0.0);
        incident.putDouble("z", 0.0);
        incident.putDouble("peak_pressure_kpa", 1.0);
        missingTime.put("incident", incident);
        assertNull(IncidentReport.read(missingTime), "a report without a time is rejected");
    }

    @Test
    void writeRejectsAMissingParentTag()
    {
        assertThrows(IllegalArgumentException.class, () -> sample().writeTo(null));
    }

    @Test
    void constructorSanitizesInvalidNumbersAndNulls()
    {
        IncidentReport report = new IncidentReport(-1L, Double.NaN, Double.POSITIVE_INFINITY, 0.0,
                -5.0, -3, null, Double.NaN, null, -1.0, null, null);
        assertEquals(0.0, report.x(), 0.0);
        assertEquals(0.0, report.y(), 0.0);
        assertEquals(0.0, report.peakPressureKpa(), 0.0);
        assertEquals(0.0, report.limitKpa(), 0.0);
        assertEquals("", report.containerApparatus());
        assertEquals("", report.dominantSubstance());
        assertEquals("unknown", report.cause());
        assertEquals(-1, report.overpressureTick());
        assertFalse(report.overpressured());
        assertEquals(0, report.trendPointCount());
    }

    // -------------------------------------------------------------- trend ----

    @Test
    void trendIsCompressedIntoShortTimeAndIntPressureLists()
    {
        IncidentReport report = new IncidentReport(10L, 0.0, 0.0, 0.0, 123.45, -1,
                "beaker", 20.0, "water", 300.0, "ignition",
                List.of(new IncidentReport.Point(-1.5, 123.45),
                        new IncidentReport.Point(0.0, 200.0)));
        CompoundTag incident = report.writeTo(new CompoundTag()).getCompound("incident");
        CompoundTag trend = incident.getCompound("trend");
        ListTag times = trend.getList("t", Tag.TAG_SHORT);
        ListTag pressures = trend.getList("p", Tag.TAG_INT);
        assertEquals(2, times.size());
        assertEquals(2, pressures.size());
        assertEquals(Tag.TAG_SHORT, times.get(0).getId(), "time must be a short (deciseconds)");
        assertEquals(Tag.TAG_INT, pressures.get(0).getId(), "pressure must be an int (centikPa)");
        assertEquals(-15L, ((net.minecraft.nbt.NumericTag) times.get(0)).getAsLong());
        assertEquals(12_345L, ((net.minecraft.nbt.NumericTag) pressures.get(0)).getAsLong());
    }

    @Test
    void trendRoundTripsWithDecisecondResolution()
    {
        List<IncidentReport.Point> points = List.of(
                new IncidentReport.Point(-59.9, 10.0),
                new IncidentReport.Point(-0.1, 41_270.0),
                new IncidentReport.Point(0.0, 41_300.0));
        IncidentReport report = new IncidentReport(5L, 1.0, 2.0, 3.0, 41_300.0, 5,
                "autoclave", 90.0, "h2", 300.0, "overpressure", points);
        IncidentReport read = IncidentReport.read(report.writeTo(new CompoundTag()));
        assertTrue(read != null);
        assertEquals(3, read.trendPointCount());
        assertEquals(-59.9, read.trend().get(0).seconds(), 0.05);
        assertEquals(10.0, read.trend().get(0).pressureKpa(), 0.005);
        assertEquals(41_270.0, read.trend().get(1).pressureKpa(), 0.005);
        assertEquals(0.0, read.trend().get(2).seconds(), 0.05);
    }

    @Test
    void trendKeepsOnlyTheNewestCapOfPoints()
    {
        List<IncidentReport.Point> points = new ArrayList<>();
        for (int index = 0; index < 200; index++)
            points.add(new IncidentReport.Point(-200.0 + index, index));
        IncidentReport report = new IncidentReport(1L, 0.0, 0.0, 0.0, 199.0, 1,
                "beaker", 20.0, "water", 300.0, "ignition", points);
        assertEquals(IncidentReport.MAX_TREND_POINTS, report.trendPointCount());
        // the oldest 80 samples are gone, the newest is still last
        assertEquals(80.0, report.trend().get(0).pressureKpa(), 0.0);
        assertEquals(199.0, report.trend().get(report.trendPointCount() - 1).pressureKpa(), 0.0);
        IncidentReport read = IncidentReport.read(report.writeTo(new CompoundTag()));
        assertTrue(read != null);
        assertEquals(IncidentReport.MAX_TREND_POINTS, read.trendPointCount());
        assertEquals(80.0, read.trend().get(0).pressureKpa(), 0.01);
    }

    @Test
    void nonFiniteTrendSamplesAreDropped()
    {
        List<IncidentReport.Point> points = new ArrayList<>();
        points.add(new IncidentReport.Point(-2.0, 100.0));
        points.add(new IncidentReport.Point(Double.NaN, 100.0));
        points.add(new IncidentReport.Point(-1.0, Double.POSITIVE_INFINITY));
        points.add(new IncidentReport.Point(0.0, 101.0));
        IncidentReport report = new IncidentReport(2L, 0.0, 0.0, 0.0, 101.0, -1,
                "beaker", 20.0, "water", 300.0, "ignition", points);
        assertEquals(2, report.trendPointCount());
        IncidentReport read = IncidentReport.read(report.writeTo(new CompoundTag()));
        assertTrue(read != null);
        assertEquals(2, read.trendPointCount());
    }

    @Test
    void mismatchedTrendListsDoNotHideTheMetadata()
    {
        CompoundTag parent = sample().writeTo(new CompoundTag());
        CompoundTag incident = parent.getCompound("incident");
        CompoundTag trend = new CompoundTag();
        ListTag times = new ListTag();
        times.add(net.minecraft.nbt.ShortTag.valueOf((short) -10));
        trend.put("t", times); // no pressure list at all
        incident.put("trend", trend);
        parent.put("incident", incident);
        IncidentReport read = IncidentReport.read(parent);
        assertTrue(read != null, "a damaged curve must not lose the report");
        assertEquals(0, read.trendPointCount());
        assertEquals(412.7, read.peakPressureKpa(), 1.0e-9);
    }

    // ------------------------------------------------------------ summary ----

    @Test
    void summaryLinesCoverTimePositionPeakLimitApparatusAndCurveSize()
    {
        List<String> lines = sample().summaryLines();
        String joined = String.join("\n", lines);
        assertTrue(lines.size() >= 7, "summary must have one line per fact");
        assertTrue(joined.contains("tick 1200"), joined);
        assertTrue(joined.contains("overpressure"), joined);
        assertTrue(joined.contains("12.5, 64.5, -8.5"), joined);
        assertTrue(joined.contains("beaker"), joined);
        assertTrue(joined.contains("hcl"), joined);
        assertTrue(joined.contains("412.7 kPa"), joined);
        assertTrue(joined.contains("limit 300.0 kPa"), joined);
        assertTrue(joined.contains("overpressure point: tick 1200"), joined);
        assertTrue(joined.contains("63 point(s)"), joined);
    }

    @Test
    void summaryReportsNoOverpressurePointBelowTheLimit()
    {
        IncidentReport calm = new IncidentReport(7L, 1.0, 2.0, 3.0, 120.0, -1,
                "beaker", 25.0, "water", 300.0, "ignition",
                List.of(new IncidentReport.Point(0.0, 120.0)));
        String joined = String.join("\n", calm.summaryLines());
        assertTrue(joined.contains("overpressure point: none"), joined);
        assertFalse(calm.overpressured());
    }

    @Test
    void summaryFallsBackToUnknownApparatusAndEmptyContents()
    {
        IncidentReport bare = new IncidentReport(0L, 0.0, 0.0, 0.0, 0.0, -1,
                "", 0.0, "", 300.0, "", List.of());
        String joined = String.join("\n", bare.summaryLines());
        assertTrue(joined.contains("apparatus: unknown"), joined);
        assertTrue(joined.contains("contents: empty"), joined);
        assertTrue(joined.contains("(cause: unknown)"), joined);
        assertTrue(joined.contains("0 point(s)"), joined);
    }

    // ------------------------------------------------------ shift view ----

    @Test
    void recentLinesShowTheNewestTenPointsFirst()
    {
        List<IncidentReport.Point> points = new ArrayList<>();
        for (int index = 0; index < 25; index++)
            points.add(new IncidentReport.Point(-index, 100.0 + index));
        IncidentReport report = new IncidentReport(9L, 0.0, 0.0, 0.0, 124.0, 9,
                "beaker", 20.0, "water", 300.0, "overpressure", points);
        List<String> lines = report.recentLines(IncidentReport.RECENT_POINT_COUNT);
        assertEquals(11, lines.size(), "header + 10 points");
        assertTrue(lines.get(0).contains("10 of 25"), lines.get(0));
        assertTrue(lines.get(1).contains("124.00 kPa"), "newest point first: " + lines.get(1));
        assertTrue(lines.get(10).contains("115.00 kPa"), "tenth newest last: " + lines.get(10));
    }

    @Test
    void recentLinesHandleShortAndEmptyCurves()
    {
        IncidentReport shortCurve = new IncidentReport(1L, 0.0, 0.0, 0.0, 1.0, -1,
                "beaker", 20.0, "water", 300.0, "ignition",
                List.of(new IncidentReport.Point(-1.0, 10.0), new IncidentReport.Point(0.0, 11.0)));
        List<String> lines = shortCurve.recentLines(10);
        assertEquals(3, lines.size());
        assertTrue(lines.get(0).contains("2 of 2"), lines.get(0));

        IncidentReport noCurve = new IncidentReport(1L, 0.0, 0.0, 0.0, 1.0, -1,
                "beaker", 20.0, "water", 300.0, "ignition", List.of());
        assertEquals(1, noCurve.recentLines(10).size());
        assertTrue(noCurve.recentLines(10).get(0).contains("0 of 0"));
    }

    // ------------------------------------------------- V1.2 toxic class ----

    @Test
    void toxicClassRoundTripsThroughTheIncidentNbt()
    {
        IncidentReport report = new IncidentReport(1L, 0.0, 0.0, 0.0, 100.0, -1,
                "beaker", 20.0, "chlorine", 300.0, "overpressure",
                ToxicClass.CORROSIVE_GAS, List.of());
        CompoundTag incident = report.writeTo(new CompoundTag()).getCompound("incident");
        assertEquals(Tag.TAG_STRING, incident.get(IncidentReport.TOXIC_CLASS_KEY).getId(),
                "toxic_class must be written as a string");
        assertEquals("corrosive_gas", incident.getString(IncidentReport.TOXIC_CLASS_KEY));

        IncidentReport read = IncidentReport.read(report.writeTo(new CompoundTag()));
        assertNotNull(read);
        assertEquals(ToxicClass.CORROSIVE_GAS, read.toxicClass());
    }

    @Test
    void unknownToxicClassIsStillWrittenAndDefaultsToUnknown()
    {
        IncidentReport report = new IncidentReport(2L, 0.0, 0.0, 0.0, 90.0, -1,
                "beaker", 20.0, "water", 300.0, "ignition", List.of());
        CompoundTag incident = report.writeTo(new CompoundTag()).getCompound("incident");
        assertEquals("unknown", incident.getString(IncidentReport.TOXIC_CLASS_KEY),
                "UNKNOWN must be written, not omitted");
        assertEquals(ToxicClass.UNKNOWN, IncidentReport.read(report.writeTo(new CompoundTag())).toxicClass());

        // A hand-made tag without the key still reads as UNKNOWN (old reports).
        CompoundTag legacy = new CompoundTag();
        CompoundTag inner = new CompoundTag();
        inner.putLong(IncidentReport.TIME_KEY, 3L);
        inner.putDouble(IncidentReport.X_KEY, 0.0);
        inner.putDouble(IncidentReport.Y_KEY, 0.0);
        inner.putDouble(IncidentReport.Z_KEY, 0.0);
        inner.putDouble(IncidentReport.PEAK_PRESSURE_KEY, 50.0);
        legacy.put(IncidentReport.NBT_KEY, inner);
        assertEquals(ToxicClass.UNKNOWN, IncidentReport.read(legacy).toxicClass());
    }

    @Test
    void summaryShowsTheToxicClass()
    {
        IncidentReport report = new IncidentReport(4L, 1.0, 2.0, 3.0, 120.0, -1,
                "beaker", 25.0, "carbon_monoxide", 300.0, "ignition",
                ToxicClass.ASPHYXIANT, List.of());
        assertTrue(String.join("\n", report.summaryLines()).contains("toxic class: asphyxiant"),
                String.join("\n", report.summaryLines()));

        IncidentReport bare = new IncidentReport(0L, 0.0, 0.0, 0.0, 0.0, -1,
                "", 0.0, "", 300.0, "", List.of());
        assertTrue(String.join("\n", bare.summaryLines()).contains("toxic class: unknown"));
    }
}
