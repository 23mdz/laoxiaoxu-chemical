package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Thermal decomposition rules (data/chemical/rules/decomposition.json).
 *
 * <pre>
 * {"substance":"urea","above_celsius":160,"amount":60,
 *  "outputs":[{"id":"ammonia","grams":17},{"id":"carbon_dioxide","grams":44}]}
 * </pre>
 *
 * Whenever the substance is held above the threshold, up to {@code amount}
 * grams decompose into the listed products (element conserving).
 */
public final class DecompositionRegistry
{
    public record Product(String id, double grams)
    {
    }

    public record Rule(String substance, double aboveCelsius, double amount, double minPurity,
                       List<Product> outputs)
    {
    }

    private static final Map<String, Rule> TABLE = new HashMap<>();
    private static volatile boolean loaded = false;

    private DecompositionRegistry()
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

    public static java.util.Collection<Rule> all()
    {
        List<Rule> active = new ArrayList<>(TABLE.size());
        for (Rule rule : TABLE.values())
            if (!SubstanceManager.isHiddenByActiveFilter(rule.substance())) active.add(rule);
        return List.copyOf(active);
    }

    /** Cheap guard for the per-tick engine pass. */
    public static boolean isEmpty()
    {
        for (Rule rule : TABLE.values())
            if (!SubstanceManager.isHiddenByActiveFilter(rule.substance())) return false;
        return TABLE.isEmpty();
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
                    files.filter(Files::isRegularFile)
                            .filter(p -> p.getFileName().toString().startsWith("decomposition"))
                            .sorted().forEach(DecompositionRegistry::loadFile);
                }
            }
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load decomposition rules", e);
        }
        loadConfig();
    }

    private static void loadConfig()
    {
        Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("rules");
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().startsWith("decomposition"))
                    .sorted().forEach(DecompositionRegistry::loadFile);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load config decomposition rules", e);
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
                List<Product> products = new ArrayList<>();
                for (JsonElement p : o.getAsJsonArray("outputs"))
                {
                    JsonObject po = p.getAsJsonObject();
                    products.add(new Product(po.get("id").getAsString(), po.get("grams").getAsDouble()));
                }
                register(new Rule(o.get("substance").getAsString(),
                        o.get("above_celsius").getAsDouble(),
                        o.has("amount") ? Math.max(1e-6, o.get("amount").getAsDouble()) : 1.0,
                        o.has("min_purity") ? o.get("min_purity").getAsDouble() : 0.0,
                        products));
            }
            ChemicalMod.LOGGER.info("Loaded {} decomposition rules from {}", arr.size(), path.getFileName());
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad decomposition rule file {}", path, e);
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
