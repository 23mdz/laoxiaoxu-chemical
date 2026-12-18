package com.chemical.supply;

import com.chemical.chemistry.FormulaParser;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V19-02 supply-chain closure for the six substances named in the release
 * gate: ammonium nitrate, glyceryl tristearate, potassium nitrate, ethyl
 * acetate, acetone and polystyrene.
 *
 * <p>The test reads the shipped JSON directly (no Minecraft bootstrap) and
 * runs the same fixed-point shape as {@code tools/audit_v19_paths.py}: world
 * items ({@code rock_salt}, {@code sulfur}, {@code limestone}, {@code peat},
 * {@code straw}) and {@code water} are the roots; recipes contribute their
 * item and NBT-substance results when every chemical ingredient is reachable;
 * reactions contribute their outputs when inputs, catalysts and equipment are
 * reachable. Every new reaction is also checked for mass and element
 * conservation.</p>
 */
class V19SupplyReachabilityTest
{
    private static final Pattern NBT_SUBSTANCE = Pattern.compile("id:\\s*\"([a-z0-9_]+)\"");
    private static final Set<String> WORLD_ITEMS = Set.of(
            "chemical:rock_salt", "chemical:sulfur", "chemical:limestone",
            "chemical:peat", "chemical:straw");
    private static final Set<String> BASE_SUBSTANCES = Set.of("water");
    private static final Set<String> TARGET_SUBSTANCES = Set.of(
            "ammonium_nitrate", "glyceryl_tristearate", "potassium_nitrate",
            "ethyl_acetate", "acetone", "polystyrene");
    private static final Set<String> DEPENDENT_ITEMS = Set.of(
            "chemical:dynamite", "chemical:polymer_coating", "chemical:polymer_grease",
            "chemical:protective_coating", "chemical:flash_drum", "chemical:heat_exchanger");

    // ------------------------------------------------------------------
    // conservation and shape of the new supply reactions
    // ------------------------------------------------------------------

    @Test
    void newSupplyReactionsAreOdeAndConserveMassAndElements()
    {
        Map<String, SubstanceInfo> substances = substances();
        JsonArray reactions = supplyReactions();
        assertEquals(9, reactions.size(), "v19_supply ships nine new ODE reactions");
        for (JsonElement element : reactions)
        {
            JsonObject reaction = element.getAsJsonObject();
            String id = reaction.get("id").getAsString();
            JsonObject kinetics = reaction.getAsJsonObject("kinetics");
            assertNotNull(kinetics, id + " needs ODE kinetics");
            assertEquals("ode", kinetics.get("solver").getAsString(), id + " must use the ODE solver");
            assertTrue(kinetics.get("rate_constant_per_s").getAsDouble() > 0, id + " rate constant");
            assertTrue(kinetics.get("activation_energy_kj_per_mol").getAsDouble() > 0, id + " activation energy");
            assertTrue(reaction.has("enthalpy_kj_per_mol"), id + " needs an enthalpy");
            assertTrue(reaction.getAsJsonArray("outputs").size() > 0, id + " must have outputs");

            JsonArray inputs = reaction.getAsJsonArray("inputs");
            JsonArray outputs = reaction.getAsJsonArray("outputs");
            Set<String> ids = new LinkedHashSet<>();
            for (JsonElement input : inputs) ids.add(input.getAsJsonObject().get("id").getAsString());
            for (JsonElement output : outputs) ids.add(output.getAsJsonObject().get("id").getAsString());
            if (reaction.has("catalysts"))
                for (JsonElement catalyst : reaction.getAsJsonArray("catalysts"))
                    ids.add(catalyst.getAsJsonObject().get("id").getAsString());
            for (String substanceId : ids)
                assertTrue(substances.containsKey(substanceId), id + " references unknown substance " + substanceId);

            double[] inMass = {0.0};
            double[] outMass = {0.0};
            Map<String, Double> inAtoms = new HashMap<>();
            Map<String, Double> outAtoms = new HashMap<>();
            collect(inAtoms, inMass, inputs, substances);
            collect(outAtoms, outMass, outputs, substances);
            double massScale = Math.max(Math.max(inMass[0], outMass[0]), 1e-9);
            assertTrue(Math.abs(inMass[0] - outMass[0]) / massScale <= 0.01,
                    id + ": mass not conserved (" + inMass[0] + " g in, " + outMass[0] + " g out)");
            Set<String> elements = new LinkedHashSet<>(inAtoms.keySet());
            elements.addAll(outAtoms.keySet());
            for (String elementSymbol : elements)
            {
                double left = inAtoms.getOrDefault(elementSymbol, 0.0);
                double right = outAtoms.getOrDefault(elementSymbol, 0.0);
                double scale = Math.max(Math.max(left, right), 1e-9);
                assertTrue(Math.abs(left - right) / scale <= 0.02,
                        id + ": element " + elementSymbol + " not conserved (" + left + " vs " + right + " mol)");
            }
        }
    }

    @Test
    void everyNewSupplyReactionDeclaresEstimatedProvenance()
    {
        for (JsonElement element : supplyReactions())
        {
            JsonObject reaction = element.getAsJsonObject();
            String id = reaction.get("id").getAsString();
            assertTrue(reaction.has("provenance"), id + " must carry provenance");
            JsonObject provenance = reaction.getAsJsonObject("provenance");
            assertEquals("ESTIMATED", provenance.get("confidence").getAsString(), id + " must be marked ESTIMATED");
            assertFalse(provenance.get("source").getAsString().isBlank(), id + " needs a source note");
        }
    }

    // ------------------------------------------------------------------
    // reachability of the six substances and their dependent products
    // ------------------------------------------------------------------

    @Test
    void sixTargetSubstancesAreReachableInSurvivalClosure()
    {
        Reachability reach = reachable();
        for (String target : TARGET_SUBSTANCES)
            assertTrue(reach.substances().contains(target), "substance not reachable: " + target);
    }

    @Test
    void dependentProductsAreReachableInSurvivalClosure()
    {
        Reachability reach = reachable();
        for (String item : DEPENDENT_ITEMS)
            assertTrue(reach.items().contains(item), "craftable product not reachable: " + item);
    }

    @Test
    void ethylAcetateStillUsesTheExistingEsterificationAfterAcetification()
    {
        Reachability reach = reachable();
        Map<String, JsonObject> reactions = reactionsById();
        JsonObject acetification = reactions.get("ethanol_acetification");
        assertNotNull(acetification, "missing ethanol_acetification");
        assertTrue(outputs(acetification).contains("acetic_acid"), "acetification must make acetic acid");
        JsonObject esterification = reactions.get("esterification");
        assertNotNull(esterification, "existing esterification must stay in place");
        assertTrue(inputs(esterification).contains("acetic_acid") && inputs(esterification).contains("ethanol"));
        assertTrue(outputs(esterification).contains("ethyl_acetate"));
        assertTrue(reach.substances().contains("acetic_acid"), "acetic acid must be reachable");
        assertTrue(reach.substances().contains("ethyl_acetate"), "ethyl acetate must be reachable");
    }

    @Test
    void nitrogenChainRunsFromAirCaptureToAmmoniumNitrateAndPotassiumNitrate()
    {
        Reachability reach = reachable();
        Map<String, JsonObject> reactions = reactionsById();
        for (String id : List.of("ammonia_synthesis", "ammonia_oxidation",
                "nitric_oxide_oxidation", "ammonium_nitrate_neutralization"))
            assertNotNull(reactions.get(id), "missing nitrogen-chain reaction " + id);
        assertTrue(outputs(reactions.get("ammonia_synthesis")).contains("ammonia"));
        assertTrue(outputs(reactions.get("ammonia_oxidation")).contains("nitric_oxide"));
        assertTrue(outputs(reactions.get("nitric_oxide_oxidation")).contains("nitrogen_dioxide"));
        assertTrue(outputs(reactions.get("ammonium_nitrate_neutralization")).contains("ammonium_nitrate"));
        assertNotNull(reactions.get("nitrogen_dioxide_water"), "existing nitric acid hydrate step must stay");
        assertTrue(outputs(reactions.get("nitrogen_dioxide_water")).contains("nitric_acid"));

        for (String id : List.of("nitrogen_from_air", "potash_nitrate", "iron_powder"))
        {
            JsonObject recipe = recipe(id);
            assertNotNull(recipe, "missing recipe " + id);
            assertTrue(resultSubstances(recipe).size() > 0, id + " must produce a substance");
        }
        assertTrue(resultSubstances(recipe("nitrogen_from_air")).contains("nitrogen"));
        assertTrue(resultSubstances(recipe("potash_nitrate")).contains("potassium_nitrate"));
        assertTrue(resultSubstances(recipe("iron_powder")).contains("iron"));
        assertTrue(reach.substances().contains("ammonium_nitrate"));
        assertTrue(reach.substances().contains("potassium_nitrate"));
    }

    @Test
    void acetoneChainRunsFromSeedOilThroughGlycerinPropeneAndIsopropanol()
    {
        Reachability reach = reachable();
        Map<String, JsonObject> reactions = reactionsById();
        for (String id : List.of("fat_hydrogenation", "glycerin_to_propene", "propene_hydration"))
            assertNotNull(reactions.get(id), "missing acetone-chain reaction " + id);
        assertTrue(outputs(reactions.get("glycerin_to_propene")).contains("propene"));
        assertTrue(outputs(reactions.get("propene_hydration")).contains("isopropanol"));
        JsonObject oxidation = reactions.get("isopropanol_oxidation");
        assertNotNull(oxidation, "existing isopropanol oxidation must stay");
        assertTrue(inputs(oxidation).contains("isopropanol") && outputs(oxidation).contains("acetone"));
        assertTrue(resultSubstances(recipe("seed_oil_press")).contains("vegetable_oil"));
        assertNotNull(recipe("copper_powder"), "copper catalyst source recipe");
        assertTrue(resultSubstances(recipe("copper_powder")).contains("copper"));
        assertTrue(reach.substances().contains("acetone"));
    }

    @Test
    void polystyreneChainRunsFromCoalTarFractionThroughEthylbenzeneAndStyrene()
    {
        Reachability reach = reachable();
        Map<String, JsonObject> reactions = reactionsById();
        JsonObject ethylation = reactions.get("benzene_ethylation");
        assertNotNull(ethylation, "missing benzene_ethylation");
        assertTrue(inputs(ethylation).contains("benzene") && inputs(ethylation).contains("ethene"));
        assertTrue(outputs(ethylation).contains("ethylbenzene"));
        JsonObject dehydrogenation = reactions.get("ethylbenzene_dehydrogenation");
        assertNotNull(dehydrogenation, "existing ethylbenzene dehydrogenation must stay");
        assertTrue(outputs(dehydrogenation).contains("styrene"));
        JsonObject polymerisation = reactions.get("styrene_polymerisation");
        assertNotNull(polymerisation, "existing styrene polymerisation must stay");
        assertTrue(outputs(polymerisation).contains("polystyrene"));
        for (String id : List.of("coal_tar_benzene", "coal_tar_toluene"))
        {
            JsonObject recipe = recipe(id);
            assertNotNull(recipe, "missing recipe " + id);
            assertTrue(resultSubstances(recipe).size() > 0, id + " must produce a substance");
        }
        assertTrue(resultSubstances(recipe("coal_tar_benzene")).contains("benzene"));
        assertTrue(resultSubstances(recipe("coal_tar_toluene")).contains("toluene"));

        // The existing dehydrogenation used to finish at 0.8 assay while
        // polymerisation demanded 0.85. The V19-02 data raises it to 0.9 so
        // the new benzene supply can actually be consumed without a hidden
        // purification dead end.
        double styreneOut = outputPurity(dehydrogenation, "styrene");
        double polymerisationIn = inputMinPurity(polymerisation, "styrene");
        assertTrue(styreneOut >= polymerisationIn,
                "styrene assay " + styreneOut + " must satisfy polymerisation gate " + polymerisationIn);
        assertTrue(reach.substances().contains("polystyrene"));
    }

    @Test
    void glycerylTristearateChainFeedsPolymerGreaseAndFatSaponification()
    {
        Reachability reach = reachable();
        Map<String, JsonObject> reactions = reactionsById();
        JsonObject hydrogenation = reactions.get("fat_hydrogenation");
        assertNotNull(hydrogenation, "missing fat_hydrogenation");
        assertTrue(inputs(hydrogenation).contains("vegetable_oil") && inputs(hydrogenation).contains("hydrogen"));
        assertTrue(outputs(hydrogenation).contains("glyceryl_tristearate"));
        JsonObject saponification = reactions.get("fat_saponification");
        assertNotNull(saponification, "existing fat saponification must stay");
        assertTrue(inputs(saponification).contains("glyceryl_tristearate"));
        assertTrue(outputs(saponification).contains("glycerin"));
        assertTrue(reach.substances().contains("glyceryl_tristearate"));
        assertTrue(reach.substances().contains("glycerin"));
        assertNotNull(recipe("polymer_grease"), "existing polymer grease recipe must stay");
    }

    // ------------------------------------------------------------------
    // JSON readers
    // ------------------------------------------------------------------

    private record SubstanceInfo(String formula, double molarMass, Map<String, Integer> elements) {}

    private record RecipeData(Set<String> chemicalItems, Set<String> substances, Set<String> chemicalTags,
                              Set<String> resultItems, Set<String> resultSubstances) {}

    private record ReactionData(Set<String> inputs, Set<String> catalysts, Set<String> outputs,
                                Set<String> equipment) {}

    private record Reachability(Set<String> items, Set<String> substances) {}

    private static void collect(Map<String, Double> atoms, double[] mass, JsonArray amounts,
                                Map<String, SubstanceInfo> substances)
    {
        for (JsonElement element : amounts)
        {
            JsonObject amount = element.getAsJsonObject();
            String id = amount.get("id").getAsString();
            double grams = amount.get("grams").getAsDouble();
            mass[0] += grams;
            SubstanceInfo info = substances.get(id);
            assertNotNull(info, "unknown substance " + id);
            assertFalse(info.elements().isEmpty(), "no parsed formula for " + id);
            double moles = grams / info.molarMass();
            for (Map.Entry<String, Integer> atom : info.elements().entrySet())
                atoms.merge(atom.getKey(), atom.getValue() * moles, Double::sum);
        }
    }

    private static JsonArray supplyReactions()
    {
        Path file = dataDir().resolve("reactions").resolve("v19_supply.json");
        assertTrue(Files.isRegularFile(file), "missing " + file);
        try
        {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            return root.getAsJsonArray("reactions");
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    private static Map<String, SubstanceInfo> substances()
    {
        Map<String, SubstanceInfo> out = new LinkedHashMap<>();
        Path directory = dataDir().resolve("substances");
        try (Stream<Path> files = Files.list(directory))
        {
            for (Path file : files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList())
            {
                JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
                JsonArray array = root.isJsonArray() ? root.getAsJsonArray()
                        : root.getAsJsonObject().getAsJsonArray("substances");
                if (array == null) continue;
                for (JsonElement element : array)
                {
                    JsonObject object = element.getAsJsonObject();
                    String id = object.get("id").getAsString();
                    String formula = object.get("formula").getAsString();
                    FormulaParser.Composition composition = null;
                    try
                    {
                        composition = FormulaParser.parse(formula);
                    }
                    catch (IllegalArgumentException ignored)
                    {
                        // The shared element table has no entry for some
                        // shipped formulas (e.g. Cs). Reachability still reads
                        // those ids; only the reactions under test need a
                        // parsed element composition.
                    }
                    double molarMass = object.has("molar_mass")
                            ? object.get("molar_mass").getAsDouble()
                            : composition != null ? composition.molarMass() : 0.0;
                    out.put(id, new SubstanceInfo(formula, molarMass,
                            composition != null ? composition.elements() : Map.of()));
                }
            }
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read substances", e);
        }
        return out;
    }

    private static JsonObject recipe(String id)
    {
        Path file = dataDir().resolve("recipes").resolve(id + ".json");
        if (!Files.isRegularFile(file)) return null;
        try
        {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    private static Set<String> resultSubstances(JsonObject recipe)
    {
        Set<String> out = new LinkedHashSet<>();
        collectResult(recipe.has("result") ? recipe.get("result") : null, new HashSet<>(), out);
        return out;
    }

    private static List<RecipeData> recipes()
    {
        List<RecipeData> out = new ArrayList<>();
        Path directory = dataDir().resolve("recipes");
        try (Stream<Path> files = Files.list(directory))
        {
            for (Path file : files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList())
            {
                JsonObject recipe = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                Set<String> items = new LinkedHashSet<>();
                Set<String> substances = new LinkedHashSet<>();
                Set<String> tags = new LinkedHashSet<>();
                if (recipe.has("ingredients"))
                    collectIngredient(recipe.get("ingredients"), items, substances, tags);
                if (recipe.has("key"))
                    for (Map.Entry<String, JsonElement> entry : recipe.getAsJsonObject("key").entrySet())
                        collectIngredient(entry.getValue(), items, substances, tags);
                if (recipe.has("ingredient"))
                    collectIngredient(recipe.get("ingredient"), items, substances, tags);
                Set<String> resultItems = new LinkedHashSet<>();
                Set<String> resultSubstances = new LinkedHashSet<>();
                collectResult(recipe.has("result") ? recipe.get("result") : null, resultItems, resultSubstances);
                out.add(new RecipeData(items, substances, tags, resultItems, resultSubstances));
            }
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read recipes", e);
        }
        return out;
    }

    private static void collectIngredient(JsonElement element, Set<String> items,
                                          Set<String> substances, Set<String> tags)
    {
        if (element == null || element.isJsonNull()) return;
        if (element.isJsonArray())
        {
            for (JsonElement child : element.getAsJsonArray())
                collectIngredient(child, items, substances, tags);
            return;
        }
        if (!element.isJsonObject()) return;
        JsonObject object = element.getAsJsonObject();
        String type = object.has("type") ? object.get("type").getAsString() : "";
        if ("chemical:substance".equals(type))
        {
            if (object.has("substance")) substances.add(object.get("substance").getAsString());
            return;
        }
        if (object.has("item"))
        {
            String item = object.get("item").getAsString();
            if (item.startsWith("chemical:")) items.add(item);
            return;
        }
        if (object.has("tag"))
        {
            String tag = object.get("tag").getAsString();
            if (tag.startsWith("chemical:")) tags.add(tag);
        }
    }

    private static void collectResult(JsonElement result, Set<String> items, Set<String> substances)
    {
        if (result == null || result.isJsonNull()) return;
        if (result.isJsonPrimitive())
        {
            String item = result.getAsString();
            if (item.startsWith("chemical:")) items.add(item);
            return;
        }
        if (!result.isJsonObject()) return;
        JsonObject object = result.getAsJsonObject();
        if (object.has("item"))
        {
            String item = object.get("item").getAsString();
            if (item.startsWith("chemical:")) items.add(item);
        }
        if (object.has("nbt"))
        {
            Matcher matcher = NBT_SUBSTANCE.matcher(object.get("nbt").getAsString());
            while (matcher.find()) substances.add(matcher.group(1));
        }
    }

    private static Map<String, Set<String>> tagMembers()
    {
        Map<String, List<String>> raw = new LinkedHashMap<>();
        Path directory = dataDir().resolve("tags").resolve("items");
        if (Files.isDirectory(directory))
        {
            try (Stream<Path> files = Files.walk(directory))
            {
                for (Path file : files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList())
                {
                    String relative = directory.relativize(file).toString().replace('\\', '/');
                    String tag = "chemical:" + relative.substring(0, relative.length() - ".json".length());
                    JsonObject object = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                            .getAsJsonObject();
                    List<String> values = new ArrayList<>();
                    if (object.has("values"))
                        for (JsonElement value : object.getAsJsonArray("values"))
                        {
                            if (value.isJsonPrimitive()) values.add(value.getAsString());
                            else if (value.isJsonObject() && value.getAsJsonObject().has("id"))
                                values.add(value.getAsJsonObject().get("id").getAsString());
                        }
                    raw.put(tag, values);
                }
            }
            catch (Exception e)
            {
                throw new IllegalStateException("cannot read item tags", e);
            }
        }
        Map<String, Set<String>> resolved = new LinkedHashMap<>();
        for (String tag : raw.keySet()) resolveTag(tag, raw, resolved, new HashSet<>());
        return resolved;
    }

    private static void resolveTag(String tag, Map<String, List<String>> raw,
                                   Map<String, Set<String>> resolved, Set<String> seen)
    {
        if (resolved.containsKey(tag)) return;
        if (!raw.containsKey(tag) || !seen.add(tag))
        {
            resolved.putIfAbsent(tag, Set.of());
            return;
        }
        Set<String> members = new LinkedHashSet<>();
        for (String value : raw.get(tag))
        {
            if (value.startsWith("#"))
            {
                String nested = value.substring(1);
                resolveTag(nested, raw, resolved, seen);
                members.addAll(resolved.getOrDefault(nested, Set.of()));
            }
            else members.add(value);
        }
        resolved.put(tag, members);
    }

    private static Map<String, JsonObject> reactionsById()
    {
        Map<String, JsonObject> out = new LinkedHashMap<>();
        Path directory = dataDir().resolve("reactions");
        try (Stream<Path> files = Files.list(directory))
        {
            for (Path file : files.filter(p -> p.getFileName().toString().endsWith(".json"))
                    .filter(p -> !p.getFileName().toString().equals("template_conditions.json"))
                    .sorted().toList())
            {
                JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
                JsonArray array = root.isJsonArray() ? root.getAsJsonArray()
                        : root.isJsonObject() && root.getAsJsonObject().has("reactions")
                        ? root.getAsJsonObject().getAsJsonArray("reactions") : null;
                if (array == null) continue;
                for (JsonElement element : array)
                {
                    JsonObject reaction = element.getAsJsonObject();
                    out.put(reaction.get("id").getAsString(), reaction);
                }
            }
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read reactions", e);
        }
        return out;
    }

    private static List<ReactionData> reactions()
    {
        List<ReactionData> out = new ArrayList<>();
        for (JsonObject reaction : reactionsById().values())
        {
            if (reaction.has("channels")) continue;
            String op = reaction.has("op") ? reaction.get("op").getAsString() : "none";
            if (!"none".equalsIgnoreCase(op)) continue;
            Set<String> inputs = ids(reaction.has("inputs") ? reaction.getAsJsonArray("inputs") : null);
            Set<String> catalysts = ids(reaction.has("catalysts") ? reaction.getAsJsonArray("catalysts") : null);
            Set<String> outputs = ids(reaction.has("outputs") ? reaction.getAsJsonArray("outputs") : null);
            out.add(new ReactionData(inputs, catalysts, outputs, equipment(reaction)));
        }
        return out;
    }

    private static Set<String> ids(JsonArray array)
    {
        Set<String> out = new LinkedHashSet<>();
        if (array != null)
            for (JsonElement element : array)
                if (element.isJsonObject() && element.getAsJsonObject().has("id"))
                    out.add(element.getAsJsonObject().get("id").getAsString());
        return out;
    }

    private static Set<String> equipment(JsonObject reaction)
    {
        Set<String> out = new LinkedHashSet<>();
        if (reaction.has("vessel_flags"))
            for (JsonElement flag : reaction.getAsJsonArray("vessel_flags"))
            {
                switch (flag.getAsString().toUpperCase(java.util.Locale.ROOT))
                {
                    case "REACTOR" -> out.add("chemical:flask");
                    case "MIXES" -> out.add("chemical:magnetic_stirrer");
                    case "DISTILLS" -> { out.add("chemical:distilling_head"); out.add("chemical:fractionating_column"); out.add("chemical:condenser"); }
                    case "CONDENSES" -> out.add("chemical:condenser");
                    case "DRIES" -> out.add("chemical:drying_tube");
                    case "EVAPORATES" -> out.add("chemical:dish");
                    case "FILTERS" -> { out.add("chemical:filter"); out.add("chemical:funnel"); }
                    case "SEPARATES" -> out.add("chemical:separating_funnel");
                    case "ELECTROLYSES" -> out.add("chemical:electrolysis_cell");
                    default -> out.add("chemical:" + flag.getAsString().toLowerCase(java.util.Locale.ROOT));
                }
            }
        double minTemperature = reaction.has("min_temperature")
                ? reaction.get("min_temperature").getAsDouble() : 20.0;
        boolean requiresHeat = reaction.has("requires_heat") && reaction.get("requires_heat").getAsBoolean();
        if (minTemperature > 20.0 || requiresHeat) out.add("chemical:heating_mantle");
        if (reaction.has("max_temperature") && reaction.get("max_temperature").getAsDouble() < 20.0)
            out.add("chemical:cooling_jacket");
        if (reaction.has("min_pressure") && reaction.get("min_pressure").getAsDouble() > 101.0)
            out.add("chemical:compressor");
        if (reaction.has("max_pressure") && reaction.get("max_pressure").getAsDouble() < 101.0)
            out.add("chemical:pump");
        return out;
    }

    private static Reachability reachable()
    {
        List<RecipeData> recipes = recipes();
        List<ReactionData> reactions = reactions();
        Map<String, Set<String>> tags = tagMembers();
        Set<String> items = new HashSet<>(WORLD_ITEMS);
        Set<String> substances = new HashSet<>(BASE_SUBSTANCES);
        boolean changed = true;
        while (changed)
        {
            changed = false;
            for (RecipeData recipe : recipes)
            {
                boolean ready = true;
                for (String item : recipe.chemicalItems())
                    if (!items.contains(item)) { ready = false; break; }
                if (ready)
                    for (String substance : recipe.substances())
                        if (!substances.contains(substance)) { ready = false; break; }
                if (ready)
                    for (String tag : recipe.chemicalTags())
                    {
                        Set<String> members = tags.getOrDefault(tag, Set.of());
                        if (members.isEmpty()) { ready = false; break; }
                        for (String member : members)
                            if (member.startsWith("chemical:") && !items.contains(member))
                            { ready = false; break; }
                        if (!ready) break;
                    }
                if (!ready) continue;
                for (String item : recipe.resultItems())
                    if (item.startsWith("chemical:") && items.add(item)) changed = true;
                for (String substance : recipe.resultSubstances())
                    if (substances.add(substance)) changed = true;
            }
            for (ReactionData reaction : reactions)
            {
                if (!substances.containsAll(reaction.inputs())) continue;
                if (!substances.containsAll(reaction.catalysts())) continue;
                if (!items.containsAll(reaction.equipment())) continue;
                for (String output : reaction.outputs())
                    if (substances.add(output)) changed = true;
            }
        }
        return new Reachability(items, substances);
    }

    private static Set<String> inputs(JsonObject reaction)
    {
        return ids(reaction.has("inputs") ? reaction.getAsJsonArray("inputs") : null);
    }

    private static Set<String> outputs(JsonObject reaction)
    {
        return ids(reaction.has("outputs") ? reaction.getAsJsonArray("outputs") : null);
    }

    private static double outputPurity(JsonObject reaction, String substance)
    {
        for (JsonElement element : reaction.getAsJsonArray("outputs"))
        {
            JsonObject output = element.getAsJsonObject();
            if (output.get("id").getAsString().equals(substance))
                return output.has("purity") ? output.get("purity").getAsDouble() : 1.0;
        }
        throw new AssertionError("no output " + substance);
    }

    private static double inputMinPurity(JsonObject reaction, String substance)
    {
        for (JsonElement element : reaction.getAsJsonArray("inputs"))
        {
            JsonObject input = element.getAsJsonObject();
            if (input.get("id").getAsString().equals(substance))
                return input.has("min_purity") ? input.get("min_purity").getAsDouble() : 0.0;
        }
        throw new AssertionError("no input " + substance);
    }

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
}
