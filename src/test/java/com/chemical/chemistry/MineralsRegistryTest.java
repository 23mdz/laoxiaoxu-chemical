package com.chemical.chemistry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V14-01: the bundled mineral table loads through the registry, resolves ids /
 * ore blocks, and still agrees with the shipped loot tables, worldgen files and
 * lang keys that the old Java/config definitions used.
 */
class MineralsRegistryTest
{
    private static final List<String> BUNDLED_IDS = List.of(
            "salt_ore", "rock_salt", "salt", "limestone",
            "sulfur_ore", "sulfur", "peat_block", "peat");

    /** Mirrors the shipped WorldgenResourceConfig defaults (salt/limestone/sulfur/peat). */
    private static final Map<String, Integer> OLD_DENSITIES = Map.of(
            "salt_ore", 8, "limestone", 5, "sulfur_ore", 4, "peat_block", 4);

    @BeforeEach
    void loadBundledTable()
    {
        Minerals.reload();
    }

    @AfterAll
    static void restoreBundledTable()
    {
        Minerals.reload();
    }

    @Test
    void bundledRegistryLoadsEightMineralsWithoutDiagnostics()
    {
        Minerals.LoadResult result = Minerals.reload();
        assertTrue(result.ok(), () -> result.errors().toString());
        assertTrue(result.errors().isEmpty(), () -> result.errors().toString());
        assertTrue(result.warnings().isEmpty(), () -> result.warnings().toString());
        assertEquals(8, Minerals.all().size());
        assertEquals(BUNDLED_IDS, List.copyOf(Minerals.all().keySet()));
        assertEquals(4, Minerals.ores().size());
        assertEquals(List.of("salt_ore", "limestone", "sulfur_ore", "peat_block"),
                Minerals.ores().stream().map(Minerals.Mineral::id).toList());
        assertEquals(4, Minerals.all().size() - Minerals.ores().size());
    }

    @Test
    void lookupsResolveBareAndNamespacedIdsAndRejectUnknowns()
    {
        assertEquals("salt_ore", Minerals.byId("salt_ore").orElseThrow().id());
        assertEquals("salt_ore", Minerals.byId("chemical:salt_ore").orElseThrow().id());
        assertEquals("salt_ore", Minerals.byId(" SALT_ORE ").orElseThrow().id());
        assertTrue(Minerals.byId("no_such_mineral").isEmpty());
        assertTrue(Minerals.byId(null).isEmpty());

        assertEquals("salt_ore", Minerals.byOreBlock("chemical:salt_ore").orElseThrow().id());
        assertEquals("salt_ore", Minerals.byOreBlock("salt_ore").orElseThrow().id());
        assertEquals("peat_block", Minerals.byOreBlock("chemical:peat_block").orElseThrow().id());
        assertTrue(Minerals.byOreBlock("chemical:no_such_block").isEmpty());
        assertTrue(Minerals.byOreBlock("chemical:salt").isEmpty());
        assertTrue(Minerals.byOreBlock(null).isEmpty());
    }

    @Test
    void defaultDropsMatchShippedLootTables()
    {
        for (Minerals.Mineral mineral : Minerals.ores())
        {
            String path = "data/chemical/loot_tables/blocks/" + pathOf(mineral.oreBlock()) + ".json";
            JsonObject entry = readJson(path).getAsJsonArray("pools").get(0).getAsJsonObject()
                    .getAsJsonArray("entries").get(0).getAsJsonObject();
            assertEquals(mineral.drop().item(), entry.get("name").getAsString(), path);
            int count = 1;
            if (entry.has("functions"))
            {
                for (JsonElement function : entry.getAsJsonArray("functions"))
                {
                    JsonObject fn = function.getAsJsonObject();
                    if ("minecraft:set_count".equals(fn.get("function").getAsString()))
                        count = fn.get("count").getAsInt();
                }
            }
            assertEquals(mineral.drop().count(), count, path);
        }
    }

    @Test
    void defaultOresMatchShippedWorldgenFilesAndOldDensities()
    {
        for (Minerals.Mineral mineral : Minerals.ores())
        {
            String path = pathOf(mineral.oreBlock());
            assertEquals(OLD_DENSITIES.get(mineral.id()), mineral.density(), mineral.id());

            JsonObject configured = readJson(
                    "data/chemical/worldgen/configured_feature/" + path + ".json");
            for (JsonElement target : configured.getAsJsonObject("config").getAsJsonArray("targets"))
            {
                assertEquals(mineral.oreBlock(), target.getAsJsonObject()
                        .getAsJsonObject("state").get("Name").getAsString(), path);
            }

            JsonObject placed = readJson(
                    "data/chemical/worldgen/placed_feature/" + path + ".json");
            JsonObject firstPlacement = placed.getAsJsonArray("placement").get(0).getAsJsonObject();
            assertEquals("chemical:resource_density", firstPlacement.get("type").getAsString(), path);
            assertEquals(mineral.id(), firstPlacement.get("resource").getAsString(), path);

            JsonObject modifier = readJson(
                    "data/chemical/forge/biome_modifier/" + path + ".json");
            assertEquals("chemical:" + mineral.id(), modifier.get("features").getAsString(), path);
        }
    }

    @Test
    void defaultReferencesResolveAgainstTheShippedLangFile()
    {
        JsonObject lang = readJson("assets/chemical/lang/en_us.json");
        Set<String> langKeys = lang.keySet();
        Set<String> blocks = new HashSet<>();
        Set<String> items = new HashSet<>();
        for (String key : langKeys)
        {
            if (key.startsWith("block.chemical."))
                blocks.add("chemical:" + key.substring("block.chemical.".length()));
            if (key.startsWith("item.chemical."))
                items.add("chemical:" + key.substring("item.chemical.".length()));
        }
        Minerals.LoadResult result = MineralsLoader.loadBundled(
                new Minerals.KnownReferences(blocks, items, langKeys));
        assertTrue(result.errors().isEmpty(), () -> result.errors().toString());
        assertTrue(result.warnings().isEmpty(), () -> result.warnings().toString());
        for (Minerals.Mineral mineral : result.minerals().values())
            assertTrue(langKeys.contains(mineral.displayKey()), mineral.id());
    }

    @Test
    void everyBundledFileIsListedInTheIndex() throws IOException
    {
        JsonObject index = readJson("data/chemical/minerals/index.json");
        List<String> listed = new ArrayList<>();
        for (JsonElement element : index.getAsJsonArray("files"))
            listed.add(element.getAsString());
        assertEquals(listed.size(), new LinkedHashSet<>(listed).size(), "index lists a duplicate file");

        Path directory = locate("src/main/resources/data/chemical/minerals");
        List<String> onDisk;
        try (Stream<Path> files = Files.list(directory))
        {
            onDisk = files.filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".json") && !name.equals("index.json"))
                    .sorted()
                    .toList();
        }
        assertEquals(onDisk, listed.stream().sorted().toList());
    }

    // ------------------------------------------------------------ helpers ----

    private static String pathOf(String reference)
    {
        int colon = reference.indexOf(':');
        return colon < 0 ? reference : reference.substring(colon + 1);
    }

    private static JsonObject readJson(String path)
    {
        String text;
        try (InputStream stream = MineralsRegistryTest.class.getClassLoader()
                .getResourceAsStream(path))
        {
            if (stream == null) throw new AssertionError("missing classpath resource " + path);
            text = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
        JsonElement parsed = JsonParser.parseString(text);
        assertNotNull(parsed, path);
        assertTrue(parsed.isJsonObject(), path);
        return parsed.getAsJsonObject();
    }

    private static Path locate(String relative)
    {
        Path direct = Path.of(relative);
        if (Files.isDirectory(direct)) return direct.toAbsolutePath().normalize();
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve(relative);
            if (Files.isDirectory(nested)) return nested.toAbsolutePath().normalize();
        }
        throw new IllegalStateException("cannot locate " + relative + " from "
                + Path.of("").toAbsolutePath());
    }
}
