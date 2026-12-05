package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Strict JSON loader for the tier-1 solubility dataset under
 * {@code /data/chemical/properties/solubility/}.
 *
 * <p>Every table declares its solute, solvent, unit, molar masses, validity
 * range, measured points, source, uncertainty, confidence and estimate flag.
 * Malformed or ambiguous data fails with the file and JSON path; missing data
 * are never replaced by defaults. The loader also refuses a table whose declared
 * temperature range extends beyond its measured points, because
 * {@link SolubilityDataset.Entry} must never extrapolate.</p>
 */
public final class SolubilityDataLoader
{
    /** Classpath root of the bundled solubility tables. */
    public static final String RESOURCE_ROOT = "/data/chemical/properties/solubility/";

    private static final int SCHEMA_VERSION = 1;
    private static final int MINIMUM_POINTS = 3;

    private SolubilityDataLoader()
    {
    }

    /** Loads the bundled index and every table file referenced by it. */
    public static SolubilityDataset loadBundled()
    {
        return load(readResourceObject("index.json"), SolubilityDataLoader::readResourceObject);
    }

    /** Loads a dataset from an index object and an opener for the referenced table files. */
    public static SolubilityDataset load(JsonObject index, Function<String, JsonObject> opener)
    {
        if (index == null) throw new IllegalArgumentException("solubility index is required");
        if (opener == null) throw new IllegalArgumentException("solubility data opener is required");
        requireSchema(index, "index");
        JsonArray files = requireArray(index, "files", "index");
        if (files.isEmpty())
            throw new IllegalArgumentException("index: solubility dataset must reference at least one table file");
        List<SolubilityDataset.Entry> entries = new ArrayList<>();
        for (JsonElement file : files)
        {
            if (!file.isJsonPrimitive() || !file.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("index: 'files' must contain file names");
            String name = file.getAsString();
            JsonObject root = opener.apply(name);
            if (root == null)
                throw new IllegalArgumentException("index: referenced solubility file '" + name
                        + "' was not found");
            entries.add(parseEntry(root, name));
        }
        return new SolubilityDataset(entries);
    }

    /** Parses one solubility table file. {@code sourceName} is used in error messages. */
    public static SolubilityDataset.Entry parseEntry(JsonObject root, String sourceName)
    {
        if (root == null) throw new IllegalArgumentException(sourceName + ": solubility data is required");
        String where = sourceName == null || sourceName.isBlank() ? "solubility data" : sourceName;
        requireSchema(root, where);

        SpeciesId solute = new SpeciesId(requireString(root, "solute", where));
        SpeciesId solvent = new SpeciesId(requireString(root, "solvent", where));
        String property = requireString(root, "property", where);
        String unit = requireString(root, "unit", where);
        if (!SolubilityDataset.UNIT_GRAMS_PER_100G_SOLVENT.equals(unit))
            throw new IllegalArgumentException(where + ": unit must be '"
                    + SolubilityDataset.UNIT_GRAMS_PER_100G_SOLVENT + "', got '" + unit + "'");

        JsonObject range = requireObject(root, "temperature_range_k", where);
        double validMinK = requireFinite(range, "min", where + ": temperature_range_k");
        double validMaxK = requireFinite(range, "max", where + ": temperature_range_k");

        JsonObject molarMasses = requireObject(root, "molar_masses", where);
        SolubilityDataset.MolarMass soluteMolarMass =
                parseMolarMass(requireObject(molarMasses, "solute", where + ": molar_masses"),
                        where + ": molar_masses.solute");
        SolubilityDataset.MolarMass solventMolarMass =
                parseMolarMass(requireObject(molarMasses, "solvent", where + ": molar_masses"),
                        where + ": molar_masses.solvent");

        JsonArray points = requireArray(root, "points", where);
        if (points.size() < MINIMUM_POINTS)
            throw new IllegalArgumentException(where + ": at least " + MINIMUM_POINTS
                    + " measured points are required, got " + points.size());
        List<SolubilityDataset.Point> parsedPoints = new ArrayList<>();
        for (int index = 0; index < points.size(); index++)
        {
            String pointWhere = where + ": points[" + index + "]";
            JsonElement element = points.get(index);
            if (!element.isJsonObject())
                throw new IllegalArgumentException(pointWhere + " must be an object");
            JsonObject point = element.getAsJsonObject();
            double temperatureK = requireFinite(point, "temperature_k", pointWhere);
            double gramsPer100g = requireFinite(point, "value", pointWhere);
            try
            {
                parsedPoints.add(new SolubilityDataset.Point(temperatureK, gramsPer100g));
            }
            catch (IllegalArgumentException e)
            {
                throw new IllegalArgumentException(pointWhere + ": " + e.getMessage(), e);
            }
        }

        try
        {
            return new SolubilityDataset.Entry(solute, solvent, parsedPoints, soluteMolarMass, solventMolarMass,
                    validMinK, validMaxK, property, unit, requireString(root, "source", where),
                    requireString(root, "uncertainty", where), requireConfidence(root, where),
                    requireBoolean(root, "estimate", where));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static SolubilityDataset.MolarMass parseMolarMass(JsonObject o, String where)
    {
        String unit = requireString(o, "unit", where);
        if (!SolubilityDataset.UNIT_GRAMS_PER_MOL.equals(unit))
            throw new IllegalArgumentException(where + ": molar mass unit must be '"
                    + SolubilityDataset.UNIT_GRAMS_PER_MOL + "', got '" + unit + "'");
        try
        {
            return new SolubilityDataset.MolarMass(requireFinite(o, "value", where), unit,
                    requireString(o, "source", where), requireConfidence(o, where),
                    requireBoolean(o, "estimate", where));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static JsonObject readResourceObject(String name)
    {
        String path = RESOURCE_ROOT + name;
        try (InputStream stream = SolubilityDataLoader.class.getResourceAsStream(path))
        {
            if (stream == null)
                throw new IllegalStateException("bundled solubility resource not found: " + path);
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
            {
                JsonElement root = JsonParser.parseReader(reader);
                if (!root.isJsonObject())
                    throw new IllegalArgumentException("bundled solubility resource is not a JSON object: " + path);
                return root.getAsJsonObject();
            }
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled solubility resource " + path, e);
        }
    }

    private static void requireSchema(JsonObject o, String where)
    {
        if (!o.has("schema")) throw new IllegalArgumentException(where + ": missing field 'schema'");
        double schema = o.get("schema").getAsDouble();
        if (schema != SCHEMA_VERSION)
            throw new IllegalArgumentException(where + ": unsupported schema " + schema);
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
        if (value.isBlank()) throw new IllegalArgumentException(where + ": string '" + key + "' must not be blank");
        return value;
    }

    private static boolean requireBoolean(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || !parent.get(key).isJsonPrimitive()
                || !parent.getAsJsonPrimitive(key).isBoolean())
            throw new IllegalArgumentException(where + ": missing boolean '" + key + "'");
        return parent.get(key).getAsBoolean();
    }

    private static double requireFinite(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || !parent.get(key).isJsonPrimitive()
                || !parent.getAsJsonPrimitive(key).isNumber())
            throw new IllegalArgumentException(where + ": missing number '" + key + "'");
        double value = parent.get(key).getAsDouble();
        if (!Double.isFinite(value))
            throw new IllegalArgumentException(where + ": number '" + key + "' must be finite");
        return value;
    }

    private static double requireConfidence(JsonObject parent, String where)
    {
        double confidence = requireFinite(parent, "confidence", where);
        if (confidence < 0.0 || confidence > 1.0)
            throw new IllegalArgumentException(where + ": confidence must be within 0..1");
        return confidence;
    }
}
