package com.chemical.reaction.generator;

import com.chemical.chemistry.quality.BudgetGovernor;
import com.chemical.chemistry.quality.BudgetRegistry;
import com.chemical.chemistry.template.ReactionFamilyTemplate;
import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.chemical.chemistry.template.TemplateConditions;
import com.chemical.chemistry.template.TemplateEvidence;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * P6b.6: the data-driven proposal engine over the authored generator rules.
 *
 * <p>It answers "which reaction templates are documented for this target
 * category" from {@code data/chemical/generator/rules.json}. It deliberately
 * has no Minecraft dependency: the console command, the docs and the JUnit
 * tests all use this same class.</p>
 *
 * <p>The engine is not a feasibility oracle. A rule is a TEMPLATE candidate:
 * {@link ProposalRule#source()} is {@value ProposalRule#SOURCE_TEMPLATE} and the
 * command labels every match {@code verified=false, feasibility=UNKNOWN}. The
 * engine never invents a rule, never derives a capability from a species name
 * and never turns a missing dataset into an empty "it works" answer: a
 * malformed document raises instead of silently dropping entries.</p>
 */
public final class ProposalEngine
{
    /** Bundled rule dataset inside the mod jar and on the test classpath. */
    public static final String RESOURCE = "/data/chemical/generator/rules.json";

    /** Supported document schema version. */
    public static final int SCHEMA_VERSION = 1;

    /** Keys a rule object may declare; anything else is a data typo and rejected. */
    private static final Set<String> RULE_KEYS =
            Set.of("id", "target", "required_capabilities", "source");

    private static volatile ProposalEngine bundled;

    /**
     * V3.1/V15: one reaction-family template candidate for a queried target.
     *
     * <p>A template is data provenance, not a verified route, so
     * {@link #verified()} is always false. The legacy
     * {@link #confidence()} / {@link #feasibility()} pair is kept for existing
     * callers: an {@code ESTIMATED} template is a definite (if estimated)
     * statement and is therefore rendered {@code feasibility=ESTIMATED}, not
     * UNKNOWN; the fallback label is UNKNOWN when no estimate exists.</p>
     *
     * <p>V15 adds the two axes required by the design. The scientific axis is
     * the four-class evidence of {@link TemplateEvidence}:
     * {@code LITERATURE} (all participants have Gibbs literature values),
     * {@code DATA_SUPPORTED} (authored reaction data or substance properties
     * support the shape), {@code ESTIMATED} (template rule only) or
     * {@code UNKNOWN} (missing data). The execution axis is
     * {@code EXECUTABLE / CONDITIONAL / UNKNOWN}, derived from the authored
     * {@link TemplateConditions} entry. A candidate with UNKNOWN execution is
     * never {@link #executable()}: a missing condition entry is not guessed.</p>
     *
     * @param template              matched family template
     * @param confidence            authored confidence token (ESTIMATED)
     * @param feasibility           legacy report label derived from the confidence
     * @param scientificConfidence  V15 credibility axis: LITERATURE, ESTIMATED or UNKNOWN
     * @param executionState        V15 execution axis: EXECUTABLE, CONDITIONAL or UNKNOWN
     */
    public record TemplateCandidate(ReactionFamilyTemplate template, String confidence, String feasibility,
                                    String scientificConfidence, String executionState)
    {
        public TemplateCandidate
        {
            if (template == null) throw new IllegalArgumentException("template is required");
            if (confidence == null || confidence.isBlank())
                throw new IllegalArgumentException("template confidence is required");
            if (feasibility == null || feasibility.isBlank())
                throw new IllegalArgumentException("template feasibility is required");
            TemplateConditions.Evidence evidence = TemplateConditions.Evidence.fromToken(scientificConfidence);
            if (evidence == null)
                throw new IllegalArgumentException(
                        "candidate scientific confidence must be LITERATURE, ESTIMATED or UNKNOWN");
            scientificConfidence = evidence.token();
            TemplateConditions.Execution execution = TemplateConditions.Execution.fromToken(executionState);
            if (execution == null)
                throw new IllegalArgumentException(
                        "candidate execution state must be EXECUTABLE, CONDITIONAL or UNKNOWN");
            executionState = execution.token();
        }

        /**
         * Legacy three-argument constructor. The scientific axis is mapped from
         * the confidence token and the execution axis from the authored
         * condition gate (UNKNOWN when no conditions exist).
         */
        public TemplateCandidate(ReactionFamilyTemplate template, String confidence, String feasibility)
        {
            this(template, confidence, feasibility,
                    template == null ? TemplateConditions.Evidence.UNKNOWN.token()
                            : TemplateEvidence.classify(template).token(),
                    template == null ? TemplateConditions.Execution.UNKNOWN.token()
                            : TemplateConditions.evaluate(template.id(), null).execution().token());
        }

        /** Candidate for one template; the execution axis comes from the authored condition gate. */
        public static TemplateCandidate of(ReactionFamilyTemplate template)
        {
            return of(template, null);
        }

        /** Candidate for one template evaluated against an explicit environment. */
        public static TemplateCandidate of(ReactionFamilyTemplate template, TemplateConditions.Environment environment)
        {
            if (template == null) throw new IllegalArgumentException("template is required");
            String confidence = template.confidence();
            String feasibility = ReactionFamilyTemplate.CONFIDENCE_ESTIMATED.equalsIgnoreCase(confidence)
                    ? ReactionFamilyTemplate.CONFIDENCE_ESTIMATED
                    : "UNKNOWN";
            TemplateConditions.Evidence evidence = TemplateEvidence.classify(template);
            TemplateConditions.Evaluation evaluation = TemplateConditions.evaluate(template.id(), environment);
            return new TemplateCandidate(template, confidence, feasibility, evidence.token(),
                    evaluation.execution().token());
        }

        /** A template candidate is never verified; only authored reaction data is. */
        public boolean verified()
        {
            return false;
        }

        /**
         * True only when every authored condition gate is satisfied. UNKNOWN
         * (no conditions) and CONDITIONAL (not verified yet) are not feasible
         * claims and return false.
         */
        public boolean executable()
        {
            return TemplateConditions.Execution.EXECUTABLE.token().equals(executionState);
        }

        public String id()
        {
            return template.id();
        }

        public String family()
        {
            return template.family().token();
        }

        public double estimatedDeltaGKjPerMol()
        {
            return template.estimatedDeltaGKjPerMol();
        }
    }

    private final List<ProposalRule> rules;

    private ProposalEngine(List<ProposalRule> rules)
    {
        this.rules = List.copyOf(rules);
    }

    /**
     * The shipped rule set, parsed once from {@link #RESOURCE}.
     *
     * @throws IllegalStateException when the bundled resource is missing or malformed
     */
    public static ProposalEngine load()
    {
        ProposalEngine current = bundled;
        if (current == null) current = loadBundled();
        return current;
    }

    /** Drops the cached bundled rule set; the next {@link #load()} re-reads it. */
    public static synchronized void invalidate()
    {
        bundled = null;
    }

    private static synchronized ProposalEngine loadBundled()
    {
        ProposalEngine current = bundled;
        if (current != null) return current;
        try (InputStream stream = ProposalEngine.class.getResourceAsStream(RESOURCE))
        {
            if (stream == null)
                throw new IllegalStateException("bundled generator rules not found: " + RESOURCE);
            String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            current = parse(json, "bundled " + RESOURCE);
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled generator rules " + RESOURCE, e);
        }
        bundled = current;
        return current;
    }

    /** Engine over an explicit rule collection (data packs, tests, content packs). */
    public static ProposalEngine of(Collection<ProposalRule> rules)
    {
        if (rules == null) throw new IllegalArgumentException("rules are required");
        List<ProposalRule> copy = new ArrayList<>(rules);
        Set<String> ids = new HashSet<>();
        for (ProposalRule rule : copy)
        {
            if (rule == null) throw new IllegalArgumentException("null proposal rule");
            if (!ids.add(rule.id()))
                throw new IllegalArgumentException("duplicate proposal rule id: " + rule.id());
        }
        copy.sort((a, b) -> a.id().compareTo(b.id()));
        return new ProposalEngine(copy);
    }

    /** Every loaded rule, sorted by id. */
    public List<ProposalRule> rules()
    {
        return rules;
    }

    /** Rules that target the given category token (case/space/dash insensitive). */
    public List<ProposalRule> candidates(String target)
    {
        return candidates(target, List.of());
    }

    /**
     * Rules that target {@code target} or any of the given target tags.
     *
     * <p>A tag is usually a functional-group name or a capability tag of the
     * target substance, as declared by the data layer. Passing the tags a
     * caller has actually resolved keeps the match honest: nothing is inferred
     * here.</p>
     */
    public List<ProposalRule> candidates(String target, Collection<String> targetTags)
    {
        Set<String> wanted = new HashSet<>();
        String normalized = ProposalRule.normalizeToken(target);
        if (!normalized.isEmpty()) wanted.add(normalized);
        if (targetTags != null)
            for (String tag : targetTags)
            {
                String token = ProposalRule.normalizeToken(tag);
                if (!token.isEmpty()) wanted.add(token);
            }
        if (wanted.isEmpty()) return List.of();
        List<ProposalRule> out = new ArrayList<>();
        for (ProposalRule rule : rules)
            if (wanted.contains(rule.target())) out.add(rule);
        return List.copyOf(out);
    }

    /** Rules requiring the given capability tag, sorted by id. */
    public List<ProposalRule> rulesRequiring(String capabilityTag)
    {
        String token = capabilityTag == null ? "" : capabilityTag.trim().toUpperCase(Locale.ROOT);
        if (token.isEmpty()) return List.of();
        List<ProposalRule> out = new ArrayList<>();
        for (ProposalRule rule : rules)
            if (rule.requiredCapabilities().contains(token)) out.add(rule);
        return List.copyOf(out);
    }

    /**
     * V3.1: reaction-family templates whose authored product side names
     * {@code target} as a substance id. This is the data-driven counterpart of
     * the category rules above: the target here is a concrete product
     * substance, and each match keeps {@code verified=false} plus its
     * ESTIMATED confidence (never UNKNOWN for an ESTIMATED template).
     *
     * <p>A target that no template produces yields an empty list: the report
     * then states UNKNOWN instead of inventing a candidate. The registry is
     * loaded lazily from the classpath; an unreadable/malformed bundle raises
     * rather than silently dropping templates.</p>
     *
     * <p>V15: the candidate carries the dual axis. The scientific axis stays
     * ESTIMATED for the authored templates; the execution axis is evaluated
     * against the authored condition gate with no environment, so it is
     * CONDITIONAL when conditions exist and UNKNOWN otherwise. Use
     * {@link #templateCandidates(String, TemplateConditions.Environment)} to
     * evaluate a concrete temperature/pressure/catalyst/UV environment.</p>
     */
    public List<TemplateCandidate> templateCandidates(String target)
    {
        return templateCandidates(target, null);
    }

    /**
     * V15 overload: reaction-family template candidates evaluated against an
     * explicit environment. A null environment is "not provided" and can never
     * produce EXECUTABLE.
     */
    public List<TemplateCandidate> templateCandidates(String target, TemplateConditions.Environment environment)
    {
        long startNanos = System.nanoTime();
        try
        {
            List<ReactionFamilyTemplate> matched = ReactionTemplateRegistry.producing(target);
            if (matched.isEmpty()) return List.of();
            // design-platform-quality §4 C: a degraded generator still answers, it
            // just returns a capped sample of the matches (never an empty answer).
            int limit = matched.size();
            if (BudgetGovernor.isDegraded(BudgetRegistry.GENERATOR))
            {
                double factor = BudgetGovernor.factor(BudgetRegistry.GENERATOR);
                limit = Math.max(1, (int) Math.ceil(matched.size() * factor));
            }
            List<TemplateCandidate> out = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) out.add(TemplateCandidate.of(matched.get(i), environment));
            return List.copyOf(out);
        }
        finally
        {
            BudgetGovernor.recordNanos(BudgetRegistry.GENERATOR, System.nanoTime() - startNanos);
        }
    }

    // ------------------------------------------------------------ parsing ----

    /** Parses a rule document; duplicate ids, unknown keys and bad sources are rejected. */
    public static ProposalEngine parse(String json)
    {
        return parse(json, "generator rules");
    }

    static ProposalEngine parse(String json, String sourceName)
    {
        String where = sourceName == null || sourceName.isBlank() ? "generator rules" : sourceName;
        if (json == null || json.isBlank())
            throw new IllegalArgumentException(where + ": generator rules JSON is empty");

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
            throw new IllegalArgumentException(where + ": expected a JSON object with a 'rules' array");
        JsonObject document = root.getAsJsonObject();
        if (document.has("schema"))
        {
            JsonElement schema = document.get("schema");
            if (!schema.isJsonPrimitive() || !schema.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException(where + ": 'schema' must be a number");
            double value = schema.getAsDouble();
            if (!Double.isFinite(value) || value != Math.rint(value) || (int) value != SCHEMA_VERSION)
                throw new IllegalArgumentException(where + ": unsupported schema " + schema);
        }

        JsonElement rulesValue = document.get("rules");
        if (rulesValue == null || !rulesValue.isJsonArray())
            throw new IllegalArgumentException(where + ": missing 'rules' array");
        JsonArray entries = rulesValue.getAsJsonArray();
        if (entries.isEmpty())
            throw new IllegalArgumentException(where + ": 'rules' must not be empty");

        List<ProposalRule> parsed = new ArrayList<>(entries.size());
        Set<String> ids = new HashSet<>();
        for (int index = 0; index < entries.size(); index++)
        {
            String ruleWhere = where + " rules[" + index + "]";
            JsonElement element = entries.get(index);
            if (!element.isJsonObject())
                throw new IllegalArgumentException(ruleWhere + ": expected a JSON object");
            ProposalRule rule = parseRule(element.getAsJsonObject(), ruleWhere);
            if (!ids.add(rule.id()))
                throw new IllegalArgumentException(ruleWhere + ": duplicate rule id '" + rule.id() + "'");
            parsed.add(rule);
        }
        return of(parsed);
    }

    private static ProposalRule parseRule(JsonObject object, String where)
    {
        for (String key : object.keySet())
            if (!RULE_KEYS.contains(key))
                throw new IllegalArgumentException(where + ": unknown key '" + key + "'");
        String id = requireString(object, "id", where);
        String target = requireString(object, "target", where);
        String source = requireString(object, "source", where);
        JsonElement capabilities = object.get("required_capabilities");
        if (capabilities == null || !capabilities.isJsonArray())
            throw new IllegalArgumentException(where + ": missing 'required_capabilities' array");
        List<String> tags = new ArrayList<>();
        for (JsonElement element : capabilities.getAsJsonArray())
        {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException(where + ": 'required_capabilities' must hold strings");
            String tag = element.getAsString().trim();
            if (tag.isEmpty())
                throw new IllegalArgumentException(where + ": 'required_capabilities' must not hold blanks");
            tags.add(tag);
        }
        return new ProposalRule(id, target, tags, source);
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
}
