package com.chemical.reaction.route;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * V15: the classpath registry of authored multi-step reaction chains.
 *
 * <p>A chain is an ordered A&rarr;B&rarr;C&rarr;D path over existing
 * substances: each step names a reaction-family template, the substrate it
 * transforms, the full template input/output sides and the product that feeds
 * the next step. The registry checks the structural contract at load time
 * (at least three steps, continuous products, a target that is only produced
 * by the final step, and {@code starting_materials} equal to the external
 * inputs that no earlier step produces). It never invents a step, a substance
 * or a route; malformed documents raise instead of being silently trimmed.</p>
 *
 * <p>Template and substance existence, conservation and condition
 * satisfiability are verified by the callers/tests against
 * {@code ReactionTemplateRegistry}, {@code TemplateConditions} and the shipped
 * substance data. This class deliberately stays a pure data registry so the
 * JUnit suite and tools can load it without a game bootstrap.</p>
 */
public final class RouteChainRegistry
{
    /** Classpath location of the authored chain table. */
    public static final String RESOURCE = "/data/chemical/route_chains/chains.json";

    /** Supported document schema version. */
    public static final int SCHEMA_VERSION = 1;

    /** A registered chain must have at least this many steps (A&rarr;B&rarr;C&rarr;D). */
    public static final int MIN_STEPS = 3;

    /** Substance/template id syntax shared with the other chemistry data. */
    public static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9_]+");

    private static final Set<String> DOCUMENT_KEYS = Set.of("schema", "chains");
    private static final Set<String> CHAIN_KEYS = Set.of(
            "id", "name_en", "name_zh", "target", "starting_materials", "steps");
    private static final Set<String> STEP_KEYS = Set.of(
            "id", "template", "substrate", "inputs", "outputs", "product");

    private static volatile List<Chain> chains = List.of();
    private static volatile Map<String, Chain> byId = Map.of();
    private static volatile boolean loaded;
    /**
     * P3b-3/P3b-5a active-view filter: true hides the bundled authored chain
     * catalog from every query. Installed from the administrative control plane
     * or the internal test seam; false by default.
     */
    private static volatile boolean officialFilterEnabledForTests;

    private RouteChainRegistry()
    {
    }

    /**
     * One template-backed transformation inside a chain.
     *
     * @param id        step id unique inside the chain
     * @param template  reaction-family template id that carries the step
     * @param substrate substance transformed by the step (must be one of {@code inputs})
     * @param inputs    full reactant side (all substances the template consumes)
     * @param outputs   full product side (all substances the template produces)
     * @param product   output that feeds the next step (must be one of {@code outputs})
     */
    public record Step(
            String id,
            String template,
            String substrate,
            List<String> inputs,
            List<String> outputs,
            String product)
    {
        public Step
        {
            id = requireId(id, "step id");
            template = requireId(template, "template");
            substrate = requireId(substrate, "substrate");
            product = requireId(product, "product");
            inputs = requireSubstances(inputs, "inputs");
            outputs = requireSubstances(outputs, "outputs");
            if (!inputs.contains(substrate))
                throw new IllegalArgumentException("step " + id + ": substrate '" + substrate
                        + "' must be one of its inputs " + inputs);
            if (!outputs.contains(product))
                throw new IllegalArgumentException("step " + id + ": product '" + product
                        + "' must be one of its outputs " + outputs);
        }

        /** True when this step consumes (or requires as catalyst scope) the substance. */
        public boolean consumes(String substanceId)
        {
            String wanted = normalizeToken(substanceId);
            return !wanted.isEmpty() && inputs.contains(wanted);
        }

        /** True when this step lists the substance on its output side. */
        public boolean produces(String substanceId)
        {
            String wanted = normalizeToken(substanceId);
            return !wanted.isEmpty() && outputs.contains(wanted);
        }
    }

    /**
     * One authored reaction chain.
     *
     * @param id                unique chain id
     * @param nameEn            English display name
     * @param nameZh            Chinese display name
     * @param target            final product substance id
     * @param startingMaterials external feeds: step inputs not produced by an earlier step
     * @param steps             ordered steps, at least {@value #MIN_STEPS}
     */
    public record Chain(
            String id,
            String nameEn,
            String nameZh,
            String target,
            List<String> startingMaterials,
            List<Step> steps)
    {
        public Chain
        {
            id = requireId(id, "chain id");
            nameEn = requireText(nameEn, "name_en", id);
            nameZh = requireText(nameZh, "name_zh", id);
            target = requireId(target, "target");
            startingMaterials = requireSubstances(startingMaterials, "starting_materials");
            if (steps == null || steps.isEmpty())
                throw new IllegalArgumentException("chain " + id + ": steps must not be empty");
            if (steps.size() < MIN_STEPS)
                throw new IllegalArgumentException("chain " + id + ": needs at least " + MIN_STEPS
                        + " steps (A->B->C->D), got " + steps.size());
            List<Step> copy = new ArrayList<>(steps.size());
            Set<String> stepIds = new LinkedHashSet<>();
            for (Step step : steps)
            {
                if (step == null) throw new IllegalArgumentException("chain " + id + ": null step");
                if (!stepIds.add(step.id()))
                    throw new IllegalArgumentException("chain " + id + ": duplicate step id '" + step.id() + "'");
                copy.add(step);
            }
            steps = List.copyOf(copy);
            for (int index = 1; index < steps.size(); index++)
            {
                if (!steps.get(index).substrate().equals(steps.get(index - 1).product()))
                    throw new IllegalArgumentException("chain " + id + ": step '" + steps.get(index).id()
                            + "' substrate " + steps.get(index).substrate() + " does not continue step '"
                            + steps.get(index - 1).id() + "' product " + steps.get(index - 1).product());
            }
            if (!steps.get(steps.size() - 1).product().equals(target))
                throw new IllegalArgumentException("chain " + id + ": target " + target
                        + " must be the final step's product " + steps.get(steps.size() - 1).product());

            Set<String> external = new LinkedHashSet<>();
            Set<String> produced = new LinkedHashSet<>();
            for (Step step : steps)
            {
                for (String input : step.inputs())
                    if (!produced.contains(input)) external.add(input);
                produced.addAll(step.outputs());
            }
            Set<String> declared = new LinkedHashSet<>(startingMaterials);
            if (!declared.equals(external))
                throw new IllegalArgumentException("chain " + id + ": starting_materials must equal the external step inputs "
                        + external + ", got " + startingMaterials);
            if (declared.contains(target))
                throw new IllegalArgumentException("chain " + id + ": target " + target
                        + " must not be one of its starting materials");
            for (int index = 0; index < steps.size() - 1; index++)
                if (steps.get(index).produces(target))
                    throw new IllegalArgumentException("chain " + id + ": target " + target
                            + " must be produced only by the final step, not step '" + steps.get(index).id() + "'");
        }

        /** Main path substances A, B, C, D (one more entry than {@link #steps}). */
        public List<String> path()
        {
            List<String> out = new ArrayList<>(steps.size() + 1);
            out.add(steps.get(0).substrate());
            for (Step step : steps) out.add(step.product());
            return List.copyOf(out);
        }

        /** Every substance mentioned by the chain (substrates, reactants, products), in first-seen order. */
        public List<String> substances()
        {
            Set<String> all = new LinkedHashSet<>(path());
            for (Step step : steps)
            {
                all.addAll(step.inputs());
                all.addAll(step.outputs());
            }
            return List.copyOf(all);
        }

        /** True when the chain mentions the substance at any node or co-reactant position. */
        public boolean containing(String substanceId)
        {
            String wanted = normalizeToken(substanceId);
            return !wanted.isEmpty() && substances().contains(wanted);
        }

        /** Template ids in step order. */
        public List<String> templates()
        {
            List<String> out = new ArrayList<>(steps.size());
            for (Step step : steps) out.add(step.template());
            return List.copyOf(out);
        }
    }

    /**
     * Loads the bundled chain table once; safe to call on every query.
     *
     * @return the number of authored chains
     * @throws IllegalStateException when the bundled document is missing or malformed
     */
    public static synchronized int ensureLoaded()
    {
        if (loaded) return chains.size();
        List<Chain> parsed = readBundled();
        Map<String, Chain> sorted = new TreeMap<>();
        for (Chain chain : parsed)
        {
            Chain previous = sorted.put(chain.id(), chain);
            if (previous != null)
                throw new IllegalArgumentException("duplicate route chain id: " + chain.id());
        }
        byId = Map.copyOf(sorted);
        chains = List.copyOf(sorted.values());
        loaded = true;
        return chains.size();
    }

    /** Drops the cache and reloads the bundled chains. */
    public static synchronized int reload()
    {
        loaded = false;
        chains = List.of();
        byId = Map.of();
        return ensureLoaded();
    }

    /**
     * Installs or clears the official-catalog filter for the bundled chains
     * (control-plane {@code chemical_official} disable or the internal test
     * seam). The raw table still loads for rollback/tests, but {@link #count},
     * {@link #all}, {@link #find}, {@link #forTarget}, {@link #containing} and
     * {@link #startingFrom} report nothing while the filter is installed.
     */
    public static synchronized void setOfficialFilterEnabledForTests(boolean enabled)
    {
        officialFilterEnabledForTests = enabled;
    }

    /** True when the official-catalog filter is installed (control plane or test seam). */
    public static boolean isOfficialFilterEnabledForTests()
    {
        return officialFilterEnabledForTests;
    }

    /** Number of authored chains. */
    public static int count()
    {
        if (officialFilterEnabledForTests) return 0;
        ensureLoaded();
        return chains.size();
    }

    /** Every chain, sorted by id. */
    public static List<Chain> all()
    {
        if (officialFilterEnabledForTests) return List.of();
        ensureLoaded();
        return List.copyOf(chains);
    }

    /** Looks one chain up by id; empty when unknown. */
    public static Optional<Chain> find(String id)
    {
        if (officialFilterEnabledForTests) return Optional.empty();
        ensureLoaded();
        String key = normalizeToken(id);
        if (key.isEmpty()) return Optional.empty();
        return Optional.ofNullable(byId.get(key));
    }

    /** Chains whose final product is the given substance id, sorted by id. */
    public static List<Chain> forTarget(String target)
    {
        if (officialFilterEnabledForTests) return List.of();
        ensureLoaded();
        String wanted = normalizeToken(target);
        if (wanted.isEmpty()) return List.of();
        List<Chain> out = new ArrayList<>();
        for (Chain chain : chains)
            if (chain.target().equals(wanted)) out.add(chain);
        return List.copyOf(out);
    }

    /** Chains that mention the given substance anywhere (path node or co-reactant), sorted by id. */
    public static List<Chain> containing(String substanceId)
    {
        if (officialFilterEnabledForTests) return List.of();
        ensureLoaded();
        String wanted = normalizeToken(substanceId);
        if (wanted.isEmpty()) return List.of();
        List<Chain> out = new ArrayList<>();
        for (Chain chain : chains)
            if (chain.containing(wanted)) out.add(chain);
        return List.copyOf(out);
    }

    /** Chains whose first substrate is the given substance, sorted by id. */
    public static List<Chain> startingFrom(String substanceId)
    {
        if (officialFilterEnabledForTests) return List.of();
        ensureLoaded();
        String wanted = normalizeToken(substanceId);
        if (wanted.isEmpty()) return List.of();
        List<Chain> out = new ArrayList<>();
        for (Chain chain : chains)
            if (chain.steps().get(0).substrate().equals(wanted)) out.add(chain);
        return List.copyOf(out);
    }

    // ------------------------------------------------------------- parsing ----

    /** Parses a chain document; duplicate ids, unknown keys and broken continuity are rejected. */
    public static List<Chain> parse(String json)
    {
        return parse(json, "route chains");
    }

    /** Parses a chain document and reports errors with the supplied source name. */
    public static List<Chain> parse(String json, String sourceName)
    {
        String where = sourceName == null || sourceName.isBlank() ? "route chains" : sourceName;
        if (json == null || json.isBlank())
            throw new IllegalArgumentException(where + ": route chain JSON is empty");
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
            throw new IllegalArgumentException(where + ": expected a JSON object with a 'chains' array");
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
        JsonElement entriesValue = document.get("chains");
        if (entriesValue == null || !entriesValue.isJsonArray())
            throw new IllegalArgumentException(where + ": missing 'chains' array");
        JsonArray entries = entriesValue.getAsJsonArray();
        if (entries.isEmpty())
            throw new IllegalArgumentException(where + ": 'chains' must not be empty");
        List<Chain> parsed = new ArrayList<>(entries.size());
        Set<String> ids = new LinkedHashSet<>();
        for (int index = 0; index < entries.size(); index++)
        {
            String chainWhere = where + " chains[" + index + "]";
            JsonElement element = entries.get(index);
            if (element == null || !element.isJsonObject())
                throw new IllegalArgumentException(chainWhere + ": expected a JSON object");
            Chain chain = parseChain(element.getAsJsonObject(), chainWhere);
            if (!ids.add(chain.id()))
                throw new IllegalArgumentException(chainWhere + ": duplicate chain id '" + chain.id() + "'");
            parsed.add(chain);
        }
        return List.copyOf(parsed);
    }

    private static Chain parseChain(JsonObject object, String where)
    {
        for (String key : object.keySet())
            if (!CHAIN_KEYS.contains(key))
                throw new IllegalArgumentException(where + ": unknown key '" + key + "'");
        String id = requireString(object, "id", where);
        String nameEn = requireString(object, "name_en", where);
        String nameZh = requireString(object, "name_zh", where);
        String target = requireString(object, "target", where);
        List<String> startingMaterials = requireStringArray(object, "starting_materials", where);
        JsonElement stepsValue = object.get("steps");
        if (stepsValue == null || !stepsValue.isJsonArray())
            throw new IllegalArgumentException(where + ": 'steps' must be an array");
        JsonArray stepArray = stepsValue.getAsJsonArray();
        List<Step> steps = new ArrayList<>(stepArray.size());
        for (int index = 0; index < stepArray.size(); index++)
        {
            String stepWhere = where + " steps[" + index + "]";
            JsonElement element = stepArray.get(index);
            if (element == null || !element.isJsonObject())
                throw new IllegalArgumentException(stepWhere + ": expected a JSON object");
            steps.add(parseStep(element.getAsJsonObject(), stepWhere));
        }
        try
        {
            return new Chain(id, nameEn, nameZh, target, startingMaterials, steps);
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static Step parseStep(JsonObject object, String where)
    {
        for (String key : object.keySet())
            if (!STEP_KEYS.contains(key))
                throw new IllegalArgumentException(where + ": unknown key '" + key + "'");
        String id = requireString(object, "id", where);
        String template = requireString(object, "template", where);
        String substrate = requireString(object, "substrate", where);
        List<String> inputs = requireStringArray(object, "inputs", where);
        List<String> outputs = requireStringArray(object, "outputs", where);
        String product = requireString(object, "product", where);
        try
        {
            return new Step(id, template, substrate, inputs, outputs, product);
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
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

    private static List<String> requireStringArray(JsonObject object, String key, String where)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonArray())
            throw new IllegalArgumentException(where + ": '" + key + "' must be an array");
        List<String> out = new ArrayList<>();
        for (JsonElement element : value.getAsJsonArray())
        {
            if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException(where + ": '" + key + "' must hold substance id strings");
            out.add(element.getAsString());
        }
        return out;
    }

    private static List<Chain> readBundled()
    {
        try (InputStream stream = RouteChainRegistry.class.getResourceAsStream(RESOURCE))
        {
            if (stream == null)
                throw new IllegalStateException("bundled route chains not found: " + RESOURCE);
            return parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8), "bundled " + RESOURCE);
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled route chains " + RESOURCE, e);
        }
    }

    private static List<String> requireSubstances(List<String> ids, String field)
    {
        if (ids == null || ids.isEmpty())
            throw new IllegalArgumentException(field + " must not be empty");
        Set<String> unique = new LinkedHashSet<>();
        for (String id : ids)
            unique.add(requireId(id, field));
        if (unique.size() != ids.size())
            throw new IllegalArgumentException(field + " must not contain duplicates");
        return List.copyOf(unique);
    }

    private static String requireId(String value, String field)
    {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        String normalized = normalizeToken(value);
        if (!ID_PATTERN.matcher(normalized).matches())
            throw new IllegalArgumentException(field + " must match [a-z0-9_]+: '" + value + "'");
        return normalized;
    }

    private static String requireText(String value, String field, String id)
    {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("chain " + id + ": " + field + " must not be blank");
        return value.trim();
    }

    /** Case/space/dash-insensitive id normalisation shared with the other registries. */
    public static String normalizeToken(String value)
    {
        if (value == null) return "";
        return value.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }
}
