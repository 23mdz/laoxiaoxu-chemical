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
    private static double pressureLimitKpa = 300.0;
    private static boolean overpressure = true;
    private static boolean bumping = true;
    private static boolean toxicGas = true;
    private static boolean corrosion = true;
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
    }
    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */
    public static synchronized void reload()
    {
        pressureLimitKpa = 300.0; overpressure = true; bumping = true; toxicGas = true; corrosion = true;
        loaded = false;
        loadBuiltin();
    }
}
