package com.chemical.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Manifest of a content pack: {@code content_pack.json} (a data pack / mod
 * resource / standalone pack directory) or {@code config/chemical/content_pack.json}.
 *
 * <p>Schema 1 (the original format) only deletes content:</p>
 * <pre>
 * {"schema_version": 1, "disabled": ["water"], "removed": ["some_reaction"]}
 * </pre>
 *
 * <p>Schema 2 adds a {@code content} section that declares standalone content
 * files, each path relative to the manifest's own directory:</p>
 * <pre>
 * {
 *   "schema_version": 2,
 *   "disabled": [],
 *   "removed": [],
 *   "content": {
 *     "substances":         ["substances.json"],
 *     "functional_groups":  ["patterns.json"],
 *     "reaction_templates": ["templates.json"],
 *     "reactions":          ["reactions.json"],
 *     "routes":             ["routes.json"]
 *   }
 * }
 * </pre>
 *
 * <p>{@code disabled}/{@code removed}/{@code content} are merged across packs
 * (ids and paths are unioned in order). A manifest with a {@code schema_version}
 * newer than {@link #CURRENT_SCHEMA} is parsed but {@link #isSupported()}
 * returns false; the loader rejects it instead of misreading a future format.
 * A schema 1 manifest must not carry a {@code content} section (rejected by
 * {@link #parse(JsonObject)}) so old files keep their exact meaning. A schema 2
 * manifest must not declare a schema 3 kind; only schema 3 (and later) may
 * declare schema 3 kinds, and only schema 4 (and later) may declare the schema 4
 * {@code guides} kind. The merged manifest of a v2 and a v3 declaration keeps
 * the lower schema version (the pre-v3 merge rule) even though it may then carry
 * schema 3 paths: only files actually declared are gated by their own
 * {@code schema_version}.</p>
 *
 * <p>Schema 3 adds five P4 content kinds, each payload file relative to the
 * manifest's own directory:</p>
 * <pre>
 * {
 *   "schema_version": 3,
 *   "content": {
 *     "ionic_reactions":   ["ionic_reactions.json"],
 *     "electrolytes":      ["ions.json"],
 *     "equilibria":        ["acid_base.json"],
 *     "sandbox_templates": ["sandbox_templates.json"],
 *     "chains":            ["chains.json"]
 *   }
 * }
 * </pre>
 *
 * <p>Schema 4 adds one read-only content kind, each payload file relative to
 * the manifest's own directory:</p>
 * <pre>
 * {
 *   "schema_version": 4,
 *   "content": {
 *     "guides": ["guides/lab_manual.json"]
 *   }
 * }
 * </pre>
 *
 * <p>Schema 4 also adds the optional, additive pack identity metadata
 * {@code pack_id} and {@code version} (both or neither, see
 * {@link PackIdentity}):</p>
 * <pre>
 * {
 *   "schema_version": 4,
 *   "pack_id": "chemical_official",
 *   "version": "1.0.0",
 *   "content": { "guides": ["guides/lab_manual.json"] }
 * }
 * </pre>
 * Older schema 1-3 manifests keep their exact meaning and must not carry the
 * identity fields; a manifest without them gets a deterministic legacy identity
 * derived from its source instead of being rewritten.
 *
 * <p>Content paths are validated lexically here: relative, not absolute, no
 * {@code ..} segment and no control characters. Filesystem-level containment
 * (symlink escape, existence, size) is enforced by {@link ContentPack}.</p>
 */
public record ContentPackManifest(int schemaVersion,
                                  List<String> disabled,
                                  List<String> removed,
                                  Map<String, List<String>> content,
                                  String packId,
                                  String version)
{
    /** Current manifest format version. */
    public static final int CURRENT_SCHEMA = 4;

    /** Content section key for substance entries (same format as {@code builtin.json}). */
    public static final String SUBSTANCES = "substances";
    /** Content section key for functional-group patterns ({@code {"patterns":[...]}}). */
    public static final String FUNCTIONAL_GROUPS = "functional_groups";
    /** Content section key for reaction templates. */
    public static final String REACTION_TEMPLATES = "reaction_templates";
    /** Content section key for reactions ({@code {"reactions":[...]}}). */
    public static final String REACTIONS = "reactions";
    /** Content section key for route declarations. */
    public static final String ROUTES = "routes";
    /** Content section key for ion-level reaction declarations (schema 3). */
    public static final String IONIC_REACTIONS = "ionic_reactions";
    /** Content section key for ionic descriptor documents (schema 3). */
    public static final String ELECTROLYTES = "electrolytes";
    /** Content section key for acid/base equilibrium documents (schema 3). */
    public static final String EQUILIBRIA = "equilibria";
    /** Content section key for capability-based sandbox templates (schema 3). */
    public static final String SANDBOX_TEMPLATES = "sandbox_templates";
    /** Content section key for ordered sandbox template chains (schema 3). */
    public static final String CHAINS = "chains";
    /** Content section key for read-only player guides (schema 4). */
    public static final String GUIDES = "guides";

    /** Every content kind a manifest may declare, in canonical order. */
    public static final List<String> CONTENT_KINDS =
            List.of(SUBSTANCES, FUNCTIONAL_GROUPS, REACTION_TEMPLATES, REACTIONS, ROUTES,
                    IONIC_REACTIONS, ELECTROLYTES, EQUILIBRIA, SANDBOX_TEMPLATES, CHAINS, GUIDES);

    /** Content kinds introduced by schema 3; a schema 1/2 manifest must not declare them. */
    public static final List<String> V3_CONTENT_KINDS =
            List.of(IONIC_REACTIONS, ELECTROLYTES, EQUILIBRIA, SANDBOX_TEMPLATES, CHAINS);
    /** Content kinds introduced by schema 4; an older manifest must not declare them. */
    public static final List<String> V4_CONTENT_KINDS = List.of(GUIDES);

    public ContentPackManifest
    {
        disabled = disabled == null ? List.of() : List.copyOf(disabled);
        removed = removed == null ? List.of() : List.copyOf(removed);
        Map<String, List<String>> copy = new LinkedHashMap<>();
        if (content != null)
        {
            for (Map.Entry<String, List<String>> entry : content.entrySet())
            {
                if (entry.getKey() == null || entry.getKey().isBlank())
                    throw new IllegalArgumentException("content kind must not be blank");
                copy.put(entry.getKey(), entry.getValue() == null ? List.of() : List.copyOf(entry.getValue()));
            }
        }
        content = Collections.unmodifiableMap(copy);
        if ((packId == null) != (version == null))
            throw new IllegalArgumentException("pack_id/version must be declared together");
        if (packId != null)
        {
            if (schemaVersion < 4)
                throw new IllegalArgumentException("pack identity fields 'pack_id'/'version'"
                        + " require schema_version >= 4, got " + schemaVersion);
            PackIdentity.validateDeclaredFields(packId, version);
        }
    }

    /** Schema 1 compatible constructor (no content section). */
    public ContentPackManifest(int schemaVersion, List<String> disabled, List<String> removed)
    {
        this(schemaVersion, disabled, removed, Map.of(), null, null);
    }

    /** Schema 2/3/4 compatible constructor without explicit pack identity. */
    public ContentPackManifest(int schemaVersion, List<String> disabled, List<String> removed,
                               Map<String, List<String>> content)
    {
        this(schemaVersion, disabled, removed, content, null, null);
    }

    public static ContentPackManifest empty()
    {
        return new ContentPackManifest(CURRENT_SCHEMA, List.of(), List.of(), Map.of(), null, null);
    }

    /**
     * Parses one manifest object.
     *
     * @throws IllegalArgumentException on a malformed manifest (bad version,
     *         content section on schema 1, unknown content kind, bad path)
     */
    public static ContentPackManifest parse(JsonObject o)
    {
        if (o == null) throw new IllegalArgumentException("manifest must be a JSON object");
        int version = CURRENT_SCHEMA;
        if (o.has("schema_version") && !o.get("schema_version").isJsonNull())
        {
            try
            {
                version = o.get("schema_version").getAsInt();
            }
            catch (RuntimeException e)
            {
                throw new IllegalArgumentException("schema_version must be an integer: " + e.getMessage());
            }
        }
        if (version < 1)
            throw new IllegalArgumentException("schema_version must be >= 1, got " + version);
        Map<String, List<String>> content = Map.of();
        if (o.has("content") && !o.get("content").isJsonNull())
        {
            if (version < 2)
                throw new IllegalArgumentException("a content section requires schema_version >= 2, got " + version);
            content = parseContent(o.get("content"), version);
        }
        String packId = null;
        String versionText = null;
        boolean hasPackId = o.has("pack_id") && !o.get("pack_id").isJsonNull();
        boolean hasVersion = o.has("version") && !o.get("version").isJsonNull();
        if (hasPackId || hasVersion)
        {
            if (version < 4)
                throw new IllegalArgumentException("pack identity fields 'pack_id'/'version'"
                        + " require schema_version >= 4, got " + version);
            if (!hasPackId)
                throw new IllegalArgumentException("pack_id/version: 'pack_id' is required when"
                        + " 'version' is present");
            if (!hasVersion)
                throw new IllegalArgumentException("pack_id/version: 'version' is required when"
                        + " 'pack_id' is present");
            packId = text(o.get("pack_id"), "pack_id");
            versionText = text(o.get("version"), "version");
            PackIdentity.validateDeclaredFields(packId, versionText);
        }
        return new ContentPackManifest(version, list(o, "disabled"), list(o, "removed"), content,
                packId, versionText);
    }

    /**
     * Merges two manifests: ids and content paths are unioned in order (no v2
     * content is lost when a v1 manifest is merged in), and the result keeps the
     * lower schema version (preserving the pre-v2 merge semantics).
     */
    public static ContentPackManifest merge(ContentPackManifest a, ContentPackManifest b)
    {
        if (a == null) return b == null ? empty() : b;
        if (b == null) return a;
        Set<String> disabled = new LinkedHashSet<>(a.disabled);
        disabled.addAll(b.disabled);
        Set<String> removed = new LinkedHashSet<>(a.removed);
        removed.addAll(b.removed);

        Map<String, List<String>> content = new LinkedHashMap<>();
        for (String kind : CONTENT_KINDS)
        {
            Set<String> paths = new LinkedHashSet<>(a.contentPaths(kind));
            paths.addAll(b.contentPaths(kind));
            if (!paths.isEmpty()) content.put(kind, List.copyOf(paths));
        }
        // The merged manifest is a deletion-list aggregate, not one pack, so it
        // carries no pack identity; each candidate keeps its own identity.
        return new ContentPackManifest(Math.min(a.schemaVersion, b.schemaVersion),
                List.copyOf(disabled), List.copyOf(removed), content, null, null);
    }

    public boolean isSupported()
    {
        return schemaVersion <= CURRENT_SCHEMA;
    }

    /** True when a schema 2 manifest declares at least one content file. */
    public boolean hasContent()
    {
        return !content.isEmpty();
    }

    /** True when the manifest declares explicit pack identity metadata. */
    public boolean hasIdentity()
    {
        return packId != null;
    }

    /** Declared relative paths of one content kind, in declaration order. */
    public List<String> contentPaths(String kind)
    {
        if (kind == null) return List.of();
        return content.getOrDefault(kind, List.of());
    }

    private static Map<String, List<String>> parseContent(JsonElement element, int version)
    {
        if (!element.isJsonObject())
            throw new IllegalArgumentException("content must be a JSON object");
        Map<String, List<String>> content = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet())
        {
            String kind = entry.getKey();
            if (!CONTENT_KINDS.contains(kind))
                throw new IllegalArgumentException("unknown content kind '" + kind
                        + "' (expected one of " + CONTENT_KINDS + ")");
            if (version < 3 && V3_CONTENT_KINDS.contains(kind))
                throw new IllegalArgumentException("content kind '" + kind
                        + "' requires schema_version >= 3, got " + version);
            if (version < 4 && V4_CONTENT_KINDS.contains(kind))
                throw new IllegalArgumentException("content kind '" + kind
                        + "' requires schema_version >= 4, got " + version);
            content.put(kind, parsePaths(entry.getValue(), "content." + kind));
        }
        return content;
    }

    private static List<String> parsePaths(JsonElement element, String where)
    {
        if (element == null || !element.isJsonArray())
            throw new IllegalArgumentException(where + " must be an array of file paths");
        JsonArray array = element.getAsJsonArray();
        Set<String> unique = new LinkedHashSet<>();
        for (int i = 0; i < array.size(); i++)
        {
            JsonElement item = array.get(i);
            if (item == null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException(where + "[" + i + "] must be a string");
            unique.add(validateRelativePath(item.getAsString(), where + "[" + i + "]"));
        }
        return List.copyOf(unique);
    }

    /**
     * Lexically validates one relative content path.
     *
     * @return the trimmed path as written in the manifest
     */
    static String validateRelativePath(String raw, String where)
    {
        if (raw == null) throw new IllegalArgumentException(where + " must be a string");
        String text = raw.trim();
        if (text.isEmpty()) throw new IllegalArgumentException(where + " must not be blank");
        for (int i = 0; i < text.length(); i++)
            if (text.charAt(i) < 0x20)
                throw new IllegalArgumentException(where + " contains a control character");
        Path path;
        try
        {
            path = Path.of(text);
        }
        catch (InvalidPathException e)
        {
            throw new IllegalArgumentException(where + " is not a valid path: " + e.getMessage());
        }
        if (path.isAbsolute() || path.getRoot() != null)
            throw new IllegalArgumentException(where + " must be a relative path: " + text);
        // Windows drive-relative paths ("C:foo") have no root but are not pack-relative.
        if (text.matches("^[A-Za-z]:.*"))
            throw new IllegalArgumentException(where + " must not use a drive letter: " + text);
        List<String> segments = new ArrayList<>();
        for (Path part : path) segments.add(part.toString());
        if (segments.isEmpty())
            throw new IllegalArgumentException(where + " must not be blank");
        for (String segment : segments)
            if ("..".equals(segment))
                throw new IllegalArgumentException(where + " must not contain a '..' segment: " + text);
        Path normalized = path.normalize();
        if (normalized.getNameCount() == 0 || normalized.startsWith(".."))
            throw new IllegalArgumentException(where + " escapes the pack directory: " + text);
        return text;
    }

    private static List<String> list(JsonObject o, String key)
    {
        if (!o.has(key) || !o.get(key).isJsonArray()) return List.of();
        JsonArray array = o.getAsJsonArray(key);
        List<String> ids = new ArrayList<>(array.size());
        for (var element : array)
            if (element.isJsonPrimitive()) ids.add(element.getAsString());
        return List.copyOf(ids);
    }

    private static String text(JsonElement element, String where)
    {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + " must be a string");
        return element.getAsString();
    }

    public List<String> allIds()
    {
        List<String> ids = new ArrayList<>(disabled.size() + removed.size());
        ids.addAll(disabled);
        ids.addAll(removed);
        return ids;
    }
}
