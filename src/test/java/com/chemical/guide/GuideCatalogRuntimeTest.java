package com.chemical.guide;

import com.chemical.content.ContentPack;
import com.chemical.content.ContentPackGuide;
import com.chemical.content.ContentPackLoadReport;
import com.chemical.content.ContentPackLoader;
import com.chemical.content.ContentPackManifest;
import com.chemical.content.ContentPackRegistry;
import com.chemical.content.ContentPackRuntime;
import com.chemical.content.ContentControlPlane;
import com.chemical.content.PackIdentity;
import com.chemical.core.guide.GuideAckStatus;
import com.chemical.core.guide.GuideCatalog;
import com.chemical.core.guide.GuideProgressKey;
import com.chemical.core.guide.GuideState;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2b server authorization source: the catalog used by {@link GuideServer} is
 * built from the installed content-pack guide set, keeps the owning pack id in
 * the progress key, and reports manifest-disabled guides as disabled rather
 * than unknown (ADR-001 D6, §8.4).
 */
class GuideCatalogRuntimeTest
{
    @BeforeEach
    @AfterEach
    void reset()
    {
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
    }

    private static Path builtInData()
    {
        return Path.of("src/main/resources/data/chemical").toAbsolutePath().normalize();
    }

    @Test
    void catalogContainsTheInstalledGuideWithPackIdentityAndDigest()
    {
        ContentPack builtIn = ContentPack.load(builtInData(), PackIdentity.Source.BASE_OFFICIAL);
        ContentPackLoadReport report = builtIn.apply();
        assertTrue(report.success(), report.summary());

        var installed = ContentPackRuntime.installedGuides();
        assertEquals(1, installed.size());
        ContentPackRuntime.InstalledGuide source = installed.get(0);
        ContentPackGuide guide = source.guide();
        GuideProgressKey key = new GuideProgressKey(
                source.packId(), guide.id(), guide.version());

        GuideCatalog catalog = GuideServer.catalog();
        assertEquals(GuideState.AVAILABLE, catalog.state());
        assertEquals(1, catalog.guides().size());
        assertEquals(GuideAckStatus.OK, catalog.authorize(key).status());
        assertEquals(guide.totalPages(), catalog.authorize(key).pageCount());
        assertEquals(guide.contentDigest(),
                catalog.guides().iterator().next().digest());
        assertEquals("chemical_official", source.packId(),
                "the built-in base content resolves to the reserved official id");
        assertEquals(GuideAckStatus.UNKNOWN_GUIDE,
                catalog.authorize(new GuideProgressKey(
                        source.packId(), guide.id(), guide.version() + 1)).status());
        assertEquals(GuideAckStatus.UNKNOWN_GUIDE,
                catalog.authorize(new GuideProgressKey(
                        "other_pack", guide.id(), guide.version())).status());
    }

    @Test
    void manifestDisabledGuideAuthorizesAsDisabledNotUnknown()
    {
        ContentPack builtIn = ContentPack.load(builtInData(), PackIdentity.Source.BASE_OFFICIAL);
        assertTrue(builtIn.apply().success());
        ContentPackRuntime.InstalledGuide source = ContentPackRuntime.installedGuides().get(0);
        GuideProgressKey key = new GuideProgressKey(
                source.packId(), source.guide().id(), source.guide().version());

        ContentPackLoader.apply(ContentPackManifest.parse(JsonParser.parseString(
                "{\"schema_version\":1,\"disabled\":[\"chemical_lab_manual\"]}")
                .getAsJsonObject()));

        GuideCatalog catalog = GuideServer.catalog();
        assertEquals(GuideState.DISABLED, catalog.state());
        assertTrue(catalog.guides().isEmpty());
        assertEquals(GuideAckStatus.GUIDE_DISABLED, catalog.authorize(key).status());
        assertEquals(GuideAckStatus.GUIDE_DISABLED, catalog.authorize(
                new GuideProgressKey(source.packId(), "chemical_lab_manual", 1)).status());
        assertTrue(ContentPackRuntime.guideDisabledIds().contains("chemical_lab_manual"));
        assertTrue(ContentPackRuntime.isGuideDisabled("chemical_lab_manual"));
        assertFalse(ContentPackRuntime.isGuideDisabled("unknown_guide"));
    }

    @Test
    void controlPlaneDisabledGuideUsesTheSameExplicitDisablePath()
    {
        ContentPack builtIn = ContentPack.load(builtInData(), PackIdentity.Source.BASE_OFFICIAL);
        assertTrue(builtIn.apply().success());
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of(), List.of("chemical_lab_manual"), true));

        GuideCatalog catalog = GuideServer.catalog();
        assertEquals(GuideState.DISABLED, catalog.state());
        assertTrue(catalog.guides().isEmpty());
        assertEquals(GuideAckStatus.GUIDE_DISABLED, catalog.authorize(
                new GuideProgressKey("chemical_official", "chemical_lab_manual", 1)).status());
        assertTrue(ContentPackRuntime.guideDisabledSignal());
        assertTrue(ContentPackRuntime.guideDisabledIds().contains("chemical_lab_manual"));
    }

    @Test
    void guideEnabledFalseDisablesTheWholeSystemAndRefusesAuthorization()
    {
        ContentPack builtIn = ContentPack.load(builtInData(), PackIdentity.Source.BASE_OFFICIAL);
        assertTrue(builtIn.apply().success());
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of(), List.of(), false));

        GuideCatalog catalog = GuideServer.catalog();
        assertEquals(GuideState.DISABLED, catalog.state());
        assertTrue(catalog.guides().isEmpty());
        assertEquals(GuideAckStatus.GUIDE_DISABLED, catalog.authorize(
                new GuideProgressKey("chemical_official", "chemical_lab_manual", 1)).status());
        assertTrue(ContentPackRuntime.installedGuides().isEmpty());
        assertTrue(ContentPackRuntime.guideDeclared(),
                "the system is disabled, not an old environment without guide support");
    }
}
