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
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Acid-base indicator colours (data/chemical/indicators/*.json):
 * {@code [{"id":"phenolphthalein","acid_color":"colorless","base_color":"pink","neutral_color":"colorless","transition_ph":8.2}]}
 */
public final class Indicators
{
    public record Indicator(String id, String acidColor, String baseColor, String neutralColor,
                            double transitionPh)
    {
    }

    private static final Map<String, Indicator> TABLE = new HashMap<>();
    private static volatile boolean loaded = false;

    private Indicators()
    {
    }

    public static void register(Indicator indicator)
    {
        TABLE.put(indicator.id(), indicator);
    }

    public static Optional<Indicator> get(String id)
    {
        return Optional.ofNullable(TABLE.get(id));
    }

    public static java.util.Collection<Indicator> all()
    {
        return java.util.List.copyOf(TABLE.values());
    }

    /** Colour key suffix (translated by {@code chemical.indicator.<colour>}). */
    public static String colourOf(Indicator indicator, IChemicalContainer container)
    {
        boolean acid = false;
        boolean base = false;
        for (String id : container.getContents().keySet())
        {
            var substance = SubstanceManager.getOrFallback(id);
            if (substance.hasFlag("acid")) acid = true;
            if (substance.hasFlag("base")) base = true;
        }
        if (acid && base) return indicator.neutralColor();
        if (acid) return indicator.acidColor();
        if (base) return indicator.baseColor();
        return indicator.neutralColor();
    }

    /**
     * P4.3: colour key suffix for a numeric pH. Below the indicator's transition
     * pH the acid colour is shown, above it the base colour, exactly at the
     * transition (or for a non-finite pH) the neutral colour.
     *
     * <p>{@link #colourOf} colours the composition (any acid -> acid colour,
     * any base -> base colour, both -> neutral); this variant follows the
     * measured pH, which is what the titration endpoint readout needs and what
     * the volume-based titration can test without a level.</p>
     */
    public static String colourAt(Indicator indicator, double ph)
    {
        if (!Double.isFinite(ph)) return indicator.neutralColor();
        if (ph < indicator.transitionPh()) return indicator.acidColor();
        if (ph > indicator.transitionPh()) return indicator.baseColor();
        return indicator.neutralColor();
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        try
        {
            Path dir = ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                    .findResource("data", "chemical", "indicators");
            if (dir != null && Files.isDirectory(dir))
            {
                try (Stream<Path> files = Files.walk(dir))
                {
                    files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                            .sorted().forEach(Indicators::loadFile);
                }
            }
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load indicator data", e);
        }
        loadConfig();
    }

    private static void loadConfig()
    {
        Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("indicators");
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                    .sorted().forEach(Indicators::loadFile);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load config indicator data", e);
        }
    }

    private static void loadFile(Path path)
    {
        try
        {
            var root = JsonParser.parseString(Files.readString(path));
            var arr = root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray("indicators");
            for (JsonElement el : arr)
            {
                JsonObject o = el.getAsJsonObject();
                register(new Indicator(o.get("id").getAsString(),
                        o.get("acid_color").getAsString(),
                        o.get("base_color").getAsString(),
                        o.has("neutral_color") ? o.get("neutral_color").getAsString() : "green",
                        o.has("transition_ph") ? o.get("transition_ph").getAsDouble() : 7.0));
            }
            ChemicalMod.LOGGER.info("Loaded {} indicators from {}", arr.size(), path.getFileName());
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad indicator file {}", path, e);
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
