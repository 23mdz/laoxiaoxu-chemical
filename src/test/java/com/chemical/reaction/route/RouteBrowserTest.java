package com.chemical.reaction.route;

import com.chemical.api.Substance;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Route discovery over the real shipped reaction data.
 *
 * <p>Every reaction is loaded through the production {@link ReactionRegistry#parse(JsonObject)}
 * path, so the route graph is built from exactly the entries the game uses
 * (legacy single-channel reactions plus every P3.6-3 channel). Routes are never
 * listed by hand: the browser derives them from the loaded steps.</p>
 */
class RouteBrowserTest
{
    /** Platform feedstocks documented in docs/p3/p3.6-data.md. */
    private static final Set<String> DECLARED_ROOTS = Set.of(
            "water", "oxygen", "nitrogen", "hydrogen", "carbon_dioxide", "ammonia", "chlorine",
            "sulfuric_acid", "nitric_acid", "sodium_hydroxide", "sodium_chloride",
            "calcium_carbonate", "methane", "glucose", "sucrose", "benzene", "toluene",
            "hexane", "phosphoric_acid", "calcium_oxide", "iron", "zinc", "copper",
            "aluminium", "carbon", "sulfur", "bromine", "iodine", "potassium_nitrate",
            "silver_nitrate", "paraformaldehyde", "ammonium_hydroxide", "acetic_anhydride",
            "acetyl_chloride", "glyceryl_tristearate", "salicylic_acid");

    private static final Path DATA_DIR = dataDir();
    private static final List<Reaction> REACTIONS = new ArrayList<>();
    private static final List<String> OWNED_SUBSTANCES = new ArrayList<>();

    private static RouteBrowser browser;
    private static Set<String> documentedRoots;

    private static Path dataDir()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate data/chemical from " + Path.of("").toAbsolutePath());
    }

    private static List<Path> jsonFiles(Path directory)
    {
        try (Stream<Path> files = Files.list(directory))
        {
            return files.filter(path -> path.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot list " + directory, e);
        }
    }

    private static JsonArray entries(Path file, String arrayKey)
    {
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            return root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray(arrayKey);
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    @BeforeAll
    static void loadRealData()
    {
        List<Substance> substances = new ArrayList<>();
        Map<String, com.chemical.core.species.impl.SpeciesExtras> extras = new java.util.LinkedHashMap<>();
        for (Path file : jsonFiles(DATA_DIR.resolve("substances")))
        {
            for (JsonElement element : entries(file, "substances"))
            {
                JsonObject object = element.getAsJsonObject();
                Substance substance = SubstanceManager.parseSubstance(object);
                substances.add(substance);
                extras.put(substance.id(),
                        com.chemical.chemistry.DataSpeciesCatalog.parseExtras(object, substance.formula()));
            }
        }
        Set<String> preexisting = new TreeSet<>();
        for (Substance substance : substances)
            if (SubstanceManager.get(substance.id()).isPresent()) preexisting.add(substance.id());
        for (Substance substance : substances)
            SubstanceManager.register(substance, extras.getOrDefault(substance.id(),
                    com.chemical.core.species.impl.SpeciesExtras.EMPTY));
        for (Substance substance : substances)
            if (!preexisting.contains(substance.id())) OWNED_SUBSTANCES.add(substance.id());

        for (Path file : jsonFiles(DATA_DIR.resolve("reactions")))
        {
            if (file.getFileName().toString().equals("template_conditions.json")) continue;
            for (JsonElement element : entries(file, "reactions"))
            {
                JsonObject object = element.getAsJsonObject();
                Reaction reaction = ReactionRegistry.parse(object);
                assertNotNull(reaction, "shipped reaction must parse: " + object.get("id").getAsString());
                REACTIONS.add(reaction);
            }
        }
        browser = RouteBrowser.of(REACTIONS);
        documentedRoots = new TreeSet<>(browser.naturalRawMaterials());
        documentedRoots.addAll(DECLARED_ROOTS);
    }

    @AfterAll
    static void unregisterOwnedSubstances()
    {
        for (String id : OWNED_SUBSTANCES) SubstanceManager.remove(id);
        OWNED_SUBSTANCES.clear();
    }

    private static RouteResult routes(String target, int maxSteps, int maxRoutes)
    {
        return browser.routes(RouteQuery.of(target).withMaxSteps(maxSteps).withMaxRoutes(maxRoutes)
                .withRawMaterials(documentedRoots));
    }

    @Test
    void documentedTargetsHaveMultipleComputedRoutes()
    {
        List<String> targets = List.of("ethyl_acetate", "ethene", "aniline", "ethanol",
                "acetic_acid", "phenol", "nitrobenzene", "chlorobenzene", "diethyl_ether", "styrene");
        int multiRouteTargets = 0;
        StringBuilder table = new StringBuilder("[RouteBrowserTest] computed routes:\n");
        for (String target : targets)
        {
            RouteResult result = routes(target, 6, 30);
            assertEquals(RouteResult.Status.FOUND, result.status(), target + " must have routes");
            if (result.routes().size() >= 2) multiRouteTargets++;
            assertTrue(result.routes().size() >= 2,
                    target + " must have at least two computed routes from the documented feedstocks, got "
                            + result.routes().size());
            table.append("  ").append(target).append(": ").append(result.routes().size()).append(" routes e.g. ")
                    .append(result.routes().get(0).summaryText()).append('\n');
        }
        System.out.print(table);
        assertTrue(multiRouteTargets >= 3, "at least three targets must have 2+ routes, got " + multiRouteTargets);
    }

    @Test
    void routesAreBuiltOnlyFromRealStepsAndStartAtRawMaterials()
    {
        Set<String> knownSteps = new HashSet<>();
        for (RouteStep step : browser.steps()) knownSteps.add(step.key());
        int checked = 0;
        for (String target : List.of("ethyl_acetate", "aniline", "phenol", "styrene", "polyethylene"))
        {
            RouteResult result = routes(target, 6, 30);
            assertTrue(result.hasRoutes(), target + " needs routes");
            for (Route route : result.routes())
            {
                assertEquals(target, route.target());
                assertTrue(route.reachesTarget(), target + " route must end on its target");
                assertFalse(route.steps().isEmpty(), target + " route must not be empty");
                assertTrue(route.stepCount() <= 6, "route step cap");
                assertEquals(route.stepCount(), new LinkedHashSet<>(route.stepKeys()).size(),
                        "a route must not reuse a step");
                Set<String> producedSoFar = new LinkedHashSet<>();
                Set<String> seenSteps = new LinkedHashSet<>();
                for (RouteStep step : route.steps())
                {
                    assertTrue(knownSteps.contains(step.key()), "unknown step " + step.key());
                    assertTrue(seenSteps.add(step.key()), "duplicate step " + step.key());
                    for (String input : step.inputIds())
                    {
                        if (step.produces(input)) continue;
                        assertTrue(route.rawMaterials().contains(input) || producedSoFar.contains(input),
                                target + ": input " + input + " of " + step.id()
                                        + " is neither a raw material nor produced earlier");
                    }
                    producedSoFar.addAll(step.outputIds());
                }
                for (String raw : route.rawMaterials())
                    assertTrue(documentedRoots.contains(raw),
                            target + " route starts at " + raw + ", which is not a documented raw material");
                for (String intermediate : route.intermediates())
                {
                    assertTrue(route.products().contains(intermediate), "intermediate must be produced");
                    assertFalse(route.rawMaterials().contains(intermediate), "intermediate is not a raw material");
                }
                checked++;
            }
        }
        assertTrue(checked >= 10, "many routes must be validated, got " + checked);
    }

    @Test
    void channelStepsParticipateInRoutes()
    {
        RouteResult aniline = routes("aniline", 6, 30);
        assertTrue(aniline.hasRoutes());
        boolean channelRoute = false;
        for (Route route : aniline.routes())
        {
            for (RouteStep step : route.steps())
            {
                if (!"p36_chlorobenzene_ammonolysis_hydrolysis#aniline".equals(step.id())) continue;
                channelRoute = true;
                assertEquals("aniline", step.channelId(), "channel id is carried by the step");
                RouteConditions conditions = step.conditions();
                assertTrue(conditions.allowsTemperature(230.0), "aniline channel must allow 230 C");
                assertFalse(conditions.allowsTemperature(100.0), "aniline channel must reject 100 C");
                assertTrue(conditions.summary().contains("180"), "condition summary must expose the window");
            }
        }
        assertTrue(channelRoute, "aniline route must use the p36 ammonolysis channel");

        RouteResult phenol = routes("phenol", 6, 30);
        assertTrue(phenol.routes().stream().flatMap(route -> route.steps().stream())
                        .anyMatch(step -> step.id().startsWith("p36_")),
                "phenol routes must use the new p36 channel data");
    }

    @Test
    void rawMaterialQueryRestrictsTheRouteStart()
    {
        RouteResult chlorobenzene = browser.routes(RouteQuery.of("chlorobenzene")
                .withMaxSteps(3).withMaxRoutes(10)
                .withRawMaterials(Set.of("benzene", "chlorine")));
        assertEquals(RouteResult.Status.FOUND, chlorobenzene.status());
        assertTrue(chlorobenzene.routes().size() >= 2, "the legacy and the channel chlorination are both routes");
        for (Route route : chlorobenzene.routes())
        {
            assertEquals(Set.of("benzene", "chlorine"), new HashSet<>(route.rawMaterials()),
                    "route may only start at the requested raw materials");
            assertTrue(route.steps().get(route.stepCount() - 1).produces("chlorobenzene"));
        }

        RouteResult impossible = browser.routes(RouteQuery.of("ethyl_acetate").withMaxSteps(4)
                .withRawMaterials(Set.of("benzene", "chlorine")));
        assertEquals(RouteResult.Status.NO_ROUTE, impossible.status(),
                "no ethyl acetate route exists from benzene + chlorine alone");
        assertFalse(impossible.hasRoutes());
        assertTrue(impossible.message().toLowerCase(Locale.ROOT).contains("no route"));
    }

    @Test
    void conditionFilterPrunesRoutesThatCannotRun()
    {
        Set<String> roots = Set.of("ethyne", "hydrogen", "hexane");
        RouteResult hexaneSolvent = browser.routes(RouteQuery.of("ethene").withMaxSteps(3)
                .withRawMaterials(roots)
                .withFilter(new RouteFilter(null, null, "hexane", Set.of())));
        assertEquals(RouteResult.Status.FOUND, hexaneSolvent.status(),
                "the ethyne partial hydrogenation channel runs in hexane");
        assertTrue(hexaneSolvent.routes().stream().flatMap(route -> route.steps().stream())
                        .anyMatch(step -> step.conditions().solventIds().contains("hexane")),
                "the accepted route must be the hexane-solvent channel");

        RouteResult wrongSolvent = browser.routes(RouteQuery.of("ethene").withMaxSteps(3)
                .withRawMaterials(roots)
                .withFilter(new RouteFilter(null, null, "water", Set.of())));
        assertEquals(RouteResult.Status.NO_ROUTE, wrongSolvent.status(),
                "the channel is the only route from ethyne+hydrogen and it needs hexane");

        RouteResult temperature = browser.routes(RouteQuery.of("ethene").withMaxSteps(3)
                .withRawMaterials(roots)
                .withFilter(new RouteFilter(60.0, null, null, Set.of())));
        assertTrue(temperature.hasRoutes(), "60 C is inside the channel window");
        for (Route route : temperature.routes())
            for (RouteStep step : route.steps())
                assertTrue(step.conditions().allowsTemperature(60.0),
                        step.id() + " must accept the filtered temperature");

        RouteResult tooHot = browser.routes(RouteQuery.of("ethene").withMaxSteps(3)
                .withRawMaterials(roots)
                .withFilter(new RouteFilter(300.0, null, null, Set.of())));
        assertEquals(RouteResult.Status.NO_ROUTE, tooHot.status(),
                "300 C is outside the channel window and no other route starts from ethyne+hydrogen");

        RouteResult ph = browser.routes(RouteQuery.of("lactic_acid").withMaxSteps(2)
                .withRawMaterials(Set.of("glucose"))
                .withFilter(new RouteFilter(null, 6.5, null, Set.of())));
        assertTrue(ph.routes().stream().flatMap(route -> route.steps().stream())
                        .anyMatch(step -> step.id().contains("#lactic")),
                "pH 6.5 accepts the lactic fermentation channel");
        RouteResult wrongPh = browser.routes(RouteQuery.of("lactic_acid").withMaxSteps(2)
                .withRawMaterials(Set.of("glucose"))
                .withFilter(new RouteFilter(null, 2.0, null, Set.of())));
        assertTrue(wrongPh.routes().stream().flatMap(route -> route.steps().stream())
                        .noneMatch(step -> step.id().contains("#lactic")),
                "pH 2 cannot run the pH 5.5-7.5 lactic channel");
    }

    @Test
    void reversibleStepsCanRunBackwards()
    {
        RouteResult ethanol = browser.routes(RouteQuery.of("ethanol").withMaxSteps(2)
                .withRawMaterials(Set.of("ethyl_acetate", "water", "sulfuric_acid")));
        assertEquals(RouteResult.Status.FOUND, ethanol.status(),
                "esterification is reversible, so ester + water can make ethanol");
        boolean reverseEsterification = false;
        for (Route route : ethanol.routes())
        {
            for (RouteStep step : route.steps())
            {
                if (!"esterification".equals(step.id())) continue;
                assertTrue(step.isReverse(), "only the reverse elementary step can produce ethanol here");
                assertTrue(step.outputs().stream().anyMatch(amount -> amount.id().equals("ethanol")),
                        "reverse esterification must output ethanol");
                assertTrue(step.inputs().stream().anyMatch(amount -> amount.id().equals("ethyl_acetate")),
                        "reverse esterification must consume the ester");
                assertTrue(step.enthalpyKj() > 0, "reverse esterification is endothermic (sign flipped)");
                reverseEsterification = true;
            }
        }
        assertTrue(reverseEsterification, "a route must use the reverse esterification step");
    }

    @Test
    void noRouteAndCapsAreReportedExplicitly()
    {
        RouteResult unknown = browser.routes(RouteQuery.of("unobtainium_xyz"));
        assertEquals(RouteResult.Status.UNKNOWN_TARGET, unknown.status());
        assertTrue(unknown.message().contains("unknown target"));

        RouteResult raw = browser.routes(RouteQuery.of("water").withRawMaterials(Set.of("water")));
        assertEquals(RouteResult.Status.TARGET_IS_RAW_MATERIAL, raw.status());

        RouteResult capped = browser.routes(RouteQuery.of("nitrobenzene").withMaxSteps(1)
                .withMaxRoutes(2)
                .withRawMaterials(Set.of("benzene", "nitric_acid", "sulfuric_acid")));
        assertEquals(RouteResult.Status.FOUND, capped.status());
        for (Route route : capped.routes())
        {
            assertEquals(1, route.stepCount(), "maxSteps=1 only allows direct producers");
            assertTrue(route.steps().get(0).produces("nitrobenzene"));
        }
        assertTrue(capped.routes().size() <= 2, "maxRoutes=2 caps the result");
    }

    @Test
    void searchIsDeterministicAndBounded()
    {
        RouteQuery query = RouteQuery.of("ethyl_acetate").withMaxSteps(5).withMaxRoutes(12)
                .withRawMaterials(documentedRoots);
        RouteResult first = browser.routes(query);
        RouteResult second = browser.routes(query);
        assertEquals(first.status(), second.status());
        assertEquals(first.routes().size(), second.routes().size());
        for (int i = 0; i < first.routes().size(); i++)
            assertEquals(first.routes().get(i).key(), second.routes().get(i).key(),
                    "route order must be deterministic");

        Set<String> keys = new LinkedHashSet<>();
        for (Route route : first.routes()) assertTrue(keys.add(route.key()), "routes must be de-duplicated");
    }

    @Test
    void conditionSummariesNeverPrintUnboundedSentinels()
    {
        int checked = 0;
        for (RouteStep step : browser.steps())
        {
            RouteConditions conditions = step.conditions();
            String summary = conditions.summary();
            checked++;
            assertFalse(summary.contains("E308"), step.id() + " leaked a sentinel: " + summary);
            assertFalse(summary.contains("17976931348623157"),
                    step.id() + " leaked Double.MAX_VALUE: " + summary);
            assertTrue(summary.length() < 200, step.id() + " condition text is too long: " + summary);
            if (conditions.restrictsTemperature()
                    && conditions.maxTemperatureC() >= Reaction.ChannelConditions.MAX_TEMPERATURE_C)
                assertTrue(summary.contains("..— C"), step.id()
                        + " unbounded upper temperature must use the marker: " + summary);
            if (conditions.restrictsPressure()
                    && conditions.maxPressureKpa() >= Double.MAX_VALUE)
                assertTrue(summary.contains("..— kPa"), step.id()
                        + " unbounded upper pressure must use the marker: " + summary);
        }
        assertTrue(checked > 100, "the shipped network must expose many condition windows, got " + checked);
    }

    @Test
    void interestingTargetsAreBoundedForUi()
    {
        long start = System.nanoTime();
        List<RouteResult> targets = browser.interestingTargets(3, 2, 8);
        long millis = (System.nanoTime() - start) / 1_000_000L;
        System.out.println("[RouteBrowserTest] interestingTargets(3,2,8): " + targets.size()
                + " targets in " + millis + " ms");
        assertFalse(targets.isEmpty(), "the UI needs at least one target with a route");
        assertTrue(targets.size() <= 8, "the UI list is bounded");
        for (RouteResult result : targets)
        {
            assertTrue(result.hasRoutes());
            assertTrue(result.routes().size() >= 1);
        }
        assertTrue(millis < 10_000, "the bounded UI query must stay fast, took " + millis + " ms");
    }
}
