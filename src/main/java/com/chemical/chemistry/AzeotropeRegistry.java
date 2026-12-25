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
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Minimum-boiling azeotropes with water. Distillation cannot produce a
 * distillate richer in the substance than its azeotropic mass fraction - this
 * is why you cannot distil 100 % ethanol or 100 % nitric acid out of water.
 *
 * <p>JSON (data/chemical/azeotropes.json):
 * {@code [{"substance":"ethanol","fraction":0.956,"boiling_c":78.2}]}</p>
 */
public final class AzeotropeRegistry
{
    public record Azeotrope(String substance, double fraction, double boilingC)
    {
    }

    private static final Map<String, Azeotrope> AZEOTROPES = new HashMap<>();
    private static volatile boolean loaded = false;

    private AzeotropeRegistry()
    {
    }

    public static void register(Azeotrope a)
    {
        AZEOTROPES.put(a.substance(), a);
    }

    public static Optional<Azeotrope> get(String substanceId)
    {
        // P3b-4: the internal active filter hides rows keyed by a hidden
        // official substance, matching the SubstanceManager active view.
        if (SubstanceManager.isHiddenByActiveFilter(substanceId)) return Optional.empty();
        return Optional.ofNullable(AZEOTROPES.get(substanceId));
    }

    public static java.util.Collection<Azeotrope> all()
    {
        java.util.List<Azeotrope> active = new ArrayList<>(AZEOTROPES.size());
        for (Azeotrope azeotrope : AZEOTROPES.values())
            if (!SubstanceManager.isHiddenByActiveFilter(azeotrope.substance()))
                active.add(azeotrope);
        return java.util.List.copyOf(active);
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        try
        {
            Path dir = ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                    .findResource("data", "chemical", "azeotropes");
            if (dir != null && Files.isDirectory(dir))
            {
                try (Stream<Path> files = Files.walk(dir))
                {
                    files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                            .sorted().forEach(AzeotropeRegistry::loadFile);
                }
            }
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load azeotropes", e);
        }
        loadConfig();
    }

    private static void loadConfig()
    {
        Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("azeotropes");
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                    .sorted().forEach(AzeotropeRegistry::loadFile);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load config azeotropes", e);
        }
    }

    private static void loadFile(Path path)
    {
        try
        {
            var root = JsonParser.parseString(Files.readString(path));
            var arr = root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray("azeotropes");
            for (JsonElement el : arr)
            {
                JsonObject o = el.getAsJsonObject();
                register(new Azeotrope(o.get("substance").getAsString(),
                        o.get("fraction").getAsDouble(),
                        o.has("boiling_c") ? o.get("boiling_c").getAsDouble() : 100.0));
            }
            ChemicalMod.LOGGER.info("Loaded {} azeotropes from {}", arr.size(), path);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad azeotrope file {}", path, e);
        }
    }
    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */
    public static synchronized void reload()
    {
        AZEOTROPES.clear();
        loaded = false;
        loadBuiltin();
    }
}
