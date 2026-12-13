package com.chemical.chemistry.hazard;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * V1.1 data-driven hazard classifier, expanded in V7.3.
 *
 * <p>Input: a {@link Substance} plus an optional {@link HazardAnnotation}
 * (the hand-written seed data). Output: a {@link HazardAssessment}. The
 * classifier never learns substance ids: the shipped
 * {@code data/chemical/hazards/rules.json} carries 25..32 rules whose match
 * predicates read the existing substance fields (id, formula, state, flags,
 * elements) and, optionally, the authored functional-group tags. Rules are
 * evaluated in file order; the first matching rule wins.
 * A substance with no matching rule and no handwritten annotation gets
 * {@link HazardAssessment#UNKNOWN} — the classifier does not guess.</p>
 *
 * <p>Handwritten data always beats rules. Because the 40 shipped handwritten
 * entries predate the classifier and carry levels only, the precedence is
 * resolved per field: a non-null handwritten field wins, and rules only fill
 * the fields the handwritten entry leaves missing. A completely handwritten
 * assessment therefore never consults a rule for its values.</p>
 *
 * <p>Rule semantics: {@code ids} and {@code formula_regex} form one identity
 * group (either may match); every other listed condition must also hold.
 * Within one condition list the values are OR-ed. A missing condition is not
 * constrained. {@code functional_groups_all}/{@code functional_groups_any}
 * read the optional authored structure tags (e.g. {@code nitro},
 * {@code peroxide}) so V7.3 rules can use element + structure instead of
 * formula text alone. A rule with no conditions is rejected so a malformed
 * data pack cannot turn into a catch-all.</p>
 *
 * <p><strong>Extensibility:</strong> the shipped file is the base table. A
 * data pack / companion mod may add a classpath
 * {@value #RULES_EXTRA_RESOURCE} document whose rules are appended after the
 * base rules (duplicate ids are rejected), or call
 * {@link #extendRulesJson(String, String)} at runtime. Built-in rules
 * therefore always keep first-match priority, and a pack cannot replace
 * them.</p>
 *
 * <p><strong>Problem:</strong> turn the shipped rule document plus hand-written
 * seed values into one deterministic four-dimension assessment, without
 * hard-coding substance ids in Java.</p>
 *
 * <p><strong>Invariants:</strong> hand-written non-null fields win per field;
 * rules run in file order and the first match wins; no match and no annotation
 * yields {@link HazardAssessment#UNKNOWN} rather than a guess; a null substance
 * yields UNKNOWN; the class holds no mutable per-call state, only the reloaded
 * static snapshot. <strong>Mutable state:</strong> the static snapshot and
 * loaded flag, swapped on reload.</p>
 *
 * <p><strong>Callers:</strong> {@link HazardRegistry} (the public assessment
 * view), {@code ChemicalCommands} for hazard inspection, and the headless
 * self-test/JUnit suites that check the textbook anchors and the precedence
 * rules.</p>
 */
public final class HazardClassifier
{
    /** Classpath location of the shipped rule data. */
    public static final String RULES_RESOURCE = "data/chemical/hazards/rules.json";
    /** Optional classpath extension document appended after the shipped rules. */
    public static final String RULES_EXTRA_RESOURCE = "data/chemical/hazards/rules_extra.json";
    /** Shipped rule-count contract: V7.3 requires at least 25 rules. */
    public static final int MIN_SHIPPED_RULES = 25;
    public static final int MAX_SHIPPED_RULES = 32;

    /** Chemical element token inside a formula: {@code CuSO4} -> Cu, S, O. */
    private static final Pattern ELEMENT_TOKEN = Pattern.compile("[A-Z][a-z]?");

    private static volatile Snapshot snapshot = Snapshot.empty();
    private static volatile boolean loaded = false;

    private HazardClassifier()
    {
    }

    /**
     * Rule-only assessment. Handwritten data is not consulted, so this is the
     * "what would the classifier estimate" view used by precedence tests and
     * audits.
     */
    public static HazardAssessment classify(Substance substance)
    {
        return classify(substance, null);
    }

    /**
     * Assessment with optional handwritten annotation; non-null handwritten
     * fields win over the rule result.
     */
    public static HazardAssessment classify(Substance substance, HazardAnnotation handwritten)
    {
        return classify(substance, handwritten, null);
    }

    /**
     * Assessment with explicit structure data. {@link HazardRegistry} passes
     * the functional-group tags loaded with the shipped catalog; callers that
     * have a {@link SpeciesExtras} snapshot (data packs, tests) can pass it
     * directly. A null snapshot simply leaves the structure conditions
     * unmatched instead of guessing.
     */
    public static HazardAssessment classify(Substance substance, HazardAnnotation handwritten,
                                            SpeciesExtras extras)
    {
        if (substance == null) return HazardAssessment.UNKNOWN;
        HazardAssessment estimated = ruleAssessment(substance, extras);
        if (handwritten == null || handwritten.isEmpty()) return estimated;
        return merge(handwritten, estimated);
    }

    /** Number of loaded rules (the shipped file must stay in 25..32). */
    public static int ruleCount()
    {
        return table().rules().size();
    }

    /** Ids of the loaded rules, in match order; useful for diagnostics. */
    public static List<String> ruleIds()
    {
        List<String> ids = new ArrayList<>();
        for (Rule rule : table().rules()) ids.add(rule.id());
        return List.copyOf(ids);
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        String json = readResource(RULES_RESOURCE);
        if (json == null)
        {
            warn("Hazard rule data {} is missing; every substance stays UNKNOWN", RULES_RESOURCE);
            return;
        }
        try
        {
            Snapshot base = parse(json, RULES_RESOURCE);
            String extraJson = readResource(RULES_EXTRA_RESOURCE);
            if (extraJson != null)
            {
                try
                {
                    base = append(base, parse(extraJson, RULES_EXTRA_RESOURCE));
                }
                catch (RuntimeException e)
                {
                    warn("Bad hazard rule extension {}; keeping the shipped rules only", RULES_EXTRA_RESOURCE);
                }
            }
            snapshot = base;
        }
        catch (RuntimeException e)
        {
            error("Bad hazard rule data " + RULES_RESOURCE + "; every substance stays UNKNOWN", e);
        }
    }

    /** Clears the rule table and reloads the shipped classpath rules. */
    public static synchronized void reload()
    {
        loaded = false;
        loadBuiltin();
    }

    /** Replaces the in-memory rules from a JSON document (tests / data packs). */
    public static synchronized void applyRulesJson(String json, String where)
    {
        snapshot = parse(json, where);
        loaded = true;
    }

    /**
     * Appends rules from a JSON document after the currently loaded table.
     * This is the runtime extension hook for data packs: shipped rules keep
     * first-match priority and duplicate ids are rejected (first wins).
     */
    public static synchronized void extendRulesJson(String json, String where)
    {
        snapshot = append(table(), parse(json, where));
        loaded = true;
    }

    /** Appends {@code extra} after {@code base}, skipping duplicate ids. */
    private static Snapshot append(Snapshot base, Snapshot extra)
    {
        List<Rule> merged = new ArrayList<>(base.rules());
        Set<String> seen = new HashSet<>();
        for (Rule rule : base.rules()) seen.add(rule.id());
        for (Rule rule : extra.rules())
        {
            if (!seen.add(rule.id()))
            {
                warn("Hazard rule extension repeats id '{}'; the first rule wins", rule.id());
                continue;
            }
            merged.add(rule);
        }
        return new Snapshot(List.copyOf(merged));
    }

    private static Snapshot table()
    {
        if (!loaded) loadBuiltin();
        return snapshot;
    }

    private static HazardAssessment ruleAssessment(Substance substance, SpeciesExtras extras)
    {
        Set<String> elements = elementsOf(substance.formula());
        Set<String> groups = groupsOf(extras);
        for (Rule rule : table().rules())
        {
            if (!rule.match().matches(substance, elements, groups)) continue;
            return new HazardAssessment(rule.corrosive(), rule.flammable(), rule.toxic(), rule.reactive(),
                    rule.toxicClass(), rule.route(), rule.confidence());
        }
        return HazardAssessment.UNKNOWN;
    }

    /** Lower-cased authored functional-group tags; empty when no structure is authored. */
    private static Set<String> groupsOf(SpeciesExtras extras)
    {
        if (extras == null || extras.functionalGroups().isEmpty()) return Set.of();
        Set<String> groups = new LinkedHashSet<>();
        for (String group : extras.functionalGroups())
            if (group != null && !group.isBlank()) groups.add(group.trim().toLowerCase(Locale.ROOT));
        return Collections.unmodifiableSet(groups);
    }

    private static HazardAssessment merge(HazardAnnotation written, HazardAssessment estimated)
    {
        return new HazardAssessment(
                written.corrosiveLevel() != null ? written.corrosiveLevel() : estimated.corrosiveLevel(),
                written.flammableLevel() != null ? written.flammableLevel() : estimated.flammableLevel(),
                written.toxicLevel() != null ? written.toxicLevel() : estimated.toxicLevel(),
                written.reactiveLevel() != null ? written.reactiveLevel() : estimated.reactiveLevel(),
                written.toxicClass() != null ? written.toxicClass() : estimated.toxicClass(),
                written.route() != null ? written.route() : estimated.route(),
                Confidence.LITERATURE);
    }

    // ------------------------------------------------------------- parsing ----

    private static Snapshot parse(String json, String where)
    {
        JsonElement rootElement;
        try
        {
            rootElement = JsonParser.parseString(json);
        }
        catch (RuntimeException e)
        {
            throw new IllegalArgumentException(where + ": invalid JSON", e);
        }
        if (!rootElement.isJsonObject())
            throw new IllegalArgumentException(where + ": root must be an object");
        JsonElement rulesElement = rootElement.getAsJsonObject().get("rules");
        if (rulesElement == null || !rulesElement.isJsonArray())
            throw new IllegalArgumentException(where + ": 'rules' must be an array");

        Map<String, Rule> rules = new LinkedHashMap<>();
        for (JsonElement element : rulesElement.getAsJsonArray())
        {
            if (!element.isJsonObject())
            {
                warn("{}: ignoring a non-object hazard rule", where);
                continue;
            }
            Rule rule = parseRule(element.getAsJsonObject(), where);
            if (rule == null) continue;
            if (rules.containsKey(rule.id()))
            {
                warn("{}: duplicate hazard rule id '{}' (first wins)", where, rule.id());
                continue;
            }
            rules.put(rule.id(), rule);
        }
        return new Snapshot(rules.values().stream().toList());
    }

    private static Rule parseRule(JsonObject object, String where)
    {
        String id = string(object, "id");
        if (id == null || id.isBlank())
        {
            warn("{}: ignoring a hazard rule without an id", where);
            return null;
        }
        id = id.trim();
        JsonElement matchElement = object.get("match");
        if (matchElement == null || !matchElement.isJsonObject())
        {
            warn("{}: hazard rule '{}' has no 'match' object", where, id);
            return null;
        }
        JsonElement outputElement = object.get("output");
        if (outputElement == null || !outputElement.isJsonObject())
        {
            warn("{}: hazard rule '{}' has no 'output' object", where, id);
            return null;
        }
        JsonObject output = outputElement.getAsJsonObject();
        int corrosive = level(output, "corrosive", id, where);
        int flammable = level(output, "flammable", id, where);
        int toxic = level(output, "toxic", id, where);
        int reactive = level(output, "reactive", id, where);
        if (corrosive == Integer.MIN_VALUE || flammable == Integer.MIN_VALUE
                || toxic == Integer.MIN_VALUE || reactive == Integer.MIN_VALUE)
        {
            warn("{}: hazard rule '{}' has an invalid level field; skipped", where, id);
            return null;
        }
        if (corrosive <= 0 && flammable <= 0 && toxic <= 0 && reactive <= 0)
        {
            warn("{}: hazard rule '{}' only emits zero levels; skipped", where, id);
            return null;
        }
        ToxicClass toxicClass = parseClass(string(output, "toxic_class"), id, where);
        Route route = parseRoute(string(output, "route"), id, where);
        Confidence confidence = parseConfidence(string(output, "confidence"), id, where);
        Match match = parseMatch(matchElement.getAsJsonObject(), id, where);
        if (match == null) return null;
        return new Rule(id, match, corrosive, flammable, toxic, reactive, toxicClass, route, confidence,
                string(object, "comment"));
    }

    private static int level(JsonObject output, String key, String id, String where)
    {
        JsonElement value = output.get(key);
        if (value == null) return 0;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
        {
            warn("{}: hazard rule '{}' field '{}' must be a number; rule skipped", where, id, key);
            return Integer.MIN_VALUE;
        }
        int level = value.getAsInt();
        if (level < 0 || level > HazardAssessment.MAX_LEVEL)
        {
            warn("{}: hazard rule '{}' field '{}' level {} out of 0..{}; rule skipped",
                    where, id, key, level, HazardAssessment.MAX_LEVEL);
            return Integer.MIN_VALUE;
        }
        return level;
    }

    private static Match parseMatch(JsonObject match, String id, String where)
    {
        Set<String> ids = strings(match, "ids");
        Pattern formula = null;
        String formulaRegex = string(match, "formula_regex");
        if (formulaRegex != null && !formulaRegex.isBlank())
        {
            try
            {
                formula = Pattern.compile(formulaRegex);
            }
            catch (PatternSyntaxException e)
            {
                warn("{}: hazard rule '{}' has an invalid formula_regex ({}); rule skipped",
                        where, id, e.getDescription());
                return null;
            }
        }
        Set<String> flagsAll = lower(strings(match, "flags_all"));
        Set<String> flagsAny = lower(strings(match, "flags_any"));
        Set<String> elementsAll = upper(strings(match, "elements_all"));
        Set<String> elementsAny = upper(strings(match, "elements_any"));
        Set<String> groupsAll = lower(strings(match, "functional_groups_all"));
        Set<String> groupsAny = lower(strings(match, "functional_groups_any"));
        Set<SubstanceState> states = parseStates(strings(match, "states"), id, where);
        if (states == null) return null;
        if (ids.isEmpty() && formula == null && flagsAll.isEmpty() && flagsAny.isEmpty()
                && elementsAll.isEmpty() && elementsAny.isEmpty() && states.isEmpty()
                && groupsAll.isEmpty() && groupsAny.isEmpty())
        {
            warn("{}: hazard rule '{}' has no match conditions; skipped (a catch-all is a mistake)",
                    where, id);
            return null;
        }
        return new Match(ids, formula, flagsAll, flagsAny, states, elementsAll, elementsAny,
                groupsAll, groupsAny);
    }

    private static Set<SubstanceState> parseStates(Set<String> values, String id, String where)
    {
        if (values.isEmpty()) return Set.of();
        Set<SubstanceState> states = new LinkedHashSet<>();
        for (String value : values)
        {
            try
            {
                states.add(SubstanceState.from(value));
            }
            catch (RuntimeException e)
            {
                warn("{}: hazard rule '{}' has unknown state '{}'; rule skipped", where, id, value);
                return null;
            }
        }
        return Collections.unmodifiableSet(states);
    }

    private static ToxicClass parseClass(String value, String id, String where)
    {
        if (value == null) return ToxicClass.UNKNOWN;
        Optional<ToxicClass> parsed = ToxicClass.byKey(value);
        if (parsed.isEmpty())
        {
            warn("{}: hazard rule '{}' has unknown toxic_class '{}'; using UNKNOWN", where, id, value);
            return ToxicClass.UNKNOWN;
        }
        return parsed.get();
    }

    private static Route parseRoute(String value, String id, String where)
    {
        if (value == null) return Route.UNKNOWN;
        Optional<Route> parsed = Route.byKey(value);
        if (parsed.isEmpty())
        {
            warn("{}: hazard rule '{}' has unknown route '{}'; using UNKNOWN", where, id, value);
            return Route.UNKNOWN;
        }
        return parsed.get();
    }

    private static Confidence parseConfidence(String value, String id, String where)
    {
        if (value == null) return Confidence.ESTIMATED;
        Optional<Confidence> parsed = Confidence.byKey(value);
        if (parsed.isEmpty())
        {
            warn("{}: hazard rule '{}' has unknown confidence '{}'; using ESTIMATED", where, id, value);
            return Confidence.ESTIMATED;
        }
        return parsed.get();
    }

    private static Set<String> strings(JsonObject object, String key)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonArray()) return Set.of();
        Set<String> result = new LinkedHashSet<>();
        for (JsonElement element : value.getAsJsonArray())
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString())
                result.add(element.getAsString());
        return Collections.unmodifiableSet(result);
    }

    private static Set<String> lower(Set<String> values)
    {
        if (values.isEmpty()) return Set.of();
        Set<String> result = new LinkedHashSet<>();
        for (String value : values) result.add(value.trim().toLowerCase(Locale.ROOT));
        return Collections.unmodifiableSet(result);
    }

    private static Set<String> upper(Set<String> values)
    {
        if (values.isEmpty()) return Set.of();
        Set<String> result = new LinkedHashSet<>();
        for (String value : values) result.add(value.trim());
        return Collections.unmodifiableSet(result);
    }

    /** Chemical elements present in a formula: {@code CuSO4} -> {Cu, S, O}. */
    static Set<String> elementsOf(String formula)
    {
        if (formula == null || formula.isBlank()) return Set.of();
        Set<String> elements = new LinkedHashSet<>();
        java.util.regex.Matcher matcher = ELEMENT_TOKEN.matcher(formula);
        while (matcher.find()) elements.add(matcher.group());
        return Collections.unmodifiableSet(elements);
    }

    private static String string(JsonObject object, String key)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive()) return null;
        return value.getAsString();
    }

    private static String readResource(String path)
    {
        try (InputStream stream = HazardClassifier.class.getClassLoader().getResourceAsStream(path))
        {
            if (stream == null) return null;
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            warn("Failed to read {} from the classpath: {}", path, e.toString());
            return null;
        }
    }

    private static void warn(String message, Object... args)
    {
        try
        {
            com.chemical.ChemicalMod.LOGGER.warn(message, args);
        }
        catch (Throwable ignored)
        {
            // Pure-JUnit runs have no Forge logger; tolerance is the point.
        }
    }

    private static void error(String message, Throwable error)
    {
        try
        {
            com.chemical.ChemicalMod.LOGGER.error(message, error);
        }
        catch (Throwable ignored)
        {
            // Pure-JUnit runs have no Forge logger; tolerance is the point.
        }
    }

    // --------------------------------------------------------------- model ----

    /** Immutable rule snapshot swapped as a whole by {@link #reload()}. */
    private record Snapshot(List<Rule> rules)
    {
        static Snapshot empty()
        {
            return new Snapshot(List.of());
        }
    }

    private record Rule(String id, Match match, int corrosive, int flammable, int toxic, int reactive,
                        ToxicClass toxicClass, Route route, Confidence confidence, String comment)
    {
    }

    /**
     * One rule predicate. Identity ({@code ids}/{@code formula}) is an OR
     * group; every other set must also match. Empty sets are unconstrained.
     * {@code groupsAll}/{@code groupsAny} read the authored functional-group
     * tags of the substance (empty when no structure is authored).
     */
    private record Match(Set<String> ids, Pattern formula,
                         Set<String> flagsAll, Set<String> flagsAny,
                         Set<SubstanceState> states,
                         Set<String> elementsAll, Set<String> elementsAny,
                         Set<String> groupsAll, Set<String> groupsAny)
    {
        boolean matches(Substance substance, Set<String> elements, Set<String> groups)
        {
            if (!ids.isEmpty() || formula != null)
            {
                boolean identity = ids.contains(substance.id())
                        || (formula != null && formula.matcher(substance.formula()).find());
                if (!identity) return false;
            }
            if (!states.isEmpty() && !states.contains(substance.state())) return false;
            if (!flagsAll.isEmpty() && !substance.flags().containsAll(flagsAll)) return false;
            if (!flagsAny.isEmpty() && Collections.disjoint(flagsAny, substance.flags())) return false;
            if (!elementsAll.isEmpty() && !elements.containsAll(elementsAll)) return false;
            if (!elementsAny.isEmpty() && Collections.disjoint(elementsAny, elements)) return false;
            if (!groupsAll.isEmpty() && !groups.containsAll(groupsAll)) return false;
            if (!groupsAny.isEmpty() && Collections.disjoint(groupsAny, groups)) return false;
            return true;
        }
    }
}
