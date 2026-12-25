package com.chemical.chemistry.template;

import com.chemical.chemistry.FormulaParser;
import com.chemical.core.species.impl.ConservationValidator;
import com.chemical.core.species.impl.ConservationValidator.Component;
import com.chemical.core.species.impl.ConservationValidator.Kind;
import com.chemical.core.species.impl.ConservationValidator.Report;
import com.chemical.core.species.impl.ConservationValidator.Violation;
import com.chemical.chemistry.template.ReactionFamilyTemplate.Amount;
import com.chemical.chemistry.template.ReactionFamilyTemplate.Family;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * V3.1/V15: the classpath registry of the forty reaction-family templates.
 *
 * <p>Bundled templates live in {@code data/chemical/reactions/templates} and
 * are loaded from the classpath; {@code index.json} lists the forty files
 * (the base {@code <family>.json} plus authored variants). Loading validates every field through
 * {@link ReactionFamilyTemplate}; the validating overloads additionally run
 * the mass/element/charge gate of
 * {@link ConservationValidator#check(Collection, Collection)} against a caller
 * supplied {@link SpeciesLookup} (the game command passes the live substance
 * table, tests pass the shipped JSON). A template whose stoichiometry does not
 * balance is rejected: the load throws and nothing is silently repaired.</p>
 *
 * <p>Data packs and content packs extend or override the shipped set through
 * {@link #loadJson(String, String)} / {@link #loadJson(String, String, SpeciesLookup)}
 * (a document may hold one template or a {@code templates} array; later
 * documents win on a duplicate id) or replace the whole snapshot through
 * {@link #reload(Collection)}. {@link #reload()} restores the bundled
 * forty.</p>
 *
 * <p>The class is plain Java: it never reads Minecraft registries itself, so
 * the JUnit tests load the real resources without a game bootstrap.</p>
 */
public final class ReactionTemplateRegistry
{
    /** Classpath directory holding the bundled template documents. */
    public static final String BUILTIN_DIRECTORY = "/data/chemical/reactions/templates";

    private static final String TEMPLATES_KEY = "templates";
    private static final String SCHEMA_KEY = "schema";
    private static final Set<String> DOCUMENT_KEYS = Set.of(SCHEMA_KEY, TEMPLATES_KEY);
    private static final Set<String> TEMPLATE_KEYS = Set.of(
            SCHEMA_KEY,
            "id",
            "name_en",
            "name_zh",
            "family",
            "reactants",
            "products",
            "estimated_delta_g_kj_per_mol",
            "confidence",
            "source",
            "notes");
    private static final Set<String> AMOUNT_KEYS = Set.of("id", "coefficient");

    /** One species fact needed by the conservation gate. */
    public record SpeciesFacts(String id, String formula, double molarMass, int formalCharge)
    {
        public SpeciesFacts
        {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("species id is required");
            if (formula == null || formula.isBlank())
                throw new IllegalArgumentException("species " + id + ": formula is required");
            if (!Double.isFinite(molarMass) || molarMass <= 0.0)
                throw new IllegalArgumentException("species " + id + ": molar mass must be finite and > 0: "
                        + molarMass);
        }
    }

    /** Resolves a substance id to the formula/mass the conservation gate needs. */
    @FunctionalInterface
    public interface SpeciesLookup
    {
        Optional<SpeciesFacts> find(String speciesId);
    }

    /** Immutable snapshot: readers never observe a half-built table. */
    private static volatile Map<String, ReactionFamilyTemplate> templates = Map.of();
    private static volatile boolean loaded;
    /**
     * P3b-3/P3b-5a active-view filter: true hides the bundled official template
     * catalog from every query. Installed from the administrative control plane
     * or the internal test seam; false by default.
     */
    private static volatile boolean officialFilterEnabledForTests;

    private ReactionTemplateRegistry()
    {
    }

    /**
     * Loads the bundled forty once; safe to call on every query.
     *
     * @return the number of templates currently registered
     * @throws IllegalStateException when a bundled document is missing or malformed
     */
    public static synchronized int ensureLoaded()
    {
        if (loaded) return templates.size();
        Map<String, ReactionFamilyTemplate> parsed = index(readBundledTemplates());
        templates = parsed;
        loaded = true;
        return templates.size();
    }

    /** Idempotent field-only load of the bundled templates. */
    public static synchronized int loadBuiltin()
    {
        return ensureLoaded();
    }

    /**
     * Loads the bundled templates and runs the conservation gate over all of
     * them. A violation rejects the load: the caller gets the report and no
     * template is shown.
     */
    public static synchronized int loadBuiltin(SpeciesLookup species)
    {
        ensureLoaded();
        requireConserved(templates.values(), species);
        return templates.size();
    }

    /** Drops the cached table and reloads the bundled forty (field validation only). */
    public static synchronized int reload()
    {
        loaded = false;
        templates = Map.of();
        return ensureLoaded();
    }

    /** Drops the cached table, reloads the bundled forty and re-runs the conservation gate. */
    public static synchronized int reload(SpeciesLookup species)
    {
        loaded = false;
        templates = Map.of();
        ensureLoaded();
        requireConserved(templates.values(), species);
        return templates.size();
    }

    /** Replaces the whole table (data-pack / content-pack snapshots, tests). */
    public static synchronized int reload(Collection<ReactionFamilyTemplate> snapshot)
    {
        templates = index(snapshot);
        loaded = true;
        return templates.size();
    }

    /**
     * Installs or clears the official-catalog filter for the bundled templates
     * (control-plane {@code chemical_official} disable or the internal test
     * seam). Loading and conservation checks keep their raw table, but
     * {@link #all}, {@link #find} and {@link #producing} report nothing while
     * the filter is installed.
     */
    public static synchronized void setOfficialFilterEnabledForTests(boolean enabled)
    {
        officialFilterEnabledForTests = enabled;
    }

    /** True when the official-catalog filter is installed (control plane or test seam). */
    public static boolean isOfficialFilterEnabledForTests()
    {
        return officialFilterEnabledForTests;
    }

    /**
     * Parses one document and merges its templates into the table. A single
     * template object and a {@code {"schema":1,"templates":[...]}} bundle are
     * both accepted; a duplicate id replaces the earlier entry.
     *
     * @return how many templates the document declared
     * @throws IllegalArgumentException when the document or any entry is malformed
     */
    public static synchronized int loadJson(String json, String source)
    {
        List<ReactionFamilyTemplate> parsed = parseDocument(json, source);
        merge(parsed);
        return parsed.size();
    }

    /** Same as {@link #loadJson(String, String)}, then runs the conservation gate on the new entries. */
    public static synchronized int loadJson(String json, String source, SpeciesLookup species)
    {
        List<ReactionFamilyTemplate> parsed = parseDocument(json, source);
        requireConserved(parsed, species);
        merge(parsed);
        return parsed.size();
    }

    /** Every registered template, sorted by id. */
    public static List<ReactionFamilyTemplate> all()
    {
        if (officialFilterEnabledForTests) return List.of();
        ensureLoaded();
        return List.copyOf(templates.values());
    }

    /** Looks one template up by id; empty when unknown. */
    public static Optional<ReactionFamilyTemplate> find(String id)
    {
        if (officialFilterEnabledForTests) return Optional.empty();
        ensureLoaded();
        String key = ReactionFamilyTemplate.normalizeToken(id);
        if (key.isEmpty()) return Optional.empty();
        return Optional.ofNullable(templates.get(key));
    }

    /** Templates whose authored products name the given substance id, sorted by id. */
    public static List<ReactionFamilyTemplate> producing(String substanceId)
    {
        if (officialFilterEnabledForTests) return List.of();
        ensureLoaded();
        String wanted = ReactionFamilyTemplate.normalizeToken(substanceId);
        if (wanted.isEmpty()) return List.of();
        List<ReactionFamilyTemplate> out = new ArrayList<>();
        for (ReactionFamilyTemplate template : templates.values())
            if (template.produces(wanted)) out.add(template);
        return List.copyOf(out);
    }

    /**
     * Mass / element / charge report for one template against the supplied
     * species facts. Unresolvable participants and unparsable formulas become
     * {@link Kind#UNKNOWN_SPECIES} / {@link Kind#INVALID_FORMULA} violations
     * instead of being dropped.
     */
    public static Report validateConservation(ReactionFamilyTemplate template, SpeciesLookup species)
    {
        if (template == null) throw new IllegalArgumentException("reaction template is required");
        if (species == null) throw new IllegalArgumentException("species lookup is required");
        List<Violation> violations = new ArrayList<>();
        List<Component> reactants = components(template.reactants(), species, violations);
        List<Component> products = components(template.products(), species, violations);
        Report balanced = ConservationValidator.check(reactants, products);
        if (violations.isEmpty()) return balanced;
        List<Violation> all = new ArrayList<>(violations);
        all.addAll(balanced.violations());
        return new Report(all);
    }

    // ------------------------------------------------------------- parsing ----

    private static List<ReactionFamilyTemplate> parseDocument(String json, String source)
    {
        String where = source == null || source.isBlank() ? "reaction templates" : source;
        if (json == null || json.isBlank())
            throw new IllegalArgumentException(where + ": reaction template JSON is empty");

        JsonElement root;
        try
        {
            root = JsonParser.parseString(json);
        }
        catch (JsonParseException e)
        {
            throw new IllegalArgumentException(where + ": invalid JSON: " + e.getMessage(), e);
        }
        if (root == null || !root.isJsonObject())
            throw new IllegalArgumentException(where + ": expected a JSON object");

        JsonObject document = root.getAsJsonObject();
        boolean bundle = document.has(TEMPLATES_KEY);
        if (bundle)
        {
            for (String key : document.keySet())
                if (!DOCUMENT_KEYS.contains(key))
                    throw new IllegalArgumentException(where + ": unknown document key '" + key + "'");
            optionalSchema(document, where);
            JsonElement entries = document.get(TEMPLATES_KEY);
            if (entries == null || !entries.isJsonArray())
                throw new IllegalArgumentException(where + ": 'templates' must be an array");
            JsonArray array = entries.getAsJsonArray();
            if (array.isEmpty())
                throw new IllegalArgumentException(where + ": 'templates' must not be empty");
            List<ReactionFamilyTemplate> parsed = new ArrayList<>(array.size());
            Set<String> ids = new java.util.LinkedHashSet<>();
            for (int index = 0; index < array.size(); index++)
            {
                JsonObject entry = requireObject(array.get(index), where + " entries[" + index + "]");
                ReactionFamilyTemplate template = parseTemplate(entry, where + " entries[" + index + "]");
                if (!ids.add(template.id()))
                    throw new IllegalArgumentException(where + ": duplicate template id '" + template.id() + "'");
                parsed.add(template);
            }
            return List.copyOf(parsed);
        }

        return List.of(parseTemplate(document, where));
    }

    private static ReactionFamilyTemplate parseTemplate(JsonObject object, String where)
    {
        for (String key : object.keySet())
            if (!TEMPLATE_KEYS.contains(key))
                throw new IllegalArgumentException(where + ": unknown template key '" + key + "'");
        int schema = requiredInt(object, SCHEMA_KEY, where);
        String id = requiredString(object, "id", where);
        String nameEn = requiredString(object, "name_en", where);
        String nameZh = requiredString(object, "name_zh", where);
        String familyToken = requiredString(object, "family", where);
        Family family = Family.byToken(familyToken);
        if (family == null)
            throw new IllegalArgumentException(where + ": unknown family '" + familyToken
                    + "' (supported: " + String.join(", ", Family.tokens()) + ")");
        List<Amount> reactants = parseSide(object.get("reactants"), "reactants", where);
        List<Amount> products = parseSide(object.get("products"), "products", where);
        double deltaG = requiredNumber(object, "estimated_delta_g_kj_per_mol", where);
        String confidence = requiredString(object, "confidence", where);
        String source = requiredString(object, "source", where);
        String notes = requiredString(object, "notes", where);
        try
        {
            return new ReactionFamilyTemplate(schema, id, nameEn, nameZh, family,
                    reactants, products, deltaG, confidence, source, notes);
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static List<Amount> parseSide(JsonElement value, String field, String templateWhere)
    {
        if (value == null || !value.isJsonArray())
            throw new IllegalArgumentException(templateWhere + ": '" + field + "' must be an array");
        JsonArray array = value.getAsJsonArray();
        if (array.isEmpty())
            throw new IllegalArgumentException(templateWhere + ": '" + field + "' must not be empty");
        List<Amount> out = new ArrayList<>(array.size());
        for (int index = 0; index < array.size(); index++)
        {
            String entryWhere = templateWhere + "." + field + "[" + index + "]";
            JsonObject entry = requireObject(array.get(index), entryWhere);
            for (String key : entry.keySet())
                if (!AMOUNT_KEYS.contains(key))
                    throw new IllegalArgumentException(entryWhere + ": unknown amount key '" + key + "'");
            String id = requiredString(entry, "id", entryWhere);
            double coefficient = requiredNumber(entry, "coefficient", entryWhere);
            try
            {
                out.add(new Amount(id, coefficient));
            }
            catch (IllegalArgumentException e)
            {
                throw new IllegalArgumentException(entryWhere + ": " + e.getMessage(), e);
            }
        }
        return List.copyOf(out);
    }

    private static void merge(Collection<ReactionFamilyTemplate> parsed)
    {
        Map<String, ReactionFamilyTemplate> merged = new LinkedHashMap<>(templates);
        for (ReactionFamilyTemplate template : parsed) merged.put(template.id(), template);
        templates = index(merged.values());
        loaded = true;
    }

    private static Map<String, ReactionFamilyTemplate> index(Collection<ReactionFamilyTemplate> values)
    {
        if (values == null) throw new IllegalArgumentException("reaction template snapshot is required");
        Map<String, ReactionFamilyTemplate> sorted = new TreeMap<>();
        for (ReactionFamilyTemplate template : values)
        {
            if (template == null) throw new IllegalArgumentException("null reaction template");
            ReactionFamilyTemplate previous = sorted.put(template.id(), template);
            if (previous != null)
                throw new IllegalArgumentException("duplicate reaction template id: " + template.id());
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(sorted));
    }

    // --------------------------------------------------------- classpath load ----

    private static List<ReactionFamilyTemplate> readBundledTemplates()
    {
        List<String> files = readBundledIndex();
        if (files != null)
        {
            List<ReactionFamilyTemplate> parsed = new ArrayList<>(files.size());
            for (String name : files)
            {
                String resource = BUILTIN_DIRECTORY + "/" + name;
                String json;
                try (InputStream stream = ReactionTemplateRegistry.class.getResourceAsStream(resource))
                {
                    if (stream == null)
                        throw new IllegalStateException("bundled reaction template not found: " + resource);
                    json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                }
                catch (IOException e)
                {
                    throw new IllegalStateException("failed to read bundled reaction template " + resource, e);
                }
                List<ReactionFamilyTemplate> document = parseDocument(json, "bundled " + resource);
                if (document.size() != 1)
                    throw new IllegalStateException("bundled " + resource + " must hold exactly one template, found "
                            + document.size());
                parsed.add(document.get(0));
            }
            return List.copyOf(parsed);
        }
        List<ReactionFamilyTemplate> parsed = new ArrayList<>(Family.values().length);
        for (Family family : Family.values())
        {
            String resource = BUILTIN_DIRECTORY + "/" + family.token() + ".json";
            String json;
            try (InputStream stream = ReactionTemplateRegistry.class.getResourceAsStream(resource))
            {
                if (stream == null)
                    throw new IllegalStateException("bundled reaction template not found: " + resource);
                json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            }
            catch (IOException e)
            {
                throw new IllegalStateException("failed to read bundled reaction template " + resource, e);
            }
            List<ReactionFamilyTemplate> document = parseDocument(json, "bundled " + resource);
            if (document.size() != 1)
                throw new IllegalStateException("bundled " + resource + " must hold exactly one template, found "
                        + document.size());
            ReactionFamilyTemplate template = document.get(0);
            if (template.family() != family)
                throw new IllegalStateException("bundled " + resource + " declares family '"
                        + template.family().token() + "', expected '" + family.token() + "'");
            parsed.add(template);
        }
        return List.copyOf(parsed);
    }

    /** V15: optional {@code index.json} lists every bundled template file (allows >1 per family). */
    private static List<String> readBundledIndex()
    {
        String resource = BUILTIN_DIRECTORY + "/index.json";
        try (InputStream stream = ReactionTemplateRegistry.class.getResourceAsStream(resource))
        {
            if (stream == null) return null;
            com.google.gson.JsonElement root = JsonParser.parseString(
                    new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            if (!root.isJsonObject()) throw new IllegalStateException("bundled " + resource + " must be an object");
            com.google.gson.JsonElement entries = root.getAsJsonObject().get("files");
            if (entries == null || !entries.isJsonArray())
                throw new IllegalStateException("bundled " + resource + ": 'files' must be an array");
            List<String> names = new ArrayList<>();
            for (com.google.gson.JsonElement entry : entries.getAsJsonArray())
            {
                if (!entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isString())
                    throw new IllegalStateException("bundled " + resource + ": file names must be strings");
                String name = entry.getAsString();
                if (name.isBlank() || name.contains("/") || name.contains("\\") || !name.endsWith(".json"))
                    throw new IllegalStateException("bundled " + resource + ": invalid file name '" + name + "'");
                names.add(name);
            }
            if (names.isEmpty())
                throw new IllegalStateException("bundled " + resource + ": 'files' must not be empty");
            return List.copyOf(names);
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled " + resource, e);
        }
    }

    // ------------------------------------------------------------- conservation ----

    private static void requireConserved(Collection<ReactionFamilyTemplate> candidates, SpeciesLookup species)
    {
        if (species == null)
            throw new IllegalArgumentException("a species lookup is required to validate template conservation");
        List<String> problems = new ArrayList<>();
        for (ReactionFamilyTemplate template : candidates)
        {
            Report report = validateConservation(template, species);
            if (!report.conserved()) problems.add(template.id() + " [" + report.summary() + "]");
        }
        if (!problems.isEmpty())
        {
            int shown = Math.min(3, problems.size());
            String summary = String.join("; ", problems.subList(0, shown));
            if (problems.size() > shown) summary += "; ... " + (problems.size() - shown) + " more";
            throw new IllegalArgumentException("reaction template conservation failed for "
                    + problems.size() + " template(s): " + summary);
        }
    }

    private static List<Component> components(List<Amount> amounts, SpeciesLookup species,
                                              List<Violation> violations)
    {
        List<Component> out = new ArrayList<>(amounts.size());
        for (Amount amount : amounts)
        {
            Optional<SpeciesFacts> found = species.find(amount.id());
            if (found == null || found.isEmpty())
            {
                violations.add(new Violation(Kind.UNKNOWN_SPECIES,
                        "template participant '" + amount.id() + "' has no formula or molar mass"));
                continue;
            }
            SpeciesFacts facts = found.get();
            FormulaParser.Composition composition;
            try
            {
                composition = FormulaParser.parse(facts.formula());
            }
            catch (RuntimeException e)
            {
                violations.add(new Violation(Kind.INVALID_FORMULA,
                        "template participant '" + amount.id() + "' formula '" + facts.formula()
                                + "' cannot be parsed: " + e.getMessage()));
                continue;
            }
            out.add(new Component(amount.id(), facts.formula(), composition.elements(),
                    facts.molarMass(), amount.coefficient(), facts.formalCharge()));
        }
        return out;
    }

    // ------------------------------------------------------------- primitives ----

    private static JsonObject requireObject(JsonElement element, String where)
    {
        if (element == null || !element.isJsonObject())
            throw new IllegalArgumentException(where + ": expected a JSON object");
        return element.getAsJsonObject();
    }

    private static void optionalSchema(JsonObject object, String where)
    {
        if (!object.has(SCHEMA_KEY)) return;
        requiredInt(object, SCHEMA_KEY, where);
    }

    private static String requiredString(JsonObject object, String key, String where)
    {
        JsonElement value = object.get(key);
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive()
                || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + ": missing string '" + key + "'");
        String text = value.getAsString().trim();
        if (text.isEmpty())
            throw new IllegalArgumentException(where + ": string '" + key + "' must not be blank");
        return text;
    }

    private static int requiredInt(JsonObject object, String key, String where)
    {
        JsonElement value = object.get(key);
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive())
            throw new IllegalArgumentException(where + ": missing integer '" + key + "'");
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        if (!primitive.isNumber())
            throw new IllegalArgumentException(where + ": '" + key + "' must be an integer");
        double number = primitive.getAsDouble();
        int integer = (int) number;
        if (!Double.isFinite(number) || integer != number)
            throw new IllegalArgumentException(where + ": '" + key + "' must be an integer");
        return integer;
    }

    private static double requiredNumber(JsonObject object, String key, String where)
    {
        JsonElement value = object.get(key);
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive()
                || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + ": missing number '" + key + "'");
        double number = value.getAsDouble();
        if (!Double.isFinite(number))
            throw new IllegalArgumentException(where + ": '" + key + "' must be finite");
        return number;
    }
}
