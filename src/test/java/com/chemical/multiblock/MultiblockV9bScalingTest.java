package com.chemical.multiblock;

import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockPatternJson;
import com.chemical.core.multiblock.MultiblockScaling;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-b count-driven scaling: per_interior capacity and per_shell_layer stages. */
class MultiblockV9bScalingTest
{
    private static String towerJson() throws IOException
    {
        return Files.readString(MultiblockTestSupport.resource(
                "data/chemical/multiblocks/distillation_tower.json"));
    }

    private static MultiblockPattern tower() throws IOException
    {
        return MultiblockTestSupport.pattern(towerJson(), "chemical:distillation_tower");
    }

    private static MultiblockPatternJson.ParseResult parseSmall(String scalingJson)
    {
        String json = MultiblockTestSupport.SMALL_JSON.replace("\"ports\": [",
                "\"scaling\": " + scalingJson + ",\n  \"ports\": [");
        return MultiblockPatternJson.parse(json, "test:small");
    }

    private static MultiblockPatternJson.ParseResult parseSmallDistillation(String scalingJson)
    {
        String json = MultiblockTestSupport.SMALL_JSON
                .replace("\"base_kind\": \"cstr_reactor\"", "\"base_kind\": \"distillation_column\"")
                .replace("\"ports\": [", "\"scaling\": " + scalingJson + ",\n  \"ports\": [");
        return MultiblockPatternJson.parse(json, "test:small");
    }

    private static void assertScalingError(String scalingJson, String explanation)
    {
        MultiblockPatternJson.ParseResult result = parseSmall(scalingJson);
        assertFalse(result.ok(), explanation + " must be rejected");
        assertNull(result.pattern());
        assertTrue(result.diagnostics().stream().anyMatch(d -> "PATTERN_BAD_SCALING".equals(d.code())),
                "expected PATTERN_BAD_SCALING, got " + result.diagnostics());
    }

    private static void assertScalingErrorOnTower(String scalingJson, String explanation)
    {
        MultiblockPatternJson.ParseResult result = parseSmallDistillation(scalingJson);
        assertFalse(result.ok(), explanation + " must be rejected");
        assertTrue(result.diagnostics().stream().anyMatch(d -> "PATTERN_BAD_SCALING".equals(d.code())),
                "expected PATTERN_BAD_SCALING, got " + result.diagnostics());
    }

    @Test
    void shippedReactorIsPerInteriorAndKeepsSeventeenLitres()
    {
        MultiblockPattern pattern = MultiblockTestSupport.pattern(MultiblockTestSupport.shippedPatternJson(),
                "chemical:large_reactor");
        MultiblockScaling scaling = pattern.scaling();
        assertTrue(scaling.isPerInterior());
        assertNull(scaling.capacityMl(), "the V9-a fixed value is replaced by the ramp");
        assertNull(scaling.stageCount());
        assertFalse(scaling.hasStageCount());
        assertEquals(4000, scaling.capacityPerInterior().base());
        assertEquals(500, scaling.capacityPerInterior().value());
        assertEquals(27, pattern.interiorCount());
        assertEquals(17500, scaling.capacityFor(4000, pattern.interiorCount()));
        assertEquals(5, pattern.shellLayerCount());
    }

    @Test
    void shippedTowerScalesCapacityAndStagesFromItsCounts() throws IOException
    {
        MultiblockPattern pattern = tower();
        MultiblockScaling scaling = pattern.scaling();
        assertTrue(scaling.isPerInterior());
        assertTrue(scaling.isPerShellLayer());
        assertNull(scaling.capacityMl());
        assertNull(scaling.stageCount());
        MultiblockScaling.CapacityRamp capacity = scaling.capacityPerInterior();
        assertNotNull(capacity);
        assertEquals(6000, capacity.base());
        assertEquals(500, capacity.value());
        assertEquals(6000, capacity.min());
        assertEquals(30000, capacity.max());
        MultiblockScaling.StageRamp stages = scaling.stagePerShellLayer();
        assertNotNull(stages);
        assertEquals(8, stages.base());
        assertEquals(2, stages.value());
        assertEquals(10, stages.min());
        assertEquals(40, stages.max());
        assertEquals(5, pattern.interiorCount());
        assertEquals(7, pattern.shellLayerCount());
        assertEquals(8500, scaling.capacityFor(6000, pattern.interiorCount()));
        assertEquals(22, scaling.stageCountFor(10, pattern.shellLayerCount()));
    }

    @Test
    void perInteriorCapacityClampsToDeclaredMinAndMax()
    {
        MultiblockScaling.CapacityRamp ramp = new MultiblockScaling.CapacityRamp(6000, 500, 6000, 9000);
        assertEquals(6000, ramp.apply(0), "base below min is lifted to min");
        assertEquals(6500, ramp.apply(1));
        assertEquals(8500, ramp.apply(5));
        assertEquals(9000, ramp.apply(6), "max clamp");
        assertEquals(9000, ramp.apply(1000));
        assertEquals(6000, ramp.apply(-3), "negative counts never subtract");
    }

    @Test
    void perShellLayerStagesClampToDeclaredMinAndMax()
    {
        MultiblockScaling.StageRamp ramp = new MultiblockScaling.StageRamp(8, 2, 10, 40);
        assertEquals(10, ramp.apply(0), "base below min is lifted to min");
        assertEquals(14, ramp.apply(3));
        assertEquals(22, ramp.apply(7));
        assertEquals(40, ramp.apply(16));
        assertEquals(40, ramp.apply(500));
        assertEquals(10, ramp.apply(-1));
    }

    @Test
    void omittedBaseDefaultsToTheBaseKindCapacityAndTheDistillationStageBase()
    {
        MultiblockPatternJson.ParseResult cstr = parseSmall(
                "{ \"capacity_ml\": { \"mode\": \"per_interior\", \"value\": 500 } }");
        assertTrue(cstr.ok(), cstr.diagnostics().toString());
        assertEquals(4000, cstr.pattern().scaling().capacityPerInterior().base());
        assertEquals(4500, cstr.pattern().scaling().capacityFor(4000,
                cstr.pattern().interiorCount()));

        MultiblockPatternJson.ParseResult distillation = parseSmallDistillation(
                "{ \"capacity_ml\": { \"mode\": \"per_interior\", \"value\": 500 } }");
        assertTrue(distillation.ok(), distillation.diagnostics().toString());
        assertEquals(6000, distillation.pattern().scaling().capacityPerInterior().base());
        assertEquals(6500, distillation.pattern().scaling().capacityFor(6000,
                distillation.pattern().interiorCount()));

        MultiblockPatternJson.ParseResult stages = parseSmallDistillation(
                "{ \"stage_count\": { \"mode\": \"per_shell_layer\", \"value\": 2 } }");
        assertTrue(stages.ok(), stages.diagnostics().toString());
        assertEquals(10, stages.pattern().scaling().stagePerShellLayer().base());
        assertEquals(16, stages.pattern().scaling().stageCountFor(10,
                stages.pattern().shellLayerCount()), "10 + 2 * 3 = 16 within the default 1..100 bounds");
    }

    @Test
    void omittedMinAndMaxDefaultToTheGlobalBounds()
    {
        MultiblockPatternJson.ParseResult result = parseSmall(
                "{ \"capacity_ml\": { \"mode\": \"per_interior\", \"value\": 1000000 } }");
        assertTrue(result.ok(), result.diagnostics().toString());
        MultiblockScaling.CapacityRamp ramp = result.pattern().scaling().capacityPerInterior();
        assertEquals(MultiblockScaling.MIN_CAPACITY_ML, ramp.min());
        assertEquals(MultiblockScaling.MAX_CAPACITY_ML, ramp.max());
        assertEquals(4000, ramp.apply(0));
        assertEquals(MultiblockScaling.MAX_CAPACITY_ML, ramp.apply(1000));
    }

    @Test
    void fixedModeStillWorksAlongsideTheCountModes()
    {
        MultiblockPatternJson.ParseResult result = parseSmallDistillation(
                "{ \"capacity_ml\": { \"mode\": \"fixed\", \"value\": 8500 }, "
                        + "\"stage_count\": { \"mode\": \"fixed\", \"value\": 22 } }");
        assertTrue(result.ok(), result.diagnostics().toString());
        MultiblockScaling scaling = result.pattern().scaling();
        assertFalse(scaling.isPerInterior());
        assertFalse(scaling.isPerShellLayer());
        assertEquals(8500, scaling.capacityMl());
        assertEquals(22, scaling.stageCount());
        assertEquals(8500, scaling.capacityFor(6000, 5));
        assertEquals(22, scaling.stageCountFor(10, 7));
    }

    @Test
    void unknownCapacityModeIsRejected()
    {
        assertScalingError("{ \"capacity_ml\": { \"mode\": \"per_layer\", \"value\": 500 } }",
                "unknown capacity mode");
        assertScalingError("{ \"capacity_ml\": { \"mode\": \"per_interior\", \"base\": 4000 } }",
                "per_interior without value");
    }

    @Test
    void unknownStageModeAndStageValueAreRejected()
    {
        assertScalingErrorOnTower("{ \"stage_count\": { \"mode\": \"per_interior\", \"value\": 2 } }",
                "unknown stage mode");
        assertScalingErrorOnTower("{ \"stage_count\": { \"mode\": \"per_shell_layer\", \"base\": 8 } }",
                "per_shell_layer without value");
    }

    @Test
    void negativeRampValuesAreRejected()
    {
        assertScalingError("{ \"capacity_ml\": { \"mode\": \"per_interior\", \"base\": 4000, \"value\": -1 } }",
                "negative capacity value");
        assertScalingErrorOnTower("{ \"stage_count\": { \"mode\": \"per_shell_layer\", \"value\": -1 } }",
                "negative stage value");
    }

    @Test
    void outOfRangeBoundsAreRejected()
    {
        assertScalingError("{ \"capacity_ml\": { \"mode\": \"per_interior\", \"value\": 1, \"min\": 0 } }",
                "capacity min below 1");
        assertScalingError("{ \"capacity_ml\": { \"mode\": \"per_interior\", \"value\": 1, \"max\": 1000001 } }",
                "capacity max above 1,000,000");
        assertScalingError("{ \"capacity_ml\": { \"mode\": \"per_interior\", \"value\": 1, \"min\": 9000, \"max\": 8000 } }",
                "capacity min > max");
        assertScalingError("{ \"capacity_ml\": { \"mode\": \"per_interior\", \"base\": 0, \"value\": 1 } }",
                "capacity base below 1");
        assertScalingErrorOnTower("{ \"stage_count\": { \"mode\": \"per_shell_layer\", \"value\": 1, \"max\": 101 } }",
                "stage max above 100");
        assertScalingErrorOnTower("{ \"stage_count\": { \"mode\": \"per_shell_layer\", \"value\": 1, \"base\": 0 } }",
                "stage base below 1");
    }

    @Test
    void perShellLayerStagesRequireTheDistillationBaseKind()
    {
        assertScalingError("{ \"stage_count\": { \"mode\": \"per_shell_layer\", \"base\": 8, \"value\": 2, "
                + "\"min\": 10, \"max\": 40 } }", "per_shell_layer on cstr_reactor");
    }

    @Test
    void unknownPropertiesInScalingSpecsAreRejected()
    {
        assertScalingError("{ \"capacity_ml\": { \"mode\": \"per_interior\", \"value\": 500, \"foo\": 1 } }",
                "unknown per_interior property");
        assertScalingError("{ \"capacity_ml\": { \"mode\": \"fixed\", \"value\": 17500, \"base\": 4000 } }",
                "base on a fixed spec");
        MultiblockPatternJson.ParseResult unknown = MultiblockPatternJson.parse(
                MultiblockTestSupport.SMALL_JSON.replace("\"ports\": [",
                        "\"scaling\": { \"capacity_ml\": { \"mode\": \"fixed\", \"value\": 17500 }, \"foo\": 1 },\n"
                                + "  \"ports\": ["), "test:small");
        assertFalse(unknown.ok());
        assertTrue(unknown.diagnostics().stream().anyMatch(d -> "PATTERN_BAD_SCALING".equals(d.code())));
    }

    @Test
    void constructorRejectsConflictingOrOutOfRangeSpecs()
    {
        assertThrows(IllegalArgumentException.class, () -> new MultiblockScaling(17500,
                new MultiblockScaling.CapacityRamp(4000, 500, 1, 1_000_000), null, null));
        assertThrows(IllegalArgumentException.class, () -> new MultiblockScaling(null, null, 22,
                new MultiblockScaling.StageRamp(8, 2, 10, 40)));
        assertThrows(IllegalArgumentException.class,
                () -> new MultiblockScaling.CapacityRamp(4000, 500, 9000, 8000));
        assertThrows(IllegalArgumentException.class,
                () -> new MultiblockScaling.CapacityRamp(0, 500, 1, 100));
        assertThrows(IllegalArgumentException.class,
                () -> new MultiblockScaling.StageRamp(8, 2, 0, 40));
        assertThrows(IllegalArgumentException.class,
                () -> new MultiblockScaling.StageRamp(8, 101, 1, 100));
    }

    @Test
    void shellLayerCountOnlyCountsLayersWithShellBlocks()
    {
        assertEquals(3, MultiblockTestSupport.small().shellLayerCount());
        assertEquals(5, MultiblockTestSupport.pattern(MultiblockTestSupport.shippedPatternJson(),
                "chemical:large_reactor").shellLayerCount());
        assertEquals(7, towerOrFail().shellLayerCount());
    }

    private static MultiblockPattern towerOrFail()
    {
        try
        {
            return tower();
        }
        catch (IOException exception)
        {
            throw new AssertionError(exception);
        }
    }

    @Test
    void effectiveCapacityStillNeverShrinksBelowTheContents()
    {
        MultiblockScaling.CapacityRamp ramp = new MultiblockScaling.CapacityRamp(6000, 500, 6000, 30000);
        int desired = ramp.apply(5);
        assertEquals(8500, desired);
        assertEquals(8500, MultiblockScaling.protectContents(desired, 123.0));
        assertEquals(9001, MultiblockScaling.protectContents(desired, 9000.25));
        assertTrue(MultiblockScaling.wouldClamp(desired, 9000.25));
        assertFalse(MultiblockScaling.wouldClamp(desired, 8500.0));
    }

    @Test
    void schemaDocumentDeclaresBothCountModes() throws IOException
    {
        JsonObject schema = JsonParser.parseString(Files.readString(
                MultiblockTestSupport.resource("schema/multiblock_pattern.schema.json"))).getAsJsonObject();
        JsonObject scaling = schema.getAsJsonObject("properties").getAsJsonObject("scaling");
        JsonObject capacity = scaling.getAsJsonObject("properties").getAsJsonObject("capacity_ml");
        JsonObject stages = scaling.getAsJsonObject("properties").getAsJsonObject("stage_count");
        assertTrue(enumValues(capacity.getAsJsonObject("properties").getAsJsonObject("mode"))
                .contains("per_interior"));
        assertTrue(enumValues(capacity.getAsJsonObject("properties").getAsJsonObject("mode"))
                .contains("fixed"));
        assertTrue(enumValues(stages.getAsJsonObject("properties").getAsJsonObject("mode"))
                .contains("per_shell_layer"));
        assertTrue(enumValues(stages.getAsJsonObject("properties").getAsJsonObject("mode"))
                .contains("fixed"));
        assertTrue(capacity.getAsJsonObject("properties").has("base"));
        assertTrue(capacity.getAsJsonObject("properties").has("min"));
        assertTrue(capacity.getAsJsonObject("properties").has("max"));
        assertTrue(scaling.get("description").getAsString().contains("per_interior"));
        assertTrue(scaling.get("description").getAsString().contains("per_shell_layer"));
    }

    private static java.util.Set<String> enumValues(JsonObject schema)
    {
        java.util.Set<String> values = new java.util.HashSet<>();
        JsonArray array = schema.getAsJsonArray("enum");
        for (int index = 0; index < array.size(); index++) values.add(array.get(index).getAsString());
        return values;
    }
}
