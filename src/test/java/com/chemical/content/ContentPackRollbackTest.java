package com.chemical.content;

import com.chemical.api.Substance;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.apparatus.PortType;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.species.impl.SpeciesExtras;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ADR-001 D4/P1b: the content-pack apply transaction must not leave a half
 * application behind. A manifest's deletion list is part of the pack
 * transaction, a failed apply restores every deleted/registered entry, and a
 * version replacement either swaps the contribution or restores the previous
 * version.
 */
class ContentPackRollbackTest
{
    @TempDir
    Path temp;

    private static int counter;
    private Map<String, Boolean> ownedBuiltins;
    private final List<String> cleanupSubstances = new ArrayList<>();
    private final List<String> cleanupReactions = new ArrayList<>();
    private final List<String> cleanupApparatus = new ArrayList<>();

    @BeforeEach
    void before()
    {
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ownedBuiltins = ContentPackTestSupport.ensureSubstances("water", "hydrogen", "oxygen");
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
        ContentPackTestSupport.release(ownedBuiltins);
        ownedBuiltins = null;
    }

    // ------------------------------------------------------------- helpers --

    private static String substanceJson(String id, String name, String formula)
    {
        return "{\"id\":\"" + id + "\",\"name_en\":\"" + name + "\",\"name_zh\":\"" + name
                + "\",\"formula\":\"" + formula + "\",\"state\":\"liquid\",\"color\":\"#112233\","
                + "\"density\":1.0,\"molar_mass\":10.0}";
    }

    private static String templateDoc(String id)
    {
        return "{\"schema\":1,\"templates\":[{\"id\":\"" + id + "\",\"family\":\"HYDROLYSIS\","
                + "\"slots\":[{\"key\":\"feed\",\"role\":\"REACTANT\","
                + "\"capabilities\":[\"SILVER\"],\"stoichiometry\":1}],"
                + "\"products\":[{\"species\":\"water\",\"stoichiometry\":1}]}]}";
    }

    private static String waterReactionJson(String id)
    {
        return "{\"id\":\"" + id + "\",\"name_en\":\"" + id + "\",\"name_zh\":\"" + id
                + "\",\"op\":\"none\",\"inputs\":[{\"id\":\"water\",\"grams\":18.02}],"
                + "\"outputs\":[{\"id\":\"water\",\"grams\":18.02}],"
                + "\"kinetics\":{\"solver\":\"ode\",\"rate_constant_per_s\":0.001}}";
    }

    private Path writePack(String name, String manifest, String... files) throws IOException
    {
        Path dir = Files.createDirectory(temp.resolve("p1b_" + (++counter) + "_" + name));
        write(dir.resolve("content_pack.json"), manifest);
        for (int i = 0; i + 1 < files.length; i += 2) write(dir.resolve(files[i]), files[i + 1]);
        return dir;
    }

    private static void write(Path file, String text) throws IOException
    {
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private void registerSubstance(String id, String formula)
    {
        SubstanceManager.register(SubstanceManager.parseSubstance(
                JsonParser.parseString(substanceJson(id, id, formula)).getAsJsonObject()));
        cleanupSubstances.add(id);
    }

    private void registerReaction(String id)
    {
        Reaction reaction = ReactionRegistry.parse(
                JsonParser.parseString(waterReactionJson(id)).getAsJsonObject());
        ReactionRegistry.register(reaction);
        cleanupReactions.add(id);
    }

    private void registerApparatus(String id)
    {
        ApparatusRegistry.register(new ApparatusType(id, id, id, "beaker", 500, List.of(),
                List.of(), 0xFFFFFFFF, "", 0.0, PortType.GROUND_JOINT, List.of()));
        cleanupApparatus.add(id);
    }

    // ------------------------------------------------------------- tests --

    @Test
    void failedApplyRollsBackManifestDeletionsAndThePacksOwnRegistrations() throws IOException
    {
        Path first = writePack("first", """
                {"schema_version":3,"content":{"sandbox_templates":["templates.json"]}}
                """, "templates.json", templateDoc("p1b_rb_dup_step"));
        assertTrue(ContentPackLoader.loadDirectory(first).success());
        String firstPackId = ContentPackRegistry.packId();
        SpeciesExtras hydrogenExtras = SubstanceManager.extras("hydrogen").orElseThrow();

        Path failing = writePack("second", """
                {"schema_version":4,"pack_id":"p1b_rb_failing","version":"1.0.0",
                 "removed":["hydrogen"],
                 "content":{"substances":["substances.json"],
                            "sandbox_templates":["templates.json"]}}
                """,
                "substances.json", "[" + substanceJson("p1b_rb_new", "New", "R1") + "]",
                "templates.json", templateDoc("p1b_rb_dup_step"));
        cleanupSubstances.add("p1b_rb_new");

        ContentPackLoadReport failed = ContentPackLoader.loadDirectory(failing);

        assertFalse(failed.success(), failed.summary());
        assertTrue(failed.errors().stream()
                        .anyMatch(line -> line.contains("duplicate sandbox template id")),
                failed.errors().toString());
        assertTrue(failed.removedIds().isEmpty(),
                "a rolled-back deletion must not be reported as removed");
        assertTrue(SubstanceManager.get("hydrogen").isPresent(),
                "the manifest deletion is restored after the failed apply");
        assertEquals(hydrogenExtras, SubstanceManager.extras("hydrogen").orElseThrow());
        assertTrue(SubstanceManager.get("p1b_rb_new").isEmpty(),
                "the pack's own substance registration is rolled back");
        assertTrue(ContentPackRuntime.sandboxTemplates().containsKey("p1b_rb_dup_step"));
        assertEquals(firstPackId, ContentPackRegistry.packId(),
                "the previously applied pack stays inspectable");
    }

    @Test
    void failedApplyRestoresDeletedSubstanceReactionAndApparatus() throws IOException
    {
        registerSubstance("p1b_rb_marker", "R2");
        registerReaction("p1b_rb_reaction");
        registerApparatus("p1b_rb_apparatus");
        Path templatePack = writePack("tpl", """
                {"schema_version":3,"content":{"sandbox_templates":["templates.json"]}}
                """, "templates.json", templateDoc("p1b_rb_dup2"));
        assertTrue(ContentPackLoader.loadDirectory(templatePack).success());
        String firstPackId = ContentPackRegistry.packId();

        Path failing = writePack("deleter", """
                {"schema_version":3,
                 "removed":["p1b_rb_marker","p1b_rb_reaction","p1b_rb_apparatus"],
                 "content":{"sandbox_templates":["templates.json"]}}
                """, "templates.json", templateDoc("p1b_rb_dup2"));

        ContentPackLoadReport failed = ContentPackLoader.loadDirectory(failing);

        assertFalse(failed.success(), failed.summary());
        assertTrue(failed.removedIds().isEmpty());
        assertTrue(SubstanceManager.get("p1b_rb_marker").isPresent(),
                "the deleted substance is restored");
        assertTrue(ReactionRegistry.get("p1b_rb_reaction").isPresent(),
                "the deleted reaction is restored");
        assertTrue(ApparatusRegistry.get("p1b_rb_apparatus").isPresent(),
                "the deleted apparatus is restored");
        assertEquals(firstPackId, ContentPackRegistry.packId());
    }

    @Test
    void validationFailureLeavesManifestDeletionsAndGlobalContentUntouched() throws IOException
    {
        registerSubstance("p1b_rb_keep", "R3");
        registerSubstance("p1b_rb_taken", "R4");
        Path dir = writePack("invalid", """
                {"schema_version":2,"removed":["p1b_rb_keep"],
                 "content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_rb_taken", "Taken", "R4") + "]");

        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);

        assertFalse(report.success());
        assertTrue(report.errors().stream().anyMatch(line -> line.contains("already registered")),
                report.errors().toString());
        assertTrue(report.removedIds().isEmpty());
        assertTrue(SubstanceManager.get("p1b_rb_keep").isPresent(),
                "a rejected pack never applies its deletion list");
        assertTrue(SubstanceManager.get("p1b_rb_taken").isPresent());
    }

    @Test
    void replacementVersionSwapsContentAndRemovesThePreviousContribution() throws IOException
    {
        Path dir = writePack("swap", """
                {"schema_version":4,"pack_id":"p1b_swap","version":"1.0.0",
                 "content":{"substances":["substances.json"],
                            "sandbox_templates":["templates.json"]}}
                """,
                "substances.json", "[" + substanceJson("p1b_swap_sub", "Version One", "R5") + "]",
                "templates.json", templateDoc("p1b_swap_step"));
        cleanupSubstances.add("p1b_swap_sub");
        assertTrue(ContentPackLoader.loadDirectory(dir).success());
        assertEquals("Version One", SubstanceManager.get("p1b_swap_sub").orElseThrow().nameEn());
        assertTrue(ContentPackRuntime.sandboxTemplates().containsKey("p1b_swap_step"));

        write(dir.resolve("content_pack.json"), """
                {"schema_version":4,"pack_id":"p1b_swap","version":"2.0.0",
                 "content":{"substances":["substances.json"],
                            "sandbox_templates":["templates.json"]}}
                """);
        write(dir.resolve("substances.json"),
                "[" + substanceJson("p1b_swap_sub", "Version Two", "R5") + "]");
        write(dir.resolve("templates.json"), templateDoc("p1b_swap_step_v2"));

        ContentPackLoadReport second = ContentPackLoader.loadDirectory(dir);

        assertTrue(second.success(), second.summary());
        assertEquals("Version Two", SubstanceManager.get("p1b_swap_sub").orElseThrow().nameEn(),
                "the replacement version's substance wins");
        assertEquals(Set.of("p1b_swap_step_v2"), ContentPackRuntime.sandboxTemplates().keySet(),
                "the previous version's runtime contribution is removed");
        assertEquals("p1b_swap", ContentPackRegistry.packId());
        assertEquals("2.0.0", ContentPackRegistry.version());
    }

    @Test
    void failedReplacementRestoresThePreviousVersion() throws IOException
    {
        Path blocker = writePack("blocker", """
                {"schema_version":3,"content":{"sandbox_templates":["templates.json"]}}
                """, "templates.json", templateDoc("p1b_block_step"));
        assertTrue(ContentPackLoader.loadDirectory(blocker).success());
        assertTrue(ContentPackRuntime.sandboxTemplates().containsKey("p1b_block_step"));

        Path main = writePack("main", """
                {"schema_version":4,"pack_id":"p1b_keepver","version":"1.0.0",
                 "content":{"substances":["substances.json"],
                            "sandbox_templates":["templates.json"]}}
                """,
                "substances.json", "[" + substanceJson("p1b_keepver_sub", "Version One", "R6") + "]",
                "templates.json", templateDoc("p1b_keepver_step"));
        cleanupSubstances.add("p1b_keepver_sub");
        assertTrue(ContentPackLoader.loadDirectory(main).success());
        String registryPackId = ContentPackRegistry.packId();
        assertEquals("1.0.0", ContentPackRegistry.version());

        write(main.resolve("content_pack.json"), """
                {"schema_version":4,"pack_id":"p1b_keepver","version":"2.0.0",
                 "content":{"substances":["substances.json"],
                            "sandbox_templates":["templates.json"]}}
                """);
        write(main.resolve("substances.json"),
                "[" + substanceJson("p1b_keepver_sub", "Version Two", "R6") + "]");
        write(main.resolve("templates.json"), templateDoc("p1b_block_step"));

        ContentPackLoadReport failed = ContentPackLoader.loadDirectory(main);

        assertFalse(failed.success(), failed.summary());
        assertTrue(failed.errors().stream()
                        .anyMatch(line -> line.contains("duplicate sandbox template id 'p1b_block_step'")),
                failed.errors().toString());
        assertEquals("Version One", SubstanceManager.get("p1b_keepver_sub").orElseThrow().nameEn(),
                "the previous substance version is restored");
        assertTrue(ContentPackRuntime.sandboxTemplates().containsKey("p1b_keepver_step"),
                "the previous runtime template is restored");
        assertFalse(ContentPackRuntime.sandboxTemplates().containsKey("p1b_keepver_step_v2"));
        assertEquals(registryPackId, ContentPackRegistry.packId());
        assertEquals("1.0.0", ContentPackRegistry.version());
    }

    @Test
    void samePackIdFromADifferentDirectoryReplacesTheActiveVersion() throws IOException
    {
        Path oldDir = writePack("old", """
                {"schema_version":4,"pack_id":"p1b_shadow","version":"1.0.0",
                 "content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_shadow_sub", "Old", "R7") + "]");
        cleanupSubstances.add("p1b_shadow_sub");
        assertTrue(ContentPackLoader.loadDirectory(oldDir).success());
        assertEquals("Old", SubstanceManager.get("p1b_shadow_sub").orElseThrow().nameEn());

        Path newDir = writePack("new", """
                {"schema_version":4,"pack_id":"p1b_shadow","version":"2.0.0",
                 "content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_shadow_sub", "New", "R7") + "]");

        ContentPackLoadReport replaced = ContentPackLoader.loadDirectory(newDir);

        assertTrue(replaced.success(), replaced.summary());
        assertEquals("New", SubstanceManager.get("p1b_shadow_sub").orElseThrow().nameEn());
        assertEquals("2.0.0", ContentPackRegistry.version());
    }

    @Test
    void plannedCandidateConflictLoadsNeitherAndKeepsExistingContent() throws IOException
    {
        registerSubstance("p1b_plan_marker", "R8");
        Path first = writePack("c1", """
                {"schema_version":4,"pack_id":"p1b_conflict","version":"1.0.0",
                 "removed":["p1b_plan_marker"],
                 "content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_plan_a", "A", "R9") + "]");
        Path second = writePack("c2", """
                {"schema_version":4,"pack_id":"p1b_conflict","version":"1.0.0",
                 "removed":["p1b_plan_marker"],
                 "content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_plan_b", "B", "R10") + "]");
        cleanupSubstances.add("p1b_plan_a");
        cleanupSubstances.add("p1b_plan_b");

        ContentPackLoadReport report = ContentPackLoader.loadPlanned(first, second);

        assertFalse(report.success(), report.summary());
        assertTrue(report.errors().stream().anyMatch(line -> line.contains("conflict")),
                report.errors().toString());
        assertTrue(SubstanceManager.get("p1b_plan_a").isEmpty());
        assertTrue(SubstanceManager.get("p1b_plan_b").isEmpty());
        assertTrue(SubstanceManager.get("p1b_plan_marker").isPresent(),
                "conflicting candidates' manifest deletions are never applied");
    }

    @Test
    void failedShadowedReplacementKeepsTheActiveCandidateContent() throws IOException
    {
        Path blocker = writePack("blocker", """
                {"schema_version":3,"content":{"sandbox_templates":["templates.json"]}}
                """, "templates.json", templateDoc("p1b_plan_block"));
        assertTrue(ContentPackLoader.loadDirectory(blocker).success());

        Path oldDir = writePack("s_old", """
                {"schema_version":4,"pack_id":"p1b_plan_shadow","version":"1.0.0",
                 "content":{"substances":["substances.json"],
                            "sandbox_templates":["templates.json"]}}
                """,
                "substances.json", "[" + substanceJson("p1b_plan_shadow_sub", "Old", "R11") + "]",
                "templates.json", templateDoc("p1b_plan_shadow_step"));
        cleanupSubstances.add("p1b_plan_shadow_sub");
        assertTrue(ContentPackLoader.loadDirectory(oldDir).success());
        assertEquals("1.0.0", ContentPackRegistry.version());

        Path newDir = writePack("s_new", """
                {"schema_version":4,"pack_id":"p1b_plan_shadow","version":"2.0.0",
                 "content":{"substances":["substances.json"],
                            "sandbox_templates":["templates.json"]}}
                """,
                "substances.json", "[" + substanceJson("p1b_plan_shadow_sub", "New", "R11") + "]",
                "templates.json", templateDoc("p1b_plan_block"));

        ContentPackLoadReport report = ContentPackLoader.loadPlanned(oldDir, newDir);

        assertFalse(report.success(), report.summary());
        assertTrue(report.errors().stream()
                        .anyMatch(line -> line.contains("duplicate sandbox template id 'p1b_plan_block'")),
                report.errors().toString());
        assertEquals("Old", SubstanceManager.get("p1b_plan_shadow_sub").orElseThrow().nameEn(),
                "the active (shadowed-to-be) version stays in place after the replacement fails");
        assertTrue(ContentPackRuntime.sandboxTemplates().containsKey("p1b_plan_shadow_step"));
        assertEquals("p1b_plan_shadow", ContentPackRegistry.packId());
        assertEquals("1.0.0", ContentPackRegistry.version());
    }
}
