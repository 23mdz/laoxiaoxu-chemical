package com.chemical.content;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.client.GuideLauncher;
import com.chemical.core.guide.GuideAckStatus;
import com.chemical.core.guide.GuideProgressKey;
import com.chemical.core.guide.GuideState;
import com.chemical.guide.GuideServer;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3a: control-plane integration with the loader plan, guide runtime, server
 * catalog and the core water protection. P3b-5a wires
 * {@code disabled_packs: ["chemical_official"]} into the active-view filters
 * (see {@code OfficialContentGateTest} and the P3b-5a integration test); this
 * class keeps the P3a plan/guide/core-protection assertions. P3b-5b covers the
 * recipe, loot and world-generation entry gates in {@code OfficialEntryGateTest};
 * P3 still needs the real dedicated-server/client verification (P5).
 */
class ContentControlIntegrationTest
{
    @TempDir
    Path temp;

    @BeforeEach
    @AfterEach
    void reset()
    {
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
    }

    private Path guidePack(String name, String manifest, String guideId) throws IOException
    {
        Path dir = Files.createDirectory(temp.resolve(name));
        Files.writeString(dir.resolve("content_pack.json"), manifest, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("guides.json"),
                "{\"schema\":1,\"guides\":[{\"id\":\"" + guideId + "\",\"version\":1,"
                        + "\"title_key\":\"chemical.guide." + guideId + ".title\",\"chapters\":[{"
                        + "\"title_key\":\"chemical.guide." + guideId + ".chapter\",\"pages\":[{"
                        + "\"title_key\":\"chemical.guide." + guideId + ".page\","
                        + "\"line_keys\":[\"chemical.guide." + guideId + ".line\"]}]}]}]}",
                StandardCharsets.UTF_8);
        return dir;
    }

    private static String guideManifest(String packId, String guideId, String extra)
    {
        return "{\"schema_version\":4,\"pack_id\":\"" + packId + "\",\"version\":\"1.0.0\","
                + extra + "\"content\":{\"guides\":[\"guides.json\"]}}";
    }

    @Test
    void controlDisabledPackIsNotLoadedButItsGuideDeclarationStillCounts() throws IOException
    {
        Path dir = guidePack("disabled_guide_pack",
                guideManifest("disabled_guide_pack", "disabled_pack_guide", ""),
                "disabled_pack_guide");
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of("disabled_guide_pack"), List.of(), true));

        ContentPackLoadReport report = ContentPackLoader.loadPlanned(dir);

        assertFalse(report.hasErrors(), report.summary());
        assertTrue(report.warnings().stream().anyMatch(w -> w.contains("disabled by config/chemical/content_packs.json")));
        assertTrue(ContentPackRuntime.guides().isEmpty());
        assertTrue(ContentPackRuntime.installedGuides().isEmpty());
        assertTrue(ContentPackRuntime.guideDeclared(),
                "a disabled guide-declaring pack still marks the environment as guide-capable");
        assertFalse(ContentPackRuntime.guideDisabledSignal());
        assertFalse(ContentPackRuntime.guideRejected());
        assertEquals(List.of("disabled_guide_pack"),
                List.copyOf(ContentPackRuntime.disabledPackGuideDeclarations()));
    }

    @Test
    void disabledPackManifestDeletionsAreNotApplied() throws IOException
    {
        Path keep = guidePack("guide_pack", guideManifest("guide_pack", "guide_keep", ""), "guide_keep");
        ContentPackLoadReport first = ContentPackLoader.loadPlanned(keep);
        assertFalse(first.hasErrors(), first.summary());
        assertEquals(1, ContentPackRuntime.installedGuides().size());

        Path deleter = guidePack("disabled_deleter",
                guideManifest("disabled_deleter", "guide_other",
                        "\"disabled\":[\"guide_keep\"],"), "guide_other");
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of("disabled_deleter"), List.of(), true));
        ContentPackLoadReport second = ContentPackLoader.loadPlanned(deleter);

        assertFalse(second.hasErrors(), second.summary());
        List<ContentPackRuntime.InstalledGuide> installed = ContentPackRuntime.installedGuides();
        assertEquals(1, installed.size());
        assertEquals("guide_keep", installed.get(0).guide().id());
        assertFalse(ContentPackRuntime.guideDisabledSignal(),
                "a disabled pack's manifest must not disable an already-installed guide");
    }

    @Test
    void controlDisabledGuidesUseTheManifestExplicitDisablePath() throws IOException
    {
        Path dir = guidePack("guide_pack", guideManifest("guide_pack", "guide_keep", ""), "guide_keep");
        assertFalse(ContentPackLoader.loadPlanned(dir).hasErrors());
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of(), List.of("guide_keep"), true));

        assertTrue(ContentPackRuntime.guides().isEmpty());
        assertTrue(ContentPackRuntime.installedGuides().isEmpty());
        assertTrue(ContentPackRuntime.guideDeclared());
        assertTrue(ContentPackRuntime.guideDisabledSignal());
        assertTrue(ContentPackRuntime.guideDisabledIds().contains("guide_keep"));
        assertTrue(ContentPackRuntime.isGuideDisabled("guide_keep"));

        var catalog = GuideServer.catalog();
        assertEquals(GuideState.DISABLED, catalog.state());
        assertTrue(catalog.guides().isEmpty());
        assertEquals(GuideAckStatus.GUIDE_DISABLED,
                catalog.authorize(new GuideProgressKey("guide_pack", "guide_keep", 1)).status());
    }

    @Test
    void guideEnabledFalseEmptiesTheRuntimeAndServerCatalog() throws IOException
    {
        Path dir = guidePack("guide_pack", guideManifest("guide_pack", "guide_keep", ""), "guide_keep");
        assertFalse(ContentPackLoader.loadPlanned(dir).hasErrors());
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of(), List.of(), false));

        assertFalse(ContentPackRuntime.guideSystemEnabled());
        assertTrue(ContentPackRuntime.guides().isEmpty());
        assertTrue(ContentPackRuntime.installedGuides().isEmpty());
        assertTrue(ContentPackRuntime.findGuide("guide_keep").isEmpty());
        assertTrue(ContentPackRuntime.guideDeclared());

        var catalog = GuideServer.catalog();
        assertEquals(GuideState.DISABLED, catalog.state());
        assertTrue(catalog.guides().isEmpty());
        assertEquals(GuideAckStatus.GUIDE_DISABLED,
                catalog.authorize(new GuideProgressKey("guide_pack", "guide_keep", 1)).status());
    }

    @Test
    void loadDirectoryRefusesAControlDisabledPack() throws IOException
    {
        Path dir = guidePack("blocked_pack", guideManifest("blocked_pack", "blocked_guide", ""),
                "blocked_guide");
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of("blocked_pack"), List.of(), true));

        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);

        assertFalse(report.success(), report.summary());
        assertTrue(report.hasErrors());
        assertTrue(report.errors().stream().anyMatch(e -> e.contains("disabled by config/chemical/content_packs.json")));
        assertTrue(ContentPackRuntime.installedGuides().isEmpty());
    }

    @Test
    void builtInOfficialManifestDeclaresExplicitIdentityAndVersion() throws IOException
    {
        Path data = Path.of("src/main/resources/data/chemical").toAbsolutePath().normalize();
        ContentPack builtIn = ContentPack.load(data, PackIdentity.Source.BASE_OFFICIAL, "chemical");
        assertEquals("chemical_official", builtIn.identity().packId());
        assertEquals("1.0.0", builtIn.identity().versionText());
        assertFalse(builtIn.identity().legacyIdentity());

        assertTrue(builtIn.apply().success());
        assertEquals("chemical_official", ContentPackRuntime.installedGuides().get(0).packId());
        assertEquals("chemical_lab_manual", ContentPackRuntime.installedGuides().get(0).guide().id());
        assertEquals("chemical_official", GuideServer.catalog().guides().iterator().next().key().packId());
    }

    @Test
    void legacyOfficialManifestStillDerivesChemicalOfficial() throws IOException
    {
        Path dir = guidePack("legacy_official",
                "{\"schema_version\":4,\"content\":{\"guides\":[\"guides.json\"]}}", "legacy_guide");
        ContentPack legacy = ContentPack.load(dir, PackIdentity.Source.BASE_OFFICIAL, "chemical");
        assertEquals("chemical_official", legacy.identity().packId());
        assertEquals("0.0.0", legacy.identity().versionText());
        assertTrue(legacy.identity().legacyIdentity());

        assertTrue(legacy.apply().success());
        ContentPackRuntime.InstalledGuide installed = ContentPackRuntime.installedGuides().get(0);
        assertEquals("chemical_official", installed.packId());
        assertTrue(installed.identity().legacyIdentity());
    }

    @Test
    void thirdPartyCannotImpersonateChemicalOfficial() throws IOException
    {
        Path dir = guidePack("fake_official",
                guideManifest("chemical_official", "fake_guide", ""), "fake_guide");
        assertThrows(ContentPackException.class, () -> ContentPack.load(dir));
    }

    @Test
    void waterIsProtectedInDeletionOnlyAndPackTransactions() throws IOException
    {
        Map<String, Boolean> owned = ContentPackTestSupport.ensureSubstances("water");
        try
        {
            ContentPackLoader.apply(ContentPackManifest.parse(JsonParser.parseString(
                    "{\"schema_version\":1,\"disabled\":[\"water\"],\"removed\":[\"water\"]}")
                    .getAsJsonObject()));
            assertTrue(SubstanceManager.get("water").isPresent(),
                    "water must survive a manifest deletion request");
            assertFalse(ContentPackRuntime.isGuideDisabled("water"));

            Path dir = guidePack("water_deleter",
                    guideManifest("water_deleter", "water_guide", "\"disabled\":[\"water\"],"),
                    "water_guide");
            ContentPackLoadReport report = ContentPackLoader.loadPlanned(dir);
            assertTrue(SubstanceManager.get("water").isPresent(),
                    "water must survive a content-pack deletion transaction");
            assertFalse(report.hasErrors(), report.summary());
            assertTrue(report.warnings().stream().anyMatch(w -> w.contains("core id") && w.contains("water")),
                    report.warnings().toString());
            assertTrue(ContentPackRuntime.findGuide("water_guide").isPresent(),
                    "the pack's own guide still applies");
        }
        finally
        {
            ContentPackTestSupport.release(owned);
        }
    }

    /**
     * P3b-1: element symbols and element-derived runtime substances join water
     * in the core set. A deletion-only manifest and a content-pack transaction
     * can neither remove the registered records nor turn them into guide
     * disable signals, and both report one bounded core-id warning.
     */
    @Test
    void elementCoreIdsSurviveDeletionOnlyAndPackTransactions() throws IOException
    {
        Map<String, Boolean> ownedWater = ContentPackTestSupport.ensureSubstances("water");
        List<String> added = new java.util.ArrayList<>();
        try
        {
            if (SubstanceManager.get("element_fe").isEmpty())
            {
                SubstanceManager.register(new Substance("element_fe", "Fe", "Iron", "铁",
                        SubstanceState.SOLID, 0xFF808080, 7.874, 55.845, 1538.0, 2862.0,
                        Set.of("element")));
                added.add("element_fe");
            }
            if (SubstanceManager.get("carbon_graphite").isEmpty())
            {
                SubstanceManager.register(new Substance("carbon_graphite", "C", "Graphite", "石墨",
                        SubstanceState.SOLID, 0xFF333333, 2.267, 12.011, 3550.0, 4027.0,
                        Set.of("element")));
                added.add("carbon_graphite");
            }

            ContentPackLoader.apply(ContentPackManifest.parse(JsonParser.parseString(
                    "{\"schema_version\":1,\"disabled\":[\"Fe\",\"H\",\"element_fe\","
                            + "\"carbon_graphite\"],\"removed\":[\"element_fe\",\"water\"]}")
                    .getAsJsonObject()));
            assertTrue(SubstanceManager.get("water").isPresent(),
                    "water must survive a manifest deletion request");
            assertTrue(SubstanceManager.get("element_fe").isPresent(),
                    "an element_* runtime substance must survive a manifest deletion request");
            assertTrue(SubstanceManager.get("carbon_graphite").isPresent(),
                    "an explicit element profile must survive a manifest deletion request");
            assertFalse(ContentPackRuntime.isGuideDisabled("element_fe"));
            assertFalse(ContentPackRuntime.isGuideDisabled("Fe"));

            Path dir = guidePack("element_deleter",
                    guideManifest("element_deleter", "element_guide",
                            "\"disabled\":[\"Fe\",\"element_fe\",\"carbon_graphite\",\"water\"],"),
                    "element_guide");
            ContentPackLoadReport report = ContentPackLoader.loadPlanned(dir);
            assertFalse(report.hasErrors(), report.summary());
            assertTrue(SubstanceManager.get("water").isPresent(),
                    "water must survive a content-pack deletion transaction");
            assertTrue(SubstanceManager.get("element_fe").isPresent(),
                    "element_fe must survive a content-pack deletion transaction");
            assertTrue(SubstanceManager.get("carbon_graphite").isPresent(),
                    "carbon_graphite must survive a content-pack deletion transaction");
            assertTrue(report.warnings().stream()
                            .anyMatch(w -> w.contains("core id") && w.contains("element_fe")),
                    report.warnings().toString());
            assertTrue(ContentPackRuntime.findGuide("element_guide").isPresent(),
                    "the pack's own guide still applies");
        }
        finally
        {
            for (String id : added) SubstanceManager.remove(id);
            ContentPackTestSupport.release(ownedWater);
        }
    }

    @Test
    void disabledPackGuideDeclarationResolvesToEmptyNotLegacy()
    {
        // The loader sets this marker when a guide-declaring pack is disabled by
        // the control plane. No server state is involved here.
        ContentPackRuntime.setDisabledPackGuideDeclarations(List.of("chemical_official"));
        assertEquals(GuideLauncher.State.EMPTY, GuideLauncher.state());
        assertEquals(GuideState.EMPTY, GuideServer.catalog().state());
    }
}
