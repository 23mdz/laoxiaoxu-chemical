package com.chemical.neoforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * V20 P3: pure-Java reader for the migrated {@code neo/product_relations.json}.
 * The table is the V18-04 ESTIMATED product-use model (18 products) copied from
 * the 1.20.1 data pack unchanged; the command layer only formats these fields.
 */
public record NeoProductUse(
        String id,
        String item,
        List<String> categories,
        List<String> classes,
        String status,
        List<String> recipeConsumers,
        String worldEffect,
        String demandWho,
        List<String> demandPatterns,
        String demandDetail,
        String demandMotivation,
        List<String> recyclingRoutes,
        String disposition
)
{
    public NeoProductUse
    {
        categories = List.copyOf(categories == null ? List.of() : categories);
        classes = List.copyOf(classes == null ? List.of() : classes);
        recipeConsumers = List.copyOf(recipeConsumers == null ? List.of() : recipeConsumers);
        demandPatterns = List.copyOf(demandPatterns == null ? List.of() : demandPatterns);
        recyclingRoutes = List.copyOf(recyclingRoutes == null ? List.of() : recyclingRoutes);
        worldEffect = worldEffect == null ? "" : worldEffect;
        demandWho = demandWho == null ? "" : demandWho;
        demandDetail = demandDetail == null ? "" : demandDetail;
        demandMotivation = demandMotivation == null ? "" : demandMotivation;
        disposition = disposition == null ? "" : disposition;
        status = status == null ? "" : status;
        item = item == null ? "" : item;
    }

    public static List<NeoProductUse> parseAll(JsonObject root)
    {
        List<NeoProductUse> result = new ArrayList<>();
        JsonArray products = root == null ? null : root.getAsJsonArray("products");
        if (products == null) return List.of();
        for (JsonElement element : products)
        {
            if (!element.isJsonObject()) continue;
            JsonObject product = element.getAsJsonObject();
            String id = string(product, "id");
            if (id.isBlank()) continue;
            JsonObject use = object(product, "use");
            JsonObject demand = object(product, "demand");
            JsonObject frequency = use == null ? null : object(use, "frequency");
            if (frequency == null && demand != null) frequency = object(demand, "frequency");
            JsonObject recycling = object(product, "recycling");
            result.add(new NeoProductUse(
                    id,
                    string(product, "item"),
                    strings(product, "categories"),
                    strings(product, "classes"),
                    string(product, "status"),
                    use == null ? List.of() : strings(use, "recipe_consumers"),
                    use == null ? "" : string(use, "world_effect"),
                    demand == null ? "" : string(demand, "who"),
                    frequency == null ? List.of() : strings(frequency, "patterns"),
                    frequency == null ? "" : string(frequency, "detail"),
                    demand == null ? "" : string(demand, "motivation"),
                    recycling == null ? List.of() : strings(recycling, "routes"),
                    recycling == null ? "" : string(recycling, "disposition")
            ));
        }
        return List.copyOf(result);
    }

    private static JsonObject object(JsonObject o, String key)
    {
        JsonElement element = o == null ? null : o.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static List<String> strings(JsonObject o, String key)
    {
        JsonElement element = o == null ? null : o.get(key);
        if (element == null || !element.isJsonArray()) return List.of();
        List<String> result = new ArrayList<>();
        for (JsonElement item : element.getAsJsonArray())
            if (item.isJsonPrimitive()) result.add(item.getAsString());
        return result;
    }

    private static String string(JsonObject o, String key)
    {
        JsonElement element = o == null ? null : o.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }
}
