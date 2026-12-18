package com.chemical.multiblock;

import com.chemical.command.MultiblockCommands;
import com.chemical.core.multiblock.MultiblockPatternRegistry;
import com.chemical.core.multiblock.MultiblockState;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-b command formatters: scaled capacity/stage output and maturity in status. */
class MultiblockV9bCommandTest
{
    private static String towerJson() throws IOException
    {
        return Files.readString(MultiblockTestSupport.resource(
                "data/chemical/multiblocks/distillation_tower.json"));
    }

    private static String reactorJson() throws IOException
    {
        return MultiblockTestSupport.shippedPatternJson();
    }

    private static MultiblockPatternRegistry.Snapshot shippedSnapshot() throws IOException
    {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("chemical:large_reactor", reactorJson());
        sources.put("chemical:distillation_tower", towerJson());
        return new MultiblockPatternRegistry().apply(sources, id -> true);
    }

    private static String joined(List<String> lines)
    {
        return String.join("\n", lines);
    }

    @Test
    void listShowsPerInteriorAndPerShellLayerWithEffectiveValues() throws IOException
    {
        List<String> lines = MultiblockCommands.formatList(shippedSnapshot());
        String text = joined(lines);
        assertTrue(text.contains("chemical:distillation_tower"), text);
        assertTrue(text.contains("capacity=per_interior(base=6000,value=500,min=6000,max=30000 -> 8500mL for 5 interior)"),
                text);
        assertTrue(text.contains("stages=per_shell_layer(base=8,value=2,min=10,max=40 -> 22 for 7 layers)"), text);
        assertTrue(text.contains("interior=5 shell_layers=7"), text);
        assertTrue(text.contains("chemical:large_reactor"), text);
        assertTrue(text.contains("capacity=per_interior(base=4000,value=500,min=1,max=1000000 -> 17500mL for 27 interior)"),
                text);
        assertTrue(text.contains("interior=27 shell_layers=5"), text);
        assertFalse(text.contains("stages=per_shell_layer(base=8,value=2,min=10,max=40 -> 22 for 7 layers) capacity"), text);
    }

    @Test
    void listShowsFixedScalingAndBaseOnlyPatterns() throws IOException
    {
        String fixed = MultiblockTestSupport.SMALL_JSON.replace("\"ports\": [",
                "\"scaling\": { \"capacity_ml\": { \"mode\": \"fixed\", \"value\": 17500 } },\n  \"ports\": [");
        MultiblockPatternRegistry.Snapshot fixedSnapshot = new MultiblockPatternRegistry()
                .apply(Map.of("test:small", fixed), id -> true);
        String fixedText = joined(MultiblockCommands.formatList(fixedSnapshot));
        assertTrue(fixedText.contains("capacity=fixed 17500mL"), fixedText);
        assertFalse(fixedText.contains("per_interior"), fixedText);

        MultiblockPatternRegistry.Snapshot baseSnapshot = new MultiblockPatternRegistry()
                .apply(Map.of("test:small", MultiblockTestSupport.SMALL_JSON), id -> true);
        String baseText = joined(MultiblockCommands.formatList(baseSnapshot));
        assertTrue(baseText.contains("scaling=base"), baseText);
        assertTrue(baseText.contains("shell_layers=3"), baseText);
    }

    @Test
    void statusShowsMaturityAndStagesWhenResolved()
    {
        MultiblockCommands.StatusView view = new MultiblockCommands.StatusView(new BlockPos(1, 66, -3),
                MultiblockState.FORMED, "formed", "chemical:distillation_tower", "distillation_column",
                8500, 123.5, List.of(), "EXPERIMENTAL", 22);
        String text = joined(MultiblockCommands.formatStatus(view));
        assertTrue(text.contains("  maturity: EXPERIMENTAL"), text);
        assertTrue(text.contains("  stages: 22"), text);
        assertTrue(text.contains("capacity: 8500 mL, contents: 123.50 mL"), text);
        assertTrue(text.contains("pattern: chemical:distillation_tower"), text);
    }

    @Test
    void statusWithoutMaturityOrStagesKeepsTheV9aShape()
    {
        MultiblockCommands.StatusView view = new MultiblockCommands.StatusView(new BlockPos(1, 66, -3),
                MultiblockState.BROKEN, "broken", "test:small", "cstr_reactor", 17500, 0.0,
                List.of("error MISSING_BLOCK: expected iron"));
        String text = joined(MultiblockCommands.formatStatus(view));
        assertTrue(text.contains("capacity: 17500 mL, contents: 0.00 mL"), text);
        assertFalse(text.contains("maturity:"), text);
        assertFalse(text.contains("stages:"), text);
        assertTrue(text.contains("diagnostic: error MISSING_BLOCK: expected iron"), text);
    }

    @Test
    void reactorListLineStillCarriesTheSameEffectiveCapacityAsTheV9aSample() throws IOException
    {
        String text = joined(MultiblockCommands.formatList(shippedSnapshot()));
        int index = text.indexOf("chemical:large_reactor");
        assertTrue(index >= 0, text);
        String reactorLine = text.substring(index, text.indexOf('\n', index) < 0
                ? text.length() : text.indexOf('\n', index));
        assertTrue(reactorLine.contains("17500mL"), reactorLine);
        assertTrue(reactorLine.contains("feed(IN,front)"), reactorLine);
        assertTrue(reactorLine.contains("product(OUT,right)"), reactorLine);
        assertTrue(reactorLine.contains("[EXPERIMENTAL]"), reactorLine);
    }
}
