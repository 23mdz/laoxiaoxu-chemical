package com.chemical.content;

import com.chemical.api.ChemicalApi;
import com.chemical.chemistry.SubstanceLayersRegistry;
import com.chemical.chemistry.SubstanceManager;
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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-0 provider/source ownership: core water/elements, base-JAR official
 * content and external content packs are classified by where they come from.
 * A pack replacing a legacy official id owns that id as external.
 */
class ContentOwnershipTest
{
    @TempDir
    Path temp;

    private static int counter;
    private final List<String> cleanupSubstances = new ArrayList<>();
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
        for (String id : cleanupSubstances) SubstanceManager.remove(id);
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
    void coreOwnershipCoversWaterElementsAndElementSubstances()
    {
        SubstanceLayersRegistry.reload();
        ContentOwnership.clearCachedCatalogForTests();

        assertEquals(ContentOwnership.Provider.CORE,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, "water"));
        assertEquals(ContentOwnership.Provider.CORE,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, "element_fe"));
        assertEquals(ContentOwnership.Provider.CORE,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, "oxygen_dioxygen"),
                "explicit element profile records are core element content");
        assertEquals(ContentOwnership.Provider.CORE,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, "carbon_graphite"));
        assertEquals(ContentOwnership.Provider.CORE,
                ContentOwnership.provider(ContentOwnership.Kind.ELEMENT, "Fe"));
        assertEquals(ContentOwnership.Provider.OFFICIAL,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, "oxygen"),
                "authored O2 is official; only the element table and its records are core");

        Set<String> core = ContentOwnership.coreIds(ContentOwnership.Kind.SUBSTANCE);
        assertEquals(63, core.size(), "water plus the 62 element-derived substance records");
        assertTrue(core.contains("water"));
        assertTrue(core.containsAll(SubstanceLayersRegistry.substances().keySet()));
        assertEquals(60, ContentOwnership.coreIds(ContentOwnership.Kind.ELEMENT).size());
        assertTrue(CoreContent.CORE_IDS.containsAll(core),
                "P3b-1 protects water plus every element-derived substance record");
        assertTrue(CoreContent.CORE_IDS.containsAll(
                        ContentOwnership.coreIds(ContentOwnership.Kind.ELEMENT)),
                "P3b-1 protects the 60 element symbols too");
        assertEquals(1 + 60 + 62, CoreContent.CORE_IDS.size(),
                "water plus 60 elements plus 62 element substances");
    }

    @Test
    void officialOwnershipUsesBundledBaseJarSources()
    {
        assertEquals(ContentOwnership.Provider.OFFICIAL,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, "ethanol"));
        assertEquals(ContentOwnership.Provider.OFFICIAL,
                ContentOwnership.provider(ContentOwnership.Kind.REACTION, "bleach_acid_chlorine"));
        assertEquals(ContentOwnership.Provider.OFFICIAL,
                ContentOwnership.provider(ContentOwnership.Kind.APPARATUS, "beaker"));

        assertEquals(207, ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).size(),
                "208 authored substances minus core water");
        assertEquals(147, ContentOwnership.officialIds(ContentOwnership.Kind.REACTION).size(),
                "the repo ships 147 reactions in 20 files; ADR-001/API-CONTRACT still say 137 - fix the docs, do not delete 10");
        assertEquals(107, ContentOwnership.officialIds(ContentOwnership.Kind.APPARATUS).size(),
                "36 apparatus families plus 71 legacy variant types");
        assertTrue(ContentOwnership.officialIds(ContentOwnership.Kind.ELEMENT).isEmpty());
        assertFalse(ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).contains("water"));
        assertFalse(ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).contains("element_fe"));

        assertEquals(ContentOwnership.Provider.EXTERNAL,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, "p3b_unknown_substance"));
        assertEquals(ContentOwnership.Provider.EXTERNAL,
                ContentOwnership.provider(ContentOwnership.Kind.REACTION, "p3b_unknown_reaction"));
        assertEquals(ContentOwnership.Provider.EXTERNAL,
                ContentOwnership.provider(ContentOwnership.Kind.APPARATUS, "p3b_unknown_apparatus"));
        assertTrue(ContentOwnership.diagnostics().isEmpty(),
                () -> "bundled source scan diagnostics: " + ContentOwnership.diagnostics());
    }

    @Test
    void activeContentPackContributionIsOwnedByExternal() throws IOException
    {
        String id = "p3b_external_substance";
        cleanupSubstances.add(id);
        Path dir = writePack("external_ownership",
                """
                {"schema_version":4,"pack_id":"p3b_external_ownership","version":"1.0.0",
                 "content":{"substances":["substances.json"]}}
                """,
                "substances.json", "[" + substanceJson(id, "R1") + "]");

        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);

        assertTrue(report.success(), report.summary());
        assertEquals(ContentOwnership.Provider.EXTERNAL,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, id));
        assertTrue(ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, id).present());
        assertEquals(208, ChemicalApi.substances().size(),
                "a content pack does not change the 208-entry ownership catalogue");
        assertEquals(207, ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).size());
    }

    @Test
    void replacementPackWithSameLegacyOfficialIdIsOwnedByExternal() throws IOException
    {
        String id = "ethanol";
        Map<String, Boolean> owned = ContentPackTestSupport.ensureSubstances(id);
        try
        {
            assertEquals(ContentOwnership.Provider.OFFICIAL,
                    ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, id));
            assertTrue(ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, id).present());

            // P3b-0 does not migrate the official loader. The current testable
            // replacement path is a manifest deletion followed by a pack that
            // defines the same legacy id.
            ContentPackManifest deletion = ContentPackManifest.parse(
                    JsonParser.parseString("{\"schema_version\":1,\"removed\":[\"ethanol\"]}")
                            .getAsJsonObject());
            ContentPackLoader.apply(deletion);
            assertTrue(SubstanceManager.get(id).isEmpty(), "the deletion manifest removed the official id");

            Path dir = writePack("replacement_ownership",
                    """
                    {"schema_version":4,"pack_id":"p3b_replacement_ownership","version":"1.0.0",
                     "disabled":["ethanol"],
                     "content":{"substances":["substances.json"]}}
                    """,
                    "substances.json", "[" + substanceJson(id, "C2H5OH") + "]");
            ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);

            assertTrue(report.success(), report.summary());
            assertEquals(ContentOwnership.Provider.EXTERNAL,
                    ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, id),
                    "a replacement pack is classified by source, not by its legacy id");
            ContentAvailability.Status status =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, id);
            assertTrue(status.present());
            assertTrue(status.enabled(), "the replacement pack is not disabled");
            assertTrue(status.available());
            assertEquals(208, ChemicalApi.substances().size(),
                    "replacing an official runtime id must not change the 208-entry ownership catalogue");
            assertEquals(207, ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).size());
        }
        finally
        {
            SubstanceManager.remove(id);
            ContentPackTestSupport.release(owned);
        }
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
