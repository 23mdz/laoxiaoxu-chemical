package com.chemical.multiblock;

import com.chemical.core.multiblock.Dir;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockPatternJson;
import com.chemical.core.multiblock.StructureView;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Shared pure test fixtures for the V9 multiblock suites. */
final class MultiblockTestSupport
{
    private MultiblockTestSupport()
    {
    }

    /**
     * 3x3x3 test structure: a 5x5 (y/z) shell open on the front (+Z) and right
     * (-X) control faces, one interior cell, controller at (0,0,0).
     */
    static final String SMALL_JSON = """
            {
              "schema": 1,
              "id": "test:small",
              "controller": "chemical:multiblock_controller",
              "base_kind": "cstr_reactor",
              "maturity": "EXPERIMENTAL",
              "bounds": { "min": [-1, 0, -1], "max": [1, 2, 1] },
              "layers": [
                { "y": 0, "rows": ["SSS", ".C.", "..."] },
                { "y": 1, "rows": ["SSS", "SIS", "..."] },
                { "y": 2, "rows": ["SSS", "SSS", "..."] }
              ],
              "legend": {
                "S": { "blocks": ["minecraft:iron_block"] },
                "I": { "air": true, "interior": true },
                ".": { "air": true },
                "C": { "controller": true }
              },
              "ports": [
                { "name": "feed", "face": "front", "type": "LIQUID", "direction": "IN" },
                { "name": "product", "face": "right", "type": "LIQUID", "direction": "OUT" }
              ]
            }
            """;

    /** Same structure with an optional cell at (-1,0,1) accepting iron or air. */
    static final String OPTIONAL_JSON = """
            {
              "schema": 1,
              "id": "test:optional",
              "controller": "chemical:multiblock_controller",
              "base_kind": "cstr_reactor",
              "maturity": "STABLE",
              "bounds": { "min": [-1, 0, -1], "max": [1, 2, 1] },
              "layers": [
                { "y": 0, "rows": ["SSS", ".C.", "O.."] },
                { "y": 1, "rows": ["SSS", "SIS", "..."] },
                { "y": 2, "rows": ["SSS", "SSS", "..."] }
              ],
              "legend": {
                "S": { "blocks": ["minecraft:iron_block"] },
                "O": { "optional": true, "blocks": ["minecraft:iron_block"] },
                "I": { "air": true, "interior": true },
                ".": { "air": true },
                "C": { "controller": true }
              },
              "ports": [
                { "name": "feed", "face": "front", "type": "LIQUID", "direction": "IN" }
              ]
            }
            """;

    /** 7x3x3 shell: 63 cells / 62 shell cells, enough to overflow the 32-diagnostic cap. */
    static final String MANY_CELLS_JSON = """
            {
              "schema": 1,
              "id": "test:many",
              "controller": "chemical:multiblock_controller",
              "base_kind": "cstr_reactor",
              "maturity": "EXPERIMENTAL",
              "bounds": { "min": [-3, 0, -1], "max": [3, 2, 1] },
              "layers": [
                { "y": 0, "rows": ["SSSSSSS", "SSSCSSS", "SSSSSSS"] },
                { "y": 1, "rows": ["SSSSSSS", "SSSSSSS", "SSSSSSS"] },
                { "y": 2, "rows": ["SSSSSSS", "SSSSSSS", "SSSSSSS"] }
              ],
              "legend": {
                "S": { "blocks": ["minecraft:iron_block"] },
                "C": { "controller": true }
              },
              "ports": [
                { "name": "feed", "face": "front", "type": "LIQUID", "direction": "IN" }
              ]
            }
            """;

    static String shippedPatternJson()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical", "multiblocks", "large_reactor.json");
        if (Files.isRegularFile(direct)) return read(direct);
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical/multiblocks/large_reactor.json");
            if (Files.isRegularFile(nested)) return read(nested);
        }
        throw new IllegalStateException("cannot locate large_reactor.json");
    }

    static Path resource(String relative)
    {
        Path direct = Path.of("src", "main", "resources", relative);
        if (Files.exists(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources").resolve(relative);
            if (Files.exists(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate resource " + relative);
    }

    private static String read(Path path)
    {
        try
        {
            return Files.readString(path);
        }
        catch (IOException exception)
        {
            throw new IllegalStateException("cannot read " + path, exception);
        }
    }

    static MultiblockPattern pattern(String json, String id)
    {
        MultiblockPatternJson.ParseResult parsed = MultiblockPatternJson.parse(json, id);
        if (!parsed.ok())
            throw new AssertionError("fixture did not parse: " + parsed.diagnostics());
        return parsed.pattern();
    }

    static MultiblockPattern small()
    {
        return pattern(SMALL_JSON, "test:small");
    }

    static MultiblockPattern optional()
    {
        return pattern(OPTIONAL_JSON, "test:optional");
    }

    static MultiblockPattern many()
    {
        return pattern(MANY_CELLS_JSON, "test:many");
    }

    /** Fake read-only structure view; no Minecraft bootstrap is required. */
    static final class FakeView implements StructureView
    {
        final Map<LocalPos, String> blocks = new HashMap<>();
        final Set<LocalPos> unloaded = new HashSet<>();
        final Set<LocalPos> blockEntities = new HashSet<>();
        final Set<LocalPos> controllers = new HashSet<>();
        final Set<LocalPos> portPassable = new HashSet<>();
        int reads;

        @Override
        public boolean isLoaded(LocalPos worldPos)
        {
            return !unloaded.contains(worldPos);
        }

        @Override
        public boolean isAir(LocalPos worldPos)
        {
            return "minecraft:air".equals(blockId(worldPos));
        }

        @Override
        public String blockId(LocalPos worldPos)
        {
            reads++;
            return blocks.getOrDefault(worldPos, "minecraft:air");
        }

        @Override
        public boolean hasBlockEntity(LocalPos worldPos)
        {
            return blockEntities.contains(worldPos);
        }

        @Override
        public boolean isPortPassable(LocalPos worldPos)
        {
            return isAir(worldPos) || portPassable.contains(worldPos);
        }

        @Override
        public boolean isControllerEntity(LocalPos worldPos)
        {
            return controllers.contains(worldPos);
        }

        void put(LocalPos pos, String blockId)
        {
            blocks.put(pos, blockId);
        }
    }

    /** Builds a fake view containing the exact structure the pattern expects. */
    static FakeView buildView(MultiblockPattern pattern, LocalPos origin, Dir facing)
    {
        FakeView view = new FakeView();
        for (Map.Entry<LocalPos, MultiblockPattern.Cell> entry : pattern.cells().entrySet())
        {
            LocalPos world = origin.offset(MultiblockPattern.rotateLocalToWorld(entry.getKey(), facing));
            MultiblockPattern.Cell cell = entry.getValue();
            switch (cell.kind())
            {
                case BLOCKS, OPTIONAL_BLOCKS -> view.put(world, cell.blocks().get(0));
                case CONTROLLER ->
                {
                    view.put(world, pattern.controller().toString());
                    view.controllers.add(world);
                    view.blockEntities.add(world);
                }
                case AIR, INTERIOR -> view.put(world, "minecraft:air");
            }
        }
        for (MultiblockPattern.Port port : pattern.ports())
        {
            LocalPos world = origin.relative(port.worldFace(facing));
            view.blocks.putIfAbsent(world, "minecraft:air");
        }
        return view;
    }
}
