package com.chemical.content;

import com.chemical.core.guide.GuideProgressKey;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Control plane for official content and guides (ADR-001 D1/D5, P3a):
 * {@code config/chemical/content_packs.json} (schema 1).
 *
 * <pre>
 * {
 *   "schema_version": 1,
 *   "disabled_packs": ["chemical_official"],
 *   "disabled_guides": [],
 *   "guide": { "enabled": false }
 * }
 * </pre>
 *
 * <p>The file is optional and forgiving. Missing fields keep their defaults
 * (nothing disabled, guides enabled). A missing file, malformed JSON, a wrong
 * field type, an unknown field or an unsupported {@code schema_version} never
 * throws and never blocks startup: the affected field (or the whole file for an
 * unsupported schema) is ignored and a bounded diagnostic is recorded. Pack ids
 * use the {@link PackIdentity} syntax and guide ids the
 * {@link GuideProgressKey} syntax; invalid entries are ignored. Core ids
 * ({@link CoreContent#CORE_IDS}) cannot be disabled and are ignored with a
 * diagnostic.</p>
 *
 * <p>The control plane is an administrative input, not a content pack. In
 * single-player the integrated server and client read the same file; on a
 * dedicated server its value is authoritative and is advertised to clients
 * through the existing guide state/hello protocol. P3b-5a wires
 * {@code disabled_packs: ["chemical_official"]} into the three active-view
 * filters: the 207 non-water substances, 147 reactions and 107 apparatus types
 * become absent from the active view while water, the 60 elements, the 62
 * element-derived substances, the registration shell and old saves stay
 * intact. The official pack and its guide declaration are still filtered by
 * the loader plan, and with the guide system enabled the guide state resolves
 * to EMPTY (never the legacy fallback). Gameplay content is not synchronized
 * to clients: each side reads its own control plane (D1), while
 * dedicated-server guide state remains server-authoritative (D6).</p>
 *
 * <p>P3b-5b adds the matching entry gates for official recipes, block loot
 * tables and world generation (see {@link OfficialEntryGate}); they read this
 * same control plane, so a failed/malformed switch cannot half-gate them. P3
 * still needs the real dedicated-server/client verification (P5); this class
 * does not claim that P3 is complete.</p>
 */
public record ContentControlPlane(int schemaVersion,
                                  List<String> disabledPacks,
                                  List<String> disabledGuides,
                                  boolean guideEnabled,
                                  List<String> diagnostics)
{
    /** Supported control-plane schema. */
    public static final int SCHEMA_VERSION = 1;
    /** File name below {@code config/chemical/}. */
    public static final String FILE_NAME = "content_packs.json";
    /** Maximum number of {@code disabled_packs} entries kept. */
    public static final int MAX_DISABLED_PACKS = 256;
    /** Maximum number of {@code disabled_guides} entries kept. */
    public static final int MAX_DISABLED_GUIDES = 256;
    /** Maximum diagnostic lines kept in the record. */
    public static final int MAX_DIAGNOSTICS = 24;
    /** Maximum control-plane file size read in full; larger files are ignored. */
    public static final int MAX_FILE_BYTES = 64 * 1024;

    private static final Set<String> TOP_LEVEL_FIELDS =
            Set.of("schema_version", "disabled_packs", "disabled_guides", "guide");
    private static final Set<String> GUIDE_FIELDS = Set.of("enabled");
    private static final int MAX_ECHO_LENGTH = 64;

    public ContentControlPlane
    {
        disabledPacks = disabledPacks == null ? List.of() : List.copyOf(disabledPacks);
        disabledGuides = disabledGuides == null ? List.of() : List.copyOf(disabledGuides);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }

    /** Default control plane: no disabled packs/guides, guides enabled. */
    public static ContentControlPlane defaults()
    {
        return new ContentControlPlane(SCHEMA_VERSION, List.of(), List.of(), true, List.of());
    }

    /** Convenience factory for tests and callers that do not need diagnostics. */
    public static ContentControlPlane of(List<String> disabledPacks, List<String> disabledGuides,
                                         boolean guideEnabled)
    {
        return new ContentControlPlane(SCHEMA_VERSION, disabledPacks, disabledGuides,
                guideEnabled, List.of());
    }

    /** True when the pack id is disabled by this control plane. */
    public boolean isPackDisabled(String packId)
    {
        return packId != null && disabledPacks.contains(packId.trim());
    }

    /** True when the guide id is disabled by this control plane. */
    public boolean isGuideDisabled(String guideId)
    {
        return guideId != null && disabledGuides.contains(guideId.trim());
    }

    /**
     * Reads the control-plane file. Never throws: a missing file returns the
     * defaults silently, any I/O or format problem returns safe defaults plus
     * bounded diagnostics.
     */
    public static ContentControlPlane read(Path file)
    {
        if (file == null) return defaults();
        try
        {
            if (!Files.isRegularFile(file)) return defaults();
            long size = Files.size(file);
            if (size > MAX_FILE_BYTES)
            {
                Diagnostics diagnostics = new Diagnostics();
                diagnostics.add(FILE_NAME + " is too large (" + size + " bytes, max "
                        + MAX_FILE_BYTES + "); file ignored");
                return new ContentControlPlane(SCHEMA_VERSION, List.of(), List.of(), true,
                        diagnostics.result());
            }
            return parse(Files.readString(file, StandardCharsets.UTF_8));
        }
        catch (IOException | RuntimeException | LinkageError e)
        {
            Diagnostics diagnostics = new Diagnostics();
            diagnostics.add("cannot read " + FILE_NAME + ": " + message(e));
            return new ContentControlPlane(SCHEMA_VERSION, List.of(), List.of(), true,
                    diagnostics.result());
        }
    }

    /** Parses a JSON document (used by tests and {@link #read(Path)}). Never throws. */
    public static ContentControlPlane parse(String text)
    {
        Diagnostics diagnostics = new Diagnostics();
        JsonElement root;
        try
        {
            root = JsonParser.parseString(text == null ? "" : text);
        }
        catch (RuntimeException e)
        {
            diagnostics.add(FILE_NAME + " is not valid JSON: " + message(e));
            return fallback(diagnostics);
        }
        if (root == null || !root.isJsonObject())
        {
            diagnostics.add(FILE_NAME + " must be a JSON object; file ignored");
            return fallback(diagnostics);
        }
        return parse(root.getAsJsonObject(), diagnostics);
    }

    /** Parses one already decoded JSON object (never throws). */
    public static ContentControlPlane parse(JsonObject root)
    {
        return parse(root, new Diagnostics());
    }

    private static ContentControlPlane parse(JsonObject root, Diagnostics diagnostics)
    {
        if (root == null)
        {
            diagnostics.add(FILE_NAME + " must be a JSON object; file ignored");
            return fallback(diagnostics);
        }
        int schema = SCHEMA_VERSION;
        JsonElement schemaElement = root.get("schema_version");
        if (schemaElement != null && !schemaElement.isJsonNull())
        {
            Integer parsed = integer(schemaElement);
            if (parsed == null)
            {
                diagnostics.add("schema_version must be an integer; file ignored");
                return fallback(diagnostics);
            }
            if (parsed != SCHEMA_VERSION)
            {
                diagnostics.add("schema_version " + parsed + " is not supported (supported: "
                        + SCHEMA_VERSION + "); file ignored and defaults used");
                return fallback(diagnostics);
            }
            schema = parsed;
        }
        for (String field : root.keySet())
            if (!TOP_LEVEL_FIELDS.contains(field))
                diagnostics.add("unknown field '" + clip(field) + "' ignored");

        List<String> disabledPacks = readIds(root.get("disabled_packs"), "disabled_packs",
                true, diagnostics);
        List<String> disabledGuides = readIds(root.get("disabled_guides"), "disabled_guides",
                false, diagnostics);

        boolean guideEnabled = true;
        JsonElement guideElement = root.get("guide");
        if (guideElement != null && !guideElement.isJsonNull())
        {
            if (!guideElement.isJsonObject())
            {
                diagnostics.add("guide must be an object; using default enabled=true");
            }
            else
            {
                JsonObject guide = guideElement.getAsJsonObject();
                for (String field : guide.keySet())
                    if (!GUIDE_FIELDS.contains(field))
                        diagnostics.add("unknown field 'guide." + clip(field) + "' ignored");
                JsonElement enabled = guide.get("enabled");
                if (enabled != null && !enabled.isJsonNull())
                {
                    if (!enabled.isJsonPrimitive() || !enabled.getAsJsonPrimitive().isBoolean())
                        diagnostics.add("guide.enabled must be a boolean; using default true");
                    else
                        guideEnabled = enabled.getAsBoolean();
                }
            }
        }
        return new ContentControlPlane(schema, disabledPacks, disabledGuides, guideEnabled,
                diagnostics.result());
    }

    private static List<String> readIds(JsonElement element, String field, boolean packIds,
                                        Diagnostics diagnostics)
    {
        if (element == null || element.isJsonNull()) return List.of();
        if (!element.isJsonArray())
        {
            diagnostics.add(field + " must be an array of strings; field ignored");
            return List.of();
        }
        JsonArray array = element.getAsJsonArray();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        int max = packIds ? MAX_DISABLED_PACKS : MAX_DISABLED_GUIDES;
        boolean overLimit = false;
        for (JsonElement item : array)
        {
            if (item == null || item.isJsonNull() || !item.isJsonPrimitive()
                    || !item.getAsJsonPrimitive().isString())
            {
                diagnostics.add(field + " entry is not a string; ignored");
                continue;
            }
            String value = item.getAsString().trim();
            if (packIds)
            {
                if (!PackIdentity.isValidPackId(value))
                {
                    diagnostics.add(field + " entry '" + clip(value)
                            + "' is not a valid pack id; ignored");
                    continue;
                }
            }
            else
            {
                if (!GuideProgressKey.isValidGuideId(value))
                {
                    diagnostics.add(field + " entry '" + clip(value)
                            + "' is not a valid guide id; ignored");
                    continue;
                }
                if (CoreContent.isCore(value))
                {
                    diagnostics.add(field + " entry '" + value
                            + "' is a core id and cannot be disabled; ignored");
                    continue;
                }
            }
            if (out.contains(value)) continue;
            if (out.size() >= max)
            {
                if (!overLimit)
                {
                    diagnostics.add(field + " has more than " + max
                            + " entries; extra entries ignored");
                    overLimit = true;
                }
                continue;
            }
            out.add(value);
        }
        return List.copyOf(out);
    }

    private static Integer integer(JsonElement element)
    {
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber()) return null;
        try
        {
            return element.getAsBigDecimal().intValueExact();
        }
        catch (ArithmeticException | NumberFormatException e)
        {
            return null;
        }
    }

    private static ContentControlPlane fallback(Diagnostics diagnostics)
    {
        return new ContentControlPlane(SCHEMA_VERSION, List.of(), List.of(), true,
                diagnostics.result());
    }

    private static String message(Throwable error)
    {
        String message = error == null ? null : error.getMessage();
        return message == null || message.isBlank()
                ? (error == null ? "unknown error" : error.getClass().getSimpleName())
                : message;
    }

    private static String clip(String value)
    {
        if (value == null) return "";
        String clean = value.replaceAll("\\p{Cntrl}", " ");
        return clean.length() <= MAX_ECHO_LENGTH ? clean
                : clean.substring(0, MAX_ECHO_LENGTH - 3) + "...";
    }

    /** Bounded diagnostic sink: at most {@link #MAX_DIAGNOSTICS} lines. */
    private static final class Diagnostics
    {
        private final List<String> lines = new ArrayList<>();
        private int suppressed;

        void add(String message)
        {
            if (message == null || message.isBlank()) return;
            if (lines.size() < MAX_DIAGNOSTICS) lines.add(message);
            else suppressed++;
        }

        List<String> result()
        {
            if (suppressed == 0 || lines.isEmpty()) return List.copyOf(lines);
            List<String> out = new ArrayList<>(lines);
            int last = out.size() - 1;
            out.set(last, out.get(last) + " (" + suppressed + " more diagnostic(s) omitted)");
            return List.copyOf(out);
        }
    }
}
