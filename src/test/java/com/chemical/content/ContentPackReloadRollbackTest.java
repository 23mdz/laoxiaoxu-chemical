package com.chemical.content;

import com.chemical.chemistry.SubstanceManager;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ADR-001 D4/P1b: a hot reload runs the global data reloader before registering
 * the packs. When an apply fails after that reloader ran, the whole batch must
 * be rolled back so the content that was live before the reload is preserved
 * instead of leaving a reloaded/half-applied mix.
 */
class ContentPackReloadRollbackTest
{
    @TempDir
    Path temp;

    private Map<String, Boolean> ownedBuiltins;
    private final List<String> cleanupSubstances = new ArrayList<>();
    private final List<String> cleanupReactions = new ArrayList<>();

    @BeforeEach
    void before()
    {
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ownedBuiltins = ContentPackTestSupport.ensureSubstances("water", "hydrogen");
    }

    @AfterEach
    void after()
    {
        for (String id : cleanupReactions) ReactionRegistry.remove(id);
        for (String id : cleanupSubstances) SubstanceManager.remove(id);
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

    private Path writePack(String name, String manifest, String... files) throws IOException
    {
        Path dir = temp.resolve(name);
        Files.createDirectories(dir);
        write(dir.resolve("content_pack.json"), manifest);
        for (int i = 0; i + 1 < files.length; i += 2) write(dir.resolve(files[i]), files[i + 1]);
        return dir;
    }

    private static void write(Path file, String text) throws IOException
    {
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private void registerMarker(String id, String formula)
    {
        SubstanceManager.register(SubstanceManager.parseSubstance(
                JsonParser.parseString(substanceJson(id, id, formula)).getAsJsonObject()));
        cleanupSubstances.add(id);
    }

    // ------------------------------------------------------------- tests --

    @Test
    void failedApplyAfterTheReloaderRestoresThePreviousContent() throws IOException
    {
        registerMarker("p1b_reload_marker", "S1");
        cleanupSubstances.add("p1b_reload_builtin");
        cleanupSubstances.add("p1b_reload_shared");
        Path root = Files.createDirectory(temp.resolve("multi"));
        writePack("multi/a", """
                {"schema_version":2,"content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_reload_shared", "Pack A", "S3") + "]");
        writePack("multi/b", """
                {"schema_version":2,"content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_reload_shared", "Pack B", "S3") + "]");
        boolean[] reloaderCalled = {false};
        Runnable reloader = () ->
        {
            reloaderCalled[0] = true;
            // simulate the real data reloader wiping old pack content and
            // registering a fresh builtin entry
            SubstanceManager.remove("p1b_reload_marker");
            SubstanceManager.register(SubstanceManager.parseSubstance(
                    JsonParser.parseString(substanceJson("p1b_reload_builtin", "Builtin", "S2"))
                            .getAsJsonObject()));
        };

        ContentReload.Result result = ContentReload.reload(root, reloader);

        assertTrue(reloaderCalled[0]);
        assertFalse(result.success(), result.errors().toString());
        assertFalse(result.reloadedData(), "a rolled-back reload does not leave reloaded data live");
        assertEquals(0, result.packs());
        assertEquals(0, result.removed());
        assertTrue(result.errors().stream().anyMatch(line -> line.contains("already registered")),
                result.errors().toString());
        assertTrue(result.warnings().stream().anyMatch(line -> line.contains("rolled back")),
                result.warnings().toString());
        assertTrue(SubstanceManager.get("p1b_reload_marker").isPresent(),
                "the content that was live before the reload is restored");
        assertTrue(SubstanceManager.get("p1b_reload_builtin").isEmpty(),
                "the reloader's partial changes are rolled back");
        assertTrue(SubstanceManager.get("p1b_reload_shared").isEmpty(),
                "the partially applied pack content is rolled back");
    }

    @Test
    void reloaderExceptionRestoresThePreviousContent() throws IOException
    {
        registerMarker("p1b_reload_marker", "S4");
        cleanupSubstances.add("p1b_reload_partial");
        cleanupSubstances.add("p1b_reload_ok");
        Path root = Files.createDirectory(temp.resolve("single"));
        writePack("single/ok", """
                {"schema_version":2,"content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_reload_ok", "OK", "S6") + "]");
        Runnable reloader = () ->
        {
            SubstanceManager.remove("p1b_reload_marker");
            SubstanceManager.register(SubstanceManager.parseSubstance(
                    JsonParser.parseString(substanceJson("p1b_reload_partial", "Partial", "S5"))
                            .getAsJsonObject()));
            throw new IllegalStateException("injected reloader failure");
        };

        ContentReload.Result result = ContentReload.reload(root, reloader);

        assertFalse(result.success());
        assertFalse(result.reloadedData());
        assertEquals(0, result.packs());
        assertTrue(result.errors().stream()
                        .anyMatch(line -> line.contains("injected reloader failure")),
                result.errors().toString());
        assertTrue(SubstanceManager.get("p1b_reload_marker").isPresent(),
                "a throwing reloader must not destroy the previous content");
        assertTrue(SubstanceManager.get("p1b_reload_partial").isEmpty(),
                "the reloader's partial registration is rolled back");
        assertTrue(SubstanceManager.get("p1b_reload_ok").isEmpty(),
                "no pack content is applied when the reloader fails");
    }

    @Test
    void successfulReloadKeepsTheReloaderAndPackContent() throws IOException
    {
        registerMarker("p1b_reload_marker", "S7");
        cleanupSubstances.add("p1b_reload_ok");
        Path root = Files.createDirectory(temp.resolve("success"));
        writePack("success/ok", """
                {"schema_version":2,"content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_reload_ok", "OK", "S8") + "]");
        Runnable reloader = () -> SubstanceManager.remove("p1b_reload_marker");

        ContentReload.Result result = ContentReload.reload(root, reloader);

        assertTrue(result.success(), result.errors().toString());
        assertTrue(result.reloadedData());
        assertEquals(1, result.packs());
        assertEquals(1, result.substances());
        assertTrue(SubstanceManager.get("p1b_reload_marker").isEmpty(),
                "a successful reload keeps the reloader's effect");
        assertTrue(SubstanceManager.get("p1b_reload_ok").isPresent());
    }

    @Test
    void failedApplyRestoresADeletionMadeByTheSamePack() throws IOException
    {
        registerMarker("p1b_reload_marker", "S9");
        cleanupSubstances.add("p1b_reload_shared");
        Path root = Files.createDirectory(temp.resolve("deletion"));
        writePack("deletion/a", """
                {"schema_version":2,"content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_reload_shared", "Pack A", "S10") + "]");
        writePack("deletion/b", """
                {"schema_version":2,"removed":["p1b_reload_marker"],
                 "content":{"substances":["substances.json"]}}
                """, "substances.json",
                "[" + substanceJson("p1b_reload_shared", "Pack B", "S10") + "]");
        ContentReload.Result result = ContentReload.reload(root, () -> { });

        assertFalse(result.success(), result.errors().toString());
        assertFalse(result.reloadedData());
        assertEquals(0, result.removed());
        assertTrue(SubstanceManager.get("p1b_reload_marker").isPresent(),
                "the deletion of the failed second pack is rolled back");
        assertTrue(SubstanceManager.get("p1b_reload_shared").isEmpty(),
                "neither pack keeps its substance after the batch rollback");
    }
}
