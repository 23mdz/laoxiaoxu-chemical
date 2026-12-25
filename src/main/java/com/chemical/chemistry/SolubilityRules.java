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
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Solubility rules for ionic salts (data/chemical/rules/solubility_rules.json).
 * "insoluble" salts precipitate instead of staying in solution.
 */
public final class SolubilityRules
{
    public record Rule(String substance, boolean soluble, double ksp)
    {
    }

    private static final Map<String, Rule> TABLE = new HashMap<>();
    private static volatile boolean loaded = false;

    private SolubilityRules()
    {
    }

    public static void register(Rule rule)
    {
        TABLE.put(rule.substance(), rule);
    }

    public static Optional<Rule> get(String substanceId)
    {
        if (SubstanceManager.isHiddenByActiveFilter(substanceId)) return Optional.empty();
        return Optional.ofNullable(TABLE.get(substanceId));
    }

    /** Unknown salts are treated as soluble (no rule, no precipitate). */
    public static boolean isInsoluble(String substanceId)
    {
        if (SubstanceManager.isHiddenByActiveFilter(substanceId)) return false;
        Rule rule = TABLE.get(substanceId);
        return rule != null && !rule.soluble();
    }

    public static java.util.Collection<Rule> all()
    {
        java.util.List<Rule> active = new java.util.ArrayList<>(TABLE.size());
        for (Rule rule : TABLE.values())
            if (!SubstanceManager.isHiddenByActiveFilter(rule.substance())) active.add(rule);
        return java.util.List.copyOf(active);
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        try
        {
            Path dir = ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                    .findResource("data", "chemical", "rules");
            if (dir != null && Files.isDirectory(dir))
            {
                try (Stream<Path> files = Files.walk(dir))
                {
                    files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                            .sorted().forEach(SolubilityRules::loadFile);
                }
            }
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load solubility rules", e);
        }
        loadConfig();
    }

    private static void loadConfig()
    {
        Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("rules");
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                    .sorted().forEach(SolubilityRules::loadFile);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load config solubility rules", e);
        }
    }

    private static void loadFile(Path path)
    {
        try
        {
            var root = JsonParser.parseString(Files.readString(path));
            var arr = root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray("rules");
            for (JsonElement el : arr)
            {
                JsonObject o = el.getAsJsonObject();
                if (!o.has("solubility")) continue; // other rule files share the folder
                register(new Rule(o.get("substance").getAsString(),
                        "soluble".equals(o.get("solubility").getAsString()),
                        o.has("ksp") && !o.get("ksp").isJsonNull() ? o.get("ksp").getAsDouble() : 0.0));
            }
            ChemicalMod.LOGGER.info("Loaded {} solubility rules from {}", arr.size(), path.getFileName());
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad solubility rule file {}", path, e);
        }
    }
    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */
    public static synchronized void reload()
    {
        TABLE.clear();
        loaded = false;
        loadBuiltin();
    }
}
