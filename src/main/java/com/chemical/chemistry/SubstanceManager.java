package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Central registry of chemical substances. Built-in substances come from
 * {@code data/chemical/substances/*.json} (replaceable by data packs / other
 * mods through the same folder), plus {@code config/chemical/substances/*.json}
 * for user additions, plus the {@link #register} API for code.
 */
public final class SubstanceManager
{
    private static final Map<String, Substance> BY_ID = new HashMap<>();
    private static final Map<String, Substance> BY_FORMULA = new HashMap<>();
    private static volatile boolean builtinLoaded = false;

    private SubstanceManager()
    {
    }

    public static synchronized void register(Substance s)
    {
        if (BY_ID.containsKey(s.id()) && !"minecraft".equals(s.id()))
            ChemicalMod.LOGGER.warn("Substance '{}' replaced", s.id());
        BY_ID.put(s.id(), s);
        BY_FORMULA.put(normalizeFormula(s.formula()), s);
    }

    /** Ids deleted by a content pack; they resolve to a placeholder again. */
    private static final Set<String> DELETED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static Optional<Substance> get(String id)
    {
        return Optional.ofNullable(BY_ID.get(id));
    }

    /** Deletes a registered substance (content pack / disable list). */
    public static synchronized void remove(String id)
    {
        Substance removed = BY_ID.remove(id);
        if (removed != null) BY_FORMULA.remove(normalizeFormula(removed.formula()));
        if (id != null) DELETED.add(id);
    }

    public static Substance getOrThrow(String id)
    {
        return get(id).orElseThrow(() -> new IllegalArgumentException("unknown substance: " + id));
    }

    /** Warned-about unknown ids (legacy saves, removed data-pack substances). */
    private static final Set<String> WARNED_UNKNOWN = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final Map<String, Substance> FALLBACKS = new HashMap<>();

    /**
     * Container / rendering paths must never throw on an unknown substance id:
     * old worlds can hold ids that a data pack later removed. Such ids resolve
     * to a neutral water-like placeholder (logged once) so the world keeps
     * loading instead of crashing.
     */
    public static Substance getOrFallback(String id)
    {
        Substance known = BY_ID.get(id);
        if (known != null) return known;
        com.chemical.chemistry.MissingReferences.record(id);
        if (WARNED_UNKNOWN.add(id))
            ChemicalMod.LOGGER.warn("Unknown substance '{}' in a container - using a placeholder", id);
        return FALLBACKS.computeIfAbsent(id, key -> new Substance(
                key, "", key, key, SubstanceState.LIQUID, 0xFF9AA8B8,
                1.0, 18.0, 0, 100, Set.of("placeholder")));
    }

    public static Optional<Substance> byFormula(String formula)
    {
        return Optional.ofNullable(BY_FORMULA.get(normalizeFormula(formula)));
    }

    public static Collection<Substance> all()
    {
        return List.copyOf(BY_ID.values());
    }

    public static List<Substance> sorted()
    {
        var list = new ArrayList<>(BY_ID.values());
        list.sort(Comparator.comparing(Substance::id));
        return list;
    }

    /** Returns a substance for the formula, creating an auto-guessed one if unknown. */
    public static Substance getOrGuess(String formula)
    {
        String cleaned = formula.replace(" ", "");
        return byFormula(cleaned).orElseGet(() ->
        {
            var comp = FormulaParser.parse(cleaned);
            SubstanceState state = FormulaParser.guessState(cleaned, comp);
            Substance guessed = new Substance(
                    "generated_" + cleaned.toLowerCase().replaceAll("[^a-z0-9]", "_"),
                    cleaned,
                    cleaned,
                    cleaned,
                    state,
                    0xFF9A9A9A,
                    state == SubstanceState.GAS ? 0.001 : 1.0,
                    comp.molarMass(),
                    state == SubstanceState.GAS ? -200 : 20,
                    state == SubstanceState.GAS ? -100 : 100,
                    Set.of("auto")
            );
            // a guessed substance must exist in the registry, otherwise item NBT
            // would reference an unknown id and every later lookup would throw
            if (!BY_ID.containsKey(guessed.id()))
            {
                register(guessed);
                persistGuessed(guessed);
            }
            return guessed;
        });
    }

    /** Best-effort persistence of dispenser guesses so they survive a restart. */
    private static void persistGuessed(Substance s)
    {
        try
        {
            Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("substances");
            Files.createDirectories(dir);
            Path file = dir.resolve("generated.json");
            var root = new JsonObject();
            var arr = new JsonArray();
            if (Files.isRegularFile(file))
            {
                var existing = JsonParser.parseString(Files.readString(file));
                if (existing.isJsonArray()) arr = existing.getAsJsonArray();
                else if (existing.isJsonObject() && existing.getAsJsonObject().has("substances"))
                    arr = existing.getAsJsonObject().getAsJsonArray("substances");
            }
            for (JsonElement el : arr)
            {
                if (el.isJsonObject() && s.id().equals(el.getAsJsonObject().get("id").getAsString()))
                    return; // already stored
            }
            var o = new JsonObject();
            o.addProperty("id", s.id());
            o.addProperty("formula", s.formula());
            o.addProperty("name_en", s.nameEn());
            o.addProperty("name_zh", s.nameZh());
            o.addProperty("state", s.state().name().toLowerCase());
            o.addProperty("color", String.format("#%06X", s.color() & 0xFFFFFF));
            o.addProperty("density", s.density());
            o.addProperty("molar_mass", s.molarMass());
            o.addProperty("melting_c", s.meltingC());
            o.addProperty("boiling_c", s.boilingC());
            var flags = new JsonArray();
            s.flags().forEach(flags::add);
            o.add("flags", flags);
            arr.add(o);
            root.add("substances", arr);
            Files.writeString(file, root.toString());
            ChemicalMod.LOGGER.info("Stored guessed substance '{}' in {}", s.id(), file);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.warn("Could not persist guessed substance '{}'", s.id(), e);
        }
    }

    public static String normalizeFormula(String f)
    {
        return f.replace(" ", "").replace("·", ".").replace("*", ".");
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
                    .findResource("data", "chemical", "substances");
            if (dir != null && Files.isDirectory(dir))
            {
                try (Stream<Path> files = Files.walk(dir))
                {
                    files.filter(Files::isRegularFile)
                            .filter(p -> p.toString().endsWith(".json"))
                            .sorted()
                            .forEach(p -> loadFile(p, "mod data"));
                }
            }
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load built-in substances", e);
        }
    }

    private static void loadFromConfig()
    {
        Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("substances");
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
            ChemicalMod.LOGGER.error("Failed to load config substances", e);
        }
    }

    private static void loadFile(Path path, String source)
    {
        try
        {
            String text = Files.readString(path);
            JsonElement root = JsonParser.parseString(text);
            JsonArray arr = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("substances");
            for (JsonElement el : arr)
            {
                try
                {
                    Substance s = parseSubstance(el.getAsJsonObject());
                    register(s);
                }
                catch (RuntimeException e)
                {
                    // one bad entry must not take the rest of the file down
                    ChemicalMod.LOGGER.error("Skipping bad substance entry in {}: {}", path, e.getMessage());
                }
            }
            ChemicalMod.LOGGER.info("Loaded {} substances from {}", arr.size(), path);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad substance file {} ({})", path, source, e);
        }
    }

    public static Substance parseSubstance(JsonObject o)
    {
        String id = o.get("id").getAsString();
        String formula = o.get("formula").getAsString();
        String nameEn = o.has("name_en") ? o.get("name_en").getAsString() : id;
        String nameZh = o.has("name_zh") ? o.get("name_zh").getAsString() : nameEn;
        SubstanceState state = SubstanceState.from(o.get("state").getAsString());
        int color = (int) Long.parseLong(o.get("color").getAsString().replace("#", ""), 16) | 0xFF000000;
        double density = o.has("density") ? o.get("density").getAsDouble() : 1.0;
        double molarMass = o.has("molar_mass") ? o.get("molar_mass").getAsDouble()
                : FormulaParser.parse(formula).molarMass();
        // density 0 / molar mass 0 make volumeOf() infinite and every transfer
        // silently lose material, so invalid values are repaired or rejected here
        if (!Double.isFinite(density) || density <= 0) density = 1.0;
        if (!Double.isFinite(molarMass) || molarMass <= 0)
            throw new IllegalArgumentException("invalid molar mass for " + id + ": " + molarMass);
        double melting = o.has("melting_c") ? o.get("melting_c").getAsDouble() : (state == SubstanceState.GAS ? -200 : 0);
        double boiling = o.has("boiling_c") ? o.get("boiling_c").getAsDouble() : (state == SubstanceState.GAS ? -100 : 100);
        Set<String> flags = new LinkedHashSet<>();
        if (o.has("flags"))
            o.getAsJsonArray("flags").forEach(f -> flags.add(f.getAsString()));
        return new Substance(id, formula, nameEn, nameZh, state, color, density, molarMass, melting, boiling, flags);
    }
    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */
    public static synchronized void reload()
    {
        BY_ID.clear();
        DELETED.clear();
        com.chemical.chemistry.MissingReferences.clear();
        BY_FORMULA.clear();
        FALLBACKS.clear();
        builtinLoaded = false;
        loadBuiltin();
    }
}
