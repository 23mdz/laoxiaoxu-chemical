package com.chemical.testindustry.research;

import com.chemical.api.ApiContractException;
import com.chemical.api.NamespacedId;
import com.chemical.testindustry.TestIndustryIds;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Loads the addon's independent research records from
 * {@code data/chemical_test_industry/research/records.json}.
 *
 * <p>Validation is deliberately strict and explicit: schema and owner must
 * match, every record id must be owned by the addon, every prerequisite must
 * exist and the prerequisite graph must be acyclic. Errors are
 * {@link IllegalArgumentException}s that name the offending record/field, so
 * a data-pack author can fix the JSON without reading source.</p>
 */
public final class ResearchBook
{
    /** Research JSON schema version understood by this build. */
    public static final int SCHEMA_VERSION = 1;

    private final List<ResearchRecord> records;
    private final Map<String, ResearchRecord> byId;

    private ResearchBook(List<ResearchRecord> records)
    {
        this.records = List.copyOf(records);
        LinkedHashMap<String, ResearchRecord> index = new LinkedHashMap<>();
        for (ResearchRecord record : records)
        {
            if (index.putIfAbsent(record.id().toString(), record) != null)
                throw new IllegalArgumentException("duplicate research id '" + record.id() + "'");
        }
        for (ResearchRecord record : records)
        {
            if (!record.id().namespace().equals(TestIndustryIds.OWNER))
                throw new IllegalArgumentException("research id '" + record.id()
                        + "' must be in the addon namespace '" + TestIndustryIds.OWNER + "'");
            for (String required : record.requires())
            {
                if (!index.containsKey(required))
                    throw new IllegalArgumentException("research '" + record.id()
                            + "' requires unknown record '" + required + "'");
            }
        }
        checkAcyclic(records, index);
        this.byId = Map.copyOf(index);
    }

    /** Loads and validates the JSON bundled in the addon jar. */
    public static ResearchBook loadBundled()
    {
        InputStream stream = ResearchBook.class.getClassLoader()
                .getResourceAsStream(TestIndustryIds.RESEARCH_RECORDS);
        if (stream == null)
            throw new IllegalStateException("bundled research resource not found: "
                    + TestIndustryIds.RESEARCH_RECORDS);
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
        {
            return load(reader);
        }
        catch (IOException error)
        {
            throw new IllegalStateException("could not read " + TestIndustryIds.RESEARCH_RECORDS, error);
        }
    }

    /** Loads and validates research JSON from a reader. */
    public static ResearchBook load(Reader reader)
    {
        if (reader == null) throw new IllegalArgumentException("research reader must not be null");
        JsonElement root;
        try
        {
            root = JsonParser.parseReader(reader);
        }
        catch (JsonSyntaxException error)
        {
            throw new IllegalArgumentException("research records are not valid JSON: "
                    + error.getMessage(), error);
        }
        return fromJson(root);
    }

    /** Loads and validates research JSON from a string. */
    public static ResearchBook parse(String json)
    {
        if (json == null) throw new IllegalArgumentException("research json must not be null");
        JsonElement root;
        try
        {
            root = JsonParser.parseString(json);
        }
        catch (JsonSyntaxException error)
        {
            throw new IllegalArgumentException("research records are not valid JSON: "
                    + error.getMessage(), error);
        }
        return fromJson(root);
    }

    private static ResearchBook fromJson(JsonElement element)
    {
        if (element == null || !element.isJsonObject())
            throw new IllegalArgumentException("research records must be a JSON object");
        JsonObject root = element.getAsJsonObject();
        int schema = requireInt(root, "schema_version", "research root");
        if (schema != SCHEMA_VERSION)
            throw new IllegalArgumentException("unsupported research schema_version " + schema
                    + " (this build understands " + SCHEMA_VERSION + ")");
        String owner = requireString(root, "owner", "research root");
        if (!TestIndustryIds.OWNER.equals(owner))
            throw new IllegalArgumentException("research owner '" + owner + "' must be '"
                    + TestIndustryIds.OWNER + "'");
        if (!root.has("records") || !root.get("records").isJsonArray())
            throw new IllegalArgumentException("research root needs a 'records' array");
        JsonArray array = root.getAsJsonArray("records");
        List<ResearchRecord> records = new ArrayList<>();
        int index = 0;
        for (JsonElement entry : array)
        {
            String where = "records[" + index + "]";
            index++;
            if (!entry.isJsonObject())
                throw new IllegalArgumentException(where + " must be an object");
            JsonObject object = entry.getAsJsonObject();
            String id = requireString(object, "id", where);
            NamespacedId parsedId;
            try
            {
                parsedId = NamespacedId.parse(id);
            }
            catch (ApiContractException error)
            {
                throw new IllegalArgumentException(where + ".id '" + id + "' is not a namespaced id: "
                        + error.getMessage(), error);
            }
            String title = requireString(object, "title", where + " '" + id + "'");
            List<String> requires = optionalStringList(object, "requires", where + " '" + id + "'");
            List<String> unlocks = optionalStringList(object, "unlocks", where + " '" + id + "'");
            String notes = object.has("notes") && object.get("notes").isJsonPrimitive()
                    ? object.get("notes").getAsString() : "";
            records.add(new ResearchRecord(parsedId, title, requires, unlocks, notes));
        }
        return new ResearchBook(records);
    }

    private static void checkAcyclic(List<ResearchRecord> records, Map<String, ResearchRecord> byId)
    {
        Map<String, Integer> state = new HashMap<>();
        for (ResearchRecord record : records)
            visit(record.id().toString(), byId, state, new ArrayList<>());
    }

    private static void visit(String id, Map<String, ResearchRecord> byId,
                              Map<String, Integer> state, List<String> path)
    {
        Integer current = state.get(id);
        if (current != null && current == 2) return;
        if (current != null && current == 1)
        {
            List<String> cycle = new ArrayList<>(path);
            cycle.add(id);
            throw new IllegalArgumentException("research prerequisite cycle: " + String.join(" -> ", cycle));
        }
        state.put(id, 1);
        path.add(id);
        ResearchRecord record = byId.get(id);
        if (record != null)
            for (String required : record.requires()) visit(required, byId, state, path);
        path.remove(path.size() - 1);
        state.put(id, 2);
    }

    /** Immutable record list in declaration order. */
    public List<ResearchRecord> records()
    {
        return records;
    }

    /** Number of records. */
    public int size()
    {
        return records.size();
    }

    /** Finds one record by its namespaced id. */
    public Optional<ResearchRecord> find(String id)
    {
        return Optional.ofNullable(byId.get(id));
    }

    /** Records whose prerequisites are all in {@code completed} and that are not completed yet. */
    public List<ResearchRecord> availableAfter(Set<String> completed)
    {
        Set<String> done = completed == null ? Set.of() : completed;
        List<ResearchRecord> available = new ArrayList<>();
        for (ResearchRecord record : records)
        {
            if (done.contains(record.id().toString())) continue;
            if (done.containsAll(record.requires())) available.add(record);
        }
        return List.copyOf(available);
    }

    /** True when a record exists and can be started with the given completed set. */
    public boolean canStart(String id, Set<String> completed)
    {
        ResearchRecord record = byId.get(id);
        if (record == null) return false;
        Set<String> done = completed == null ? Set.of() : completed;
        return !done.contains(id) && done.containsAll(record.requires());
    }

    private static int requireInt(JsonObject object, String key, String where)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + " needs a numeric '" + key + "'");
        return value.getAsInt();
    }

    private static String requireString(JsonObject object, String key, String where)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + " needs a string '" + key + "'");
        String text = value.getAsString();
        if (text.isBlank())
            throw new IllegalArgumentException(where + " has a blank '" + key + "'");
        return text;
    }

    private static List<String> optionalStringList(JsonObject object, String key, String where)
    {
        if (!object.has(key)) return List.of();
        JsonElement value = object.get(key);
        if (!value.isJsonArray())
            throw new IllegalArgumentException(where + " field '" + key + "' must be an array of ids");
        List<String> values = new ArrayList<>();
        int index = 0;
        for (JsonElement entry : value.getAsJsonArray())
        {
            if (!entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException(where + " field '" + key + "[" + index
                        + "]' must be a string");
            values.add(entry.getAsString());
            index++;
        }
        return values;
    }
}
