package com.chemical.multiblock;

import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockPatternJson;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-a schema-1 loader: valid shape and every rejected field class. */
class MultiblockPatternJsonTest
{
    private static MultiblockPatternJson.ParseResult parse(String json, String id)
    {
        return MultiblockPatternJson.parse(json, id);
    }

    private static void assertError(String json, String code)
    {
        MultiblockPatternJson.ParseResult result = parse(json, "test:small");
        assertFalse(result.ok(), "expected parse failure " + code);
        assertNull(result.pattern());
        assertTrue(result.hasErrors());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> code.equals(diagnostic.code())),
                "expected " + code + " in " + result.diagnostics());
    }

    @Test
    void validFixtureParsesWithExpectedShape()
    {
        MultiblockPatternJson.ParseResult result = parse(MultiblockTestSupport.SMALL_JSON, "test:small");
        assertTrue(result.ok(), result.diagnostics().toString());
        MultiblockPattern pattern = result.pattern();
        assertNotNull(pattern);
        assertEquals("test:small", pattern.id());
        assertEquals("chemical:multiblock_controller", pattern.controller());
        assertEquals("cstr_reactor", pattern.baseKind());
        assertEquals(MultiblockPattern.Maturity.EXPERIMENTAL, pattern.maturity());
        assertEquals(27, pattern.cellCount());
        assertEquals(1, pattern.interiorCount());
        assertEquals(2, pattern.ports().size());
        assertEquals("feed", pattern.portNamed("feed").name());
        assertEquals(MultiblockPattern.Face.FRONT, pattern.portNamed("feed").face());
        assertEquals(null, pattern.scaling().capacityMl());
    }

    @Test
    void futureAndMissingSchemaAreRejected()
    {
        assertError(MultiblockTestSupport.SMALL_JSON.replace("\"schema\": 1", "\"schema\": 2"),
                "PATTERN_SCHEMA_UNSUPPORTED");
        String missing = MultiblockTestSupport.SMALL_JSON.replace("\"schema\": 1,\n", "");
        // the line may carry different indentation in the text block; fall back to a direct removal
        if (missing.equals(MultiblockTestSupport.SMALL_JSON))
            missing = MultiblockTestSupport.SMALL_JSON.replace("\"schema\": 1,", "");
        assertError(missing, "PATTERN_SCHEMA_UNSUPPORTED");
    }

    @Test
    void idMustMatchTheResourcePath()
    {
        assertError(MultiblockTestSupport.SMALL_JSON.replace("\"id\": \"test:small\"", "\"id\": \"test:other\""),
                "PATTERN_ID_MISMATCH");
        assertError(MultiblockTestSupport.SMALL_JSON.replace("\"id\": \"test:small\"", "\"id\": \"not an id\""),
                "PATTERN_ID_MISMATCH");
    }

    @Test
    void malformedJsonIsReportedNotThrown()
    {
        MultiblockPatternJson.ParseResult result = parse("{ not json", "test:small");
        assertFalse(result.ok());
        assertEquals("PATTERN_MALFORMED", result.diagnostics().get(0).code());
        assertFalse(parse("[]", "test:small").ok());
        assertFalse(parse("", "test:small").ok());
    }

    @Test
    void boundsAreBoundedAndContainTheController()
    {
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"bounds\": { \"min\": [-1, 0, -1], \"max\": [1, 2, 1] }",
                        "\"bounds\": { \"min\": [-4, 0, -1], \"max\": [3, 2, 1] }"),
                "PATTERN_BAD_BOUNDS");
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"bounds\": { \"min\": [-1, 0, -1], \"max\": [1, 2, 1] }",
                        "\"bounds\": { \"min\": [1, 0, 1], \"max\": [2, 2, 2] }"),
                "PATTERN_BAD_BOUNDS");
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"bounds\": { \"min\": [-1, 0, -1], \"max\": [1, 2, 1] }",
                        "\"bounds\": { \"min\": [-1, 0], \"max\": [1, 2, 1] }"),
                "PATTERN_BAD_BOUNDS");
    }

    @Test
    void layersMustCoverEveryYAndMatchTheBounds()
    {
        String missingLayer = MultiblockTestSupport.SMALL_JSON.replace(
                ",\n    { \"y\": 2, \"rows\": [\"SSS\", \"SSS\", \"...\"] }", "");
        assertError(missingLayer, "PATTERN_BAD_LAYERS");
        String shortRow = MultiblockTestSupport.SMALL_JSON.replace(
                "{ \"y\": 2, \"rows\": [\"SSS\", \"SSS\", \"...\"] }",
                "{ \"y\": 2, \"rows\": [\"SS\", \"SSS\", \"...\"] }");
        assertError(shortRow, "PATTERN_BAD_LAYERS");
        String wrongRowCount = MultiblockTestSupport.SMALL_JSON.replace(
                "{ \"y\": 2, \"rows\": [\"SSS\", \"SSS\", \"...\"] }",
                "{ \"y\": 2, \"rows\": [\"SSS\"] }");
        assertError(wrongRowCount, "PATTERN_BAD_LAYERS");
        String duplicateLayer = MultiblockTestSupport.SMALL_JSON.replace(
                "{ \"y\": 2, \"rows\": [\"SSS\", \"SSS\", \"...\"] }",
                "{ \"y\": 1, \"rows\": [\"SSS\", \"SSS\", \"...\"] }");
        assertError(duplicateLayer, "PATTERN_BAD_LAYERS");
    }

    @Test
    void unknownLegendCharacterIsReported()
    {
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "{ \"y\": 0, \"rows\": [\"SSS\", \".C.\", \"...\"] }",
                        "{ \"y\": 0, \"rows\": [\"SSS\", \".C.\", \"..X\"] }"),
                "PATTERN_BAD_LEGEND");
    }

    @Test
    void controllerMustBeUniqueAndAtTheOrigin()
    {
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "{ \"y\": 0, \"rows\": [\"SSS\", \".C.\", \"...\"] }",
                        "{ \"y\": 0, \"rows\": [\"SSS\", \"C..\", \"...\"] }"),
                "PATTERN_CONTROLLER_CELL");
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "{ \"y\": 0, \"rows\": [\"SSS\", \".C.\", \"...\"] }",
                        "{ \"y\": 0, \"rows\": [\"SSS\", \".C.\", \"..C\"] }"),
                "PATTERN_CONTROLLER_CELL");
    }

    @Test
    void portsMustBeUniqueLiquidAndDirectional()
    {
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"face\": \"right\", \"type\": \"LIQUID\"",
                        "\"face\": \"front\", \"type\": \"LIQUID\""),
                "PATTERN_BAD_PORT");
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"face\": \"right\", \"type\": \"LIQUID\"",
                        "\"face\": \"right\", \"type\": \"GAS\""),
                "PATTERN_BAD_PORT");
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"face\": \"right\", \"type\": \"LIQUID\", \"direction\": \"OUT\"",
                        "\"face\": \"right\", \"type\": \"LIQUID\", \"direction\": \"SIDEWAYS\""),
                "PATTERN_BAD_PORT");
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "{ \"name\": \"product\"", "{ \"name\": \"feed\""),
                "PATTERN_BAD_PORT");
        String noPorts = MultiblockTestSupport.SMALL_JSON.replace(
                "\"ports\": [\n    { \"name\": \"feed\", \"face\": \"front\", \"type\": \"LIQUID\", \"direction\": \"IN\" },\n    { \"name\": \"product\", \"face\": \"right\", \"type\": \"LIQUID\", \"direction\": \"OUT\" }\n  ]",
                "\"ports\": []");
        assertError(noPorts, "PATTERN_BAD_PORT");
    }

    @Test
    void baseKindAndMaturityAreEnumerated()
    {
        assertError(MultiblockTestSupport.SMALL_JSON.replace("\"base_kind\": \"cstr_reactor\"",
                "\"base_kind\": \"process_tank\""), "PATTERN_UNSUPPORTED_BASE");
        assertError(MultiblockTestSupport.SMALL_JSON.replace("\"maturity\": \"EXPERIMENTAL\"",
                "\"maturity\": \"BETA\""), "PATTERN_BAD_MATURITY");
    }

    @Test
    void scalingAcceptsFixedAndCountDrivenModesAndOnlyTheDistillationStageCount()
    {
        String perInterior = MultiblockTestSupport.SMALL_JSON.replace("\"ports\": [",
                "\"scaling\": { \"capacity_ml\": { \"mode\": \"per_interior\", \"base\": 4000, \"value\": 500 } },\n  \"ports\": [");
        MultiblockPatternJson.ParseResult perInteriorParsed = parse(perInterior, "test:small");
        assertTrue(perInteriorParsed.ok(), perInteriorParsed.diagnostics().toString());
        assertTrue(perInteriorParsed.pattern().scaling().isPerInterior());
        assertEquals(4500, perInteriorParsed.pattern().scaling().capacityFor(4000,
                perInteriorParsed.pattern().interiorCount()));
        String fixedCapacity = MultiblockTestSupport.SMALL_JSON.replace("\"ports\": [",
                "\"scaling\": { \"capacity_ml\": { \"mode\": \"fixed\", \"value\": 17500 } },\n  \"ports\": [");
        MultiblockPatternJson.ParseResult parsed = parse(fixedCapacity, "test:small");
        assertTrue(parsed.ok(), parsed.diagnostics().toString());
        assertEquals(17500, parsed.pattern().scaling().capacityMl());
        assertNull(parsed.pattern().scaling().stageCount());
        String stagesOnReactor = MultiblockTestSupport.SMALL_JSON.replace("\"ports\": [",
                "\"scaling\": { \"stage_count\": { \"mode\": \"fixed\", \"value\": 22 } },\n  \"ports\": [");
        assertError(stagesOnReactor, "PATTERN_BAD_SCALING");
        String tower = MultiblockTestSupport.SMALL_JSON
                .replace("\"base_kind\": \"cstr_reactor\"", "\"base_kind\": \"distillation_column\"")
                .replace("\"ports\": [",
                        "\"scaling\": { \"capacity_ml\": { \"mode\": \"fixed\", \"value\": 8500 }, "
                                + "\"stage_count\": { \"mode\": \"fixed\", \"value\": 22 } },\n  \"ports\": [");
        MultiblockPatternJson.ParseResult towerParsed = parse(tower, "test:small");
        assertTrue(towerParsed.ok(), towerParsed.diagnostics().toString());
        assertEquals(8500, towerParsed.pattern().scaling().capacityMl());
        assertEquals(22, towerParsed.pattern().scaling().stageCount());
        String countDrivenTower = MultiblockTestSupport.SMALL_JSON
                .replace("\"base_kind\": \"cstr_reactor\"", "\"base_kind\": \"distillation_column\"")
                .replace("\"ports\": [",
                        "\"scaling\": { \"stage_count\": { \"mode\": \"per_shell_layer\", \"base\": 8, "
                                + "\"value\": 2, \"min\": 10, \"max\": 40 } },\n  \"ports\": [");
        MultiblockPatternJson.ParseResult countDrivenParsed = parse(countDrivenTower, "test:small");
        assertTrue(countDrivenParsed.ok(), countDrivenParsed.diagnostics().toString());
        assertTrue(countDrivenParsed.pattern().scaling().isPerShellLayer());
        assertEquals(14, countDrivenParsed.pattern().scaling().stageCountFor(10,
                countDrivenParsed.pattern().shellLayerCount()), "8 + 2 * 3 shell layers, min 10");
        String outOfRange = MultiblockTestSupport.SMALL_JSON.replace("\"ports\": [",
                "\"scaling\": { \"capacity_ml\": { \"mode\": \"fixed\", \"value\": 0 } },\n  \"ports\": [");
        assertError(outOfRange, "PATTERN_BAD_SCALING");
    }

    @Test
    void legendRulesRejectConflictingOrEmptyEntries()
    {
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"S\": { \"blocks\": [\"minecraft:iron_block\"] }",
                        "\"S\": { \"blocks\": [\"minecraft:air\"] }"),
                "PATTERN_BAD_LEGEND");
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"S\": { \"blocks\": [\"minecraft:iron_block\"] }",
                        "\"S\": { \"air\": true, \"optional\": true }"),
                "PATTERN_BAD_LEGEND");
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"I\": { \"air\": true, \"interior\": true }",
                        "\"I\": { \"interior\": true }"),
                "PATTERN_BAD_LEGEND");
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"C\": { \"controller\": true }",
                        "\"C\": { \"controller\": true, \"blocks\": [\"minecraft:iron_block\"] }"),
                "PATTERN_BAD_LEGEND");
        assertError(MultiblockTestSupport.SMALL_JSON.replace(
                        "\"S\": { \"blocks\": [\"minecraft:iron_block\"] }",
                        "\"S\": {}"),
                "PATTERN_BAD_LEGEND");
    }

    @Test
    void unknownBlocksAreWarningsAndDoNotFailThePattern()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        List<MultiblockDiagnostic> allKnown = MultiblockPatternJson.unknownBlocks(pattern, id -> true);
        assertTrue(allKnown.isEmpty(), allKnown.toString());
        List<MultiblockDiagnostic> ironUnknown = MultiblockPatternJson.unknownBlocks(pattern,
                id -> !"minecraft:iron_block".equals(id));
        assertEquals(1, ironUnknown.size(), ironUnknown.toString());
        assertEquals("UNKNOWN_BLOCK", ironUnknown.get(0).code());
        assertEquals(MultiblockDiagnostic.Severity.WARNING, ironUnknown.get(0).severity());
        List<MultiblockDiagnostic> noneKnown = MultiblockPatternJson.unknownBlocks(pattern, id -> false);
        assertTrue(noneKnown.size() >= 2, noneKnown.toString());
        assertTrue(noneKnown.stream().allMatch(diagnostic -> "UNKNOWN_BLOCK".equals(diagnostic.code())));
    }
}
