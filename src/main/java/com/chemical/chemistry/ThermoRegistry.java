package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import com.chemical.api.SubstanceState;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Specific heat capacity data (data/chemical/thermo/*.json), in J per gram per
 * kelvin. Substances without an entry fall back to a state-based default:
 * liquid 4.18 (water-like), solid 0.9, gas 1.0. Used by {@link EnergyBalance}.
 */
public final class ThermoRegistry
{
    private static final double LIQUID_DEFAULT = 4.18;
    private static final double SOLID_DEFAULT = 0.9;
    private static final double GAS_DEFAULT = 1.0;

    private static final Map<String, Double> TABLE = new HashMap<>();
    private static volatile boolean loaded = false;

    private ThermoRegistry()
    {
    }

    public static void register(String substanceId, double specificHeatJPerGramK)
    {
        TABLE.put(substanceId, specificHeatJPerGramK);
    }

    public static double specificHeat(String substanceId, SubstanceState state)
    {
        Double known = TABLE.get(substanceId);
        // P3b-4: a hidden official substance loses its authored row and falls
        // back to the same state default as an unknown substance.
        if (known != null && !SubstanceManager.isHiddenByActiveFilter(substanceId)) return known;
        return switch (state)
        {
            case GAS -> GAS_DEFAULT;
            case LIQUID -> LIQUID_DEFAULT;
            case SOLID -> SOLID_DEFAULT;
        };
    }

    public static java.util.Collection<String> entries()
    {
        java.util.List<String> active = new java.util.ArrayList<>(TABLE.size());
        for (String id : TABLE.keySet())
            if (!SubstanceManager.isHiddenByActiveFilter(id)) active.add(id);
        return java.util.List.copyOf(active);
    }

    public static boolean isEmpty()
    {
        for (String id : TABLE.keySet())
            if (!SubstanceManager.isHiddenByActiveFilter(id)) return false;
        return TABLE.isEmpty();
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        loadDir(ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                .findResource("data", "chemical", "thermo"));
        loadDir(FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("thermo"));
    }

    private static void loadDir(Path dir)
    {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                    .filter(p -> !p.toString().replace('\\', '/').contains("/gibbs/"))
                    .sorted().forEach(ThermoRegistry::loadFile);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load thermo data", e);
        }
    }

    private static void loadFile(Path path)
    {
        try
        {
            var root = JsonParser.parseString(Files.readString(path));
            if (!isThermoTable(root))
            {
                // Not a thermo table (e.g. the sibling gibbs/ data). Skip quietly:
                // a foreign schema must never throw during load.
                ChemicalMod.LOGGER.debug("Skipping non-thermo table {}", path.getFileName());
                return;
            }
            com.google.gson.JsonArray arr = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("thermo");
            for (JsonElement el : arr)
            {
                JsonObject o = el.getAsJsonObject();
                register(o.get("substance").getAsString(),
                        o.get("specific_heat_j_per_g_K").getAsDouble());
            }
            ChemicalMod.LOGGER.info("Loaded {} thermo entries from {}", arr.size(), path.getFileName());
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad thermo file {}. {}", path, DataErrorNotice.REPORT_HINT, e);
        }
    }
    /**
     * True only for a thermo table: a JSON array, or an object with a
     * {@code thermo} array. This keeps sibling data such as
     * {@code thermo/gibbs/builtin.json} (top-level {@code gibbs}) from being
     * parsed as a thermo table.
     */
    static boolean isThermoTable(com.google.gson.JsonElement root)
    {
        if (root == null) return false;
        if (root.isJsonArray()) return true;
        return root.isJsonObject()
                && root.getAsJsonObject().has("thermo")
                && root.getAsJsonObject().get("thermo").isJsonArray();
    }

    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */
    public static synchronized void reload()
    {
        TABLE.clear();
        loaded = false;
        loadBuiltin();
    }
}
