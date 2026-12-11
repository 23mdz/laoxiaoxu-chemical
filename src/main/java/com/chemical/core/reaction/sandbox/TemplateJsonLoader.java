package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Strict Gson loader for generic sandbox template documents.
 *
 * <p>Document shape:</p>
 * <pre>{@code
 * {
 *   "schema": 1,
 *   "templates": [
 *     {
 *       "id": "acid_base_demo",
 *       "family": "ACID_BASE",
 *       "slots": [
 *         {"key": "acid", "role": "REACTANT", "capabilities": ["ACID"], "stoichiometry": 1.0}
 *       ],
 *       "products": [
 *         {"species": "demo_salt", "stoichiometry": 1.0}
 *       ]
 *     }
 *   ]
 * }
 * }</pre>
 *
 * <p>Every malformed entry fails with {@link IllegalArgumentException} that
 * carries the JSON path: an unknown family/role/capability, a blank key, a
 * duplicate template id, a duplicate slot key, a duplicate product species or a
 * non-positive stoichiometry. The loader never repairs data and never guesses a
 * capability for a species.</p>
 */
public final class TemplateJsonLoader
{
    private static final int SCHEMA_VERSION = 1;

    private TemplateJsonLoader()
    {
    }

    /** Parses one template document. */
    public static List<ReactionTemplate> parse(String json)
    {
        return parse(json, "templates.json");
    }

    /** Parses one UTF-8 template file. */
    public static List<ReactionTemplate> parseFile(Path file) throws IOException
    {
        if (file == null)
            throw new IllegalArgumentException("template JSON file is required");
        return parse(Files.readString(file, StandardCharsets.UTF_8), file.toString());
    }

    private static List<ReactionTemplate> parse(String json, String sourceName)
    {
        String where = sourceName == null || sourceName.isBlank() ? "template data" : sourceName;
        if (json == null || json.isBlank())
            throw new IllegalArgumentException(where + ": template JSON is empty");

        JsonElement root;
        try
        {
            root = JsonParser.parseString(json);
        }
        catch (JsonParseException e)
        {
            throw new IllegalArgumentException(where + ": invalid JSON: " + e.getMessage(), e);
        }
        if (root == null || !root.isJsonObject())
            throw new IllegalArgumentException(where + ": expected a JSON object with a 'templates' array");
        JsonObject document = root.getAsJsonObject();
        if (document.has("schema"))
        {
            int schema = requireInt(document, "schema", where);
            if (schema != SCHEMA_VERSION)
                throw new IllegalArgumentException(where + ": unsupported schema " + schema);
        }

        JsonArray entries = requireArray(document, "templates", where);
        List<ReactionTemplate> templates = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        for (int index = 0; index < entries.size(); index++)
        {
            String templateWhere = where + "[" + index + "]";
            ReactionTemplate template = parseTemplate(entries.get(index), templateWhere);
            if (!ids.add(template.id()))
                throw new IllegalArgumentException(templateWhere + ": duplicate template id '" + template.id() + "'");
            templates.add(template);
        }
        return List.copyOf(templates);
    }

    private static ReactionTemplate parseTemplate(JsonElement element, String where)
    {
        JsonObject object = requireObject(element, where);
        String id = requireString(object, "id", where);
        TemplateFamily family = parseFamily(requireString(object, "family", where), where);

        JsonArray slotEntries = requireArray(object, "slots", where);
        if (slotEntries.size() == 0)
            throw new IllegalArgumentException(where + ": template '" + id + "' declares no slots");
        List<ReactionTemplate.Slot> slots = new ArrayList<>();
        Set<String> slotKeys = new LinkedHashSet<>();
        for (int index = 0; index < slotEntries.size(); index++)
        {
            String slotWhere = where + ".slots[" + index + "]";
            JsonObject slotObject = requireObject(slotEntries.get(index), slotWhere);
            String key = requireString(slotObject, "key", slotWhere);
            if (!slotKeys.add(key))
                throw new IllegalArgumentException(slotWhere + ": duplicate slot key '" + key
                        + "' in template '" + id + "'");
            SpeciesRole role = parseRole(requireString(slotObject, "role", slotWhere), slotWhere);
            Set<SpeciesCapability> capabilities = parseCapabilities(slotObject.get("capabilities"), slotWhere);
            double stoichiometry = requireFinite(slotObject, "stoichiometry", slotWhere);
            if (stoichiometry <= 0.0)
                throw new IllegalArgumentException(slotWhere + ": stoichiometry must be positive, got "
                        + stoichiometry);
            try
            {
                slots.add(new ReactionTemplate.Slot(key, role, capabilities, stoichiometry));
            }
            catch (IllegalArgumentException e)
            {
                throw new IllegalArgumentException(slotWhere + ": " + e.getMessage(), e);
            }
        }

        JsonArray productEntries = requireArray(object, "products", where);
        if (productEntries.size() == 0)
            throw new IllegalArgumentException(where + ": template '" + id + "' declares no products");
        Map<SpeciesId, Double> products = new LinkedHashMap<>();
        for (int index = 0; index < productEntries.size(); index++)
        {
            String productWhere = where + ".products[" + index + "]";
            JsonObject productObject = requireObject(productEntries.get(index), productWhere);
            SpeciesId species = new SpeciesId(requireString(productObject, "species", productWhere));
            double stoichiometry = requireFinite(productObject, "stoichiometry", productWhere);
            if (stoichiometry <= 0.0)
                throw new IllegalArgumentException(productWhere + ": stoichiometry must be positive, got "
                        + stoichiometry);
            if (products.putIfAbsent(species, stoichiometry) != null)
                throw new IllegalArgumentException(productWhere + ": duplicate product species '"
                        + species + "' in template '" + id + "'");
        }

        try
        {
            return new JsonReactionTemplate(id, family, slots, products);
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static TemplateFamily parseFamily(String text, String where)
    {
        try
        {
            return TemplateFamily.valueOf(text.trim().toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": unknown family '" + text + "'", e);
        }
    }

    private static SpeciesRole parseRole(String text, String where)
    {
        try
        {
            return SpeciesRole.valueOf(text.trim().toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": unknown role '" + text
                    + "' (expected REACTANT or CATALYST)", e);
        }
    }

    /** Optional capability array; absent means "any species" (empty set). */
    private static Set<SpeciesCapability> parseCapabilities(JsonElement element, String where)
    {
        if (element == null || element.isJsonNull()) return Set.of();
        if (!element.isJsonArray())
            throw new IllegalArgumentException(where + ": 'capabilities' must be an array");
        EnumSet<SpeciesCapability> capabilities = EnumSet.noneOf(SpeciesCapability.class);
        JsonArray array = element.getAsJsonArray();
        for (int index = 0; index < array.size(); index++)
        {
            JsonElement entry = array.get(index);
            if (!entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException(where + ".capabilities[" + index + "]"
                        + ": capability must be a string");
            String text = entry.getAsString();
            try
            {
                capabilities.add(SpeciesCapability.valueOf(text.trim().toUpperCase(Locale.ROOT)));
            }
            catch (IllegalArgumentException e)
            {
                throw new IllegalArgumentException(where + ".capabilities[" + index
                        + "]: unknown capability '" + text + "'", e);
            }
        }
        return Collections.unmodifiableSet(capabilities);
    }

    private static JsonObject requireObject(JsonElement element, String where)
    {
        if (element == null || !element.isJsonObject())
            throw new IllegalArgumentException(where + ": expected a JSON object");
        return element.getAsJsonObject();
    }

    private static JsonArray requireArray(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || !parent.get(key).isJsonArray())
            throw new IllegalArgumentException(where + ": missing array '" + key + "'");
        return parent.getAsJsonArray(key);
    }

    private static String requireString(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || !parent.get(key).isJsonPrimitive()
                || !parent.getAsJsonPrimitive(key).isString())
            throw new IllegalArgumentException(where + ": missing string '" + key + "'");
        String value = parent.get(key).getAsString();
        if (value.isBlank())
            throw new IllegalArgumentException(where + ": string '" + key + "' must not be blank");
        return value;
    }

    private static int requireInt(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || parent.get(key).isJsonNull())
            throw new IllegalArgumentException(where + ": missing integer '" + key + "'");
        JsonElement value = parent.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + ": '" + key + "' must be an integer");
        double raw = value.getAsDouble();
        if (!Double.isFinite(raw) || raw != Math.rint(raw)
                || raw < Integer.MIN_VALUE || raw > Integer.MAX_VALUE)
            throw new IllegalArgumentException(where + ": '" + key + "' must be an integral number");
        return (int) raw;
    }

    private static double requireFinite(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || parent.get(key).isJsonNull())
            throw new IllegalArgumentException(where + ": missing number '" + key + "'");
        JsonElement value = parent.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + ": '" + key + "' must be a number");
        double parsed = value.getAsDouble();
        if (!Double.isFinite(parsed))
            throw new IllegalArgumentException(where + ": '" + key + "' must be finite");
        return parsed;
    }
}
