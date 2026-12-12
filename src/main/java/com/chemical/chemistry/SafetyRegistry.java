package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;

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

    private static double pressureLimitKpa = 300.0;
    private static boolean overpressure = true;
    private static boolean bumping = true;
    private static boolean toxicGas = true;
    private static boolean corrosion = true;
    private static boolean explosionEnabled = true;
    private static double explosionRadiusCap = DEFAULT_EXPLOSION_RADIUS_CAP;
    private static boolean preserveExplosionDrops = true;
    private static volatile boolean loaded = false;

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
    }
    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */
    public static synchronized void reload()
    {
        pressureLimitKpa = 300.0; overpressure = true; bumping = true; toxicGas = true; corrosion = true;
        explosionEnabled = true; explosionRadiusCap = DEFAULT_EXPLOSION_RADIUS_CAP; preserveExplosionDrops = true;
        loaded = false;
        loadBuiltin();
    }
}
