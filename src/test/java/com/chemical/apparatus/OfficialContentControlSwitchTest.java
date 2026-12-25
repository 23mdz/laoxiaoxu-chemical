package com.chemical.apparatus;

import com.chemical.api.ChemicalApi;
import com.chemical.chemistry.ElementRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.client.GuideClientSync;
import com.chemical.client.GuideLauncher;
import com.chemical.content.ApparatusActiveFilter;
import com.chemical.content.ContentAvailability;
import com.chemical.content.ContentControlPlane;
import com.chemical.content.ContentOwnership;
import com.chemical.content.ContentPack;
import com.chemical.content.ContentPackRegistry;
import com.chemical.content.ContentPackRuntime;
import com.chemical.content.PackIdentity;
import com.chemical.content.ReactionActiveFilter;
import com.chemical.content.SubstanceActiveFilter;
import com.chemical.core.guide.GuideState;
import com.chemical.guide.GuideServer;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-5a end-to-end control switch over the three active-view filters: the
 * administrative {@code disabled_packs: ["chemical_official"]} entry hides the
 * official substances/reactions/apparatus, keeps water, the 60 elements, the
 * 62 element-derived substances, the registration shell and old-NBT fallbacks,
 * resolves the official guide to EMPTY, and restores everything on re-enable.
 * P3b-5b covers the recipe, loot and world-generation entry gates in
 * {@code OfficialEntryGateTest}; this test still makes no claim that P3 is
 * complete, because the real dedicated-server/client verification is pending.
 */
class OfficialContentControlSwitchTest
{
    private static final String APPARATUS_RESOURCES = "/assets/chemical/apparatus/";
    private static final String OFFICIAL_GUIDE = "chemical_lab_manual";

    private SubstanceManager.Snapshot substancesBefore;
    private ReactionRegistry.Snapshot reactionsBefore;
    private ApparatusRegistry.Snapshot apparatusBefore;

    private static JsonElement document(String name) throws IOException
    {
        try (InputStream in = OfficialContentControlSwitchTest.class
                .getResourceAsStream(APPARATUS_RESOURCES + name))
        {
            assertNotNull(in, "missing bundled resource " + APPARATUS_RESOURCES + name);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static Path dataChemical()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical");
        if (Files.isDirectory(direct)) return direct.toAbsolutePath().normalize();
        Path current = Path.of("").toAbsolutePath();
        while (current != null)
        {
            Path nested = current.resolve("src/main/resources/data/chemical");
            if (Files.isDirectory(nested)) return nested.toAbsolutePath().normalize();
            current = current.getParent();
        }
        throw new IllegalStateException("cannot locate data/chemical from "
                + Path.of("").toAbsolutePath());
    }

    private static Set<String> familyIds() throws IOException
    {
        Set<String> ids = new LinkedHashSet<>();
        for (JsonElement el : document("families.json").getAsJsonObject()
                .getAsJsonArray("families"))
            ids.add(el.getAsJsonObject().get("id").getAsString());
        return ids;
    }

    private static Set<String> aliasIds() throws IOException
    {
        return new LinkedHashSet<>(document("aliases.json").getAsJsonObject()
                .getAsJsonObject("aliases").keySet());
    }

    private static void loadApparatus() throws IOException
    {
        ApparatusRegistry.clearTables();
        JsonArray builtin = document("builtin.json").getAsJsonArray();
        for (JsonElement el : builtin)
            ApparatusRegistry.register(ApparatusRegistry.parseApparatus(el.getAsJsonObject()));
        ApparatusRegistry.loadFamilies(
                document("families.json").getAsJsonObject().getAsJsonArray("families"));
        ApparatusRegistry.loadAliases(
                document("aliases.json").getAsJsonObject().getAsJsonObject("aliases"));
    }

    private static void loadReactions(Path directory) throws IOException
    {
        ReactionRegistry.restore(new ReactionRegistry.Snapshot(java.util.Map.of(), false));
        List<Path> files;
        try (Stream<Path> stream = Files.walk(directory))
        {
            files = stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .filter(path -> !path.getFileName().toString().equals("template_conditions.json"))
                    .filter(path -> !path.toString().contains(
                            java.io.File.separator + "templates" + java.io.File.separator))
                    .sorted()
                    .toList();
        }
        for (Path file : files)
        {
            JsonElement root = JsonParser.parseString(Files.readString(file));
            JsonArray array = root.isJsonArray() ? root.getAsJsonArray()
                    : root.isJsonObject() && root.getAsJsonObject().has("reactions")
                    ? root.getAsJsonObject().getAsJsonArray("reactions") : null;
            if (array == null) continue;
            for (JsonElement el : array)
            {
                Reaction reaction = ReactionRegistry.parse(el.getAsJsonObject());
                if (reaction != null) ReactionRegistry.register(reaction);
            }
        }
    }

    @BeforeEach
    void loadBundledContent() throws IOException
    {
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        GuideClientSync.onDisconnect();
        substancesBefore = SubstanceManager.snapshot();
        reactionsBefore = ReactionRegistry.snapshot();
        apparatusBefore = ApparatusRegistry.snapshot();
        SubstanceManager.reload();
        loadReactions(dataChemical().resolve("reactions"));
        loadApparatus();
        ContentPack builtIn = ContentPack.load(dataChemical(), PackIdentity.Source.BASE_OFFICIAL,
                "chemical");
        assertTrue(builtIn.apply().success(), "the built-in official guide pack must apply");
    }

    @AfterEach
    void restore()
    {
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        GuideClientSync.onDisconnect();
        SubstanceManager.restore(substancesBefore);
        ReactionRegistry.restore(reactionsBefore);
        ApparatusRegistry.restore(apparatusBefore);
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
    void defaultControlPlaneKeepsBaselineCountsWaterAndGuide() throws IOException
    {
        assertFilters(false);
        assertEquals(208, ChemicalApi.substances().size(),
                "the 208-entry ownership catalogue is unchanged");
        assertEquals(270, SubstanceManager.all().size(),
                "208 authored substances + 62 element-derived records");
        assertEquals(207, ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).size());
        assertEquals(63, ContentOwnership.coreIds(ContentOwnership.Kind.SUBSTANCE).size());
        assertEquals(60, ElementRegistry.size());
        assertEquals(147, ReactionRegistry.all().size());
        assertEquals(147, ContentOwnership.officialIds(ContentOwnership.Kind.REACTION).size());
        assertEquals(107, ApparatusRegistry.all().size());
        assertEquals(107, ApparatusRegistry.registrationCatalog().size());
        assertEquals(36, ApparatusRegistry.families().size());
        assertEquals(99, aliasIds().size());
        Set<String> families = familyIds();
        assertEquals(71, ApparatusRegistry.registrationCatalog().stream()
                .filter(type -> !families.contains(type.id())).count());
        assertTrue(SubstanceManager.get("water").isPresent());
        assertTrue(SubstanceManager.get("ethanol").isPresent());
        assertTrue(ReactionRegistry.get("esterification").isPresent());
        assertTrue(ApparatusRegistry.get("beaker").isPresent());

        assertEquals(1, ContentPackRuntime.installedGuides().size());
        assertEquals(OFFICIAL_GUIDE, ContentPackRuntime.installedGuides().get(0).guide().id());
        assertEquals(GuideState.AVAILABLE, GuideServer.catalog().state());
        assertEquals(GuideLauncher.State.AVAILABLE, GuideLauncher.state());
    }

    @Test
    void disabledOfficialHidesOfficialContentKeepsCoreShellAndGuideEmpty() throws IOException
    {
        ContentPackRuntime.setControlPlane(disabledOfficial());

        assertFilters(true);
        assertEquals(63, SubstanceManager.all().size(),
                "water + the 62 element-derived records stay active");
        assertTrue(SubstanceManager.get("water").isPresent());
        assertTrue(SubstanceManager.get("element_fe").isPresent());
        assertTrue(SubstanceManager.get("ethanol").isEmpty());
        assertTrue(SubstanceManager.get("sodium_chloride").isEmpty());
        assertEquals(207, ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).size(),
                "ownership stays complete while the active view is filtered");
        assertEquals(60, ElementRegistry.size(), "the 60-element table is not filtered");

        assertEquals(9, ReactionRegistry.all().size(),
                "the 7 platform operations and 2 pseudo reactions stay active");
        assertTrue(ReactionRegistry.get("esterification").isEmpty());
        assertTrue(ReactionRegistry.get("dry_contents").isPresent());

        assertTrue(ApparatusRegistry.all().isEmpty());
        assertTrue(ApparatusRegistry.families().isEmpty());
        assertEquals(107, ApparatusRegistry.registrationCatalog().size(),
                "the registration shell keeps all 107 Forge item/block ids");
        Set<String> families = familyIds();
        assertEquals(71, ApparatusRegistry.registrationCatalog().stream()
                .filter(type -> !families.contains(type.id())).count(),
                "71 legacy variants stay in the registration shell");
        assertEquals("beaker", ApparatusRegistry.getOrFallback("round_flask").id(),
                "old NBT resolves through the shell instead of throwing");
        assertEquals("beaker",
                ApparatusRegistry.resolve("round_flask", "multi_neck_flask").id());

        ContentAvailability.Status ethanol =
                ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "ethanol");
        assertEquals(ContentOwnership.Provider.OFFICIAL, ethanol.provider());
        assertFalse(ethanol.present());
        assertFalse(ethanol.enabled());
        assertFalse(ethanol.available());
        ContentAvailability.Status water =
                ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "water");
        assertTrue(water.present());
        assertTrue(water.enabled());
        assertTrue(water.available());

        assertTrue(ContentPackRuntime.installedGuides().isEmpty());
        assertTrue(ContentPackRuntime.guideDeclared(),
                "the loaded official guide pack still marks the environment guide-capable");
        assertEquals(GuideLauncher.State.EMPTY, GuideLauncher.state());
        assertEquals(GuideState.EMPTY, GuideServer.catalog().state());
        assertFalse(ContentPackRuntime.guideDisabledSignal(),
                "the official pack disable is not an explicit guide disable");
    }

    @Test
    void reEnablingTheControlPlaneRestoresContentAndGuide() throws IOException
    {
        ContentPackRuntime.setControlPlane(disabledOfficial());
        assertFilters(true);
        assertTrue(SubstanceManager.get("ethanol").isEmpty());
        assertEquals(GuideLauncher.State.EMPTY, GuideLauncher.state());

        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());

        assertFilters(false);
        assertEquals(270, SubstanceManager.all().size());
        assertEquals(147, ReactionRegistry.all().size());
        assertEquals(107, ApparatusRegistry.all().size());
        assertEquals(107, ApparatusRegistry.registrationCatalog().size());
        assertEquals(36, ApparatusRegistry.families().size());
        assertTrue(SubstanceManager.get("water").isPresent());
        assertTrue(SubstanceManager.get("ethanol").isPresent());
        assertTrue(ReactionRegistry.get("esterification").isPresent());
        assertTrue(ApparatusRegistry.get("beaker").isPresent());
        assertEquals(1, ContentPackRuntime.installedGuides().size());
        assertEquals(GuideLauncher.State.AVAILABLE, GuideLauncher.state());
        assertEquals(GuideState.AVAILABLE, GuideServer.catalog().state());
    }

}
