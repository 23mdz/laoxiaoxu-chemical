package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.ChemicalMod;
import com.chemical.core.species.impl.SpeciesExtras;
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
import java.util.function.Predicate;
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
    /** Optional P3 data (functional groups / structure / properties), keyed by substance id. */
    private static final Map<String, SpeciesExtras> EXTRAS = new HashMap<>();
    /**
     * P3b-4/P3b-5a active-view exclusion: non-null hides matching ids from the
     * active view only. Installed from the administrative control plane
     * ({@code disabled_packs: ["chemical_official"]}) through
     * {@code SubstanceActiveFilter}, or by the internal test seam; never read
     * from a command, network message or user content pack. Null by default
     * (every registered substance stays active).
     */
    private static volatile Predicate<String> activeExclusionForTests;
    private static volatile boolean builtinLoaded = false;

    private SubstanceManager()
    {
    }

    /**
     * Installs (or clears, with {@code null}) the active-view exclusion
     * predicate. The predicate receives a substance id and returns true when
     * that id must be hidden from lookups, formula resolution, listings,
     * fallbacks and P3 metadata-derived catalogs. The raw table, the element
     * table, snapshots, content-pack rollback and old NBT keep seeing the
     * original definitions. Default (null) keeps every substance active.
     */
    public static synchronized void setActiveExclusionForTests(Predicate<String> exclusion)
    {
        activeExclusionForTests = exclusion;
    }

    /** True when an active-view exclusion is installed (control plane or test seam). */
    public static boolean hasActiveExclusionForTests()
    {
        return activeExclusionForTests != null;
    }

    /**
     * Raw-table membership that ignores the internal active-view filter. Used by
     * ownership resolution and content-pack tracking so asking "is this id
     * registered" never re-enters the filter predicate. Gameplay queries must use
     * {@link #get(String)} / {@link #all()}.
     */
    public static synchronized boolean isRegistered(String id)
    {
        return id != null && BY_ID.containsKey(id);
    }

    /**
     * True when the active-view filter currently hides this id. Auxiliary
     * official tables that are keyed by substance id use this to hide their own
     * rows for hidden substances; with no filter installed (the default)
     * nothing is hidden.
     */
    public static boolean isHiddenByActiveFilter(String id)
    {
        return excludedFromActiveForTests(id);
    }

    private static boolean excludedFromActiveForTests(String id)
    {
        Predicate<String> exclusion = activeExclusionForTests;
        return exclusion != null && id != null && exclusion.test(id);
    }

    public static synchronized void register(Substance s)
    {
        register(s, SpeciesExtras.EMPTY);
    }

    /**
     * Registers a substance together with its optional P3 species data. The old
     * single-argument {@link #register(Substance)} stays source/binary
     * compatible and clears any previously loaded extras for that id.
     */
    public static synchronized void register(Substance s, SpeciesExtras extras)
    {
        if (BY_ID.containsKey(s.id()) && !"minecraft".equals(s.id()))
            ChemicalMod.LOGGER.warn("Substance '{}' replaced", s.id());
        BY_ID.put(s.id(), s);
        BY_FORMULA.put(normalizeFormula(s.formula()), s);
        EXTRAS.put(s.id(), extras == null ? SpeciesExtras.EMPTY : extras);
    }

    /** Optional P3 species data loaded from {@code functional_groups}/{@code structure}/{@code properties}. */
    public static Optional<SpeciesExtras> extras(String id)
    {
        if (id == null || excludedFromActiveForTests(id)) return Optional.empty();
        return Optional.ofNullable(EXTRAS.get(id));
    }

    /** Snapshot of every loaded extras record (empty for legacy-only substances). */
    public static Map<String, SpeciesExtras> allExtras()
    {
        if (activeExclusionForTests == null) return Map.copyOf(EXTRAS);
        Map<String, SpeciesExtras> active = new HashMap<>(EXTRAS.size());
        for (Map.Entry<String, SpeciesExtras> entry : EXTRAS.entrySet())
            if (!excludedFromActiveForTests(entry.getKey())) active.put(entry.getKey(), entry.getValue());
        return Map.copyOf(active);
    }

    /** Ids deleted by a content pack; they resolve to a placeholder again. */
    private static final Set<String> DELETED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static Optional<Substance> get(String id)
    {
        if (id == null) return Optional.empty();
        Substance substance = BY_ID.get(id);
        return substance != null && !excludedFromActiveForTests(id)
                ? Optional.of(substance) : Optional.empty();
    }

    /** Deletes a registered substance (content pack / disable list). */
    public static synchronized void remove(String id)
    {
        Substance removed = BY_ID.remove(id);
        if (removed != null) BY_FORMULA.remove(normalizeFormula(removed.formula()));
        EXTRAS.remove(id);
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
        String key = id == null ? "" : id;
        Substance known = get(key).orElse(null);
        if (known != null) return known;
        com.chemical.chemistry.MissingReferences.record(key);
        if (WARNED_UNKNOWN.add(key))
            ChemicalMod.LOGGER.warn("Unknown substance '{}' in a container - using a placeholder", key);
        return FALLBACKS.computeIfAbsent(key, fallbackId -> new Substance(
                fallbackId, "", fallbackId, fallbackId, SubstanceState.LIQUID, 0xFF9AA8B8,
                1.0, 18.0, 0, 100, Set.of("placeholder")));
    }

    public static Optional<Substance> byFormula(String formula)
    {
        if (formula == null) return Optional.empty();
        String key = normalizeFormula(formula);
        Substance owner = BY_FORMULA.get(key);
        if (owner == null) return Optional.empty();
        if (!excludedFromActiveForTests(owner.id())) return Optional.of(owner);
        // The raw formula index keeps the original owner, so a hidden official
        // definition can shadow an active core substance with the same formula.
        for (Substance candidate : sorted())
            if (key.equals(normalizeFormula(candidate.formula()))) return Optional.of(candidate);
        return Optional.empty();
    }

    public static Collection<Substance> all()
    {
        if (activeExclusionForTests == null) return List.copyOf(BY_ID.values());
        List<Substance> active = new ArrayList<>(BY_ID.size());
        for (Substance substance : BY_ID.values())
            if (!excludedFromActiveForTests(substance.id())) active.add(substance);
        return List.copyOf(active);
    }

    public static List<Substance> sorted()
    {
        var list = new ArrayList<>(all());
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
        // V14-02/03 wiring: install the elemental substances for the 60 elements
        // first; the hand-written substance JSON below then wins any id/formula
        // collision.
        ElementSubstances.registerBuiltin();
        loadFromModResources();
        loadFromConfig();
    }

    private static void loadFromModResources()
    {
        Path dir = null;
        try
        {
            ModList modList = ModList.get();
            if (modList != null)
            {
                var info = modList.getModFileById(ChemicalMod.MODID);
                if (info != null && info.getFile() != null)
                    dir = info.getFile().findResource("data", "chemical", "substances");
            }
        }
        catch (RuntimeException | LinkageError e)
        {
            dir = null; // FML not initialised (headless tests/tools)
        }
        if (dir != null && Files.isDirectory(dir))
        {
            try (Stream<Path> files = Files.walk(dir))
            {
                files.filter(Files::isRegularFile)
                        .filter(p -> p.toString().endsWith(".json"))
                        .sorted()
                        .forEach(p -> loadFile(p, "mod data"));
            }
            catch (IOException e)
            {
                ChemicalMod.LOGGER.error("Failed to load built-in substances", e);
            }
            return;
        }
        loadClasspathSubstances();
    }

    /**
     * Headless fallback: when FML's {@link ModList} is not available (JUnit,
     * tools), read the same bundled files through the classpath. Forge's
     * {@code union:} URLs are handled by
     * {@link ElementRegistry#readClasspathDocuments(String, List)}.
     */
    private static void loadClasspathSubstances()
    {
        List<String> errors = new ArrayList<>();
        try
        {
            List<ElementRegistry.JsonDocument> documents =
                    ElementRegistry.readClasspathDocuments("data/chemical/substances", errors);
            for (String error : errors)
                ChemicalMod.LOGGER.error("Built-in substance data: {}", error);
            for (ElementRegistry.JsonDocument document : documents)
                loadText(document.json(), document.source(), "mod data");
        }
        catch (IOException e)
        {
            ChemicalMod.LOGGER.error("Failed to load built-in substances", e);
        }
    }

    private static void loadFromConfig()
    {
        Path config;
        try
        {
            config = FMLPaths.CONFIGDIR.get();
        }
        catch (RuntimeException | LinkageError e)
        {
            return; // FML not initialised (headless tests/tools): no config dir
        }
        if (config == null) return;
        Path dir = config.resolve("chemical").resolve("substances");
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
        String text;
        try
        {
            text = Files.readString(path);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad substance file {} ({})", path, source, e);
            return;
        }
        loadText(text, path.toString(), source);
    }

    private static void loadText(String text, String label, String source)
    {
        try
        {
            JsonElement root = JsonParser.parseString(text);
            JsonArray arr = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("substances");
            for (JsonElement el : arr)
            {
                try
                {
                    JsonObject object = el.getAsJsonObject();
                    Substance s = parseSubstance(object);
                    // P3: optional species data. Malformed optional fields reject
                    // the whole entry (logged below) instead of loading a partial,
                    // silently inconsistent species.
                    SpeciesExtras extras = DataSpeciesCatalog.parseExtras(object, s.formula());
                    register(s, extras);
                }
                catch (RuntimeException e)
                {
                    // one bad entry must not take the rest of the file down
                    ChemicalMod.LOGGER.error("Skipping bad substance entry in {}: {}", label, e.getMessage());
                }
            }
            ChemicalMod.LOGGER.info("Loaded {} substances from {}", arr.size(), label);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad substance file {} ({})", label, source, e);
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
    /**
     * Immutable snapshot of the registered substance table (ids, formula index
     * and P3 extras). Used by the content-pack loader transaction to restore the
     * previous state after a failed apply (ADR-001 D4/P1b).
     */
    public record Snapshot(Map<String, Substance> byId,
                           Map<String, Substance> byFormula,
                           Map<String, SpeciesExtras> extras,
                           boolean builtinLoaded)
    {
        public Snapshot
        {
            byId = Map.copyOf(byId);
            byFormula = Map.copyOf(byFormula);
            extras = Map.copyOf(extras);
        }
    }

    /** Captures the current substance table without touching caches or diagnostics. */
    public static synchronized Snapshot snapshot()
    {
        return new Snapshot(BY_ID, BY_FORMULA, EXTRAS, builtinLoaded);
    }

    /** Restores a snapshot taken by {@link #snapshot()} (rollback path only). */
    public static synchronized void restore(Snapshot snapshot)
    {
        if (snapshot == null) return;
        BY_ID.clear();
        BY_ID.putAll(snapshot.byId());
        BY_FORMULA.clear();
        BY_FORMULA.putAll(snapshot.byFormula());
        EXTRAS.clear();
        EXTRAS.putAll(snapshot.extras());
        builtinLoaded = snapshot.builtinLoaded();
    }

    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */
    public static synchronized void reload()
    {
        BY_ID.clear();
        DELETED.clear();
        com.chemical.chemistry.MissingReferences.clear();
        BY_FORMULA.clear();
        EXTRAS.clear();
        FALLBACKS.clear();
        CombustionHeatEstimator.clearCache();
        builtinLoaded = false;
        loadBuiltin();
    }
}
