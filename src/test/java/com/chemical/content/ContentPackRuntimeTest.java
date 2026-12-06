package com.chemical.content;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.ionic.IonicRegistry;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.core.reaction.sandbox.ReactionTemplate;
import com.chemical.core.reaction.sandbox.TemplateFamily;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.reaction.sandbox.VesselSandboxRunner;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.4-2: runtime wiring of the schema 3 kinds.
 *
 * <p>A successfully applied v3 pack must reach the consumers, not just the
 * inspectable {@link ContentPackRegistry}: the sandbox templates are overlaid
 * by id on the bundled set enumerated by {@link VesselSandboxRunner}, the
 * electrolytes are published into {@link IonicRegistry}, and the chains are
 * queryable (target + ordered steps) for a command/diagnostic. A second pack
 * that redeclares an id is rejected atomically; re-loading the same pack (the
 * hot-reload path) replaces its contribution instead of duplicating it, and a
 * v1 pack without schema 3 content leaves the runtime untouched.</p>
 */
class ContentPackRuntimeTest
{
    private static final String WATER = "water";
    private static final String HYDROGEN_ION = "hydrogen_ion";
    private static final String HYDROXIDE = "hydroxide";
    private static final String BUNDLED_TEMPLATE = "p4_strong_acid_base_water";
    private static final String STEP_A = "p4_runtime_step_a";
    private static final String STEP_B = "p4_runtime_step_b";
    private static final String CHAIN = "p4_runtime_chain";
    private static final String RUNTIME_ION = "p4_runtime_hydron";
    private static final String DUP_TEMPLATE = "p4_dup_step_a";
    private static final String DUP_CHAIN_STEP = "p4_dup_chain_step";
    private static final String DUP_CHAIN = "p4_dup_chain";
    private static final String DUP_ION = "p4_dup_ion";

    private static Map<String, Boolean> ownedBuiltins;
    private static final Set<String> OWNED_FIXTURES = new LinkedHashSet<>();
    private static int counter;

    @TempDir
    Path temp;

    @BeforeAll
    static void prepare()
    {
        ownedBuiltins = ContentPackTestSupport.ensureSubstances(WATER, "hydrogen", "oxygen");
        for (String id : List.of(HYDROGEN_ION, HYDROXIDE))
        {
            if (SubstanceManager.get(id).isPresent()) continue;
            registerFixture(id);
            OWNED_FIXTURES.add(id);
        }
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
    }

    @AfterAll
    static void finish()
    {
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        for (String id : OWNED_FIXTURES) SubstanceManager.remove(id);
        ContentPackTestSupport.release(ownedBuiltins);
    }

    @AfterEach
    void cleanup()
    {
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
    }

    // -------------------------------------------------------------- helpers --

    private static void registerFixture(String id)
    {
        boolean hydrogen = HYDROGEN_ION.equals(id);
        double molarMass = hydrogen ? 1.01 : 17.01;
        String formula = hydrogen ? "H" : "OH";
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.LIQUID,
                0xFFFFFFFF, 1.0, molarMass, -100.0, 200.0, Set.of()));
    }

    private Path writePack(String manifest, Map<String, String> files) throws IOException
    {
        Path dir = Files.createDirectory(temp.resolve("pack" + (++counter)));
        Files.writeString(dir.resolve("content_pack.json"), manifest, StandardCharsets.UTF_8);
        for (Map.Entry<String, String> entry : files.entrySet())
            Files.writeString(dir.resolve(entry.getKey()), entry.getValue(), StandardCharsets.UTF_8);
        return dir;
    }

    private static String manifest(int schemaVersion, Map<String, List<String>> content)
    {
        StringBuilder json = new StringBuilder("{\"schema_version\":").append(schemaVersion);
        if (!content.isEmpty())
        {
            json.append(",\"content\":{");
            boolean first = true;
            for (Map.Entry<String, List<String>> entry : content.entrySet())
            {
                if (!first) json.append(',');
                first = false;
                json.append('"').append(entry.getKey()).append("\":[");
                for (int i = 0; i < entry.getValue().size(); i++)
                {
                    if (i > 0) json.append(',');
                    json.append('"').append(entry.getValue().get(i)).append('"');
                }
                json.append(']');
            }
            json.append('}');
        }
        return json.append('}').toString();
    }

    private static String ion(String id)
    {
        return "{\"schema\":1,\"ions\":[{\"id\":\"" + id + "\",\"formula\":\"H\","
                + "\"display_formula\":\"H+\",\"charge\":1,\"kind\":\"CATION\","
                + "\"aqueous\":true,\"elements\":{\"H\":1},\"source\":\"test\","
                + "\"valid_temperature_k\":[273.15,373.15],\"note\":\"test ion\"}]}";
    }

    private static String template(String id, String family, String key, String capability)
    {
        return "{\"id\":\"" + id + "\",\"family\":\"" + family + "\","
                + "\"slots\":[{\"key\":\"" + key + "\",\"role\":\"REACTANT\","
                + "\"capabilities\":[\"" + capability + "\"],\"stoichiometry\":1}],"
                + "\"products\":[{\"species\":\"water\",\"stoichiometry\":1}]}";
    }

    private static String templates(String... entries)
    {
        return "{\"schema\":1,\"templates\":[" + String.join(",", entries) + "]}";
    }

    private static String chain(String id, String... steps)
    {
        StringBuilder json = new StringBuilder("{\"id\":\"").append(id)
                .append("\",\"name_en\":\"Chain\",\"target\":\"water\",")
                .append("\"raw_materials\":[\"water\"],\"steps\":[");
        for (int i = 0; i < steps.length; i++)
        {
            if (i > 0) json.append(',');
            json.append('"').append(steps[i]).append('"');
        }
        return json.append("]}").toString();
    }

    private static String chains(String... entries)
    {
        return "{\"schema\":1,\"chains\":[" + String.join(",", entries) + "]}";
    }

    private static Map<String, List<String>> content(String... kindAndPaths)
    {
        Map<String, List<String>> content = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kindAndPaths.length; i += 2)
            content.put(kindAndPaths[i], List.of(kindAndPaths[i + 1]));
        return content;
    }

    private static List<String> templateIds()
    {
        return VesselSandboxRunner.templates().stream().map(ReactionTemplate::id).toList();
    }

    // ------------------------------------------------------------- runtime --

    @Test
    void appliedPackTemplatesAreEnumeratedByTheRunner() throws IOException
    {
        // warm the bundled view and prove the template is not a pack one yet
        assertEquals(TemplateFamily.ACID_BASE,
                VesselSandboxRunner.findTemplate(BUNDLED_TEMPLATE).orElseThrow().family());
        assertFalse(templateIds().contains(STEP_A));
        long bundledCount = VesselSandboxRunner.templates().size();

        Path dir = writePack(manifest(3, content(
                        ContentPackManifest.SANDBOX_TEMPLATES, "templates.json",
                        ContentPackManifest.CHAINS, "chains.json")),
                Map.of("templates.json", templates(
                                template(BUNDLED_TEMPLATE, "HYDROLYSIS", "feed", "SILVER"),
                                template(STEP_A, "ACID_BASE", "acid", "STRONG_ACID"),
                                template(STEP_B, "ACID_BASE", "base", "STRONG_BASE")),
                        "chains.json", chains(chain(CHAIN, STEP_A, STEP_B))));
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertTrue(report.success(), report.summary());

        // pack template with a bundled id replaces it in place, new ids append
        List<String> ids = templateIds();
        assertEquals(bundledCount + 2, ids.size());
        assertTrue(VesselSandboxRunner.findTemplate(STEP_A).isPresent());
        assertTrue(ids.contains(STEP_B));
        assertEquals(1, ids.stream().filter(BUNDLED_TEMPLATE::equals).count());
        assertEquals(TemplateFamily.HYDROLYSIS,
                VesselSandboxRunner.findTemplate(BUNDLED_TEMPLATE).orElseThrow().family());
        assertEquals(Set.of(BUNDLED_TEMPLATE, STEP_A, STEP_B),
                ContentPackRuntime.sandboxTemplates().keySet());
    }

    @Test
    void appliedPackElectrolytesEnterTheIonicRegistry() throws IOException
    {
        Path dir = writePack(manifest(3, content(ContentPackManifest.ELECTROLYTES, "ions.json")),
                Map.of("ions.json", ion(RUNTIME_ION)));
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertTrue(report.success(), report.summary());

        assertTrue(IonicRegistry.catalog().find(new SpeciesId(RUNTIME_ION)).isPresent());
        assertTrue(IonicRegistry.baseCatalog().find(new SpeciesId(RUNTIME_ION)).isEmpty(),
                "the pack ion must stay out of the bundled catalog");
        assertTrue(IonicRegistry.published().containsKey(new SpeciesId(RUNTIME_ION)));
        assertTrue(ContentPackRuntime.electrolytes().containsKey(RUNTIME_ION));
    }

    @Test
    void appliedChainsExposeTheirOrderedSteps() throws IOException
    {
        Path dir = writePack(manifest(3, content(
                        ContentPackManifest.SANDBOX_TEMPLATES, "templates.json",
                        ContentPackManifest.CHAINS, "chains.json")),
                Map.of("templates.json", templates(
                                template(STEP_A, "ACID_BASE", "acid", "STRONG_ACID"),
                                template(STEP_B, "ACID_BASE", "base", "STRONG_BASE")),
                        "chains.json", chains(chain(CHAIN, STEP_A, STEP_B))));
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertTrue(report.success(), report.summary());

        assertEquals(List.of(STEP_A, STEP_B),
                ContentPackRuntime.chainSteps(CHAIN).orElseThrow());
        assertEquals("water", ContentPackRuntime.findChain(CHAIN).orElseThrow().target());
        assertEquals(List.of(STEP_A, STEP_B),
                ContentPackRuntime.findChain(CHAIN).orElseThrow().steps());
        List<String> described = ContentPackRuntime.describeChains();
        assertEquals(1, described.size());
        assertTrue(described.get(0).contains("chain " + CHAIN), described.get(0));
        assertTrue(described.get(0).contains("steps=[" + STEP_A + ", " + STEP_B + "]"),
                described.get(0));
        assertEquals(List.of(STEP_A, STEP_B),
                ContentPackRegistry.chains().get(CHAIN).steps());
    }

    @Test
    void overriddenPackTemplateChangesWhatTheRunnerExecutes() throws IOException
    {
        SimpleChemicalContainer container = freshVessel();
        VesselSandboxRunner.Result bundled = VesselSandboxRunner.run(container, 1);
        assertTrue(bundled.extentTotal() > 0.0, "bundled template must react: diagnostics="
                + bundled.diagnostics());

        // slot requires SILVER, which is absent: the overlaid template cannot
        // match, so a warm runtime that kept the bundled copy would still react
        Path dir = writePack(manifest(3, content(
                        ContentPackManifest.SANDBOX_TEMPLATES, "templates.json")),
                Map.of("templates.json", templates(
                        template(BUNDLED_TEMPLATE, "HYDROLYSIS", "feed", "SILVER"))));
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertTrue(report.success(), report.summary());

        SimpleChemicalContainer overridden = freshVessel();
        VesselSandboxRunner.Result afterOverride = VesselSandboxRunner.run(overridden, 1);
        assertEquals(0.0, afterOverride.extentTotal(), "override must be used by the runner");
        assertTrue(afterOverride.diagnostics().stream()
                        .anyMatch(line -> line.contains("no sandbox reaction matched")),
                afterOverride.diagnostics().toString());

        ContentPackRuntime.reset();
        VesselSandboxRunner.Result restored = VesselSandboxRunner.run(freshVessel(), 1);
        assertTrue(restored.extentTotal() > 0.0,
                "the bundled template must come back: diagnostics=" + restored.diagnostics());
    }

    @Test
    void v1PackWithoutSchemaThreeContentLeavesTheRuntimeUntouched() throws IOException
    {
        Path bundledOnly = writePack("{\"schema_version\":1}", Map.of());
        long ionGeneration = IonicRegistry.generation();
        Set<String> bundledIds = new LinkedHashSet<>(templateIds());

        ContentPackLoadReport report = ContentPackLoader.loadDirectory(bundledOnly);
        assertTrue(report.success(), report.summary());
        assertTrue(ContentPackRuntime.chains().isEmpty());
        assertTrue(ContentPackRuntime.sandboxTemplates().isEmpty());
        assertEquals(bundledIds, new LinkedHashSet<>(templateIds()));
        assertEquals(ionGeneration, IonicRegistry.generation(),
                "a pack without electrolytes must not touch the ionic catalog");
    }

    // ------------------------------------------------------------ duplicate --

    @Test
    void duplicateIdsAcrossPacksAreRejectedAtomically() throws IOException
    {
        Path first = writePack(manifest(3, content(
                        ContentPackManifest.SANDBOX_TEMPLATES, "templates.json",
                        ContentPackManifest.CHAINS, "chains.json",
                        ContentPackManifest.ELECTROLYTES, "ions.json")),
                Map.of("templates.json", templates(
                                template(DUP_TEMPLATE, "ACID_BASE", "acid", "STRONG_ACID"),
                                template(DUP_CHAIN_STEP, "ACID_BASE", "base", "STRONG_BASE")),
                        "chains.json", chains(chain(DUP_CHAIN, DUP_TEMPLATE, DUP_CHAIN_STEP)),
                        "ions.json", ion(DUP_ION)));
        assertTrue(ContentPackLoader.loadDirectory(first).success());
        String firstPackId = ContentPackRegistry.packId();

        // 1) duplicate sandbox template id
        Path duplicateTemplate = writePack(manifest(3, content(
                        ContentPackManifest.SANDBOX_TEMPLATES, "templates.json")),
                Map.of("templates.json", templates(
                        template(DUP_TEMPLATE, "ACID_BASE", "acid", "STRONG_ACID"))));
        assertDuplicateRejected(duplicateTemplate, firstPackId,
                "duplicate sandbox template id '" + DUP_TEMPLATE + "'");

        // 2) duplicate chain id
        Path duplicateChain = writePack(manifest(3, content(
                        ContentPackManifest.SANDBOX_TEMPLATES, "templates.json",
                        ContentPackManifest.CHAINS, "chains.json")),
                Map.of("templates.json", templates(
                                template("p4_dup_chain_only", "ACID_BASE", "acid", "STRONG_ACID")),
                        "chains.json", chains(chain(DUP_CHAIN, "p4_dup_chain_only"))));
        assertDuplicateRejected(duplicateChain, firstPackId,
                "duplicate chain id '" + DUP_CHAIN + "'");

        // 3) duplicate electrolyte id
        Path duplicateIon = writePack(manifest(3, content(
                        ContentPackManifest.ELECTROLYTES, "ions.json")),
                Map.of("ions.json", ion(DUP_ION)));
        assertDuplicateRejected(duplicateIon, firstPackId,
                "duplicate electrolyte id '" + DUP_ION + "'");

        // the first pack is still the effective runtime state
        assertEquals(Set.of(DUP_TEMPLATE, DUP_CHAIN_STEP),
                ContentPackRuntime.sandboxTemplates().keySet());
        assertEquals(List.of(DUP_TEMPLATE, DUP_CHAIN_STEP),
                ContentPackRuntime.chainSteps(DUP_CHAIN).orElseThrow());
        assertTrue(IonicRegistry.catalog().find(new SpeciesId(DUP_ION)).isPresent());
        assertTrue(IonicRegistry.baseCatalog().find(new SpeciesId(DUP_ION)).isEmpty());
    }

    private void assertDuplicateRejected(Path directory, String firstPackId, String expectedError)
    {
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(directory);
        assertFalse(report.success(), report.summary());
        assertTrue(report.errors().stream().anyMatch(line -> line.contains(expectedError)),
                report.errors().toString());
        assertEquals(firstPackId, ContentPackRegistry.packId(),
                "a rejected pack must not replace the inspectable snapshot");
    }

    // -------------------------------------------------------------- reload --

    @Test
    void reloadingTheSamePackReplacesItsContribution() throws IOException
    {
        Path dir = writePack(manifest(3, content(
                        ContentPackManifest.SANDBOX_TEMPLATES, "templates.json",
                        ContentPackManifest.CHAINS, "chains.json",
                        ContentPackManifest.ELECTROLYTES, "ions.json")),
                Map.of("templates.json", templates(
                                template(STEP_A, "ACID_BASE", "acid", "STRONG_ACID")),
                        "chains.json", chains(chain(CHAIN, STEP_A)),
                        "ions.json", ion(RUNTIME_ION)));
        assertTrue(ContentPackLoader.loadDirectory(dir).success());
        long generation = ContentPackRuntime.generation();
        int published = IonicRegistry.published().size();
        assertEquals(1, ContentPackRuntime.sandboxTemplates().size());

        // same directory loaded again (the hot-reload path): no duplicate error
        ContentPackLoadReport second = ContentPackLoader.loadDirectory(dir);
        assertTrue(second.success(), second.summary());
        assertEquals(1, ContentPackRuntime.sandboxTemplates().size());
        assertEquals(List.of(STEP_A), ContentPackRuntime.chainSteps(CHAIN).orElseThrow());
        assertEquals(published, IonicRegistry.published().size());
        assertTrue(ContentPackRuntime.generation() > generation);

        // modified content in the same directory replaces, not appends
        Files.writeString(dir.resolve("templates.json"),
                templates(template(STEP_A, "GAS_EVOLUTION", "acid", "STRONG_ACID")),
                StandardCharsets.UTF_8);
        ContentPackLoadReport third = ContentPackLoader.loadDirectory(dir);
        assertTrue(third.success(), third.summary());
        assertEquals(1, ContentPackRuntime.sandboxTemplates().size());
        assertEquals(TemplateFamily.GAS_EVOLUTION,
                ContentPackRuntime.sandboxTemplates().get(STEP_A).family());
        assertEquals(TemplateFamily.GAS_EVOLUTION,
                VesselSandboxRunner.findTemplate(STEP_A).orElseThrow().family());
    }

    // ------------------------------------------------------------- utility --

    private static SimpleChemicalContainer freshVessel()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(500);
        assertEquals(0.0, container.insert(HYDROGEN_ION, 0.1008), 1e-12);
        assertEquals(0.0, container.insert(HYDROXIDE, 1.7007), 1e-12);
        return container;
    }
}
