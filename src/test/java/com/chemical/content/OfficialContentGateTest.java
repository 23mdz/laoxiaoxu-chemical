package com.chemical.content;

import com.chemical.chemistry.SubstanceManager;
import com.chemical.client.GuideClientSync;
import com.chemical.client.GuideLauncher;
import com.chemical.core.guide.GuideState;
import com.chemical.guide.GuideNetwork;
import com.chemical.guide.GuideServer;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-5a: the administrative control plane drives the three active-view filters
 * as one all-or-nothing switch. A malformed control plane or a failed switch
 * must never leave a half-filtered active view; external pack disable semantics
 * are unchanged, and the internal test setters stay available.
 */
class OfficialContentGateTest
{
    @TempDir
    Path temp;

    private Map<String, Boolean> owned;
    private SubstanceManager.Snapshot substancesBefore;
    private ReactionRegistry.Snapshot reactionsBefore;

    @BeforeEach
    void reset()
    {
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        ContentOwnership.clearCachedCatalogForTests();
        substancesBefore = SubstanceManager.snapshot();
        reactionsBefore = ReactionRegistry.snapshot();
        owned = ContentPackTestSupport.ensureSubstances("water", "ethanol", "sodium_chloride");
    }

    @AfterEach
    void cleanup()
    {
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        ContentPackTestSupport.release(owned);
        SubstanceManager.restore(substancesBefore);
        ReactionRegistry.restore(reactionsBefore);
        GuideClientSync.onDisconnect();
        ContentOwnership.clearCachedCatalogForTests();
    }

    private static ContentControlPlane disabledOfficial()
    {
        return ContentControlPlane.of(
                List.of(PackIdentity.BASE_OFFICIAL_ID), List.of(), true);
    }

    private static void assertFilters(boolean expected)
    {
        assertEquals(expected, ApparatusActiveFilter.isOfficialFilterEnabledForTests(),
                "apparatus filter");
        assertEquals(expected, ReactionActiveFilter.isOfficialFilterEnabledForTests(),
                "reaction filter");
        assertEquals(expected, SubstanceActiveFilter.isOfficialFilterEnabledForTests(),
                "substance filter");
    }

    @Test
    void disabledOfficialDrivesAllThreeFiltersAndReEnableRestores()
    {
        assertFilters(false);
        assertTrue(SubstanceManager.get("ethanol").isPresent());

        ContentPackRuntime.setControlPlane(disabledOfficial());

        assertTrue(ContentPackRuntime.controlPlane()
                .isPackDisabled(PackIdentity.BASE_OFFICIAL_ID));
        assertFilters(true);
        assertTrue(SubstanceManager.get("ethanol").isEmpty(),
                "the active view hides the official substance");
        assertTrue(SubstanceManager.isRegistered("ethanol"),
                "the raw table keeps the definition");
        assertTrue(SubstanceManager.get("water").isPresent(),
                "core water stays active");
        assertTrue(ContentPackRuntime.controlPlaneSwitchError().isEmpty());

        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());

        assertFilters(false);
        assertTrue(SubstanceManager.get("ethanol").isPresent());
        assertTrue(SubstanceManager.get("sodium_chloride").isPresent());
    }

    @Test
    void failedSwitchRollsBackAllFiltersAndKeepsThePreviousControlPlane()
    {
        OfficialContentGate.failNextApplyForTests();
        ContentPackRuntime.setControlPlane(disabledOfficial());

        assertFilters(false);
        assertFalse(ContentPackRuntime.controlPlane()
                .isPackDisabled(PackIdentity.BASE_OFFICIAL_ID),
                "a failed switch must not advertise the official pack as disabled");
        assertTrue(ContentPackRuntime.controlPlaneSwitchError().contains("simulated"),
                ContentPackRuntime.controlPlaneSwitchError());
        assertTrue(SubstanceManager.get("ethanol").isPresent(),
                "the previous all-active view was restored");

        ContentPackRuntime.setControlPlane(disabledOfficial());
        assertFilters(true);
        assertTrue(ContentPackRuntime.controlPlane()
                .isPackDisabled(PackIdentity.BASE_OFFICIAL_ID));
        assertTrue(ContentPackRuntime.controlPlaneSwitchError().isEmpty(),
                "a later successful switch clears the recorded error");
    }

    @Test
    void failedReEnableRollsBackToTheFullyDisabledState()
    {
        ContentPackRuntime.setControlPlane(disabledOfficial());
        assertFilters(true);

        OfficialContentGate.failNextApplyForTests();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());

        assertFilters(true);
        assertTrue(ContentPackRuntime.controlPlane()
                .isPackDisabled(PackIdentity.BASE_OFFICIAL_ID),
                "the previous disabled control plane is kept");
        assertTrue(SubstanceManager.get("ethanol").isEmpty(),
                "no official content leaks back through a half-applied re-enable");
        assertFalse(ContentPackRuntime.controlPlaneSwitchError().isEmpty());
    }

    @Test
    void malformedAndUnsupportedControlPlanesLeaveEverythingActive()
    {
        ContentControlPlane malformed = ContentControlPlane.parse(
                "{\"schema_version\":1,\"disabled_packs\":[\"chemical_official\"");
        assertTrue(malformed.disabledPacks().isEmpty());
        assertFalse(malformed.diagnostics().isEmpty());
        ContentPackRuntime.setControlPlane(malformed);
        assertFilters(false);
        assertTrue(SubstanceManager.get("ethanol").isPresent());
        assertFalse(ContentPackRuntime.controlPlane()
                .isPackDisabled(PackIdentity.BASE_OFFICIAL_ID));

        ContentControlPlane future = ContentControlPlane.parse(
                "{\"schema_version\":2,\"disabled_packs\":[\"chemical_official\"]}");
        assertTrue(future.disabledPacks().isEmpty(),
                "an unsupported schema must not disable content");
        ContentPackRuntime.setControlPlane(future);
        assertFilters(false);
        assertTrue(SubstanceManager.get("ethanol").isPresent());

        ContentPackRuntime.setControlPlane(null);
        assertFilters(false);
        assertTrue(ContentPackRuntime.controlPlane().disabledPacks().isEmpty());
        assertTrue(SubstanceManager.get("ethanol").isPresent());
    }

    @Test
    void disablingAnExternalPackDoesNotInstallTheOfficialFilters()
    {
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of("some_external_pack"), List.of(), true));

        assertFalse(ContentPackRuntime.controlPlane()
                .isPackDisabled(PackIdentity.BASE_OFFICIAL_ID));
        assertFilters(false);
        assertTrue(SubstanceManager.get("ethanol").isPresent());
        assertTrue(SubstanceManager.get("water").isPresent());
    }

    @Test
    void internalTestSettersRemainAvailable()
    {
        ApparatusActiveFilter.setOfficialFilterEnabledForTests(true);
        assertTrue(ApparatusActiveFilter.isOfficialFilterEnabledForTests());
        assertFalse(ReactionActiveFilter.isOfficialFilterEnabledForTests());
        assertFalse(SubstanceActiveFilter.isOfficialFilterEnabledForTests());

        ReactionActiveFilter.setOfficialFilterEnabledForTests(true);
        SubstanceActiveFilter.setOfficialFilterEnabledForTests(true);
        assertFilters(true);

        ReactionActiveFilter.setOfficialFilterEnabledForTests(false);
        SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
        ApparatusActiveFilter.setOfficialFilterEnabledForTests(false);
        assertFilters(false);
    }

    @Test
    void officialDisableWinsOverLegacyFallbackInsteadOfOldManual()
    {
        GuideClientSync.onDisconnect();
        ContentPackRuntime.setControlPlane(disabledOfficial());
        GuideClientSync.acceptHello(new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, GuideState.LEGACY_FALLBACK, 1L, false,
                List.of()));
        assertEquals(GuideLauncher.State.EMPTY, GuideLauncher.state(),
                "an explicit official disable must not open the old official manual");
        assertTrue(GuideLauncher.state() != GuideLauncher.State.LEGACY_FALLBACK);
        GuideClientSync.onDisconnect();
    }

    @Test
    void disabledOfficialResolvesGuideToEmptyEvenWithoutALoadedGuidePack()
    {
        GuideClientSync.onDisconnect();
        ContentPackRuntime.setControlPlane(disabledOfficial());

        assertTrue(ContentPackRuntime.guideDeclared(),
                "disabling official content is an explicit new-environment state");
        assertEquals(GuideLauncher.State.EMPTY, GuideLauncher.state());
        assertEquals(GuideState.EMPTY, GuideServer.catalog().state());
        assertTrue(GuideLauncher.state() != GuideLauncher.State.LEGACY_FALLBACK);
    }

    @Test
    void externalReplacementForHiddenOfficialIdsIsExternalAndStaysActive() throws IOException
    {
        Reaction synthetic = ReactionRegistry.parse(JsonParser.parseString("""
                {"id":"esterification","name_en":"Synthetic official",
                 "name_zh":"Synthetic official","op":"none",
                 "kinetics":{"solver":"ode","rate_constant_per_s":0.01}}
                """).getAsJsonObject());
        assertNotNull(synthetic);
        ReactionRegistry.register(synthetic);
        assertEquals(ContentOwnership.Provider.OFFICIAL,
                ContentOwnership.provider(ContentOwnership.Kind.REACTION, "esterification"));

        ContentPackRuntime.setControlPlane(disabledOfficial());
        assertTrue(SubstanceManager.get("ethanol").isEmpty());
        assertTrue(ReactionRegistry.get("esterification").isEmpty());

        Path dir = Files.createDirectory(temp.resolve("p3b5a_replacement"));
        Files.writeString(dir.resolve("content_pack.json"),
                """
                {"schema_version":4,"pack_id":"p3b5a_replacement","version":"1.0.0",
                 "content":{"substances":["substances.json"],"reactions":["reactions.json"]}}
                """, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("substances.json"),
                """
                [{"id":"ethanol","name_en":"External ethanol","name_zh":"External ethanol",
                  "formula":"C2H5OH","state":"liquid","color":"#112233",
                  "density":0.789,"molar_mass":46.07}]
                """, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("reactions.json"),
                """
                {"reactions":[{"id":"esterification","name_en":"External esterification",
                  "name_zh":"External esterification","op":"none",
                  "kinetics":{"solver":"ode","rate_constant_per_s":0.01}}]}
                """, StandardCharsets.UTF_8);

        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertTrue(report.success(), report.summary());

        assertTrue(SubstanceManager.get("ethanol").isPresent(),
                "a same-id replacement is external content and stays active");
        assertEquals(ContentOwnership.Provider.EXTERNAL,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, "ethanol"));
        assertTrue(ReactionRegistry.get("esterification").isPresent());
        assertEquals(ContentOwnership.Provider.EXTERNAL,
                ContentOwnership.provider(ContentOwnership.Kind.REACTION, "esterification"));
        ContentAvailability.Status ethanol =
                ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "ethanol");
        assertTrue(ethanol.present());
        assertTrue(ethanol.enabled());
        assertTrue(ethanol.available());
        ContentAvailability.Status esterification =
                ContentAvailability.status(ContentOwnership.Kind.REACTION, "esterification");
        assertTrue(esterification.present());
        assertTrue(esterification.enabled());
        assertTrue(esterification.available());
        assertTrue(SubstanceManager.get("sodium_chloride").isEmpty(),
                "other official content stays hidden");
        assertFilters(true);
    }
}
