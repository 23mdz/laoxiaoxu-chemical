package com.chemical.content;

import com.chemical.api.Substance;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.chemistry.ElementRegistry;
import com.chemical.chemistry.SubstanceLayersRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * P3b-0 provider/source ownership model (ADR-001 D2 and section 4.2).
 *
 * <p>Ownership is decided by where content comes from, not by inspecting the
 * shape of an id. The base-JAR source catalog is the three bundled data
 * directories: their non-water substances, reactions and apparatus are
 * {@link Provider#OFFICIAL}; {@code water}, the 60-element table and the
 * element-derived substances are {@link Provider#CORE}. Everything else,
 * including content contributed by a content pack from a mod, config or
 * hot-reload directory, is {@link Provider#EXTERNAL}. An active content pack
 * that replaces a legacy official id (manifest deletion plus a new definition)
 * therefore owns that id as external; the water contract stays core.</p>
 *
 * <p>Known boundary of this slice: the legacy config directories
 * ({@code config/chemical/substances|reactions|apparatus}) are external for new
 * ids, but a config file that overwrites an existing base official id is not
 * distinguishable here because those loaders do not record a source. Source
 * tagging for that in-place config override belongs to the P3b provider
 * migration; this query never changes what those loaders load.</p>
 *
 * <p>The model is read-only metadata. It does not load, move, enable or
 * disable content, and no gameplay, guide or loader path consults it. It is
 * deliberately <em>not</em> part of the stable {@code com.chemical.api} 1.1.0
 * surface (see {@link ApiVersion}); exposing it there would be an additive
 * MINOR change. Runtime presence and control-plane state live in
 * {@link ContentAvailability}.</p>
 */
public final class ContentOwnership
{
    /** Content kinds this P3b-0 slice can classify. */
    public enum Kind
    {
        /** The 60-element table; every known element is core. */
        ELEMENT,
        /** Runtime substance ids (authored, element-derived and pack ids). */
        SUBSTANCE,
        /** Runtime reaction ids. */
        REACTION,
        /** Runtime apparatus ids (legacy types and family ids). */
        APPARATUS
    }

    /** Source owner of one content id. */
    public enum Provider
    {
        /** Platform contract: {@code water}, the 60 elements and element substances. */
        CORE,
        /** Bundled base-JAR content owned by the logical {@code chemical_official} pack. */
        OFFICIAL,
        /** Mod/config/content-pack content, including replacements of legacy ids. */
        EXTERNAL
    }

    private static final String REACTIONS_DIRECTORY = "data/chemical/reactions";
    private static final String SUBSTANCES_DIRECTORY = "data/chemical/substances";
    private static final String APPARATUS_DIRECTORY = "assets/chemical/apparatus";
    private static final String TEMPLATE_CONDITIONS_FILE = "template_conditions.json";
    private static final int MAX_DIAGNOSTICS = 24;

    private static volatile Catalog catalog;

    private ContentOwnership()
    {
    }

    /**
     * Immutable base-JAR source catalog: the core sets and the bundled
     * official ids. It never contains ids that only exist at runtime.
     */
    private record Catalog(Set<String> coreElements,
                           Set<String> coreSubstances,
                           Set<String> officialSubstances,
                           Set<String> officialReactions,
                           Set<String> officialApparatus,
                           List<String> diagnostics)
    {
        private Catalog
        {
            coreElements = Set.copyOf(coreElements);
            coreSubstances = Set.copyOf(coreSubstances);
            officialSubstances = Set.copyOf(officialSubstances);
            officialReactions = Set.copyOf(officialReactions);
            officialApparatus = Set.copyOf(officialApparatus);
            diagnostics = List.copyOf(diagnostics);
        }
    }

    /**
     * Current provider of one id. Blank or unknown ids are reported as
     * external (never core/official); the result is never {@code null}.
     */
    public static Provider provider(Kind kind, String id)
    {
        Objects.requireNonNull(kind, "kind");
        if (id == null || id.isBlank()) return Provider.EXTERNAL;
        String normalized = id.trim();

        // The water contract is core and cannot be re-owned by a pack (P3a
        // already ignores deletion attempts; this model keeps it core too).
        if (kind == Kind.SUBSTANCE && CoreContent.WATER.equals(normalized))
            return Provider.CORE;

        // An active content pack owns what it actually contributes, by source.
        String pack = activePackOwner(kind, normalized);
        if (pack != null)
        {
            if (PackIdentity.BASE_OFFICIAL_ID.equals(pack))
            {
                Catalog current = catalog();
                if (kind == Kind.SUBSTANCE && current.coreSubstances().contains(normalized))
                    return Provider.CORE;
                return Provider.OFFICIAL;
            }
            return Provider.EXTERNAL;
        }

        Catalog current = catalog();
        return switch (kind)
        {
            case ELEMENT -> current.coreElements().contains(normalized)
                    ? Provider.CORE : Provider.EXTERNAL;
            case SUBSTANCE -> current.coreSubstances().contains(normalized)
                    ? Provider.CORE
                    : current.officialSubstances().contains(normalized)
                            ? Provider.OFFICIAL : Provider.EXTERNAL;
            case REACTION -> current.officialReactions().contains(normalized)
                    ? Provider.OFFICIAL : Provider.EXTERNAL;
            case APPARATUS -> current.officialApparatus().contains(normalized)
                    ? Provider.OFFICIAL : Provider.EXTERNAL;
        };
    }

    /** Base-JAR official ids of a kind; empty for elements. */
    public static Set<String> officialIds(Kind kind)
    {
        Objects.requireNonNull(kind, "kind");
        return switch (kind)
        {
            case ELEMENT -> Set.of();
            case SUBSTANCE -> catalog().officialSubstances();
            case REACTION -> catalog().officialReactions();
            case APPARATUS -> catalog().officialApparatus();
        };
    }

    /**
     * Core ids of a kind: the 60 element symbols, or {@code water} plus the
     * 60-element catalogue's substance records (62 currently: 58 generated
     * {@code element_<symbol>} records and 4 explicit profiles). Reactions and
     * apparatus have no core ids.
     */
    public static Set<String> coreIds(Kind kind)
    {
        Objects.requireNonNull(kind, "kind");
        return switch (kind)
        {
            case ELEMENT -> catalog().coreElements();
            case SUBSTANCE -> catalog().coreSubstances();
            case REACTION, APPARATUS -> Set.of();
        };
    }

    /** Current ownership view of every known id of a kind, including runtime and pack ids. */
    public static Map<String, Provider> providers(Kind kind)
    {
        Objects.requireNonNull(kind, "kind");
        Catalog current = catalog();
        Set<String> ids = new TreeSet<>();
        switch (kind)
        {
            case ELEMENT -> ids.addAll(current.coreElements());
            case SUBSTANCE ->
            {
                ids.addAll(current.coreSubstances());
                ids.addAll(current.officialSubstances());
                for (Substance substance : SubstanceManager.all()) ids.add(substance.id());
                addActivePackIds(ids, kind);
            }
            case REACTION ->
            {
                ids.addAll(current.officialReactions());
                for (Reaction reaction : ReactionRegistry.all()) ids.add(reaction.id());
                addActivePackIds(ids, kind);
            }
            case APPARATUS ->
            {
                ids.addAll(current.officialApparatus());
                for (ApparatusType type : ApparatusRegistry.all()) ids.add(type.id());
            }
        }
        Map<String, Provider> result = new TreeMap<>();
        for (String id : ids) result.put(id, provider(kind, id));
        return Collections.unmodifiableMap(result);
    }

    /** Ids of a kind that currently resolve to {@code provider}. */
    public static Set<String> ids(Kind kind, Provider provider)
    {
        Objects.requireNonNull(provider, "provider");
        Set<String> selected = new TreeSet<>();
        for (Map.Entry<String, Provider> entry : providers(kind).entrySet())
            if (entry.getValue() == provider) selected.add(entry.getKey());
        return Collections.unmodifiableSet(selected);
    }

    /**
     * Bounded diagnostics from the base-JAR source scan (missing/unreadable
     * bundled files). Empty in a healthy checkout.
     */
    public static List<String> diagnostics()
    {
        return catalog().diagnostics();
    }

    /**
     * Test hook: drops the cached base-JAR source catalog so a test that
     * reloads the bundled data sees the reloaded source sets.
     */
    static void clearCachedCatalogForTests()
    {
        catalog = null;
    }

    /**
     * Active content pack that currently contributes {@code id}, if any.
     * Package-private: the availability query uses it to apply the pack's
     * control-plane disable state. A pack only owns an id while the id is
     * actually present in the runtime table.
     */
    static String activePackOwner(Kind kind, String id)
    {
        if (kind == Kind.ELEMENT || id == null || id.isBlank()) return null;
        String normalized = id.trim();
        for (ContentPackLoader.AppliedPack pack : ContentPackLoader.activeAppliedPacks())
        {
            switch (kind)
            {
                case SUBSTANCE ->
                {
                    if (pack.substanceIds().contains(normalized)
                            && SubstanceManager.get(normalized).isPresent())
                        return pack.packId();
                }
                case REACTION ->
                {
                    if (pack.reactionIds().contains(normalized)
                            && ReactionRegistry.get(normalized).isPresent())
                        return pack.packId();
                }
                default ->
                {
                }
            }
        }
        return null;
    }

    private static void addActivePackIds(Set<String> ids, Kind kind)
    {
        for (ContentPackLoader.AppliedPack pack : ContentPackLoader.activeAppliedPacks())
        {
            if (kind == Kind.SUBSTANCE) ids.addAll(pack.substanceIds());
            else if (kind == Kind.REACTION) ids.addAll(pack.reactionIds());
        }
    }

    private static Catalog catalog()
    {
        Catalog current = catalog;
        if (current != null) return current;
        synchronized (ContentOwnership.class)
        {
            current = catalog;
            if (current == null)
            {
                current = buildCatalog();
                catalog = current;
            }
        }
        return current;
    }

    private static Catalog buildCatalog()
    {
        List<String> diagnostics = new ArrayList<>();
        Set<String> coreElements = new LinkedHashSet<>();
        try
        {
            coreElements.addAll(ElementRegistry.symbols());
        }
        catch (RuntimeException | LinkageError e)
        {
            addDiagnostic(diagnostics, "cannot read the core element table: " + message(e));
        }

        Set<String> coreSubstances = new LinkedHashSet<>();
        coreSubstances.add(CoreContent.WATER);
        try
        {
            coreSubstances.addAll(SubstanceLayersRegistry.substances().keySet());
        }
        catch (RuntimeException | LinkageError e)
        {
            addDiagnostic(diagnostics, "cannot read the core element substances: " + message(e));
        }

        Set<String> officialSubstances = readSubstanceIds(diagnostics);
        officialSubstances.removeAll(coreSubstances);
        return new Catalog(coreElements, coreSubstances, officialSubstances,
                readReactionIds(diagnostics), readApparatusIds(diagnostics),
                capped(diagnostics));
    }

    private static Set<String> readSubstanceIds(List<String> diagnostics)
    {
        Set<String> ids = new LinkedHashSet<>();
        for (ElementRegistry.JsonDocument document : readDocuments(SUBSTANCES_DIRECTORY, diagnostics))
        {
            JsonArray entries = entries(parse(document, diagnostics), "substances");
            if (entries == null) continue;
            collectIds(entries, ids);
        }
        return ids;
    }

    private static Set<String> readReactionIds(List<String> diagnostics)
    {
        Set<String> ids = new LinkedHashSet<>();
        for (ElementRegistry.JsonDocument document : readDocuments(REACTIONS_DIRECTORY, diagnostics))
        {
            if (TEMPLATE_CONDITIONS_FILE.equals(fileName(document.source()))) continue;
            JsonArray entries = entries(parse(document, diagnostics), "reactions");
            // A root document without a reactions array is a template catalog,
            // never a reaction document (same rule as ReactionRegistry).
            if (entries == null) continue;
            collectIds(entries, ids);
        }
        return ids;
    }

    private static Set<String> readApparatusIds(List<String> diagnostics)
    {
        Set<String> ids = new LinkedHashSet<>();
        for (ElementRegistry.JsonDocument document : readDocuments(APPARATUS_DIRECTORY, diagnostics))
        {
            String name = fileName(document.source());
            if ("aliases.json".equals(name)) continue;
            JsonElement root = parse(document, diagnostics);
            if (root == null) continue;
            if ("families.json".equals(name))
            {
                if (!root.isJsonObject()) continue;
                JsonElement families = root.getAsJsonObject().get("families");
                if (families == null || !families.isJsonArray()) continue;
                for (JsonElement element : families.getAsJsonArray())
                {
                    if (element == null || !element.isJsonObject()) continue;
                    JsonObject family = element.getAsJsonObject();
                    addString(family.get("id"), ids);
                    JsonElement variants = family.get("variants");
                    if (variants != null && variants.isJsonArray())
                        for (JsonElement variant : variants.getAsJsonArray())
                            addString(variant, ids);
                }
                continue;
            }
            JsonArray entries = entries(root, "apparatus");
            if (entries == null) continue;
            collectIds(entries, ids);
        }
        return ids;
    }

    private static List<ElementRegistry.JsonDocument> readDocuments(String directory,
                                                                     List<String> diagnostics)
    {
        List<String> errors = new ArrayList<>();
        try
        {
            List<ElementRegistry.JsonDocument> documents =
                    ElementRegistry.readClasspathDocuments(directory, errors);
            for (String error : errors) addDiagnostic(diagnostics, error);
            return documents;
        }
        catch (IOException | RuntimeException | LinkageError e)
        {
            addDiagnostic(diagnostics, "cannot read bundled " + directory + ": " + message(e));
            return List.of();
        }
    }

    private static JsonElement parse(ElementRegistry.JsonDocument document,
                                     List<String> diagnostics)
    {
        try
        {
            return JsonParser.parseString(document.json());
        }
        catch (RuntimeException e)
        {
            addDiagnostic(diagnostics, "cannot parse " + fileName(document.source()) + ": "
                    + message(e));
            return null;
        }
    }

    private static JsonArray entries(JsonElement root, String arrayKey)
    {
        if (root == null) return null;
        if (root.isJsonArray()) return root.getAsJsonArray();
        if (!root.isJsonObject()) return null;
        JsonElement array = root.getAsJsonObject().get(arrayKey);
        return array != null && array.isJsonArray() ? array.getAsJsonArray() : null;
    }

    private static void collectIds(JsonArray entries, Set<String> ids)
    {
        for (JsonElement element : entries)
        {
            if (element == null || !element.isJsonObject()) continue;
            addString(element.getAsJsonObject().get("id"), ids);
        }
    }

    private static void addString(JsonElement element, Set<String> ids)
    {
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString()) return;
        String value = element.getAsString().trim();
        if (!value.isEmpty()) ids.add(value);
    }

    private static String fileName(String source)
    {
        String text = source == null ? "" : source.replace('\\', '/');
        int slash = text.lastIndexOf('/');
        return slash >= 0 ? text.substring(slash + 1) : text;
    }

    private static void addDiagnostic(List<String> diagnostics, String message)
    {
        if (diagnostics == null || message == null || message.isBlank()) return;
        if (diagnostics.size() < MAX_DIAGNOSTICS) diagnostics.add(message);
    }

    private static List<String> capped(List<String> diagnostics)
    {
        if (diagnostics == null) return List.of();
        return diagnostics.size() <= MAX_DIAGNOSTICS
                ? List.copyOf(diagnostics) : List.copyOf(diagnostics.subList(0, MAX_DIAGNOSTICS));
    }

    private static String message(Throwable error)
    {
        String message = error == null ? null : error.getMessage();
        return message == null || message.isBlank()
                ? (error == null ? "unknown error" : error.getClass().getSimpleName())
                : message;
    }
}
