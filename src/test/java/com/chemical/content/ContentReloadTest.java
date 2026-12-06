package com.chemical.content;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.sandbox.FunctionalGroupPattern;
import com.chemical.core.sandbox.ReactionTemplate;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.chemical.reaction.route.RouteBrowser;
import com.chemical.reaction.route.RouteQuery;
import com.chemical.reaction.route.RouteResult;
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
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.9-23: the hot content-pack reload used by {@code /chemical content reload}.
 *
 * <p>The first test injects the shipped P3.9 reference pack into the live
 * registries at runtime and checks that its substance/pattern/template/channel
 * reaction/route become visible. The rejection tests prove that an invalid pack
 * is refused before any registry (or the data reloader) runs, so the previously
 * loaded content survives. No test calls the real {@code ChemicalMod.reloadData}
 * because that needs the FML mod list; the command passes it only in game.</p>
 */
class ContentReloadTest
{
    @TempDir
    Path temp;

    private static final Set<String> P39_SUBSTANCES = Set.of(
            "p39_nitroethane", "p39_diethylamine", "p39_butanoic_acid", "p39_n_n_diethylbutanamide");
    private static final Set<String> P39_REACTIONS = Set.of(
            "p39_nitroethane_hydrogenation", "p39_ethylamine_ethylation");
    private static final String MARKER = "reload_guard_marker";
    private static final String SECOND_PACK_SUBSTANCE = "reload_pack_b";

    private static final List<String> REFERENCE_SUBSTANCES = List.of(
            "water", "hydrogen", "ethylamine", "ethene", "nickel", "iron");
    private static java.util.Map<String, Boolean> ownedBuiltins;

    @BeforeEach
    @AfterEach
    void cleanRegistries()
    {
        for (String id : P39_SUBSTANCES) SubstanceManager.remove(id);
        for (String id : P39_REACTIONS) ReactionRegistry.remove(id);
        SubstanceManager.remove(MARKER);
        SubstanceManager.remove(SECOND_PACK_SUBSTANCE);
        // the plain JUnit JVM does not run the data loader; the test support
        // registers the real builtin entries the pack references (formulas,
        // molar masses, structures) and removes exactly those it owned
        ContentPackTestSupport.release(ownedBuiltins);
        ownedBuiltins = null;
        ContentPackRegistry.reset();
    }

    private static void ensureReferenceSubstances()
    {
        ownedBuiltins = ContentPackTestSupport.ensureSubstances(REFERENCE_SUBSTANCES.toArray(String[]::new));
    }

    private static Path referencePack()
    {
        Path direct = Path.of("src", "test", "resources", "contentpacks", "p39");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/test/resources/contentpacks/p39");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate src/test/resources/contentpacks/p39");
    }

    private static void copyTree(Path source, Path target) throws IOException
    {
        try (Stream<Path> paths = Files.walk(source))
        {
            for (Path path : paths.toList())
            {
                Path relative = source.relativize(path);
                Path destination = target.resolve(relative.toString());
                if (Files.isDirectory(path)) Files.createDirectories(destination);
                else
                {
                    Files.createDirectories(destination.getParent());
                    Files.copy(path, destination);
                }
            }
        }
    }

    private static void checkP39ContentVisible()
    {
        for (String id : P39_SUBSTANCES)
            assertTrue(SubstanceManager.get(id).isPresent(), id + " is visible in the live registry");
        assertTrue(SubstanceManager.extras("p39_diethylamine").orElseThrow().hasStructure(),
                "the injected substance keeps its authored structure");

        Reaction hydrogenation = ReactionRegistry.get("p39_nitroethane_hydrogenation").orElseThrow();
        assertTrue(hydrogenation.hasChannels());
        assertEquals(2, hydrogenation.channels().size(), "both authored channels are registered");
        assertTrue(ReactionRegistry.get("p39_ethylamine_ethylation").isPresent());

        assertEquals(Set.of("p39_secondary_amine", "p39_carboxylic_acid"),
                ContentPackRegistry.patterns().keySet());
        assertEquals(Set.of("p39_amide_condensation"), ContentPackRegistry.templates().keySet());
        assertEquals(Set.of("p39_diethylamine_route"), ContentPackRegistry.routes().keySet());

        // a route query over exactly the injected reaction network still finds the
        // two-step route; this is the same engine the /chemical routes command uses
        RouteBrowser browser = RouteBrowser.of(List.of(
                ReactionRegistry.get("p39_nitroethane_hydrogenation").orElseThrow(),
                ReactionRegistry.get("p39_ethylamine_ethylation").orElseThrow()));
        RouteResult route = browser.routes(RouteQuery.of("p39_diethylamine")
                .withMaxSteps(2)
                .withRawMaterials(Set.of("p39_nitroethane", "hydrogen", "ethene")));
        assertTrue(route.hasRoutes(), route.message());
        assertEquals(2, route.routes().get(0).stepCount());
    }

    @Test
    void validPackIsHotInjectedWithAllContentKinds()
    {
        ensureReferenceSubstances();
        boolean[] reloaderCalled = {false};
        ContentReload.Result result = ContentReload.reload(referencePack(), () -> reloaderCalled[0] = true);

        assertTrue(result.success(), result.errors().toString());
        assertTrue(reloaderCalled[0], "a valid pack reloads the data tables once");
        assertTrue(result.reloadedData());
        assertEquals("p39", result.directory().getFileName().toString());
        assertEquals(1, result.packs());
        assertEquals(4, result.substances());
        assertEquals(2, result.reactions());
        assertEquals(2, result.patterns());
        assertEquals(1, result.templates());
        assertEquals(1, result.routes());
        assertTrue(result.errors().isEmpty());
        checkP39ContentVisible();
    }

    @Test
    void invalidPackIsRejectedBeforeAnyDataReloadOrRegistryChange()
    {
        registerMarker();
        Path bad = temp.resolve("bad_pack");
        write(bad.resolve("content_pack.json"), "{\"schema_version\": 2, \"content\": {");
        boolean[] reloaderCalled = {false};

        ContentReload.Result result = ContentReload.reload(bad, () -> reloaderCalled[0] = true);

        assertFalse(result.success());
        assertFalse(reloaderCalled[0], "the data reloader must not run for an invalid pack");
        assertFalse(result.errors().isEmpty());
        assertTrue(SubstanceManager.get(MARKER).isPresent(), "old content is preserved");
        for (String id : P39_SUBSTANCES) assertTrue(SubstanceManager.get(id).isEmpty());
    }

    @Test
    void validBusinessPackWithoutManifestIsRejectedWithoutLosingOldContent()
    {
        registerMarker();
        Path dir = temp.resolve("plain_dir");
        write(dir.resolve("not-a-pack.txt"), "hello");
        boolean[] reloaderCalled = {false};

        ContentReload.Result result = ContentReload.reload(dir, () -> reloaderCalled[0] = true);

        assertFalse(result.success());
        assertFalse(reloaderCalled[0]);
        assertTrue(result.errors().get(0).contains("no content pack found"));
        assertTrue(SubstanceManager.get(MARKER).isPresent());
    }

    @Test
    void missingDirectoryIsReportedWithoutReload()
    {
        boolean[] reloaderCalled = {false};
        ContentReload.Result result = ContentReload.reload(temp.resolve("missing"), () -> reloaderCalled[0] = true);

        assertFalse(result.success());
        assertFalse(reloaderCalled[0]);
        assertTrue(result.errors().get(0).contains("content directory not found"));
    }

    @Test
    void oneInvalidPackInADirectoryPreventsEverySiblingFromApplying() throws IOException
    {
        registerMarker();
        Path root = temp.resolve("multi");
        copyTree(referencePack(), root.resolve("a_good"));
        // an explicitly invalid sibling: a schema-1 manifest carrying a content section
        write(root.resolve("b_bad").resolve("content_pack.json"),
                "{\"schema_version\": 1, \"content\": {\"substances\": [\"substances.json\"]}}");
        boolean[] reloaderCalled = {false};

        ContentReload.Result result = ContentReload.reload(root, () -> reloaderCalled[0] = true);

        assertFalse(result.success());
        assertFalse(reloaderCalled[0], "nothing may be applied when one sibling is invalid");
        assertTrue(SubstanceManager.get(MARKER).isPresent());
        for (String id : P39_SUBSTANCES) assertTrue(SubstanceManager.get(id).isEmpty(),
                "the valid sibling must not be registered either");
    }

    @Test
    void multipleValidPacksInOneDirectoryApplyTogether() throws IOException
    {
        ensureReferenceSubstances();
        Path root = temp.resolve("multi_ok");
        copyTree(referencePack(), root.resolve("p39"));
        Path second = root.resolve("second");
        write(second.resolve("content_pack.json"), """
                {"schema_version": 2, "content": {"substances": ["substances.json"]}}
                """);
        write(second.resolve("substances.json"), """
                [{"id": "reload_pack_b", "formula": "H2", "name_en": "Reload B", "name_zh": "Reload B",
                  "state": "gas", "color": "#FFFFFF", "density": 0.001, "molar_mass": 2.016,
                  "melting_c": -259, "boiling_c": -253, "flags": []}]
                """);
        boolean[] reloaderCalled = {false};

        ContentReload.Result result = ContentReload.reload(root, () -> reloaderCalled[0] = true);

        assertTrue(result.success(), result.errors().toString());
        assertTrue(reloaderCalled[0]);
        assertEquals(2, result.packs());
        assertEquals(5, result.substances());
        assertEquals(2, result.reactions());
        for (String id : P39_SUBSTANCES)
            assertTrue(SubstanceManager.get(id).isPresent(), id + " from the first pack is applied");
        assertTrue(SubstanceManager.get(SECOND_PACK_SUBSTANCE).isPresent());
        assertTrue(ReactionRegistry.get("p39_nitroethane_hydrogenation").isPresent());
    }

    @Test
    void resultSummaryIsOneLineWithAllCounts()
    {
        ContentReload.Result result = new ContentReload.Result(Path.of("x"), true, true,
                2, 4, 3, 2, 1, 1, 0, List.of(), List.of());
        assertTrue(result.summary().contains("2 pack(s)"));
        assertTrue(result.summary().contains("4 substance(s)"));
        assertTrue(result.summary().contains("3 reaction(s)"));
        assertTrue(result.summary().contains("removed=0"));
    }

    private static void registerMarker()
    {
        SubstanceManager.register(new Substance(MARKER, "X", "Guard marker", "Guard marker",
                SubstanceState.SOLID, 0xFFFFFFFF, 1.0, 10.0, 0.0, 100.0, new LinkedHashSet<>()));
    }

    private static void write(Path file, String text)
    {
        try
        {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new IllegalStateException(e);
        }
    }
}
