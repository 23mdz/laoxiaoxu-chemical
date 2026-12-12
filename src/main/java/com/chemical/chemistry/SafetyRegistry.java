package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Safety switches and limits (data/chemical/safety/*.json, overridable from
 * config/chemical/safety.json). All defaults are forgiving, so a data pack can
 * disable the physics without touching Java.
 */
public final class SafetyRegistry
{
    /** Smallest blast radius cap a data pack may configure (blocks). */
    public static final double MIN_EXPLOSION_RADIUS_CAP = 1.0;
    /** Largest blast radius cap, so no accident can flatten a base (blocks). */
    public static final double MAX_EXPLOSION_RADIUS_CAP = 8.0;
    /** Default cap: an accident stays local instead of destroying the base. */
    public static final double DEFAULT_EXPLOSION_RADIUS_CAP = 3.0;

    /** Hazard dimensions understood by {@link HazardRegistry}. */
    public static final List<String> HAZARD_DIMENSIONS =
            List.of("corrosive", "flammable", "toxic", "reactive");
    /** Default per-dimension hazard cap: the full 0..5 GHS range. */
    public static final int DEFAULT_HAZARD_MAX_LEVEL = 5;
    /** Smallest per-dimension cap (0 keeps the data but disables the level). */
    public static final int MIN_HAZARD_MAX_LEVEL = 0;

    private static double pressureLimitKpa = 300.0;
    private static boolean overpressure = true;
    private static boolean bumping = true;
    private static boolean toxicGas = true;
    private static boolean corrosion = true;
    private static boolean explosionEnabled = true;
    private static double explosionRadiusCap = DEFAULT_EXPLOSION_RADIUS_CAP;
    private static boolean preserveExplosionDrops = true;
    /** Per-dimension switches; replaced wholesale on every policy change. */
    private static volatile Map<String, Boolean> hazardDimensionEnabled = Map.of();
    /** Per-dimension level caps (0..{@value #DEFAULT_HAZARD_MAX_LEVEL}). */
    private static volatile Map<String, Integer> hazardDimensionMaxLevel = Map.of();
    private static volatile boolean loaded = false;

    static
    {
        resetHazardPolicy();
    }

    private SafetyRegistry()
    {
    }

    public static double pressureLimitKpa()
    {
        return pressureLimitKpa;
    }

    public static boolean enableOverpressure()
    {
        return overpressure;
    }

    public static boolean enableBumping()
    {
        return bumping;
    }

    public static boolean enableToxicGas()
    {
        return toxicGas;
    }

    public static boolean enableCorrosion()
    {
        return corrosion;
    }

    public static boolean explosionEnabled()
    {
        return explosionEnabled;
    }

    public static double explosionRadiusCap()
    {
        return explosionRadiusCap;
    }

    /** Whether accident explosions should leave the broken blocks behind as drops. */
    public static boolean preserveExplosionDrops()
    {
        return preserveExplosionDrops;
    }

    /** Clamps a configured cap into {@value #MIN_EXPLOSION_RADIUS_CAP}..{@value #MAX_EXPLOSION_RADIUS_CAP}. */
    public static double clampExplosionRadiusCap(double value)
    {
        if (!Double.isFinite(value)) return DEFAULT_EXPLOSION_RADIUS_CAP;
        return Math.max(MIN_EXPLOSION_RADIUS_CAP, Math.min(MAX_EXPLOSION_RADIUS_CAP, value));
    }

    /** Whether a hazard dimension is active; unknown dimension keys default to on. */
    public static boolean hazardEnabled(String dimension)
    {
        if (dimension == null) return false;
        return hazardDimensionEnabled.getOrDefault(normalizeDimension(dimension), true);
    }

    /** Server cap for a hazard dimension, 0..{@value #DEFAULT_HAZARD_MAX_LEVEL}; default 5. */
    public static int hazardMaxLevel(String dimension)
    {
        if (dimension == null) return DEFAULT_HAZARD_MAX_LEVEL;
        return hazardDimensionMaxLevel.getOrDefault(normalizeDimension(dimension), DEFAULT_HAZARD_MAX_LEVEL);
    }

    /**
     * Applies the per-dimension policy to a raw hazard level: a disabled
     * dimension reports 0 and an enabled one is clamped to the server cap.
     */
    public static int clampHazardLevel(String dimension, int level)
    {
        if (!hazardEnabled(dimension)) return 0;
        return Math.max(0, Math.min(level, hazardMaxLevel(dimension)));
    }

    /**
     * Sets one hazard dimension's switch and cap (safety JSON or a server
     * command). The cap is clamped into 0..5; a blank key is ignored.
     */
    public static void setHazardPolicy(String dimension, boolean enabled, int maxLevel)
    {
        if (dimension == null || dimension.isBlank()) return;
        String key = normalizeDimension(dimension);
        Map<String, Boolean> switches = new HashMap<>(hazardDimensionEnabled);
        switches.put(key, enabled);
        hazardDimensionEnabled = Map.copyOf(switches);
        Map<String, Integer> caps = new HashMap<>(hazardDimensionMaxLevel);
        caps.put(key, clampHazardMaxLevel(maxLevel));
        hazardDimensionMaxLevel = Map.copyOf(caps);
    }

    private static int clampHazardMaxLevel(int value)
    {
        return Math.max(MIN_HAZARD_MAX_LEVEL, Math.min(DEFAULT_HAZARD_MAX_LEVEL, value));
    }

    private static String normalizeDimension(String dimension)
    {
        return dimension.trim().toLowerCase(Locale.ROOT);
    }

    private static synchronized void resetHazardPolicy()
    {
        Map<String, Boolean> switches = new HashMap<>();
        Map<String, Integer> caps = new HashMap<>();
        for (String dimension : HAZARD_DIMENSIONS)
        {
            switches.put(dimension, true);
            caps.put(dimension, DEFAULT_HAZARD_MAX_LEVEL);
        }
        hazardDimensionEnabled = Map.copyOf(switches);
        hazardDimensionMaxLevel = Map.copyOf(caps);
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        loadFile(ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                .findResource("data", "chemical", "safety"));
        loadFile(FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("safety.json"));
    }

    private static void loadFile(Path path)
    {
        if (path == null) return;
        if (Files.isRegularFile(path))
        {
            try
            {
                apply(JsonParser.parseString(Files.readString(path)).getAsJsonObject());
                ChemicalMod.LOGGER.info("Loaded safety settings from {}", path);
            }
            catch (Exception e)
            {
                ChemicalMod.LOGGER.error("Bad safety file {}", path, e);
            }
            return;
        }
        if (!Files.isDirectory(path)) return;
        try (var files = Files.walk(path))
        {
            files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                    .sorted().forEach(SafetyRegistry::loadFile);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load safety data", e);
        }
    }

    private static void apply(JsonObject o)
    {
        if (o.has("pressure_limit_kpa")) pressureLimitKpa = o.get("pressure_limit_kpa").getAsDouble();
        if (o.has("enable_overpressure")) overpressure = o.get("enable_overpressure").getAsBoolean();
        if (o.has("enable_bumping")) bumping = o.get("enable_bumping").getAsBoolean();
        if (o.has("enable_toxic_gas")) toxicGas = o.get("enable_toxic_gas").getAsBoolean();
        if (o.has("enable_corrosion")) corrosion = o.get("enable_corrosion").getAsBoolean();
        if (o.has("explosion_enabled")) explosionEnabled = o.get("explosion_enabled").getAsBoolean();
        if (o.has("explosion_radius_cap"))
            explosionRadiusCap = clampExplosionRadiusCap(o.get("explosion_radius_cap").getAsDouble());
        if (o.has("preserve_explosion_drops"))
            preserveExplosionDrops = o.get("preserve_explosion_drops").getAsBoolean();
        if (o.has("hazards") && o.get("hazards").isJsonObject())
        {
            for (Map.Entry<String, JsonElement> entry : o.getAsJsonObject("hazards").entrySet())
            {
                if (!entry.getValue().isJsonObject()) continue;
                JsonObject dimension = entry.getValue().getAsJsonObject();
                boolean enabled = !dimension.has("enabled") || dimension.get("enabled").getAsBoolean();
                int cap = dimension.has("max_level")
                        ? dimension.get("max_level").getAsInt() : DEFAULT_HAZARD_MAX_LEVEL;
                setHazardPolicy(entry.getKey(), enabled, cap);
            }
        }
    }
    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */
    public static synchronized void reload()
    {
        pressureLimitKpa = 300.0; overpressure = true; bumping = true; toxicGas = true; corrosion = true;
        explosionEnabled = true; explosionRadiusCap = DEFAULT_EXPLOSION_RADIUS_CAP; preserveExplosionDrops = true;
        resetHazardPolicy();
        loaded = false;
        loadBuiltin();
    }
}
