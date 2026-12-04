package com.chemical.apparatus;

import com.chemical.ChemicalMod;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Registry of laboratory apparatus types, fully data-driven. Built-ins live
 * in {@code assets/chemical/apparatus/*.json}; users can add or override via
 * {@code config/chemical/apparatus/*.json}; other mods can call
 * {@link #register(ApparatusType)}.
 */
public final class ApparatusRegistry
{
    private static final Map<String, ApparatusType> TYPES = new HashMap<>();
    private static volatile boolean builtinLoaded = false;

    private ApparatusRegistry()
    {
    }

    public static synchronized void register(ApparatusType t)
    {
        TYPES.put(t.id(), t);
    }

    /** Deletes a registered apparatus (content pack / disable list). */
    public static synchronized void remove(String id)
    {
        TYPES.remove(id);
        com.chemical.apparatus.PortRegistry.rebuildFromApparatus();
    }

    /** Reloads the apparatus table from disk (blocks/items stay frozen). */
    public static synchronized void reload()
    {
        TYPES.clear();
        builtinLoaded = false;
        loadBuiltin();
        com.chemical.apparatus.PortRegistry.rebuildFromApparatus();
    }

    public static Optional<ApparatusType> get(String id)
    {
        return Optional.ofNullable(TYPES.get(id));
    }

    public static ApparatusType getOrThrow(String id)
    {
        return get(id).orElseThrow(() -> new IllegalArgumentException("unknown apparatus: " + id));
    }

    private static final Set<String> WARNED_UNKNOWN = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Legacy / data-pack-removed apparatus ids inside item NBT resolve to a
     * plain beaker so tooltips and item rendering never throw.
     */
    public static ApparatusType getOrFallback(String id)
    {
        boolean hasId = id != null && !id.isEmpty();
        ApparatusType known = hasId ? TYPES.get(id) : null;
        if (known != null) return known;
        if (hasId && WARNED_UNKNOWN.add(id))
            com.chemical.ChemicalMod.LOGGER.warn("Unknown apparatus '{}' in item data - using a fallback", id);
        ApparatusType beaker = TYPES.get("beaker");
        if (beaker != null) return beaker;
        return TYPES.values().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("no apparatus registered"));
    }

    public static Collection<ApparatusType> all()
    {
        return List.copyOf(TYPES.values());
    }

    public static List<ApparatusType> sorted()
    {
        var list = new ArrayList<>(TYPES.values());
        list.sort(Comparator.comparing(ApparatusType::id));
        return list;
    }

    public static synchronized void loadBuiltin()
    {
        if (builtinLoaded) return;
        builtinLoaded = true;
        loadFromModResources();
        loadFromConfig();
    }

    private static void loadFromModResources()
    {
        try
        {
            Path dir = ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                    .findResource("assets", "chemical", "apparatus");
            if (dir != null && Files.isDirectory(dir))
            {
                try (Stream<Path> files = Files.walk(dir))
                {
                    files.filter(Files::isRegularFile)
                            .filter(p -> p.toString().endsWith(".json"))
                            .sorted()
                            .forEach(p -> loadFile(p, "mod assets"));
                }
            }
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load built-in apparatus", e);
        }
    }

    private static void loadFromConfig()
    {
        Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("apparatus");
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".json"))
                    .sorted()
                    .forEach(p -> loadFile(p, "config"));
        }
        catch (IOException e)
        {
            ChemicalMod.LOGGER.error("Failed to load config apparatus", e);
        }
    }

    private static void loadFile(Path path, String source)
    {
        try
        {
            String text = Files.readString(path);
            JsonElement root = JsonParser.parseString(text);
            JsonArray arr = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("apparatus");
            int n = 0;
            for (JsonElement el : arr)
            {
                register(parseApparatus(el.getAsJsonObject()));
                n++;
            }
            ChemicalMod.LOGGER.info("Loaded {} apparatus from {}", n, path);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad apparatus file {} ({})", path, source, e);
        }
    }

    public static ApparatusType parseApparatus(JsonObject o)
    {
        String id = o.get("id").getAsString();
        String nameEn = o.has("name_en") ? o.get("name_en").getAsString() : id;
        String nameZh = o.has("name_zh") ? o.get("name_zh").getAsString() : nameEn;
        String shape = o.has("shape") ? o.get("shape").getAsString() : "tube";
        int capacity = o.has("capacity") ? o.get("capacity").getAsInt() : 0;
        List<Integer> capacities = new ArrayList<>();
        if (o.has("capacities"))
            o.getAsJsonArray("capacities").forEach(c -> capacities.add(c.getAsInt()));
        List<String> flags = new ArrayList<>();
        if (o.has("flags"))
            o.getAsJsonArray("flags").forEach(f -> flags.add(f.getAsString()));
        int color = 0xFFCFE9F5;
        if (o.has("color"))
            color = (int) Long.parseLong(o.get("color").getAsString().replace("#", ""), 16) | 0xFF000000;
        String prompt = o.has("prompt") ? o.get("prompt").getAsString() : id.replace('_', ' ');
        double condensingEfficiency = o.has("condensing_efficiency") ? o.get("condensing_efficiency").getAsDouble() : 1.0;
        PortType portType = o.has("port_type") ? PortType.parse(o.get("port_type").getAsString())
                : PortType.defaultFor(shape);
        List<String> behaviors = new ArrayList<>();
        if (o.has("behaviors")) o.getAsJsonArray("behaviors").forEach(b -> behaviors.add(b.getAsString()));
        return new ApparatusType(id, nameEn, nameZh, shape, capacity, capacities, flags, color, prompt,
                condensingEfficiency, portType, List.copyOf(behaviors));
    }
}
