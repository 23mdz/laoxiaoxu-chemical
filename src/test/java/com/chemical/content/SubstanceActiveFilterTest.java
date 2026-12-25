package com.chemical.content;

import com.chemical.api.ChemicalApi;
import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.AcidityRegistry;
import com.chemical.chemistry.AzeotropeRegistry;
import com.chemical.chemistry.DecompositionRegistry;
import com.chemical.chemistry.ElementRegistry;
import com.chemical.chemistry.ExplosiveGroups;
import com.chemical.chemistry.HazardRegistry;
import com.chemical.chemistry.PassivationRegistry;
import com.chemical.chemistry.SolubilityRegistry;
import com.chemical.chemistry.SolubilityRules;
import com.chemical.chemistry.SubstanceLayersRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.ThermoRegistry;
import com.chemical.chemistry.hazard.HazardAssessment;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-4 internal substance active-filter slice. The test-only switch hides the
 * 207 official non-water substances from the active SubstanceManager view by
 * provider ownership while keeping the raw table, water, the 62 element-derived
 * records, external/replacement content, the 208-entry ownership catalogue and
 * the user control plane intact. Auxiliary official tables keyed by substance
 * id gate their active rows at the same time; switching the switch off restores
 * the 270-substance baseline (208 authored + 62 element-derived).
 */
class SubstanceActiveFilterTest
{
    @TempDir
    Path temp;

    private static int counter;
    private SubstanceManager.Snapshot substancesBefore;

    @BeforeEach
    void loadBundledSubstances()
    {
        SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        ContentOwnership.clearCachedCatalogForTests();
        substancesBefore = SubstanceManager.snapshot();
        SubstanceManager.reload();
        ContentOwnership.clearCachedCatalogForTests();
    }

    @AfterEach
    void restore()
    {
        SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
        SubstanceManager.restore(substancesBefore);
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        ContentOwnership.clearCachedCatalogForTests();
    }

    @Test
    void defaultViewKeeps270SubstancesAnd208Ownership()
    {
        assertFalse(SubstanceActiveFilter.isOfficialFilterEnabledForTests(),
                "the internal filter is off by default");
        assertEquals(270, SubstanceManager.all().size(),
                "208 authored substances + 62 element-derived records");
        assertEquals(270, SubstanceManager.sorted().size());
        assertEquals(208, ChemicalApi.substances().size(),
                "the 208-entry ownership catalogue is unchanged");
        assertEquals(63, ContentOwnership.coreIds(ContentOwnership.Kind.SUBSTANCE).size(),
                "water plus the 62 element-derived records");
        assertEquals(207, ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).size());
        assertEquals(60, ElementRegistry.size());
        assertEquals(62, SubstanceLayersRegistry.size());
        assertEquals(147, ContentOwnership.officialIds(ContentOwnership.Kind.REACTION).size());
        assertEquals(107, ContentOwnership.officialIds(ContentOwnership.Kind.APPARATUS).size());

        for (String id : List.of("water", "element_fe", "oxygen_dioxygen",
                "ethanol", "sodium_chloride", "polyethylene"))
        {
            assertTrue(SubstanceManager.get(id).isPresent(), id);
        }
        ContentAvailability.Status ethanol =
                ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "ethanol");
        assertEquals(ContentOwnership.Provider.OFFICIAL, ethanol.provider());
        assertTrue(ethanol.present());
        assertTrue(ethanol.enabled());
        assertTrue(ethanol.available());
        ContentAvailability.Status water =
                ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "water");
        assertEquals(ContentOwnership.Provider.CORE, water.provider());
        assertTrue(water.available());
    }

    @Test
    void internalFilterHidesOnlyOfficialNonWaterSubstancesAndKeepsOwnershipStable()
    {
        SubstanceActiveFilter.setOfficialFilterEnabledForTests(true);
        assertTrue(SubstanceActiveFilter.isOfficialFilterEnabledForTests());

        Set<String> official = ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE);
        assertEquals(207, official.size(), "ownership still lists all 207 official non-water ids");
        for (String id : official)
        {
            assertTrue(SubstanceManager.get(id).isEmpty(), "hidden active view: " + id);
            assertTrue(SubstanceManager.snapshot().byId().containsKey(id),
                    "the raw table keeps the definition: " + id);
            assertEquals(ContentOwnership.Provider.OFFICIAL,
                    ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, id), id);
            ContentAvailability.Status status =
                    ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, id);
            assertFalse(status.present(), id);
            assertTrue(status.enabled(), "the user control plane is unchanged: " + id);
            assertFalse(status.available(), id);
        }

        assertEquals(63, SubstanceManager.all().size(), "water plus the 62 element-derived records");
        assertEquals(63, SubstanceManager.sorted().size());
        Set<String> active = new LinkedHashSet<>();
        for (Substance substance : SubstanceManager.all())
        {
            active.add(substance.id());
            assertEquals(ContentOwnership.Provider.CORE,
                    ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, substance.id()),
                    "only core ids stay active: " + substance.id());
        }
        assertEquals(new LinkedHashSet<>(ContentOwnership.coreIds(ContentOwnership.Kind.SUBSTANCE)),
                active, "the active view is exactly the 63 core substance ids");
        assertTrue(SubstanceManager.get("water").isPresent());
        assertTrue(SubstanceManager.get("element_fe").isPresent());
        assertTrue(SubstanceManager.get("oxygen_dioxygen").isPresent());
        assertEquals(62, SubstanceManager.all().stream()
                .filter(substance -> substance.hasFlag("element"))
                .count(), "all 62 element-derived records stay active");

        assertTrue(SubstanceManager.byFormula("C2H5OH").isEmpty(),
                "a hidden official definition also leaves the formula index");
        assertTrue(SubstanceManager.byFormula(null).isEmpty(),
                "the formula lookup is null-safe");
        assertEquals("water", SubstanceManager.byFormula("H2O").map(Substance::id).orElse(null));
        assertTrue(SubstanceManager.getOrFallback("ethanol").hasFlag("placeholder"),
                "old containers/items degrade to the P3b-1 placeholder instead of throwing");
        assertEquals("sodium_chloride", SubstanceManager.getOrFallback("sodium_chloride").id());

        assertEquals(208, ChemicalApi.substances().size(),
                "ownership catalogue stays 208 under the internal filter");
        assertEquals(270, ContentOwnership.providers(ContentOwnership.Kind.SUBSTANCE).size(),
                "ownership still resolves every authored and element-derived id");
        assertEquals(207, ContentOwnership.ids(ContentOwnership.Kind.SUBSTANCE,
                ContentOwnership.Provider.OFFICIAL).size());
        assertEquals(60, ElementRegistry.size(), "the 60-element table is not filtered");
        assertTrue(ContentAvailability.available(ContentOwnership.Kind.ELEMENT, "Fe"));

        SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
        assertFalse(SubstanceActiveFilter.isOfficialFilterEnabledForTests());
        assertEquals(270, SubstanceManager.all().size());
        assertTrue(SubstanceManager.get("ethanol").isPresent());
        assertEquals("C2H5OH", SubstanceManager.byFormula("C2H5OH")
                .map(Substance::formula).orElse(null));
        ContentAvailability.Status restored =
                ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "ethanol");
        assertTrue(restored.present());
        assertTrue(restored.available());
    }

    @Test
    void externalSubstanceStaysActiveUnderInternalFilter()
    {
        String id = "p3b4_external_substance";
        Substance external = new Substance(id, "Zz", "External", "External",
                SubstanceState.SOLID, 0xFF112233, 1.0, 10.0, 0.0, 100.0, Set.of());
        SubstanceManager.register(external);
        SubstanceActiveFilter.setOfficialFilterEnabledForTests(true);

        assertTrue(SubstanceManager.get(id).isPresent(),
                "external content is never hidden by the official filter");
        assertEquals(ContentOwnership.Provider.EXTERNAL,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, id));
        ContentAvailability.Status status =
                ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, id);
        assertTrue(status.present());
        assertTrue(status.available());
        assertEquals(64, SubstanceManager.all().size(), "63 core + 1 external");
        assertEquals(id, SubstanceManager.byFormula("Zz").map(Substance::id).orElse(null));
    }

    @Test
    void replacementPackForHiddenOfficialIdIsExternalAndStaysActive() throws IOException
    {
        ContentPackLoader.apply(ContentPackManifest.parse(JsonParser.parseString(
                "{\"schema_version\":1,\"removed\":[\"ethanol\"]}").getAsJsonObject()));
        assertTrue(SubstanceManager.get("ethanol").isEmpty());
        SubstanceActiveFilter.setOfficialFilterEnabledForTests(true);

        Path dir = writePack("substance_replacement",
                """
                {"schema_version":4,"pack_id":"p3b4_replacement","version":"1.0.0",
                 "disabled":["ethanol"],
                 "content":{"substances":["substances.json"]}}
                """,
                "substances.json", "[" + substanceJson("ethanol", "C2H5OH") + "]");
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertTrue(report.success(), report.summary());

        assertTrue(SubstanceManager.get("ethanol").isPresent(),
                "a replacement is external content and stays active");
        assertEquals(ContentOwnership.Provider.EXTERNAL,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, "ethanol"));
        ContentAvailability.Status status =
                ContentAvailability.status(ContentOwnership.Kind.SUBSTANCE, "ethanol");
        assertTrue(status.present());
        assertTrue(status.available());
        assertEquals(208, ChemicalApi.substances().size());
        assertEquals(207, ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).size());
        assertEquals(64, SubstanceManager.all().size(), "63 core + 1 replacement");
    }

    @Test
    void auxiliaryOfficialTablesGateRowsForHiddenOfficialSubstances()
    {
        String hidden = "tribromophenol";
        assertEquals(ContentOwnership.Provider.OFFICIAL,
                ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, hidden));
        AzeotropeRegistry.register(new AzeotropeRegistry.Azeotrope(hidden, 0.5, 80.0));
        SolubilityRegistry.register(new SolubilityRegistry.Solubility(hidden, 10.0, 20.0));
        SolubilityRules.register(new SolubilityRules.Rule(hidden, false, 1.0e-5));
        ThermoRegistry.register(hidden, 2.5);
        AcidityRegistry.register(new AcidityRegistry.Entry(hidden, false, false, 5.0));
        DecompositionRegistry.register(new DecompositionRegistry.Rule(hidden, 100.0, 10.0, 0.0,
                List.of(new DecompositionRegistry.Product("water", 10.0))));
        PassivationRegistry.register(new PassivationRegistry.Rule(hidden, "nitric_acid", 0.6, 25.0));
        ExplosiveGroups.register(new ExplosiveGroups.Group(hidden, 100.0, 1.0,
                "p3b4 fixture", "ESTIMATED"));
        HazardRegistry.loadBuiltin();

        assertTrue(AzeotropeRegistry.get(hidden).isPresent());
        assertTrue(SolubilityRegistry.get(hidden).isPresent());
        assertTrue(SolubilityRules.get(hidden).isPresent());
        assertEquals(2.5, ThermoRegistry.specificHeat(hidden, SubstanceState.GAS), 1.0e-12);
        assertTrue(AcidityRegistry.get(hidden).isPresent());
        assertTrue(DecompositionRegistry.get(hidden).isPresent());
        assertTrue(PassivationRegistry.all().stream()
                .anyMatch(rule -> hidden.equals(rule.metal())));
        assertTrue(ExplosiveGroups.get(hidden).isPresent());
        assertEquals(3, HazardRegistry.rawLevel("ethanol", HazardRegistry.Dimension.FLAMMABLE),
                "the baseline hazard row is present before the filter");
        assertTrue(HazardRegistry.hasFlag("ethanol", "flammable"));
        assertTrue(HazardRegistry.annotatedIds().contains("ethanol"));

        SubstanceActiveFilter.setOfficialFilterEnabledForTests(true);

        assertTrue(AzeotropeRegistry.get(hidden).isEmpty(),
                "azeotrope row for a hidden substance is inactive");
        assertTrue(AzeotropeRegistry.all().stream()
                .noneMatch(azeotrope -> hidden.equals(azeotrope.substance())));
        assertTrue(SolubilityRegistry.get(hidden).isEmpty());
        assertTrue(SolubilityRegistry.all().stream()
                .noneMatch(solubility -> hidden.equals(solubility.substance())));
        assertTrue(SolubilityRules.get(hidden).isEmpty());
        assertFalse(SolubilityRules.isInsoluble(hidden));
        assertTrue(SolubilityRules.all().stream()
                .noneMatch(rule -> hidden.equals(rule.substance())));
        assertEquals(1.0, ThermoRegistry.specificHeat(hidden, SubstanceState.GAS), 1.0e-12,
                "a hidden thermo row falls back to the gas default");
        assertFalse(ThermoRegistry.entries().contains(hidden));
        assertTrue(AcidityRegistry.get(hidden).isEmpty());
        assertTrue(AcidityRegistry.all().stream()
                .noneMatch(entry -> hidden.equals(entry.substance())));
        assertTrue(DecompositionRegistry.get(hidden).isEmpty());
        assertTrue(DecompositionRegistry.all().stream()
                .noneMatch(rule -> hidden.equals(rule.substance())));
        assertTrue(PassivationRegistry.all().stream()
                .noneMatch(rule -> hidden.equals(rule.metal())));
        assertTrue(ExplosiveGroups.get(hidden).isEmpty());
        assertTrue(ExplosiveGroups.all().stream()
                .noneMatch(group -> hidden.equals(group.substance())));
        assertEquals(0.0, ExplosiveGroups.tntKgPerMol(hidden), 0.0);
        assertEquals(0, HazardRegistry.rawLevel("ethanol", HazardRegistry.Dimension.FLAMMABLE));
        assertFalse(HazardRegistry.hasFlag("ethanol", "flammable"));
        assertFalse(HazardRegistry.isAnnotated("ethanol"));
        assertFalse(HazardRegistry.annotatedIds().contains("ethanol"));
        assertTrue(HazardRegistry.source("ethanol").isEmpty());
        assertEquals(0.0, HazardRegistry.confidence("ethanol"), 0.0);
        assertEquals(HazardAssessment.UNKNOWN, HazardRegistry.assessment("ethanol"));

        SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
        assertTrue(AzeotropeRegistry.get(hidden).isPresent());
        assertTrue(SolubilityRegistry.get(hidden).isPresent());
        assertTrue(SolubilityRules.get(hidden).isPresent());
        assertEquals(2.5, ThermoRegistry.specificHeat(hidden, SubstanceState.GAS), 1.0e-12);
        assertTrue(AcidityRegistry.get(hidden).isPresent());
        assertTrue(DecompositionRegistry.get(hidden).isPresent());
        assertTrue(PassivationRegistry.all().stream()
                .anyMatch(rule -> hidden.equals(rule.metal())));
        assertTrue(ExplosiveGroups.get(hidden).isPresent());
        assertEquals(3, HazardRegistry.rawLevel("ethanol", HazardRegistry.Dimension.FLAMMABLE));
        assertTrue(HazardRegistry.hasFlag("ethanol", "flammable"));
    }

    private Path writePack(String name, String manifest, String... files) throws IOException
    {
        Path dir = Files.createDirectory(temp.resolve("p3b4_" + (++counter) + "_" + name));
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
                + "\"density\":1.0,\"molar_mass\":46.07}";
    }
}
