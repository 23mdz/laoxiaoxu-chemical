package com.chemical.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Manifest of a content pack: {@code data/chemical/content_pack.json} (mods /
 * data packs) or {@code config/chemical/content_pack.json}.
 *
 * <pre>
 * {"schema_version": 1, "disabled": ["water"], "removed": ["some_reaction"]}
 * </pre>
 *
 * Both lists delete built-in entries; {@code override} is file-based (a later
 * same-id JSON replaces an earlier one). Manifests from several packs are
 * merged; a manifest with a newer {@code schema_version} is rejected so a
 * future format cannot silently corrupt the registry.
 */
public record ContentPackManifest(int schemaVersion, List<String> disabled, List<String> removed)
{
    /** Current manifest format version. */
    public static final int CURRENT_SCHEMA = 1;

    public static ContentPackManifest empty()
    {
        return new ContentPackManifest(CURRENT_SCHEMA, List.of(), List.of());
    }

    public static ContentPackManifest parse(JsonObject o)
    {
        int version = o.has("schema_version") ? o.get("schema_version").getAsInt() : CURRENT_SCHEMA;
        return new ContentPackManifest(version, list(o, "disabled"), list(o, "removed"));
    }

    /** Merges two manifests (ids are unioned, order preserved). */
    public static ContentPackManifest merge(ContentPackManifest a, ContentPackManifest b)
    {
        if (a == null) return b == null ? empty() : b;
        if (b == null) return a;
        Set<String> disabled = new LinkedHashSet<>(a.disabled);
        disabled.addAll(b.disabled);
        Set<String> removed = new LinkedHashSet<>(a.removed);
        removed.addAll(b.removed);
        return new ContentPackManifest(Math.min(a.schemaVersion, b.schemaVersion),
                List.copyOf(disabled), List.copyOf(removed));
    }

    public boolean isSupported()
    {
        return schemaVersion <= CURRENT_SCHEMA;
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

    public List<String> allIds()
    {
        List<String> ids = new ArrayList<>(disabled.size() + removed.size());
        ids.addAll(disabled);
        ids.addAll(removed);
        return ids;
    }
}
