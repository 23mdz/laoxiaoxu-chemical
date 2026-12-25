package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import com.chemical.container.IChemicalContainer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Passivation rules: a concentrated oxidising acid forms a protective oxide
 * film on some metals, after which the metal stops reacting (aluminium and
 * iron in cold concentrated nitric or sulfuric acid). While a rule applies,
 * reactions that consume the acid are skipped.
 *
 * <p>JSON (data/chemical/passivation.json):
 * {@code [{"metal":"aluminium","acid":"nitric_acid","min_purity":0.6,"max_temperature":25}]}</p>
 */
public final class PassivationRegistry
{
    public record Rule(String metal, String acid, double minPurity, double maxTemperature)
    {
    }

    private static final List<Rule> RULES = new ArrayList<>();
    private static volatile boolean loaded = false;

    private PassivationRegistry()
    {
    }

    public static void register(Rule rule)
    {
        RULES.add(rule);
    }

    public static List<Rule> all()
    {
        List<Rule> active = new ArrayList<>(RULES.size());
        for (Rule rule : RULES)
            if (!SubstanceManager.isHiddenByActiveFilter(rule.metal())
                    && !SubstanceManager.isHiddenByActiveFilter(rule.acid()))
                active.add(rule);
        return List.copyOf(active);
    }

    /**
     * Returns the rule that is currently passivating the container, if any
     * (metal + acid present, acid concentrated enough, temperature low enough).
     */
    public static Rule activeRule(IChemicalContainer container, double temperature)
    {
        for (Rule rule : RULES)
        {
            if (SubstanceManager.isHiddenByActiveFilter(rule.metal())
                    || SubstanceManager.isHiddenByActiveFilter(rule.acid())) continue;
            if (container.getMass(rule.metal()) <= 0) continue;
            if (container.getMass(rule.acid()) <= 0) continue;
            if (temperature > rule.maxTemperature()) continue;
            if (container.getPurity(rule.acid()) + 1e-6 < rule.minPurity()) continue;
            return rule;
        }
        return null;
    }

    /**
     * Returns the acid id that is currently passivating the container, if any.
     */
    public static String passivatingAcid(IChemicalContainer container, double temperature)
    {
        Rule rule = activeRule(container, temperature);
        return rule == null ? null : rule.acid();
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        try
        {
            Path dir = ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                    .findResource("data", "chemical", "passivation");
            if (dir != null && Files.isDirectory(dir))
            {
                try (Stream<Path> files = Files.walk(dir))
                {
                    files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                            .sorted().forEach(PassivationRegistry::loadFile);
                }
            }
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load passivation rules", e);
        }
        loadConfig();
    }

    private static void loadConfig()
    {
        Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("passivation");
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                    .sorted().forEach(PassivationRegistry::loadFile);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load config passivation rules", e);
        }
    }

    private static void loadFile(Path path)
    {
        try
        {
            var root = JsonParser.parseString(Files.readString(path));
            var arr = root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray("passivation");
            for (JsonElement el : arr)
            {
                JsonObject o = el.getAsJsonObject();
                register(new Rule(o.get("metal").getAsString(), o.get("acid").getAsString(),
                        o.get("min_purity").getAsDouble(),
                        o.has("max_temperature") ? o.get("max_temperature").getAsDouble() : 30.0));
            }
            ChemicalMod.LOGGER.info("Loaded {} passivation rules from {}", arr.size(), path);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad passivation file {}", path, e);
        }
    }
    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */
    public static synchronized void reload()
    {
        RULES.clear();
        loaded = false;
        loadBuiltin();
    }
}
