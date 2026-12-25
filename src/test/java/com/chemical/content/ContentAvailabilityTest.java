package com.chemical.content;

import com.chemical.api.ChemicalApi;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.chemistry.ElementRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-0 read-only availability: present (runtime table), enabled (control
 * plane) and available (both) are separate facts. Defaults report loaded
 * core/official/external content as available; P3b-5a wires
 * {@code disabled_packs: ["chemical_official"]} into the active-view filters,
 * so disabling the official pack makes official content absent from the active
 * view and disabled, while core content and external packs stay enabled.
 */
class ContentAvailabilityTest
{
    @TempDir
    Path temp;

    private static int counter;
    private final List<String> cleanupSubstances = new ArrayList<>();
    private final List<String> cleanupReactions = new ArrayList<>();
    private final List<String> cleanupApparatus = new ArrayList<>();
    private Map<String, Boolean> ownedWater;

    @BeforeEach
    void before()
    {
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        ContentOwnership.clearCachedCatalogForTests();
        ownedWater = ContentPackTestSupport.ensureSubstances("water");
    }

    @AfterEach
    void after()
    {
        for (String id : cleanupApparatus) ApparatusRegistry.remove(id);
        for (String id : cleanupReactions) ReactionRegistry.remove(id);
        for (String id : cleanupSubstances) SubstanceManager.remove(id);
        cleanupApparatus.clear();
        cleanupReactions.clear();
        cleanupSubstances.clear();
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        ContentPackTestSupport.release(ownedWater);
        ownedWater = null;
        ContentOwnership.clearCachedCatalogForTests();
    }

    @Test
    void defaultQueryReportsLoadedCoreOfficialAndExternalContentAvailable() throws IOException
    {
        Map<String, Boolean> owned = ContentPackTestSupport.ensureSubstances(
                "water", "ethanol", "sodium_hypochlorite", "hydrochloric_acid",
                "chlorine", "sodium_chloride");
        try
        {
            ContentAvailability.Status water =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "water");
            assertEquals(ContentOwnership.Provider.CORE, water.provider());
            assertTrue(water.present());
            assertTrue(water.enabled());
            assertTrue(water.available());

            ElementRegistry.LoadReport elements = ElementRegistry.loadBuiltin();
            assertTrue(elements.ok(), () -> "element errors: " + elements.errors());
            ContentAvailability.Status iron =
                    ContentAvailability.status(ContentOwnership.Kind.ELEMENT, "Fe");
            assertEquals(ContentOwnership.Provider.CORE, iron.provider());
            assertTrue(iron.present());
            assertTrue(iron.enabled());
            assertTrue(iron.available());

            ContentAvailability.Status ethanol =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "ethanol");
            assertEquals(ContentOwnership.Provider.OFFICIAL, ethanol.provider());
            assertTrue(ethanol.present());
            assertTrue(ethanol.enabled());
            assertTrue(ethanol.available());

            String reactionId = registerFirstBundledReaction("bleach_acid.json");
            ContentAvailability.Status reaction =
                    ContentAvailability.status(ContentOwnership.Kind.REACTION, reactionId);
            assertEquals(ContentOwnership.Provider.OFFICIAL, reaction.provider());
            assertTrue(reaction.present());
            assertTrue(reaction.enabled());
            assertTrue(reaction.available());

            String apparatusId = registerBundledApparatus("beaker");
            ContentAvailability.Status apparatus =
                    ContentAvailability.status(ContentOwnership.Kind.APPARATUS, apparatusId);
            assertEquals(ContentOwnership.Provider.OFFICIAL, apparatus.provider());
            assertTrue(apparatus.present());
            assertTrue(apparatus.enabled());
            assertTrue(apparatus.available());

            String external = "p3b_availability_external";
            cleanupSubstances.add(external);
            Path dir = writePack("availability_external",
                    """
                    {"schema_version":4,"pack_id":"p3b_availability_external","version":"1.0.0",
                     "content":{"substances":["substances.json"]}}
                    """,
                    "substances.json", "[" + substanceJson(external, "R2") + "]");
            assertTrue(ContentPackLoader.loadDirectory(dir).success());
            ContentAvailability.Status pack =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, external);
            assertEquals(ContentOwnership.Provider.EXTERNAL, pack.provider());
            assertTrue(pack.present());
            assertTrue(pack.enabled());
            assertTrue(pack.available());

            ContentAvailability.Status blank =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, " ");
            assertFalse(blank.present());
            assertFalse(blank.enabled());
            assertFalse(blank.available());
            ContentAvailability.Status unknown =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "p3b_unknown_id");
            assertFalse(unknown.present());
            assertFalse(unknown.available());
        }
        finally
        {
            ContentPackTestSupport.release(owned);
        }
    }

    @Test
    void disabledOfficialPackHidesOfficialActiveViewButKeepsRawTableAndCore() throws IOException
    {
        Map<String, Boolean> owned = ContentPackTestSupport.ensureSubstances("ethanol", "water");
        try
        {
            ContentPackRuntime.setControlPlane(ContentControlPlane.of(
                    List.of(PackIdentity.BASE_OFFICIAL_ID), List.of(), true));
            assertTrue(ContentPackRuntime.controlPlane().isPackDisabled(PackIdentity.BASE_OFFICIAL_ID));
            assertFalse(SubstanceManager.get("ethanol").isPresent(),
                    "P3b-5a: the active view hides official substances");
            assertTrue(SubstanceManager.isRegistered("ethanol"),
                    "the raw table keeps the official definition for re-enabling");

            ContentAvailability.Status ethanol =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "ethanol");
            assertEquals(ContentOwnership.Provider.OFFICIAL, ethanol.provider());
            assertFalse(ethanol.present(), "the active view hides official content");
            assertFalse(ethanol.enabled(), "the control plane reports official content disabled");
            assertFalse(ethanol.available());

            ContentAvailability.Status water =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "water");
            assertEquals(ContentOwnership.Provider.CORE, water.provider());
            assertTrue(water.present());
            assertTrue(water.enabled(), "core content is never disabled by disabled_packs");
            assertTrue(water.available());

            assertTrue(ElementRegistry.loadBuiltin().ok());
            ContentAvailability.Status iron =
                    ContentAvailability.status(ContentOwnership.Kind.ELEMENT, "Fe");
            assertEquals(ContentOwnership.Provider.CORE, iron.provider());
            assertTrue(iron.enabled());
            assertTrue(iron.available());

            String external = "p3b_external_while_official_disabled";
            cleanupSubstances.add(external);
            Path dir = writePack("external_while_official_disabled",
                    """
                    {"schema_version":4,"pack_id":"p3b_external_while_official_disabled",
                     "version":"1.0.0","content":{"substances":["substances.json"]}}
                    """,
                    "substances.json", "[" + substanceJson(external, "R3") + "]");
            assertTrue(ContentPackLoader.loadDirectory(dir).success());
            ContentAvailability.Status pack =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, external);
            assertEquals(ContentOwnership.Provider.EXTERNAL, pack.provider());
            assertTrue(pack.present());
            assertTrue(pack.enabled(), "an external pack is not disabled by chemical_official");
            assertTrue(pack.available());

            assertEquals(208, ChemicalApi.BUILTIN_SUBSTANCE_COUNT);
            assertEquals(208, ChemicalApi.substances().size(),
                    "disabling the official pack must not shrink the 208-entry ownership catalogue");
            assertEquals(1 + 60 + 62, CoreContent.CORE_IDS.size(),
                    "P3b-1 protects water, the 60 elements and the 62 element substances");
            assertTrue(CoreContent.CORE_IDS.contains("water"));
            assertTrue(CoreContent.CORE_IDS.contains("element_fe"));
        }
        finally
        {
            ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
            ContentPackTestSupport.release(owned);
        }
    }

    @Test
    void externalPackControlPlaneDisableIsReportedWhileGameplayRemainsLoaded() throws IOException
    {
        String id = "p3b_external_control_plane";
        cleanupSubstances.add(id);
        Path dir = writePack("external_control_plane",
                """
                {"schema_version":4,"pack_id":"p3b_external_control_plane","version":"1.0.0",
                 "content":{"substances":["substances.json"]}}
                """,
                "substances.json", "[" + substanceJson(id, "R4") + "]");
        assertTrue(ContentPackLoader.loadDirectory(dir).success());
        ContentAvailability.Status before =
                ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, id);
        assertEquals(ContentOwnership.Provider.EXTERNAL, before.provider());
        assertTrue(before.available());

        ContentPackRuntime.setControlPlane(ContentControlPlane.of(
                List.of("p3b_external_control_plane"), List.of(), true));

        assertTrue(SubstanceManager.get(id).isPresent(),
                "changing the control plane without a reload does not unload gameplay");
        ContentAvailability.Status after =
                ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, id);
        assertEquals(ContentOwnership.Provider.EXTERNAL, after.provider());
        assertTrue(after.present());
        assertFalse(after.enabled());
        assertFalse(after.available());
    }

    @Test
    void internalReactionFilterKeepsOwnershipStableAndDoesNotRecurseWithActivePackTracking()
            throws IOException
    {
        Map<String, Boolean> owned = ContentPackTestSupport.ensureSubstances(
                "water", "ethanol", "sodium_hypochlorite", "hydrochloric_acid",
                "chlorine", "sodium_chloride");
        ReactionActiveFilter.setOfficialFilterEnabledForTests(true);
        try
        {
            String officialId = registerFirstBundledReaction("bleach_acid.json");
            ContentAvailability.Status hidden =
                    ContentAvailability.status(ContentOwnership.Kind.REACTION, officialId);
            assertEquals(ContentOwnership.Provider.OFFICIAL, hidden.provider(),
                    "ownership is resolved from the raw table, not the filtered active view");
            assertFalse(hidden.present(), "the internal filter hides the active reaction");
            assertTrue(hidden.enabled(), "the user control plane is unchanged");
            assertFalse(hidden.available());

            String externalId = "p3b_filter_external_reaction";
            cleanupReactions.add(externalId);
            Path dir = writePack("internal_filter_external_reaction",
                    """
                    {"schema_version":4,"pack_id":"p3b_filter_external_reaction","version":"1.0.0",
                     "content":{"reactions":["reactions.json"]}}
                    """,
                    "reactions.json", "{\"reactions\":[{\"id\":\"" + externalId
                            + "\",\"name_en\":\"External\",\"name_zh\":\"External\",\"op\":\"none\","
                            + "\"kinetics\":{\"solver\":\"ode\",\"rate_constant_per_s\":0.01}}]}");
            assertTrue(ContentPackLoader.loadDirectory(dir).success(),
                    "reaction-only content pack must apply");
            ContentAvailability.Status external =
                    ContentAvailability.status(ContentOwnership.Kind.REACTION, externalId);
            assertEquals(ContentOwnership.Provider.EXTERNAL, external.provider());
            assertTrue(external.present(), "an external pack reaction stays active under the filter");
            assertTrue(external.available());
            assertEquals(ContentOwnership.Provider.EXTERNAL,
                    ContentOwnership.provider(ContentOwnership.Kind.REACTION, externalId));
        }
        finally
        {
            ReactionActiveFilter.setOfficialFilterEnabledForTests(false);
            ContentPackTestSupport.release(owned);
        }
    }

    @Test
    void internalSubstanceFilterKeepsOwnershipStableAndHidesOfficialActiveView() throws IOException
    {
        Map<String, Boolean> owned = ContentPackTestSupport.ensureSubstances(
                "water", "ethanol", "sodium_chloride");
        SubstanceActiveFilter.setOfficialFilterEnabledForTests(true);
        try
        {
            assertTrue(SubstanceManager.snapshot().byId().containsKey("ethanol"),
                    "the raw table keeps the official definition");
            ContentAvailability.Status hidden =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "ethanol");
            assertEquals(ContentOwnership.Provider.OFFICIAL, hidden.provider(),
                    "ownership is resolved from the raw table, not the filtered active view");
            assertFalse(hidden.present(), "the internal filter hides the active substance");
            assertTrue(hidden.enabled(), "the user control plane is unchanged");
            assertFalse(hidden.available());
            assertEquals(ContentOwnership.Provider.OFFICIAL,
                    ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, "sodium_chloride"));
            assertFalse(ContentAvailability.present(
                    ContentOwnership.Kind.SUBSTANCE, "sodium_chloride"));

            ContentAvailability.Status water =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "water");
            assertEquals(ContentOwnership.Provider.CORE, water.provider());
            assertTrue(water.present());
            assertTrue(water.available());
            assertEquals(208, ChemicalApi.substances().size(),
                    "the 208-entry ownership catalogue is unchanged");
            assertEquals(207, ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).size());
            assertTrue(ContentOwnership.providers(ContentOwnership.Kind.SUBSTANCE).keySet()
                    .containsAll(ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE)),
                    "ownership still lists all 207 official substances after the active filter");

            String externalId = "p3b_filter_external_substance";
            cleanupSubstances.add(externalId);
            Path dir = writePack("internal_filter_external_substance",
                    """
                    {"schema_version":4,"pack_id":"p3b_filter_external_substance","version":"1.0.0",
                     "content":{"substances":["substances.json"]}}
                    """,
                    "substances.json", "[{\"id\":\"" + externalId
                            + "\",\"name_en\":\"External\",\"name_zh\":\"External\","
                            + "\"formula\":\"Xx2\",\"state\":\"solid\",\"color\":\"#112233\","
                            + "\"density\":1.0,\"molar_mass\":10.0}]");
            assertTrue(ContentPackLoader.loadDirectory(dir).success(),
                    "substance-only content pack must apply");
            ContentAvailability.Status external =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, externalId);
            assertEquals(ContentOwnership.Provider.EXTERNAL, external.provider());
            assertTrue(external.present(), "external pack substances stay active under the filter");
            assertTrue(external.available());
        }
        finally
        {
            SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
            ContentPackTestSupport.release(owned);
        }
    }

    private String registerFirstBundledReaction(String fileName) throws IOException
    {
        Path file = ContentPackTestSupport.DATA_CHEMICAL.resolve("reactions").resolve(fileName);
        JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                .getAsJsonObject();
        JsonObject first = root.getAsJsonArray("reactions").get(0).getAsJsonObject();
        String id = first.get("id").getAsString();
        Reaction reaction = ReactionRegistry.parse(first);
        assertNotNull(reaction, "bundled reaction " + id + " must parse");
        ReactionRegistry.register(reaction);
        cleanupReactions.add(id);
        return id;
    }

    private String registerBundledApparatus(String id) throws IOException
    {
        Path file = ContentPackTestSupport.DATA_CHEMICAL.getParent().getParent()
                .resolve("assets").resolve("chemical").resolve("apparatus").resolve("builtin.json");
        JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
        JsonArray entries = root.isJsonArray() ? root.getAsJsonArray()
                : root.getAsJsonObject().getAsJsonArray("apparatus");
        for (JsonElement element : entries)
        {
            JsonObject object = element.getAsJsonObject();
            if (!id.equals(object.get("id").getAsString())) continue;
            ApparatusType type = ApparatusRegistry.parseApparatus(object);
            ApparatusRegistry.register(type);
            cleanupApparatus.add(id);
            return id;
        }
        throw new IllegalStateException("bundled apparatus '" + id + "' not found in " + file);
    }

    private Path writePack(String name, String manifest, String... files) throws IOException
    {
        Path dir = Files.createDirectory(temp.resolve("p3b_" + (++counter) + "_" + name));
        write(dir.resolve("content_pack.json"), manifest);
        for (int i = 0; i + 1 < files.length; i += 2) write(dir.resolve(files[i]), files[i + 1]);
        return dir;
    }

    private static void write(Path file, String text) throws IOException
    {
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private static String substanceJson(String id, String formula)
    {
        return "{\"id\":\"" + id + "\",\"name_en\":\"" + id + "\",\"name_zh\":\"" + id
                + "\",\"formula\":\"" + formula + "\",\"state\":\"liquid\",\"color\":\"#112233\","
                + "\"density\":1.0,\"molar_mass\":10.0}";
    }
}
