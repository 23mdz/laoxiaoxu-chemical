package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * V3.3 chemical glossary: short bilingual term definitions with cross links.
 *
 * <p>Data lives in {@code data/chemical/glossary/*.json} and is deliberately
 * tolerant: a malformed file, a foreign schema, or a broken entry is logged and
 * skipped instead of failing the whole table. A link whose target is not
 * shipped (or points back at the entry itself) is ignored when the links are
 * resolved, so a content pack can ship the target later without a broken UI.</p>
 *
 * <p>Loading order: the bundled {@code terms.json} read from the classpath,
 * then {@code data/chemical/glossary} of every other mod jar (sorted by mod
 * id), then {@code config/chemical/glossary}. Later files win on a duplicate
 * id. Other mods and the config directory therefore extend or override the
 * shipped dictionary without rebuilding the mod.</p>
 *
 * <p>The class is plain Java apart from the mod-list scan: tests call
 * {@link #loadBuiltin()} / {@link #loadJson(String, String)} directly and never
 * need a Minecraft bootstrap.</p>
 */
public final class GlossaryRegistry
{
    /** Accepted document schema version. */
    public static final int SCHEMA_VERSION = 1;

    /** Terms shipped with the mod, also on the JUnit classpath. */
    public static final String BUILTIN_RESOURCE = "/data/chemical/glossary/terms.json";

    private static final String TERMS_KEY = "terms";
    private static final String SCHEMA_KEY = "schema";
    private static final java.util.regex.Pattern ID_PATTERN =
            java.util.regex.Pattern.compile("[a-z0-9_]+");

    /**
     * One glossary term; both languages are mandatory, links are ids. V16 adds
     * optional search aliases/keywords (for example {@code redox} for oxidation,
     * or {@code route_search} for the route term); a term without {@code aliases}
     * keeps the original six-argument shape.
     */
    public record Term(String id, String termEn, String termZh,
                       String definitionEn, String definitionZh, List<String> links,
                       List<String> aliases)
    {
        public Term
        {
            links = links == null ? List.of() : List.copyOf(links);
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
        }

        /** V3.3-compatible constructor: a term without search aliases. */
        public Term(String id, String termEn, String termZh,
                    String definitionEn, String definitionZh, List<String> links)
        {
            this(id, termEn, termZh, definitionEn, definitionZh, links, List.of());
        }

        public String term(String language)
        {
            return "zh".equals(language) ? termZh : termEn;
        }

        public String definition(String language)
        {
            return "zh".equals(language) ? definitionZh : definitionEn;
        }
    }

    /** Immutable snapshot: readers never see a half-built table. */
    private static volatile Map<String, Term> terms = Map.of();
    private static volatile boolean loaded;

    private GlossaryRegistry()
    {
    }

    /**
     * Loads the bundled dictionary if no load happened yet; safe to call on
     * every command invocation.
     *
     * @return the number of terms currently registered
     */
    public static synchronized int ensureLoaded()
    {
        if (loaded) return terms.size();
        loaded = true;
        loadBuiltinResource();
        loadRuntimeDirectories();
        ChemicalMod.LOGGER.info("Glossary loaded: {} term(s)", terms.size());
        return terms.size();
    }

    /**
     * Loads only the bundled classpath resource (no mod-list or config scan).
     * Idempotent and usable from a plain JUnit JVM.
     */
    public static synchronized int loadBuiltin()
    {
        if (loaded) return terms.size();
        loaded = true;
        loadBuiltinResource();
        return terms.size();
    }

    /**
     * Parses one glossary document and merges it into the table. Never throws:
     * an unparsable document, an unsupported schema or a bad entry is logged
     * and skipped.
     *
     * @param json   document text, either {@code {"schema":1,"terms":[...]}}
     *               or a bare term array
     * @param source label used in the log only
     * @return how many terms this document contributed
     */
    public static synchronized int loadJson(String json, String source)
    {
        String where = source == null || source.isBlank() ? "glossary.json" : source;
        if (json == null || json.isBlank())
        {
            ChemicalMod.LOGGER.warn("Skipping empty glossary document {}", where);
            return 0;
        }
        JsonElement root;
        try
        {
            root = JsonParser.parseString(json);
        }
        catch (RuntimeException e)
        {
            ChemicalMod.LOGGER.warn("Bad glossary JSON in {}: {}", where, e.getMessage());
            return 0;
        }

        JsonArray array;
        if (root.isJsonArray())
        {
            array = root.getAsJsonArray();
        }
        else if (root.isJsonObject())
        {
            JsonObject document = root.getAsJsonObject();
            if (!schemaIsSupported(document, where)) return 0;
            if (!document.has(TERMS_KEY) || !document.get(TERMS_KEY).isJsonArray())
            {
                ChemicalMod.LOGGER.warn("Glossary document {} has no '{}' array", where, TERMS_KEY);
                return 0;
            }
            array = document.getAsJsonArray(TERMS_KEY);
        }
        else
        {
            ChemicalMod.LOGGER.warn("Glossary document {} is neither an object nor an array", where);
            return 0;
        }

        Map<String, Term> merged = new LinkedHashMap<>(terms);
        int contributed = 0;
        for (JsonElement element : array)
        {
            if (!element.isJsonObject())
            {
                ChemicalMod.LOGGER.warn("Skipping non-object glossary entry in {}", where);
                continue;
            }
            Term term = parseTerm(element.getAsJsonObject(), where);
            if (term == null) continue;
            if (merged.put(term.id(), term) != null)
                ChemicalMod.LOGGER.warn("Glossary term '{}' from {} overrides an earlier entry", term.id(), where);
            contributed++;
        }
        terms = Map.copyOf(merged);
        if (contributed > 0)
            ChemicalMod.LOGGER.info("Loaded {} glossary term(s) from {}", contributed, where);
        else
            ChemicalMod.LOGGER.warn("No usable glossary term in {}", where);
        return contributed;
    }

    /**
     * Merges every {@code *.json} file under {@code directory} (sorted by path).
     * A missing directory or an unreadable file is skipped, never thrown.
     *
     * @return how many terms the directory contributed
     */
    public static synchronized int loadDirectory(Path directory)
    {
        int contributed = 0;
        if (directory == null || !Files.isDirectory(directory)) return contributed;
        List<Path> files;
        try (Stream<Path> walk = Files.walk(directory))
        {
            files = walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
        catch (IOException e)
        {
            ChemicalMod.LOGGER.warn("Cannot walk glossary directory {}: {}", directory, e.getMessage());
            return contributed;
        }
        for (Path file : files)
        {
            try
            {
                String json = Files.readString(file, StandardCharsets.UTF_8);
                contributed += loadJson(json, file.toString());
            }
            catch (IOException e)
            {
                ChemicalMod.LOGGER.warn("Cannot read glossary file {}: {}", file, e.getMessage());
            }
        }
        return contributed;
    }

    /** Lookup by term id; never null, empty when the id is unknown. */
    public static Optional<Term> find(String id)
    {
        if (id == null || id.isBlank()) return Optional.empty();
        return Optional.ofNullable(terms.get(id));
    }

    /**
     * V16 keyword search over ids, English/Chinese names, aliases and
     * definitions. Matching is case-insensitive and treats '-'/' ' like '_'
     * (the same normalisation as the other registries). Results are ranked:
     * exact id, exact name, exact alias, then substring matches, with id order
     * as the deterministic tie-breaker. Never null, never throws.
     *
     * <p>The shipped dictionary therefore supports the {@code route} and
     * {@code alias} keywords (plus declared aliases such as {@code redox}); a
     * data pack can add aliases to any term without touching code.</p>
     */
    public static List<Term> search(String keyword)
    {
        if (keyword == null || keyword.isBlank()) return List.of();
        String raw = keyword.trim().toLowerCase(Locale.ROOT);
        String normalized = normalizeKeyword(raw);
        List<Match> matches = new ArrayList<>();
        for (Term term : terms.values())
        {
            int score = matchScore(term, raw, normalized);
            if (score > 0) matches.add(new Match(term, score));
        }
        matches.sort(Comparator.comparingInt(Match::score).reversed()
                .thenComparing(match -> match.term().id()));
        List<Term> out = new ArrayList<>(matches.size());
        for (Match match : matches) out.add(match.term());
        return List.copyOf(out);
    }

    private record Match(Term term, int score)
    {
    }

    private static int matchScore(Term term, String raw, String normalized)
    {
        String id = term.id();
        if (id.equals(raw) || normalizeKeyword(id).equals(normalized)) return 100;
        String en = term.termEn().toLowerCase(Locale.ROOT);
        String zh = term.termZh().toLowerCase(Locale.ROOT);
        if (en.equals(raw) || zh.equals(raw)
                || normalizeKeyword(en).equals(normalized) || normalizeKeyword(zh).equals(normalized))
            return 95;
        for (String alias : term.aliases())
        {
            String lower = alias.toLowerCase(Locale.ROOT);
            if (lower.equals(raw) || normalizeKeyword(lower).equals(normalized)) return 90;
        }
        for (String alias : term.aliases())
        {
            String lower = alias.toLowerCase(Locale.ROOT);
            if (lower.contains(raw) || normalizeKeyword(lower).contains(normalized)) return 70;
        }
        if (id.contains(normalized) || en.contains(raw) || zh.contains(raw)) return 60;
        if (term.definitionEn().toLowerCase(Locale.ROOT).contains(raw)
                || term.definitionZh().toLowerCase(Locale.ROOT).contains(raw)) return 20;
        return 0;
    }

    private static String normalizeKeyword(String value)
    {
        return value.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    /** Every term sorted by id, so command and UI output is deterministic. */
    public static List<Term> all()
    {
        List<Term> sorted = new ArrayList<>(terms.values());
        sorted.sort(Comparator.comparing(Term::id));
        return List.copyOf(sorted);
    }

    /**
     * Resolved cross links of one term, in declared order. Unknown targets,
     * blank ids and self references are ignored; repeated targets are kept
     * once. An unknown term id has no links.
     */
    public static List<Term> links(String id)
    {
        if (id == null || id.isBlank()) return List.of();
        Term term = terms.get(id);
        if (term == null) return List.of();
        List<Term> resolved = new ArrayList<>();
        for (String link : term.links())
        {
            if (link == null || link.isBlank() || link.equals(id)) continue;
            Term target = terms.get(link);
            if (target != null && !resolved.contains(target)) resolved.add(target);
        }
        return List.copyOf(resolved);
    }

    /** Number of registered terms. */
    public static int size()
    {
        return terms.size();
    }

    /** True once any load path ran (the table may still be empty on failure). */
    public static boolean isLoaded()
    {
        return loaded;
    }

    /**
     * Drops the table and reloads the bundled dictionary plus the runtime
     * mod/config overlays. Never throws; a failed load leaves an empty table.
     */
    public static synchronized int reload()
    {
        terms = Map.of();
        loaded = false;
        return ensureLoaded();
    }

    /** Clears the table without loading anything (JUnit helper). */
    static synchronized void clear()
    {
        terms = Map.of();
        loaded = false;
    }

    // -------------------------------------------------------------- internals

    private static int loadBuiltinResource()
    {
        try (InputStream in = GlossaryRegistry.class.getResourceAsStream(BUILTIN_RESOURCE))
        {
            if (in == null)
            {
                ChemicalMod.LOGGER.error("Bundled glossary resource not found: {}", BUILTIN_RESOURCE);
                return 0;
            }
            return loadJson(new String(in.readAllBytes(), StandardCharsets.UTF_8),
                    "bundled " + BUILTIN_RESOURCE);
        }
        catch (IOException e)
        {
            ChemicalMod.LOGGER.error("Cannot read bundled glossary resource {}", BUILTIN_RESOURCE, e);
            return 0;
        }
    }

    /**
     * Extends the dictionary from other mod jars and the config directory. The
     * glue is wrapped in {@code Throwable} so a headless JUnit JVM (no FML) and
     * a dedicated server both stay safe.
     */
    private static int loadRuntimeDirectories()
    {
        int contributed = 0;
        try
        {
            ModList modList = ModList.get();
            if (modList != null)
            {
                // No named ModInfo import: the FML type is only inferred here,
                // which keeps this chemistry class independent of the FML API.
                var mods = modList.getMods().stream()
                        .filter(mod -> !ChemicalMod.MODID.equals(mod.getModId()))
                        .sorted(Comparator.comparing(mod -> mod.getModId()))
                        .toList();
                for (var mod : mods)
                {
                    var info = mod.getOwningFile();
                    if (info == null) continue;
                    Path directory = info.getFile().findResource("data", "chemical", "glossary");
                    contributed += loadDirectory(directory);
                }
            }
        }
        catch (Throwable t)
        {
            ChemicalMod.LOGGER.debug("Glossary mod scan unavailable: {}", t.getMessage());
        }
        try
        {
            Path config = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("glossary");
            contributed += loadDirectory(config);
        }
        catch (Throwable t)
        {
            ChemicalMod.LOGGER.debug("Glossary config scan unavailable: {}", t.getMessage());
        }
        return contributed;
    }

    private static boolean schemaIsSupported(JsonObject document, String where)
    {
        if (!document.has(SCHEMA_KEY)) return true;
        JsonElement schema = document.get(SCHEMA_KEY);
        if (!schema.isJsonPrimitive() || !schema.getAsJsonPrimitive().isNumber())
        {
            ChemicalMod.LOGGER.warn("Glossary document {} has a non-numeric schema", where);
            return false;
        }
        int version = schema.getAsInt();
        if (version != SCHEMA_VERSION)
        {
            ChemicalMod.LOGGER.warn("Glossary document {} uses unsupported schema {} (want {})",
                    where, version, SCHEMA_VERSION);
            return false;
        }
        return true;
    }

    private static Term parseTerm(JsonObject entry, String where)
    {
        String id = string(entry, "id");
        if (id == null || !ID_PATTERN.matcher(id).matches())
        {
            ChemicalMod.LOGGER.warn("Skipping glossary entry with missing/invalid id in {}", where);
            return null;
        }
        String termEn = string(entry, "term_en");
        String termZh = string(entry, "term_zh");
        String definitionEn = string(entry, "definition_en");
        String definitionZh = string(entry, "definition_zh");
        if (termEn == null || termZh == null || definitionEn == null || definitionZh == null)
        {
            ChemicalMod.LOGGER.warn("Skipping glossary term '{}' in {}: incomplete bilingual text", id, where);
            return null;
        }

        List<String> links = new ArrayList<>();
        if (entry.has("links"))
        {
            JsonElement rawLinks = entry.get("links");
            if (!rawLinks.isJsonArray())
            {
                ChemicalMod.LOGGER.warn("Glossary term '{}' in {}: 'links' is not an array, ignoring it", id, where);
            }
            else
            {
                for (JsonElement rawLink : rawLinks.getAsJsonArray())
                {
                    if (!rawLink.isJsonPrimitive() || !rawLink.getAsJsonPrimitive().isString())
                    {
                        ChemicalMod.LOGGER.warn("Glossary term '{}' in {}: non-string link ignored", id, where);
                        continue;
                    }
                    String link = rawLink.getAsString().trim();
                    if (!link.isEmpty()) links.add(link);
                }
            }
        }
        List<String> aliases = new ArrayList<>();
        if (entry.has("aliases"))
        {
            JsonElement rawAliases = entry.get("aliases");
            if (!rawAliases.isJsonArray())
            {
                ChemicalMod.LOGGER.warn("Glossary term '{}' in {}: 'aliases' is not an array, ignoring it",
                        id, where);
            }
            else
            {
                for (JsonElement rawAlias : rawAliases.getAsJsonArray())
                {
                    if (!rawAlias.isJsonPrimitive() || !rawAlias.getAsJsonPrimitive().isString())
                    {
                        ChemicalMod.LOGGER.warn("Glossary term '{}' in {}: non-string alias ignored", id, where);
                        continue;
                    }
                    String alias = rawAlias.getAsString().trim();
                    if (!alias.isEmpty() && !aliases.contains(alias)) aliases.add(alias);
                }
            }
        }
        return new Term(id, termEn, termZh, definitionEn, definitionZh, links, aliases);
    }

    /** Trimmed non-blank string field, or null when absent / not a string. */
    private static String string(JsonObject entry, String key)
    {
        if (!entry.has(key)) return null;
        JsonElement value = entry.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return null;
        String text = value.getAsString().trim();
        return text.isEmpty() ? null : text;
    }
}
