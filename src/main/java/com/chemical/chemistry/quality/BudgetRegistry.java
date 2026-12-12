package com.chemical.chemistry.quality;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Unified per-tick millisecond budget table of the six fault-tolerant tick
 * systems (design-platform-quality §4 C): puddle, explosion, reaction, hazard,
 * generator and network.
 *
 * <p>It solves the "every new tick system invents its own limit" problem: the
 * whole server shares {@code total_max_ms_per_tick} (2.0 ms) and each system
 * declares {@code max_ms_per_tick}, {@code degrade_after_ticks} and
 * {@code degrade_factor}. The table lives at {@value #RESOURCE} and is loaded
 * through the class loader, so a data pack can override it without a rebuild.</p>
 *
 * <p>Invariants: every one of {@link #SYSTEM_IDS} has exactly one row; a
 * missing file, missing row, missing field or corrupt document falls back to the
 * built-in defaults instead of throwing; a failed {@link #reload()} keeps the
 * previous good table. The defaults reproduce the pre-budget behaviour: no
 * system is degraded until it stays over budget for its configured number of
 * consecutive samples, so shipping this table alone changes nothing.</p>
 *
 * <p>Pure Java (Gson + classpath resource, no Minecraft import), so the headless
 * JUnit suite loads the shipped document and in-memory overrides.</p>
 */
public final class BudgetRegistry
{
    /** Classpath location of the shipped budget table. */
    public static final String RESOURCE = "data/chemical/quality/budgets.json";

    public static final String PUDDLE = "puddle";
    public static final String EXPLOSION = "explosion";
    public static final String REACTION = "reaction";
    public static final String HAZARD = "hazard";
    public static final String GENERATOR = "generator";
    public static final String NETWORK = "network";

    /** Data order; also the order {@code /chemical budgets} prints. */
    public static final List<String> SYSTEM_IDS =
            List.of(PUDDLE, EXPLOSION, REACTION, HAZARD, GENERATOR, NETWORK);

    /** Whole-server shared budget, ms per tick (the §4 acceptance value). */
    public static final double DEFAULT_TOTAL_MAX_MS_PER_TICK = 2.0;
    /** Consecutive over-budget samples before a system is degraded. */
    public static final int DEFAULT_DEGRADE_AFTER_TICKS = 20;
    /** Fraction of optional work a degraded system may keep (0 = none). */
    public static final double DEFAULT_DEGRADE_FACTOR = 0.5;

    /** Sanity clamps so a typo cannot make the budget meaningless. */
    private static final double MAX_MS_PER_TICK = 1000.0;
    private static final double MAX_TOTAL_MS_PER_TICK = 1000.0;
    private static final int MAX_DEGRADE_AFTER_TICKS = 100000;

    /**
     * One system row. {@code maxMsPerTick == 0} disables the over-budget check
     * for that system: the governor only measures, it never degrades.
     */
    public record Budget(String system, double maxMsPerTick, int degradeAfterTicks,
                         double degradeFactor)
    {
        public Budget
        {
            system = normalize(system);
            if (system == null) system = "";
            maxMsPerTick = clamp(maxMsPerTick, 0.0, MAX_MS_PER_TICK, defaultMaxMs(system));
            degradeAfterTicks = degradeAfterTicks <= 0
                    ? DEFAULT_DEGRADE_AFTER_TICKS
                    : Math.min(degradeAfterTicks, MAX_DEGRADE_AFTER_TICKS);
            degradeFactor = clamp(degradeFactor, 0.0, 1.0, DEFAULT_DEGRADE_FACTOR);
        }

        /** False when {@code max_ms_per_tick} is 0: measure only, never degrade. */
        public boolean checkEnabled()
        {
            return maxMsPerTick > 0.0;
        }
    }

    private record Snapshot(Map<String, Budget> systems, double totalMaxMsPerTick,
                            String source)
    {
    }

    private static final String DEFAULT_SOURCE = "built-in defaults";
    private static volatile Snapshot snapshot = defaults();
    private static volatile boolean loaded = false;
    /** Bumped on every accepted table so the governor can reset its state. */
    private static volatile int generation = 0;

    private BudgetRegistry()
    {
    }

    // --------------------------------------------------------------- loading ----

    /** Loads the shipped table once; missing / corrupt data keeps the defaults. */
    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        String json = readResource();
        if (json == null)
        {
            warn("Tick budget data {} is missing; using the built-in defaults", RESOURCE);
            return;
        }
        applyJson(json, RESOURCE);
    }

    /**
     * Re-reads {@value #RESOURCE}. A corrupt or missing document keeps the
     * previous good table (the §4 "fall back to the last good state" rule).
     */
    public static synchronized void reload()
    {
        loaded = false;
        loadBuiltin();
    }

    /**
     * Replaces the in-memory table from a JSON document (data packs / tests).
     * Missing per-system fields fall back to that system's built-in default;
     * unknown system ids are ignored with a warning.
     *
     * @return true when the document was accepted, false when it was corrupt and
     *         the previous table is kept unchanged
     */
    public static synchronized boolean applyJson(String json, String where)
    {
        if (json == null)
        {
            warn("Tick budget data {} is missing", where);
            return false;
        }
        try
        {
            Snapshot parsed = parse(json, where);
            snapshot = parsed;
            loaded = true;
            generation++;
            return true;
        }
        catch (RuntimeException e)
        {
            error("Bad tick budget data " + where + "; keeping the previous table", e);
            return false;
        }
    }

    // ------------------------------------------------------------- lookups ----

    private static Snapshot table()
    {
        if (!loaded) loadBuiltin();
        return snapshot;
    }

    /** Every system row in data order (always all six, defaults filled in). */
    public static List<Budget> systems()
    {
        Snapshot current = table();
        List<Budget> rows = new ArrayList<>(SYSTEM_IDS.size());
        for (String id : SYSTEM_IDS)
        {
            Budget row = current.systems().get(id);
            if (row != null) rows.add(row);
        }
        return Collections.unmodifiableList(rows);
    }

    /** One system row; unknown ids are empty instead of an exception. */
    public static Optional<Budget> budget(String system)
    {
        String id = normalize(system);
        if (id == null) return Optional.empty();
        return Optional.ofNullable(table().systems().get(id));
    }

    /** True when {@code system} is one of the six table ids. */
    public static boolean known(String system)
    {
        return budget(system).isPresent();
    }

    /** The shared whole-server budget, ms per tick. */
    public static double totalMaxMsPerTick()
    {
        return table().totalMaxMsPerTick();
    }

    /** Where the current table came from (shipped resource, in-memory or defaults). */
    public static String source()
    {
        return table().source();
    }

    /** Bumped on every accepted table; the governor resets when it changes. */
    public static int generation()
    {
        return generation;
    }

    /** Built-in default budget for one system (0 for unknown ids). */
    public static double defaultMaxMs(String system)
    {
        String id = normalize(system);
        if (id == null) return 0.0;
        return switch (id)
        {
            case PUDDLE -> 0.20;
            case EXPLOSION -> 0.15;
            case REACTION -> 0.50;
            case HAZARD -> 0.20;
            case GENERATOR -> 0.30;
            case NETWORK -> 0.40;
            default -> 0.0;
        };
    }

    // ------------------------------------------------------------- parsing ----

    private static Snapshot defaults()
    {
        Map<String, Budget> rows = new LinkedHashMap<>();
        for (String id : SYSTEM_IDS)
            rows.put(id, new Budget(id, defaultMaxMs(id),
                    DEFAULT_DEGRADE_AFTER_TICKS, DEFAULT_DEGRADE_FACTOR));
        return new Snapshot(Collections.unmodifiableMap(rows),
                DEFAULT_TOTAL_MAX_MS_PER_TICK, DEFAULT_SOURCE);
    }

    private static Snapshot parse(String json, String where)
    {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject())
            throw new IllegalArgumentException(where + ": root must be a JSON object");
        JsonObject object = root.getAsJsonObject();
        JsonElement systemsElement = object.get("systems");
        if (systemsElement == null || !systemsElement.isJsonObject())
            throw new IllegalArgumentException(where + ": missing 'systems' object");

        Map<String, Budget> rows = new LinkedHashMap<>();
        for (String id : SYSTEM_IDS)
        {
            Budget fallback = new Budget(id, defaultMaxMs(id),
                    DEFAULT_DEGRADE_AFTER_TICKS, DEFAULT_DEGRADE_FACTOR);
            rows.put(id, fallback);
        }
        for (Map.Entry<String, JsonElement> entry : systemsElement.getAsJsonObject().entrySet())
        {
            String id = normalize(entry.getKey());
            if (id == null || !rows.containsKey(id))
            {
                warn("Tick budget data {}: unknown system '{}' ignored", where, entry.getKey());
                continue;
            }
            if (!entry.getValue().isJsonObject())
            {
                warn("Tick budget data {}: system '{}' must be an object", where, id);
                continue;
            }
            JsonObject row = entry.getValue().getAsJsonObject();
            Budget fallback = rows.get(id);
            rows.put(id, new Budget(id,
                    number(row, "max_ms_per_tick", fallback.maxMsPerTick()),
                    integer(row, "degrade_after_ticks", fallback.degradeAfterTicks()),
                    number(row, "degrade_factor", fallback.degradeFactor())));
        }
        double total = number(object, "total_max_ms_per_tick", DEFAULT_TOTAL_MAX_MS_PER_TICK);
        if (!Double.isFinite(total) || total < 0.0) total = DEFAULT_TOTAL_MAX_MS_PER_TICK;
        total = Math.min(total, MAX_TOTAL_MS_PER_TICK);
        return new Snapshot(Collections.unmodifiableMap(rows), total, where);
    }

    // ------------------------------------------------------------ helpers ----

    private static String readResource()
    {
        try (InputStream stream = BudgetRegistry.class.getClassLoader()
                .getResourceAsStream(RESOURCE))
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

    private static String normalize(String system)
    {
        if (system == null) return null;
        String trimmed = system.trim().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith("chemical:")) trimmed = trimmed.substring("chemical:".length());
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static double number(JsonObject object, String key, double fallback)
    {
        JsonElement value = object.get(key);
        if (value == null) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return fallback;
        double parsed = value.getAsDouble();
        return Double.isFinite(parsed) ? parsed : fallback;
    }

    private static int integer(JsonObject object, String key, int fallback)
    {
        JsonElement value = object.get(key);
        if (value == null) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return fallback;
        // a fractional value is truncated; the clamp in Budget rejects <= 0
        return (int) value.getAsDouble();
    }

    private static double clamp(double value, double min, double max, double fallbackOnNonFinite)
    {
        if (!Double.isFinite(value)) return fallbackOnNonFinite;
        if (value < min) return min;
        return Math.min(value, max);
    }

    /**
     * Logs through the mod logger when Forge is up; falls back to silence in the
     * pure-JUnit environment so the registry stays testable.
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
