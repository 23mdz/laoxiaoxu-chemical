package com.chemical.chemistry;

import com.chemical.chemistry.SubstanceLayers.Bond;
import com.chemical.chemistry.SubstanceLayers.ElementalSubstance;
import com.chemical.chemistry.SubstanceLayers.EstimationStatus;
import com.chemical.chemistry.SubstanceLayers.Evidence;
import com.chemical.chemistry.SubstanceLayers.Origin;
import com.chemical.chemistry.SubstanceLayers.PhysicalProperties;
import com.chemical.chemistry.SubstanceLayers.Property;
import com.chemical.chemistry.SubstanceLayers.Structure;
import com.chemical.chemistry.SubstanceLayers.StructureKind;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * V14-03 loader and catalog for the five-layer elemental model.
 *
 * <p>Layer 1 comes from {@link ElementRegistry}. Layer 2 records are read from
 * {@code data/chemical/elements/profiles/*.json}; each file names one element
 * and supplies one or more explicit substances (allotropes). The other layers
 * live inside those records, as described by {@link SubstanceLayers}.</p>
 *
 * <p><b>Automatic generation is only a default.</b> Every element without an
 * explicit profile gets exactly one {@link Origin#GENERATED} placeholder with
 * formula = symbol, unknown structure, no properties and UNKNOWN evidence.
 * It never claims a molecular/crystal model. {@link ElementSubstances} installs
 * the placeholders as default {@code SubstanceManager} entries at startup and
 * reload; authored substance data loaded afterwards can override them. Explicit
 * data for an element suppresses its
 * placeholder completely; two explicit C records (graphite, diamond) and two
 * explicit O records (O2, O3) demonstrate this. {@link #applyProfile(String,
 * String)} can add/override explicit records at runtime; overriding the
 * placeholder of an element removes that placeholder.</p>
 *
 * <p>Malformed data never throws out of a load or override call. A bad element
 * file is skipped by {@link ElementRegistry}; a bad profile file is skipped as
 * a whole and its errors are reported in {@link LoadReport#errors()}.</p>
 */
public final class SubstanceLayersRegistry
{
    /** Classpath directory containing element definitions and optional profiles. */
    public static final String RESOURCE_DIR = ElementRegistry.RESOURCE_DIR;
    /** Classpath subdirectory containing explicit layer-2..5 profiles. */
    public static final String PROFILE_DIR = RESOURCE_DIR + "/profiles";
    /** Prefix used for auto-generated placeholder ids. */
    public static final String DEFAULT_ID_PREFIX = "element_";

    /**
     * Result of a load/override call. {@code elements} is the layer-1 count;
     * explicit/generated refer to layer-2 records.
     */
    public record LoadReport(int elements,
                             int explicitSubstances,
                             int generatedSubstances,
                             List<String> errors)
    {
        public LoadReport
        {
            errors = errors == null ? List.of() : List.copyOf(errors);
        }

        public boolean ok()
        {
            return errors.isEmpty();
        }

        public int substances()
        {
            return explicitSubstances + generatedSubstances;
        }
    }

    private record Catalog(Map<String, ElementalSubstance> byId,
                           Map<String, List<ElementalSubstance>> byElement,
                           int explicitCount,
                           int generatedCount,
                           List<String> errors)
    {
        private static final Catalog EMPTY = new Catalog(Map.of(), Map.of(), 0, 0, List.of());
    }

    private static volatile Catalog catalog = Catalog.EMPTY;
    private static volatile boolean loaded = false;

    private SubstanceLayersRegistry()
    {
    }

    // --------------------------------------------------------------- loading ----

    /** Loads the shipped element and profile data once. */
    public static synchronized LoadReport loadBuiltin()
    {
        if (loaded) return report(catalog);
        return reload();
    }

    /** Clears the catalog and reloads the bundled element and profile data. */
    public static synchronized LoadReport reload()
    {
        ElementRegistry.LoadReport elementReport = ElementRegistry.reload();
        List<String> errors = new ArrayList<>(elementReport.errors());
        List<ElementalSubstance> explicit = readClasspathProfiles(errors);
        Catalog next = buildCatalog(explicit, errors);
        catalog = next;
        loaded = true;
        return report(next);
    }

    /**
     * Loads elements from {@code directory} and explicit profiles from its
     * {@code profiles/} subdirectory. Used by tests and by future data-pack
     * integration; the bundled table is replaced.
     */
    public static synchronized LoadReport loadDirectory(Path directory)
    {
        ElementRegistry.LoadReport elementReport = ElementRegistry.loadDirectory(directory);
        List<String> errors = new ArrayList<>(elementReport.errors());
        List<ElementRegistry.JsonDocument> documents = List.of();
        if (directory != null)
        {
            Path profiles = directory.resolve("profiles");
            if (Files.isDirectory(profiles))
            {
                try
                {
                    documents = ElementRegistry.readDirectoryDocuments(profiles, errors);
                }
                catch (IOException e)
                {
                    errors.add("cannot read element profile directory '" + profiles + "': " + describe(e));
                }
            }
        }
        List<ElementalSubstance> explicit = readExplicitDocuments(documents, errors);
        Catalog next = buildCatalog(explicit, errors);
        catalog = next;
        loaded = true;
        return report(next);
    }

    /**
     * Parses one profile document and applies it on top of the current catalog.
     * The document is applied atomically: if any entry is malformed or collides
     * with an existing record of another element, nothing changes and the errors
     * explain why. A valid explicit record for an element replaces that
     * element's auto-generated placeholder; an explicit id is replaced in place.
     *
     * @param json  profile object ({@code element} + {@code substances} array)
     * @param where label used in error messages
     */
    public static synchronized LoadReport applyProfile(String json, String where)
    {
        if (!loaded) loadBuiltin();
        String label = where == null || where.isBlank() ? "profile" : where;
        List<String> errors = new ArrayList<>();
        List<ElementalSubstance> incoming = parseProfileText(json, label, errors);
        Catalog current = catalog;

        if (!errors.isEmpty() || incoming.isEmpty())
        {
            Catalog next = new Catalog(current.byId(), current.byElement(), current.explicitCount(),
                    current.generatedCount(), List.copyOf(errors));
            catalog = next;
            return report(next);
        }

        Map<String, ElementalSubstance> byId = new LinkedHashMap<>(current.byId());
        List<String> conflicts = new ArrayList<>();
        for (ElementalSubstance substance : incoming)
        {
            ElementalSubstance existing = byId.get(substance.id());
            if (existing != null && !existing.elementSymbol().equals(substance.elementSymbol()))
            {
                conflicts.add(label + ": substance id '" + substance.id() + "' already belongs to element "
                        + existing.elementSymbol() + "; profile not applied");
            }
        }
        if (!conflicts.isEmpty())
        {
            errors.addAll(conflicts);
            Catalog next = new Catalog(current.byId(), current.byElement(), current.explicitCount(),
                    current.generatedCount(), List.copyOf(errors));
            catalog = next;
            return report(next);
        }

        for (ElementalSubstance substance : incoming)
        {
            // Any explicit record for an element retires the element's generated
            // placeholder, even when the authored id is different.
            byId.values().removeIf(candidate -> candidate.generated()
                    && candidate.elementSymbol().equals(substance.elementSymbol()));
            byId.put(substance.id(), substance);
        }

        Map<String, List<ElementalSubstance>> byElement = groupByElement(byId);
        int explicitCount = 0;
        for (ElementalSubstance substance : byId.values())
        {
            if (substance.dataBacked()) explicitCount++;
        }
        int generatedCount = byId.size() - explicitCount;
        Catalog next = new Catalog(Collections.unmodifiableMap(byId), byElement, explicitCount,
                generatedCount, List.copyOf(errors));
        catalog = next;
        return report(next);
    }

    // -------------------------------------------------------------- lookups ----

    /** Every loaded elemental substance, keyed by id. */
    public static Map<String, ElementalSubstance> substances()
    {
        ensureLoaded();
        return catalog.byId();
    }

    /** Every loaded elemental substance grouped by layer-1 element symbol. */
    public static Map<String, List<ElementalSubstance>> byElement()
    {
        ensureLoaded();
        return catalog.byElement();
    }

    /**
     * All simple substances of an element, in profile order. For C this is
     * graphite then diamond; for O it is O2 then O3. Unknown symbols return an
     * empty list instead of guessing.
     */
    public static List<ElementalSubstance> forElement(String symbol)
    {
        ensureLoaded();
        if (symbol == null || symbol.isBlank()) return List.of();
        ElementRegistry.Element element = ElementRegistry.find(symbol).orElse(null);
        if (element == null) return List.of();
        return catalog.byElement().getOrDefault(element.symbol(), List.of());
    }

    public static Optional<ElementalSubstance> find(String id)
    {
        ensureLoaded();
        if (id == null || id.isBlank()) return Optional.empty();
        return Optional.ofNullable(catalog.byId().get(id.trim()));
    }

    public static int size()
    {
        ensureLoaded();
        return catalog.byId().size();
    }

    public static int explicitCount()
    {
        ensureLoaded();
        return catalog.explicitCount();
    }

    public static int generatedCount()
    {
        ensureLoaded();
        return catalog.generatedCount();
    }

    /** True when the id belongs to an auto-generated placeholder. */
    public static boolean isGenerated(String id)
    {
        return find(id).map(ElementalSubstance::generated).orElse(false);
    }

    /** Errors from the last load/override call. */
    public static List<String> errors()
    {
        ensureLoaded();
        return catalog.errors();
    }

    public static LoadReport lastLoadReport()
    {
        ensureLoaded();
        return report(catalog);
    }

    // -------------------------------------------------------------- internals ----

    private static void ensureLoaded()
    {
        if (!loaded) loadBuiltin();
    }

    private static LoadReport report(Catalog current)
    {
        return new LoadReport(ElementRegistry.size(), current.explicitCount(), current.generatedCount(),
                current.errors());
    }

    private static Catalog buildCatalog(List<ElementalSubstance> explicit, List<String> errors)
    {
        Map<String, List<ElementalSubstance>> explicitByElement = new LinkedHashMap<>();
        for (ElementalSubstance substance : explicit)
        {
            if (!ElementRegistry.isKnown(substance.elementSymbol()))
            {
                errors.add("profile substance '" + substance.id() + "': unknown element '"
                        + substance.elementSymbol() + "'");
                continue;
            }
            explicitByElement.computeIfAbsent(substance.elementSymbol(), key -> new ArrayList<>())
                    .add(substance);
        }

        Map<String, ElementalSubstance> byId = new LinkedHashMap<>();
        Map<String, List<ElementalSubstance>> byElement = new LinkedHashMap<>();
        int explicitCount = 0;
        int generatedCount = 0;
        for (ElementRegistry.Element element : ElementRegistry.all())
        {
            List<ElementalSubstance> data = explicitByElement.get(element.symbol());
            if (data != null && !data.isEmpty())
            {
                List<ElementalSubstance> records = List.copyOf(data);
                byElement.put(element.symbol(), records);
                for (ElementalSubstance substance : records)
                {
                    byId.put(substance.id(), substance);
                    explicitCount++;
                }
                continue;
            }
            ElementalSubstance generated = generateDefault(element, byId);
            byId.put(generated.id(), generated);
            byElement.put(element.symbol(), List.of(generated));
            generatedCount++;
        }
        return new Catalog(Collections.unmodifiableMap(byId), Collections.unmodifiableMap(byElement),
                explicitCount, generatedCount, List.copyOf(errors));
    }

    private static ElementalSubstance generateDefault(ElementRegistry.Element element,
                                                      Map<String, ElementalSubstance> byId)
    {
        String source = "auto-generated default for element " + element.symbol()
                + " (no explicit substance data)";
        return new ElementalSubstance(defaultId(element, byId), element.symbol(), element.symbol(),
                element.name(), element.nameZh(), "", Structure.unknown(source),
                PhysicalProperties.none(), Evidence.unknown(source), Origin.GENERATED);
    }

    private static String defaultId(ElementRegistry.Element element, Map<String, ElementalSubstance> byId)
    {
        String base = DEFAULT_ID_PREFIX + element.symbol().toLowerCase(Locale.ROOT);
        if (!byId.containsKey(base)) return base;
        String withAtomicNumber = base + "_" + element.atomicNumber();
        if (!byId.containsKey(withAtomicNumber)) return withAtomicNumber;
        int suffix = 2;
        while (byId.containsKey(withAtomicNumber + "_" + suffix)) suffix++;
        return withAtomicNumber + "_" + suffix;
    }

    private static Map<String, List<ElementalSubstance>> groupByElement(Map<String, ElementalSubstance> byId)
    {
        Map<String, List<ElementalSubstance>> grouped = new LinkedHashMap<>();
        for (ElementalSubstance substance : byId.values())
        {
            grouped.computeIfAbsent(substance.elementSymbol(), key -> new ArrayList<>()).add(substance);
        }
        Map<String, List<ElementalSubstance>> immutable = new LinkedHashMap<>();
        for (Map.Entry<String, List<ElementalSubstance>> entry : grouped.entrySet())
        {
            immutable.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return Collections.unmodifiableMap(immutable);
    }

    private static List<ElementalSubstance> readClasspathProfiles(List<String> errors)
    {
        List<ElementRegistry.JsonDocument> documents;
        try
        {
            documents = ElementRegistry.readClasspathDocuments(PROFILE_DIR, errors);
        }
        catch (FileNotFoundException e)
        {
            // A dataset with no profile directory is valid: every element simply
            // gets its generated placeholder.
            return List.of();
        }
        catch (IOException e)
        {
            errors.add("cannot read element profile directory '" + PROFILE_DIR + "': " + describe(e));
            return List.of();
        }
        return readExplicitDocuments(documents, errors);
    }

    private static List<ElementalSubstance> readExplicitDocuments(List<ElementRegistry.JsonDocument> documents,
                                                                  List<String> errors)
    {
        Map<String, String> idSources = new HashMap<>();
        List<ElementalSubstance> accepted = new ArrayList<>();
        for (ElementRegistry.JsonDocument document : documents)
        {
            List<String> fileErrors = new ArrayList<>();
            List<ElementalSubstance> parsed = parseProfileDocument(document, fileErrors);
            if (!fileErrors.isEmpty())
            {
                errors.addAll(fileErrors);
                continue;
            }
            List<String> conflicts = new ArrayList<>();
            for (ElementalSubstance substance : parsed)
            {
                String previous = idSources.get(substance.id());
                if (previous != null)
                {
                    conflicts.add(document.source() + ": duplicate substance id '" + substance.id()
                            + "' (already defined in " + previous + "); skipping file");
                }
            }
            if (!conflicts.isEmpty())
            {
                errors.addAll(conflicts);
                continue;
            }
            for (ElementalSubstance substance : parsed)
            {
                accepted.add(substance);
                idSources.put(substance.id(), document.source());
            }
        }
        return accepted;
    }

    private static List<ElementalSubstance> parseProfileText(String json, String label, List<String> errors)
    {
        if (json == null || json.isBlank())
        {
            errors.add(label + ": empty profile document");
            return List.of();
        }
        return parseProfileDocument(new ElementRegistry.JsonDocument(label, json), errors);
    }

    private static List<ElementalSubstance> parseProfileDocument(ElementRegistry.JsonDocument document,
                                                                  List<String> errors)
    {
        List<String> local = new ArrayList<>();
        String source = document.source();
        List<ElementalSubstance> parsed = new ArrayList<>();
        if (document.json() == null || document.json().isBlank())
        {
            errors.add(source + ": empty profile document");
            return List.of();
        }

        JsonElement root;
        try
        {
            root = JsonParser.parseString(document.json());
        }
        catch (RuntimeException e)
        {
            errors.add(source + ": " + describe(e));
            return List.of();
        }
        if (root == null || !root.isJsonObject())
        {
            errors.add(source + ": root must be a JSON object");
            return List.of();
        }

        JsonObject object = root.getAsJsonObject();
        String symbol;
        try
        {
            symbol = requiredText(object, "element");
        }
        catch (RuntimeException e)
        {
            errors.add(source + ": " + describe(e));
            return List.of();
        }
        ElementRegistry.Element element = ElementRegistry.find(symbol).orElse(null);
        if (element == null)
        {
            errors.add(source + ": unknown element '" + symbol + "'");
            return List.of();
        }

        JsonElement substancesElement = object.get("substances");
        if (substancesElement == null || !substancesElement.isJsonArray())
        {
            errors.add(source + ": missing required array 'substances'");
            return List.of();
        }

        Set<String> idsInFile = new HashSet<>();
        int index = 0;
        for (JsonElement elementValue : substancesElement.getAsJsonArray())
        {
            String where = source + " substances[" + index++ + "]";
            if (elementValue == null || !elementValue.isJsonObject())
            {
                local.add(where + ": entry must be a JSON object");
                continue;
            }
            try
            {
                ElementalSubstance substance = parseSubstance(elementValue.getAsJsonObject(), element);
                if (!idsInFile.add(substance.id()))
                {
                    local.add(where + ": duplicate substance id '" + substance.id() + "'");
                    continue;
                }
                parsed.add(substance);
            }
            catch (RuntimeException e)
            {
                local.add(where + ": " + describe(e));
            }
        }

        if (!local.isEmpty())
        {
            errors.addAll(local);
            return List.of();
        }
        return parsed;
    }

    private static ElementalSubstance parseSubstance(JsonObject json, ElementRegistry.Element element)
    {
        String id = requiredText(json, "id");
        String formula = requiredText(json, "formula");
        String name = requiredText(json, "name");
        String nameZh = requiredText(json, "name_zh");
        String allotrope = optionalText(json, "allotrope", "");
        Evidence evidence = parseEvidence(json, "substance");
        Structure structure = parseStructure(requiredObject(json, "structure"));
        PhysicalProperties properties = parseProperties(requiredObject(json, "properties"));
        return new ElementalSubstance(id, element.symbol(), formula, name, nameZh, allotrope,
                structure, properties, evidence, Origin.DATA);
    }

    private static Structure parseStructure(JsonObject json)
    {
        String kindRaw = requiredText(json, "kind");
        StructureKind kind = StructureKind.fromJson(kindRaw)
                .orElseThrow(() -> new IllegalArgumentException("unknown structure kind '" + kindRaw + "'"));
        List<String> atoms = optionalStringList(json, "atoms");
        List<Bond> bonds = parseBonds(json);
        String crystalSystem = optionalText(json, "crystal_system", "");
        String description = optionalText(json, "description", "");
        Evidence evidence = parseEvidence(json, "structure");
        return new Structure(kind, atoms, bonds, crystalSystem, description, evidence);
    }

    private static List<Bond> parseBonds(JsonObject json)
    {
        JsonElement value = json.get("bonds");
        if (value == null || value.isJsonNull()) return List.of();
        if (!value.isJsonArray())
            throw new IllegalArgumentException("field 'bonds' must be an array");
        List<Bond> bonds = new ArrayList<>();
        int index = 0;
        for (JsonElement element : value.getAsJsonArray())
        {
            String where = "bond[" + index++ + "]";
            if (element == null || !element.isJsonObject())
                throw new IllegalArgumentException(where + " must be an object");
            JsonObject bond = element.getAsJsonObject();
            int first = requiredInt(bond, "first");
            int second = requiredInt(bond, "second");
            int order = requiredInt(bond, "order");
            try
            {
                bonds.add(new Bond(first, second, order));
            }
            catch (RuntimeException e)
            {
                throw new IllegalArgumentException(where + ": " + describe(e), e);
            }
        }
        return bonds;
    }

    private static PhysicalProperties parseProperties(JsonObject json)
    {
        List<Property> properties = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : json.entrySet())
        {
            String name = entry.getKey();
            if (name == null || name.isBlank())
                throw new IllegalArgumentException("property name must not be blank");
            if (entry.getValue() == null || !entry.getValue().isJsonObject())
                throw new IllegalArgumentException("property '" + name + "' must be an object");
            try
            {
                JsonObject property = entry.getValue().getAsJsonObject();
                double value = requiredNumber(property, "value");
                String unit = requiredText(property, "unit");
                Evidence evidence = parseEvidence(property, "property '" + name + "'");
                properties.add(new Property(name, value, unit, evidence));
            }
            catch (RuntimeException e)
            {
                throw new IllegalArgumentException("property '" + name + "': " + describe(e), e);
            }
        }
        return new PhysicalProperties(properties);
    }

    private static Evidence parseEvidence(JsonObject json, String what)
    {
        String statusRaw = requiredText(json, "status");
        EstimationStatus status = EstimationStatus.fromJson(statusRaw)
                .orElseThrow(() -> new IllegalArgumentException(what + ": invalid status '" + statusRaw + "'"));
        String source = requiredText(json, "source");
        return new Evidence(status, source);
    }

    private static JsonObject requiredObject(JsonObject json, String field)
    {
        JsonElement value = json.get(field);
        if (value == null || value.isJsonNull())
            throw new IllegalArgumentException("missing required field '" + field + "'");
        if (!value.isJsonObject())
            throw new IllegalArgumentException("field '" + field + "' must be an object");
        return value.getAsJsonObject();
    }

    private static String requiredText(JsonObject json, String field)
    {
        if (json == null) throw new IllegalArgumentException("object must not be null");
        JsonElement value = json.get(field);
        if (value == null || value.isJsonNull())
            throw new IllegalArgumentException("missing required field '" + field + "'");
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("field '" + field + "' must be a string");
        String text = value.getAsString().trim();
        if (text.isEmpty())
            throw new IllegalArgumentException("field '" + field + "' must not be blank");
        return text;
    }

    private static String optionalText(JsonObject json, String field, String fallback)
    {
        JsonElement value = json.get(field);
        if (value == null || value.isJsonNull()) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("field '" + field + "' must be a string");
        return value.getAsString().trim();
    }

    private static double requiredNumber(JsonObject json, String field)
    {
        JsonElement value = json.get(field);
        if (value == null || value.isJsonNull())
            throw new IllegalArgumentException("missing required field '" + field + "'");
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("field '" + field + "' must be a number");
        double number = value.getAsDouble();
        if (!Double.isFinite(number))
            throw new IllegalArgumentException("field '" + field + "' must be finite");
        return number;
    }

    private static int requiredInt(JsonObject json, String field)
    {
        JsonElement value = json.get(field);
        if (value == null || value.isJsonNull())
            throw new IllegalArgumentException("missing required field '" + field + "'");
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("field '" + field + "' must be a number");
        double number = value.getAsDouble();
        if (!Double.isFinite(number) || number != Math.rint(number)
                || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE)
            throw new IllegalArgumentException("field '" + field + "' must be an integer");
        return (int) number;
    }

    private static List<String> optionalStringList(JsonObject json, String field)
    {
        JsonElement value = json.get(field);
        if (value == null || value.isJsonNull()) return List.of();
        if (!value.isJsonArray())
            throw new IllegalArgumentException("field '" + field + "' must be an array");
        List<String> values = new ArrayList<>();
        int index = 0;
        for (JsonElement element : value.getAsJsonArray())
        {
            if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("field '" + field + "[" + index + "]' must be a string");
            values.add(element.getAsString().trim());
            index++;
        }
        return values;
    }

    private static String describe(Throwable error)
    {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }
}
