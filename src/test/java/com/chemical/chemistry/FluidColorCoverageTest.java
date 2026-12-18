package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V11-03: colour coverage of the shipped substances and the coverage rules.
 *
 * <p>The 208 shipped entries are parsed from the same data files the mod
 * loads (no Minecraft bootstrap), while {@link FluidColorCoverage#scanAll()}
 * is checked against the live {@link SubstanceManager} registry.</p>
 */
class FluidColorCoverageTest
{
    private static final List<String> SHIPPED_FILES = List.of(
            "builtin.json", "p4_ions.json", "p4_soap.json", "urotropine.json");

    private static Substance substance(String id, String formula, int color)
    {
        return new Substance(id, formula, id, id, SubstanceState.LIQUID, color,
                1.0, 18.0, 0.0, 100.0, Set.of());
    }

    /** Parses the bundled substance JSON files exactly as the loader does. */
    private static List<Substance> shippedSubstances()
    {
        List<Substance> result = new ArrayList<>();
        for (String file : SHIPPED_FILES)
        {
            String resource = "/data/chemical/substances/" + file;
            try (InputStream in = FluidColorCoverageTest.class.getResourceAsStream(resource))
            {
                assertNotNull(in, resource + " must be on the test classpath");
                JsonElement root = JsonParser.parseString(
                        new String(in.readAllBytes(), StandardCharsets.UTF_8));
                JsonArray entries = root.isJsonArray()
                        ? root.getAsJsonArray()
                        : root.getAsJsonObject().getAsJsonArray("substances");
                for (JsonElement element : entries)
                    result.add(SubstanceManager.parseSubstance(element.getAsJsonObject()));
            }
            catch (IOException e)
            {
                throw new UncheckedIOException(e);
            }
        }
        return result;
    }

    @Test
    void all208ShippedSubstancesAreDirectColoured()
    {
        List<Substance> shipped = shippedSubstances();
        assertEquals(208, shipped.size(), "the shipped data set is 208 substances");
        FluidColorCoverage.Report report = FluidColorCoverage.scan(shipped);
        assertEquals(208, report.total());
        assertEquals(208, report.direct());
        assertEquals(0, report.estimated(), "no shipped substance needs a guess");
        assertEquals(0, report.transparent(), "no shipped substance is left invisible");
        assertTrue(report.complete());
        assertEquals(208, report.entries().size());
        assertEquals(1.0, report.fraction(FluidColorCoverage.Source.DIRECT), 0.0);
        assertEquals(100.0, report.percent(FluidColorCoverage.Source.DIRECT), 0.0);
        for (FluidColorCoverage.Entry entry : report.entries())
        {
            assertEquals(FluidColorCoverage.Source.DIRECT, entry.source(), entry.id());
            assertTrue(entry.visible(), entry.id());
        }
    }

    @Test
    void shippedIdsAreUniqueAndAlphabeticallySorted()
    {
        FluidColorCoverage.Report report = FluidColorCoverage.scan(shippedSubstances());
        Set<String> ids = new HashSet<>();
        String previous = null;
        for (FluidColorCoverage.Entry entry : report.entries())
        {
            assertTrue(ids.add(entry.id()), "duplicate id " + entry.id());
            if (previous != null)
                assertTrue(previous.compareTo(entry.id()) < 0,
                        "entries must be sorted: " + previous + " > " + entry.id());
            previous = entry.id();
        }
        assertEquals(208, ids.size());
    }

    @Test
    void authoredColourIsDirectAndKeepsItsArgb()
    {
        FluidColorCoverage.Report report = FluidColorCoverage.scan(List.of(
                substance("sample", "C6H6", 0xFF112233)));
        assertEquals(FluidColorCoverage.Source.DIRECT, report.entries().get(0).source());
        assertEquals(0xFF112233, report.entries().get(0).argb());
    }

    @Test
    void zeroAlphaFallsBackToTheEstimator()
    {
        FluidColorCoverage.Report report = FluidColorCoverage.scan(List.of(
                substance("sample", "CuSO4", 0x00000000)));
        FluidColorCoverage.Entry entry = report.entries().get(0);
        assertEquals(FluidColorCoverage.Source.ESTIMATED, entry.source());
        assertEquals(FluidColorEstimator.COPPER_SALT, entry.argb());
        assertEquals(1, report.estimated());
    }

    @Test
    void colourlessSubstanceStaysTransparentInsteadOfBeingGuessed()
    {
        FluidColorCoverage.Report report = FluidColorCoverage.scan(List.of(
                substance("salt", "NaCl", 0x00000000),
                substance("water", "H2O", 0x00000000),
                substance("nitric_oxide", "NO", 0x00000000)));
        assertEquals(3, report.total());
        assertEquals(0, report.direct());
        assertEquals(0, report.estimated());
        assertEquals(3, report.transparent());
        for (FluidColorCoverage.Entry entry : report.entries())
        {
            assertEquals(FluidColorCoverage.Source.TRANSPARENT, entry.source(), entry.id());
            assertEquals(0, entry.argb(), entry.id());
            assertFalse(entry.visible(), entry.id());
        }
    }

    @Test
    void mixedCollectionCountsAndPercentagesAddUp()
    {
        FluidColorCoverage.Report report = FluidColorCoverage.scan(List.of(
                substance("direct", "C6H6", 0xFF00FF00),
                substance("estimated", "FeCl3", 0x00000000),
                substance("transparent", "KCl", 0x00000000)));
        assertEquals(3, report.total());
        assertEquals(1, report.direct());
        assertEquals(1, report.estimated());
        assertEquals(1, report.transparent());
        assertTrue(report.complete());
        assertEquals(1.0 / 3.0, report.fraction(FluidColorCoverage.Source.DIRECT), 1e-12);
        assertEquals(100.0 / 3.0, report.percent(FluidColorCoverage.Source.ESTIMATED), 1e-9);
        assertEquals(1, report.of(FluidColorCoverage.Source.TRANSPARENT).size());
        assertEquals(1, report.of(FluidColorCoverage.Source.DIRECT).size());
    }

    @Test
    void emptyAndNullCollectionsAreSafe()
    {
        FluidColorCoverage.Report empty = FluidColorCoverage.scan(List.of());
        assertEquals(0, empty.total());
        assertTrue(empty.complete());
        assertEquals(0.0, empty.fraction(FluidColorCoverage.Source.DIRECT), 0.0);
        assertEquals(0.0, empty.percent(FluidColorCoverage.Source.ESTIMATED), 0.0);
        FluidColorCoverage.Report nullScan = FluidColorCoverage.scan(null);
        assertEquals(0, nullScan.total());
    }

    @Test
    void describeReportsEveryBucketAndPercentage()
    {
        FluidColorCoverage.Report report = FluidColorCoverage.scan(List.of(
                substance("direct", "C6H6", 0xFF00FF00),
                substance("estimated", "FeCl3", 0x00000000),
                substance("transparent", "KCl", 0x00000000)));
        String text = FluidColorCoverage.describe(report);
        assertTrue(text.contains("3 substances"), text);
        assertTrue(text.contains("DIRECT 1 (33.3%)"), text);
        assertTrue(text.contains("ESTIMATED 1 (33.3%)"), text);
        assertTrue(text.contains("TRANSPARENT 1 (33.3%)"), text);
        assertEquals("Fluid colour coverage: no report",
                FluidColorCoverage.describe(null));
    }

    @Test
    void scanAllReadsTheLiveSubstanceManagerRegistry()
    {
        String markerId = "v11_coverage_marker";
        int before = SubstanceManager.all().size();
        SubstanceManager.register(substance(markerId, "Q", 0xFF123456));
        try
        {
            FluidColorCoverage.Report report = FluidColorCoverage.scanAll();
            assertEquals(before + 1, report.total(),
                    "scanAll must include the newly registered substance");
            FluidColorCoverage.Entry marker = report.entries().stream()
                    .filter(entry -> markerId.equals(entry.id()))
                    .findFirst().orElse(null);
            assertNotNull(marker, "scanAll must contain the registry marker");
            assertEquals(FluidColorCoverage.Source.DIRECT, marker.source());
            assertEquals(0xFF123456, marker.argb());
        }
        finally
        {
            SubstanceManager.remove(markerId);
        }
        assertEquals(before, SubstanceManager.all().size());
    }
}
