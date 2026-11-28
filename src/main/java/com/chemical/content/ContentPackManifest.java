package com.chemical.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Manifest of a content pack: {@code config/chemical/content_pack.json}.
 *
 * <pre>
 * {"disabled": ["water"], "removed": ["some_reaction"]}
 * </pre>
 *
 * Both lists delete built-in entries; {@code disabled} is the soft name, the
 * effect is the same (lookups fall back to a placeholder). Later packs may
 * re-add an id by providing it again.
 */
public record ContentPackManifest(List<String> disabled, List<String> removed)
{
    public static ContentPackManifest empty()
    {
        return new ContentPackManifest(List.of(), List.of());
    }

    public static ContentPackManifest parse(JsonObject o)
    {
        return new ContentPackManifest(list(o, "disabled"), list(o, "removed"));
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
