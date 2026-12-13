package com.chemical.block.compactor;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * V7.5 data-driven rules of the solid compactor.
 *
 * <p>The shipped table lives at {@code data/chemical/compactor/rules.json} and
 * is loaded from the classpath (the same file is on the test runtime classpath,
 * so the pure JUnit suite and the headless server self-test read the real data).
 * The table has three layers:</p>
 * <ul>
 *   <li>{@code press}: machine limits - press pressure, die volume (capacity)
 *       and the volume ratio after compaction;</li>
 *   <li>{@code default}: limits used by every solid that has no explicit entry,
 *       so any solid powder in a container can be pressed;</li>
 *   <li>{@code substances}: per-substance overrides ("allowed", minimum mass,
 *       maximum block mass, required pressure, fuel ticks and an
 *       explosive-precursor marker).</li>
 * </ul>
 *
 * <p>The model conserves mass: one press turns the whole powder charge into one
 * compressed block whose mass equals the input mass. The loose powder volume is
 * {@code mass / density}; it must fit the die capacity. The compacted block
 * volume is that loose volume times the compaction ratio, so density decides
 * how much mass one block can hold at the die capacity.</p>
 *
 * <p>Pure Java (Gson only): the rules can be evaluated without a Minecraft or
 * Forge bootstrap. Every failure carries a stable {@link Reason} so the block
 * can show a diagnostic message instead of silently doing nothing.</p>
 */
public final class CompactorRules
{
    /** Resource path of the shipped rules table. */
    public static final String RESOURCE = "data/chemical/compactor/rules.json";
    /** Current data schema version. */
    public static final int SCHEMA = 1;

    /** Fallback press pressure when the data file is missing (kPa). */
    public static final double DEFAULT_PRESSURE_KPA = 6000.0;
    /** Fallback die capacity when the data file is missing (mL). */
    public static final double DEFAULT_DIE_VOLUME_ML = 400.0;
    /** Fallback loose-volume -> block-volume ratio. */
    public static final double DEFAULT_COMPACTION_RATIO = 0.65;
    /** Fallback minimum charge (g). */
    public static final double DEFAULT_MIN_MASS_G = 5.0;
    /** Fallback maximum block mass (g). */
    public static final double DEFAULT_MAX_BLOCK_MASS_G = 600.0;
    /** Fallback pressure one substance needs before it can be pressed (kPa). */
    public static final double DEFAULT_REQUIRED_PRESSURE_KPA = 4000.0;

    private static final double MIN_RATIO = 0.05;
    private static final double MAX_RATIO = 1.0;

    /**
     * Why a press attempt was accepted or rejected. The translation key is
     * {@code chemical.compactor.msg.<lowercase>} and is also used by the block's
     * on-screen diagnostic.
     */
    public enum Reason
    {
        OK,
        NO_CONTAINER,
        EMPTY,
        NO_SOLID,
        MIXED_SOLIDS,
        UNKNOWN_SUBSTANCE,
        SUBSTANCE_NOT_ALLOWED,
        BELOW_MIN_MASS,
        ABOVE_MAX_BLOCK_MASS,
        DIE_OVER_CAPACITY,
        PRESSURE_LIMIT;

        public boolean isFailure()
        {
            return this != OK;
        }

        public String messageKey()
        {
            return "chemical.compactor.msg." + name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * One substance rule. {@code maxBlockMassG} is the absolute block limit; the
     * die capacity can lower it further through the substance density.
     */
    public record Rule(String substanceId, boolean allowed, double minMassG,
                       double maxBlockMassG, double requiredPressureKpa,
                       double fuelTicksPerGram, boolean explosivePrecursor)
    {
        /** True when a compressed block of this substance is a usable fuel. */
        public boolean isFuel()
        {
            return fuelTicksPerGram > 0.0;
        }
    }

    /** Machine limits read from the {@code press} object. */
    public record Press(double pressureKpa, double dieVolumeMl, double compactionRatio)
    {
    }

    /**
     * One accepted press: the mass is the input mass (mass conservation), the
     * block volume is the loose volume times the compaction ratio.
     */
    public record Batch(String substanceId, double massG, double density,
                        double looseVolumeMl, double blockVolumeMl,
                        double requiredPressureKpa, double appliedPressureKpa,
                        double fuelTicks, boolean explosivePrecursor)
    {
    }

    /** Outcome of {@link #evaluate}: an OK batch, or a failure with its limit. */
    public record Verdict(Reason reason, Batch batch, String substanceId,
                          double massG, double limit)
    {
        public boolean ok()
        {
            return reason == Reason.OK && batch != null;
        }

        public static Verdict accepted(Batch batch)
        {
            return new Verdict(Reason.OK, batch, batch.substanceId(), batch.massG(), 0.0);
        }

        public static Verdict rejected(Reason reason, String substanceId, double massG, double limit)
        {
            return new Verdict(reason, null, substanceId == null ? "" : substanceId, massG, limit);
        }
    }

    private record Snapshot(Press press, Rule defaults, Map<String, Rule> rules)
    {
        Rule ruleOf(String substanceId)
        {
            Rule rule = rules.get(normalize(substanceId));
            return rule == null ? defaults : rule;
        }
    }

    private static volatile Snapshot snapshot;
    private static volatile boolean loaded;

    private CompactorRules()
    {
    }

    // ------------------------------------------------------------------ loading ----

    /** Loads the shipped table once; a missing/broken file falls back to defaults. */
    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        String json = readResource();
        if (json == null)
        {
            warn("Compactor rules {} are missing; using the built-in defaults", RESOURCE);
            snapshot = fallback();
            return;
        }
        try
        {
            snapshot = parse(json, RESOURCE);
        }
        catch (RuntimeException e)
        {
            error("Bad compactor rules " + RESOURCE + "; using the built-in defaults", e);
            snapshot = fallback();
        }
    }

    /** Clears the table and reloads the shipped file (data reload / tests). */
    public static synchronized void reload()
    {
        loaded = false;
        loadBuiltin();
    }

    /** Replaces the table from a JSON document (tests / data packs). */
    static synchronized void applyJson(String json)
    {
        snapshot = parse(json, "compactor rules");
        loaded = true;
    }

    private static Snapshot table()
    {
        if (!loaded) loadBuiltin();
        return snapshot;
    }

    private static Snapshot fallback()
    {
        Rule defaults = new Rule("", true, DEFAULT_MIN_MASS_G, DEFAULT_MAX_BLOCK_MASS_G,
                DEFAULT_REQUIRED_PRESSURE_KPA, 0.0, false);
        return new Snapshot(new Press(DEFAULT_PRESSURE_KPA, DEFAULT_DIE_VOLUME_ML,
                DEFAULT_COMPACTION_RATIO), defaults, Map.of());
    }

    // ------------------------------------------------------------------- lookups ----

    public static Press press()
    {
        return table().press();
    }

    /** The rule for a substance (falls back to the shipped default rule). */
    public static Rule ruleFor(String substanceId)
    {
        return table().ruleOf(substanceId);
    }

    /** True when the data file has an explicit entry for this substance. */
    public static boolean hasExplicitRule(String substanceId)
    {
        return table().rules().containsKey(normalize(substanceId));
    }

    public static int ruleCount()
    {
        return table().rules().size();
    }

    /** Normalized ids of every explicit rule entry (defaults excluded). */
    public static Set<String> explicitSubstanceIds()
    {
        return Collections.unmodifiableSet(table().rules().keySet());
    }

    public static double pressureKpa()
    {
        return press().pressureKpa();
    }

    public static double dieVolumeMl()
    {
        return press().dieVolumeMl();
    }

    /**
     * Largest mass one block can take: the rule's own block limit, lowered when
     * the loose powder would not fit the die ({@code density x die volume}).
     * Returns 0 for a non-physical density.
     */
    public static double maxBlockMassG(String substanceId, double densityGPerMl)
    {
        if (!(densityGPerMl > 0.0) || !Double.isFinite(densityGPerMl)) return 0.0;
        Rule rule = ruleFor(substanceId);
        return Math.min(rule.maxBlockMassG(), densityGPerMl * press().dieVolumeMl());
    }

    /** Ticks a compressed block of {@code massG} burns for (0 = not a fuel). */
    public static double fuelTicks(String substanceId, double massG)
    {
        if (!(massG > 0.0) || !Double.isFinite(massG)) return 0.0;
        return ruleFor(substanceId).fuelTicksPerGram() * massG;
    }

    public static boolean isExplosivePrecursor(String substanceId)
    {
        return ruleFor(substanceId).explosivePrecursor();
    }

    // ------------------------------------------------------------------ evaluate ----

    /**
     * Evaluates one press. The mass is the whole solid charge; the caller is
     * responsible for actually extracting it from the container only when the
     * verdict is {@link Reason#OK}.
     */
    public static Verdict evaluate(String substanceId, double densityGPerMl, double massG)
    {
        Press press = press();
        String id = normalize(substanceId);
        if (id.isEmpty() || !(densityGPerMl > 0.0) || !Double.isFinite(densityGPerMl))
            return Verdict.rejected(Reason.UNKNOWN_SUBSTANCE, id, massG, 0.0);
        if (!(massG > 0.0) || !Double.isFinite(massG))
            return Verdict.rejected(Reason.EMPTY, id, massG, 0.0);

        Rule rule = ruleFor(id);
        if (!rule.allowed())
            return Verdict.rejected(Reason.SUBSTANCE_NOT_ALLOWED, id, massG, rule.maxBlockMassG());
        if (massG < rule.minMassG())
            return Verdict.rejected(Reason.BELOW_MIN_MASS, id, massG, rule.minMassG());
        if (massG > rule.maxBlockMassG())
            return Verdict.rejected(Reason.ABOVE_MAX_BLOCK_MASS, id, massG, rule.maxBlockMassG());

        double looseVolume = massG / densityGPerMl;
        if (looseVolume > press.dieVolumeMl())
            return Verdict.rejected(Reason.DIE_OVER_CAPACITY, id, massG, press.dieVolumeMl());
        if (rule.requiredPressureKpa() > press.pressureKpa())
            return Verdict.rejected(Reason.PRESSURE_LIMIT, id, massG, press.pressureKpa());

        Batch batch = new Batch(id, massG, densityGPerMl, looseVolume,
                looseVolume * press.compactionRatio(), rule.requiredPressureKpa(),
                press.pressureKpa(), rule.fuelTicksPerGram() * massG,
                rule.explosivePrecursor());
        return Verdict.accepted(batch);
    }

    // ------------------------------------------------------------------- parsing ----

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
        if (rootElement == null || !rootElement.isJsonObject())
            throw new IllegalArgumentException(where + ": root must be an object");
        JsonObject root = rootElement.getAsJsonObject();

        int schema = (int) number(root, "schema", SCHEMA);
        if (schema != SCHEMA)
            warn("{}: schema {} is not the supported schema {}; fields are read leniently",
                    where, schema, SCHEMA);

        JsonObject pressObject = object(root, "press");
        double pressure = number(pressObject, "pressure_kpa", DEFAULT_PRESSURE_KPA);
        if (!(pressure > 0.0) || !Double.isFinite(pressure))
        {
            warn("{}: press.pressure_kpa must be positive; using {}", where, DEFAULT_PRESSURE_KPA);
            pressure = DEFAULT_PRESSURE_KPA;
        }
        double die = number(pressObject, "die_volume_ml", DEFAULT_DIE_VOLUME_ML);
        if (!(die > 0.0) || !Double.isFinite(die))
        {
            warn("{}: press.die_volume_ml must be positive; using {}", where, DEFAULT_DIE_VOLUME_ML);
            die = DEFAULT_DIE_VOLUME_ML;
        }
        double ratio = number(pressObject, "compaction_ratio", DEFAULT_COMPACTION_RATIO);
        if (!(ratio >= MIN_RATIO && ratio <= MAX_RATIO))
        {
            warn("{}: press.compaction_ratio must be within {}..{}; clamping {}",
                    where, MIN_RATIO, MAX_RATIO, ratio);
            ratio = Math.max(MIN_RATIO, Math.min(MAX_RATIO, ratio));
        }
        Press press = new Press(pressure, die, ratio);

        Rule defaults = parseRule(object(root, "default"), "", null, where + ".default");
        Map<String, Rule> rules = new LinkedHashMap<>();
        JsonElement substancesElement = root.get("substances");
        if (substancesElement != null && !substancesElement.isJsonArray())
            warn("{}: 'substances' must be an array", where);
        JsonArray substances = substancesElement != null && substancesElement.isJsonArray()
                ? substancesElement.getAsJsonArray() : new JsonArray();
        for (JsonElement element : substances)
        {
            if (element == null || !element.isJsonObject())
            {
                warn("{}: ignoring a non-object substance entry", where);
                continue;
            }
            JsonObject entry = element.getAsJsonObject();
            String id = normalize(string(entry, "id"));
            if (id.isEmpty())
            {
                warn("{}: ignoring a substance entry without an id", where);
                continue;
            }
            if (rules.containsKey(id))
                warn("{}: duplicate compactor rule for '{}' (last wins)", where, id);
            rules.put(id, parseRule(entry, id, defaults, where + ".substances." + id));
        }
        if (rules.isEmpty())
            warn("{}: no substance rules; every solid uses the default rule", where);
        return new Snapshot(press, defaults, Collections.unmodifiableMap(rules));
    }

    private static Rule parseRule(JsonObject object, String id, Rule base, String where)
    {
        boolean fallbackAllowed = base == null || base.allowed();
        double fallbackMin = base == null ? DEFAULT_MIN_MASS_G : base.minMassG();
        double fallbackMax = base == null ? DEFAULT_MAX_BLOCK_MASS_G : base.maxBlockMassG();
        double fallbackPressure = base == null ? DEFAULT_REQUIRED_PRESSURE_KPA
                : base.requiredPressureKpa();
        double fallbackFuel = base == null ? 0.0 : base.fuelTicksPerGram();
        boolean fallbackPrecursor = base != null && base.explosivePrecursor();

        boolean allowed = bool(object, "allowed", fallbackAllowed);
        double minMass = number(object, "min_mass_g", fallbackMin);
        if (!(minMass >= 0.0) || !Double.isFinite(minMass))
        {
            warn("{}: min_mass_g must be >= 0; using {}", where, fallbackMin);
            minMass = fallbackMin;
        }
        double maxMass = number(object, "max_block_mass_g", fallbackMax);
        if (!(maxMass > 0.0) || !Double.isFinite(maxMass) || maxMass < minMass)
        {
            warn("{}: max_block_mass_g must be positive and >= min_mass_g; using {}",
                    where, fallbackMax);
            maxMass = fallbackMax;
        }
        double pressure = number(object, "required_pressure_kpa", fallbackPressure);
        if (!(pressure >= 0.0) || !Double.isFinite(pressure))
        {
            warn("{}: required_pressure_kpa must be >= 0; using {}", where, fallbackPressure);
            pressure = fallbackPressure;
        }
        double fuel = number(object, "fuel_ticks_per_g", fallbackFuel);
        if (!(fuel >= 0.0) || !Double.isFinite(fuel))
        {
            warn("{}: fuel_ticks_per_g must be >= 0; using {}", where, fallbackFuel);
            fuel = fallbackFuel;
        }
        boolean precursor = bool(object, "explosive_precursor", fallbackPrecursor);
        return new Rule(id, allowed, minMass, maxMass, pressure, fuel, precursor);
    }

    private static JsonObject object(JsonObject parent, String key)
    {
        if (parent == null) return null;
        JsonElement element = parent.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String string(JsonObject object, String key)
    {
        if (object == null) return null;
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    private static boolean bool(JsonObject object, String key, boolean fallback)
    {
        if (object == null) return fallback;
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
            return fallback;
        return value.getAsBoolean();
    }

    private static double number(JsonObject object, String key, double fallback)
    {
        if (object == null) return fallback;
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            return fallback;
        double parsed = value.getAsDouble();
        return Double.isFinite(parsed) ? parsed : fallback;
    }

    private static String normalize(String substanceId)
    {
        return substanceId == null ? "" : substanceId.trim().toLowerCase(Locale.ROOT);
    }

    private static String readResource()
    {
        try (InputStream stream = CompactorRules.class.getClassLoader().getResourceAsStream(RESOURCE))
        {
            if (stream == null) return null;
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            warn("Failed to read {} from the classpath: {}", RESOURCE, e.toString());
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
