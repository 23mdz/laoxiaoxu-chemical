package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.species.impl.SpeciesExtras;
import com.chemical.debug.StubHost;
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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import com.chemical.chemistry.AcidityRegistry;
import com.chemical.chemistry.PhCalculator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.6-3: the shipped multi-channel reaction data and the reaction-network route
 * reachability, checked against the real {@code data/chemical} JSON.
 *
 * <p>Loaded through the production {@link ReactionRegistry#parse(JsonObject)}
 * path (substances are registered in the shared {@code SubstanceManager} only
 * for the duration of this class), so channel parsing, per-channel conservation
 * and condition parsing are exercised exactly as at game start.</p>
 *
 * <p>Routes are computed from the loaded reaction network by backward
 * reachability from a documented platform-feedstock root set; no route list is
 * written down in the test. A handful of representative channels are then run
 * through the real ODE engine to show the data works and that the conditions
 * (temperature window, catalyst, pH) gate the channels.</p>
 */
class P36MultiChannelDataTest
{
    private static final int LEGACY_REACTIONS = 125;
    private static final int CHANNEL_REACTIONS = 13;
    private static final int CHANNELS = 28;

    /**
     * Declared platform feedstocks used as route roots; substances that no
     * reaction in the data set produces are added automatically, so the root
     * set is derived from the data and the documented feedstocks only.
     */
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
    private static DataSpeciesCatalog catalog;

    // ------------------------------------------------------------------ loading --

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
            return files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot list " + directory, e);
        }
    }

    private static JsonElement readJson(Path file)
    {
        try
        {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    private static JsonArray entries(Path file, String arrayKey)
    {
        JsonElement root = readJson(file);
        return root.isJsonArray() ? root.getAsJsonArray()
                : root.getAsJsonObject().getAsJsonArray(arrayKey);
    }

    @BeforeAll
    static void loadRealData()
    {
        List<Substance> substances = new ArrayList<>();
        Map<String, SpeciesExtras> extras = new LinkedHashMap<>();
        for (Path file : jsonFiles(DATA_DIR.resolve("substances")))
        {
            for (JsonElement element : entries(file, "substances"))
            {
                JsonObject object = element.getAsJsonObject();
                Substance substance = SubstanceManager.parseSubstance(object);
                substances.add(substance);
                extras.put(substance.id(), DataSpeciesCatalog.parseExtras(object, substance.formula()));
            }
        }
        catalog = DataSpeciesCatalog.of(substances, extras);
        // Register the real data with its P3 extras, overwriting test fixtures other
        // classes may have created for the same ids: channel eligibility reads the
        // functional-group extras, so a fixture without them would silently gate a
        // channel out depending on test order.
        Set<String> preexisting = new TreeSet<>();
        for (Substance substance : substances)
            if (SubstanceManager.get(substance.id()).isPresent()) preexisting.add(substance.id());
        for (Substance substance : substances)
            SubstanceManager.register(substance, extras.getOrDefault(substance.id(), SpeciesExtras.EMPTY));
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
    }

    @AfterAll
    static void unregisterOwnedSubstances()
    {
        for (String id : OWNED_SUBSTANCES) SubstanceManager.remove(id);
        OWNED_SUBSTANCES.clear();
    }

    private static List<Reaction> channelReactions()
    {
        return REACTIONS.stream().filter(Reaction::hasChannels).toList();
    }

    private static List<Reaction> legacyReactions()
    {
        return REACTIONS.stream().filter(reaction -> !reaction.hasChannels()).toList();
    }

    // ----------------------------------------------------- data shape / channels --

    @Test
    void shippedChannelReactionsDeclareIndependentChannels()
    {
        List<Reaction> channeled = channelReactions();
        assertEquals(CHANNEL_REACTIONS, channeled.size(), "P3.6-3 ships 13 multi-channel reactions");
        assertEquals(CHANNELS, channeled.stream().mapToInt(reaction -> reaction.channels().size()).sum(),
                "13 reactions carry 28 channels");
        assertEquals(LEGACY_REACTIONS, legacyReactions().size(), "the legacy reaction data is untouched");

        // every channel reaction replaces the top-level kinetic step and has at least two channels
        for (Reaction reaction : channeled)
        {
            assertTrue(reaction.inputs().isEmpty() && reaction.outputs().isEmpty()
                            && reaction.catalysts().isEmpty() && reaction.catalystSpecs().isEmpty(),
                    reaction.id() + " channel stoichiometry must replace the top-level one");
            assertNull(reaction.kinetics(), reaction.id() + " carries per-channel kinetics only");
            assertTrue(reaction.channels().size() >= 2,
                    reaction.id() + " must have at least two channels");
            Set<String> channelIds = new LinkedHashSet<>();
            Set<String> kineticTuples = new TreeSet<>();
            for (Reaction.Channel channel : reaction.channels())
            {
                assertTrue(channelIds.add(channel.id()), reaction.id() + " duplicate channel " + channel.id());
                assertFalse(channel.inputs().isEmpty(), channel.id() + " needs inputs");
                assertFalse(channel.outputs().isEmpty(), channel.id() + " needs outputs");
                assertNotNull(channel.kinetics(), channel.id() + " needs ODE kinetics");
                assertEquals(Reaction.Solver.ODE, channel.kinetics().solver());
                assertTrue(channel.kinetics().k0() > 0.0, channel.id() + " k0 must be positive");
                assertTrue(channel.kinetics().eaKj() > 0.0, channel.id() + " Ea must be positive");
                assertFalse(channel.kinetics().orders().isEmpty(), channel.id() + " needs a rate law");
                for (String ordered : channel.kinetics().orders().keySet())
                    assertTrue(channel.inputs().stream().anyMatch(input -> input.id().equals(ordered)),
                            reaction.id() + "#" + channel.id() + " rate-law species " + ordered
                                    + " must be a channel input");
                assertTrue(channel.conditions().restrictsTemperature(),
                        channel.id() + " must declare its own temperature window");
                assertTrue(channel.conditions().minTemperature() >= reaction.minTemperature() - 1e-9
                                && channel.conditions().maxTemperature() <= reaction.maxTemperature() + 1e-9,
                        reaction.id() + "#" + channel.id()
                                + " window must stay inside the parent reaction window");
                kineticTuples.add(channel.kinetics().k0() + "|" + channel.kinetics().eaKj()
                        + "|" + channel.enthalpyKj());
            }
            assertEquals(reaction.channels().size(), kineticTuples.size(),
                    reaction.id() + " channels must carry independent kinetics/enthalpy (no copied channel)");
        }

        // the data set exercises every condition kind the P3.6-2 schema supports
        assertTrue(allChannels().anyMatch(channel -> !channel.conditions().solventIds().isEmpty()),
                "at least one channel declares a solvent");
        assertTrue(allChannels().anyMatch(channel -> channel.conditions().restrictsPh()),
                "at least one channel declares a pH window");
        assertTrue(allChannels().anyMatch(channel -> !channel.conditions().functionalGroups().isEmpty()),
                "at least one channel declares a functional-group condition");
        assertTrue(allChannels().anyMatch(channel -> !channel.catalysts().isEmpty()),
                "at least one channel declares a catalyst charge");
        assertTrue(allChannels().anyMatch(channel -> channel.conditions().minCatalystActivity() > 0.0),
                "at least one channel declares a catalyst-activity window");
        assertTrue(allChannels().anyMatch(channel -> !channel.conditions().poisonIds().isEmpty()),
                "at least one channel declares catalyst poisoning");
        assertTrue(allChannels().anyMatch(channel -> channel.conditions().phase()
                        != Reaction.ChannelConditions.Phase.ANY),
                "at least one channel declares a phase condition");
    }

    private static Stream<Reaction.Channel> allChannels()
    {
        return channelReactions().stream().flatMap(reaction -> reaction.channels().stream());
    }

    @Test
    void channelStoichiometryConservesMassElementsAndCharge()
    {
        int checked = 0;
        for (Reaction reaction : channelReactions())
        {
            for (Reaction.Channel channel : reaction.channels())
            {
                List<DataSpeciesCatalog.Amount> inputs = new ArrayList<>();
                for (Reaction.Amount amount : channel.inputs())
                    inputs.add(new DataSpeciesCatalog.Amount(amount.id(), amount.grams()));
                List<DataSpeciesCatalog.Amount> outputs = new ArrayList<>();
                for (Reaction.Amount amount : channel.outputs())
                    outputs.add(new DataSpeciesCatalog.Amount(amount.id(), amount.grams()));
                var report = catalog.checkReaction(inputs, outputs);
                assertTrue(report.conserved(),
                        reaction.id() + "#" + channel.id() + " must conserve mass/elements/charge: "
                                + report.summary());
                checked++;
            }
        }
        assertEquals(CHANNELS, checked, "every channel is checked on its own");

        // provenance is required on the reaction and may be repeated per channel
        for (Path file : jsonFiles(DATA_DIR.resolve("reactions")))
        {
            if (file.getFileName().toString().equals("template_conditions.json")) continue;
            for (JsonElement element : entries(file, "reactions"))
            {
                JsonObject reaction = element.getAsJsonObject();
                if (!reaction.has("channels")) continue;
                assertHasSource(reaction, reaction.get("id").getAsString());
                for (JsonElement channel : reaction.getAsJsonArray("channels"))
                {
                    JsonObject object = channel.getAsJsonObject();
                    if (object.has("provenance")) assertHasSource(object,
                            reaction.get("id").getAsString() + "#" + object.get("id").getAsString());
                }
            }
        }
    }

    private static void assertHasSource(JsonObject holder, String where)
    {
        assertTrue(holder.has("provenance"), where + " needs provenance");
        JsonObject provenance = holder.getAsJsonObject("provenance");
        assertTrue(provenance.has("source"), where + " provenance needs a source");
        assertFalse(provenance.get("source").getAsString().isBlank(), where + " source must not be blank");
        if (provenance.has("confidence"))
        {
            double confidence = provenance.get("confidence").getAsDouble();
            assertTrue(confidence >= 0.0 && confidence <= 1.0, where + " confidence must be 0..1");
        }
    }

    @Test
    void legacyReactionsStaySingleChannelAndKeepTheirOdeKinetics()
    {
        List<Reaction> legacy = legacyReactions();
        assertEquals(LEGACY_REACTIONS, legacy.size());
        Set<String> legacyIds = new LinkedHashSet<>();
        for (Reaction reaction : legacy)
        {
            assertTrue(legacyIds.add(reaction.id()), "duplicate reaction id " + reaction.id());
            if (reaction.isOperation()) continue;
            assertNotNull(reaction.kinetics(), reaction.id() + " must keep solver=ode");
            assertEquals(Reaction.Solver.ODE, reaction.kinetics().solver());
        }
        for (Reaction channeled : channelReactions())
            assertFalse(legacyIds.contains(channeled.id()),
                    channeled.id() + " must use a new reaction id, not replace legacy data");
        Set<String> allIds = new TreeSet<>();
        for (Reaction reaction : REACTIONS) assertTrue(allIds.add(reaction.id()), "duplicate id " + reaction.id());
        assertEquals(LEGACY_REACTIONS + CHANNEL_REACTIONS, allIds.size());
    }

    // ---------------------------------------------------------------- routes --

    /** One kinetic step of the route graph. */
    private record Step(String specId, List<String> inputs, List<String> outputs)
    {
    }

    private static List<Step> networkSteps()
    {
        List<Step> steps = new ArrayList<>();
        for (Reaction reaction : REACTIONS)
        {
            if (reaction.isOperation()) continue;
            if (reaction.hasChannels())
            {
                for (Reaction.Channel channel : reaction.channels())
                    steps.add(new Step(reaction.id() + "#" + channel.id(),
                            channel.inputs().stream().map(Reaction.Amount::id).toList(),
                            channel.outputs().stream().map(Reaction.Amount::id).toList()));
            }
            else
            {
                steps.add(new Step(reaction.id(),
                        reaction.inputs().stream().map(Reaction.Amount::id).toList(),
                        reaction.outputs().stream().map(Reaction.Amount::id).toList()));
            }
        }
        return steps;
    }

    /**
     * Computes production routes from the loaded network: every route is the
     * ordered list of kinetic step ids that starts at the declared feedstock set
     * (plus substances no reaction produces) and ends with a step producing the
     * target. No route is encoded in the test.
     */
    private static Map<String, List<List<String>>> routesFor(List<String> targets)
    {
        List<Step> steps = networkSteps();
        Map<String, List<Step>> producers = new LinkedHashMap<>();
        Set<String> produced = new TreeSet<>();
        for (Step step : steps)
        {
            for (String output : step.outputs())
            {
                producers.computeIfAbsent(output, key -> new ArrayList<>()).add(step);
                produced.add(output);
            }
        }
        Set<String> allSpecies = new TreeSet<>(catalog.ids().stream().map(SpeciesId::value).toList());
        Set<String> roots = new TreeSet<>(DECLARED_ROOTS);
        for (String species : allSpecies)
            if (!produced.contains(species)) roots.add(species);

        Map<String, List<List<String>>> routes = new LinkedHashMap<>();
        for (String target : targets)
        {
            // a target that is itself a declared feedstock has no production route
            routes.put(target, roots.contains(target)
                    ? List.of()
                    : routesTo(target, producers, roots, new LinkedHashSet<>(), 6));
        }
        return routes;
    }

    private static final int MAX_ROUTES = 30;
    private static final int MAX_ROUTE_STEPS = 6;

    private static List<List<String>> routesTo(String target, Map<String, List<Step>> producers,
                                               Set<String> roots, Set<String> visiting, int budget)
    {
        if (roots.contains(target)) return List.of(List.of());
        if (budget <= 0 || visiting.contains(target)) return List.of();
        visiting.add(target);
        List<List<String>> routes = new ArrayList<>();
        for (Step step : producers.getOrDefault(target, List.of()))
        {
            List<List<String>> combinations = new ArrayList<>();
            combinations.add(List.of());
            boolean dead = false;
            for (String input : step.inputs())
            {
                if (input.equals(target)) continue;
                List<List<String>> inputRoutes = routesTo(input, producers, roots, visiting, budget - 1);
                if (inputRoutes.isEmpty())
                {
                    dead = true;
                    break;
                }
                List<List<String>> merged = new ArrayList<>();
                for (List<String> base : combinations)
                {
                    for (List<String> tail : inputRoutes)
                    {
                        List<String> combined = new ArrayList<>(base);
                        for (String id : tail) if (!combined.contains(id)) combined.add(id);
                        if (combined.size() < MAX_ROUTE_STEPS) merged.add(combined);
                        if (merged.size() >= MAX_ROUTES) break;
                    }
                    if (merged.size() >= MAX_ROUTES) break;
                }
                combinations = merged;
                if (combinations.isEmpty())
                {
                    dead = true;
                    break;
                }
            }
            if (dead) continue;
            for (List<String> base : combinations)
            {
                List<String> route = new ArrayList<>(base);
                if (!route.contains(step.specId())) route.add(step.specId());
                if (!routes.contains(route)) routes.add(route);
                if (routes.size() >= MAX_ROUTES) break;
            }
            if (routes.size() >= MAX_ROUTES) break;
        }
        visiting.remove(target);
        return routes;
    }

    @Test
    void reactionNetworkReachabilityFindsMultipleRoutesToTheTargets()
    {
        Map<String, List<List<String>>> routes = routesFor(List.of(
                "ethyl_acetate", "ethene", "aniline", "ethanol", "acetic_acid",
                "phenol", "nitrobenzene", "chlorobenzene", "diethyl_ether",
                "ethylbenzene", "styrene", "toluene", "methanol", "formaldehyde",
                "benzaldehyde", "lactic_acid", "polyethylene", "methyl_acetate"));

        int multiRouteTargets = 0;
        StringBuilder table = new StringBuilder("[P36MultiChannelDataTest] computed routes:\n");
        for (Map.Entry<String, List<List<String>>> entry : routes.entrySet())
        {
            if (entry.getValue().size() >= 2) multiRouteTargets++;
            table.append("  ").append(entry.getKey()).append(": ")
                    .append(entry.getValue().size()).append(" routes");
            if (!entry.getValue().isEmpty())
                table.append(" e.g. ").append(String.join(" -> ", entry.getValue().get(0)));
            table.append('\n');
        }
        System.out.print(table);
        assertTrue(multiRouteTargets >= 3,
                "at least three target substances must have two or more computed routes, got "
                        + multiRouteTargets);

        // the targets named by the P3.6-3 task must be reachable through at least two steps
        for (String target : List.of("ethyl_acetate", "ethene", "aniline", "ethanol", "acetic_acid"))
            assertTrue(routes.get(target).size() >= 2,
                    target + " must have at least two computed routes, got " + routes.get(target));

        // the new data must actually participate in the network reachability
        assertChannelReachable("p36_ethene_addition_competition#esterification",
                "ethyl_acetate", "ethene", "acetic_acid");
        assertChannelReachable("p36_chlorobenzene_ammonolysis_hydrolysis#aniline",
                "aniline", "chlorobenzene", "ammonia");
        assertChannelReachable("p36_ethyne_partial_hydrogenation#ethene",
                "ethene", "ethyne", "hydrogen");

        // every route step must be a real kinetic step and every route must end on the target
        Set<String> knownSteps = new TreeSet<>();
        for (Step step : networkSteps()) knownSteps.add(step.specId());
        for (Map.Entry<String, List<List<String>>> entry : routes.entrySet())
        {
            for (List<String> route : entry.getValue())
            {
                assertFalse(route.isEmpty(), entry.getKey() + " route must not be empty");
                assertTrue(route.size() <= MAX_ROUTE_STEPS, "route step budget");
                for (String stepId : route)
                    assertTrue(knownSteps.contains(stepId), "unknown route step " + stepId);
            }
        }
    }

    /** Asserts one new channel is a reachable step producing {@code target} from reachable inputs. */
    private static void assertChannelReachable(String stepId, String target, String... inputs)
    {
        List<Step> steps = networkSteps();
        Map<String, List<Step>> producers = new LinkedHashMap<>();
        Set<String> produced = new TreeSet<>();
        Set<String> species = new TreeSet<>(catalog.ids().stream().map(SpeciesId::value).toList());
        for (Step step : steps)
            for (String output : step.outputs())
            {
                producers.computeIfAbsent(output, key -> new ArrayList<>()).add(step);
                produced.add(output);
            }
        Set<String> roots = new TreeSet<>(DECLARED_ROOTS);
        for (String id : species) if (!produced.contains(id)) roots.add(id);

        Step step = steps.stream().filter(candidate -> candidate.specId().equals(stepId)).findFirst()
                .orElseThrow(() -> new IllegalStateException("missing channel step " + stepId));
        assertTrue(step.outputs().contains(target), stepId + " must produce " + target);
        for (String input : inputs)
            assertTrue(isReachable(input, producers, roots, new LinkedHashSet<>()),
                    stepId + " input " + input + " must be reachable from the feedstock set");
    }

    private static boolean isReachable(String species, Map<String, List<Step>> producers,
                                       Set<String> roots, Set<String> visiting)
    {
        if (roots.contains(species)) return true;
        if (!visiting.add(species)) return false;
        for (Step step : producers.getOrDefault(species, List.of()))
        {
            boolean all = true;
            for (String input : step.inputs())
                if (!input.equals(species)
                        && !isReachable(input, producers, roots, new LinkedHashSet<>(visiting)))
                {
                    all = false;
                    break;
                }
            if (all) return true;
        }
        return false;
    }

    // -------------------------------------------------------- engine behaviour --

    private static SimpleChemicalContainer vessel(double temperatureC, int capacityMl)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(capacityMl);
        container.setSealed(true);
        container.setTemperature(temperatureC);
        return container;
    }

    private static double holdingPower(double temperatureC)
    {
        return 1.5 * (temperatureC - 25.0);
    }

    private static StubHost host(SimpleChemicalContainer container, double temperatureC)
    {
        // hold the vessel at the inspected temperature: the reactions in this data
        // set are strongly exothermic, so a thermostat is part of the scenario
        return new StubHost(container, Set.of("REACTOR", "MIXES"))
                .withHeaterPower(holdingPower(temperatureC))
                .withCoolantFlow(2.0)
                .withCoolantTemperature(temperatureC + 273.15);
    }

    private static void run(ReactionEngine engine, int ticks)
    {
        for (int i = 0; i < ticks; i++) engine.tick();
    }

    private static Reaction reaction(String reactionId)
    {
        return REACTIONS.stream()
                .filter(candidate -> candidate.id().equals(reactionId))
                .findFirst().orElseThrow();
    }

    private static Reaction load(String reactionId)
    {
        Reaction reaction = reaction(reactionId);
        ReactionRegistry.register(reaction);
        return reaction;
    }

    @Test
    void temperatureWindowSelectsTheEthanolOxidationChannel()
    {
        load("p36_ethanol_oxidation_aldehyde_acid");
        try
        {
            SimpleChemicalContainer cold = vessel(80.0, 30000);
            cold.insert("ethanol", 46.07);
            cold.insert("oxygen", 16.0);
            cold.insert("silver", 2.0);
            assertEquals(List.of("aldehyde"), OdeReactionAdapter.eligibleChannels(
                            reaction("p36_ethanol_oxidation_aldehyde_acid"), cold).stream()
                    .map(Reaction.Channel::id).toList(),
                    "only the aldehyde channel is inside its window at 80 C");
            ReactionEngine coldEngine = new ReactionEngine(host(cold, 80.0));
            run(coldEngine, 300);

            double acetaldehyde = cold.getMass("acetaldehyde");
            double aceticAcid = cold.getMass("acetic_acid");
            System.out.println("[P36MultiChannelDataTest] ethanol oxidation 80 C: acetaldehyde="
                    + acetaldehyde + " g, acetic acid=" + aceticAcid + " g");
            assertTrue(acetaldehyde > 0.01,
                    "the aldehyde channel must run at 80 C, got " + acetaldehyde + " g");
            assertTrue(aceticAcid < 1.0e-6,
                    "the acid channel window starts at 120 C, got " + aceticAcid + " g");
            assertTrue(coldEngine.getChannelCumulativeMol()
                            .containsKey("p36_ethanol_oxidation_aldehyde_acid#aldehyde"),
                    "channel metrics must name the aldehyde channel");
            assertFalse(coldEngine.getChannelCumulativeMol()
                            .containsKey("p36_ethanol_oxidation_aldehyde_acid#acid"),
                    "the acid channel must not compile outside its window");

            SimpleChemicalContainer hot = vessel(200.0, 30000);
            hot.insert("ethanol", 46.07);
            hot.insert("oxygen", 32.0);
            hot.insert("manganese_dioxide", 2.0);
            assertEquals(List.of("acid"), OdeReactionAdapter.eligibleChannels(
                            reaction("p36_ethanol_oxidation_aldehyde_acid"), hot).stream()
                    .map(Reaction.Channel::id).toList(),
                    "only the acid channel is inside its window at 200 C");
            ReactionEngine hotEngine = new ReactionEngine(host(hot, 200.0));
            run(hotEngine, 300);
            double hotAcid = hot.getMass("acetic_acid");
            System.out.println("[P36MultiChannelDataTest] ethanol oxidation 200 C: acetic acid="
                    + hotAcid + " g, acetaldehyde=" + hot.getMass("acetaldehyde") + " g");
            assertTrue(hotAcid > 1.0e-3, "the acid channel must run at 200 C, got " + hotAcid + " g");
            assertTrue(hot.getMass("acetaldehyde") < 1.0e-6,
                    "the aldehyde channel window ends at 170 C");
            assertTrue(Double.isFinite(hot.getTemperature()) && hot.getTemperature() < 1500.0,
                    "temperature stays finite");
        }
        finally
        {
            ReactionRegistry.remove("p36_ethanol_oxidation_aldehyde_acid");
        }
    }

    @Test
    void esterificationChannelsStayOnTheEsterWindowAndReachEquilibrium()
    {
        load("p36_esterification_side_reactions");
        try
        {
            SimpleChemicalContainer container = vessel(110.0, 5000);
            container.insert("ethanol", 46.07);
            container.insert("acetic_acid", 60.05);
            container.insert("sulfuric_acid", 5.0);
            ReactionEngine engine = new ReactionEngine(host(container, 110.0));
            run(engine, 600);

            double ester = container.getMass("ethyl_acetate");
            System.out.println("[P36MultiChannelDataTest] esterification 110 C: ethyl acetate="
                    + ester + " g, diethyl ether=" + container.getMass("diethyl_ether")
                    + " g, ethene=" + container.getMass("ethene") + " g");
            assertTrue(ester > 30.0 && ester < 75.0,
                    "the reversible esterification channel must settle in its equilibrium window: "
                            + ester + " g");
            assertTrue(container.getMass("diethyl_ether") < 1.0e-6
                            && container.getMass("ethene") < 1.0e-6,
                    "the ether/dehydration side channels need 140 C or more");
            Map<String, Double> cumulative = engine.getChannelCumulativeMol();
            assertTrue(cumulative.containsKey("p36_esterification_side_reactions#esterification"));
            assertFalse(cumulative.containsKey("p36_esterification_side_reactions#etherification"));
            assertFalse(cumulative.containsKey("p36_esterification_side_reactions#dehydration"));
        }
        finally
        {
            ReactionRegistry.remove("p36_esterification_side_reactions");
        }
    }

    @Test
    void competingChannelsSplitByTheirOwnRatesNotAFixedRatio()
    {
        load("p36_toluene_nitration_o_p");
        try
        {
            // dilute reaction mixture: the strong exotherm must not push the vessel out
            // of the ortho channel window (95 C), otherwise the split is a thermal artefact
            SimpleChemicalContainer container = vessel(60.0, 5000);
            container.insert("toluene", 9.214);
            container.insert("nitric_acid", 6.301);
            container.insert("sulfuric_acid", 5.0);
            container.insert("hexane", 800.0);
            assertEquals(2, OdeReactionAdapter.eligibleChannels(
                            reaction("p36_toluene_nitration_o_p"), container).size(),
                    "both isomer channels must be eligible at 60 C");
            ReactionEngine engine = new ReactionEngine(host(container, 60.0));
            run(engine, 300);

            double nitrotoluene = container.getMass("nitrotoluene");
            Map<String, Double> extents = engine.getChannelCumulativeMol();
            double ortho = extents.getOrDefault("p36_toluene_nitration_o_p#ortho", 0.0);
            double para = extents.getOrDefault("p36_toluene_nitration_o_p#para", 0.0);
            System.out.println("[P36MultiChannelDataTest] toluene nitration 60 C: nitrotoluene="
                    + nitrotoluene + " g, ortho extent=" + ortho + " mol, para extent=" + para + " mol");
            assertTrue(nitrotoluene > 0.05, "both channels must produce the lumped nitrotoluene");
            assertTrue(ortho > 0.0 && para > 0.0, "both isomer channels must be active");
            double ratio = ortho / para;
            assertTrue(ratio > 1.3 && ratio < 1.9,
                    "the ortho/para split follows the channel rate constants, got ratio " + ratio);
            assertEquals(nitrotoluene / 137.14, ortho + para, Math.max(0.02, 0.05 * nitrotoluene / 137.14),
                    "channel extents must account for the produced nitrotoluene");
        }
        finally
        {
            ReactionRegistry.remove("p36_toluene_nitration_o_p");
        }
    }

    @Test
    void phWindowSelectsTheFermentationChannel()
    {
        if (AcidityRegistry.get("hydrochloric_acid").isEmpty())
            AcidityRegistry.register(new AcidityRegistry.Entry("hydrochloric_acid", false, true, 0.0));
        load("p36_glucose_fermentation_competition");
        try
        {
            SimpleChemicalContainer acidic = vessel(32.0, 4000);
            acidic.insert("water", 1000.0);
            acidic.insert("glucose", 180.16);
            acidic.insert("hydrochloric_acid", 0.0012);
            OptionalDouble ph = PhCalculator.estimate(acidic);
            assertTrue(ph.isPresent() && ph.getAsDouble() > 3.9 && ph.getAsDouble() < 5.5,
                    "the test feed must be inside the ethanol channel pH window, got " + ph);
            assertEquals(List.of("ethanol"), OdeReactionAdapter.eligibleChannels(
                            reaction("p36_glucose_fermentation_competition"), acidic).stream()
                    .map(Reaction.Channel::id).toList(),
                    "the pH 4.5 broth must select the alcoholic fermentation channel");
            ReactionEngine engine = new ReactionEngine(host(acidic, 32.0));
            run(engine, 300);
            double ethanol = acidic.getMass("ethanol");
            System.out.println("[P36MultiChannelDataTest] fermentation pH=" + ph
                    + ": ethanol=" + ethanol + " g, lactic acid=" + acidic.getMass("lactic_acid") + " g");
            assertTrue(ethanol > 1.0, "the alcoholic fermentation channel must run at pH ~4.5");
            assertTrue(acidic.getMass("lactic_acid") < 1.0e-6,
                    "the lactic acid channel requires pH 5.5-7.5");
            assertTrue(engine.getChannelCumulativeMol()
                            .containsKey("p36_glucose_fermentation_competition#ethanol"));
            assertFalse(engine.getChannelCumulativeMol()
                            .containsKey("p36_glucose_fermentation_competition#lactic"));
        }
        finally
        {
            ReactionRegistry.remove("p36_glucose_fermentation_competition");
        }
    }

    @Test
    void auditRejectsAChannelThatDoesNotConserveMass()
    {
        // registry-level negative control: a channel with a broken product side is rejected
        String json = """
                {
                  "id": "p36_bad_channel_probe",
                  "vessel_flags": ["REACTOR"],
                  "channels": [
                    {"id": "c1",
                     "inputs": [{"id": "toluene", "grams": 92.14}],
                     "outputs": [{"id": "nitrotoluene", "grams": 100.0}],
                     "kinetics": {"solver": "ode", "rate_constant_per_s": 0.01,
                       "activation_energy_kj_per_mol": 60, "orders": {"toluene": 1}}}
                  ]
                }
                """;
        Reaction parsed = ReactionRegistry.parse(
                JsonParser.parseString(json).getAsJsonObject());
        assertNull(parsed, "a channel that does not conserve mass must be rejected by the registry");
    }
}
