package com.chemical.chemistry.template;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * V15: the authored condition gate of the reaction-family templates.
 *
 * <p>Each entry in {@code data/chemical/reactions/template_conditions.json}
 * names one template id and the window in which its reaction family can run:
 * temperature (K), pressure (kPa), an optional catalyst (one of the listed
 * substances must be present) and whether UV illumination is required. The
 * values are game-authored executable conditions, not literature
 * thermochemistry; the scientific axis of a candidate stays ESTIMATED.</p>
 *
 * <p>The evaluator is deliberately three-valued. A template with no authored
 * conditions is {@link Execution#UNKNOWN}, and an unknown template id can
 * never become executable. A template with conditions is
 * {@link Execution#CONDITIONAL} until a caller supplies a complete environment
 * that satisfies every declared gate; only then is it
 * {@link Execution#EXECUTABLE}. Missing environment values are "not verified",
 * never "satisfied".</p>
 *
 * <p>The class is plain Java: it reads only the classpath resource and never
 * touches Minecraft or a running vessel. The bundled file is cached; malformed
 * documents are rejected instead of dropping entries silently.</p>
 */
public final class TemplateConditions
{
    /** Classpath location of the authored condition table. */
    public static final String RESOURCE = "/data/chemical/reactions/template_conditions.json";

    /** Supported document schema version. */
    public static final int SCHEMA_VERSION = 1;

    /** Substance/template id syntax shared with the other chemistry data. */
    public static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9_]+");

    private static final Set<String> DOCUMENT_KEYS = Set.of("schema", "conditions");
    private static final Set<String> REQUIREMENT_KEYS = Set.of(
            "template",
            "min_temp_k",
            "max_temp_k",
            "min_pressure_kpa",
            "max_pressure_kpa",
            "catalyst",
            "uv");

    /** Game execution state of a candidate template. */
    public enum Execution
    {
        /** Every declared gate was evaluated and satisfied. */
        EXECUTABLE,
        /** Conditions are authored, but the environment is incomplete or fails a gate. */
        CONDITIONAL,
        /** No authored conditions: feasibility is not known and must not be guessed. */
        UNKNOWN;

        public String token()
        {
            return name();
        }

        /** Resolves an exact token; null when it is not one of the three states. */
        public static Execution fromToken(String value)
        {
            if (value == null || value.isBlank()) return null;
            String token = value.trim().toUpperCase(Locale.ROOT);
            for (Execution execution : values())
                if (execution.name().equals(token)) return execution;
            return null;
        }
    }

    /** Scientific credibility axis of a candidate. */
    public enum Evidence
    {
        /** Verified/literature: every participant has a LITERATURE Gibbs formation value. */
        LITERATURE,
        /** Supported by authored reaction data or sourced substance properties, without a full literature match. */
        DATA_SUPPORTED,
        /** A declared game estimate or group-contribution value. */
        ESTIMATED,
        /** No evidence: must never be rendered as a known value. */
        UNKNOWN;

        public String token()
        {
            return name();
        }

        /**
         * Maps a template confidence token to the credibility axis. Only the
         * documented tokens are accepted; anything else stays UNKNOWN rather
         * than being promoted to a stronger claim.
         */
        public static Evidence fromConfidence(String confidence)
        {
            if (confidence == null || confidence.isBlank()) return UNKNOWN;
            String token = confidence.trim().toUpperCase(Locale.ROOT);
            if ("LITERATURE".equals(token) || "VERIFIED".equals(token)) return LITERATURE;
            if ("DATA_SUPPORTED".equals(token)) return DATA_SUPPORTED;
            if ("ESTIMATED".equals(token)) return ESTIMATED;
            return UNKNOWN;
        }

        /** Resolves an exact token; null when it is not one of the three states. */
        public static Evidence fromToken(String value)
        {
            if (value == null || value.isBlank()) return null;
            String token = value.trim().toUpperCase(Locale.ROOT);
            for (Evidence evidence : values())
                if (evidence.name().equals(token)) return evidence;
            return null;
        }
    }

    /**
     * One condition axis of an environment. V15.1 adds the explicit "not
     * readable" marker: a gate bound to an axis the runtime cannot observe must
     * stay UNKNOWN instead of being guessed as failed.
     */
    public enum Axis
    {
        TEMPERATURE,
        PRESSURE,
        CATALYSTS,
        UV;

        public String token()
        {
            return name();
        }
    }

    /**
     * Environment supplied to a condition gate. A null temperature or pressure
     * means "not provided" and leaves the corresponding gate unverified, not
     * satisfied. {@code unknownAxes} marks axes the reader explicitly could not
     * observe (V15.1); a gate on such an axis is UNKNOWN, never executable.
     *
     * @param tempK         reactor temperature in kelvin, or null when unknown
     * @param pressureKpa   reactor pressure in kPa, or null when unknown
     * @param catalysts     substance ids of catalysts present (empty when none)
     * @param uv            whether UV illumination is present
     * @param unknownAxes   axes the reader could not observe (empty = all readable)
     */
    public record Environment(Double tempK, Double pressureKpa, List<String> catalysts, boolean uv,
                              Set<Axis> unknownAxes)
    {
        public Environment
        {
            if (tempK != null && (!Double.isFinite(tempK) || tempK <= 0.0))
                throw new IllegalArgumentException("environment temperature must be finite and > 0 K: " + tempK);
            if (pressureKpa != null && (!Double.isFinite(pressureKpa) || pressureKpa < 0.0))
                throw new IllegalArgumentException("environment pressure must be finite and >= 0 kPa: " + pressureKpa);
            catalysts = normalizeIds(catalysts);
            unknownAxes = unknownAxes == null ? Set.of() : Set.copyOf(unknownAxes);
        }

        /** V15 compatibility: an environment whose axes are all readable. */
        public Environment(Double tempK, Double pressureKpa, List<String> catalysts, boolean uv)
        {
            this(tempK, pressureKpa, catalysts, uv, Set.of());
        }

        /** True when the axis is explicitly unreadable. */
        public boolean unknown(Axis axis)
        {
            return unknownAxes.contains(axis);
        }
    }

    /**
     * One authored condition window.
     *
     * @param templateId      template id this entry gates
     * @param minTempK        inclusive lower temperature bound, kelvin
     * @param maxTempK        inclusive upper temperature bound, kelvin
     * @param minPressureKpa  inclusive lower pressure bound, kPa
     * @param maxPressureKpa  inclusive upper pressure bound, kPa
     * @param catalysts       acceptable catalysts (at least one must be present; empty = none required)
     * @param uv              whether UV illumination is required
     */
    public record Requirement(
            String templateId,
            double minTempK,
            double maxTempK,
            double minPressureKpa,
            double maxPressureKpa,
            List<String> catalysts,
            boolean uv)
    {
        public Requirement
        {
            templateId = requireId(templateId, "template");
            if (!Double.isFinite(minTempK) || minTempK <= 0.0)
                throw new IllegalArgumentException("template " + templateId
                        + ": min_temp_k must be finite and > 0: " + minTempK);
            if (!Double.isFinite(maxTempK) || maxTempK < minTempK)
                throw new IllegalArgumentException("template " + templateId
                        + ": max_temp_k must be finite and >= min_temp_k: " + maxTempK);
            if (!Double.isFinite(minPressureKpa) || minPressureKpa < 0.0)
                throw new IllegalArgumentException("template " + templateId
                        + ": min_pressure_kpa must be finite and >= 0: " + minPressureKpa);
            if (!Double.isFinite(maxPressureKpa) || maxPressureKpa < minPressureKpa)
                throw new IllegalArgumentException("template " + templateId
                        + ": max_pressure_kpa must be finite and >= min_pressure_kpa: " + maxPressureKpa);
            catalysts = normalizeIds(catalysts);
        }

        /**
         * Reasons the declared gates are not yet satisfied. An empty list means
         * every gate passed. A null environment is "not provided", never
         * satisfied.
         */
        public List<String> unmet(Environment environment)
        {
            if (environment == null)
                return List.of("environment not provided");
            List<String> reasons = new ArrayList<>();
            appendReadableUnmet(environment, reasons);
            appendUnknown(environment, reasons);
            return List.copyOf(reasons);
        }

        /**
         * Reads only the gates whose axis is readable: a gate fails when its
         * value is missing (legacy "not provided") or lies outside the window.
         * Unknown axes are reported separately by {@link #appendUnknown}.
         */
        private void appendReadableUnmet(Environment environment, List<String> reasons)
        {
            if (!environment.unknown(Axis.TEMPERATURE))
            {
                if (environment.tempK() == null)
                {
                    reasons.add("temperature not provided (required " + decimal(minTempK) + ".." + decimal(maxTempK)
                            + " K)");
                }
                else if (environment.tempK() < minTempK || environment.tempK() > maxTempK)
                {
                    reasons.add("temperature " + decimal(environment.tempK()) + " K outside "
                            + decimal(minTempK) + ".." + decimal(maxTempK) + " K");
                }
            }
            if (!environment.unknown(Axis.PRESSURE))
            {
                if (environment.pressureKpa() == null)
                {
                    reasons.add("pressure not provided (required " + decimal(minPressureKpa) + ".."
                            + decimal(maxPressureKpa) + " kPa)");
                }
                else if (environment.pressureKpa() < minPressureKpa || environment.pressureKpa() > maxPressureKpa)
                {
                    reasons.add("pressure " + decimal(environment.pressureKpa()) + " kPa outside "
                            + decimal(minPressureKpa) + ".." + decimal(maxPressureKpa) + " kPa");
                }
            }
            if (!catalysts.isEmpty() && !environment.unknown(Axis.CATALYSTS))
            {
                boolean present = false;
                for (String catalyst : environment.catalysts())
                    if (catalysts.contains(catalyst))
                    {
                        present = true;
                        break;
                    }
                if (!present) reasons.add("catalyst required: one of " + catalysts);
            }
            if (uv && !environment.unknown(Axis.UV) && !environment.uv()) reasons.add("UV illumination required");
        }

        /** Reasons for required axes the environment explicitly could not read. */
        private void appendUnknown(Environment environment, List<String> reasons)
        {
            if (environment.unknown(Axis.TEMPERATURE))
                reasons.add("temperature unknown (required " + decimal(minTempK) + ".." + decimal(maxTempK) + " K)");
            if (environment.unknown(Axis.PRESSURE))
                reasons.add("pressure unknown (required " + decimal(minPressureKpa) + ".."
                        + decimal(maxPressureKpa) + " kPa)");
            if (!catalysts.isEmpty() && environment.unknown(Axis.CATALYSTS))
                reasons.add("catalyst presence unknown (required one of " + catalysts + ")");
            if (uv && environment.unknown(Axis.UV)) reasons.add("UV illumination unknown (required)");
        }

        /**
         * Three-valued execution. A readable gate that fails makes the candidate
         * CONDITIONAL (definitely not executable); when no readable gate fails but
         * a required axis is unreadable the result is UNKNOWN and is never
         * guessed; EXECUTABLE only when every required axis was readable and
         * inside its window. A null environment keeps the V15 contract
         * (CONDITIONAL, "environment not provided").
         */
        public Execution execution(Environment environment)
        {
            if (environment == null) return Execution.CONDITIONAL;
            List<String> readableFailures = new ArrayList<>();
            appendReadableUnmet(environment, readableFailures);
            if (!readableFailures.isEmpty()) return Execution.CONDITIONAL;
            List<String> unknown = new ArrayList<>();
            appendUnknown(environment, unknown);
            if (!unknown.isEmpty()) return Execution.UNKNOWN;
            return Execution.EXECUTABLE;
        }
    }

    /** Result of evaluating one template id against an environment. */
    public record Evaluation(String templateId, Execution execution, List<String> unmet)
    {
        public Evaluation
        {
            templateId = normalizeToken(templateId);
            if (execution == null) throw new IllegalArgumentException("evaluation execution is required");
            unmet = unmet == null ? List.of() : List.copyOf(unmet);
        }

        /** True only for the EXECUTABLE state; UNKNOWN and CONDITIONAL are never executable. */
        public boolean executable()
        {
            return execution == Execution.EXECUTABLE;
        }
    }

    private static volatile Map<String, Requirement> table = Map.of();
    private static volatile boolean loaded;

    private TemplateConditions()
    {
    }

    /**
     * Loads the bundled condition table once; safe to call on every query.
     *
     * @return the number of authored condition entries
     * @throws IllegalStateException when the bundled document is missing or malformed
     */
    public static synchronized int ensureLoaded()
    {
        if (loaded) return table.size();
        Map<String, Requirement> parsed = index(readBundled());
        table = parsed;
        loaded = true;
        return table.size();
    }

    /** Drops the cache and reloads the bundled conditions. */
    public static synchronized int reload()
    {
        loaded = false;
        table = Map.of();
        return ensureLoaded();
    }

    /** Number of authored condition entries. */
    public static int count()
    {
        ensureLoaded();
        return table.size();
    }

    /** Every authored requirement, sorted by template id. */
    public static List<Requirement> all()
    {
        ensureLoaded();
        return List.copyOf(table.values());
    }

    /** Condition window authored for one template id; empty when none exists. */
    public static Optional<Requirement> find(String templateId)
    {
        ensureLoaded();
        String key = normalizeToken(templateId);
        if (key.isEmpty()) return Optional.empty();
        return Optional.ofNullable(table.get(key));
    }

    /**
     * Evaluates a template id against the supplied environment. A template
     * without authored conditions, an empty id and an unknown id all stay
     * UNKNOWN; nothing is inferred from a similar template.
     */
    public static Evaluation evaluate(String templateId, Environment environment)
    {
        String id = normalizeToken(templateId);
        if (id.isEmpty())
            return new Evaluation("", Execution.UNKNOWN, List.of("template id not provided"));
        Optional<Requirement> requirement = find(id);
        if (requirement.isEmpty())
            return new Evaluation(id, Execution.UNKNOWN, List.of("no authored conditions for template " + id));
        Requirement authored = requirement.get();
        return new Evaluation(id, authored.execution(environment), authored.unmet(environment));
    }

    /** Convenience accessor for the execution axis only. */
    public static Execution executionState(String templateId, Environment environment)
    {
        return evaluate(templateId, environment).execution();
    }

    /** Parses a condition document; duplicate template ids, unknown keys and bad values are rejected. */
    public static List<Requirement> parse(String json)
    {
        return parse(json, "template conditions");
    }

    /** Parses a condition document and reports errors with the supplied source name. */
    public static List<Requirement> parse(String json, String sourceName)
    {
        String where = sourceName == null || sourceName.isBlank() ? "template conditions" : sourceName;
        if (json == null || json.isBlank())
            throw new IllegalArgumentException(where + ": template conditions JSON is empty");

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
            throw new IllegalArgumentException(where + ": expected a JSON object with a 'conditions' array");
        JsonObject document = root.getAsJsonObject();
        for (String key : document.keySet())
            if (!DOCUMENT_KEYS.contains(key))
                throw new IllegalArgumentException(where + ": unknown key '" + key + "'");
        if (document.has("schema"))
        {
            JsonElement schema = document.get("schema");
            if (schema == null || !schema.isJsonPrimitive() || !schema.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException(where + ": 'schema' must be a number");
            double value = schema.getAsDouble();
            if (!Double.isFinite(value) || value != Math.rint(value) || (int) value != SCHEMA_VERSION)
                throw new IllegalArgumentException(where + ": unsupported schema " + schema);
        }

        JsonElement entriesValue = document.get("conditions");
        if (entriesValue == null || !entriesValue.isJsonArray())
            throw new IllegalArgumentException(where + ": missing 'conditions' array");
        if (entriesValue.getAsJsonArray().isEmpty())
            throw new IllegalArgumentException(where + ": 'conditions' must not be empty");
        List<Requirement> parsed = new ArrayList<>(entriesValue.getAsJsonArray().size());
        Set<String> seen = new LinkedHashSet<>();
        for (int index = 0; index < entriesValue.getAsJsonArray().size(); index++)
        {
            String entryWhere = where + " conditions[" + index + "]";
            JsonElement element = entriesValue.getAsJsonArray().get(index);
            if (element == null || !element.isJsonObject())
                throw new IllegalArgumentException(entryWhere + ": expected a JSON object");
            Requirement requirement = parseRequirement(element.getAsJsonObject(), entryWhere);
            if (!seen.add(requirement.templateId()))
                throw new IllegalArgumentException(entryWhere + ": duplicate template '" + requirement.templateId() + "'");
            parsed.add(requirement);
        }
        return List.copyOf(parsed);
    }

    private static Requirement parseRequirement(JsonObject object, String where)
    {
        for (String key : object.keySet())
            if (!REQUIREMENT_KEYS.contains(key))
                throw new IllegalArgumentException(where + ": unknown key '" + key + "'");
        String template = requireString(object, "template", where);
        double minTemp = requireNumber(object, "min_temp_k", where);
        double maxTemp = requireNumber(object, "max_temp_k", where);
        double minPressure = requireNumber(object, "min_pressure_kpa", where);
        double maxPressure = requireNumber(object, "max_pressure_kpa", where);
        JsonElement catalystsValue = object.get("catalyst");
        if (catalystsValue == null || !catalystsValue.isJsonArray())
            throw new IllegalArgumentException(where + ": 'catalyst' must be an array");
        List<String> catalysts = new ArrayList<>();
        for (JsonElement element : catalystsValue.getAsJsonArray())
        {
            if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException(where + ": 'catalyst' must hold substance id strings");
            catalysts.add(element.getAsString());
        }
        boolean uv = requireBoolean(object, "uv", where);
        try
        {
            return new Requirement(template, minTemp, maxTemp, minPressure, maxPressure, catalysts, uv);
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static Map<String, Requirement> index(List<Requirement> requirements)
    {
        Map<String, Requirement> byId = new TreeMap<>();
        for (Requirement requirement : requirements)
        {
            if (requirement == null) throw new IllegalArgumentException("null template condition");
            Requirement previous = byId.put(requirement.templateId(), requirement);
            if (previous != null)
                throw new IllegalArgumentException("duplicate template conditions for " + requirement.templateId());
        }
        return Collections.unmodifiableMap(byId);
    }

    private static List<Requirement> readBundled()
    {
        try (InputStream stream = TemplateConditions.class.getResourceAsStream(RESOURCE))
        {
            if (stream == null)
                throw new IllegalStateException("bundled template conditions not found: " + RESOURCE);
            return parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8), "bundled " + RESOURCE);
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled template conditions " + RESOURCE, e);
        }
    }

    private static String requireString(JsonObject object, String key, String where)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + ": missing string '" + key + "'");
        String text = value.getAsString().trim();
        if (text.isEmpty()) throw new IllegalArgumentException(where + ": string '" + key + "' must not be blank");
        return text;
    }

    private static double requireNumber(JsonObject object, String key, String where)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + ": missing number '" + key + "'");
        double number = value.getAsDouble();
        if (!Double.isFinite(number))
            throw new IllegalArgumentException(where + ": '" + key + "' must be finite");
        return number;
    }

    private static boolean requireBoolean(JsonObject object, String key, String where)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException(where + ": missing boolean '" + key + "'");
        return value.getAsBoolean();
    }

    private static List<String> normalizeIds(List<String> ids)
    {
        if (ids == null) return List.of();
        Set<String> unique = new LinkedHashSet<>();
        for (String id : ids)
        {
            if (id == null || id.isBlank())
                throw new IllegalArgumentException("catalyst id must not be blank");
            String normalized = normalizeToken(id);
            if (!ID_PATTERN.matcher(normalized).matches())
                throw new IllegalArgumentException("catalyst id must match [a-z0-9_]+: '" + id + "'");
            unique.add(normalized);
        }
        return List.copyOf(unique);
    }

    private static String requireId(String value, String field)
    {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " id is required");
        String normalized = normalizeToken(value);
        if (!ID_PATTERN.matcher(normalized).matches())
            throw new IllegalArgumentException(field + " id must match [a-z0-9_]+: '" + value + "'");
        return normalized;
    }

    private static String decimal(double value)
    {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /** Case/space/dash-insensitive id normalisation shared with the other registries. */
    public static String normalizeToken(String value)
    {
        if (value == null) return "";
        return value.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }
}
