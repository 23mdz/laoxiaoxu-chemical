package com.chemical.core.effect;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * V1.3a drug effect dimensions (design-drug-effects §3/§4): the eight built-in
 * dimensions each carry levels 1..5, and the drug products reference them with
 * per-level dose thresholds in grams.
 *
 * <p>The table is loaded from {@code data/chemical/effects/drugs.json} on the
 * classpath and is deliberately tolerant: a missing or corrupt file keeps the
 * registry empty (no effects), it never crashes a server. Dimensions, levels
 * and drugs are all data: a data pack can add a new dimension id or a new drug
 * without touching Java. This class is pure Java (Gson only) so the data and the
 * dose maths can be asserted in a plain JUnit JVM; the Minecraft-side effect
 * application lives in {@link DrugState}.</p>
 *
 * <p>Per-level fields follow the design schema: {@code effect}, {@code
 * duration_s}, {@code amplifier}, {@code side_effect}, {@code metabolism},
 * {@code addiction} and {@code tolerance}, plus the optional {@code
 * extra_effects} (several mob effects for one level) and {@code cures} (effect
 * ids the dose removes). Values are game-balance ESTIMATED approximations, not
 * pharmacological measurements.</p>
 *
 * <p><strong>Problem:</strong> a dose must resolve to one data-authored effect
 * row per dimension instead of hard-coded potion logic.</p>
 *
 * <p><strong>Invariants:</strong> levels are clamped into
 * {@value #MIN_LEVEL}..{@value #MAX_LEVEL}; the public table is read-only and
 * reloaded as one snapshot; a missing/corrupt document leaves the registry empty
 * (no effects) and never throws; every numeric value is ESTIMATED game balance,
 * never a pharmacological measurement. <strong>Mutable state:</strong> only the
 * private static volatility/loading fields, replaced on reload; the exposed
 * records are immutable.</p>
 *
 * <p><strong>Callers:</strong> {@link com.chemical.chemistry.DrugState} and
 * {@link com.chemical.item.MedicationItem} for dose application,
 * {@link SarEngine} for structure-derived dimensions, {@code ChemicalCommands}
 * for the drug inspection commands, and the headless JUnit suites that assert
 * the shipped data and the dose maths.</p>
 */
public final class EffectRegistry
{
    /** Lowest authored drug level. */
    public static final int MIN_LEVEL = 1;
    /** Highest authored drug level (the design caps every dimension at 5). */
    public static final int MAX_LEVEL = 5;
    /** Dose resolution of the drug system: 0.1 g. */
    public static final double DOSE_PRECISION_G = 0.1;
    /** Classpath location of the effect table. */
    public static final String DRUGS_RESOURCE = "data/chemical/effects/drugs.json";

    /** The eight built-in dimensions of design-drug-effects §3, in design order. */
    public static final List<String> BUILTIN_DIMENSIONS = List.of(
            "analgesic", "antipyretic", "antibiotic", "antihistamine",
            "anesthetic", "stimulant", "sedative", "hallucinogen");

    private static final double DEFAULT_METABOLISM_PER_S = 0.05;
    private static final double DEFAULT_TABLET_MASS_G = 0.5;

    /** Zero effect row used when a dimension is missing a level. */
    private static final Level EMPTY_LEVEL = new Level(1, "minecraft:empty", 0.0, 0,
            List.of(), List.of(), null, 0.0, DEFAULT_METABOLISM_PER_S, 0.0, 0.0);

    /**
     * One auxiliary mob effect applied together with the main level effect,
     * e.g. a stimulant raising movement, mining and attack at once.
     */
    public record ExtraEffect(String effect, int amplifier)
    {
        public ExtraEffect
        {
            if (effect == null || effect.isBlank())
                throw new IllegalArgumentException("drug extra effect id must not be blank");
            if (amplifier < 0)
                throw new IllegalArgumentException("drug extra effect amplifier must be >= 0");
        }
    }

    /**
     * One level row of a drug dimension.
     *
     * @param effect       primary mob effect id (vanilla or modded)
     * @param durationS    how long one dose keeps this level, in seconds
     * @param amplifier    vanilla mob effect amplifier (0 = level I)
     * @param extraEffects additional effects applied with the primary one
     * @param cures        effect ids the dose clears immediately
     * @param sideEffect   post-effect debuff id, null when the level has none
     * @param sideDurationS post-effect debuff duration in seconds
     * @param metabolism   level points lost per second after the duration ends
     * @param addiction    addiction gained per dose (0..1 scale)
     * @param tolerance    tolerance gained per dose (0..1 scale)
     */
    public record Level(int level, String effect, double durationS, int amplifier,
                        List<ExtraEffect> extraEffects, List<String> cures,
                        String sideEffect, double sideDurationS,
                        double metabolism, double addiction, double tolerance)
    {
        public Level
        {
            if (level < MIN_LEVEL || level > MAX_LEVEL)
                throw new IllegalArgumentException("drug level must be within " + MIN_LEVEL + ".." + MAX_LEVEL);
            if (effect == null || effect.isBlank())
                throw new IllegalArgumentException("drug level effect id must not be blank");
            if (durationS < 0.0)
                throw new IllegalArgumentException("drug level duration_s must be >= 0");
            if (amplifier < 0)
                throw new IllegalArgumentException("drug level amplifier must be >= 0");
            if (sideDurationS < 0.0)
                throw new IllegalArgumentException("drug level side_duration_s must be >= 0");
            if (metabolism < 0.0 || addiction < 0.0 || tolerance < 0.0)
                throw new IllegalArgumentException("drug level metabolism/addiction/tolerance must be >= 0");
            extraEffects = extraEffects == null ? List.of() : List.copyOf(extraEffects);
            cures = cures == null ? List.of() : List.copyOf(cures);
        }

        /** True when the row declares a post-effect debuff. */
        public boolean hasSideEffect()
        {
            return sideEffect != null && !sideEffect.isBlank();
        }
    }

    /** One data-driven drug dimension (analgesic, stimulant, ...). */
    public record Dimension(String id, String label, double metabolism, String withdrawalEffect,
                            Map<Integer, Level> levels)
    {
        public Dimension
        {
            if (id == null || id.isBlank())
                throw new IllegalArgumentException("drug dimension id must not be blank");
            if (metabolism < 0.0)
                throw new IllegalArgumentException("drug dimension metabolism must be >= 0");
            levels = Collections.unmodifiableMap(new LinkedHashMap<>(levels));
        }

        /** Row of one level, empty when the data pack skipped that level. */
        public Optional<Level> level(int level)
        {
            return Optional.ofNullable(levels.get(level));
        }

        /** Row of one level, or an inert row when the level is missing. */
        public Level requireLevel(int level)
        {
            return levels.getOrDefault(level, EMPTY_LEVEL);
        }

        /** Highest authored level (0 when the dimension has no rows). */
        public int highestLevel()
        {
            int highest = 0;
            for (int level : levels.keySet())
                if (level > highest) highest = level;
            return highest;
        }

        /** True when levels 1..5 are all authored. */
        public boolean isComplete()
        {
            for (int level = MIN_LEVEL; level <= MAX_LEVEL; level++)
                if (!levels.containsKey(level)) return false;
            return true;
        }

        /** True when the dimension declares a withdrawal debuff for addiction. */
        public boolean hasWithdrawal()
        {
            return withdrawalEffect != null && !withdrawalEffect.isBlank();
        }
    }

    /**
     * One drug product: which dimensions it acts on and the dose (grams) needed
     * for each level of each dimension. E.g. aspirin acts on analgesic and
     * antipyretic with independent thresholds.
     */
    public record Drug(String id, String name, String source, double tabletMassG,
                       Map<String, double[]> doseThresholds)
    {
        public Drug
        {
            if (id == null || id.isBlank())
                throw new IllegalArgumentException("drug id must not be blank");
            if (tabletMassG < DOSE_PRECISION_G)
                throw new IllegalArgumentException("drug tablet_mass_g must be >= " + DOSE_PRECISION_G);
            Map<String, double[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, double[]> entry : doseThresholds.entrySet())
            {
                double[] thresholds = entry.getValue();
                if (thresholds == null || thresholds.length != MAX_LEVEL)
                    throw new IllegalArgumentException("drug '" + id + "' dimension '" + entry.getKey()
                            + "' needs " + MAX_LEVEL + " dose thresholds");
                for (int i = 1; i < thresholds.length; i++)
                    if (!(thresholds[i] > thresholds[i - 1]))
                        throw new IllegalArgumentException("drug '" + id + "' dimension '" + entry.getKey()
                                + "' dose thresholds must strictly increase");
                copy.put(entry.getKey(), thresholds.clone());
            }
            doseThresholds = Collections.unmodifiableMap(copy);
        }

        /** Dimensions this drug acts on (declaration order). */
        public Set<String> dimensions()
        {
            return doseThresholds.keySet();
        }

        /**
         * Level reached by one dose, 0 when the dose is below the first threshold
         * or the drug does not act on that dimension.
         */
        public int levelFor(String dimension, double grams)
        {
            double[] thresholds = doseThresholds.get(dimension);
            if (thresholds == null) return 0;
            double dose = DrugMetabolism.roundDose(grams);
            int level = 0;
            for (int i = 0; i < thresholds.length; i++)
                if (dose + 1.0E-9 >= thresholds[i]) level = i + 1;
            return level;
        }

        /** Dose (rounded grams) needed for one level, NaN when unknown. */
        public double thresholdFor(String dimension, int level)
        {
            double[] thresholds = doseThresholds.get(dimension);
            if (thresholds == null || level < MIN_LEVEL || level > MAX_LEVEL) return Double.NaN;
            return thresholds[level - 1];
        }
    }

    /** Immutable parsed table swapped as a whole by {@link #reload()}. */
    private record Snapshot(Map<String, Dimension> dimensions, Map<String, Drug> drugs,
                            String defaultDrugId)
    {
        static Snapshot empty()
        {
            return new Snapshot(Map.of(), Map.of(), null);
        }
    }

    private static volatile Snapshot snapshot = Snapshot.empty();
    private static volatile boolean loaded = false;

    private EffectRegistry()
    {
    }

    /** Loads the built-in table once; a missing file keeps the registry empty. */
    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        String json = readResource(DRUGS_RESOURCE);
        if (json == null)
        {
            warn("Drug effect data {} is missing; drugs stay inert", DRUGS_RESOURCE);
            return;
        }
        try
        {
            snapshot = parse(json, DRUGS_RESOURCE);
        }
        catch (RuntimeException e)
        {
            error("Bad drug effect data " + DRUGS_RESOURCE + "; drugs stay inert", e);
        }
    }

    /** Clears the table and reloads {@code data/chemical/effects/drugs.json}. */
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

    /** Dimensions in data order. */
    public static List<Dimension> dimensions()
    {
        return List.copyOf(table().dimensions().values());
    }

    /** Dimension ids in data order. */
    public static Set<String> dimensionIds()
    {
        return table().dimensions().keySet();
    }

    /** One dimension by id. */
    public static Optional<Dimension> dimension(String id)
    {
        if (id == null) return Optional.empty();
        return Optional.ofNullable(table().dimensions().get(id.trim().toLowerCase(java.util.Locale.ROOT)));
    }

    /** Drug products in data order. */
    public static List<Drug> drugs()
    {
        return List.copyOf(table().drugs().values());
    }

    /** Drug product ids in data order. */
    public static Set<String> drugIds()
    {
        return table().drugs().keySet();
    }

    /** One drug by id; the lookup is case-insensitive. */
    public static Optional<Drug> drug(String id)
    {
        if (id == null) return Optional.empty();
        return Optional.ofNullable(table().drugs().get(id.trim().toLowerCase(java.util.Locale.ROOT)));
    }

    /** First authored drug; the medication item's fallback label. */
    public static String defaultDrugId()
    {
        return table().defaultDrugId();
    }

    /**
     * Level one dose reaches on one dimension, 0 when the drug or dimension is
     * unknown or the dose is below every threshold.
     */
    public static int levelForDose(String drugId, String dimensionId, double grams)
    {
        Optional<Drug> drug = drug(drugId);
        if (drug.isEmpty()) return 0;
        return drug.get().levelFor(dimensionId, grams);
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
        JsonObject root = rootElement.getAsJsonObject();

        Map<String, Dimension> dimensions = new LinkedHashMap<>();
        JsonElement dimensionsElement = root.get("dimensions");
        if (dimensionsElement == null || !dimensionsElement.isJsonArray())
        {
            warn("{}: 'dimensions' must be an array; drugs stay inert", where);
            return Snapshot.empty();
        }
        for (JsonElement element : dimensionsElement.getAsJsonArray())
        {
            if (!element.isJsonObject())
            {
                warn("{}: ignoring a non-object dimension entry", where);
                continue;
            }
            parseDimension(element.getAsJsonObject(), dimensions, where);
        }

        Map<String, Drug> drugs = new LinkedHashMap<>();
        JsonElement drugsElement = root.get("drugs");
        if (drugsElement == null || !drugsElement.isJsonArray())
            warn("{}: 'drugs' must be an array; no drug product is available", where);
        else
            for (JsonElement element : drugsElement.getAsJsonArray())
            {
                if (!element.isJsonObject())
                {
                    warn("{}: ignoring a non-object drug entry", where);
                    continue;
                }
                parseDrug(element.getAsJsonObject(), dimensions, drugs, where);
            }

        String defaultDrugId = drugs.isEmpty() ? null : drugs.keySet().iterator().next();
        return new Snapshot(Collections.unmodifiableMap(dimensions),
                Collections.unmodifiableMap(drugs), defaultDrugId);
    }

    private static void parseDimension(JsonObject entry, Map<String, Dimension> into, String where)
    {
        String id = string(entry, "id");
        if (id == null || id.isBlank())
        {
            warn("{}: ignoring a dimension without an id", where);
            return;
        }
        id = id.trim().toLowerCase(java.util.Locale.ROOT);
        if (into.containsKey(id)) warn("{}: duplicate dimension '{}' (last wins)", where, id);

        double metabolism = number(entry, "metabolism", DEFAULT_METABOLISM_PER_S);
        String withdrawal = string(entry, "withdrawal_effect");
        String label = string(entry, "label");
        if (label == null || label.isBlank()) label = id;

        Map<Integer, Level> levels = new LinkedHashMap<>();
        JsonElement levelsElement = entry.get("levels");
        if (levelsElement == null || !levelsElement.isJsonArray())
        {
            warn("{}: dimension '{}' needs a 'levels' array", where, id);
            return;
        }
        for (JsonElement levelElement : levelsElement.getAsJsonArray())
        {
            if (!levelElement.isJsonObject())
            {
                warn("{}: ignoring a non-object level row in '{}'", where, id);
                continue;
            }
            JsonObject row = levelElement.getAsJsonObject();
            int level = (int) number(row, "level", -1.0);
            if (level < MIN_LEVEL || level > MAX_LEVEL)
            {
                warn("{}: ignoring out-of-range level {} in '{}'", where, level, id);
                continue;
            }
            String effect = string(row, "effect");
            if (effect == null || effect.isBlank())
            {
                warn("{}: level {} of '{}' has no 'effect'; ignored", where, level, id);
                continue;
            }
            try
            {
                levels.put(level, new Level(level, effect,
                        number(row, "duration_s", 0.0),
                        (int) number(row, "amplifier", 0.0),
                        parseExtras(row, id, level, where),
                        parseCures(row),
                        string(row, "side_effect"),
                        number(row, "side_duration_s", 0.0),
                        number(row, "metabolism", metabolism),
                        number(row, "addiction", 0.0),
                        number(row, "tolerance", 0.0)));
            }
            catch (IllegalArgumentException e)
            {
                warn("{}: ignoring level {} of '{}': {}", where, level, id, e.getMessage());
            }
        }
        if (!levels.keySet().containsAll(List.of(1, 2, 3, 4, 5)))
            warn("{}: dimension '{}' does not author levels 1..{}", where, id, MAX_LEVEL);

        try
        {
            into.put(id, new Dimension(id, label, metabolism, withdrawal, levels));
        }
        catch (IllegalArgumentException e)
        {
            warn("{}: rejecting dimension '{}': {}", where, id, e.getMessage());
        }
    }

    private static List<ExtraEffect> parseExtras(JsonObject row, String dimensionId, int level, String where)
    {
        List<ExtraEffect> extras = new ArrayList<>();
        JsonElement element = row.get("extra_effects");
        if (element == null) return extras;
        if (!element.isJsonArray())
        {
            warn("{}: 'extra_effects' of '{}' level {} must be an array", where, dimensionId, level);
            return extras;
        }
        for (JsonElement extraElement : element.getAsJsonArray())
        {
            if (!extraElement.isJsonObject()) continue;
            JsonObject extra = extraElement.getAsJsonObject();
            String effect = string(extra, "effect");
            if (effect == null || effect.isBlank()) continue;
            try
            {
                extras.add(new ExtraEffect(effect, (int) number(extra, "amplifier", 0.0)));
            }
            catch (IllegalArgumentException e)
            {
                warn("{}: ignoring extra effect of '{}' level {}: {}", where, dimensionId, level, e.getMessage());
            }
        }
        return extras;
    }

    private static List<String> parseCures(JsonObject row)
    {
        List<String> cures = new ArrayList<>();
        JsonElement element = row.get("cures");
        if (element == null || !element.isJsonArray()) return cures;
        for (JsonElement cure : element.getAsJsonArray())
        {
            if (!cure.isJsonPrimitive()) continue;
            String id = cure.getAsString();
            if (id != null && !id.isBlank()) cures.add(id.trim());
        }
        return cures;
    }

    private static void parseDrug(JsonObject entry, Map<String, Dimension> dimensions,
                                  Map<String, Drug> into, String where)
    {
        String id = string(entry, "id");
        if (id == null || id.isBlank())
        {
            warn("{}: ignoring a drug without an id", where);
            return;
        }
        id = id.trim().toLowerCase(java.util.Locale.ROOT);
        if (into.containsKey(id)) warn("{}: duplicate drug '{}' (last wins)", where, id);

        String name = string(entry, "name");
        if (name == null || name.isBlank()) name = id;
        String source = string(entry, "source");
        if (source == null) source = "";
        double tabletMassG = number(entry, "tablet_mass_g", DEFAULT_TABLET_MASS_G);

        Map<String, double[]> thresholds = new LinkedHashMap<>();
        JsonElement activeElement = entry.get("active");
        if (activeElement == null || !activeElement.isJsonArray())
        {
            warn("{}: drug '{}' needs an 'active' array", where, id);
            return;
        }
        for (JsonElement activeEntry : activeElement.getAsJsonArray())
        {
            if (!activeEntry.isJsonObject())
            {
                warn("{}: ignoring a non-object active entry of drug '{}'", where, id);
                continue;
            }
            JsonObject active = activeEntry.getAsJsonObject();
            String dimensionId = string(active, "dimension");
            if (dimensionId == null || dimensionId.isBlank())
            {
                warn("{}: ignoring an active entry of drug '{}' without a dimension", where, id);
                continue;
            }
            dimensionId = dimensionId.trim().toLowerCase(java.util.Locale.ROOT);
            if (!dimensions.containsKey(dimensionId))
            {
                warn("{}: drug '{}' references unknown dimension '{}'", where, id, dimensionId);
                continue;
            }
            JsonElement dosesElement = active.get("dose_g");
            if (dosesElement == null || !dosesElement.isJsonArray()
                    || dosesElement.getAsJsonArray().size() != MAX_LEVEL)
            {
                warn("{}: drug '{}' dimension '{}' needs {} dose_g thresholds", where, id, dimensionId, MAX_LEVEL);
                continue;
            }
            double[] doses = new double[MAX_LEVEL];
            boolean valid = true;
            for (int i = 0; i < MAX_LEVEL; i++)
            {
                JsonElement doseElement = dosesElement.getAsJsonArray().get(i);
                if (!doseElement.isJsonPrimitive() || !doseElement.getAsJsonPrimitive().isNumber())
                {
                    valid = false;
                    break;
                }
                doses[i] = doseElement.getAsDouble();
            }
            if (!valid)
            {
                warn("{}: drug '{}' dimension '{}' has a non-numeric dose_g threshold", where, id, dimensionId);
                continue;
            }
            thresholds.put(dimensionId, doses);
        }
        if (thresholds.isEmpty())
        {
            warn("{}: drug '{}' has no usable dimension; ignored", where, id);
            return;
        }
        try
        {
            into.put(id, new Drug(id, name, source, tabletMassG, thresholds));
        }
        catch (IllegalArgumentException e)
        {
            warn("{}: rejecting drug '{}': {}", where, id, e.getMessage());
        }
    }

    // ------------------------------------------------------------ helpers ----

    private static String readResource(String path)
    {
        try (InputStream stream = EffectRegistry.class.getClassLoader().getResourceAsStream(path))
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
