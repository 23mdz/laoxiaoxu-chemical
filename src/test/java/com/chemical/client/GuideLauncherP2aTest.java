package com.chemical.client;

import com.chemical.content.ContentPack;
import com.chemical.content.ContentPackGuide;
import com.chemical.content.ContentPackLoadReport;
import com.chemical.content.ContentPackLoader;
import com.chemical.content.ContentPackManifest;
import com.chemical.content.ContentPackRegistry;
import com.chemical.content.ContentPackRuntime;
import com.chemical.content.PackIdentity;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2a (ADR-001 D3): the guide entry state machine without server progress.
 * Explicit disable / empty / broken guide systems show an empty state; only an
 * environment with no guide declaration and no disable signal falls back to the
 * legacy hard-coded {@link GuideScreen}. Third-party guides stay selectable
 * next to the built-in manual.
 */
class GuideLauncherP2aTest
{
    @TempDir
    Path temp;

    @BeforeEach
    @AfterEach
    void reset()
    {
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
    }

    private static ContentPackGuide guide(String id)
    {
        return new ContentPackGuide(id, 1, "chemical.guide." + id + ".title",
                List.of(new ContentPackGuide.Chapter("chemical.guide." + id + ".chapter",
                        List.of(new ContentPackGuide.Page("chemical.guide." + id + ".page",
                                List.of("chemical.guide." + id + ".line"))))));
    }

    private Path writePack(String name, String manifest, String guidesJson) throws IOException
    {
        Path dir = Files.createDirectory(temp.resolve(name));
        Files.writeString(dir.resolve("content_pack.json"), manifest, StandardCharsets.UTF_8);
        if (guidesJson != null)
            Files.writeString(dir.resolve("guides.json"), guidesJson, StandardCharsets.UTF_8);
        return dir;
    }

    private static String guidesDocument(String id)
    {
        return "{\"schema\":1,\"guides\":[{\"id\":\"" + id + "\",\"version\":1,"
                + "\"title_key\":\"chemical.guide." + id + ".title\",\"chapters\":[{"
                + "\"title_key\":\"chemical.guide." + id + ".chapter\",\"pages\":[{"
                + "\"title_key\":\"chemical.guide." + id + ".page\","
                + "\"line_keys\":[\"chemical.guide." + id + ".line\"]}]}]}]}";
    }

    // -------------------------------------------------------------- resolver --

    @Test
    void resolverKeepsLegacyFallbackOnlyForUndeclaredEnvironments()
    {
        ContentPackGuide usable = guide("usable_guide");

        assertEquals(GuideLauncher.State.AVAILABLE,
                GuideLauncher.resolve(List.of(usable), false, false, false));
        assertEquals(GuideLauncher.State.AVAILABLE,
                GuideLauncher.resolve(List.of(usable), true, true, true),
                "usable guides win over disable/error signals");
        assertEquals(GuideLauncher.State.DISABLED,
                GuideLauncher.resolve(List.of(), true, true, false));
        assertEquals(GuideLauncher.State.DISABLED,
                GuideLauncher.resolve(List.of(), true, true, true),
                "explicit disable wins over a broken guide partition");
        assertEquals(GuideLauncher.State.ERROR,
                GuideLauncher.resolve(List.of(), true, false, true));
        assertEquals(GuideLauncher.State.EMPTY,
                GuideLauncher.resolve(List.of(), true, false, false));
        assertEquals(GuideLauncher.State.LEGACY_FALLBACK,
                GuideLauncher.resolve(List.of(), false, false, false));
        assertEquals(GuideLauncher.State.LEGACY_FALLBACK,
                GuideLauncher.resolve(null, false, false, false));
    }

    @Test
    void noGuideSignalUsesTheLegacyScreenState()
    {
        assertEquals(GuideLauncher.State.LEGACY_FALLBACK, GuideLauncher.state());
        assertTrue(GuideLauncher.availableGuides().isEmpty());
        assertFalse(ContentPackRuntime.guideDeclared());
        assertFalse(ContentPackRuntime.guideDisabledSignal());
        assertFalse(ContentPackRuntime.guideRejected());
    }

    // ------------------------------------------------------- explicit disable --

    @Test
    void explicitDisableOfTheBuiltInGuideShowsDisabledStateNotLegacy() throws IOException
    {
        Path data = Path.of("src/main/resources/data/chemical").toAbsolutePath().normalize();
        ContentPack builtIn = ContentPack.load(data, PackIdentity.Source.BASE_OFFICIAL);
        ContentPackLoadReport applied = builtIn.apply();
        assertTrue(applied.success(), applied.summary());
        assertEquals(GuideLauncher.State.AVAILABLE, GuideLauncher.state());
        assertEquals(1, GuideLauncher.availableGuides().size());

        // Existing manifest disabled/removed matching a guide id is the P2a
        // explicit disable signal; no new manifest field is introduced.
        ContentPackLoader.apply(ContentPackManifest.parse(JsonParser.parseString(
                "{\"schema_version\":1,\"disabled\":[\"chemical_lab_manual\"]}")
                .getAsJsonObject()));

        assertEquals(GuideLauncher.State.DISABLED, GuideLauncher.state());
        assertFalse(GuideLauncher.state() == GuideLauncher.State.LEGACY_FALLBACK,
                "explicit disable must never fall back to the legacy screen");
        assertTrue(GuideLauncher.availableGuides().isEmpty());
        assertTrue(ContentPackRuntime.guideDisabledSignal());
        assertTrue(ContentPackRuntime.guideDeclared());
        assertEquals(GuideLauncher.State.DISABLED,
                new GuideEmptyScreen(GuideLauncher.State.DISABLED).stateForTest());
        assertEquals("chemical.guide.select.disabled",
                new GuideEmptyScreen(GuideLauncher.State.DISABLED).messageKeyForTest());
    }

    @Test
    void disabledGuidePackLoadsGameplayAndStillResolvesToEmptyState() throws IOException
    {
        Path dir = writePack("disabled_pack", """
                {"schema_version":4,"disabled":["p2a_disabled_guide"],
                 "content":{"guides":["guides.json"]}}
                """, guidesDocument("p2a_disabled_guide"));
        ContentPackLoadReport report = ContentPack.load(dir).apply();

        assertTrue(report.success(), report.summary());
        assertEquals(GuideLauncher.State.DISABLED, GuideLauncher.state());
        assertTrue(GuideLauncher.availableGuides().isEmpty());
        assertTrue(GuideLauncher.state() != GuideLauncher.State.LEGACY_FALLBACK);
    }

    // ---------------------------------------------------------- broken guides --

    @Test
    void brokenGuidePackShowsEmptyErrorStateNotLegacy() throws IOException
    {
        Path dir = writePack("broken_pack", """
                {"schema_version":4,"content":{"guides":["guides.json"]}}
                """, "{\"schema\":1,\"guides\":[");
        ContentPackLoadReport report = ContentPack.load(dir).apply();

        assertFalse(report.success(), report.summary());
        assertTrue(report.gameplayApplied(), report.summary());
        assertEquals(GuideLauncher.State.ERROR, GuideLauncher.state());
        assertTrue(GuideLauncher.availableGuides().isEmpty());
        assertTrue(GuideLauncher.state() != GuideLauncher.State.LEGACY_FALLBACK);
        assertEquals("chemical.guide.select.error",
                new GuideEmptyScreen(GuideLauncher.State.ERROR).messageKeyForTest());
    }

    // -------------------------------------------------------------- selection --

    @Test
    void thirdPartyGuideStaysVisibleAndSelectableNextToTheBuiltInManual() throws IOException
    {
        Path data = Path.of("src/main/resources/data/chemical").toAbsolutePath().normalize();
        ContentPack builtIn = ContentPack.load(data, PackIdentity.Source.BASE_OFFICIAL);
        assertTrue(builtIn.apply().success());
        Path thirdParty = writePack("third_party_pack", """
                {"schema_version":4,"content":{"guides":["guides.json"]}}
                """, guidesDocument("third_party_guide"));
        ContentPackLoadReport report = ContentPack.load(thirdParty).apply();
        assertTrue(report.success(), report.summary());
        assertEquals(1, report.loadedCount(ContentPackLoadReport.GUIDES));

        List<ContentPackGuide> available = GuideLauncher.availableGuides();
        assertEquals(2, available.size());
        assertTrue(available.stream().anyMatch(g -> "chemical_lab_manual".equals(g.id())),
                "built-in manual stays available");
        assertTrue(available.stream().anyMatch(g -> "third_party_guide".equals(g.id())),
                "third-party guide is not shadowed");
        assertEquals(GuideLauncher.State.AVAILABLE, GuideLauncher.state());
        assertNotNull(GuideLauncher.chooseGuide(available),
                "single-guide callers keep the built-in preference");

        GuidePickerScreen picker = new GuidePickerScreen(available);
        assertEquals(2, picker.guideCountForTest());
        assertEquals(3, picker.buildControlsForTest(),
                "two guide rows plus the close button");
        assertEquals(1, picker.pageCountForTest());
        assertEquals("chemical_lab_manual", picker.guideIdForTest(0),
                "the built-in manual is listed");
        assertEquals("third_party_guide", picker.guideIdForTest(1),
                "the third-party guide is listed and selectable");
    }

    @Test
    void pickerPagesMoreThanSevenGuides()
    {
        List<ContentPackGuide> many = new ArrayList<>();
        for (int i = 0; i < 8; i++) many.add(guide("paged_guide_" + i));
        GuidePickerScreen picker = new GuidePickerScreen(many);
        assertEquals(8, picker.guideCountForTest());
        assertEquals(2, picker.pageCountForTest());
        assertEquals(7 + 2 + 1, picker.buildControlsForTest(),
                "seven guide rows, previous/next and close");
        picker.changePage(1);
        assertEquals(1, picker.pageForTest());
    }

    @Test
    void emptyGuideSystemShowsEmptyStateAndOneCloseControl()
    {
        GuideLauncher.State state = GuideLauncher.resolve(List.of(), true, false, false);
        assertEquals(GuideLauncher.State.EMPTY, state);
        GuideEmptyScreen screen = new GuideEmptyScreen(state);
        assertEquals(1, screen.buildControlsForTest());
        assertEquals("chemical.guide.select.empty", screen.messageKeyForTest());
    }

    @Test
    void controlPlaneGuideDisableWinsOverUsableGuidesAndLegacyFallback()
    {
        ContentPackGuide usable = guide("usable_guide");
        assertEquals(GuideLauncher.State.DISABLED,
                GuideLauncher.resolve(List.of(usable), false, false, false, false));
        assertEquals(GuideLauncher.State.DISABLED,
                GuideLauncher.resolve(List.of(), false, false, false, false),
                "explicit disable must not fall back to the legacy screen");
    }
}
