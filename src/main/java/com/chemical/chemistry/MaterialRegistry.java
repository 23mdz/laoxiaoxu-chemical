package com.chemical.chemistry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * V2.1 material table for vessels and equipment, fully data-driven. Every
 * apparatus resolves to a shell material that carries its pressure rating,
 * thermal conductivity, transparency, construction blocks and failure mode
 * (shatter / deform), which drive the material-aware blast in
 * {@link ExplosionSafety} and later the heat model.
 *
 * <p>The table lives in {@code data/chemical/apparatus/materials.json} on the
 * classpath and is read lazily, in the same spirit as {@link InfectionRules}
 * and {@link HazardRegistry}. Loading is deliberately tolerant: a missing or
 * corrupt document keeps the built-in glass defaults and the game keeps
 * running instead of crashing on a bad data pack.</p>
 *
 * <p>Nothing in this class touches Minecraft, so the pressure thresholds, the
 * default mapping and the failure modes can be asserted in a plain JUnit JVM.</p>
 *
 * <p><strong>Problem:</strong> every apparatus shell must resolve to one
 * reviewable material row (pressure rating, conductivity, transparency,
 * construction blocks, failure mode) instead of per-block Java constants.</p>
 *
 * <p><strong>Invariants:</strong> an unknown apparatus or material falls back to
 * {@link #DEFAULT_MATERIAL} (glass), never to null; documented values are
 * clamped/validated at construction; the public table is replaced as one
 * immutable snapshot on reload; a missing/corrupt document keeps the built-in
 * glass defaults and never crashes the game. <strong>Mutable state:</strong>
 * only the private static loaded snapshot and lazy-load flag.</p>
 *
 * <p><strong>Callers:</strong> {@link VesselBlockEntity} (shell resolution and
 * heat-loss factor), {@link ExplosionSafety} (pressure gate and blast radius by
 * material) and {@code ReactionEngine} (material-aware heat loss); JUnit asserts
 * the table and the fallbacks headless.</p>
 */
public final class MaterialRegistry
{
    /** Classpath location of the bundled material table. */
    public static final String RESOURCE = "data/chemical/apparatus/materials.json";

    /** Material every apparatus without an explicit mapping resolves to. */
    public static final String DEFAULT_MATERIAL_ID = "glass";
    /** Standard atmospheric pressure, kPa: the reference for gauge overpressure. */
    public static final double AMBIENT_PRESSURE_KPA = 101.325;

    /** Failure mode ids used by the data file. */
    public static final String FAILURE_SHATTER = "shatter";
    public static final String FAILURE_DEFORM = "deform";

    // V2.2 environmental heat-loss multipliers of the shell material. Glass is
    // the reference; these are gameplay approximations of the conductivity
    // column, not the W/(m K) value itself.
    /** V2.2: glass reference, the factor every unknown material falls back to. */
    public static final double GLASS_HEAT_LOSS_FACTOR = 1.0;
    /** V2.2: steel shell drains heat ~1.8x faster than glass. */
    public static final double STEEL_HEAT_LOSS_FACTOR = 1.8;
    /** V2.2: low-conductivity teflon keeps the vessel warm longer (0.9x). */
    public static final double TEFLON_HEAT_LOSS_FACTOR = 0.9;
    /** V2.2: ceramic sits between glass and steel (1.1x). */
    public static final double CERAMIC_HEAT_LOSS_FACTOR = 1.1;

    /** In-code copy of the glass row, used when no data file can be loaded. */
    public static final Material DEFAULT_MATERIAL = new Material(DEFAULT_MATERIAL_ID,
            100.0, 1.0, true, List.of("glass"), FailureMode.SHATTER);

    /** How a shell fails: it either shatters (glass / ceramic) or deforms (steel / teflon). */
    public enum FailureMode
    {
        SHATTER(FAILURE_SHATTER),
        DEFORM(FAILURE_DEFORM);

        private final String id;

        FailureMode(String id)
        {
            this.id = id;
        }

        public String id()
        {
            return id;
        }

        /** Case-insensitive lookup; anything unknown (null / typo) means SHATTER. */
        public static FailureMode byId(String id)
        {
            if (id == null) return SHATTER;
            String normalized = id.trim().toLowerCase(Locale.ROOT);
            for (FailureMode mode : values())
                if (mode.id.equals(normalized)) return mode;
            return SHATTER;
        }
    }

    /**
     * One shell material row.
     *
     * @param id                     material id (data key, lower case)
     * @param maxPressureDifferenceKpa largest gauge pressure difference the shell
     *                               survives, kPa
     * @param conductivityWMk        thermal conductivity, W/(m K)
     * @param transparent            optical flag for the renderer / UI
     * @param blocks                 construction block ids
     * @param failure                blast failure presentation
     */
    public record Material(String id, double maxPressureDifferenceKpa, double conductivityWMk,
                           boolean transparent, List<String> blocks, FailureMode failure)
    {
        public Material
        {
            id = normalizeId(id);
            if (id == null) id = DEFAULT_MATERIAL_ID;
            maxPressureDifferenceKpa = Double.isFinite(maxPressureDifferenceKpa)
                    ? Math.max(0.0, maxPressureDifferenceKpa) : 0.0;
            conductivityWMk = Double.isFinite(conductivityWMk)
                    ? Math.max(0.0, conductivityWMk) : 0.0;
            blocks = blocks == null ? List.of() : List.copyOf(blocks);
            if (failure == null) failure = FailureMode.SHATTER;
        }
    }

    private record Snapshot(String defaultMaterialId, Map<String, Material> materials,
                            Map<String, String> apparatusMaterials)
    {
    }

    private static final Snapshot EMPTY = new Snapshot(DEFAULT_MATERIAL_ID, Map.of(), Map.of());
    private static volatile Snapshot snapshot = EMPTY;
    private static volatile boolean loaded = false;

    private MaterialRegistry()
    {
    }

    // --------------------------------------------------------------- loading ----

    /** Loads the bundled table once; missing / corrupt data keeps the glass defaults. */
    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        String json = readResource(RESOURCE);
        if (json == null)
        {
            warn("Material data {} is missing; every apparatus stays glass", RESOURCE);
            return;
        }
        applyJson(json, RESOURCE);
    }

    /** Clears the cache and reloads {@code data/chemical/apparatus/materials.json}. */
    public static synchronized void reload()
    {
        loaded = false;
        snapshot = EMPTY;
        loadBuiltin();
    }

    /**
     * Replaces the in-memory table from a JSON document (data packs / tests).
     *
     * @return true when the document was accepted; false when it was corrupt,
     *         in which case the previous table is kept unchanged
     */
    public static synchronized boolean applyJson(String json, String where)
    {
        if (json == null)
        {
            warn("Material data {} is missing", where);
            return false;
        }
        try
        {
            snapshot = parse(json, where);
            loaded = true;
            return true;
        }
        catch (RuntimeException e)
        {
            error("Bad material data " + where + "; keeping the previous table", e);
            return false;
        }
    }

    // ------------------------------------------------------------- lookups ----

    private static Snapshot table()
    {
        if (!loaded) loadBuiltin();
        return snapshot;
    }

    /** Every loaded material row, keyed by id, in data order. */
    public static Map<String, Material> materials()
    {
        return table().materials();
    }

    /** Apparatus id -> material id mapping from the data file. */
    public static Map<String, String> apparatusMaterials()
    {
        return table().apparatusMaterials();
    }

    /** Material unknown apparatuses resolve to (from the data file, default glass). */
    public static String defaultMaterialId()
    {
        return table().defaultMaterialId();
    }

    /**
     * Material of an apparatus. Unknown / empty / null ids fall back to the
     * table default (glass), so a legacy or removed apparatus id never breaks a
     * vessel.
     */
    public static Material materialFor(String apparatusId)
    {
        Snapshot current = table();
        String apparatus = normalizeId(apparatusId);
        String materialId = apparatus == null ? current.defaultMaterialId()
                : current.apparatusMaterials().getOrDefault(apparatus, current.defaultMaterialId());
        Material material = current.materials().get(materialId);
        return material == null ? DEFAULT_MATERIAL : material;
    }

    /** Largest pressure difference the apparatus shell survives, kPa. */
    public static double maxPressureKpa(String apparatusId)
    {
        return materialFor(apparatusId).maxPressureDifferenceKpa();
    }

    /** Thermal conductivity of the apparatus shell, W/(m K). */
    public static double conductivity(String apparatusId)
    {
        return materialFor(apparatusId).conductivityWMk();
    }

    /**
     * V2.2: multiplier the vessel applies to its environmental heat loss for
     * the shell material of {@code apparatusId}. Glass is the reference (1.0);
     * steel (45 W/(m K)) loses heat 1.8x faster, ceramic (1.5) 1.1x and teflon
     * (0.25) keeps the vessel warm 0.9x. These are deliberate gameplay
     * approximations, not the conductivity column rebased: a data pack may
     * change conductivity without silently changing the feel of the thermal
     * model.
     *
     * <p>The P5.4 polymer-insulation block is a separate multiplier; the vessel
     * combines both and clamps the product to [0.25, 2.0]. Unknown / empty /
     * null apparatus ids resolve to glass like every other lookup, so legacy
     * vessels keep their old cooling behaviour.</p>
     */
    public static double heatLossFactor(String apparatusId)
    {
        return switch (materialFor(apparatusId).id())
        {
            case "steel" -> STEEL_HEAT_LOSS_FACTOR;
            case "teflon" -> TEFLON_HEAT_LOSS_FACTOR;
            case "ceramic" -> CERAMIC_HEAT_LOSS_FACTOR;
            default -> GLASS_HEAT_LOSS_FACTOR;
        };
    }

    /** Whether the apparatus shell is visually transparent. */
    public static boolean transparent(String apparatusId)
    {
        return materialFor(apparatusId).transparent();
    }

    /** Blast failure mode of the apparatus shell. */
    public static FailureMode failure(String apparatusId)
    {
        return materialFor(apparatusId).failure();
    }

    // ------------------------------------------------------- pressure rating ----

    /** Gauge pressure above the standard atmosphere, kPa (0 at / below ambient). */
    public static double overpressureKpa(double pressureKpa)
    {
        if (!Double.isFinite(pressureKpa)) return 0.0;
        return Math.max(0.0, pressureKpa - AMBIENT_PRESSURE_KPA);
    }

    /**
     * True when the shell of {@code apparatusId} fails under {@code pressureKpa}:
     * the gauge overpressure exceeds its pressure rating. Glass (100 kPa)
     * shatters just above 201 kPa absolute, ceramic (150) above 251, teflon
     * (500) above 601 and steel (1000) above 1101. At or below the rating the
     * shell holds, so the safety step keeps venting instead of detonating.
     */
    public static boolean failsUnderPressure(String apparatusId, double pressureKpa)
    {
        return overpressureKpa(pressureKpa) > maxPressureKpa(apparatusId);
    }

    // ---------------------------------------------------------------- parsing ----

    private static Snapshot parse(String json, String where)
    {
        JsonElement rootElement = JsonParser.parseString(json);
        if (rootElement == null || !rootElement.isJsonObject())
            throw new IllegalArgumentException(where + ": root must be an object");
        JsonObject root = rootElement.getAsJsonObject();
        if (!root.has("materials") || !root.get("materials").isJsonObject())
            throw new IllegalArgumentException(where + ": missing materials object");

        Map<String, Material> materials = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("materials").entrySet())
        {
            if (!entry.getValue().isJsonObject())
            {
                warn("{}: ignoring material '{}' (not an object)", where, entry.getKey());
                continue;
            }
            try
            {
                Material material = parseMaterial(entry.getKey(), entry.getValue().getAsJsonObject());
                materials.put(material.id(), material);
            }
            catch (RuntimeException e)
            {
                warn("{}: ignoring material '{}': {}", where, entry.getKey(), e.getMessage());
            }
        }
        if (materials.isEmpty())
            throw new IllegalArgumentException(where + ": no usable material row");

        String defaultId = normalizeId(string(root, "default"));
        if (defaultId == null || !materials.containsKey(defaultId))
        {
            if (defaultId != null) warn("{}: default material '{}' is not defined", where, defaultId);
            defaultId = materials.containsKey(DEFAULT_MATERIAL_ID)
                    ? DEFAULT_MATERIAL_ID : materials.keySet().iterator().next();
        }

        Map<String, String> apparatusMaterials = new LinkedHashMap<>();
        JsonObject mapping = object(root, "apparatus");
        if (mapping != null)
        {
            for (Map.Entry<String, JsonElement> entry : mapping.entrySet())
            {
                String apparatus = normalizeId(entry.getKey());
                String materialId = entry.getValue().isJsonPrimitive()
                        ? normalizeId(entry.getValue().getAsString()) : null;
                if (apparatus == null || materialId == null || !materials.containsKey(materialId))
                {
                    warn("{}: ignoring apparatus mapping '{}'", where, entry.getKey());
                    continue;
                }
                apparatusMaterials.put(apparatus, materialId);
            }
        }
        return new Snapshot(defaultId, Collections.unmodifiableMap(materials),
                Collections.unmodifiableMap(apparatusMaterials));
    }

    private static Material parseMaterial(String fallbackId, JsonObject row)
    {
        String id = normalizeId(string(row, "id"));
        if (id == null) id = normalizeId(fallbackId);
        if (id == null) throw new IllegalArgumentException("material id is blank");
        double maxPressure = number(row, "max_pressure_difference_kpa",
                DEFAULT_MATERIAL.maxPressureDifferenceKpa());
        double conductivity = number(row, "conductivity_w_mk", DEFAULT_MATERIAL.conductivityWMk());
        boolean transparent = bool(row, "transparent", DEFAULT_MATERIAL.transparent());
        List<String> blocks = stringList(row, "blocks");
        FailureMode failure = FailureMode.byId(string(row, "failure"));
        return new Material(id, maxPressure, conductivity, transparent, blocks, failure);
    }

    private static String readResource(String path)
    {
        try (InputStream stream = MaterialRegistry.class.getClassLoader().getResourceAsStream(path))
        {
            if (stream == null) return null;
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            error("Could not read " + path, e);
            return null;
        }
    }

    private static JsonObject object(JsonObject parent, String key)
    {
        if (parent == null) return null;
        JsonElement element = parent.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String string(JsonObject object, String key)
    {
        if (object == null) return null;
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) return null;
        return element.getAsString();
    }

    private static double number(JsonObject object, String key, double fallback)
    {
        if (object == null) return fallback;
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber()) return fallback;
        double value = element.getAsDouble();
        return Double.isFinite(value) ? value : fallback;
    }

    private static boolean bool(JsonObject object, String key, boolean fallback)
    {
        if (object == null) return fallback;
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isBoolean()) return fallback;
        return element.getAsBoolean();
    }

    private static List<String> stringList(JsonObject object, String key)
    {
        if (object == null) return List.of();
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonArray()) return List.of();
        List<String> out = new ArrayList<>();
        for (JsonElement item : element.getAsJsonArray())
        {
            if (!item.isJsonPrimitive()) continue;
            String value = normalizeId(item.getAsString());
            if (value != null && !out.contains(value)) out.add(value);
        }
        return List.copyOf(out);
    }

    /** Trims and lower-cases an id; blank / null becomes null. */
    private static String normalizeId(String value)
    {
        if (value == null) return null;
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return normalized.isEmpty() ? null : normalized;
    }

    /**
     * Logs through the mod logger when Forge is up; stays silent in the
     * pure-JUnit environment so the table remains testable.
     */
    private static void warn(String message, Object... args)
    {
        try
        {
            com.chemical.ChemicalMod.LOGGER.warn(message, args);
        }
        catch (Throwable ignored)
        {
            // Pure-JUnit runs have no Forge logger; tolerance is the point.
        }
    }

    private static void error(String message, Throwable error)
    {
        try
        {
            com.chemical.ChemicalMod.LOGGER.error(message, error);
        }
        catch (Throwable ignored)
        {
            // Pure-JUnit runs have no Forge logger; tolerance is the point.
        }
    }
}
