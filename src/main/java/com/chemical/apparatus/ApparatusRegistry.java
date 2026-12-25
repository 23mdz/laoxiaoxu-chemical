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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Registry of laboratory apparatus types, fully data-driven. Built-ins live
 * in {@code assets/chemical/apparatus/*.json}; users can add or override via
 * {@code config/chemical/apparatus/*.json}; other mods can call
 * {@link #register(ApparatusType)}.
 *
 * <p>P1.3 adds the two-level model on top of the legacy table: every legacy
 * apparatus id is an alias to a family (and to a variant inside it). A family
 * is itself registered as an {@link ApparatusType} whose attributes are copied
 * from its first registered variant. {@link #get(String)} stays an exact lookup
 * so legacy gameplay behaviour is untouched; {@link #getOrAlias(String)} is the
 * family-facing lookup, while {@link #variantsOf(String)} still exposes the
 * legacy variant types.</p>
 *
 * <p>P3b-1 splits the table into two views. The <em>active</em> catalog is
 * {@link #TYPES}: lookups, families, variants, creative tabs and gameplay only
 * ever see it, and a content-pack deletion may remove an id from it. The
 * <em>registration</em> catalog is a separate append-only record of every type
 * loaded since the last reload; it is what {@link #registrationCatalog()} feeds
 * to the base-JAR Forge registration in {@code ChemicalMod}, so a disabled or
 * deleted apparatus definition never loses its item/block registration and old
 * saves keep loading. In the default state the two catalogs contain the same
 * 107 bundled types (99 variants + 8 family-only ids, 71 of them non-family
 * legacy variants) and all of them stay active and visible.</p>
 *
 * <p>P3b-2 adds the active-view exclusion hook
 * ({@link #setActiveExclusionForTests(Predicate)}). P3b-5a installs it from
 * the administrative control plane ({@code disabled_packs:
 * ["chemical_official"]}) through {@code ApparatusActiveFilter}, and the
 * internal test seam installs it directly; it is never read from a command or
 * network message and is null by default (everything active). When installed,
 * matching ids disappear from every active lookup, family/variant view and
 * sorted listing, while {@code REGISTRATION}, the family/alias metadata and
 * every Forge registration stay complete. Visible entry points (creative tab,
 * JEI, commands, route advice) use {@link ApparatusVisibility} to hide the
 * same ids.</p>
 */
public final class ApparatusRegistry
{
    private static final Map<String, ApparatusType> TYPES = new HashMap<>();
    /**
     * Every type ever registered since the last {@link #clearTables()} /
     * {@link #reload()}, including types deactivated by a content-pack deletion.
     * Never touched by {@link #remove(String)}; this is the registration shell.
     */
    private static final Map<String, ApparatusType> REGISTRATION = new LinkedHashMap<>();
    /** family id -> legacy variant ids, in families.json order. */
    private static final Map<String, List<String>> FAMILY_VARIANTS = new LinkedHashMap<>();
    /** legacy apparatus id -> family + variant, from aliases.json. */
    private static final Map<String, Alias> ALIASES = new LinkedHashMap<>();
    private static volatile boolean builtinLoaded = false;
    /**
     * P3b-2/P3b-5a active-view exclusion: non-null hides matching ids from the
     * active view only. Installed from the administrative control plane or the
     * internal test seam; null by default.
     */
    private static volatile Predicate<String> activeExclusionForTests;

    /** One row of aliases.json: the legacy id is {@code variant} of {@code family}. */
    public record Alias(String family, String variant)
    {
    }

    /** Family / alias tables are not apparatus lists and get their own loaders. */
    private static final String FAMILIES_FILE = "families.json";
    private static final String ALIASES_FILE = "aliases.json";

    private ApparatusRegistry()
    {
    }

    public static synchronized void register(ApparatusType t)
    {
        TYPES.put(t.id(), t);
        REGISTRATION.put(t.id(), t);
    }

    /**
     * Installs (or clears, with {@code null}) the active-view exclusion
     * predicate. The predicate receives an apparatus id and returns true when
     * that id must be hidden from lookups, families, variants and sorted
     * listings. The registration shell, family metadata and aliases are never
     * touched, and the port table is rebuilt so derived state follows the
     * active view. Default (null) keeps every type active.
     */
    public static synchronized void setActiveExclusionForTests(Predicate<String> exclusion)
    {
        activeExclusionForTests = exclusion;
        PortRegistry.rebuildFromApparatus();
    }

    /** True when an active-view exclusion is installed (control plane or test seam). */
    public static boolean hasActiveExclusionForTests()
    {
        return activeExclusionForTests != null;
    }

    /** True when an apparatus id has a Forge registration shell (loaded at least once). */
    public static synchronized boolean hasRegistrationShell(String id)
    {
        return id != null && REGISTRATION.containsKey(id);
    }

    private static boolean excludedFromActiveForTests(String id)
    {
        Predicate<String> exclusion = activeExclusionForTests;
        return exclusion != null && exclusion.test(id);
    }

    private static ApparatusType activeType(String id)
    {
        if (id == null || id.isEmpty()) return null;
        ApparatusType type = TYPES.get(id);
        return type != null && !excludedFromActiveForTests(id) ? type : null;
    }

    private static List<ApparatusType> activeValues()
    {
        List<ApparatusType> out = new ArrayList<>(TYPES.size());
        for (ApparatusType type : TYPES.values())
            if (!excludedFromActiveForTests(type.id())) out.add(type);
        return out;
    }

    /**
     * Deletes a registered apparatus from the active catalog (content pack /
     * disable list). The registration catalog keeps the type, because Forge
     * items/blocks cannot be unregistered and old saves must still resolve.
     */
    public static synchronized void remove(String id)
    {
        TYPES.remove(id);
        com.chemical.apparatus.PortRegistry.rebuildFromApparatus();
    }

    /**
     * Immutable snapshot of the apparatus tables (types, families, aliases, the
     * registration shell and the load flag), used by the content-pack transaction rollback
     * (ADR-001 D4/P1b).
     */
    public record Snapshot(Map<String, ApparatusType> types,
                           Map<String, List<String>> familyVariants,
                           Map<String, Alias> aliases,
                           Map<String, ApparatusType> registered,
                           boolean builtinLoaded)
    {
        public Snapshot
        {
            types = Map.copyOf(types);
            Map<String, List<String>> families = new LinkedHashMap<>();
            if (familyVariants != null)
                for (Map.Entry<String, List<String>> entry : familyVariants.entrySet())
                    families.put(entry.getKey(), List.copyOf(entry.getValue()));
            familyVariants = Collections.unmodifiableMap(families);
            aliases = Map.copyOf(aliases);
            registered = registered == null ? Map.of() : Map.copyOf(registered);
        }
    }

    /** Captures the current apparatus tables. */
    public static synchronized Snapshot snapshot()
    {
        return new Snapshot(TYPES, FAMILY_VARIANTS, ALIASES, REGISTRATION, builtinLoaded);
    }

    /** Restores a snapshot taken by {@link #snapshot()} and rebuilds the port view. */
    public static synchronized void restore(Snapshot snapshot)
    {
        if (snapshot == null) return;
        TYPES.clear();
        TYPES.putAll(snapshot.types());
        FAMILY_VARIANTS.clear();
        for (Map.Entry<String, List<String>> entry : snapshot.familyVariants().entrySet())
            FAMILY_VARIANTS.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        ALIASES.clear();
        ALIASES.putAll(snapshot.aliases());
        REGISTRATION.clear();
        REGISTRATION.putAll(snapshot.registered());
        builtinLoaded = snapshot.builtinLoaded();
        PortRegistry.rebuildFromApparatus();
    }

    /** Reloads the apparatus table from disk (blocks/items stay frozen). */
    public static synchronized void reload()
    {
        clearTables();
        builtinLoaded = false;
        loadBuiltin();
        com.chemical.apparatus.PortRegistry.rebuildFromApparatus();
    }

    /** Clears every apparatus table so a reload / the pure unit test starts empty. */
    static synchronized void clearTables()
    {
        TYPES.clear();
        REGISTRATION.clear();
        FAMILY_VARIANTS.clear();
        ALIASES.clear();
    }

    /**
     * Looks up an exact apparatus id. Legacy ids remain registered during the
     * P1 transition, so this deliberately does NOT alias-resolve: gameplay
     * behaviour (drop funnel, multi-neck flask, ...) must stay intact until the
     * variant layer replaces it. Use {@link #getOrAlias(String)} for the
     * family-facing lookup.
     */
    public static Optional<ApparatusType> get(String id)
    {
        return Optional.ofNullable(activeType(id));
    }

    /**
     * Family-facing lookup: a legacy alias from aliases.json wins and resolves
     * to the family that absorbed the id; anything else is an exact id lookup.
     * This is the path old NBT uses after the legacy ids are eventually removed.
     */
    public static Optional<ApparatusType> getOrAlias(String id)
    {
        if (id == null || id.isEmpty()) return Optional.empty();
        Alias alias = ALIASES.get(id);
        if (alias != null)
        {
            ApparatusType family = activeType(alias.family());
            if (family != null) return Optional.of(family);
        }
        return get(id);
    }

    public static ApparatusType getOrThrow(String id)
    {
        return get(id).orElseThrow(() -> new IllegalArgumentException("unknown apparatus: " + id));
    }

    /**
     * Variant-aware lookup used by the P1.4 item / block-entity plumbing: an
     * exact legacy {@code variant} wins, so its shape, flags and behaviours
     * apply; otherwise {@code apparatusId} resolves exactly as before (the
     * family type for a family id, the exact legacy type for a legacy id).
     *
     * <p>A stack or block entity without the {@code apparatus_variant} tag
     * therefore keeps the behaviour it always had, and a removed variant falls
     * back to its family instead of breaking the item.</p>
     */
    public static ApparatusType resolve(String apparatusId, String variant)
    {
        if (variant != null && !variant.isEmpty())
        {
            ApparatusType exact = activeType(variant);
            if (exact != null) return exact;
        }
        return getOrFallback(apparatusId);
    }

    private static final Set<String> WARNED_UNKNOWN = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Legacy / data-pack-removed apparatus ids inside item NBT resolve to a
     * plain beaker so tooltips and item rendering never throw. This is a
     * gameplay path, so it keeps the exact id: a legacy type must not be
     * replaced by its family here (drop funnel / multi-neck flags live on the
     * legacy type).
     */
    public static ApparatusType getOrFallback(String id)
    {
        boolean hasId = id != null && !id.isEmpty();
        Optional<ApparatusType> known = hasId ? get(id) : Optional.empty();
        if (known.isPresent()) return known.get();
        if (hasId && WARNED_UNKNOWN.add(id))
            com.chemical.ChemicalMod.LOGGER.warn("Unknown apparatus '{}' in item data - using a fallback", id);
        // P3b-1: an empty active table (all definitions disabled/deleted) used to
        // throw. Prefer the bundled beaker from the registration shell, then a
        // deterministic first active/registered type, then a fixed placeholder.
        ApparatusType fallback = fallbackFromActive();
        if (fallback != null) return fallback;
        fallback = fallbackFrom(REGISTRATION);
        return fallback != null ? fallback : PLACEHOLDER;
    }

    /** Stable placeholder used only when no apparatus type is known at all. */
    public static final String PLACEHOLDER_ID = "__placeholder";
    /** Never-null neutral type for UI/rendering when the registries are empty. */
    public static final ApparatusType PLACEHOLDER = new ApparatusType(
            PLACEHOLDER_ID, "Unknown Apparatus", "未知器材", "tube", 0, List.of(), List.of(),
            0xFF9A9A9A, "unknown apparatus placeholder", 1.0, PortType.GROUND_JOINT, List.of());

    /** Beaker first, then the lexicographically smallest id (never HashMap order). */
    private static ApparatusType fallbackFrom(Map<String, ApparatusType> types)
    {
        ApparatusType beaker = types.get("beaker");
        if (beaker != null) return beaker;
        ApparatusType first = null;
        for (ApparatusType type : types.values())
            if (first == null || type.id().compareTo(first.id()) < 0) first = type;
        return first;
    }

    /** Active-view fallback: beaker first, then the lexicographically smallest active id. */
    private static ApparatusType fallbackFromActive()
    {
        ApparatusType beaker = activeType("beaker");
        if (beaker != null) return beaker;
        ApparatusType first = null;
        for (ApparatusType type : TYPES.values())
        {
            if (excludedFromActiveForTests(type.id())) continue;
            if (first == null || type.id().compareTo(first.id()) < 0) first = type;
        }
        return first;
    }

    /**
     * Family id owning {@code id}: a family id maps to itself, a legacy variant
     * id maps through aliases.json, a user-defined apparatus has no family.
     */
    public static Optional<String> familyOf(String id)
    {
        if (id == null || id.isEmpty()) return Optional.empty();
        if (FAMILY_VARIANTS.containsKey(id)) return Optional.of(id);
        Alias alias = ALIASES.get(id);
        if (alias != null) return Optional.of(alias.family());
        return Optional.empty();
    }

    /**
     * The legacy variant types of {@code family}, in families.json order.
     * Unknown families yield an empty list; variants removed by a content pack
     * are skipped.
     */
    public static List<ApparatusType> variantsOf(String family)
    {
        if (family == null || family.isEmpty()) return List.of();
        List<String> ids = FAMILY_VARIANTS.get(family);
        if (ids == null || ids.isEmpty()) return List.of();
        List<ApparatusType> out = new ArrayList<>(ids.size());
        for (String id : ids)
        {
            ApparatusType type = activeType(id);
            if (type != null) out.add(type);
        }
        return List.copyOf(out);
    }

    /**
     * P1.5d: behaviour id of an apparatus reference when only "which variant is
     * this" matters. A family id stands for its first (base) variant, so a
     * family stack without an explicit {@code apparatus_variant} tag behaves
     * like the legacy base item it replaced (e.g. {@code gauge -> thermometer}).
     * A legacy variant id or a non-family id resolves to itself.
     */
    public static String baseVariantOf(String id)
    {
        if (id == null || id.isEmpty()) return "";
        List<String> variants = FAMILY_VARIANTS.get(id);
        return variants == null || variants.isEmpty() ? id : variants.get(0);
    }

    /**
     * True when {@code mountedId} names the same variant as {@code wantedId}.
     * A bare family id matches its base variant (a {@code gauge} attachment is
     * a thermometer), while a different variant of the family ({@code
     * hydrometer}) does not. Used by the attachment checks so saved exact
     * legacy ids and new family ids keep behaving the same after the P1.5d
     * recipe migration.
     */
    public static boolean sameVariant(String mountedId, String wantedId)
    {
        String mounted = baseVariantOf(mountedId);
        return !mounted.isEmpty() && mounted.equals(baseVariantOf(wantedId));
    }

    /** All registered family types, in families.json order. */
    public static List<ApparatusType> families()
    {
        List<ApparatusType> out = new ArrayList<>(FAMILY_VARIANTS.size());
        for (String family : FAMILY_VARIANTS.keySet())
        {
            ApparatusType type = activeType(family);
            if (type != null) out.add(type);
        }
        return List.copyOf(out);
    }

    public static Collection<ApparatusType> all()
    {
        return List.copyOf(activeValues());
    }

    public static List<ApparatusType> sorted()
    {
        var list = activeValues();
        list.sort(Comparator.comparing(ApparatusType::id));
        return list;
    }

    /**
     * P3b-1 Forge-registration view: every type loaded since the last reload,
     * including types a content pack removed from the active catalog. Sorted by
     * id so the registration order matches the former {@code sorted()} loop.
     * By default this is the same 107 bundled types as the active catalog, and
     * every one of them is active and visible.
     */
    public static synchronized List<ApparatusType> registrationCatalog()
    {
        var list = new ArrayList<>(REGISTRATION.values());
        list.sort(Comparator.comparing(ApparatusType::id));
        return List.copyOf(list);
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
                loadDirectory(dir, "mod assets");
                // Families are built on top of the legacy types, aliases on top
                // of the family ids; both run before the config pass below, so
                // config files still override the resulting types.
                loadFamilies(dir.resolve(FAMILIES_FILE));
                loadAliases(dir.resolve(ALIASES_FILE));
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
        try
        {
            loadDirectory(dir, "config");
        }
        catch (IOException e)
        {
            ChemicalMod.LOGGER.error("Failed to load config apparatus", e);
        }
    }

    /** Loads every apparatus document under {@code dir}, skipping the family tables. */
    private static void loadDirectory(Path dir, String source) throws IOException
    {
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".json"))
                    .filter(p -> !isFamilyDataFile(p))
                    .sorted()
                    .forEach(p -> loadFile(p, source));
        }
    }

    private static boolean isFamilyDataFile(Path path)
    {
        String name = path.getFileName().toString();
        return name.equals(FAMILIES_FILE) || name.equals(ALIASES_FILE);
    }

    private static void loadFile(Path path, String source)
    {
        // The generic loader only accepts apparatus lists; families.json and
        // aliases.json have their own schema and are read by the loaders below.
        if (isFamilyDataFile(path)) return;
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

    private static void loadFamilies(Path path)
    {
        if (!Files.isRegularFile(path)) return;
        try
        {
            JsonObject root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if (!root.has("families")) return;
            loadFamilies(root.getAsJsonArray("families"));
            ChemicalMod.LOGGER.info("Loaded {} apparatus families from {}", FAMILY_VARIANTS.size(), path);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad apparatus family file {}", path, e);
        }
    }

    /**
     * Registers one {@link ApparatusType} per family: id = family id, attributes
     * copied from the family's first registered variant, names from the
     * {@code name_en} / {@code name_zh} fields of families.json. Older data packs
     * that omit the names keep the derived English name ({@code snake_case ->
     * Title Case}) and the first variant's Chinese name. A family whose variants
     * are all missing is skipped with a warning.
     *
     * <p>Package-private so the pure unit test can drive the same code without
     * booting Minecraft.</p>
     */
    static synchronized void loadFamilies(JsonArray families)
    {
        if (families == null) return;
        for (JsonElement el : families)
        {
            if (el.isJsonObject()) applyFamily(el.getAsJsonObject());
        }
    }

    private static void applyFamily(JsonObject o)
    {
        if (!o.has("id")) return;
        String familyId = o.get("id").getAsString();
        if (familyId.isBlank()) return;
        List<String> variants = new ArrayList<>();
        if (o.has("variants"))
            o.getAsJsonArray("variants").forEach(v -> variants.add(v.getAsString()));
        ApparatusType template = null;
        for (String variant : variants)
        {
            template = TYPES.get(variant);
            if (template != null) break;
        }
        if (template == null)
        {
            ChemicalMod.LOGGER.warn("Apparatus family '{}' has no registered variant - skipped", familyId);
            return;
        }
        // P1.7: the player-facing bilingual names live in families.json; data
        // that predates them keeps the old derived names.
        String nameEn = textOrEmpty(o, "name_en");
        if (nameEn.isEmpty()) nameEn = displayName(familyId);
        String nameZh = textOrEmpty(o, "name_zh");
        if (nameZh.isEmpty()) nameZh = template.nameZh();
        register(new ApparatusType(familyId, nameEn, nameZh,
                template.shape(), template.capacity(), template.capacities(), template.flags(),
                template.color(), template.prompt(), template.condensingEfficiency(),
                template.portType(), template.behaviors()));
        FAMILY_VARIANTS.put(familyId, List.copyOf(variants));
    }

    /** A non-blank string field, or {@code ""} when it is absent / not a string. */
    private static String textOrEmpty(JsonObject o, String key)
    {
        JsonElement el = o.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) return "";
        return el.getAsString().trim();
    }

    /** {@code test_tube -> Test Tube}; mirror of the legacy {@code name_en} style. */
    private static String displayName(String id)
    {
        StringBuilder out = new StringBuilder(id.length());
        for (String part : id.split("_"))
        {
            if (part.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return out.toString();
    }

    private static void loadAliases(Path path)
    {
        if (!Files.isRegularFile(path)) return;
        try
        {
            JsonObject root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if (!root.has("aliases")) return;
            loadAliases(root.getAsJsonObject("aliases"));
            ChemicalMod.LOGGER.info("Loaded {} apparatus aliases from {}", ALIASES.size(), path);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad apparatus alias file {}", path, e);
        }
    }

    /**
     * Reads the legacy id -> family/variant table.
     *
     * <p>Package-private so the pure unit test can drive the same code without
     * booting Minecraft.</p>
     */
    static synchronized void loadAliases(JsonObject aliases)
    {
        if (aliases == null) return;
        for (Map.Entry<String, JsonElement> entry : aliases.entrySet())
        {
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject o = entry.getValue().getAsJsonObject();
            String family = o.has("family") ? o.get("family").getAsString() : entry.getKey();
            String variant = o.has("variant") ? o.get("variant").getAsString() : entry.getKey();
            ALIASES.put(entry.getKey(), new Alias(family, variant));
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
