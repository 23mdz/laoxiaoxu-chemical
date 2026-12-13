package com.chemical.core.effect;

import com.chemical.core.sandbox.Atom;
import com.chemical.core.sandbox.Bond;
import com.chemical.core.sandbox.ElementTable;
import com.chemical.core.sandbox.FunctionalGroupMatcher;
import com.chemical.core.sandbox.FunctionalGroupPattern;
import com.chemical.core.sandbox.HydrogenNormalizer;
import com.chemical.core.sandbox.MolecularGraph;
import com.chemical.core.sandbox.PatternJson;
import com.chemical.core.species.SpeciesApi;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Structure-activity (SAR) inference: molecular structure or functional group
 * tags in, per-dimension effect levels out. V7.4 ships eighteen rules and
 * eighteen effect categories: the eight dose dimensions of
 * {@link EffectRegistry} (design order preserved) plus ten SAR-only inference
 * categories declared by the rule document (anti-inflammatory, antitussive,
 * anticholinergic, diuretic, beta-blocker, antidepressant, anticonvulsant,
 * anticoagulant, hypoglycemic, local anaesthetic). The dose registry stays at
 * eight dimensions; the ten extra categories are inference labels and carry no
 * {@code drugs.json} dose rows.
 *
 * <p>This is a <em>rule-matching</em> engine, not a QSAR predictor. The shipped
 * table {@code data/chemical/effects/sar_rules.json} declares substructure
 * patterns (reusing {@link FunctionalGroupMatcher} on
 * {@link MolecularGraph}), aromatic-ring and element-count features, and a
 * functional-group tag fallback for species that have no authored graph. Each
 * matching rule contributes a level 1..5 on one or more declared dimensions
 * (design-drug-effects §3/§3.5) together with the three-state provenance
 * {@link Confidence}: {@link Confidence#LITERATURE} only for a rule with a
 * literature anchor (aspirin, paracetamol, benzocaine, caffeine), {@link
 * Confidence#ESTIMATED} for a scaffold approximation (every V7.4 addition), and
 * no effect at all when nothing matches.</p>
 *
 * <p>Honest boundary: the coverage of the rule table is the ceiling. An
 * unmatched molecule yields {@link Assessment#unknown()} — every dimension is
 * level 0 with {@link Confidence#UNKNOWN}. The engine never guesses a default
 * effect. Hand-written drug entries in {@code drugs.json} always win: when the
 * caller passes a species/drug id that the hand-written table covers (directly
 * or through the {@code handwritten} alias table in the SAR rules), the engine
 * returns {@link Assessment#handwritten(String)} instead of inferring, so it
 * cannot overwrite the authored entry.</p>
 *
 * <p>Pure Java (Gson + the sandbox package), no Minecraft imports. The table is
 * loaded lazily and swapped atomically; {@link #applyRulesJson} replaces it and
 * {@link #addRulesJson} merges one data-pack document so a content pack can add
 * a dimension, pattern or rule without touching Java.</p>
 */
public final class SarEngine
{
    /** Classpath location of the shipped SAR rule data. */
    public static final String RULES_RESOURCE = "data/chemical/effects/sar_rules.json";
    /** Shipped rule-count contract for V7.4 (exactly eighteen effect-category rules). */
    public static final int MIN_SHIPPED_RULES = 18;
    public static final int MAX_SHIPPED_RULES = 18;

    /** Lowest inferred effect level (0 = no effect, not authored in a rule). */
    public static final int MIN_LEVEL = 1;
    /** Highest inferred effect level (the design caps every dimension at 5). */
    public static final int MAX_LEVEL = 5;

    private static final Set<String> RULE_FIELDS =
            Set.of("id", "comment", "reference", "confidence", "match", "tags", "effects");
    private static final Set<String> MATCH_FIELDS =
            Set.of("aromatic_rings", "min_atoms", "elements", "subgraphs");
    private static final Set<String> TAG_MATCH_FIELDS = Set.of("all", "any", "none");
    private static final Set<String> PATTERN_FIELDS = Set.of("id", "name", "description", "atoms", "bonds");
    private static final Set<String> DIMENSION_FIELDS = Set.of("id", "label");

    /** Shared matcher: its bounded LRU is the only cache the engine needs. */
    private static final FunctionalGroupMatcher MATCHER = new FunctionalGroupMatcher(256);

    private static volatile Snapshot snapshot = Snapshot.empty();
    private static volatile boolean loaded = false;

    private SarEngine()
    {
    }

    /** Three-state provenance of one inferred level. */
    public enum Confidence
    {
        /** Rule carries a textbook / literature anchor (the four named drugs). */
        LITERATURE(2),
        /** Rule is a scaffold approximation; the game value is an estimate. */
        ESTIMATED(1),
        /** No rule matched; the engine refuses to guess. */
        UNKNOWN(0);

        private final int rank;

        Confidence(int rank)
        {
            this.rank = rank;
        }

        /** Lower-case JSON key, e.g. {@code "estimated"}. */
        public String key()
        {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Optional<Confidence> byKey(String key)
        {
            if (key == null) return Optional.empty();
            String normalized = key.trim().toLowerCase(Locale.ROOT);
            for (Confidence value : values())
                if (value.key().equals(normalized)) return Optional.of(value);
            return Optional.empty();
        }

        boolean strongerThan(Confidence other)
        {
            return rank > other.rank;
        }
    }

    /** One inferred dimension level; UNKNOWN never appears in a known effect. */
    public record Effect(String dimension, int level, Confidence confidence)
    {
        public Effect
        {
            if (dimension == null || dimension.isBlank())
                throw new IllegalArgumentException("effect dimension must not be blank");
            dimension = dimension.trim().toLowerCase(Locale.ROOT);
            if (!isKnownDimension(dimension))
                throw new IllegalArgumentException("unknown drug dimension '" + dimension + "'");
            if (level < MIN_LEVEL || level > MAX_LEVEL)
                throw new IllegalArgumentException("effect level must be " + MIN_LEVEL + ".." + MAX_LEVEL
                        + ", got " + level);
            if (confidence == null || confidence == Confidence.UNKNOWN)
                throw new IllegalArgumentException("a known effect must carry LITERATURE or ESTIMATED confidence");
        }
    }

    /**
     * Result of one inference. Either {@code effects} is non-empty (structure
     * matched one or more rules) or the assessment is {@link #unknown()}.
     * {@code handwrittenDrugId} marks the hand-written {@code drugs.json} escape:
     * the table owns the numbers, so {@code effects} is empty and the caller must
     * not apply SAR levels on top.
     */
    public record Assessment(String handwrittenDrugId, List<Effect> effects)
    {
        public Assessment
        {
            if (handwrittenDrugId != null && handwrittenDrugId.isBlank())
                throw new IllegalArgumentException("handwritten drug id must not be blank");
            effects = effects == null ? List.of() : List.copyOf(effects);
            Set<String> dimensions = new LinkedHashSet<>();
            for (Effect effect : effects)
                if (!dimensions.add(effect.dimension()))
                    throw new IllegalArgumentException("duplicate inferred dimension '" + effect.dimension() + "'");
            if (handwrittenDrugId != null && !effects.isEmpty())
                throw new IllegalArgumentException("a handwritten assessment cannot also carry inferred effects");
        }

        /** True when a hand-written drug entry covers this species (SAR must stand down). */
        public boolean handwritten()
        {
            return handwrittenDrugId != null;
        }

        /** True when no rule matched and no handwritten entry covers the input. */
        public boolean isUnknown()
        {
            return handwrittenDrugId == null && effects.isEmpty();
        }

        /** Inferred level of one dimension; 0 when the dimension has no effect. */
        public int level(String dimension)
        {
            if (dimension == null) return 0;
            String key = dimension.trim().toLowerCase(Locale.ROOT);
            for (Effect effect : effects)
                if (effect.dimension().equals(key)) return effect.level();
            return 0;
        }

        /** Confidence of one dimension; UNKNOWN when its level is 0. */
        public Confidence confidence(String dimension)
        {
            if (dimension == null) return Confidence.UNKNOWN;
            String key = dimension.trim().toLowerCase(Locale.ROOT);
            for (Effect effect : effects)
                if (effect.dimension().equals(key)) return effect.confidence();
            return Confidence.UNKNOWN;
        }

        /** All declared dimensions in design order, missing ones at 0. */
        public Map<String, Integer> levels()
        {
            Map<String, Integer> levels = new LinkedHashMap<>();
            for (String dimension : SarEngine.dimensionIds()) levels.put(dimension, level(dimension));
            return Collections.unmodifiableMap(levels);
        }

        static Assessment unknown()
        {
            return new Assessment(null, List.of());
        }

        static Assessment handwritten(String drugId)
        {
            return new Assessment(drugId, List.of());
        }
    }

    // --------------------------------------------------------------- public ----

    /** Structure inference from the optional authored structure plus tags. */
    public static Assessment infer(SpeciesExtras extras)
    {
        if (extras == null) return Assessment.unknown();
        return inferInternal(graphOf(extras), extras.functionalGroups());
    }

    /** Structure inference from a molecular graph (no tag fallback). */
    public static Assessment infer(MolecularGraph graph)
    {
        return inferInternal(graph, List.of());
    }

    /** Structure inference from a molecular graph plus optional tag fallback. */
    public static Assessment infer(MolecularGraph graph, List<String> functionalGroups)
    {
        return inferInternal(graph, functionalGroups);
    }

    /** Tag-only inference for species without an authored graph. */
    public static Assessment infer(List<String> functionalGroups)
    {
        return inferInternal(null, functionalGroups);
    }

    /**
     * Inference with hand-written precedence: when {@code speciesOrDrugId} is
     * covered by {@code drugs.json} (directly or through the SAR alias table) the
     * assessment is {@link Assessment#handwritten(String)} and the structure is
     * not consulted, so the authored entry is never overwritten.
     */
    public static Assessment infer(String speciesOrDrugId, SpeciesExtras extras)
    {
        Snapshot rules = table();
        Assessment handwritten = handwrittenAssessment(speciesOrDrugId, rules);
        if (handwritten != null) return handwritten;
        if (extras == null) return Assessment.unknown();
        return inferInternal(graphOf(extras), extras.functionalGroups(), rules);
    }

    /** Graph variant of {@link #infer(String, SpeciesExtras)}. */
    public static Assessment infer(String speciesOrDrugId, MolecularGraph graph, List<String> functionalGroups)
    {
        Snapshot rules = table();
        Assessment handwritten = handwrittenAssessment(speciesOrDrugId, rules);
        if (handwritten != null) return handwritten;
        return inferInternal(graph, functionalGroups, rules);
    }

    /** Tag variant of {@link #infer(String, SpeciesExtras)}. */
    public static Assessment infer(String speciesOrDrugId, List<String> functionalGroups)
    {
        Snapshot rules = table();
        Assessment handwritten = handwrittenAssessment(speciesOrDrugId, rules);
        if (handwritten != null) return handwritten;
        return inferInternal(null, functionalGroups, rules);
    }

    /** True when the hand-written drug table (or its SAR alias table) covers the id. */
    public static boolean isHandwrittenDrug(String speciesOrDrugId)
    {
        return handwrittenAssessment(speciesOrDrugId, table()) != null;
    }

    /** Number of loaded rules (the shipped file ships exactly eighteen). */
    public static int ruleCount()
    {
        return table().rules().size();
    }

    /** Ids of the loaded rules in match order; useful for diagnostics. */
    public static List<String> ruleIds()
    {
        List<String> ids = new ArrayList<>();
        for (Rule rule : table().rules()) ids.add(rule.id());
        return List.copyOf(ids);
    }

    /** Ids of the loaded substructure patterns, for diagnostics and data tests. */
    public static List<String> patternIds()
    {
        return List.copyOf(table().patterns().keySet());
    }

    /**
     * Ids of the declared effect dimensions in design order: the eight dose
     * dimensions first (when the document does not replace them), then the
     * SAR-only inference categories. Every rule effect dimension must be in this
     * list.
     */
    public static List<String> dimensionIds()
    {
        List<String> dimensions = table().dimensions();
        return dimensions.isEmpty() ? EffectRegistry.BUILTIN_DIMENSIONS : dimensions;
    }

    /** Number of declared inference dimensions (eighteen in V7.4). */
    public static int dimensionCount()
    {
        return dimensionIds().size();
    }

    private static boolean isKnownDimension(String dimension)
    {
        return dimensionIds().contains(dimension);
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        String json = readResource(RULES_RESOURCE);
        if (json == null)
        {
            warn("SAR rule data {} is missing; every molecule stays UNKNOWN", RULES_RESOURCE);
            return;
        }
        try
        {
            Parsed parsed = parse(json, RULES_RESOURCE, Map.of(), EffectRegistry.BUILTIN_DIMENSIONS, false);
            snapshot = new Snapshot(parsed.dimensions(), parsed.patterns(), parsed.handwritten(), parsed.rules());
        }
        catch (RuntimeException e)
        {
            error("Bad SAR rule data " + RULES_RESOURCE + "; every molecule stays UNKNOWN", e);
        }
    }

    /** Clears the table and reloads {@code data/chemical/effects/sar_rules.json}. */
    public static synchronized void reload()
    {
        loaded = false;
        loadBuiltin();
    }

    /** Replaces the in-memory table from a JSON document (tests / data packs). */
    public static synchronized void applyRulesJson(String json, String where)
    {
        Parsed parsed = parse(json, where == null ? "sar-rules" : where, Map.of(),
                EffectRegistry.BUILTIN_DIMENSIONS, false);
        snapshot = new Snapshot(parsed.dimensions(), parsed.patterns(), parsed.handwritten(), parsed.rules());
        loaded = true;
    }

    /**
     * Merges one JSON document into the current table (a content pack adding
     * dimensions/rules): new dimensions append, new patterns are added, new rules
     * appended, duplicate dimension/pattern/rule ids are ignored with a warning.
     * Rules may reference built-in dimensions and patterns.
     */
    public static synchronized void addRulesJson(String json, String where)
    {
        String origin = where == null ? "sar-rules" : where;
        Snapshot current = table();
        List<String> baseDimensions = current.dimensions().isEmpty()
                ? EffectRegistry.BUILTIN_DIMENSIONS : current.dimensions();
        Parsed parsed = parse(json, origin, current.patterns(), baseDimensions, true);

        Map<String, String> handwritten = new LinkedHashMap<>(current.handwritten());
        for (Map.Entry<String, String> entry : parsed.handwritten().entrySet())
            if (handwritten.putIfAbsent(entry.getKey(), entry.getValue()) != null)
                warn("{}: ignoring duplicate handwritten alias '{}'", origin, entry.getKey());

        List<Rule> rules = new ArrayList<>(current.rules());
        Set<String> ids = new LinkedHashSet<>();
        for (Rule rule : current.rules()) ids.add(rule.id());
        for (Rule rule : parsed.rules())
            if (!ids.add(rule.id()))
                warn("{}: ignoring duplicate SAR rule id '{}'", origin, rule.id());
            else
                rules.add(rule);

        snapshot = new Snapshot(parsed.dimensions(), parsed.patterns(), handwritten, List.copyOf(rules));
        loaded = true;
    }

    // -------------------------------------------------------------- infer ----

    private static Assessment inferInternal(MolecularGraph graph, List<String> functionalGroups)
    {
        return inferInternal(graph, functionalGroups, table());
    }

    private static Assessment inferInternal(MolecularGraph graph, List<String> functionalGroups, Snapshot rules)
    {
        if (rules.rules().isEmpty()) return Assessment.unknown();
        GraphFeatures features = graph == null ? null : GraphFeatures.of(graph);
        Set<String> tags = normalizeTags(functionalGroups);
        Map<String, Effect> merged = new LinkedHashMap<>();
        for (Rule rule : rules.rules())
        {
            if (!rule.matches(features, tags)) continue;
            for (Map.Entry<String, Integer> entry : rule.effects().entrySet())
            {
                Effect current = merged.get(entry.getKey());
                int level = entry.getValue();
                if (current == null || level > current.level()
                        || (level == current.level() && rule.confidence().strongerThan(current.confidence())))
                    merged.put(entry.getKey(), new Effect(entry.getKey(), level, rule.confidence()));
            }
        }
        if (merged.isEmpty()) return Assessment.unknown();

        // Stable output order: the declared dimensions, not rule file order.
        List<Effect> effects = new ArrayList<>(merged.size());
        for (String dimension : rules.dimensions().isEmpty()
                ? EffectRegistry.BUILTIN_DIMENSIONS : rules.dimensions())
        {
            Effect effect = merged.get(dimension);
            if (effect != null) effects.add(effect);
        }
        return new Assessment(null, effects);
    }

    private static Assessment handwrittenAssessment(String speciesOrDrugId, Snapshot rules)
    {
        if (speciesOrDrugId == null || speciesOrDrugId.isBlank()) return null;
        String id = speciesOrDrugId.trim().toLowerCase(Locale.ROOT);
        String aliased = rules.handwritten().get(id);
        String drugId = aliased == null ? id : aliased;
        EffectRegistry.loadBuiltin();
        Optional<EffectRegistry.Drug> drug = EffectRegistry.drug(drugId);
        return drug.map(value -> Assessment.handwritten(value.id())).orElse(null);
    }

    private static Set<String> normalizeTags(List<String> functionalGroups)
    {
        if (functionalGroups == null || functionalGroups.isEmpty()) return Set.of();
        Set<String> tags = new LinkedHashSet<>();
        for (String group : functionalGroups)
        {
            if (group == null || group.isBlank()) continue;
            tags.add(group.trim().toLowerCase(Locale.ROOT));
        }
        return Collections.unmodifiableSet(tags);
    }

    private static MolecularGraph graphOf(SpeciesExtras extras)
    {
        if (!extras.hasStructure()) return null;
        List<Atom> atoms = new ArrayList<>(extras.atoms().size());
        for (SpeciesApi.Atom atom : extras.atoms())
            atoms.add(Atom.of(atom.element(), atom.formalCharge()));
        List<Bond> bonds = new ArrayList<>(extras.bonds().size());
        for (SpeciesApi.Bond bond : extras.bonds())
            bonds.add(new Bond(bond.first(), bond.second(), bond.order()));
        return new MolecularGraph(atoms, bonds);
    }

    // ------------------------------------------------------------- parsing ----

    private static Parsed parse(String json, String where, Map<String, FunctionalGroupPattern> basePatterns,
                                List<String> baseDimensions, boolean appendDimensions)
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
        JsonObject root = rootElement.getAsJsonObject();

        List<String> dimensions = parseDimensions(root.get("dimensions"), baseDimensions,
                appendDimensions, where);

        Map<String, FunctionalGroupPattern> patterns = new LinkedHashMap<>(basePatterns);
        JsonElement patternsElement = root.get("patterns");
        if (patternsElement != null)
        {
            if (!patternsElement.isJsonObject())
                throw new IllegalArgumentException(where + ": 'patterns' must be an object");
            for (Map.Entry<String, JsonElement> entry : patternsElement.getAsJsonObject().entrySet())
            {
                if (!entry.getValue().isJsonObject())
                {
                    warn("{}: ignoring pattern '{}' (not an object)", where, entry.getKey());
                    continue;
                }
                if (patterns.containsKey(entry.getKey()))
                {
                    warn("{}: ignoring duplicate pattern id '{}'", where, entry.getKey());
                    continue;
                }
                try
                {
                    patterns.put(entry.getKey(), parsePattern(entry.getKey(), entry.getValue().getAsJsonObject()));
                }
                catch (RuntimeException e)
                {
                    warn("{}: ignoring pattern '{}': {}", where, entry.getKey(), e.getMessage());
                }
            }
        }

        Map<String, String> handwritten = parseHandwritten(root.get("handwritten"), where);

        JsonElement rulesElement = root.get("rules");
        if (rulesElement == null || !rulesElement.isJsonArray())
            throw new IllegalArgumentException(where + ": 'rules' must be an array");
        List<Rule> rules = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        for (JsonElement element : rulesElement.getAsJsonArray())
        {
            if (!element.isJsonObject())
            {
                warn("{}: ignoring a non-object SAR rule entry", where);
                continue;
            }
            try
            {
                Rule rule = parseRule(element.getAsJsonObject(), patterns, dimensions, where);
                if (!ids.add(rule.id()))
                {
                    warn("{}: ignoring duplicate SAR rule id '{}'", where, rule.id());
                    continue;
                }
                rules.add(rule);
            }
            catch (RuntimeException e)
            {
                warn("{}: ignoring SAR rule: {}", where, e.getMessage());
            }
        }
        return new Parsed(dimensions, Collections.unmodifiableMap(patterns), Collections.unmodifiableMap(handwritten),
                List.copyOf(rules));
    }

    /**
     * Parses the optional {@code dimensions} array. A document that declares the
     * array defines the full dimension set (replace mode) or appends the missing
     * ids (data-pack merge mode); a document without it keeps the base set, so a
     * pre-V7.4 rule document still loads against the eight built-in dose
     * dimensions.
     */
    private static List<String> parseDimensions(JsonElement element, List<String> base,
                                                boolean append, String where)
    {
        if (element == null) return List.copyOf(base);
        if (!element.isJsonArray())
            throw new IllegalArgumentException(where + ": 'dimensions' must be an array");
        List<String> dimensions = append ? new ArrayList<>(base) : new ArrayList<>();
        for (JsonElement entry : element.getAsJsonArray())
        {
            if (entry == null || !entry.isJsonObject())
            {
                warn("{}: ignoring a non-object dimension entry", where);
                continue;
            }
            JsonObject object = entry.getAsJsonObject();
            try
            {
                rejectUnknown(object, DIMENSION_FIELDS, where + ".dimensions");
                String id = requiredString(object, "id", where + ".dimensions")
                        .trim().toLowerCase(Locale.ROOT);
                if (object.has("label")) requiredString(object, "label", where + ".dimensions");
                if (!dimensions.contains(id)) dimensions.add(id);
            }
            catch (RuntimeException e)
            {
                warn("{}: ignoring dimension entry: {}", where, e.getMessage());
            }
        }
        if (dimensions.isEmpty())
        {
            if (base.isEmpty()) throw new IllegalArgumentException(where + ": no dimensions declared");
            warn("{}: no valid dimension entries, keeping the base set", where);
            return List.copyOf(base);
        }
        return List.copyOf(dimensions);
    }

    private static FunctionalGroupPattern parsePattern(String id, JsonObject object)
    {
        String where = "pattern '" + id + "'";
        rejectUnknown(object, PATTERN_FIELDS, where);
        JsonObject copy = new JsonObject();
        copy.addProperty("id", id);
        copy.addProperty("name", id);
        for (String field : List.of("description", "atoms", "bonds"))
            if (object.has(field)) copy.add(field, object.get(field));
        return PatternJson.parse(copy.toString());
    }

    private static Map<String, String> parseHandwritten(JsonElement element, String where)
    {
        Map<String, String> aliases = new LinkedHashMap<>();
        if (element == null) return aliases;
        if (!element.isJsonObject())
            throw new IllegalArgumentException(where + ": 'handwritten' must be an object");
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet())
        {
            String speciesId = entry.getKey() == null ? "" : entry.getKey().trim().toLowerCase(Locale.ROOT);
            JsonElement value = entry.getValue();
            if (speciesId.isEmpty() || value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                    || value.getAsString().isBlank())
            {
                warn("{}: ignoring handwritten alias '{}'", where, entry.getKey());
                continue;
            }
            aliases.put(speciesId, value.getAsString().trim().toLowerCase(Locale.ROOT));
        }
        return aliases;
    }

    private static Rule parseRule(JsonObject object, Map<String, FunctionalGroupPattern> patterns,
                                  List<String> dimensions, String where)
    {
        rejectUnknown(object, RULE_FIELDS, where);
        String id = requiredString(object, "id", where);
        String ruleWhere = where + ": rule '" + id + "'";

        String confidenceKey = requiredString(object, "confidence", ruleWhere);
        Confidence confidence = Confidence.byKey(confidenceKey)
                .orElseThrow(() -> new IllegalArgumentException(ruleWhere + ": unknown confidence '" + confidenceKey + "'"));

        Map<String, Integer> effects = parseEffects(object.get("effects"), dimensions, ruleWhere);
        GraphMatch graphMatch = parseGraphMatch(object.get("match"), patterns, ruleWhere);
        TagMatch tagMatch = parseTagMatch(object.get("tags"), ruleWhere);
        if (graphMatch == null && tagMatch == null)
            throw new IllegalArgumentException(ruleWhere + ": needs 'match' and/or 'tags' (a catch-all rule is rejected)");

        return new Rule(id, confidence, effects, graphMatch, tagMatch);
    }

    private static Map<String, Integer> parseEffects(JsonElement element, List<String> dimensions, String where)
    {
        if (element == null || !element.isJsonObject())
            throw new IllegalArgumentException(where + ".effects must be an object");
        Map<String, Integer> effects = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet())
        {
            String dimension = entry.getKey() == null ? "" : entry.getKey().trim().toLowerCase(Locale.ROOT);
            if (!dimensions.contains(dimension))
                throw new IllegalArgumentException(where + ": unknown effect dimension '" + entry.getKey() + "'");
            JsonElement levelElement = entry.getValue();
            if (levelElement == null || !levelElement.isJsonPrimitive() || !levelElement.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException(where + ": effect level of '" + dimension + "' must be a number");
            double raw = levelElement.getAsDouble();
            int level = (int) raw;
            if (raw != level || level < MIN_LEVEL || level > MAX_LEVEL)
                throw new IllegalArgumentException(where + ": effect level of '" + dimension
                        + "' must be an integer " + MIN_LEVEL + ".." + MAX_LEVEL + ", got " + raw);
            effects.put(dimension, level);
        }
        if (effects.isEmpty())
            throw new IllegalArgumentException(where + ".effects must declare at least one dimension");
        return Collections.unmodifiableMap(effects);
    }

    private static GraphMatch parseGraphMatch(JsonElement element,
                                              Map<String, FunctionalGroupPattern> patterns,
                                              String where)
    {
        if (element == null) return null;
        if (!element.isJsonObject())
            throw new IllegalArgumentException(where + ".match must be an object");
        JsonObject object = element.getAsJsonObject();
        String matchWhere = where + ".match";
        rejectUnknown(object, MATCH_FIELDS, matchWhere);

        int aromaticRings = intField(object, "aromatic_rings", 0, matchWhere);
        int minAtoms = intField(object, "min_atoms", 0, matchWhere);
        Map<String, Integer> minElements = parseMinElements(object.get("elements"), matchWhere);
        List<FunctionalGroupPattern> subgraphs = parseSubgraphs(object.get("subgraphs"), patterns, matchWhere);
        if (aromaticRings <= 0 && minAtoms <= 0 && minElements.isEmpty() && subgraphs.isEmpty())
            throw new IllegalArgumentException(matchWhere + " has no constraint");
        return new GraphMatch(aromaticRings, minAtoms, minElements, subgraphs);
    }

    private static Map<String, Integer> parseMinElements(JsonElement element, String where)
    {
        Map<String, Integer> elements = new LinkedHashMap<>();
        if (element == null) return elements;
        if (!element.isJsonObject())
            throw new IllegalArgumentException(where + ".elements must be an object");
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet())
        {
            String symbol = ElementTable.canonicalSymbol(entry.getKey());
            if (!ElementTable.isKnown(symbol))
                throw new IllegalArgumentException(where + ": unknown element '" + entry.getKey() + "'");
            JsonElement countElement = entry.getValue();
            if (countElement == null || !countElement.isJsonPrimitive() || !countElement.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException(where + ": element count of '" + symbol + "' must be a number");
            double raw = countElement.getAsDouble();
            int count = (int) raw;
            if (raw != count || count < 1)
                throw new IllegalArgumentException(where + ": element count of '" + symbol
                        + "' must be an integer >= 1, got " + raw);
            if (elements.put(symbol, count) != null)
                throw new IllegalArgumentException(where + ": duplicate element '" + symbol + "'");
        }
        return Collections.unmodifiableMap(elements);
    }

    private static List<FunctionalGroupPattern> parseSubgraphs(JsonElement element,
                                                               Map<String, FunctionalGroupPattern> patterns,
                                                               String where)
    {
        if (element == null) return List.of();
        if (!element.isJsonArray())
            throw new IllegalArgumentException(where + ".subgraphs must be an array of pattern ids");
        List<FunctionalGroupPattern> subgraphs = new ArrayList<>();
        for (JsonElement reference : element.getAsJsonArray())
        {
            if (reference == null || !reference.isJsonPrimitive() || !reference.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException(where + ".subgraphs entries must be pattern ids");
            String id = reference.getAsString();
            FunctionalGroupPattern pattern = patterns.get(id);
            if (pattern == null)
                throw new IllegalArgumentException(where + ": unknown subgraph pattern '" + id + "'");
            subgraphs.add(pattern);
        }
        return List.copyOf(subgraphs);
    }

    private static TagMatch parseTagMatch(JsonElement element, String where)
    {
        if (element == null) return null;
        if (!element.isJsonObject())
            throw new IllegalArgumentException(where + ".tags must be an object");
        JsonObject object = element.getAsJsonObject();
        String tagWhere = where + ".tags";
        rejectUnknown(object, TAG_MATCH_FIELDS, tagWhere);
        Set<String> all = stringSet(object.get("all"), tagWhere + ".all");
        Set<String> any = stringSet(object.get("any"), tagWhere + ".any");
        Set<String> none = stringSet(object.get("none"), tagWhere + ".none");
        if (all.isEmpty() && any.isEmpty())
            throw new IllegalArgumentException(tagWhere + " needs a positive 'all' or 'any' condition");
        return new TagMatch(all, any, none);
    }

    private static Set<String> stringSet(JsonElement element, String where)
    {
        Set<String> values = new LinkedHashSet<>();
        if (element == null) return values;
        if (!element.isJsonArray())
            throw new IllegalArgumentException(where + " must be an array of strings");
        for (JsonElement value : element.getAsJsonArray())
        {
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                    || value.getAsString().isBlank())
                throw new IllegalArgumentException(where + " entries must be non-blank strings");
            values.add(value.getAsString().trim().toLowerCase(Locale.ROOT));
        }
        return Collections.unmodifiableSet(values);
    }

    private static int intField(JsonObject object, String field, int fallback, String where)
    {
        JsonElement element = object.get(field);
        if (element == null) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + "." + field + " must be a number");
        double raw = element.getAsDouble();
        int value = (int) raw;
        if (raw != value || value < 0)
            throw new IllegalArgumentException(where + "." + field + " must be an integer >= 0");
        return value;
    }

    private static String requiredString(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()
                || element.getAsString().isBlank())
            throw new IllegalArgumentException(where + "." + field + " must be a non-blank string");
        return element.getAsString();
    }

    private static void rejectUnknown(JsonObject object, Set<String> allowed, String where)
    {
        for (String field : object.keySet())
            if (!allowed.contains(field))
                throw new IllegalArgumentException(where + " has unknown field '" + field + "'");
    }

    // --------------------------------------------------------------- model ----

    private static Snapshot table()
    {
        if (!loaded) loadBuiltin();
        return snapshot;
    }

    /**
     * One rule predicate. Graph mode (a graph is available) uses {@code match};
     * tag mode (no graph) uses {@code tags}. A rule with only tags still matches a
     * graph-less input and a rule with only a graph match never matches tags.
     */
    private record Rule(String id, Confidence confidence, Map<String, Integer> effects,
                        GraphMatch graphMatch, TagMatch tagMatch)
    {
        boolean matches(GraphFeatures features, Set<String> tags)
        {
            if (features != null && graphMatch != null) return graphMatch.matches(features);
            if (tags != null && tagMatch != null) return tagMatch.matches(tags);
            return false;
        }
    }

    /** Graph-feature predicate: ring count, element counts and subgraphs. */
    private record GraphMatch(int aromaticRings, int minAtoms, Map<String, Integer> minElements,
                              List<FunctionalGroupPattern> subgraphs)
    {
        boolean matches(GraphFeatures features)
        {
            if (features.atomCount() < minAtoms) return false;
            if (features.aromaticRings() < aromaticRings) return false;
            for (Map.Entry<String, Integer> entry : minElements.entrySet())
                if (features.elementCount(entry.getKey()) < entry.getValue()) return false;
            for (FunctionalGroupPattern pattern : subgraphs)
                if (!MATCHER.matches(features.folded(), pattern)) return false;
            return true;
        }
    }

    /** Functional-group tag fallback predicate, case-insensitive. */
    private record TagMatch(Set<String> all, Set<String> any, Set<String> none)
    {
        boolean matches(Set<String> tags)
        {
            if (!tags.containsAll(all)) return false;
            if (!any.isEmpty() && Collections.disjoint(any, tags)) return false;
            for (String tag : none)
                if (tags.contains(tag)) return false;
            return true;
        }
    }

    /** Features of one hydrogen-suppressed host graph, computed once per inference. */
    private record GraphFeatures(MolecularGraph folded, Map<String, Integer> elements, int aromaticRings)
    {
        static GraphFeatures of(MolecularGraph graph)
        {
            MolecularGraph folded = HydrogenNormalizer.folded(graph);
            Map<String, Integer> elements = new LinkedHashMap<>();
            for (int atom = 0; atom < folded.atomCount(); atom++)
                elements.merge(folded.atom(atom).element(), 1, Integer::sum);
            return new GraphFeatures(folded, Collections.unmodifiableMap(elements), countAromaticRings(folded));
        }

        int atomCount()
        {
            return folded.atomCount();
        }

        int elementCount(String element)
        {
            return elements.getOrDefault(element, 0);
        }
    }

    /** Immutable rule table swapped as a whole by the loaders. */
    private record Snapshot(List<String> dimensions, Map<String, FunctionalGroupPattern> patterns,
                            Map<String, String> handwritten, List<Rule> rules)
    {
        static Snapshot empty()
        {
            return new Snapshot(List.of(), Map.of(), Map.of(), List.of());
        }
    }

    private record Parsed(List<String> dimensions, Map<String, FunctionalGroupPattern> patterns,
                          Map<String, String> handwritten, List<Rule> rules)
    {
    }

    // ----------------------------------------------------------- ring scan ----

    /**
     * Kekule-aromatic ring count: a 6-membered ring with exactly three double
     * bonds, or a 5-membered ring with exactly two double bonds and at least one
     * heteroatom. This is the same deliberately small pre-pass used by the
     * canonicalizer, extended to 5-membered heteroaromatics (imidazole) so a
     * purine/xanthine scaffold can still be reported as ring-bearing. It is not a
     * general aromaticity model.
     */
    private static int countAromaticRings(MolecularGraph graph)
    {
        int atomCount = graph.atomCount();
        if (atomCount < 5) return 0;
        Set<List<Integer>> rings = new LinkedHashSet<>();
        int[] path = new int[7];
        for (int start = 0; start < atomCount; start++)
        {
            path[0] = start;
            collectRings(graph, start, start, path, 1, rings);
        }
        int aromatic = 0;
        for (List<Integer> ring : rings)
            if (isAromaticRing(graph, ring)) aromatic++;
        return aromatic;
    }

    private static void collectRings(MolecularGraph graph, int start, int current,
                                     int[] path, int depth, Set<List<Integer>> rings)
    {
        for (int neighbor : graph.neighbors(current))
        {
            if (neighbor == start)
            {
                if (depth >= 5) rings.add(canonicalCycle(path, depth));
                continue;
            }
            if (neighbor <= start || depth >= 6) continue;
            boolean visited = false;
            for (int i = 0; i < depth; i++)
                if (path[i] == neighbor)
                {
                    visited = true;
                    break;
                }
            if (visited) continue;
            path[depth] = neighbor;
            collectRings(graph, start, neighbor, path, depth + 1, rings);
        }
    }

    /**
     * Keeps the cycle as an ordered sequence (bond order matters: the stored key
     * must not be sorted), rotating is unnecessary because DFS always starts at
     * the smallest index, but the two traversal directions are canonicalized.
     */
    private static List<Integer> canonicalCycle(int[] path, int depth)
    {
        List<Integer> forward = new ArrayList<>(depth);
        for (int i = 0; i < depth; i++) forward.add(path[i]);
        List<Integer> reversed = new ArrayList<>(depth);
        reversed.add(forward.get(0));
        for (int i = depth - 1; i >= 1; i--) reversed.add(forward.get(i));
        List<Integer> canonical = forward;
        for (int i = 1; i < depth; i++)
        {
            int compare = Integer.compare(forward.get(i), reversed.get(i));
            if (compare < 0) break;
            if (compare > 0)
            {
                canonical = reversed;
                break;
            }
        }
        return List.copyOf(canonical);
    }

    private static boolean isAromaticRing(MolecularGraph graph, List<Integer> ring)
    {
        int size = ring.size();
        if (size != 5 && size != 6) return false;
        int doubleBonds = 0;
        boolean heteroatom = false;
        for (int i = 0; i < size; i++)
        {
            int first = ring.get(i);
            int second = ring.get((i + 1) % size);
            Optional<Bond> bond = graph.bond(first, second);
            if (bond.isEmpty()) return false;
            int order = bond.get().order();
            if (order == 2) doubleBonds++;
            else if (order != 1) return false;
            if (!graph.atom(first).element().equals("C")) heteroatom = true;
        }
        if (size == 6) return doubleBonds == 3;
        return doubleBonds == 2 && heteroatom;
    }

    // ----------------------------------------------------------- resources ----

    private static String readResource(String path)
    {
        try (InputStream stream = SarEngine.class.getClassLoader().getResourceAsStream(path))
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
}
