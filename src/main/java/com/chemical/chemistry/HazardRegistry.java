package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.hazard.HazardAnnotation;
import com.chemical.chemistry.hazard.HazardAssessment;
import com.chemical.chemistry.hazard.HazardClassifier;
import com.chemical.chemistry.hazard.Route;
import com.chemical.chemistry.hazard.ToxicClass;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Per-substance hazard levels and the per-dimension / per-level effect
 * curves. Data comes from {@code data/chemical/hazards.json} on the classpath
 * and is deliberately tolerant (a missing or corrupt file keeps the
 * flag-derived defaults instead of crashing the server).
 *
 * <p>Four dimensions are supported: {@link Dimension#CORROSIVE},
 * {@link Dimension#FLAMMABLE}, {@link Dimension#TOXIC} and
 * {@link Dimension#REACTIVE} (oxidizers, water-reactive metals and reducing
 * agents). A substance annotates 0..5 per dimension, where 0 means "no
 * hazard". A substance missing from the tables falls back to the legacy
 * {@code Substance.flags} mapping (toxic / flammable / corrosive = 3,
 * everything else = 0); an unknown id is inert.</p>
 *
 * <p>{@link #level} applies the server policy from
 * {@link SafetyRegistry} (per-dimension switch + level cap), while
 * {@link #rawLevel} exposes the annotated value for UI and audits.
 * {@link #reload()} rebuilds the table for {@code /chemistry reload}.</p>
 */
public final class HazardRegistry
{
    /** Highest hazard level; the data table covers 0..5 inclusive. */
    public static final int MAX_LEVEL = 5;
    /** Legacy {@code Substance.flags} shorthand maps to this level. */
    public static final int DEFAULT_FLAG_LEVEL = 3;
    /** Confidence assumed when an entry omits it (the audit flags that case). */
    private static final double DEFAULT_CONFIDENCE = 0.5;
    private static final String HAZARDS_RESOURCE = "data/chemical/hazards.json";
    private static final String SUBSTANCES_RESOURCE = "data/chemical/substances/builtin.json";
    /**
     * The shipped substance catalog. {@link #assessment(String)} resolves the
     * metadata the classifier needs from these files, so the 208 shipped ids
     * are assessable in a pure JUnit JVM without booting Forge.
     */
    private static final List<String> SUBSTANCE_CATALOG_RESOURCES = List.of(
            SUBSTANCES_RESOURCE,
            "data/chemical/substances/p4_ions.json",
            "data/chemical/substances/p4_soap.json",
            "data/chemical/substances/urotropine.json");
    private static final Effect ZERO_EFFECT = new Effect(0.0, 0.0, 0.0, 0.0, 0.0);

    /** Hazard dimensions shared with the safety policy and the data file. */
    public enum Dimension
    {
        CORROSIVE,
        FLAMMABLE,
        TOXIC,
        REACTIVE;

        /** Lower-case JSON / config key, e.g. {@code "corrosive"}. */
        public String key()
        {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Optional<Dimension> byKey(String key)
        {
            if (key == null) return Optional.empty();
            String normalized = key.trim().toLowerCase(Locale.ROOT);
            for (Dimension dimension : values())
                if (dimension.key().equals(normalized)) return Optional.of(dimension);
            return Optional.empty();
        }
    }

    /**
     * One row of an effect curve.
     *
     * @param damageHp      hit points per damage tick (half a heart = 1 HP)
     * @param durationS     how long the effect keeps ticking, in seconds
     * @param radiusBlocks  effect radius in blocks (0 = contact only)
     * @param armorDamage   armour durability removed per hit
     * @param penetration   damage fraction that ignores armour, 0..1
     */
    public record Effect(double damageHp, double durationS, double radiusBlocks,
                         double armorDamage, double penetration)
    {
        public Effect
        {
            requireNonNegative("damage_hp", damageHp);
            requireNonNegative("duration_s", durationS);
            requireNonNegative("radius_blocks", radiusBlocks);
            requireNonNegative("armor_damage", armorDamage);
            if (!Double.isFinite(penetration) || penetration < 0.0 || penetration > 1.0)
                throw new IllegalArgumentException("hazard effect 'penetration' must be within 0..1");
        }

        /** True when this row has no effect at all (level 0 or a broken table). */
        public boolean isNone()
        {
            return damageHp == 0.0 && durationS == 0.0 && radiusBlocks == 0.0
                    && armorDamage == 0.0 && penetration == 0.0;
        }

        private static void requireNonNegative(String field, double value)
        {
            if (!Double.isFinite(value) || value < 0.0)
                throw new IllegalArgumentException("hazard effect '" + field + "' must be finite and >= 0");
        }
    }

    /** Immutable parsed table swapped as a whole by {@link #reload()}. */
    private record Snapshot(Map<Dimension, Effect[]> effects,
                            Map<String, Map<Dimension, Integer>> levels,
                            Map<String, String> sources,
                            Map<String, Double> confidences,
                            Map<String, Set<String>> flags,
                            Map<String, HazardAnnotation> annotations,
                            Map<String, Substance> substances,
                            Map<String, SpeciesExtras> extras)
    {
        static Snapshot empty()
        {
            Map<Dimension, Effect[]> curves = new EnumMap<>(Dimension.class);
            for (Dimension dimension : Dimension.values())
            {
                Effect[] curve = new Effect[MAX_LEVEL + 1];
                java.util.Arrays.fill(curve, ZERO_EFFECT);
                curves.put(dimension, curve);
            }
            return new Snapshot(Collections.unmodifiableMap(curves), Map.of(), Map.of(), Map.of(), Map.of(),
                    Map.of(), Map.of(), Map.of());
        }

        static Snapshot of(Map<Dimension, Effect[]> curves,
                           Map<String, Map<Dimension, Integer>> levels,
                           Map<String, String> sources,
                           Map<String, Double> confidences,
                           Map<String, Set<String>> flags,
                           Map<String, HazardAnnotation> annotations,
                           Map<String, Substance> substances,
                           Map<String, SpeciesExtras> extras)
        {
            Map<Dimension, Effect[]> frozenCurves = new EnumMap<>(Dimension.class);
            for (Map.Entry<Dimension, Effect[]> entry : curves.entrySet())
                frozenCurves.put(entry.getKey(), entry.getValue().clone());
            return new Snapshot(Collections.unmodifiableMap(frozenCurves),
                    Collections.unmodifiableMap(new LinkedHashMap<>(levels)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(sources)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(confidences)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(flags)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(annotations)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(substances)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(extras)));
        }
    }

    private static volatile Snapshot snapshot = Snapshot.empty();
    private static volatile boolean loaded = false;

    private HazardRegistry()
    {
    }

    /**
     * Effective level after the {@link SafetyRegistry} policy: 0 when the
     * dimension is disabled, otherwise clamped to the server cap.
     */
    public static int level(String substanceId, Dimension dimension)
    {
        if (substanceId == null || dimension == null) return 0;
        return SafetyRegistry.clampHazardLevel(dimension.key(), rawLevel(substanceId, dimension));
    }

    /** Annotated level (or the flag fallback) ignoring the server policy. */
    public static int rawLevel(String substanceId, Dimension dimension)
    {
        if (substanceId == null || dimension == null) return 0;
        // P3b-4: a hidden official substance loses its hazard annotation and
        // flag fallback, exactly like an unknown id.
        if (SubstanceManager.isHiddenByActiveFilter(substanceId)) return 0;
        Snapshot table = table();
        Map<Dimension, Integer> annotated = table.levels().get(substanceId);
        if (annotated != null) return annotated.getOrDefault(dimension, 0);
        return flagLevel(table.flags().get(substanceId), dimension);
    }

    /** The effect row for a level; out-of-range levels clamp into 0..5. */
    public static Effect effect(Dimension dimension, int level)
    {
        Snapshot table = table();
        Effect[] curve = dimension == null ? null : table.effects().get(dimension);
        if (curve == null) return ZERO_EFFECT;
        return curve[Math.max(0, Math.min(MAX_LEVEL, level))];
    }

    /** SDS / GHS provenance of an annotated substance; empty when unknown. */
    public static Optional<String> source(String substanceId)
    {
        if (substanceId == null || SubstanceManager.isHiddenByActiveFilter(substanceId))
            return Optional.empty();
        String source = table().sources().get(substanceId);
        return source == null || source.isBlank() ? Optional.empty() : Optional.of(source);
    }

    /** Annotation confidence in 0..1; 0 when the substance is not annotated. */
    public static double confidence(String substanceId)
    {
        if (substanceId == null || SubstanceManager.isHiddenByActiveFilter(substanceId)) return 0.0;
        return table().confidences().getOrDefault(substanceId, 0.0);
    }

    public static boolean isAnnotated(String substanceId)
    {
        return substanceId != null && !SubstanceManager.isHiddenByActiveFilter(substanceId)
                && table().levels().containsKey(substanceId);
    }

    /**
     * Raw substance flag ({@code toxic}, {@code flammable}, {@code corrosive},
     * {@code base}, {@code alkali}, ...) from the built-in substance table.
     * Exposed for the P3.7 neutralization rules, which run in pure JUnit and
     * therefore cannot use the Forge-loaded {@code SubstanceManager}.
     */
    public static boolean hasFlag(String substanceId, String flag)
    {
        if (substanceId == null || flag == null) return false;
        if (SubstanceManager.isHiddenByActiveFilter(substanceId)) return false;
        Set<String> flags = table().flags().get(substanceId);
        return flags != null && flags.contains(flag.trim().toLowerCase(Locale.ROOT));
    }

    /** Ids that carry explicit hazard levels (snapshot, iteration-safe). */
    public static Set<String> annotatedIds()
    {
        Set<String> active = new java.util.LinkedHashSet<>();
        for (String id : table().levels().keySet())
            if (!SubstanceManager.isHiddenByActiveFilter(id)) active.add(id);
        return Set.copyOf(active);
    }

    public static int annotatedCount()
    {
        int count = 0;
        for (String id : table().levels().keySet())
            if (!SubstanceManager.isHiddenByActiveFilter(id)) count++;
        return count;
    }

    /**
     * V1.1 automatic hazard classification for one shipped substance:
     * handwritten annotation first, then the data-driven rules, then
     * {@link HazardAssessment#UNKNOWN}. The four levels are always present;
     * they are {@link HazardAssessment#UNKNOWN_LEVEL} when nothing classified
     * the substance (the classifier never guesses 0 for "unknown").
     *
     * <p>Substance metadata comes from the shipped catalog resources, so the
     * 208 shipped ids resolve in a plain JUnit JVM. A content-pack substance
     * registered through {@code SubstanceManager} also resolves when Forge is
     * loaded.</p>
     */
    public static HazardAssessment assessment(String substanceId)
    {
        if (substanceId == null || SubstanceManager.isHiddenByActiveFilter(substanceId))
            return HazardAssessment.UNKNOWN;
        Snapshot table = table();
        Substance substance = table.substances().get(substanceId);
        SpeciesExtras extras = table.extras().get(substanceId);
        if (substance == null)
        {
            substance = SubstanceManager.get(substanceId).orElse(null);
            extras = SubstanceManager.extras(substanceId).orElse(SpeciesExtras.EMPTY);
        }
        if (substance == null) return HazardAssessment.UNKNOWN;
        return HazardClassifier.classify(substance, table.annotations().get(substanceId), extras);
    }

    /** Assessment of an explicit substance, using the handwritten table by its id. */
    public static HazardAssessment assessment(Substance substance)
    {
        if (substance == null || SubstanceManager.isHiddenByActiveFilter(substance.id()))
            return HazardAssessment.UNKNOWN;
        Snapshot table = table();
        SpeciesExtras extras = table.extras().get(substance.id());
        if (extras == null) extras = SubstanceManager.extras(substance.id()).orElse(SpeciesExtras.EMPTY);
        return HazardClassifier.classify(substance, table.annotations().get(substance.id()), extras);
    }

    /** Toxic class of one substance; {@link ToxicClass#UNKNOWN} when unclassified. */
    public static ToxicClass toxicClass(String substanceId)
    {
        return assessment(substanceId).toxicClass();
    }

    /** Dominant exposure route; {@link Route#UNKNOWN} when unclassified. */
    public static Route route(String substanceId)
    {
        return assessment(substanceId).route();
    }

    /** Ids the classifier can resolve from the shipped substance catalog. */
    public static Set<String> assessmentIds()
    {
        Set<String> active = new java.util.LinkedHashSet<>();
        for (String id : table().substances().keySet())
            if (!SubstanceManager.isHiddenByActiveFilter(id)) active.add(id);
        return Set.copyOf(active);
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        String json = readResource(HAZARDS_RESOURCE);
        if (json == null)
        {
            warn("Hazard data {} is missing; hazards fall back to the substance flags", HAZARDS_RESOURCE);
            return;
        }
        try
        {
            snapshot = parse(json, HAZARDS_RESOURCE);
        }
        catch (RuntimeException e)
        {
            error("Bad hazard data " + HAZARDS_RESOURCE + "; keeping the flag-derived defaults", e);
        }
    }

    /** Clears the table and reloads {@code data/chemical/hazards.json}. */
    public static synchronized void reload()
    {
        loaded = false;
        loadBuiltin();
    }

    /** Replaces the in-memory table from a JSON document (tests / data packs). */
    static synchronized void applyJson(String json, String where)
    {
        snapshot = parse(json, where);
        loaded = true;
    }

    private static Snapshot table()
    {
        if (!loaded) loadBuiltin();
        return snapshot;
    }

    private static int flagLevel(Set<String> flags, Dimension dimension)
    {
        if (flags == null || flags.isEmpty()) return 0;
        return switch (dimension)
        {
            case CORROSIVE -> flags.contains("corrosive") ? DEFAULT_FLAG_LEVEL : 0;
            case FLAMMABLE -> flags.contains("flammable") ? DEFAULT_FLAG_LEVEL : 0;
            case TOXIC -> flags.contains("toxic") ? DEFAULT_FLAG_LEVEL : 0;
            // The reactive dimension (oxidizer / water-reactive / reducing) needs
            // an explicit SDS annotation; legacy flags never imply it.
            case REACTIVE -> 0;
        };
    }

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
        JsonObject root = rootElement.getAsJsonObject();

        Map<Dimension, Effect[]> curves = defaultCurves();
        if (root.has("dimensions"))
        {
            if (root.get("dimensions").isJsonObject())
                parseDimensions(root.getAsJsonObject("dimensions"), curves, where);
            else
                warn("{}: 'dimensions' must be an object", where);
        }

        Map<String, Map<Dimension, Integer>> levels = new LinkedHashMap<>();
        Map<String, String> sources = new LinkedHashMap<>();
        Map<String, Double> confidences = new LinkedHashMap<>();
        Map<String, HazardAnnotation> annotations = new LinkedHashMap<>();
        JsonElement substancesElement = root.get("substances");
        JsonArray substances = substancesElement != null && substancesElement.isJsonArray()
                ? substancesElement.getAsJsonArray() : new JsonArray();
        if (substancesElement != null && !substancesElement.isJsonArray())
            warn("{}: 'substances' must be an array", where);

        for (JsonElement element : substances)
        {
            if (!element.isJsonObject())
            {
                warn("{}: ignoring a non-object substance entry", where);
                continue;
            }
            JsonObject entry = element.getAsJsonObject();
            String id = string(entry, "id");
            if (id == null || id.isBlank())
            {
                warn("{}: ignoring a substance entry without an id", where);
                continue;
            }
            if (levels.containsKey(id)) warn("{}: duplicate hazard annotation for '{}' (last wins)", where, id);
            levels.put(id, parseLevels(entry, id, where));
            sources.put(id, string(entry, "source") == null ? "" : string(entry, "source").trim());
            confidences.put(id, parseConfidence(entry, id, where));
            HazardAnnotation annotation = parseAnnotation(entry, id, where);
            if (annotation != null) annotations.put(id, annotation);
        }

        Map<String, Set<String>> flags = loadSubstanceFlags();
        Catalog catalog = loadSubstanceCatalog();
        return Snapshot.of(curves, levels, sources, confidences, flags, annotations,
                catalog.substances(), catalog.extras());
    }

    private static Map<Dimension, Effect[]> defaultCurves()
    {
        Map<Dimension, Effect[]> curves = new EnumMap<>(Dimension.class);
        for (Dimension dimension : Dimension.values())
        {
            Effect[] curve = new Effect[MAX_LEVEL + 1];
            java.util.Arrays.fill(curve, ZERO_EFFECT);
            curves.put(dimension, curve);
        }
        return curves;
    }

    private static void parseDimensions(JsonObject dimensions, Map<Dimension, Effect[]> curves, String where)
    {
        for (Map.Entry<String, JsonElement> entry : dimensions.entrySet())
        {
            Optional<Dimension> dimension = Dimension.byKey(entry.getKey());
            if (dimension.isEmpty())
            {
                warn("{}: ignoring unknown hazard dimension '{}'", where, entry.getKey());
                continue;
            }
            if (!entry.getValue().isJsonObject())
            {
                warn("{}: dimension '{}' must be an object", where, entry.getKey());
                continue;
            }
            JsonElement levelsElement = entry.getValue().getAsJsonObject().get("levels");
            if (levelsElement == null || !levelsElement.isJsonArray())
            {
                warn("{}: dimension '{}' needs a 'levels' array", where, entry.getKey());
                continue;
            }
            Effect[] curve = curves.get(dimension.get());
            for (JsonElement levelElement : levelsElement.getAsJsonArray())
            {
                if (!levelElement.isJsonObject()) continue;
                JsonObject row = levelElement.getAsJsonObject();
                int level = (int) number(row, "level", -1.0);
                if (level < 0 || level > MAX_LEVEL)
                {
                    warn("{}: ignoring out-of-range effect row level {} in '{}'", where, level, entry.getKey());
                    continue;
                }
                try
                {
                    curve[level] = new Effect(
                            number(row, "damage_hp", 0.0),
                            number(row, "duration_s", 0.0),
                            number(row, "radius_blocks", 0.0),
                            number(row, "armor_damage", 0.0),
                            number(row, "penetration", 0.0));
                }
                catch (IllegalArgumentException e)
                {
                    warn("{}: bad effect for '{}' level {}: {}", where, entry.getKey(), level, e.getMessage());
                }
            }
        }
    }

    private static Map<Dimension, Integer> parseLevels(JsonObject entry, String id, String where)
    {
        Map<Dimension, Integer> result = new EnumMap<>(Dimension.class);
        for (Dimension dimension : Dimension.values()) result.put(dimension, 0);
        JsonElement levelsElement = entry.get("levels");
        if (levelsElement == null || !levelsElement.isJsonObject())
        {
            warn("{}: substance '{}' has no 'levels' object", where, id);
            return Collections.unmodifiableMap(result);
        }
        for (Map.Entry<String, JsonElement> levelEntry : levelsElement.getAsJsonObject().entrySet())
        {
            Optional<Dimension> dimension = Dimension.byKey(levelEntry.getKey());
            if (dimension.isEmpty())
            {
                warn("{}: substance '{}' has an unknown hazard dimension '{}'", where, id, levelEntry.getKey());
                continue;
            }
            JsonElement value = levelEntry.getValue();
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            {
                warn("{}: substance '{}' dimension '{}' must be a number", where, id, levelEntry.getKey());
                continue;
            }
            int level = value.getAsInt();
            if (level < 0 || level > MAX_LEVEL)
            {
                warn("{}: substance '{}' dimension '{}' level {} clamped into 0..{}",
                        where, id, levelEntry.getKey(), level, MAX_LEVEL);
                level = Math.max(0, Math.min(MAX_LEVEL, level));
            }
            result.put(dimension.get(), level);
        }
        return Collections.unmodifiableMap(result);
    }

    private static double parseConfidence(JsonObject entry, String id, String where)
    {
        if (!entry.has("confidence")) return DEFAULT_CONFIDENCE;
        JsonElement value = entry.get("confidence");
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
        {
            warn("{}: substance '{}' has a non-numeric confidence", where, id);
            return DEFAULT_CONFIDENCE;
        }
        double confidence = value.getAsDouble();
        if (!Double.isFinite(confidence) || confidence < 0.0 || confidence > 1.0)
        {
            warn("{}: substance '{}' confidence {} clamped into 0..1", where, id, confidence);
            return Math.max(0.0, Math.min(1.0, confidence));
        }
        return confidence;
    }

    /**
     * Reads the optional handwritten class/route fields from one hazards.json
     * entry. Levels are read directly (not through {@link #parseLevels(JsonObject,
     * String, String)}) so a dimension the annotation omits can fall back to a
     * rule instead of being silently forced to 0. Returns null when the entry
     * carries no handwritten annotation at all.
     */
    private static HazardAnnotation parseAnnotation(JsonObject entry, String id, String where)
    {
        JsonElement levelsElement = entry.get("levels");
        JsonObject levels = levelsElement != null && levelsElement.isJsonObject()
                ? levelsElement.getAsJsonObject() : null;
        Integer corrosive = levels == null ? null : annotationLevel(levels, "corrosive", id, where);
        Integer flammable = levels == null ? null : annotationLevel(levels, "flammable", id, where);
        Integer toxic = levels == null ? null : annotationLevel(levels, "toxic", id, where);
        Integer reactive = levels == null ? null : annotationLevel(levels, "reactive", id, where);

        String classKey = string(entry, "toxic_class");
        if (classKey == null) classKey = string(entry, "class");
        ToxicClass toxicClass = null;
        if (classKey != null && !classKey.isBlank())
        {
            Optional<ToxicClass> parsed = ToxicClass.byKey(classKey);
            if (parsed.isPresent()) toxicClass = parsed.get();
            else warn("{}: substance '{}' has unknown toxic class '{}'; rule fallback is allowed", where, id, classKey);
        }
        Route route = null;
        String routeKey = string(entry, "route");
        if (routeKey != null && !routeKey.isBlank())
        {
            Optional<Route> parsed = Route.byKey(routeKey);
            if (parsed.isPresent()) route = parsed.get();
            else warn("{}: substance '{}' has unknown route '{}'; rule fallback is allowed", where, id, routeKey);
        }

        HazardAnnotation annotation = new HazardAnnotation(corrosive, flammable, toxic, reactive, toxicClass, route);
        return annotation.isEmpty() ? null : annotation;
    }

    private static Integer annotationLevel(JsonObject levels, String dimension, String id, String where)
    {
        JsonElement value = levels.get(dimension);
        if (value == null) return null;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
        {
            warn("{}: substance '{}' handwritten '{}' level must be a number", where, id, dimension);
            return null;
        }
        int level = value.getAsInt();
        if (level < 0 || level > MAX_LEVEL)
        {
            warn("{}: substance '{}' handwritten '{}' level {} clamped into 0..{}",
                    where, id, dimension, level, MAX_LEVEL);
            level = Math.max(0, Math.min(MAX_LEVEL, level));
        }
        return level;
    }

    /**
     * Loads the classifier input metadata for the shipped catalog. This is
     * deliberately separate from {@link #loadSubstanceFlags()}: the legacy
     * flag fallback keeps its existing builtin-only semantics. The optional
     * {@code functional_groups} array is carried as {@link SpeciesExtras}
     * (without the atom graph) so V7.3 rules can match authored structure.
     */
    private static Catalog loadSubstanceCatalog()
    {
        Map<String, Substance> substances = new LinkedHashMap<>();
        Map<String, SpeciesExtras> extras = new LinkedHashMap<>();
        for (String resource : SUBSTANCE_CATALOG_RESOURCES)
        {
            String json = readResource(resource);
            if (json == null)
            {
                warn("Substance catalog {} is missing; its ids cannot be assessed", resource);
                continue;
            }
            try
            {
                JsonElement root = JsonParser.parseString(json);
                JsonArray array;
                if (root.isJsonArray()) array = root.getAsJsonArray();
                else if (root.isJsonObject() && root.getAsJsonObject().has("substances")
                        && root.getAsJsonObject().get("substances").isJsonArray())
                    array = root.getAsJsonObject().getAsJsonArray("substances");
                else
                {
                    warn("Substance catalog {} must be an array or a 'substances' object", resource);
                    continue;
                }
                for (JsonElement element : array)
                {
                    if (!element.isJsonObject()) continue;
                    try
                    {
                        JsonObject entry = element.getAsJsonObject();
                        Substance substance = parseCatalogSubstance(entry);
                        if (substance != null)
                        {
                            substances.put(substance.id(), substance);
                            extras.put(substance.id(), parseCatalogExtras(entry));
                        }
                    }
                    catch (RuntimeException e)
                    {
                        warn("Skipping a bad substance entry in {}: {}", resource, e.getMessage());
                    }
                }
            }
            catch (RuntimeException e)
            {
                warn("Cannot read substance catalog {}: {}", resource, e.toString());
            }
        }
        return new Catalog(substances, extras);
    }

    /** Authored functional-group tags only; the atom graph stays out of the hazard table. */
    private static SpeciesExtras parseCatalogExtras(JsonObject entry)
    {
        JsonElement groupsElement = entry.get("functional_groups");
        if (groupsElement == null || !groupsElement.isJsonArray()) return SpeciesExtras.EMPTY;
        List<String> groups = new java.util.ArrayList<>();
        for (JsonElement group : groupsElement.getAsJsonArray())
            if (group.isJsonPrimitive() && group.getAsJsonPrimitive().isString()
                    && !group.getAsString().isBlank())
                groups.add(group.getAsString().trim());
        return groups.isEmpty() ? SpeciesExtras.EMPTY
                : new SpeciesExtras(groups, List.of(), List.of(), List.of());
    }

    /** The shipped catalog metadata and the optional structure tags. */
    private record Catalog(Map<String, Substance> substances, Map<String, SpeciesExtras> extras)
    {
    }

    private static Substance parseCatalogSubstance(JsonObject entry)
    {
        String id = string(entry, "id");
        if (id == null || id.isBlank()) return null;
        String formula = string(entry, "formula");
        String nameEn = string(entry, "name_en");
        String nameZh = string(entry, "name_zh");
        SubstanceState state = parseState(string(entry, "state"));
        Set<String> flags = new LinkedHashSet<>();
        JsonElement flagsElement = entry.get("flags");
        if (flagsElement != null && flagsElement.isJsonArray())
            for (JsonElement flag : flagsElement.getAsJsonArray())
                if (flag.isJsonPrimitive())
                    flags.add(flag.getAsString().trim().toLowerCase(Locale.ROOT));
        return new Substance(id,
                formula == null ? "" : formula,
                nameEn == null ? id : nameEn,
                nameZh == null ? (nameEn == null ? id : nameEn) : nameZh,
                state,
                parseColor(string(entry, "color")),
                number(entry, "density", 1.0),
                number(entry, "molar_mass", 0.0),
                number(entry, "melting_c", 0.0),
                number(entry, "boiling_c", 100.0),
                flags);
    }

    private static SubstanceState parseState(String value)
    {
        if (value == null) return SubstanceState.LIQUID;
        try
        {
            return SubstanceState.from(value);
        }
        catch (RuntimeException e)
        {
            warn("Unknown substance state '{}'; assuming liquid", value);
            return SubstanceState.LIQUID;
        }
    }

    /** Parses {@code "#RRGGBB"}; invalid/missing colors fall back to opaque white. */
    private static int parseColor(String value)
    {
        if (value == null) return 0xFFFFFFFF;
        String hex = value.trim();
        if (hex.startsWith("#")) hex = hex.substring(1);
        try
        {
            return 0xFF000000 | Integer.parseInt(hex, 16);
        }
        catch (NumberFormatException e)
        {
            return 0xFFFFFFFF;
        }
    }

    private static Map<String, Set<String>> loadSubstanceFlags()
    {
        String json = readResource(SUBSTANCES_RESOURCE);
        if (json == null)
        {
            warn("Substance data {} is missing; hazard flag fallback is disabled", SUBSTANCES_RESOURCE);
            return Map.of();
        }
        try
        {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonArray()) return Map.of();
            Map<String, Set<String>> flags = new LinkedHashMap<>();
            for (JsonElement element : root.getAsJsonArray())
            {
                if (!element.isJsonObject()) continue;
                JsonObject entry = element.getAsJsonObject();
                String id = string(entry, "id");
                if (id == null || id.isBlank()) continue;
                Set<String> values = new LinkedHashSet<>();
                JsonElement flagsElement = entry.get("flags");
                if (flagsElement != null && flagsElement.isJsonArray())
                {
                    for (JsonElement flag : flagsElement.getAsJsonArray())
                        if (flag.isJsonPrimitive())
                            values.add(flag.getAsString().trim().toLowerCase(Locale.ROOT));
                }
                flags.put(id, Collections.unmodifiableSet(values));
            }
            return Collections.unmodifiableMap(flags);
        }
        catch (RuntimeException e)
        {
            warn("Cannot read substance flags from {}: {}", SUBSTANCES_RESOURCE, e.toString());
            return Map.of();
        }
    }

    private static String readResource(String path)
    {
        try (InputStream stream = HazardRegistry.class.getClassLoader().getResourceAsStream(path))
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

    private static String string(JsonObject object, String key)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive()) return null;
        return value.getAsString();
    }

    private static double number(JsonObject object, String key, double fallback)
    {
        JsonElement value = object.get(key);
        if (value == null) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return fallback;
        double parsed = value.getAsDouble();
        return Double.isFinite(parsed) ? parsed : fallback;
    }

    /**
     * Logs through the mod logger when Forge is up; falls back to silence in
     * the pure-JUnit environment so the registry stays testable.
     */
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
