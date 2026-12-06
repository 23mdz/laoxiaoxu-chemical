package com.chemical.chemistry.ionic;

import com.chemical.core.electrolyte.IonicDescriptor;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Strict Gson loader for ionic descriptor documents.
 *
 * <p>A document is a JSON object {@code {"schema":1,"ions":[...]}}; every ion
 * carries id/formula/display_formula/charge/kind/aqueous/elements/source/
 * valid_temperature_k/note. Missing, malformed or contradictory data fails
 * with {@link IllegalArgumentException} instead of being repaired: the ion
 * charge and kind are the authority used by the electrolyte model, so a
 * guessed value would silently change every pH result.</p>
 *
 * <p>The loader is plain Java plus Gson, so the headless tests can parse data
 * before the mod bootstrap exists.</p>
 */
public final class IonicJsonLoader
{
    private static final int SCHEMA_VERSION = 1;
    private static final String TEMPERATURE_KEY = "valid_temperature_k";

    private IonicJsonLoader()
    {
    }

    /** Parses one ion document; duplicate ids are rejected. */
    public static List<IonicDescriptor> parse(String json)
    {
        return parse(json, "ions.json");
    }

    /** Parses one UTF-8 JSON file; duplicate ids are rejected. */
    public static List<IonicDescriptor> parseFile(Path file) throws IOException
    {
        if (file == null) throw new IllegalArgumentException("ion JSON file is required");
        return parse(Files.readString(file, StandardCharsets.UTF_8), file.toString());
    }

    /** Parses one document and uses {@code sourceName} as the error location prefix. */
    static List<IonicDescriptor> parse(String json, String sourceName)
    {
        String where = sourceName == null || sourceName.isBlank() ? "ion data" : sourceName;
        if (json == null || json.isBlank())
            throw new IllegalArgumentException(where + ": ion JSON is empty");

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
            throw new IllegalArgumentException(where + ": expected a JSON object with an 'ions' array");
        JsonObject document = root.getAsJsonObject();
        if (document.has("schema"))
        {
            int schema = requireInt(document, "schema", where);
            if (schema != SCHEMA_VERSION)
                throw new IllegalArgumentException(where + ": unsupported schema " + schema);
        }

        JsonArray entries = requireArray(document, "ions", where);
        List<IonicDescriptor> descriptors = new ArrayList<>();
        Set<SpeciesId> seen = new LinkedHashSet<>();
        for (int index = 0; index < entries.size(); index++)
        {
            String entryWhere = where + "[" + index + "]";
            IonicDescriptor descriptor = parseEntry(entries.get(index), entryWhere);
            if (!seen.add(descriptor.id()))
                throw new IllegalArgumentException(entryWhere + ": duplicate ionic species '" + descriptor.id() + "'");
            descriptors.add(descriptor);
        }
        return List.copyOf(descriptors);
    }

    private static IonicDescriptor parseEntry(JsonElement element, String where)
    {
        if (element == null || !element.isJsonObject())
            throw new IllegalArgumentException(where + ": ion entry must be a JSON object");
        JsonObject object = element.getAsJsonObject();

        SpeciesId id = new SpeciesId(requireString(object, "id", where));
        String formula = requireString(object, "formula", where);
        String displayFormula = requireString(object, "display_formula", where);
        int charge = requireInt(object, "charge", where);
        IonicDescriptor.Kind kind = parseKind(requireString(object, "kind", where), where);
        boolean aqueous = requireBoolean(object, "aqueous", where);
        Map<String, Integer> elements = parseElements(requireObject(object, "elements", where), where);
        String source = requireString(object, "source", where);
        double[] range = parseTemperatureRange(object, where);
        String note = optionalString(object, "note", "", where);

        try
        {
            return new IonicDescriptor(id, formula, displayFormula, charge, kind, aqueous,
                    elements, source, range[0], range[1], note);
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static IonicDescriptor.Kind parseKind(String text, String where)
    {
        try
        {
            return IonicDescriptor.Kind.valueOf(text.trim().toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": unknown kind '" + text
                    + "' (expected CATION, ANION or NEUTRAL)", e);
        }
    }

    private static Map<String, Integer> parseElements(JsonObject object, String where)
    {
        if (object.size() == 0)
            throw new IllegalArgumentException(where + ": 'elements' must not be empty");
        Map<String, Integer> elements = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet())
        {
            String symbol = entry.getKey();
            if (symbol == null || symbol.isBlank())
                throw new IllegalArgumentException(where + ": blank element symbol in 'elements'");
            int count = requirePositiveInt(entry.getValue(), "elements." + symbol, where);
            elements.put(symbol, count);
        }
        return elements;
    }

    /** Reads {@code [min_k, max_k]}; the object form {@code {"min":..,"max":..}} is accepted too. */
    private static double[] parseTemperatureRange(JsonObject object, String where)
    {
        JsonElement value = object.get(TEMPERATURE_KEY);
        if (value == null || value.isJsonNull())
            throw new IllegalArgumentException(where + ": missing '" + TEMPERATURE_KEY + "'");

        double min;
        double max;
        if (value.isJsonArray())
        {
            JsonArray range = value.getAsJsonArray();
            if (range.size() != 2)
                throw new IllegalArgumentException(where + ": '" + TEMPERATURE_KEY
                        + "' must hold exactly [min_k, max_k]");
            min = requireFinite(range.get(0), TEMPERATURE_KEY + "[0]", where);
            max = requireFinite(range.get(1), TEMPERATURE_KEY + "[1]", where);
        }
        else if (value.isJsonObject())
        {
            JsonObject range = value.getAsJsonObject();
            String rangeWhere = where + ": " + TEMPERATURE_KEY;
            min = requireFinite(range, "min", rangeWhere);
            max = requireFinite(range, "max", rangeWhere);
        }
        else
        {
            throw new IllegalArgumentException(where + ": '" + TEMPERATURE_KEY
                    + "' must be [min_k, max_k] or {\"min\":min_k,\"max\":max_k}");
        }
        if (max < min)
            throw new IllegalArgumentException(where + ": '" + TEMPERATURE_KEY
                    + "' max must not be below min");
        return new double[] {min, max};
    }

    private static JsonObject requireObject(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || !parent.get(key).isJsonObject())
            throw new IllegalArgumentException(where + ": missing object '" + key + "'");
        return parent.getAsJsonObject(key);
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

    private static String optionalString(JsonObject parent, String key, String fallback, String where)
    {
        if (!parent.has(key) || parent.get(key).isJsonNull()) return fallback;
        JsonElement value = parent.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + ": '" + key + "' must be a JSON string");
        return value.getAsString();
    }

    private static boolean requireBoolean(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || !parent.get(key).isJsonPrimitive()
                || !parent.getAsJsonPrimitive(key).isBoolean())
            throw new IllegalArgumentException(where + ": missing boolean '" + key + "'");
        return parent.get(key).getAsBoolean();
    }

    private static int requireInt(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || parent.get(key).isJsonNull())
            throw new IllegalArgumentException(where + ": missing integer '" + key + "'");
        return requireInt(parent.get(key), key, where);
    }

    private static int requireInt(JsonElement value, String key, String where)
    {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + ": '" + key + "' must be an integer");
        double raw = value.getAsDouble();
        if (!Double.isFinite(raw) || raw != Math.rint(raw)
                || raw < Integer.MIN_VALUE || raw > Integer.MAX_VALUE)
            throw new IllegalArgumentException(where + ": '" + key + "' must be an integral number");
        return (int) raw;
    }

    private static int requirePositiveInt(JsonElement value, String key, String where)
    {
        int parsed = requireInt(value, key, where);
        if (parsed <= 0)
            throw new IllegalArgumentException(where + ": '" + key + "' must be positive");
        return parsed;
    }

    private static double requireFinite(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || parent.get(key).isJsonNull())
            throw new IllegalArgumentException(where + ": missing number '" + key + "'");
        return requireFinite(parent.get(key), key, where);
    }

    private static double requireFinite(JsonElement value, String key, String where)
    {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + ": '" + key + "' must be a number");
        double parsed = value.getAsDouble();
        if (!Double.isFinite(parsed))
            throw new IllegalArgumentException(where + ": '" + key + "' must be finite");
        return parsed;
    }
}
