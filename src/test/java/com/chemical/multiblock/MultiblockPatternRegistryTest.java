package com.chemical.multiblock;

import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockPatternRegistry;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-a snapshot/reload semantics without a server. */
class MultiblockPatternRegistryTest
{
    private static final String SMALL = "test:small";

    private static Map<String, String> sources(String id, String json)
    {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(id, json);
        return map;
    }

    @Test
    void applyLoadsPatternsAndRevisionIncrementsMonotonically()
    {
        MultiblockPatternRegistry registry = new MultiblockPatternRegistry();
        assertEquals(0, registry.revision());
        MultiblockPatternRegistry.Snapshot first = registry.apply(sources("test:small", MultiblockTestSupport.SMALL_JSON));
        assertEquals(1, first.revision());
        assertEquals(1, first.patterns().size());
        assertTrue(first.find(SMALL).isPresent());
        assertTrue(first.diagnostics().isEmpty(), first.diagnostics().toString());

        MultiblockPatternRegistry.Snapshot second = registry.apply(sources("test:small", MultiblockTestSupport.SMALL_JSON));
        assertEquals(2, second.revision());
        assertEquals(1, second.patterns().size());
    }

    @Test
    void snapshotIsImmutable()
    {
        MultiblockPatternRegistry registry = new MultiblockPatternRegistry();
        MultiblockPatternRegistry.Snapshot snapshot = registry.apply(sources("test:small", MultiblockTestSupport.SMALL_JSON));
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.patterns().put("test:x", snapshot.sorted().get(0)));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.diagnostics().add(
                MultiblockDiagnostic.error("X", "x")));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.sorted().clear());
        MultiblockPattern pattern = snapshot.patterns().get(SMALL);
        assertThrows(UnsupportedOperationException.class, () -> pattern.cells().clear());
        assertThrows(UnsupportedOperationException.class, () -> pattern.ports().clear());
    }

    @Test
    void brokenReloadKeepsTheLastKnownGoodDefinition()
    {
        MultiblockPatternRegistry registry = new MultiblockPatternRegistry();
        registry.apply(sources("test:small", MultiblockTestSupport.SMALL_JSON));
        String broken = MultiblockTestSupport.SMALL_JSON.replace("\"schema\": 1", "\"schema\": 2");
        MultiblockPatternRegistry.Snapshot snapshot = registry.apply(sources("test:small", broken));
        assertEquals(2, snapshot.revision());
        assertEquals(1, snapshot.patterns().size(), "last-known-good pattern must survive");
        assertEquals("cstr_reactor", snapshot.patterns().get(SMALL).baseKind());
        assertTrue(snapshot.diagnostics().stream().anyMatch(d -> "PATTERN_STALE".equals(d.code())),
                snapshot.diagnostics().toString());
        assertTrue(snapshot.diagnostics().stream().anyMatch(d -> "PATTERN_SCHEMA_UNSUPPORTED".equals(d.code())));
        assertTrue(snapshot.diagnostics().stream().anyMatch(MultiblockDiagnostic::isError));
    }

    @Test
    void firstLoadFailureIsSkippedNotHalfRegistered()
    {
        MultiblockPatternRegistry registry = new MultiblockPatternRegistry();
        String broken = MultiblockTestSupport.SMALL_JSON.replace("\"id\": \"test:small\"", "\"id\": \"test:other\"");
        MultiblockPatternRegistry.Snapshot snapshot = registry.apply(sources("test:small", broken));
        assertEquals(1, snapshot.revision());
        assertTrue(snapshot.patterns().isEmpty());
        assertFalse(snapshot.errors().isEmpty());
        assertEquals("PATTERN_ID_MISMATCH", snapshot.errors().get(0).code());
    }

    @Test
    void aRemovedResourceDropsThePattern()
    {
        MultiblockPatternRegistry registry = new MultiblockPatternRegistry();
        registry.apply(sources("test:small", MultiblockTestSupport.SMALL_JSON));
        MultiblockPatternRegistry.Snapshot snapshot = registry.apply(Map.of());
        assertEquals(2, snapshot.revision());
        assertTrue(snapshot.patterns().isEmpty());
        assertTrue(registry.find(SMALL).isEmpty());
    }

    @Test
    void unknownBlockIsAWarningAndPatternStillLoads()
    {
        MultiblockPatternRegistry registry = new MultiblockPatternRegistry();
        MultiblockPatternRegistry.Snapshot snapshot = registry.apply(
                sources("test:small", MultiblockTestSupport.SMALL_JSON),
                id -> !"minecraft:iron_block".equals(id));
        assertEquals(1, snapshot.patterns().size());
        List<MultiblockDiagnostic> diagnostics = snapshot.diagnostics();
        assertEquals(1, diagnostics.size(), diagnostics.toString());
        assertEquals("UNKNOWN_BLOCK", diagnostics.get(0).code());
        assertFalse(diagnostics.get(0).isError());
    }

    @Test
    void patternsAreFilteredByControllerAndSorted()
    {
        MultiblockPatternRegistry registry = new MultiblockPatternRegistry();
        Map<String, String> map = new LinkedHashMap<>();
        map.put("test:small", MultiblockTestSupport.SMALL_JSON);
        String optional = MultiblockTestSupport.OPTIONAL_JSON.replace("\"id\": \"test:optional\"", "\"id\": \"test:aaa\"");
        map.put("test:aaa", optional);
        MultiblockPatternRegistry.Snapshot snapshot = registry.apply(map);
        List<MultiblockPattern> sorted = snapshot.sorted();
        assertEquals(2, sorted.size());
        assertEquals("test:aaa", sorted.get(0).id());
        List<MultiblockPattern> controller = snapshot.forController("chemical:multiblock_controller");
        assertEquals(2, controller.size());
        assertTrue(snapshot.forController("other:controller").isEmpty());
    }
}
