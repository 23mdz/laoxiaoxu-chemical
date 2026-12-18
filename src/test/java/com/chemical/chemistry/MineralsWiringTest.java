package com.chemical.chemistry;

import com.chemical.block.WorldgenResourceConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V14-01 runtime wiring: a mineral added through the real loader path is
 * discovered by the registry and read by the production worldgen-density and
 * drop consumers; the four shipped rows keep their old density/drop values.
 */
class MineralsWiringTest
{
    @TempDir
    Path directory;

    @BeforeEach
    void loadBundled()
    {
        Minerals.reload();
    }

    @AfterEach
    void restoreBundled()
    {
        Minerals.reload();
    }

    @Test
    void injectedMineralFlowsFromLoaderIntoRegistrationWorldgenAndDrops() throws IOException
    {
        Files.writeString(directory.resolve("index.json"), """
                { "schema": 1, "files": ["test_ore.json"] }
                """, StandardCharsets.UTF_8);
        Files.writeString(directory.resolve("test_ore.json"), """
                {
                  "id": "test_ore",
                  "display_key": "block.chemical.salt_ore",
                  "ore_block": "chemical:test_ore",
                  "raw_item": "chemical:rock_salt",
                  "product": "chemical:salt",
                  "drop": { "item": "chemical:rock_salt", "count": 3 },
                  "rarity": "rare",
                  "density": 7
                }
                """, StandardCharsets.UTF_8);

        Minerals.LoadResult loaded = MineralsLoader.loadDirectory(
                directory, Minerals.KnownReferences.NONE);
        assertTrue(loaded.errors().isEmpty(), () -> loaded.errors().toString());
        assertEquals(List.of("test_ore"), List.copyOf(loaded.minerals().keySet()));

        Minerals.install(loaded);
        assertEquals(1, Minerals.all().size());

        // The production block/item registration list is built from this view.
        assertEquals(List.of("test_ore"),
                Minerals.chemicalOres().stream().map(Minerals.Mineral::id).toList());
        assertEquals("chemical:test_ore", Minerals.chemicalOres().get(0).oreBlock());
        assertTrue(WorldgenResourceConfig.isKnownResource("test_ore"));

        // ResourceDensityPlacement -> WorldgenResourceConfig -> mineral density.
        assertEquals(7, WorldgenResourceConfig.veinCount("test_ore"));
        assertEquals(7, WorldgenResourceConfig.veinCount("chemical:test_ore"));

        // MineralOreBlock -> Minerals.dropForOreBlock -> mineral drop.
        Minerals.Drop drop = Minerals.dropForOreBlock("chemical:test_ore").orElseThrow();
        assertEquals("chemical:rock_salt", drop.item());
        assertEquals(3, drop.count());
    }

    @Test
    void bundledRowsKeepTheOldDensityAndDropValuesThroughProductionConsumers()
    {
        assertEquals(8, WorldgenResourceConfig.veinCount("salt_ore"));
        assertEquals(5, WorldgenResourceConfig.veinCount("limestone"));
        assertEquals(4, WorldgenResourceConfig.veinCount("sulfur_ore"));
        assertEquals(4, WorldgenResourceConfig.veinCount("peat_block"));
        assertTrue(WorldgenResourceConfig.isKnownResource("salt_ore"));
        assertFalse(WorldgenResourceConfig.isKnownResource("copper_ore"));
        assertEquals(0, WorldgenResourceConfig.veinCount("unobtainium"));

        assertEquals(new Minerals.Drop("chemical:rock_salt", 2),
                Minerals.dropForOreBlock("chemical:salt_ore").orElseThrow());
        assertEquals(new Minerals.Drop("chemical:limestone", 1),
                Minerals.dropForOreBlock("limestone").orElseThrow());
        assertEquals(new Minerals.Drop("chemical:sulfur", 2),
                Minerals.dropForOreBlock("chemical:sulfur_ore").orElseThrow());
        assertEquals(new Minerals.Drop("chemical:peat", 2),
                Minerals.dropForOreBlock("chemical:peat_block").orElseThrow());
    }

    @Test
    void loadDirectoryReportsMissingIndexAndMissingFilesWithoutThrowing() throws IOException
    {
        Minerals.LoadResult missingDirectory = MineralsLoader.loadDirectory(
                directory.resolve("absent"), Minerals.KnownReferences.NONE);
        assertTrue(missingDirectory.minerals().isEmpty());
        assertTrue(missingDirectory.errors().stream()
                .anyMatch(error -> error.contains("missing mineral index")));

        Files.writeString(directory.resolve("index.json"),
                "{ \"schema\": 1, \"files\": [\"missing.json\"] }", StandardCharsets.UTF_8);
        Minerals.LoadResult missingFile = MineralsLoader.loadDirectory(
                directory, Minerals.KnownReferences.NONE);
        assertTrue(missingFile.minerals().isEmpty());
        assertTrue(missingFile.errors().stream()
                .anyMatch(error -> error.contains("mineral file is missing")));
    }

    @Test
    void chemicalOresKeepsOnlyTheChemicalNamespaceAndTheFirstRowPerBlock()
    {
        Minerals.Mineral first = new Minerals.Mineral("first", "block.chemical.salt_ore",
                "chemical:shared_ore", "chemical:rock_salt", "chemical:salt",
                new Minerals.Drop("chemical:rock_salt", 2), Minerals.Rarity.COMMON, 6);
        Minerals.Mineral duplicate = new Minerals.Mineral("duplicate", "block.chemical.salt_ore",
                "chemical:shared_ore", "chemical:rock_salt", "chemical:salt",
                new Minerals.Drop("chemical:rock_salt", 5), Minerals.Rarity.COMMON, 6);
        Minerals.Mineral foreign = new Minerals.Mineral("foreign", "block.chemical.salt_ore",
                "othermod:foreign_ore", "chemical:rock_salt", "chemical:salt",
                new Minerals.Drop("chemical:rock_salt", 2), Minerals.Rarity.COMMON, 6);
        Map<String, Minerals.Mineral> rows = new LinkedHashMap<>();
        rows.put("first", first);
        rows.put("duplicate", duplicate);
        rows.put("foreign", foreign);
        Minerals.install(new Minerals.LoadResult(rows, List.of(), List.of()));

        assertEquals(List.of("first"),
                Minerals.chemicalOres().stream().map(Minerals.Mineral::id).toList());
        assertEquals(3, Minerals.ores().size());
        assertEquals("first", Minerals.byOreBlock("chemical:shared_ore").orElseThrow().id());
        assertTrue(Minerals.byOreBlock("othermod:foreign_ore").isPresent());
    }
}
