package com.chemical.chemistry;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * V14-01 mineral catalogue: the four P3.7 ore blocks and the raw / refined
 * mineral items of the survival resource chain, described by
 * {@code data/chemical/minerals/*.json} instead of Java-only declarations.
 *
 * <p>Each row carries the display key, the ore block (when the mineral has a
 * block form), the raw item, the final product item, the ore block drop
 * ({@code item} + {@code count}), a rarity tier and an optional per-chunk
 * density. The four ore rows reproduce the shipped loot tables (2 rock salt /
 * 1 limestone / 2 sulfur / 2 peat) and the old vein defaults (8 / 5 / 4 / 4).
 * V14 runtime wiring reads the loaded table from production code:
 * {@code ChemicalRegistries} registers the ore blocks from
 * {@link #chemicalOres()}, {@link #densityOf} feeds
 * {@code WorldgenResourceConfig.veinCount}, and {@link #dropForOreBlock} feeds
 * the ore block drop override. The shipped loot tables and worldgen JSON stay
 * in place as fallback/consistency references.</p>
 *
 * <p><strong>Problem:</strong> the P3.7 minerals lived only in block code,
 * loot tables and the Forge config; there was no reviewable data row to
 * extend.</p>
 *
 * <p><strong>Invariants:</strong> ids are unique and match lower-case
 * {@code [a-z0-9_]+}; every row has id, display key, raw item, product and
 * rarity; an ore row has both an ore block and a drop; the loaded table is an
 * immutable snapshot; loading never throws (bad rows are reported as
 * errors/warnings and skipped); unknown item/block/lang references are
 * warnings, never fatal.</p>
 *
 * <p><strong>Mutable state:</strong> only the private static loaded snapshot
 * and lazy-load flag. The class touches no Minecraft class, so the catalogue
 * and its validation run in a plain JUnit JVM.</p>
 *
 * <p><strong>Callers:</strong> production ({@code ChemicalRegistries},
 * {@code WorldgenResourceConfig}, {@code MineralOreBlock}, {@code ChemicalMod}
 * and {@code MineralReloadListener}) plus JUnit.</p>
 */
public final class Minerals
{
    /** Classpath directory of the bundled mineral documents. */
    public static final String RESOURCE_ROOT = "data/chemical/minerals/";
    /** Index document listing every bundled mineral file, in load order. */
    public static final String INDEX_RESOURCE = RESOURCE_ROOT + "index.json";
    /** Accepted schema version of {@link #INDEX_RESOURCE}. */
    public static final int SCHEMA_VERSION = 1;

    /** Rarity tier of a mineral row. Unknown JSON values are rejected by the loader. */
    public enum Rarity
    {
        COMMON("common"),
        UNCOMMON("uncommon"),
        RARE("rare"),
        EPIC("epic");

        private final String id;

        Rarity(String id)
        {
            this.id = id;
        }

        public String id()
        {
            return id;
        }

        /** Case-insensitive lookup; {@code null} when the value is not a known tier. */
        @Nullable
        public static Rarity byId(@Nullable String id)
        {
            if (id == null) return null;
            String normalized = id.trim().toLowerCase(Locale.ROOT);
            for (Rarity rarity : values())
                if (rarity.id.equals(normalized)) return rarity;
            return null;
        }
    }

    /** What one ore block drops when broken. */
    public record Drop(String item, int count)
    {
        public Drop
        {
            if (item == null || item.isBlank())
                throw new IllegalArgumentException("drop item is required");
            if (count < 1)
                throw new IllegalArgumentException("drop count must be at least 1");
        }
    }

    /**
     * One mineral row.
     *
     * @param id         data key, lower-case {@code [a-z0-9_]+}
     * @param displayKey translation key of the mineral (an existing lang key)
     * @param oreBlock   namespaced block id, or {@code null} for a non-block mineral
     * @param rawItem    namespaced item id of the raw material
     * @param product    namespaced item id of the usable / final product
     * @param drop       ore block drop, or {@code null} for a non-block mineral
     * @param rarity     rarity tier
     * @param density    veins-per-chunk hint (0 when the row is not an ore)
     */
    public record Mineral(String id, String displayKey, @Nullable String oreBlock,
                          String rawItem, String product, @Nullable Drop drop,
                          Rarity rarity, int density)
    {
        public Mineral
        {
            if (id == null || id.isBlank())
                throw new IllegalArgumentException("mineral id is required");
            if (displayKey == null || displayKey.isBlank())
                throw new IllegalArgumentException("mineral display key is required");
            if (rawItem == null || rawItem.isBlank())
                throw new IllegalArgumentException("mineral raw item is required");
            if (product == null || product.isBlank())
                throw new IllegalArgumentException("mineral product is required");
            if (rarity == null)
                throw new IllegalArgumentException("mineral rarity is required");
            if ((oreBlock == null) != (drop == null))
                throw new IllegalArgumentException("ore_block and drop must be defined together");
            if (oreBlock == null && density != 0)
                throw new IllegalArgumentException("density requires an ore_block");
            if (density < 0)
                throw new IllegalArgumentException("density must not be negative");
        }

        /** True when this mineral has a mineable block form. */
        public boolean isOre()
        {
            return oreBlock != null;
        }
    }

    /**
     * Known ids used to turn unknown references into diagnostics. A
     * {@code null} set skips that check; an empty set makes every reference of
     * that kind unknown (useful in tests). Entry ids are namespaced, e.g.
     * {@code chemical:salt_ore}; display keys are checked against the lang key
     * set when one is supplied.
     */
    public record KnownReferences(@Nullable Set<String> blocks, @Nullable Set<String> items,
                                  @Nullable Set<String> langKeys)
    {
        /** No reference checks at all. */
        public static final KnownReferences NONE = new KnownReferences(null, null, null);

        public KnownReferences
        {
            blocks = blocks == null ? null : Set.copyOf(blocks);
            items = items == null ? null : Set.copyOf(items);
            langKeys = langKeys == null ? null : Set.copyOf(langKeys);
        }
    }

    /**
     * Result of one load: the accepted rows plus diagnostics. Structural
     * problems (missing / duplicate / invalid fields) are errors; unknown
     * references are warnings and keep the row. Loading never throws.
     */
    public record LoadResult(Map<String, Mineral> minerals, List<String> errors, List<String> warnings)
    {
        public LoadResult
        {
            minerals = minerals == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(minerals));
            errors = errors == null ? List.of() : List.copyOf(errors);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        /** True when no structural error was reported. */
        public boolean ok()
        {
            return errors.isEmpty();
        }
    }

    private static volatile LoadResult snapshot = new LoadResult(Map.of(), List.of(), List.of());
    private static volatile boolean loaded;

    private Minerals()
    {
    }

    /**
     * Loads the bundled {@code data/chemical/minerals} table once. Subsequent
     * calls return the loaded snapshot. Diagnostics are available from the
     * returned result and from {@link #errors()} / {@link #warnings()}.
     */
    public static synchronized LoadResult loadBuiltin()
    {
        return loadBuiltin(KnownReferences.NONE);
    }

    /**
     * Like {@link #loadBuiltin()} but checks references against the supplied
     * known ids. The first load decides which diagnostics are kept; use
     * {@link #reload(KnownReferences)} to re-read the resources.
     */
    public static synchronized LoadResult loadBuiltin(KnownReferences known)
    {
        if (!loaded)
        {
            loaded = true;
            snapshot = MineralsLoader.loadBundled(known == null ? KnownReferences.NONE : known);
        }
        return snapshot;
    }

    /** Clears the cached table and loads the bundled resources again. */
    public static synchronized LoadResult reload()
    {
        return reload(KnownReferences.NONE);
    }

    /**
     * Clears the cached table and loads the bundled resources again, checking
     * references against the supplied known ids (runtime reload uses the live
     * block/item registries).
     */
    public static synchronized LoadResult reload(KnownReferences known)
    {
        loaded = false;
        return loadBuiltin(known);
    }

    /**
     * Installs an already loaded table as the active snapshot. Used by tests
     * and by content-pack style overlays that have already run
     * {@link MineralsLoader}; the snapshot is immutable and replaces the
     * previous one atomically.
     */
    public static synchronized LoadResult install(LoadResult result)
    {
        Objects.requireNonNull(result, "result");
        snapshot = result;
        loaded = true;
        return snapshot;
    }

    private static LoadResult table()
    {
        if (!loaded) loadBuiltin();
        return snapshot;
    }

    /** Every accepted mineral row, keyed by id, in index order. */
    public static Map<String, Mineral> all()
    {
        return table().minerals();
    }

    /** Looks up a mineral by id; a {@code chemical:} prefix is accepted and ignored. */
    public static Optional<Mineral> byId(@Nullable String id)
    {
        if (id == null) return Optional.empty();
        String normalized = id.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("chemical:"))
            normalized = normalized.substring("chemical:".length());
        if (normalized.isEmpty()) return Optional.empty();
        return Optional.ofNullable(table().minerals().get(normalized));
    }

    /** Looks up the mineral owning an ore block; bare ids default to {@code chemical:}. */
    public static Optional<Mineral> byOreBlock(@Nullable String blockId)
    {
        if (blockId == null) return Optional.empty();
        String normalized = blockId.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) return Optional.empty();
        if (normalized.indexOf(':') < 0) normalized = "chemical:" + normalized;
        for (Mineral mineral : table().minerals().values())
            if (normalized.equals(mineral.oreBlock())) return Optional.of(mineral);
        return Optional.empty();
    }

    /** The rows that have an ore block, in index order. */
    public static List<Mineral> ores()
    {
        List<Mineral> ores = new ArrayList<>();
        for (Mineral mineral : table().minerals().values())
            if (mineral.isOre()) ores.add(mineral);
        return List.copyOf(ores);
    }

    /**
     * Ore rows whose block lives in the {@code chemical:} namespace, in index
     * order and unique by block id. This is the list the ore block/item
     * registration is built from; foreign-namespace rows cannot be registered
     * by this mod and are left out.
     */
    public static List<Mineral> chemicalOres()
    {
        List<Mineral> result = new ArrayList<>();
        Set<String> seenBlocks = new HashSet<>();
        for (Mineral mineral : ores())
        {
            if (!mineral.oreBlock().startsWith("chemical:")) continue;
            if (seenBlocks.add(mineral.oreBlock())) result.add(mineral);
        }
        return List.copyOf(result);
    }

    /** Veins-per-chunk of an ore row; 0 for unknown ids and non-ore rows. */
    public static int densityOf(@Nullable String id)
    {
        return byId(id).filter(Mineral::isOre).map(Mineral::density).orElse(0);
    }

    /** Drop of the mineral owning an ore block; bare ids default to {@code chemical:}. */
    public static Optional<Drop> dropForOreBlock(@Nullable String blockId)
    {
        return byOreBlock(blockId).map(Mineral::drop);
    }

    /** Structural errors from the last bundled load (empty when all rows were accepted). */
    public static List<String> errors()
    {
        return table().errors();
    }

    /** Reference warnings from the last bundled load (unknown refs keep their rows). */
    public static List<String> warnings()
    {
        return table().warnings();
    }
}
