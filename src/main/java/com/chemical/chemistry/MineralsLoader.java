package com.chemical.chemistry;

import com.chemical.chemistry.Minerals.Drop;
import com.chemical.chemistry.Minerals.KnownReferences;
import com.chemical.chemistry.Minerals.LoadResult;
import com.chemical.chemistry.Minerals.Mineral;
import com.chemical.chemistry.Minerals.Rarity;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * V14-01 tolerant loader and validator for
 * {@code data/chemical/minerals/*.json}.
 *
 * <p>{@code index.json} carries {@code "schema": 1} and an ordered
 * {@code "files"} list; each listed document is one mineral object:</p>
 *
 * <pre>
 * {
 *   "id": "salt_ore",                       // required, [a-z0-9_]+
 *   "display_key": "block.chemical.salt_ore", // required, existing lang key
 *   "ore_block": "chemical:salt_ore",       // optional; required with drop
 *   "raw_item": "chemical:rock_salt",       // required
 *   "product": "chemical:salt",             // required
 *   "drop": { "item": "chemical:rock_salt", "count": 2 }, // optional; required with ore_block
 *   "rarity": "common",                     // required: common|uncommon|rare|epic
 *   "density": 8                            // optional integer 0..64, ores only
 * }
 * </pre>
 *
 * <p>Structural problems (bad/nonexistent JSON, missing required fields,
 * duplicate ids, malformed references, mismatched id/fields) reject only the
 * offending document and are reported in {@link LoadResult#errors()}. Unknown
 * references (an item, block or lang key not present in the supplied
 * {@link KnownReferences}) are reported in {@link LoadResult#warnings()} and
 * the row is kept so a content pack can ship the row before its block/item.
 * Loading never throws for bad data.</p>
 *
 * <p>Like {@link Minerals}, this class touches no Minecraft class and can be
 * exercised in a plain JUnit JVM.</p>
 */
public final class MineralsLoader
{
    /** File name of the bundled index inside {@link Minerals#RESOURCE_ROOT}. */
    public static final String INDEX_FILE = "index.json";

    private static final int MAX_DENSITY = 64;
    private static final int MAX_DROP_COUNT = 64;
    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9_]+");
    private static final Pattern REFERENCE_PATTERN =
            Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern LANG_KEY_PATTERN = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern FILE_PATTERN =
            Pattern.compile("[a-z0-9_][a-z0-9_.-]*\\.json");

    private MineralsLoader()
    {
    }

    /** Loads the bundled table with no reference checks. */
    public static LoadResult loadBundled()
    {
        return loadBundled(KnownReferences.NONE);
    }

    /**
     * Loads the bundled index and every mineral file it lists. Missing files,
     * unreadable resources and malformed JSON become errors instead of
     * exceptions.
     */
    public static LoadResult loadBundled(KnownReferences known)
    {
        String indexText = readResource(INDEX_FILE);
        if (indexText == null)
        {
            return new LoadResult(Map.of(),
                    List.of("missing bundled mineral index " + Minerals.INDEX_RESOURCE), List.of());
        }
        JsonObject index;
        try
        {
            JsonElement parsed = JsonParser.parseString(indexText);
            if (parsed == null || !parsed.isJsonObject())
            {
                return new LoadResult(Map.of(),
                        List.of(Minerals.INDEX_RESOURCE + ": root must be a JSON object"), List.of());
            }
            index = parsed.getAsJsonObject();
        }
        catch (RuntimeException e)
        {
            return new LoadResult(Map.of(),
                    List.of(Minerals.INDEX_RESOURCE + ": invalid JSON (" + e.getMessage() + ")"),
                    List.of());
        }
        return load(index, MineralsLoader::readResource, known);
    }

    /**
     * Loads a mineral table from a directory laid out like
     * {@code data/chemical/minerals}: {@code index.json} plus the files it
     * lists. This is the file-system entry point for content packs and tests;
     * missing files and malformed JSON become diagnostics and never throw.
     */
    public static LoadResult loadDirectory(Path directory, KnownReferences known)
    {
        if (directory == null)
            return new LoadResult(Map.of(), List.of("mineral directory is missing"), List.of());
        Path indexFile = directory.resolve(INDEX_FILE);
        if (!Files.isRegularFile(indexFile))
            return new LoadResult(Map.of(),
                    List.of("missing mineral index " + indexFile), List.of());
        String indexText;
        try
        {
            indexText = Files.readString(indexFile, StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            return new LoadResult(Map.of(),
                    List.of(indexFile + ": could not be read (" + e.getMessage() + ")"), List.of());
        }
        JsonObject index;
        try
        {
            JsonElement parsed = JsonParser.parseString(indexText);
            if (parsed == null || !parsed.isJsonObject())
            {
                return new LoadResult(Map.of(),
                        List.of(indexFile + ": root must be a JSON object"), List.of());
            }
            index = parsed.getAsJsonObject();
        }
        catch (RuntimeException e)
        {
            return new LoadResult(Map.of(),
                    List.of(indexFile + ": invalid JSON (" + e.getMessage() + ")"), List.of());
        }
        return load(index, fileName ->
        {
            Path file = directory.resolve(fileName);
            try
            {
                return Files.isRegularFile(file)
                        ? Files.readString(file, StandardCharsets.UTF_8)
                        : null;
            }
            catch (IOException e)
            {
                throw new UncheckedIOException(e);
            }
        }, known);
    }

    /**
     * Loads a mineral table from an already parsed index and an opener for the
     * listed files. The opener returns the JSON text of a file or {@code null}
     * when it is missing. This is the entry point for content packs and tests;
     * it never throws for bad data.
     */
    public static LoadResult load(JsonObject index, Function<String, String> reader, KnownReferences known)
    {
        KnownReferences references = known == null ? KnownReferences.NONE : known;
        Map<String, Mineral> minerals = new LinkedHashMap<>();
        Map<String, String> sources = new HashMap<>();
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (index == null)
        {
            errors.add("mineral index is missing");
            return new LoadResult(minerals, errors, warnings);
        }
        if (reader == null)
        {
            errors.add("mineral file reader is missing");
            return new LoadResult(minerals, errors, warnings);
        }
        JsonElement schema = index.get("schema");
        if (schema == null || !schema.isJsonPrimitive() || !schema.getAsJsonPrimitive().isNumber()
                || schema.getAsDouble() != Minerals.SCHEMA_VERSION)
        {
            errors.add("index: unsupported schema (expected " + Minerals.SCHEMA_VERSION + ")");
            return new LoadResult(minerals, errors, warnings);
        }
        JsonElement filesElement = index.get("files");
        if (filesElement == null || !filesElement.isJsonArray())
        {
            errors.add("index: missing 'files' array");
            return new LoadResult(minerals, errors, warnings);
        }
        JsonArray files = filesElement.getAsJsonArray();
        if (files.size() == 0)
            errors.add("index: 'files' must list at least one mineral file");

        Set<String> seenFiles = new HashSet<>();
        for (JsonElement fileElement : files)
        {
            if (fileElement == null || !fileElement.isJsonPrimitive()
                    || !fileElement.getAsJsonPrimitive().isString())
            {
                errors.add("index: every entry in 'files' must be a file name");
                continue;
            }
            String fileName = fileElement.getAsString().trim();
            if (!FILE_PATTERN.matcher(fileName).matches())
            {
                errors.add("index: invalid mineral file name '" + fileName + "'");
                continue;
            }
            if (!seenFiles.add(fileName))
            {
                errors.add("index: file '" + fileName + "' is listed more than once");
                continue;
            }
            String text;
            try
            {
                text = reader.apply(fileName);
            }
            catch (RuntimeException e)
            {
                errors.add(fileName + ": could not be read (" + e.getMessage() + ")");
                continue;
            }
            if (text == null)
            {
                errors.add(fileName + ": mineral file is missing");
                continue;
            }
            JsonObject root;
            try
            {
                JsonElement parsed = JsonParser.parseString(text);
                if (parsed == null || !parsed.isJsonObject())
                {
                    errors.add(fileName + ": root must be a JSON object");
                    continue;
                }
                root = parsed.getAsJsonObject();
            }
            catch (RuntimeException e)
            {
                errors.add(fileName + ": invalid JSON (" + e.getMessage() + ")");
                continue;
            }
            Mineral mineral = parseMineral(root, fileName, references, errors, warnings);
            if (mineral == null) continue;
            String existing = sources.get(mineral.id());
            if (existing != null)
            {
                errors.add(fileName + ": duplicate mineral id '" + mineral.id()
                        + "' (already defined in " + existing + ")");
                continue;
            }
            sources.put(mineral.id(), fileName);
            minerals.put(mineral.id(), mineral);
        }
        return new LoadResult(minerals, errors, warnings);
    }

    // -------------------------------------------------------------- parsing ----

    private static Mineral parseMineral(JsonObject root, String source, KnownReferences known,
                                        List<String> errors, List<String> warnings)
    {
        List<String> localErrors = new ArrayList<>();
        String id = requiredString(root, "id", source, localErrors);
        String displayKey = requiredString(root, "display_key", source, localErrors);
        String rawItem = requiredString(root, "raw_item", source, localErrors);
        String product = requiredString(root, "product", source, localErrors);
        String rarityText = requiredString(root, "rarity", source, localErrors);
        String oreBlock = optionalString(root, "ore_block", source, localErrors);
        boolean declaresOreBlock = hasNonNull(root, "ore_block");
        boolean declaresDrop = hasNonNull(root, "drop");
        Drop drop = parseDrop(root, source, localErrors);
        int density = parseDensity(root, source, localErrors);

        if (id != null && !ID_PATTERN.matcher(id).matches())
            localErrors.add(source + ": field 'id' must match " + ID_PATTERN.pattern());
        if (displayKey != null && !LANG_KEY_PATTERN.matcher(displayKey).matches())
            localErrors.add(source + ": field 'display_key' must be a translation key like block.chemical.salt_ore");
        if (rawItem != null && !REFERENCE_PATTERN.matcher(rawItem).matches())
            localErrors.add(source + ": field 'raw_item' must be a namespaced item id like chemical:rock_salt");
        if (product != null && !REFERENCE_PATTERN.matcher(product).matches())
            localErrors.add(source + ": field 'product' must be a namespaced item id like chemical:salt");
        if (oreBlock != null && !REFERENCE_PATTERN.matcher(oreBlock).matches())
            localErrors.add(source + ": field 'ore_block' must be a namespaced block id like chemical:salt_ore");
        Rarity rarity = null;
        if (rarityText != null)
        {
            rarity = Rarity.byId(rarityText);
            if (rarity == null)
                localErrors.add(source + ": unknown rarity '" + rarityText
                        + "' (expected common|uncommon|rare|epic)");
        }
        if (declaresOreBlock && !declaresDrop)
            localErrors.add(source + ": an ore mineral requires 'drop'");
        if (!declaresOreBlock && declaresDrop)
            localErrors.add(source + ": field 'drop' requires 'ore_block'");
        if (!declaresOreBlock && density > 0)
            localErrors.add(source + ": field 'density' requires 'ore_block'");

        if (!localErrors.isEmpty())
        {
            errors.addAll(localErrors);
            return null;
        }
        Mineral mineral;
        try
        {
            mineral = new Mineral(id, displayKey, oreBlock, rawItem, product, drop, rarity, density);
        }
        catch (RuntimeException e)
        {
            errors.add(source + ": invalid mineral (" + e.getMessage() + ")");
            return null;
        }
        if (known.blocks() != null && oreBlock != null && !known.blocks().contains(oreBlock))
            warnings.add("mineral '" + id + "': unknown block reference '" + oreBlock
                    + "' in ore_block (kept)");
        checkItemReference(known, rawItem, "raw_item", id, warnings);
        checkItemReference(known, product, "product", id, warnings);
        if (drop != null && known.items() != null && !known.items().contains(drop.item()))
            warnings.add("mineral '" + id + "': unknown item reference '" + drop.item()
                    + "' in drop.item (kept)");
        if (known.langKeys() != null && !known.langKeys().contains(displayKey))
            warnings.add("mineral '" + id + "': unknown lang key reference '" + displayKey
                    + "' in display_key (kept)");
        return mineral;
    }

    private static void checkItemReference(KnownReferences known, String value, String field,
                                           String mineralId, List<String> warnings)
    {
        if (known.items() != null && !known.items().contains(value))
            warnings.add("mineral '" + mineralId + "': unknown item reference '" + value
                    + "' in " + field + " (kept)");
    }

    private static Drop parseDrop(JsonObject root, String source, List<String> errors)
    {
        JsonElement element = root.get("drop");
        if (element == null || element.isJsonNull()) return null;
        if (!element.isJsonObject())
        {
            errors.add(source + ": field 'drop' must be an object {\"item\": ..., \"count\": ...}");
            return null;
        }
        JsonObject drop = element.getAsJsonObject();
        String item = requiredString(drop, "item", source + ".drop", errors);
        if (item != null && !REFERENCE_PATTERN.matcher(item).matches())
        {
            errors.add(source + ".drop: field 'item' must be a namespaced item id like chemical:rock_salt");
            item = null;
        }
        int count = 1;
        JsonElement countElement = drop.get("count");
        if (countElement != null && !countElement.isJsonNull())
        {
            if (!countElement.isJsonPrimitive() || !countElement.getAsJsonPrimitive().isNumber())
            {
                errors.add(source + ".drop: field 'count' must be a whole number");
                return null;
            }
            double value = countElement.getAsDouble();
            if (!Double.isFinite(value) || value != Math.rint(value)
                    || value < 1 || value > MAX_DROP_COUNT)
            {
                errors.add(source + ".drop: field 'count' must be an integer between 1 and "
                        + MAX_DROP_COUNT);
                return null;
            }
            count = (int) value;
        }
        if (item == null) return null;
        return new Drop(item, count);
    }

    private static int parseDensity(JsonObject root, String source, List<String> errors)
    {
        JsonElement element = root.get("density");
        if (element == null || element.isJsonNull()) return 0;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
        {
            errors.add(source + ": field 'density' must be a whole number");
            return 0;
        }
        double value = element.getAsDouble();
        if (!Double.isFinite(value) || value != Math.rint(value) || value < 0 || value > MAX_DENSITY)
        {
            errors.add(source + ": field 'density' must be an integer between 0 and " + MAX_DENSITY);
            return 0;
        }
        return (int) value;
    }

    private static String requiredString(JsonObject root, String key, String source,
                                         List<String> errors)
    {
        JsonElement element = root.get(key);
        if (element == null || element.isJsonNull())
        {
            errors.add(source + ": missing required field '" + key + "'");
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
        {
            errors.add(source + ": field '" + key + "' must be a string");
            return null;
        }
        String value = element.getAsString().trim();
        if (value.isEmpty())
        {
            errors.add(source + ": field '" + key + "' must not be blank");
            return null;
        }
        return value;
    }

    private static String optionalString(JsonObject root, String key, String source,
                                         List<String> errors)
    {
        JsonElement element = root.get(key);
        if (element == null || element.isJsonNull()) return null;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
        {
            errors.add(source + ": field '" + key + "' must be a string");
            return null;
        }
        String value = element.getAsString().trim();
        if (value.isEmpty())
        {
            errors.add(source + ": field '" + key + "' must not be blank");
            return null;
        }
        return value;
    }

    private static boolean hasNonNull(JsonObject root, String key)
    {
        JsonElement element = root.get(key);
        return element != null && !element.isJsonNull();
    }

    private static String readResource(String fileName)
    {
        try (InputStream stream = MineralsLoader.class.getClassLoader()
                .getResourceAsStream(Minerals.RESOURCE_ROOT + fileName))
        {
            if (stream == null) return null;
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            return null;
        }
    }
}
