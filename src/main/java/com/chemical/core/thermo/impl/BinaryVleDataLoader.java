package com.chemical.core.thermo.impl;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Strict JSON loader for the binary liquid-activity dataset under
 * {@code /data/chemical/properties/binary/}.
 *
 * <p>Schema rules enforced here:</p>
 * <ul>
 *     <li>every pair file declares both directions ({@code first->second} and
 *     {@code second->first}) plus alpha, formula, units, validity range and
 *     provenance;</li>
 *     <li>a direction is written either as {@code a} + {@code b} (tau = a + b/T)
 *     or as {@code g_ij_j_per_mol}, which this loader converts exactly once with
 *     {@code b = g / R} and {@code a = 0}; mixing the two forms is rejected;</li>
 *     <li>fit provenance and validation points are separate objects, so a
 *     validation point can never be counted as fit evidence (or the reverse);</li>
 *     <li>malformed or ambiguous data fails with the file and JSON path.</li>
 * </ul>
 */
public final class BinaryVleDataLoader
{
    private static final String RESOURCE_ROOT = "/data/chemical/properties/binary/";
    private static final int SCHEMA_VERSION = 1;

    /** Molar gas constant, J/(mol K); the only place energy-form tau is converted. */
    public static final double GAS_CONSTANT_J_PER_MOL_K = 8.314462618;

    public static final String PAIR_FORMULA = "tau_ij = a_ij + b_ij/T_K";
    public static final String ENERGY_FORM_CONVERSION =
            "tau_ij = g_ij/(R*T_K) => b_ij = g_ij/R, a_ij = 0 (R = 8.314462618 J/(mol*K))";
    public static final String ALPHA_FORMULA = "alpha_ij = alpha_ji";

    private static final Map<String, String> EXPECTED_UNITS = Map.of(
            "a", "dimensionless",
            "b", "K",
            "alpha", "dimensionless",
            "temperature", "K");

    private BinaryVleDataLoader()
    {
    }

    /** Loads the bundled index and every pair file referenced by it. */
    public static BinaryVleDataset loadBundled()
    {
        JsonObject index = readResourceObject("index.json");
        return load(index, BinaryVleDataLoader::readResourceObject);
    }

    /** Loads a dataset from an index object and an opener for referenced files. */
    public static BinaryVleDataset load(JsonObject index, Function<String, JsonObject> opener)
    {
        if (index == null) throw new IllegalArgumentException("binary activity index is required");
        if (opener == null) throw new IllegalArgumentException("binary activity opener is required");
        requireSchema(index, "index");
        JsonArray files = requireArray(index, "files", "index");
        List<BinaryPairData> pairs = new ArrayList<>();
        List<BinaryVleDataset.ValidationPoint> points = new ArrayList<>();
        for (JsonElement file : files)
        {
            if (!file.isJsonPrimitive() || !file.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("index: 'files' must contain file names");
            String name = file.getAsString();
            JsonObject root = opener.apply(name);
            if (root == null)
                throw new IllegalArgumentException("index: referenced binary activity file '" + name + "' was not found");
            BinaryPairData pair = parsePair(root, name);
            pairs.add(pair);
            points.addAll(parseValidation(root, name, pair));
        }
        return new BinaryVleDataset(pairs, points);
    }

    /** Parses one pair file. {@code sourceName} is used in error messages. */
    public static BinaryPairData parsePair(JsonObject root, String sourceName)
    {
        if (root == null) throw new IllegalArgumentException(sourceName + ": binary pair data is required");
        String where = sourceName == null || sourceName.isBlank() ? "binary activity data" : sourceName;
        requireSchema(root, where);

        JsonArray pairArray = requireArray(root, "pair", where);
        if (pairArray.size() != 2)
            throw new IllegalArgumentException(where + ": 'pair' must contain exactly two species");
        SpeciesId first = new SpeciesId(requireString(pairArray.get(0), where + ": pair[0]"));
        SpeciesId second = new SpeciesId(requireString(pairArray.get(1), where + ": pair[1]"));
        if (first.equals(second))
            throw new IllegalArgumentException(where + ": 'pair' must name two different species");

        String modelText = requireString(root, "model", where);
        BinaryPairData.Model model;
        if ("nrtl".equals(modelText))
        {
            model = BinaryPairData.Model.NRTL;
        }
        else if ("ideal".equals(modelText))
        {
            model = BinaryPairData.Model.IDEAL;
        }
        else
        {
            throw new IllegalArgumentException(where + ": unsupported model '" + modelText
                    + "' (expected 'nrtl' or 'ideal')");
        }

        String formula = requireString(root, "formula", where);
        if (!PAIR_FORMULA.equals(formula))
            throw new IllegalArgumentException(where + ": formula must be '" + PAIR_FORMULA + "', got '" + formula + "'");
        String alphaFormula = requireString(root, "alpha_formula", where);
        if (!ALPHA_FORMULA.equals(alphaFormula))
            throw new IllegalArgumentException(where + ": alpha_formula must be '" + ALPHA_FORMULA + "'");

        double alpha = requireFinite(root, "alpha", where);
        if (!(alpha > 0.0 && alpha <= 1.0))
            throw new IllegalArgumentException(where + ": alpha must be within (0, 1], got " + alpha);
        String alphaSource = requireString(root, "alpha_source", where);

        JsonObject range = requireObject(root, "temperature_range_k", where);
        double validMinK = requireFinite(range, "min", where + ": temperature_range_k");
        double validMaxK = requireFinite(range, "max", where + ": temperature_range_k");
        if (!(validMinK > 0.0) || !(validMaxK > validMinK))
            throw new IllegalArgumentException(where + ": temperature_range_k must be finite, positive and ascending");

        JsonObject units = requireObject(root, "units", where);
        for (Map.Entry<String, String> expected : EXPECTED_UNITS.entrySet())
        {
            String unit = requireString(units, expected.getKey(), where + ": units");
            if (!expected.getValue().equals(unit))
                throw new IllegalArgumentException(where + ": units." + expected.getKey() + " must be '"
                        + expected.getValue() + "', got '" + unit + "'");
        }

        JsonObject directions = requireObject(root, "directions", where);
        String forwardKey = first.value() + "->" + second.value();
        String reverseKey = second.value() + "->" + first.value();
        NrtlDirection forward = parseDirection(requireObject(directions, forwardKey, where + ": directions"),
                where + ": directions." + forwardKey);
        NrtlDirection reverse = parseDirection(requireObject(directions, reverseKey, where + ": directions"),
                where + ": directions." + reverseKey);
        if (model == BinaryPairData.Model.IDEAL)
        {
            if (!isZero(forward) || !isZero(reverse))
                throw new IllegalArgumentException(where + ": ideal pair must have tau = 0 in both directions");
        }

        JsonObject fitObject = requireObject(root, "fit", where);
        BinaryPairData.FitProvenance fit = new BinaryPairData.FitProvenance(
                requireString(fitObject, "kind", where + ": fit"),
                requireString(fitObject, "source", where + ": fit"),
                requireInt(fitObject, "point_count", where + ": fit"),
                requireString(fitObject, "method", where + ": fit"),
                requireString(fitObject, "residual", where + ": fit"),
                requireString(fitObject, "uncertainty", where + ": fit"),
                requireConfidence(fitObject, where + ": fit"),
                requireBoolean(fitObject, "estimate", where + ": fit"));

        String pairSource = requireString(root, "source", where);
        String pairUncertainty = requireString(root, "uncertainty", where);
        double pairConfidence = requireConfidence(root, where);
        boolean pairEstimate = requireBoolean(root, "estimate", where);

        try
        {
            return new BinaryPairData(first, second, model, alpha, validMinK, validMaxK,
                    forward, reverse, fit, pairSource, pairUncertainty, pairConfidence, pairEstimate);
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    /** Parses the optional validation block of one pair file. */
    public static List<BinaryVleDataset.ValidationPoint> parseValidation(JsonObject root, String sourceName,
                                                                         BinaryPairData pair)
    {
        String where = sourceName == null || sourceName.isBlank() ? "binary activity data" : sourceName;
        if (!root.has("validation")) return List.of();
        JsonObject validation = requireObject(root, "validation", where);
        boolean independent = requireBoolean(validation, "independent", where + ": validation");
        String defaultSource = requireString(validation, "source", where + ": validation");
        JsonArray pointArray = requireArray(validation, "points", where + ": validation");
        List<BinaryVleDataset.ValidationPoint> points = new ArrayList<>();
        BinaryVleDataset.PairKey pairKey = BinaryVleDataset.PairKey.of(pair.first(), pair.second());
        for (int i = 0; i < pointArray.size(); i++)
        {
            String pointWhere = where + ": validation.points[" + i + "]";
            JsonElement element = pointArray.get(i);
            if (!element.isJsonObject())
                throw new IllegalArgumentException(pointWhere + " must be an object");
            JsonObject point = element.getAsJsonObject();
            String kindText = requireString(point, "kind", pointWhere);
            BinaryVleDataset.ValidationPoint.Kind kind;
            if ("azeotrope".equals(kindText))
            {
                kind = BinaryVleDataset.ValidationPoint.Kind.AZEOTROPE;
            }
            else if ("vle_point".equals(kindText))
            {
                kind = BinaryVleDataset.ValidationPoint.Kind.VLE_POINT;
            }
            else
            {
                throw new IllegalArgumentException(pointWhere + ": unsupported kind '" + kindText
                        + "' (expected 'azeotrope' or 'vle_point')");
            }
            double temperatureK = requireFinite(point, "temperature_k", pointWhere);
            double pressurePa = requireFinite(point, "pressure_pa", pointWhere);
            Map<SpeciesId, Double> liquid = requireComposition(point, "liquid_mole_fraction", pointWhere);
            Map<SpeciesId, Double> vapour = requireComposition(point, "vapour_mole_fraction", pointWhere);
            double temperatureToleranceK = requireFinite(point, "temperature_tolerance_k", pointWhere);
            double compositionTolerance = requireFinite(point, "composition_tolerance", pointWhere);
            String source = point.has("source")
                    ? requireString(point, "source", pointWhere) : defaultSource;
            String note = point.has("note") ? requireString(point, "note", pointWhere) : "";
            if (kind == BinaryVleDataset.ValidationPoint.Kind.AZEOTROPE)
            {
                for (Map.Entry<SpeciesId, Double> entry : liquid.entrySet())
                {
                    Double y = vapour.get(entry.getKey());
                    if (y == null || Math.abs(y - entry.getValue()) > 1.0e-9)
                        throw new IllegalArgumentException(pointWhere
                                + ": an azeotrope point must have identical liquid and vapour compositions");
                }
            }
            try
            {
                points.add(new BinaryVleDataset.ValidationPoint(kind, pairKey, temperatureK, pressurePa,
                        liquid, vapour, temperatureToleranceK, compositionTolerance, source, independent, note));
            }
            catch (IllegalArgumentException e)
            {
                throw new IllegalArgumentException(pointWhere + ": " + e.getMessage(), e);
            }
        }
        return List.copyOf(points);
    }

    private static NrtlDirection parseDirection(JsonObject o, String where)
    {
        boolean hasEnergy = o.has("g_ij_j_per_mol");
        boolean hasAB = o.has("a") || o.has("b");
        if (hasEnergy && hasAB)
            throw new IllegalArgumentException(where + ": declare either 'a'+'b' (tau form) or 'g_ij_j_per_mol' "
                    + "(energy form), never both; the conversion is explicit and must be unambiguous");
        double a;
        double b;
        if (hasEnergy)
        {
            double g = requireFinite(o, "g_ij_j_per_mol", where);
            a = 0.0;
            b = NrtlDirection.bFromEnergyJPerMol(g);
        }
        else
        {
            if (!hasAB)
                throw new IllegalArgumentException(where + ": missing tau parameters ('a' and 'b' or "
                        + "'g_ij_j_per_mol')");
            a = requireFinite(o, "a", where);
            b = requireFinite(o, "b", where);
        }
        try
        {
            return new NrtlDirection(a, b,
                    requireString(o, "source", where),
                    requireString(o, "uncertainty", where),
                    requireConfidence(o, where));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static boolean isZero(NrtlDirection direction)
    {
        return direction.a() == 0.0 && direction.b() == 0.0;
    }

    private static Map<SpeciesId, Double> requireComposition(JsonObject parent, String key, String where)
    {
        JsonObject object = requireObject(parent, key, where);
        Map<SpeciesId, Double> composition = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet())
        {
            if (!entry.getValue().isJsonPrimitive() || !entry.getValue().getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException(where + ": '" + key + "." + entry.getKey()
                        + "' must be a number");
            double value = entry.getValue().getAsDouble();
            if (!Double.isFinite(value) || value < 0.0)
                throw new IllegalArgumentException(where + ": '" + key + "." + entry.getKey()
                        + "' must be finite and >= 0");
            composition.put(new SpeciesId(entry.getKey()), value);
        }
        if (composition.isEmpty() || composition.size() > 2)
            throw new IllegalArgumentException(where + ": '" + key + "' must name one or two species");
        return composition;
    }

    private static JsonObject readResourceObject(String name)
    {
        String path = RESOURCE_ROOT + name;
        try (InputStream stream = BinaryVleDataLoader.class.getResourceAsStream(path))
        {
            if (stream == null)
                throw new IllegalStateException("bundled binary activity resource not found: " + path);
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
            {
                JsonElement root = JsonParser.parseReader(reader);
                if (!root.isJsonObject())
                    throw new IllegalArgumentException("bundled binary activity resource is not a JSON object: " + path);
                return root.getAsJsonObject();
            }
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled binary activity resource " + path, e);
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

    private static String requireString(JsonElement element, String where)
    {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + " must be a string");
        String value = element.getAsString();
        if (value.isBlank()) throw new IllegalArgumentException(where + " must not be blank");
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

    private static int requireInt(JsonObject parent, String key, String where)
    {
        double value = requireFinite(parent, key, where);
        if (value != Math.rint(value) || value < 0.0 || value > Integer.MAX_VALUE)
            throw new IllegalArgumentException(where + ": '" + key + "' must be a non-negative integer");
        return (int) value;
    }

    private static double requireConfidence(JsonObject parent, String where)
    {
        double confidence = requireFinite(parent, "confidence", where);
        if (confidence < 0.0 || confidence > 1.0)
            throw new IllegalArgumentException(where + ": confidence must be within 0..1");
        return confidence;
    }
}
