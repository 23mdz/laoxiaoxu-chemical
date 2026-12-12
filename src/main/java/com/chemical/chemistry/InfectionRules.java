package com.chemical.chemistry;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

/**
 * V1.3b infection table (design-drug-effects §3.6): the pure data and maths of
 * wounds that can infect, in exactly the same spirit as {@link HazardRegistry}
 * and the V1.3a drug dimensions.
 *
 * <p>The table is loaded from {@code data/chemical/effects/infection.json} on the
 * classpath and stays deliberately tolerant: a missing or corrupt file makes
 * every chance zero instead of crashing a server. All numbers are ESTIMATED
 * game balance, not medical data.</p>
 *
 * <p>Nothing in this class touches Minecraft, so the probabilities, thresholds,
 * antibiotic course and disinfectant window can be asserted in a plain JUnit
 * JVM. The world-facing half lives in {@code com.chemical.item.InfectionState}.</p>
 */
public final class InfectionRules
{
    /** Classpath location of the infection table. */
    public static final String RESOURCE = "data/chemical/effects/infection.json";

    /** Wound kinds the design distinguishes. */
    public static final String BLADE = "blade";
    public static final String CHEMICAL_BURN = "chemical_burn";
    public static final String OTHER = "other";
    /** Wound kinds in data order. */
    public static final List<String> KIND_IDS = List.of(BLADE, CHEMICAL_BURN, OTHER);

    /** Infection value range: 0 (healthy) .. 100 (max). */
    public static final double MAX_INFECTION = 100.0;
    /** Lowest infection level (healthy). */
    public static final int MIN_LEVEL = 0;
    /** Highest infection level (design §3.6: three levels). */
    public static final int MAX_LEVEL = 3;

    /** Default thresholds for levels 1/2/3 when the data pack omits them. */
    public static final double DEFAULT_THRESHOLD_1 = 25.0;
    public static final double DEFAULT_THRESHOLD_2 = 55.0;
    public static final double DEFAULT_THRESHOLD_3 = 85.0;
    /** Default infection gain per triggered wound. */
    public static final double DEFAULT_MIN_GAIN = 20.0;
    public static final double DEFAULT_MAX_GAIN = 35.0;
    /** Default self-decay: one step every 60 s. */
    public static final double DEFAULT_DECAY_AMOUNT = 5.0;
    public static final int DEFAULT_DECAY_INTERVAL_SECONDS = 60;
    /** Default preventive disinfectant window: 120 s (V1.3b user decision). */
    public static final int DEFAULT_DISINFECT_WINDOW_SECONDS = 120;
    /** Default antibiotic immunity after the infection is cleared: 30 s. */
    public static final int DEFAULT_IMMUNE_SECONDS = 30;
    /** Default symptom refresh interval: 2 s. */
    public static final int DEFAULT_SYMPTOM_INTERVAL_SECONDS = 2;
    /** Substance flag that also marks a disinfectant (id list still works). */
    public static final String DEFAULT_DISINFECT_FLAG = "disinfectant";

    /** Vanilla damage message ids that are damage-over-time and never infect. */
    private static final List<String> DEFAULT_IGNORED_DAMAGE_TYPES = List.of(
            "in_fire", "on_fire", "lava", "hot_floor", "campfire", "sweet_berry_bush",
            "cactus", "starve", "wither", "wither_skull", "drown", "freeze", "fall",
            "fly_into_wall", "cramming", "out_of_world", "generic", "fell_out_of_world",
            "chemical.infection");

    /** One secondary mob effect of an infection level. */
    public record MobEffectRef(String effect, int amplifier)
    {
        public MobEffectRef
        {
            if (effect == null || effect.isBlank())
                throw new IllegalArgumentException("infection effect id must not be blank");
            if (amplifier < 0)
                throw new IllegalArgumentException("infection effect amplifier must be >= 0");
        }
    }

    /**
     * One infection level row: the hit-point drain, the debuffs and (level 3)
     * the random blindness burst of design §3.6.
     */
    public record SymptomLevel(int level, double damageHpPerSecond,
                               List<MobEffectRef> effects,
                               double blindnessChancePerSymptom,
                               double blindnessDurationS)
    {
        public SymptomLevel
        {
            if (level < 1 || level > MAX_LEVEL)
                throw new IllegalArgumentException("infection level must be 1.." + MAX_LEVEL);
            effects = List.copyOf(effects);
        }

        /** True when this level deals any continuous damage. */
        public boolean dealsDamage()
        {
            return damageHpPerSecond > 0.0;
        }
    }

    private record Snapshot(Map<String, Double> chances, double minGain, double maxGain,
                            double[] thresholds, double decayAmount, int decayIntervalSeconds,
                            int disinfectWindowSeconds, double disinfectMultiplier,
                            double disinfectDoseG, Set<String> disinfectSubstances,
                            Set<String> disinfectFlags, int[] coursesByLevel, int immuneSeconds,
                            int symptomIntervalSeconds, Set<String> ignoredDamageTypes,
                            Map<String, Integer> cooldownTicks, Set<String> chemicalBurnMessages,
                            Map<Integer, SymptomLevel> levels)
    {
        static Snapshot empty()
        {
            return new Snapshot(Map.of(), DEFAULT_MIN_GAIN, DEFAULT_MAX_GAIN,
                    new double[]{DEFAULT_THRESHOLD_1, DEFAULT_THRESHOLD_2, DEFAULT_THRESHOLD_3},
                    DEFAULT_DECAY_AMOUNT, DEFAULT_DECAY_INTERVAL_SECONDS,
                    DEFAULT_DISINFECT_WINDOW_SECONDS, 0.0, 5.0,
                    Set.of("hydrogen_peroxide", "iodine", "sodium_hypochlorite"),
                    Set.of(DEFAULT_DISINFECT_FLAG), new int[]{1, 2, 3}, DEFAULT_IMMUNE_SECONDS,
                    DEFAULT_SYMPTOM_INTERVAL_SECONDS, Set.copyOf(DEFAULT_IGNORED_DAMAGE_TYPES),
                    Map.of(), Set.of("chemical.chemical_burn", "chemical:chemical_burn"),
                    Map.of());
        }
    }

    private static volatile Snapshot snapshot = Snapshot.empty();
    private static volatile boolean loaded = false;

    private InfectionRules()
    {
    }

    // --------------------------------------------------------------- loading ----

    /** Loads the built-in table once; a missing file keeps every chance at zero. */
    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        String json = readResource(RESOURCE);
        if (json == null)
        {
            warn("Infection data {} is missing; wounds stay harmless", RESOURCE);
            return;
        }
        try
        {
            snapshot = parse(json, RESOURCE);
        }
        catch (RuntimeException e)
        {
            error("Bad infection data " + RESOURCE + "; wounds stay harmless", e);
        }
    }

    /** Clears the table and reloads {@code data/chemical/effects/infection.json}. */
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

    // ------------------------------------------------------------ wound kinds ----

    /** Base infection chance of one wound kind, 0..1. */
    public static double chanceFor(String kind)
    {
        if (kind == null) return 0.0;
        return table().chances().getOrDefault(normalize(kind), 0.0);
    }

    /**
     * Chance after the prevention windows: a disinfected player is multiplied
     * by the data pack multiplier (0 by default, i.e. fully protected), and a
     * PvP hit is zeroed when the server disabled PvP infection.
     */
    public static double effectiveChance(String kind, boolean disinfected,
                                         boolean pvpEnabled, boolean pvpDamage)
    {
        double chance = chanceFor(kind);
        if (disinfected) chance *= table().disinfectMultiplier();
        if (pvpDamage && !pvpEnabled) chance = 0.0;
        return Math.max(0.0, Math.min(1.0, chance));
    }

    /** True when the damage message id is a damage-over-time source (never infects). */
    public static boolean isIgnoredSource(String damageMessageId)
    {
        if (damageMessageId == null || damageMessageId.isBlank()) return true;
        return table().ignoredDamageTypes().contains(normalize(damageMessageId));
    }

    /** True when the damage message id identifies a chemical burn. */
    public static boolean isChemicalBurnMessage(String damageMessageId)
    {
        if (damageMessageId == null || damageMessageId.isBlank()) return false;
        return table().chemicalBurnMessages().contains(normalize(damageMessageId));
    }

    /** Minimum ticks between two infection attempts of one wound kind. */
    public static int cooldownTicks(String kind)
    {
        if (kind == null) return 0;
        return Math.max(0, table().cooldownTicks().getOrDefault(normalize(kind), 0));
    }

    /** Whether a wound kind may attempt a roll again after {@code lastTick}. */
    public static boolean canRoll(String kind, long nowTick, long lastTick)
    {
        if (lastTick <= 0L) return true;
        long elapsed = nowTick - lastTick;
        if (elapsed < 0L) return true;
        return elapsed >= cooldownTicks(kind);
    }

    // ----------------------------------------------------------- infection gain ----

    /** Lowest infection gain of one triggered wound. */
    public static double minGain()
    {
        return table().minGain();
    }

    /** Highest infection gain of one triggered wound. */
    public static double maxGain()
    {
        return table().maxGain();
    }

    /**
     * One wound's infection gain for an already rolled uniform value in
     * [0, 1), rounded to a whole point. Kept separate from
     * {@link #rollGain(Random)} so the Minecraft side can pass its
     * {@code RandomSource} value without this pure class referencing Minecraft.
     */
    public static int gainFor(double roll)
    {
        double clamped = Double.isFinite(roll) ? Math.max(0.0, Math.min(0.999999, roll)) : 0.0;
        double min = minGain();
        double max = maxGain();
        if (!(max > min)) return (int) Math.round(Math.max(0.0, min));
        return (int) Math.round(min + clamped * (max - min));
    }

    /** One wound's infection gain, uniformly distributed in the configured range. */
    public static int rollGain(Random random)
    {
        if (random == null) random = new Random();
        return gainFor(random.nextDouble());
    }

    // ------------------------------------------------------------ thresholds ----

    /** Infection value where one level starts; level 1..3. */
    public static double threshold(int level)
    {
        double[] thresholds = table().thresholds();
        if (level < 1 || level > thresholds.length) return Double.NaN;
        return thresholds[level - 1];
    }

    /**
     * Infection level reached by an infection value: 0 below the first
     * threshold, then 1..3. Non-finite values are clamped into 0..100 first.
     */
    public static int levelFor(double infection)
    {
        double value = clampInfection(infection);
        int level = 0;
        for (int i = 0; i < MAX_LEVEL; i++)
            if (value >= threshold(i + 1)) level = i + 1;
        return level;
    }

    /** Clamps an infection value into 0..100; NaN counts as 0. */
    public static double clampInfection(double infection)
    {
        if (!Double.isFinite(infection)) return 0.0;
        return Math.max(0.0, Math.min(MAX_INFECTION, infection));
    }

    // ------------------------------------------------------------- self-decay ----

    /** Infection points removed per decay step. */
    public static double decayAmount()
    {
        return table().decayAmount();
    }

    /** Ticks between two self-decay steps (60 s by default). */
    public static long decayIntervalTicks()
    {
        return Math.max(1L, Math.round(table().decayIntervalSeconds() * 20.0));
    }

    /** Applies whole self-decay steps for the elapsed ticks; never below zero. */
    public static double applyDecay(double infection, long elapsedTicks)
    {
        double value = clampInfection(infection);
        long interval = decayIntervalTicks();
        if (interval <= 0L || elapsedTicks <= 0L) return value;
        long steps = elapsedTicks / interval;
        return clampInfection(value - steps * decayAmount());
    }

    // ------------------------------------------------------------- antibiotics ----

    /**
     * Infection value after one antibiotic course: the infection drops one
     * level and lands on the lower threshold (level 1 clears to 0). Clearing a
     * level-3 infection therefore takes three courses, a level-2 two and a
     * level-1 one, exactly as design §3.6 requires.
     */
    public static double afterAntibioticCourse(double infection)
    {
        int level = levelFor(infection);
        if (level <= 0) return 0.0;
        return level <= 1 ? 0.0 : threshold(level - 1);
    }

    /** Courses needed to clear one infection level: [1, 2, 3]. */
    public static int coursesToClear(int level)
    {
        if (level <= 0) return 0;
        int[] courses = table().coursesByLevel();
        int index = Math.min(level, courses.length) - 1;
        return Math.max(1, courses[index]);
    }

    /** Ticks of immunity granted after the infection is fully cleared. */
    public static long immuneTicks()
    {
        return Math.max(0L, Math.round(table().immuneSeconds() * 20.0));
    }

    // ------------------------------------------------------------ disinfectant ----

    /**
     * True when a substance is a preventive disinfectant, either by id or by
     * its {@code disinfectant} flag (design §3.6: H2O2 / iodine / hypochlorite).
     */
    public static boolean isDisinfectant(String substanceId, Collection<String> flags)
    {
        if (substanceId == null || substanceId.isBlank())
        {
            if (flags == null) return false;
        }
        Snapshot table = table();
        if (substanceId != null
                && table.disinfectSubstances().contains(normalize(substanceId)))
            return true;
        if (flags == null) return false;
        for (String flag : flags)
            if (flag != null && table.disinfectFlags().contains(normalize(flag)))
                return true;
        return false;
    }

    /** Length of the preventive window, in ticks (120 s by default). */
    public static long disinfectWindowTicks()
    {
        return Math.max(0L, Math.round(table().disinfectWindowSeconds() * 20.0));
    }

    /** Solution mass consumed by one application, in grams. */
    public static double disinfectDoseG()
    {
        return Math.max(0.0, table().disinfectDoseG());
    }

    /** Chance multiplier while the preventive window is active. */
    public static double disinfectMultiplier()
    {
        return Math.max(0.0, Math.min(1.0, table().disinfectMultiplier()));
    }

    // --------------------------------------------------------------- symptoms ----

    /** Symptom interval in ticks (the debuff/damage refresh cadence). */
    public static long symptomIntervalTicks()
    {
        return Math.max(1L, Math.round(table().symptomIntervalSeconds() * 20.0));
    }

    /** One authored symptom level, empty when the data pack skipped it. */
    public static Optional<SymptomLevel> level(int level)
    {
        if (level < 1 || level > MAX_LEVEL) return Optional.empty();
        return Optional.ofNullable(table().levels().get(level));
    }

    /** Highest authored symptom level (0 when the table has no rows). */
    public static int maxLevel()
    {
        int highest = 0;
        for (int level : table().levels().keySet())
            if (level > highest) highest = level;
        return highest;
    }

    /** Symptom rows in data order. */
    public static List<SymptomLevel> levels()
    {
        return List.copyOf(table().levels().values());
    }

    // ----------------------------------------------------------- same-tick max ----

    /**
     * Conditional probability of a second same-tick roll given that the first
     * roll at {@code previousChance} already missed. Rolling this value keeps
     * the total trigger chance exactly equal to {@code max(previous, next)}.
     */
    public static double upgradeChance(double previousChance, double nextChance)
    {
        double previous = Math.max(0.0, Math.min(1.0, previousChance));
        double next = Math.max(0.0, Math.min(1.0, nextChance));
        if (next <= previous) return 0.0;
        if (previous >= 1.0) return 1.0;
        return (next - previous) / (1.0 - previous);
    }

    // ---------------------------------------------------------------- parsing ----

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

        Map<String, Double> chances = new LinkedHashMap<>();
        JsonObject trigger = object(root, "trigger");
        JsonObject chanceTable = object(trigger, "chance");
        if (chanceTable != null)
            for (Map.Entry<String, JsonElement> entry : chanceTable.entrySet())
            {
                try
                {
                    double chance = entry.getValue().getAsDouble();
                    chances.put(normalize(entry.getKey()), Math.max(0.0, Math.min(1.0, chance)));
                }
                catch (RuntimeException e)
                {
                    warn("{}: ignoring non-numeric chance of wound kind '{}'", where, entry.getKey());
                }
            }
        if (chances.isEmpty())
            warn("{}: 'trigger.chance' is missing; wounds stay harmless", where);

        JsonObject gain = object(trigger, "gain");
        double minGain = number(gain, "min", DEFAULT_MIN_GAIN);
        double maxGain = number(gain, "max", DEFAULT_MAX_GAIN);
        if (maxGain < minGain)
        {
            warn("{}: trigger.gain.max < min; swapping", where);
            double swap = minGain;
            minGain = maxGain;
            maxGain = swap;
        }

        Map<String, Integer> cooldowns = new LinkedHashMap<>();
        JsonObject cooldownTable = object(trigger, "cooldown_ticks");
        if (cooldownTable != null)
            for (Map.Entry<String, JsonElement> entry : cooldownTable.entrySet())
            {
                if (!entry.getValue().isJsonPrimitive()
                        || !entry.getValue().getAsJsonPrimitive().isNumber()) continue;
                cooldowns.put(normalize(entry.getKey()),
                        (int) Math.max(0.0, entry.getValue().getAsDouble()));
            }

        double[] thresholds = DEFAULT_THRESHOLDS();
        JsonArray thresholdArray = array(root, "thresholds");
        if (thresholdArray != null && thresholdArray.size() == MAX_LEVEL)
        {
            boolean ok = true;
            for (int i = 0; i < thresholdArray.size(); i++)
            {
                try
                {
                    thresholds[i] = thresholdArray.get(i).getAsDouble();
                }
                catch (RuntimeException e)
                {
                    ok = false;
                }
            }
            if (ok)
            {
                for (int i = 1; i < thresholds.length; i++)
                    if (!(thresholds[i] > thresholds[i - 1]))
                    {
                        warn("{}: thresholds must strictly increase; using defaults", where);
                        thresholds = DEFAULT_THRESHOLDS();
                        break;
                    }
            }
            else
            {
                warn("{}: non-numeric threshold; using defaults", where);
                thresholds = DEFAULT_THRESHOLDS();
            }
        }
        else if (thresholdArray != null)
        {
            warn("{}: 'thresholds' must have {} entries; using defaults", where, MAX_LEVEL);
        }

        JsonObject decay = object(root, "decay");
        double decayAmount = Math.max(0.0, number(decay, "amount", DEFAULT_DECAY_AMOUNT));
        int decaySeconds = (int) Math.max(1.0, number(decay, "interval_seconds",
                DEFAULT_DECAY_INTERVAL_SECONDS));

        JsonObject disinfect = object(root, "disinfect");
        int disinfectWindowSeconds = (int) Math.max(1.0, number(disinfect, "window_seconds",
                DEFAULT_DISINFECT_WINDOW_SECONDS));
        double disinfectMultiplier = Math.max(0.0, Math.min(1.0,
                number(disinfect, "chance_multiplier", 0.0)));
        double disinfectDoseG = Math.max(0.0, number(disinfect, "dose_g", 5.0));

        Set<String> disinfectSubstances = new LinkedHashSet<>();
        JsonArray substanceArray = array(disinfect, "substances");
        if (substanceArray != null)
            for (JsonElement element : substanceArray)
                if (element.isJsonPrimitive())
                    disinfectSubstances.add(normalize(element.getAsString()));
        if (disinfectSubstances.isEmpty())
        {
            disinfectSubstances.add("hydrogen_peroxide");
            disinfectSubstances.add("iodine");
            disinfectSubstances.add("sodium_hypochlorite");
        }

        Set<String> disinfectFlags = new LinkedHashSet<>();
        JsonArray flagArray = array(disinfect, "flags");
        if (flagArray != null)
            for (JsonElement element : flagArray)
                if (element.isJsonPrimitive())
                    disinfectFlags.add(normalize(element.getAsString()));
        if (disinfectFlags.isEmpty()) disinfectFlags.add(DEFAULT_DISINFECT_FLAG);

        JsonObject antibiotic = object(root, "antibiotic");
        int[] courses = new int[]{1, 2, 3};
        JsonArray courseArray = array(antibiotic, "courses_by_level");
        if (courseArray != null && courseArray.size() == MAX_LEVEL)
        {
            for (int i = 0; i < courseArray.size(); i++)
                try
                {
                    courses[i] = Math.max(1, courseArray.get(i).getAsInt());
                }
                catch (RuntimeException e)
                {
                    warn("{}: non-numeric antibiotic course; using [1, 2, 3]", where);
                    courses = new int[]{1, 2, 3};
                    break;
                }
        }
        int immuneSeconds = (int) Math.max(0.0, number(antibiotic, "immune_seconds",
                DEFAULT_IMMUNE_SECONDS));

        int symptomIntervalSeconds = (int) Math.max(1.0, number(root, "symptom_interval_seconds",
                DEFAULT_SYMPTOM_INTERVAL_SECONDS));

        Set<String> ignored = new LinkedHashSet<>(DEFAULT_IGNORED_DAMAGE_TYPES);
        JsonArray ignoredArray = array(root, "ignored_damage_types");
        if (ignoredArray != null)
            for (JsonElement element : ignoredArray)
                if (element.isJsonPrimitive())
                    ignored.add(normalize(element.getAsString()));

        Set<String> chemicalBurnMessages = new LinkedHashSet<>();
        JsonArray burnArray = array(root, "chemical_burn_messages");
        if (burnArray != null)
            for (JsonElement element : burnArray)
                if (element.isJsonPrimitive())
                    chemicalBurnMessages.add(normalize(element.getAsString()));
        if (chemicalBurnMessages.isEmpty())
        {
            chemicalBurnMessages.add("chemical.chemical_burn");
            chemicalBurnMessages.add("chemical:chemical_burn");
        }

        Map<Integer, SymptomLevel> levels = new LinkedHashMap<>();
        JsonArray levelArray = array(root, "levels");
        if (levelArray == null)
            warn("{}: 'levels' must be an array; infection deals no symptom", where);
        else
            for (JsonElement element : levelArray)
            {
                if (!element.isJsonObject())
                {
                    warn("{}: ignoring a non-object infection level", where);
                    continue;
                }
                JsonObject row = element.getAsJsonObject();
                try
                {
                    int level = (int) number(row, "level", 0.0);
                    if (level < 1 || level > MAX_LEVEL)
                        throw new IllegalArgumentException("level must be 1.." + MAX_LEVEL);
                    List<MobEffectRef> effects = new ArrayList<>();
                    JsonArray effectArray = array(row, "effects");
                    if (effectArray != null)
                        for (JsonElement effectElement : effectArray)
                        {
                            if (!effectElement.isJsonObject()) continue;
                            JsonObject effect = effectElement.getAsJsonObject();
                            String id = string(effect, "effect");
                            if (id == null || id.isBlank())
                            {
                                warn("{}: infection level {} has a blank effect id", where, level);
                                continue;
                            }
                            effects.add(new MobEffectRef(id,
                                    (int) number(effect, "amplifier", 0.0)));
                        }
                    levels.put(level, new SymptomLevel(level,
                            Math.max(0.0, number(row, "damage_hp_per_second", 0.0)),
                            effects,
                            Math.max(0.0, Math.min(1.0,
                                    number(row, "blindness_chance_per_symptom", 0.0))),
                            Math.max(0.0, number(row, "blindness_duration_s", 0.0))));
                }
                catch (IllegalArgumentException e)
                {
                    warn("{}: ignoring infection level row: {}", where, e.getMessage());
                }
            }
        if (!levels.keySet().containsAll(List.of(1, 2, 3)))
            warn("{}: infection level rows 1..{} are not all authored", where, MAX_LEVEL);

        return new Snapshot(chances, minGain, maxGain, thresholds, decayAmount, decaySeconds,
                disinfectWindowSeconds, disinfectMultiplier, disinfectDoseG,
                Collections.unmodifiableSet(disinfectSubstances),
                Collections.unmodifiableSet(disinfectFlags), courses.clone(), immuneSeconds,
                symptomIntervalSeconds, Collections.unmodifiableSet(ignored), cooldowns,
                Collections.unmodifiableSet(chemicalBurnMessages),
                Collections.unmodifiableMap(levels));
    }

    private static double[] DEFAULT_THRESHOLDS()
    {
        return new double[]{DEFAULT_THRESHOLD_1, DEFAULT_THRESHOLD_2, DEFAULT_THRESHOLD_3};
    }

    private static String normalize(String value)
    {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static JsonObject object(JsonObject parent, String key)
    {
        if (parent == null) return null;
        JsonElement element = parent.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static JsonArray array(JsonObject parent, String key)
    {
        if (parent == null) return null;
        JsonElement element = parent.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }

    private static double number(JsonObject object, String key, double fallback)
    {
        if (object == null) return fallback;
        JsonElement element = object.get(key);
        if (element == null) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return fallback;
        double value = element.getAsDouble();
        return Double.isFinite(value) ? value : fallback;
    }

    private static String string(JsonObject object, String key)
    {
        if (object == null) return null;
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) return null;
        return element.getAsString();
    }

    private static String readResource(String path)
    {
        try (InputStream stream = InfectionRules.class.getClassLoader().getResourceAsStream(path))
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

    /**
     * Logs through the mod logger when Forge is up; falls back to silence in
     * the pure-JUnit environment so the table stays testable.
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
