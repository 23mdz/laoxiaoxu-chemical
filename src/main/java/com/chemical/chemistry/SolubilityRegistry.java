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
 * Temperature dependent water solubility (grams per 100 g of water), used by
 * crystallisation and recrystallisation. JSON (data/chemical/solubility.json):
 * {@code [{"substance":"potassium_nitrate","at_20":31.6,"at_100":246}]}
 */
public final class SolubilityRegistry
{
    public record Solubility(String substance, double at20, double at100)
    {
        /** Interpolated solubility at a temperature (clamped to 20..100 C). */
        public double at(double celsius)
        {
            if (celsius <= 20) return at20;
            if (celsius >= 100) return at100;
            return at20 + (at100 - at20) * ((celsius - 20.0) / 80.0);
        }
    }

    private static final Map<String, Solubility> TABLE = new HashMap<>();
    private static volatile boolean loaded = false;

    private SolubilityRegistry()
    {
    }

    public static void register(Solubility s)
    {
        TABLE.put(s.substance(), s);
    }

    public static Optional<Solubility> get(String substanceId)
    {
        // P3b-4: the internal active filter hides rows keyed by a hidden
        // official substance, matching the SubstanceManager active view.
        if (SubstanceManager.isHiddenByActiveFilter(substanceId)) return Optional.empty();
        return Optional.ofNullable(TABLE.get(substanceId));
    }

    public static java.util.Collection<Solubility> all()
    {
        java.util.List<Solubility> active = new ArrayList<>(TABLE.size());
        for (Solubility solubility : TABLE.values())
            if (!SubstanceManager.isHiddenByActiveFilter(solubility.substance()))
                active.add(solubility);
        return java.util.List.copyOf(active);
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        try
        {
            Path dir = ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                    .findResource("data", "chemical", "solubility");
            if (dir != null && Files.isDirectory(dir))
            {
                try (Stream<Path> files = Files.walk(dir))
                {
                    files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                            .sorted().forEach(SolubilityRegistry::loadFile);
                }
            }
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load solubility data", e);
        }
        loadConfig();
    }

    private static void loadConfig()
    {
        Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("solubility");
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                    .sorted().forEach(SolubilityRegistry::loadFile);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load config solubility data", e);
        }
    }

    private static void loadFile(Path path)
    {
        try
        {
            var root = JsonParser.parseString(Files.readString(path));
            var arr = root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray("solubility");
            for (JsonElement el : arr)
            {
                JsonObject o = el.getAsJsonObject();
                register(new Solubility(o.get("substance").getAsString(),
                        o.get("at_20").getAsDouble(),
                        o.get("at_100").getAsDouble()));
            }
            ChemicalMod.LOGGER.info("Loaded {} solubility entries from {}", arr.size(), path);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad solubility file {}", path, e);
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
