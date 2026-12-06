package com.chemical.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Small strict JSON helpers shared by the schema 3 content parsers.
 *
 * <p>They are deliberately strict: a missing field, a wrong JSON type, a blank
 * string, a non-finite number or an unknown field raises
 * {@link IllegalArgumentException} with the JSON path. Nothing is repaired or
 * defaulted except the optional fields documented by the caller.</p>
 */
final class ContentPackJson
{
    private ContentPackJson()
    {
    }

    static void rejectUnknown(JsonObject object, Set<String> allowed, String where)
    {
        for (String field : object.keySet())
            if (!allowed.contains(field))
                throw new IllegalArgumentException(where + " has unknown field '" + field + "'");
    }

    static String requiredString(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + "." + field + " must be a string");
        String value = element.getAsString().trim();
        if (value.isEmpty())
            throw new IllegalArgumentException(where + "." + field + " must not be blank");
        return value;
    }

    static String optionalString(JsonObject object, String field, String fallback, String where)
    {
        if (!object.has(field) || object.get(field).isJsonNull()) return fallback;
        JsonElement element = object.get(field);
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + "." + field + " must be a string");
        return element.getAsString().trim();
    }

    static JsonArray requiredArray(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull() || !element.isJsonArray())
            throw new IllegalArgumentException(where + "." + field + " must be an array");
        return element.getAsJsonArray();
    }

    static double requiredFinite(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull())
            throw new IllegalArgumentException(where + " missing number '" + field + "'");
        return finite(element, field, where);
    }

    /** @return the value, or {@code null} when the field is absent or JSON null */
    static Double optionalFinite(JsonObject object, String field, String where)
    {
        if (!object.has(field) || object.get(field).isJsonNull()) return null;
        return finite(object.get(field), field, where);
    }

    private static double finite(JsonElement element, String field, String where)
    {
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + "." + field + " must be a number");
        double value = element.getAsDouble();
        if (!Double.isFinite(value))
            throw new IllegalArgumentException(where + "." + field + " must be finite");
        return value;
    }

    static List<String> stringList(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull()) return List.of();
        if (!element.isJsonArray())
            throw new IllegalArgumentException(where + "." + field + " must be an array of strings");
        List<String> values = new ArrayList<>();
        for (JsonElement item : element.getAsJsonArray())
        {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException(where + "." + field + " must contain strings");
            String value = item.getAsString().trim();
            if (value.isEmpty())
                throw new IllegalArgumentException(where + "." + field + " must not contain blanks");
            values.add(value);
        }
        return List.copyOf(values);
    }

    /** Reads {@code [min, max]}, both strictly positive; max may not be below min. */
    static double[] requiredRange(JsonObject object, String field, String where)
    {
        JsonArray array = requiredArray(object, field, where);
        if (array.size() != 2)
            throw new IllegalArgumentException(where + "." + field + " must hold exactly [min, max]");
        double min = finite(array.get(0), field + "[0]", where);
        double max = finite(array.get(1), field + "[1]", where);
        if (!(min > 0.0) || !(max > 0.0))
            throw new IllegalArgumentException(where + "." + field + " values must be > 0");
        if (max < min)
            throw new IllegalArgumentException(where + "." + field + " max must not be below min");
        return new double[] {min, max};
    }
}
