package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.Phase;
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
 * Strict JSON loader for the tier-1 dataset. Every entry must carry source,
 * unit, validity range and the estimate flag; malformed data fails loudly with
 * the file and JSON path in the message instead of silently applying defaults.
 *
 * <p>The built-in dataset lives at {@code /data/chemical/properties/} on the
 * classpath (main resources are also on the test runtime classpath).</p>
 */
public final class ThermoDataLoader
{
    private static final String RESOURCE_ROOT = "/data/chemical/properties/";
    private static final int SCHEMA_VERSION = 1;

    private ThermoDataLoader()
    {
    }

    /** Loads the bundled index and all species files referenced by it. */
    public static ThermoProperties loadBundled()
    {
        JsonObject index = readResourceObject("index.json");
        return load(index, name -> readResourceObject(name));
    }

    /** Loads a dataset from an index object and an opener for the referenced files. */
    public static ThermoProperties load(JsonObject index, Function<String, JsonObject> opener)
    {
        if (index == null) throw new IllegalArgumentException("thermo index is required");
        if (opener == null) throw new IllegalArgumentException("thermo data opener is required");
        requireSchema(index, "index");
        JsonArray files = requireArray(index, "files", "index");
        List<ThermoPropertyData> entries = new ArrayList<>();
        for (JsonElement file : files)
        {
            if (!file.isJsonPrimitive() || !file.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("index: 'files' must contain file names");
            String name = file.getAsString();
            JsonObject root = opener.apply(name);
            if (root == null)
                throw new IllegalArgumentException("index: referenced thermo file '" + name + "' was not found");
            entries.add(parseSpecies(root, name));
        }
        return new ThermoProperties(entries);
    }

    /** Parses one species file. {@code sourceName} is used in error messages. */
    public static ThermoPropertyData parseSpecies(JsonObject root, String sourceName)
    {
        if (root == null) throw new IllegalArgumentException(sourceName + ": species data is required");
        String where = sourceName == null || sourceName.isBlank() ? "thermo data" : sourceName;
        requireSchema(root, where);
        String id = requireString(root, "species", where);
        JsonObject properties = requireObject(root, "properties", where);

        ThermoPropertyData.HeatCapacity heatCapacity = parseHeatCapacity(
                requireObject(properties, "liquid_heat_capacity", where),
                where + ": properties.liquid_heat_capacity");
        ThermoPropertyData.Antoine antoine = parseAntoine(
                requireObject(properties, "antoine", where),
                where + ": properties.antoine");
        ThermoPropertyData.Vaporization vaporization = parseVaporization(
                requireObject(properties, "vaporization", where),
                where + ": properties.vaporization");
        ThermoPropertyData.Formation formation = parseFormation(
                requireObject(properties, "formation_enthalpy", where),
                where + ": properties.formation_enthalpy");

        try
        {
            return new ThermoPropertyData(new SpeciesId(id), heatCapacity, antoine, vaporization, formation);
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static ThermoPropertyData.HeatCapacity parseHeatCapacity(JsonObject o, String where)
    {
        String formText = requireString(o, "form", where);
        ThermoPropertyData.CpForm form;
        if ("constant".equals(formText))
        {
            form = ThermoPropertyData.CpForm.CONSTANT;
        }
        else if ("a_plus_bT".equals(formText))
        {
            form = ThermoPropertyData.CpForm.A_PLUS_BT;
        }
        else
        {
            throw new IllegalArgumentException(where + ": unsupported form '" + formText
                    + "' (expected 'constant' or 'a_plus_bT')");
        }
        double a = requireFinite(o, "a", where);
        double b = form == ThermoPropertyData.CpForm.CONSTANT ? optionalFinite(o, "b", 0.0, where)
                : requireFinite(o, "b", where);
        try
        {
            return new ThermoPropertyData.HeatCapacity(form, a, b,
                    requireRange(o, where), o.get("valid_max_k").getAsDouble(),
                    requireString(o, "unit", where), requireString(o, "source", where),
                    requireString(o, "uncertainty", where), requireConfidence(o, where),
                    requireBoolean(o, "estimate", where));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static ThermoPropertyData.Antoine parseAntoine(JsonObject o, String where)
    {
        String form = requireString(o, "form", where);
        if (!ThermoPropertyData.ANTOINE_FORM.equals(form))
            throw new IllegalArgumentException(where + ": form must be '" + ThermoPropertyData.ANTOINE_FORM + "'");
        try
        {
            return new ThermoPropertyData.Antoine(requireFinite(o, "A", where), requireFinite(o, "B", where),
                    requireFinite(o, "C", where), requireRange(o, where), o.get("valid_max_k").getAsDouble(),
                    requireString(o, "unit", where), requireString(o, "source", where),
                    requireString(o, "uncertainty", where), requireConfidence(o, where),
                    requireBoolean(o, "estimate", where));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static ThermoPropertyData.Vaporization parseVaporization(JsonObject o, String where)
    {
        String form = requireString(o, "form", where);
        if (!ThermoPropertyData.VAPORIZATION_FORM.equals(form))
            throw new IllegalArgumentException(where + ": form must be '" + ThermoPropertyData.VAPORIZATION_FORM + "'");
        JsonArray anchors = requireArray(o, "anchors", where);
        if (anchors.size() < 2)
            throw new IllegalArgumentException(where + ": at least two anchors are required");
        double[] temperatures = new double[anchors.size()];
        double[] enthalpies = new double[anchors.size()];
        for (int i = 0; i < anchors.size(); i++)
        {
            JsonElement element = anchors.get(i);
            if (!element.isJsonObject())
                throw new IllegalArgumentException(where + ": anchor " + i + " must be an object");
            JsonObject anchor = element.getAsJsonObject();
            String anchorWhere = where + ".anchors[" + i + "]";
            temperatures[i] = requireFinite(anchor, "temperature_k", anchorWhere);
            enthalpies[i] = requireFinite(anchor, "delta_h_vap_j_per_mol", anchorWhere);
        }
        try
        {
            return new ThermoPropertyData.Vaporization(temperatures, enthalpies,
                    requireRange(o, where), o.get("valid_max_k").getAsDouble(),
                    requireString(o, "unit", where), requireString(o, "source", where),
                    requireString(o, "uncertainty", where), requireConfidence(o, where),
                    requireBoolean(o, "estimate", where));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static ThermoPropertyData.Formation parseFormation(JsonObject o, String where)
    {
        String phaseText = requireString(o, "phase", where);
        Phase phase;
        try
        {
            phase = Phase.valueOf(phaseText);
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": unknown phase '" + phaseText + "'", e);
        }
        try
        {
            return new ThermoPropertyData.Formation(requireFinite(o, "delta_h_f_j_per_mol", where), phase,
                    requireFinite(o, "reference_temperature_k", where), requireString(o, "unit", where),
                    requireString(o, "source", where), requireString(o, "uncertainty", where),
                    requireConfidence(o, where), requireBoolean(o, "estimate", where));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static void requireSchema(JsonObject o, String where)
    {
        if (!o.has("schema")) throw new IllegalArgumentException(where + ": missing field 'schema'");
        double schema = o.get("schema").getAsDouble();
        if (schema != SCHEMA_VERSION)
            throw new IllegalArgumentException(where + ": unsupported schema " + schema);
    }

    private static JsonObject readResourceObject(String name)
    {
        String path = RESOURCE_ROOT + name;
        try (InputStream stream = ThermoDataLoader.class.getResourceAsStream(path))
        {
            if (stream == null)
                throw new IllegalStateException("bundled thermo resource not found: " + path);
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
            {
                JsonElement root = JsonParser.parseReader(reader);
                if (!root.isJsonObject())
                    throw new IllegalArgumentException("bundled thermo resource is not a JSON object: " + path);
                return root.getAsJsonObject();
            }
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled thermo resource " + path, e);
        }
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

    private static double optionalFinite(JsonObject parent, String key, double fallback, String where)
    {
        return parent.has(key) ? requireFinite(parent, key, where) : fallback;
    }

    /** Reads valid_min_k/valid_max_k from a property object. */
    private static double requireRange(JsonObject parent, String where)
    {
        double min = requireFinite(parent, "valid_min_k", where);
        double max = requireFinite(parent, "valid_max_k", where);
        if (max <= min) throw new IllegalArgumentException(where + ": valid_max_k must be greater than valid_min_k");
        return min;
    }

    private static double requireConfidence(JsonObject parent, String where)
    {
        double confidence = requireFinite(parent, "confidence", where);
        if (confidence < 0.0 || confidence > 1.0)
            throw new IllegalArgumentException(where + ": confidence must be within 0..1");
        return confidence;
    }
}
