package com.chemical.multiblock;

import com.chemical.compat.jei.MultiblockJeiModel;
import com.chemical.core.multiblock.MultiblockPattern;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V9-a.1 JEI page model: the pure layer/legend/summary text the JEI category
 * draws, built from the same pattern JSON the game loads.
 */
class MultiblockJeiModelTest
{
    private static MultiblockJeiModel.Model model(MultiblockPattern pattern)
    {
        return MultiblockJeiModel.build(pattern);
    }

    private static MultiblockJeiModel.Legend legend(MultiblockJeiModel.Model model, char symbol)
    {
        return model.legend().stream().filter(entry -> entry.symbol() == symbol).findFirst().orElse(null);
    }

    private static MultiblockJeiModel.Layer layer(MultiblockJeiModel.Model model, int y)
    {
        return model.layers().stream().filter(entry -> entry.y() == y).findFirst().orElse(null);
    }

    @Test
    void smallPatternPageShowsSummaryLayersLegendAndMaterials()
    {
        MultiblockJeiModel.Model page = model(MultiblockTestSupport.small());
        assertEquals("test:small", page.id());
        assertEquals("cstr_reactor", page.baseKind());
        assertEquals("EXPERIMENTAL", page.maturity());
        assertEquals(3, page.spanX());
        assertEquals(3, page.spanY());
        assertEquals(3, page.spanZ());
        assertEquals(27, page.cellCount());
        assertEquals(1, page.interiorCount());
        assertEquals(4000, page.capacityMl(), "no scaling falls back to the cstr base capacity");
        assertFalse(page.hasStageCount());
        assertEquals(-1, page.stageCount());

        assertTrue(page.summaryLines().contains("pattern: test:small"));
        assertTrue(page.summaryLines().contains("process: cstr_reactor"));
        assertTrue(page.summaryLines().contains("maturity: EXPERIMENTAL"));
        assertTrue(page.summaryLines().contains("size: 3 x 3 x 3  cells: 27  interior: 1"));
        assertTrue(page.summaryLines().contains("capacity: 4000 mL"));
        assertTrue(page.summaryLines().contains("ports: feed=front/IN LIQUID, product=right/OUT LIQUID"));

        assertEquals(3, page.layers().size());
        assertEquals(List.of("SSS", ".C.", "..."), layer(page, 0).rows());
        assertEquals(List.of("SSS", "SIS", "..."), layer(page, 1).rows());
        assertEquals(List.of("SSS", "SSS", "..."), layer(page, 2).rows());

        MultiblockJeiModel.Legend shell = legend(page, 'S');
        assertNotNull(shell);
        assertEquals(List.of("minecraft:iron_block"), shell.blocks());
        assertFalse(shell.optional());
        assertEquals(List.of("minecraft:iron_block"), page.materials());
        assertEquals(1, page.legend().size(), "air/interior/controller are not material legends");
    }

    @Test
    void optionalCellIsMarkedInTheLegend()
    {
        MultiblockJeiModel.Model page = model(MultiblockTestSupport.optional());
        MultiblockJeiModel.Legend optional = page.legend().stream()
                .filter(MultiblockJeiModel.Legend::optional).findFirst().orElse(null);
        assertNotNull(optional, "the optional legend rule must be marked");
        assertEquals(List.of("minecraft:iron_block"), optional.blocks());
        assertTrue(page.materials().contains("minecraft:iron_block"));
    }

    @Test
    void shippedLargeReactorPageHasAllLayersAndMaterials() throws IOException
    {
        MultiblockPattern pattern = MultiblockTestSupport.pattern(
                Files.readString(MultiblockTestSupport.resource(
                        "data/chemical/multiblocks/large_reactor.json")),
                "chemical:large_reactor");
        MultiblockJeiModel.Model page = model(pattern);
        assertEquals("chemical:large_reactor", page.id());
        assertEquals(5, page.layers().size());
        assertEquals("SSSSS", layer(page, 0).rows().get(0));
        assertEquals("..C..", layer(page, 0).rows().get(5));
        assertEquals("SIIIS", layer(page, 2).rows().get(1));
        assertEquals("SSGSS", layer(page, 2).rows().get(4));
        assertTrue(page.summaryLines().contains("size: 5 x 5 x 6  cells: 150  interior: 27"));
        assertTrue(page.summaryLines().contains("capacity: 17500 mL"));
        assertTrue(page.materials().containsAll(List.of("minecraft:iron_block",
                "chemical:polymer_insulation_block", "minecraft:glass")));
        MultiblockJeiModel.Legend shell = legend(page, 'S');
        assertNotNull(shell);
        assertEquals(List.of("chemical:polymer_insulation_block", "minecraft:iron_block"), shell.blocks(),
                "legend blocks are listed in a deterministic sorted order");
        MultiblockJeiModel.Legend glass = legend(page, 'G');
        assertNotNull(glass);
        assertEquals(List.of("minecraft:glass"), glass.blocks());
        assertFalse(page.hasStageCount(), "the reactor has no stage ramp");
    }

    @Test
    void shippedDistillationTowerPageShowsStages() throws IOException
    {
        MultiblockPattern pattern = MultiblockTestSupport.pattern(
                Files.readString(MultiblockTestSupport.resource(
                        "data/chemical/multiblocks/distillation_tower.json")),
                "chemical:distillation_tower");
        MultiblockJeiModel.Model page = model(pattern);
        assertEquals("chemical:distillation_tower", page.id());
        assertEquals("distillation_column", page.baseKind());
        assertEquals(7, page.layers().size());
        assertEquals("SSS", layer(page, 0).rows().get(0));
        assertEquals(".C.", layer(page, 0).rows().get(3));
        assertEquals("SGS", layer(page, 3).rows().get(2));
        assertEquals(5, page.interiorCount());
        assertEquals(8500, page.capacityMl(), "6000 + 5 interior * 500");
        assertTrue(page.hasStageCount());
        assertEquals(22, page.stageCount(), "8 + 7 shell layers * 2");
        assertTrue(page.summaryLines().contains("capacity: 8500 mL  stages: 22"));
        assertTrue(page.summaryLines().contains("ports: feed=front/IN LIQUID, "
                + "distillate=right/OUT LIQUID, bottoms=left/OUT LIQUID"));
        assertEquals(6, page.summaryLines().size());
    }

    @Test
    void modelIsDeterministic()
    {
        assertEquals(model(MultiblockTestSupport.small()), model(MultiblockTestSupport.small()));
        assertEquals(model(MultiblockTestSupport.many()), model(MultiblockTestSupport.many()));
    }
}
