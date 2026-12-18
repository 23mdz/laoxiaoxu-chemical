package com.chemical.economy;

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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V18-04: the shipped product-demand table must stay tied to the recipes and
 * world effects that actually exist. These tests are deliberately independent
 * of the Python gate: the JUnit suite catches a hand edit to the JSON before a
 * build is shipped, and the Python gate catches malformed data with readable
 * paths.
 */
class ProductEconomyDataTest
{
    static final Set<String> ALL_CLASSES = Set.of(
            "construction", "consumable", "efficiency",
            "intermediate", "recyclable", "long_term");
    static final Set<String> ALL_CATEGORIES = Set.of(
            "material", "polymer", "agrochemical", "energy", "consumable");
    static final Set<String> ALLOWED_PATTERNS = Set.of(
            "per_use", "per_machine", "per_batch", "per_recycling_cycle", "continuous");
    static final Map<String, String> WORLD_EFFECTS = Map.of(
            "ammonium_nitrate_fertilizer",
            "right-click crop/soil: bone-meal growth over a 3x3 area (P5.1)",
            "dynamite",
            "right-click: 40-tick fuse -> ExplosionSafety blast, radius 4 requested (P5.2)",
            "medication",
            "right-click: ingest one 0.2 g caffeine tablet (DrugState dose, V1.3a)",
            "plastic_fuel",
            "furnace fuel: 1600 burn ticks (P3.7)");

    /** The 16 legacy products plus insulation and the V19 craftable medication. */
    static final Set<String> EXPECTED_PRODUCTS = Set.of(
            "polymer_sheet", "polymer_pipe", "polymer_adhesive", "polymer_grease",
            "polymer_coating", "synthetic_fiber", "filter_membrane", "plastic_fuel",
            "plastic_waste", "polystyrene_waste", "protective_coating",
            "polymer_insulation_block", "salt", "straw", "biomass",
            "ammonium_nitrate_fertilizer", "dynamite", "medication");

    // ------------------------------------------------------------------ helpers

    private static Path projectRoot()
    {
        Path direct = Path.of("").toAbsolutePath().normalize();
        if (Files.isRegularFile(direct.resolve("tools/verify.ps1"))) return direct;
        Path parent = direct.getParent();
        if (parent != null && Files.isRegularFile(parent.resolve("tools/verify.ps1")))
            return parent;
        throw new IllegalStateException("cannot locate project root from " + direct);
    }

    private static Path dataDir()
    {
        Path direct = projectRoot().resolve("src/main/resources/data/chemical");
        if (Files.isDirectory(direct)) return direct;
        throw new IllegalStateException("cannot locate data/chemical from " + projectRoot());
    }

    private static JsonObject relations()
    {
        return read(projectRoot().resolve(
                "src/main/resources/data/chemical/economy/product_relations.json")).getAsJsonObject();
    }

    private static Map<String, JsonObject> products()
    {
        Map<String, JsonObject> products = new LinkedHashMap<>();
        for (JsonElement element : relations().getAsJsonArray("products"))
        {
            JsonObject product = element.getAsJsonObject();
            products.put(product.get("id").getAsString(), product);
        }
        return products;
    }

    private static Map<String, JsonObject> routes()
    {
        Map<String, JsonObject> routes = new LinkedHashMap<>();
        for (JsonElement element : relations().getAsJsonArray("recycling_routes"))
        {
            JsonObject route = element.getAsJsonObject();
            routes.put(route.get("id").getAsString(), route);
        }
        return routes;
    }

    private static Map<String, JsonObject> recipes()
    {
        Map<String, JsonObject> recipes = new TreeMap<>();
        try (Stream<Path> files = Files.list(dataDir().resolve("recipes")))
        {
            files.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .forEach(path -> {
                        String name = path.getFileName().toString();
                        recipes.put(name.substring(0, name.length() - 5),
                                read(path).getAsJsonObject());
                    });
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot list recipes", e);
        }
        return recipes;
    }

    private static Map<String, List<String>> tags()
    {
        Map<String, List<String>> tags = new TreeMap<>();
        for (String namespace : List.of("chemical", "forge"))
        {
            Path directory = dataDir().getParent().resolve(namespace).resolve("tags/items");
            if (!Files.isDirectory(directory)) continue;
            try (Stream<Path> files = Files.walk(directory))
            {
                files.filter(path -> path.getFileName().toString().endsWith(".json"))
                        .sorted()
                        .forEach(path -> {
                            String relative = directory.relativize(path).toString()
                                    .replace('\\', '/');
                            String tagId = namespace + ":" + relative.substring(
                                    0, relative.length() - 5);
                            List<String> values = new ArrayList<>();
                            JsonObject object = read(path).getAsJsonObject();
                            JsonArray array = object.getAsJsonArray("values");
                            if (array != null)
                            {
                                for (JsonElement value : array)
                                {
                                    if (value.isJsonPrimitive())
                                        values.add(value.getAsString());
                                    else if (value.isJsonObject()
                                            && value.getAsJsonObject().has("id"))
                                        values.add(value.getAsJsonObject()
                                                .get("id").getAsString());
                                }
                            }
                            tags.put(tagId, values);
                        });
            }
            catch (Exception e)
            {
                throw new IllegalStateException("cannot list tags", e);
            }
        }
        return tags;
    }

    private static Set<String> resolveTag(String raw, Map<String, List<String>> tags,
                                          Set<String> seen)
    {
        String id = raw.startsWith("#") ? raw.substring(1) : raw;
        if (!seen.add(id)) return Set.of();
        try
        {
            List<String> values = tags.get(id);
            if (values == null) return Set.of();
            Set<String> members = new LinkedHashSet<>();
            for (String value : values)
            {
                if (value.startsWith("#"))
                    members.addAll(resolveTag(value, tags, seen));
                else if (value.startsWith("chemical:"))
                    members.add(value.substring("chemical:".length()));
            }
            return members;
        }
        finally
        {
            seen.remove(id);
        }
    }

    private static void collectIngredient(JsonElement element, Map<String, List<String>> tags,
                                          Set<String> items)
    {
        if (element == null || element.isJsonNull()) return;
        if (element.isJsonArray())
        {
            for (JsonElement child : element.getAsJsonArray())
                collectIngredient(child, tags, items);
            return;
        }
        if (!element.isJsonObject()) return;
        JsonObject object = element.getAsJsonObject();
        if (object.has("item") && object.get("item").isJsonPrimitive())
        {
            String item = object.get("item").getAsString();
            if (item.startsWith("chemical:"))
                items.add(item.substring("chemical:".length()));
        }
        if (object.has("tag") && object.get("tag").isJsonPrimitive())
            items.addAll(resolveTag(object.get("tag").getAsString(), tags,
                    new LinkedHashSet<>()));
        if (!object.has("item") && !object.has("tag"))
            for (Map.Entry<String, JsonElement> entry : object.entrySet())
                collectIngredient(entry.getValue(), tags, items);
    }

    private static Set<String> ingredientItems(JsonObject recipe, Map<String, List<String>> tags)
    {
        Set<String> items = new LinkedHashSet<>();
        collectIngredient(recipe.get("ingredients"), tags, items);
        collectIngredient(recipe.get("key"), tags, items);
        collectIngredient(recipe.get("ingredient"), tags, items);
        return items;
    }

    private static void collectResult(JsonElement element, Set<String> items)
    {
        if (element == null || element.isJsonNull()) return;
        if (element.isJsonArray())
        {
            for (JsonElement child : element.getAsJsonArray()) collectResult(child, items);
            return;
        }
        if (element.isJsonPrimitive())
        {
            String item = element.getAsString();
            if (item.startsWith("chemical:"))
                items.add(item.substring("chemical:".length()));
            return;
        }
        if (!element.isJsonObject()) return;
        JsonObject object = element.getAsJsonObject();
        if (object.has("item") && object.get("item").isJsonPrimitive())
        {
            String item = object.get("item").getAsString();
            if (item.startsWith("chemical:"))
                items.add(item.substring("chemical:".length()));
        }
    }

    private static Set<String> resultItems(JsonObject recipe)
    {
        Set<String> items = new LinkedHashSet<>();
        collectResult(recipe.get("result"), items);
        return items;
    }

    private static Set<String> strings(JsonObject object, String key)
    {
        Set<String> values = new LinkedHashSet<>();
        JsonElement element = object.get(key);
        if (element != null && element.isJsonArray())
            for (JsonElement value : element.getAsJsonArray())
                values.add(value.getAsString());
        return values;
    }

    private static Set<String> classes(JsonObject product)
    {
        return strings(product, "classes");
    }

    private static Set<String> objectIds(JsonObject object, String key)
    {
        Set<String> ids = new LinkedHashSet<>();
        JsonElement element = object.get(key);
        if (element != null && element.isJsonArray())
            for (JsonElement value : element.getAsJsonArray())
                ids.add(value.getAsJsonObject().get("id").getAsString());
        return ids;
    }

    private static Set<String> consumerRecipes(JsonObject product)
    {
        return strings(product.getAsJsonObject("use"), "recipe_consumers");
    }

    private static Set<String> productRoutes(JsonObject product)
    {
        return strings(product.getAsJsonObject("recycling"), "routes");
    }

    private static String textOrNull(JsonObject object, String key)
    {
        JsonElement element = object.get(key);
        return element == null || element.isJsonNull() ? null : element.getAsString();
    }

    private static JsonElement read(Path path)
    {
        try
        {
            return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }

    private static Map<String, Set<String>> actualRecipeConsumers()
    {
        Map<String, Set<String>> actual = new TreeMap<>();
        for (String id : EXPECTED_PRODUCTS) actual.put(id, new TreeSet<>());
        Map<String, List<String>> tags = tags();
        for (Map.Entry<String, JsonObject> recipe : recipes().entrySet())
            for (String item : ingredientItems(recipe.getValue(), tags))
                if (actual.containsKey(item))
                    actual.get(item).add(recipe.getKey());
        return actual;
    }

    private static Map<String, Set<String>> routeParticipants()
    {
        Map<String, Set<String>> participants = new HashMap<>();
        for (String id : EXPECTED_PRODUCTS) participants.put(id, new LinkedHashSet<>());
        for (Map.Entry<String, JsonObject> routeEntry : routes().entrySet())
        {
            JsonObject route = routeEntry.getValue();
            Set<String> ids = new LinkedHashSet<>();
            ids.addAll(strings(route, "source_products"));
            ids.addAll(strings(route, "returns_to"));
            for (JsonElement edge : route.getAsJsonArray("edges"))
            {
                ids.add(edge.getAsJsonObject().get("from").getAsString());
                ids.add(edge.getAsJsonObject().get("to").getAsString());
            }
            for (String id : ids)
                participants.computeIfAbsent(id, ignored -> new LinkedHashSet<>())
                        .add(routeEntry.getKey());
        }
        return participants;
    }

    // -------------------------------------------------------------------- tests

    @Test
    void metadataDeclaresEstimatedSchemaClassesAndCategories()
    {
        JsonObject root = relations();
        assertEquals(1, root.get("schema").getAsInt());
        assertEquals("product_relations", root.get("kind").getAsString());
        assertEquals("ESTIMATED", root.get("status").getAsString());
        assertTrue(root.get("source").getAsString().contains("ESTIMATED"));
        assertFalse(root.get("scope").getAsString().isBlank());
        assertEquals(ALL_CLASSES, objectIds(root, "classes"));
        assertEquals(ALL_CATEGORIES, objectIds(root, "categories"));
        for (JsonElement entry : root.getAsJsonArray("classes"))
        {
            assertFalse(entry.getAsJsonObject().get("label_zh").getAsString().isBlank());
            assertFalse(entry.getAsJsonObject().get("description").getAsString().isBlank());
        }
        for (JsonElement entry : root.getAsJsonArray("categories"))
        {
            assertFalse(entry.getAsJsonObject().get("label_zh").getAsString().isBlank());
            assertFalse(entry.getAsJsonObject().get("description").getAsString().isBlank());
        }
    }

    @Test
    void productSetIsExactlyTheSeventeenV18Products()
    {
        Map<String, JsonObject> products = products();
        assertEquals(EXPECTED_PRODUCTS, products.keySet());
        for (Map.Entry<String, JsonObject> entry : products.entrySet())
        {
            assertEquals("chemical:" + entry.getKey(),
                    entry.getValue().get("item").getAsString());
            assertEquals("ESTIMATED", entry.getValue().get("status").getAsString());
        }
    }

    @Test
    void eachProductHasExactlyTwoKnownDemandClasses()
    {
        for (Map.Entry<String, JsonObject> entry : products().entrySet())
        {
            Set<String> classes = classes(entry.getValue());
            assertEquals(2, classes.size(), entry.getKey() + " must carry exactly two classes");
            assertTrue(ALL_CLASSES.containsAll(classes),
                    entry.getKey() + " has an unknown class: " + classes);
        }
    }

    @Test
    void allSixDemandClassesAreUsed()
    {
        Set<String> used = new LinkedHashSet<>();
        for (JsonObject product : products().values()) used.addAll(classes(product));
        assertEquals(ALL_CLASSES, used);
    }

    @Test
    void eachOfTheFiveCategoriesHasAtLeastTwoProducts()
    {
        Map<String, Integer> counts = new TreeMap<>();
        for (JsonObject product : products().values())
            for (String category : strings(product, "categories"))
                counts.merge(category, 1, Integer::sum);
        assertEquals(ALL_CATEGORIES, counts.keySet());
        for (String category : ALL_CATEGORIES)
            assertTrue(counts.getOrDefault(category, 0) >= 2,
                    category + " needs at least two products, got " + counts.get(category));
    }

    @Test
    void productCategoriesAreKnownNonEmptyAndUnique()
    {
        for (Map.Entry<String, JsonObject> entry : products().entrySet())
        {
            JsonArray array = entry.getValue().getAsJsonArray("categories");
            assertNotNull(array);
            Set<String> categories = new LinkedHashSet<>();
            for (JsonElement category : array) categories.add(category.getAsString());
            assertFalse(categories.isEmpty(), entry.getKey() + " has no category");
            assertEquals(array.size(), categories.size(),
                    entry.getKey() + " repeats a category");
            assertTrue(ALL_CATEGORIES.containsAll(categories),
                    entry.getKey() + " has an unknown category: " + categories);
        }
    }

    @Test
    void declaredRecipeConsumersMatchTheShippedRecipeGraph()
    {
        Map<String, Set<String>> actual = actualRecipeConsumers();
        for (Map.Entry<String, JsonObject> entry : products().entrySet())
        {
            Set<String> declared = consumerRecipes(entry.getValue());
            assertEquals(actual.get(entry.getKey()), declared,
                    entry.getKey() + " consumer list is out of sync with recipes");
        }
    }

    @Test
    void everyProductHasUseDemandAndRecyclingFields()
    {
        for (Map.Entry<String, JsonObject> entry : products().entrySet())
        {
            String id = entry.getKey();
            JsonObject product = entry.getValue();
            assertTrue(product.has("use") && product.get("use").isJsonObject(), id + ".use");
            assertTrue(product.has("demand") && product.get("demand").isJsonObject(), id + ".demand");
            assertTrue(product.has("recycling") && product.get("recycling").isJsonObject(),
                    id + ".recycling");
            JsonObject demand = product.getAsJsonObject("demand");
            assertFalse(demand.get("who").getAsString().isBlank(), id + ".demand.who");
            assertFalse(demand.get("motivation").getAsString().isBlank(),
                    id + ".demand.motivation");
            JsonObject frequency = demand.getAsJsonObject("frequency");
            assertFalse(strings(frequency, "patterns").isEmpty(), id + ".frequency.patterns");
            assertFalse(frequency.get("detail").getAsString().isBlank(),
                    id + ".frequency.detail");
            JsonObject use = product.getAsJsonObject("use");
            assertTrue(use.has("recipe_consumers"), id + ".use.recipe_consumers");
            assertTrue(use.has("world_effect"), id + ".use.world_effect");
            assertTrue(product.getAsJsonObject("recycling").has("routes"),
                    id + ".recycling.routes");
            assertTrue(product.getAsJsonObject("recycling").has("disposition"),
                    id + ".recycling.disposition");
        }
    }

    @Test
    void singleUseRuleAndWorldEffectsMatchImplementedEffects()
    {
        for (Map.Entry<String, JsonObject> entry : products().entrySet())
        {
            String id = entry.getKey();
            JsonObject use = entry.getValue().getAsJsonObject("use");
            String declared = textOrNull(use, "world_effect");
            assertEquals(WORLD_EFFECTS.get(id), declared,
                    id + " world effect does not match the runtime table");
            if (declared == null)
                assertTrue(consumerRecipes(entry.getValue()).size() >= 2,
                        id + " is single-use without a world effect");
        }
    }

    @Test
    void frequencyPatternsAreValidAndConsumableProductsAreTruthful()
    {
        for (Map.Entry<String, JsonObject> entry : products().entrySet())
        {
            String id = entry.getKey();
            JsonObject frequency = entry.getValue().getAsJsonObject("demand")
                    .getAsJsonObject("frequency");
            Set<String> patterns = strings(frequency, "patterns");
            assertEquals(frequency.getAsJsonArray("patterns").size(), patterns.size(),
                    id + " repeats a frequency pattern");
            assertTrue(ALLOWED_PATTERNS.containsAll(patterns),
                    id + " has unknown frequency pattern: " + patterns);
            if (classes(entry.getValue()).contains("consumable"))
            {
                boolean recurring = patterns.stream().anyMatch(pattern ->
                        pattern.equals("per_use") || pattern.equals("per_batch")
                                || pattern.equals("continuous"));
                assertTrue(recurring, id + " is tagged consumable but has no recurring pattern");
            }
        }
    }

    @Test
    void recyclingHasAtLeastThreeRoutesAndOneClosedMaterialLoop()
    {
        Map<String, JsonObject> routes = routes();
        assertTrue(routes.size() >= 3, "need at least three recycling paths");
        boolean closed = false;
        for (Map.Entry<String, JsonObject> entry : routes.entrySet())
        {
            JsonObject route = entry.getValue();
            if (!"closed_material_loop".equals(route.get("kind").getAsString())) continue;
            closed = true;
            Set<String> sources = strings(route, "source_products");
            Set<String> returns = strings(route, "returns_to");
            Set<String> intersection = new LinkedHashSet<>(sources);
            intersection.retainAll(returns);
            assertFalse(intersection.isEmpty(),
                    entry.getKey() + " returns to a non-source product");
        }
        assertTrue(closed, "at least one recycling route must close the material loop");
    }

    @Test
    void routeEdgesMatchTheShippedRecipes()
    {
        Map<String, JsonObject> recipes = recipes();
        Map<String, List<String>> tags = tags();
        for (Map.Entry<String, JsonObject> routeEntry : routes().entrySet())
        {
            for (JsonElement edgeElement : routeEntry.getValue().getAsJsonArray("edges"))
            {
                JsonObject edge = edgeElement.getAsJsonObject();
                String recipeId = edge.get("recipe").getAsString();
                JsonObject recipe = recipes.get(recipeId);
                assertNotNull(recipe, routeEntry.getKey() + " references missing recipe " + recipeId);
                String from = edge.get("from").getAsString();
                String to = edge.get("to").getAsString();
                assertTrue(ingredientItems(recipe, tags).contains(from),
                        recipeId + " does not consume " + from);
                assertTrue(resultItems(recipe).contains(to),
                        recipeId + " does not produce " + to);
            }
        }
    }

    @Test
    void routeParticipantsAgreeWithProductRecyclingLists()
    {
        Map<String, Set<String>> expected = routeParticipants();
        for (Map.Entry<String, JsonObject> entry : products().entrySet())
        {
            assertEquals(expected.getOrDefault(entry.getKey(), Set.of()),
                    productRoutes(entry.getValue()),
                    entry.getKey() + " recycling.routes do not match route membership");
        }
    }

    @Test
    void recyclableClassMatchesRouteParticipation()
    {
        for (Map.Entry<String, JsonObject> entry : products().entrySet())
        {
            boolean recyclable = classes(entry.getValue()).contains("recyclable");
            boolean participates = !productRoutes(entry.getValue()).isEmpty();
            assertEquals(recyclable, participates,
                    entry.getKey() + " recyclable class and recycling.routes disagree");
        }
    }

    @Test
    void nonRecyclableProductsExplainTheirDisposition()
    {
        for (Map.Entry<String, JsonObject> entry : products().entrySet())
        {
            if (classes(entry.getValue()).contains("recyclable")) continue;
            JsonObject recycling = entry.getValue().getAsJsonObject("recycling");
            assertTrue(productRoutes(entry.getValue()).isEmpty(),
                    entry.getKey() + " is not recyclable but has routes");
            String disposition = textOrNull(recycling, "disposition");
            assertNotNull(disposition, entry.getKey() + " needs a recycling disposition");
            assertFalse(disposition.isBlank(),
                    entry.getKey() + " has a blank recycling disposition");
        }
    }

    @Test
    void productAuditScriptsAreWiredIntoVerify()
    {
        String verify;
        try
        {
            verify = Files.readString(projectRoot().resolve("tools/verify.ps1"),
                    StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read tools/verify.ps1", e);
        }
        assertTrue(verify.contains("audit_product_uses.py"));
        assertTrue(verify.contains("audit_product_economy.py"));
        assertTrue(verify.contains("PRODUCT-USE:"));
        assertTrue(verify.contains("PRODUCT-ECONOMY:"));
    }
}
