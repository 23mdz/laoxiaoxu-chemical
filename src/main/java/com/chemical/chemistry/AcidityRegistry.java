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
 * Acid/base strength data (data/chemical/acidity/*.json). One entry per
 * substance; {@code pKa} is the acid dissociation constant (for bases, the
 * conjugate acid pKa). Used by {@link PhCalculator} to turn a container
 * composition into a numeric pH.
 */
public final class AcidityRegistry
{
    public record Entry(String substance, boolean base, boolean strong, double pKa)
    {
    }

    private static final Map<String, Entry> TABLE = new HashMap<>();
    private static volatile boolean loaded = false;

    private AcidityRegistry()
    {
    }

    public static void register(Entry entry)
    {
        TABLE.put(entry.substance(), entry);
    }

    public static Optional<Entry> get(String substanceId)
    {
        if (SubstanceManager.isHiddenByActiveFilter(substanceId)) return Optional.empty();
        return Optional.ofNullable(TABLE.get(substanceId));
    }

    public static java.util.Collection<Entry> all()
    {
        java.util.List<Entry> active = new java.util.ArrayList<>(TABLE.size());
        for (Entry entry : TABLE.values())
            if (!SubstanceManager.isHiddenByActiveFilter(entry.substance())) active.add(entry);
        return java.util.List.copyOf(active);
    }

    public static boolean isEmpty()
    {
        for (Entry entry : TABLE.values())
            if (!SubstanceManager.isHiddenByActiveFilter(entry.substance())) return false;
        return TABLE.isEmpty();
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        loadDir(ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                .findResource("data", "chemical", "acidity"));
        loadDir(FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("acidity"));
    }

    private static void loadDir(Path dir)
    {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json"))
                    .sorted().forEach(AcidityRegistry::loadFile);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load acidity data", e);
        }
    }

    private static void loadFile(Path path)
    {
        try
        {
            var root = JsonParser.parseString(Files.readString(path));
            var arr = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("acidity");
            for (JsonElement el : arr)
            {
                JsonObject o = el.getAsJsonObject();
                String type = o.has("type") ? o.get("type").getAsString() : "acid";
                String strength = o.has("strength") ? o.get("strength").getAsString() : "weak";
                double pka = o.has("pka") ? o.get("pka").getAsDouble() : 0.0;
                register(new Entry(o.get("substance").getAsString(),
                        "base".equals(type), "strong".equals(strength), pka));
            }
            ChemicalMod.LOGGER.info("Loaded {} acidity entries from {}", arr.size(), path.getFileName());
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad acidity file {}", path, e);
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
