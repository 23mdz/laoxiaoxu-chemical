package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * V14-02: data-driven periodic table. Element definitions live in one JSON file
 * per element under {@code data/chemical/elements/} and carry exactly the
 * identity fields the rest of the chemistry stack needs:
 *
 * <pre>{@code
 * {
 *   "atomic_number": 6,
 *   "symbol": "C",
 *   "name": "Carbon",
 *   "name_zh": "碳",
 *   "category": "nonmetal",
 *   "period": 2,
 *   "group": 14
 * }
 * }</pre>
 *
 * <p>Loading is deliberately tolerant at the file level and strict per entry:
 * a missing field, a bad category, an unreadable file or duplicate identity is
 * recorded in {@link LoadReport#errors()} and the offending file is skipped,
 * while the remaining elements still load. The class never throws from a load
 * call. Symbols and atomic numbers are both unique; the first loaded definition
 * wins and the duplicate is reported. A blank symbol/atomic number is validated
 * the same way. Unknown symbols are never guessed by this registry.</p>
 *
 * <p>The class uses Gson and the JDK plus one guarded Forge mod-file lookup,
 * so the bundled table can still be loaded in a headless JUnit JVM. It is a
 * separate layer from the legacy {@code core.sandbox.ElementTable} (which owns
 * valence rules and atomic masses); this registry only defines the element
 * table itself.</p>
 *
 * <p>Resource lookup tries the Forge mod file first when FML is running (the
 * production client mounts mod jars on a {@code union:} filesystem, where a
 * classpath lookup is not enough), then falls back to the classpath so
 * headless tests and tools keep loading the same bundled files.</p>
 */
public final class ElementRegistry
{
    /** Classpath directory containing the shipped element JSON files. */
    public static final String RESOURCE_DIR = "data/chemical/elements";

    private static final String SYMBOL_PATTERN = "[A-Z][a-z]{0,2}";

    /** Broad element classes used by the periodic table data. */
    public enum Category
    {
        ALKALI_METAL("alkali_metal"),
        ALKALINE_EARTH_METAL("alkaline_earth_metal"),
        TRANSITION_METAL("transition_metal"),
        POST_TRANSITION_METAL("post_transition_metal"),
        METALLOID("metalloid"),
        NONMETAL("nonmetal"),
        HALOGEN("halogen"),
        NOBLE_GAS("noble_gas"),
        LANTHANIDE("lanthanide"),
        ACTINIDE("actinide");

        private final String jsonName;

        Category(String jsonName)
        {
            this.jsonName = jsonName;
        }

        public String jsonName()
        {
            return jsonName;
        }

        /**
         * Parses the JSON spelling (case-insensitive, spaces/hyphens accepted as
         * underscores). Returns empty for an unknown class instead of inventing
         * one.
         */
        public static Optional<Category> fromJson(String raw)
        {
            if (raw == null || raw.isBlank()) return Optional.empty();
            String normalized = raw.trim().toLowerCase(Locale.ROOT)
                    .replace(' ', '_').replace('-', '_');
            if ("non_metal".equals(normalized)) normalized = "nonmetal";
            for (Category category : values())
            {
                if (category.jsonName.equals(normalized)) return Optional.of(category);
            }
            return Optional.empty();
        }
    }

    /**
     * One element definition. The compact constructor validates every field so
     * a malformed record can never enter the registry silently.
     */
    public record Element(int atomicNumber,
                          String symbol,
                          String name,
                          String nameZh,
                          Category category,
                          int period,
                          int group)
    {
        public Element
        {
            if (atomicNumber < 1 || atomicNumber > 118)
                throw new IllegalArgumentException("atomic_number must be between 1 and 118, got " + atomicNumber);
            if (symbol == null || !symbol.trim().matches(SYMBOL_PATTERN))
                throw new IllegalArgumentException("symbol must be an element symbol, got '" + symbol + "'");
            symbol = symbol.trim();
            name = requireText(name, "name");
            nameZh = requireText(nameZh, "name_zh");
            if (category == null) throw new IllegalArgumentException("category must not be null");
            if (period < 1 || period > 7)
                throw new IllegalArgumentException("period must be between 1 and 7, got " + period);
            if (group < 1 || group > 18)
                throw new IllegalArgumentException("group must be between 1 and 18, got " + group);
        }
    }

    /**
     * Outcome of one load call. {@code elements} is the number of definitions
     * currently accepted; {@code errors} lists every skipped file/entry with
     * the source file and the offending field.
     */
    public record LoadReport(int elements, List<String> errors)
    {
        public LoadReport
        {
            errors = errors == null ? List.of() : List.copyOf(errors);
        }

        public boolean ok()
        {
            return errors.isEmpty();
        }
    }

    /**
     * A JSON document together with the label used in load errors. Public so
     * the P3b-0 content-ownership source catalog can share the bundled
     * resource reader without duplicating Forge mod-file/classpath handling.
     */
    public record JsonDocument(String source, String json)
    {
    }

    private record Snapshot(Map<String, Element> bySymbol,
                            Map<Integer, Element> byAtomicNumber,
                            List<Element> all,
                            List<String> errors)
    {
        private static Snapshot empty()
        {
            return new Snapshot(Map.of(), Map.of(), List.of(), List.of());
        }
    }

    private static volatile Snapshot snapshot = Snapshot.empty();
    private static volatile boolean loaded = false;

    private ElementRegistry()
    {
    }

    // --------------------------------------------------------------- loading ----

    /**
     * Loads the shipped table once. Safe to call repeatedly; a previous
     * {@link #loadDirectory(Path)} is not reloaded until {@link #reload()} is
     * called.
     */
    public static synchronized LoadReport loadBuiltin()
    {
        if (loaded) return report(snapshot);
        return reload();
    }

    /** Clears the cached table and reloads the bundled classpath directory. */
    public static synchronized LoadReport reload()
    {
        List<String> readErrors = new ArrayList<>();
        List<JsonDocument> documents;
        try
        {
            documents = readClasspathDocuments(RESOURCE_DIR, readErrors);
        }
        catch (IOException e)
        {
            documents = List.of();
            readErrors.add("cannot read element data directory '" + RESOURCE_DIR + "': " + describe(e));
        }
        if (documents.isEmpty() && readErrors.isEmpty())
            readErrors.add("no element JSON files found under " + RESOURCE_DIR);
        Snapshot next = parse(documents, readErrors);
        snapshot = next;
        loaded = true;
        return report(next);
    }

    /**
     * Loads top-level {@code *.json} element files from an arbitrary directory.
     * Used by tests and by data-pack integration; the previous table is replaced
     * even when the directory is bad (the report explains why).
     */
    public static synchronized LoadReport loadDirectory(Path directory)
    {
        List<String> readErrors = new ArrayList<>();
        List<JsonDocument> documents = List.of();
        if (directory == null || !Files.isDirectory(directory))
        {
            readErrors.add("element data directory not found: " + directory);
        }
        else
        {
            try
            {
                documents = readDirectoryDocuments(directory, readErrors);
            }
            catch (IOException e)
            {
                readErrors.add("cannot read element data directory '" + directory + "': " + describe(e));
            }
        }
        if (documents.isEmpty() && readErrors.isEmpty())
            readErrors.add("no element JSON files found under " + directory);
        Snapshot next = parse(documents, readErrors);
        snapshot = next;
        loaded = true;
        return report(next);
    }

    // -------------------------------------------------------------- lookups ----

    /** Every element keyed by symbol, sorted alphabetically. */
    public static Map<String, Element> bySymbol()
    {
        return current().bySymbol();
    }

    /** Every element keyed by atomic number, sorted by atomic number. */
    public static Map<Integer, Element> byAtomicNumber()
    {
        return current().byAtomicNumber();
    }

    /** Every element sorted by atomic number. */
    public static List<Element> all()
    {
        return current().all();
    }

    /** Looks up a symbol; case and surrounding whitespace are normalized. */
    public static Optional<Element> find(String symbol)
    {
        if (symbol == null || symbol.isBlank()) return Optional.empty();
        Snapshot current = current();
        Element exact = current.bySymbol().get(symbol.trim());
        if (exact != null) return Optional.of(exact);
        return Optional.ofNullable(current.bySymbol().get(canonicalSymbol(symbol)));
    }

    /** Looks up an element by atomic number. */
    public static Optional<Element> find(int atomicNumber)
    {
        return Optional.ofNullable(current().byAtomicNumber().get(atomicNumber));
    }

    public static boolean isKnown(String symbol)
    {
        return find(symbol).isPresent();
    }

    /**
     * Requires a known symbol. Callers that must fail loudly can use this; load
     * paths use {@link #find(String)} and never throw.
     */
    public static Element require(String symbol)
    {
        return find(symbol).orElseThrow(() -> new IllegalArgumentException("unknown element '" + symbol + "'"));
    }

    /** Loader-grade spelling: first letter upper case, the rest lower case. */
    public static String canonicalSymbol(String raw)
    {
        if (raw == null || raw.isBlank())
            throw new IllegalArgumentException("element symbol must not be blank");
        String trimmed = raw.trim();
        return trimmed.substring(0, 1).toUpperCase(Locale.ROOT)
                + trimmed.substring(1).toLowerCase(Locale.ROOT);
    }

    public static int size()
    {
        return current().bySymbol().size();
    }

    /** Symbols in alphabetical order. */
    public static java.util.Set<String> symbols()
    {
        return current().bySymbol().keySet();
    }

    /** Errors produced by the last load, in load order. */
    public static List<String> errors()
    {
        return current().errors();
    }

    public static LoadReport lastLoadReport()
    {
        return report(current());
    }

    // -------------------------------------------------------------- internals ----

    private static Snapshot current()
    {
        if (!loaded) loadBuiltin();
        return snapshot;
    }

    private static LoadReport report(Snapshot current)
    {
        return new LoadReport(current.bySymbol().size(), current.errors());
    }

    private static Snapshot parse(List<JsonDocument> documents, List<String> initialErrors)
    {
        Map<String, Element> bySymbol = new LinkedHashMap<>();
        Map<Integer, Element> byAtomic = new HashMap<>();
        Map<String, String> symbolSources = new HashMap<>();
        Map<Integer, String> atomicSources = new HashMap<>();
        List<String> errors = new ArrayList<>(initialErrors);

        for (JsonDocument document : documents)
        {
            String source = document.source();
            try
            {
                JsonElement root = JsonParser.parseString(document.json());
                if (root == null || !root.isJsonObject())
                    throw new IllegalArgumentException("root must be a JSON object");
                Element element = parseElement(root.getAsJsonObject());

                String previousSymbol = symbolSources.get(element.symbol());
                if (previousSymbol != null)
                {
                    errors.add(source + ": duplicate symbol '" + element.symbol()
                            + "' (already defined in " + previousSymbol + "); skipping");
                    continue;
                }
                String previousAtomic = atomicSources.get(element.atomicNumber());
                if (previousAtomic != null)
                {
                    errors.add(source + ": duplicate atomic_number " + element.atomicNumber()
                            + " (already used by " + previousAtomic + "); skipping");
                    continue;
                }

                bySymbol.put(element.symbol(), element);
                byAtomic.put(element.atomicNumber(), element);
                symbolSources.put(element.symbol(), source);
                atomicSources.put(element.atomicNumber(), source);
            }
            catch (RuntimeException e)
            {
                errors.add(source + ": " + describe(e));
            }
        }

        Map<String, Element> sortedBySymbol = new TreeMap<>(bySymbol);
        Map<Integer, Element> sortedByAtomic = new TreeMap<>(byAtomic);
        List<Element> all = new ArrayList<>(sortedBySymbol.values());
        all.sort(Comparator.comparingInt(Element::atomicNumber));
        return new Snapshot(Collections.unmodifiableMap(sortedBySymbol),
                Collections.unmodifiableMap(sortedByAtomic),
                List.copyOf(all), List.copyOf(errors));
    }

    private static Element parseElement(JsonObject json)
    {
        int atomicNumber = intField(json, "atomic_number");
        String symbol = textField(json, "symbol");
        String name = textField(json, "name");
        String nameZh = textField(json, "name_zh");
        String categoryRaw = textField(json, "category");
        Category category = Category.fromJson(categoryRaw)
                .orElseThrow(() -> new IllegalArgumentException("invalid category '" + categoryRaw + "'"));
        int period = intField(json, "period");
        int group = intField(json, "group");
        return new Element(atomicNumber, symbol, name, nameZh, category, period, group);
    }

    private static String textField(JsonObject json, String field)
    {
        if (!json.has(field) || json.get(field).isJsonNull())
            throw new IllegalArgumentException("missing required field '" + field + "'");
        JsonElement value = json.get(field);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("field '" + field + "' must be a string");
        String text = value.getAsString().trim();
        if (text.isEmpty())
            throw new IllegalArgumentException("field '" + field + "' must not be blank");
        return text;
    }

    private static int intField(JsonObject json, String field)
    {
        if (!json.has(field) || json.get(field).isJsonNull())
            throw new IllegalArgumentException("missing required field '" + field + "'");
        JsonElement value = json.get(field);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("field '" + field + "' must be a number");
        double number = value.getAsDouble();
        if (!Double.isFinite(number) || number != Math.rint(number)
                || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE)
            throw new IllegalArgumentException("field '" + field + "' must be an integer");
        return (int) number;
    }

    private static String requireText(String value, String field)
    {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }

    private static String describe(Throwable error)
    {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    // ------------------------------------------------------- classpath I/O ----

    /**
     * Lists the top-level JSON files of a classpath directory. Unreadable files
     * are reported in {@code errors} and skipped; a missing directory throws so
     * the caller can decide whether that is fatal.
     */
    public static List<JsonDocument> readClasspathDocuments(String directory, List<String> errors) throws IOException
    {
        Path forgeDirectory = forgeResourceDirectory(directory);
        if (forgeDirectory != null)
        {
            ChemicalMod.LOGGER.debug("Element data '{}' resolved through the Forge mod file: {}",
                    directory, forgeDirectory);
            return readDirectoryDocuments(forgeDirectory, errors);
        }

        ClassLoader loader = ElementRegistry.class.getClassLoader();
        URL url = loader == null
                ? ClassLoader.getSystemResource(directory)
                : loader.getResource(directory);
        if (url == null) throw new FileNotFoundException("classpath directory not found: " + directory);
        ChemicalMod.LOGGER.debug("Element data '{}' resolved through the classpath: {}", directory, url);

        if ("file".equals(url.getProtocol()))
        {
            Path root;
            try
            {
                root = Paths.get(url.toURI());
            }
            catch (Exception e)
            {
                throw new IOException("invalid classpath URL " + url, e);
            }
            return readDirectoryDocuments(root, errors);
        }
        if ("jar".equals(url.getProtocol()))
        {
            return readJarDocuments(url, directory, errors);
        }
        if ("union".equals(url.getProtocol()))
        {
            // Forge's SecureJarHandler serves mod resources through a union:
            // URL. Paths.get resolves it against the union filesystem that
            // Forge already registered for the mod jar.
            Path root;
            try
            {
                root = Paths.get(url.toURI());
            }
            catch (Exception e)
            {
                throw new IOException("invalid union URL " + url, e);
            }
            return readDirectoryDocuments(root, errors);
        }
        throw new IOException("unsupported classpath protocol '" + url.getProtocol() + "' for " + directory);
    }

    /**
     * Locates a bundled data directory through Forge's mod file when FML is
     * running. In a production client the mod jar is mounted on a union
     * filesystem and its classloader exposes {@code union:} URLs; the mod file
     * lookup returns a real {@link Path} on that filesystem. Returns
     * {@code null} outside Forge (headless JUnit/tools) or when the directory
     * is missing, so the classpath fallback handles it.
     */
    private static Path forgeResourceDirectory(String directory)
    {
        try
        {
            ModList modList = ModList.get();
            if (modList == null) return null;
            var info = modList.getModFileById(ChemicalMod.MODID);
            if (info == null || info.getFile() == null) return null;
            Path path = info.getFile().findResource(directory.split("/"));
            return path != null && Files.isDirectory(path) ? path : null;
        }
        catch (RuntimeException | LinkageError e)
        {
            // FML is not initialised (JUnit): let the classpath reader try.
            return null;
        }
    }

    /** Lists the top-level JSON files of a directory, sorted by file name. */
    static List<JsonDocument> readDirectoryDocuments(Path directory, List<String> errors) throws IOException
    {
        if (directory == null || !Files.isDirectory(directory))
            throw new FileNotFoundException("directory not found: " + directory);
        List<Path> files;
        try (Stream<Path> listing = Files.list(directory))
        {
            files = listing.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        }
        List<JsonDocument> documents = new ArrayList<>();
        for (Path file : files)
        {
            try
            {
                documents.add(new JsonDocument(file.toString(), Files.readString(file, StandardCharsets.UTF_8)));
            }
            catch (IOException e)
            {
                errors.add("cannot read " + file + ": " + describe(e));
            }
        }
        return documents;
    }

    private static List<JsonDocument> readJarDocuments(URL url, String directory, List<String> errors) throws IOException
    {
        JarURLConnection connection = (JarURLConnection) url.openConnection();
        String prefix = directory.endsWith("/") ? directory : directory + "/";
        List<JsonDocument> documents = new ArrayList<>();
        try (JarFile jar = connection.getJarFile())
        {
            List<String> names = jar.stream()
                    .map(JarEntry::getName)
                    .filter(name -> name.startsWith(prefix))
                    .filter(name -> name.length() > prefix.length() && name.indexOf('/', prefix.length()) < 0)
                    .filter(name -> name.endsWith(".json"))
                    .sorted()
                    .toList();
            for (String name : names)
            {
                JarEntry entry = jar.getJarEntry(name);
                if (entry == null) continue;
                try (InputStream in = jar.getInputStream(entry))
                {
                    documents.add(new JsonDocument(name, new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                }
                catch (IOException e)
                {
                    errors.add("cannot read " + name + ": " + describe(e));
                }
            }
        }
        return documents;
    }
}
