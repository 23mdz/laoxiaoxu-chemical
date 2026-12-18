package com.chemical.multiblock;

import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.core.multiblock.MultiblockUiModel;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V9-a.1 headless assertions for the multiblock menu/screen model: what the
 * screen is told to draw (state, maturity, ports, diagnostics with world
 * positions), which buttons are enabled, the 64-block permission gate and the
 * pattern-selection path.
 */
class MultiblockUiModelTest
{
    private static MultiblockUiModel.ViewModel view(MultiblockPattern pattern, MultiblockState state,
                                                    int patternCount, List<MultiblockDiagnostic> diagnostics,
                                                    List<MultiblockDiagnostic> report)
    {
        return MultiblockUiModel.of(pattern, state, pattern == null ? null : pattern.id(), patternCount,
                diagnostics, report, 5_000, 123.4, -1);
    }

    private static MultiblockUiModel.Line find(List<MultiblockUiModel.Line> lines, String key)
    {
        return lines.stream().filter(line -> line.key().equals(key)).findFirst().orElse(null);
    }

    private static List<MultiblockUiModel.Line> only(List<MultiblockUiModel.Line> lines, String key)
    {
        return lines.stream().filter(line -> line.key().equals(key)).toList();
    }

    private static MultiblockDiagnostic diag(MultiblockDiagnostic.Severity severity, String code,
                                             String message, LocalPos world)
    {
        return new MultiblockDiagnostic(severity, code, message, null, world);
    }

    @Test
    void infoLinesDescribeStatePatternSizeCapacityAndPorts()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        List<MultiblockUiModel.Line> lines = MultiblockUiModel.infoLines(view(pattern, MultiblockState.IDLE, 2,
                List.of(), List.of()));

        MultiblockUiModel.Line state = find(lines, "chemical.multiblock.ui.state");
        assertNotNull(state);
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.state.idle"), state.args().get(0));

        MultiblockUiModel.Line patternLine = find(lines, "chemical.multiblock.ui.pattern");
        assertNotNull(patternLine);
        assertEquals(new MultiblockUiModel.Arg(false, "test:small"), patternLine.args().get(0));
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.maturity.experimental"),
                patternLine.args().get(1));

        MultiblockUiModel.Line baseKind = find(lines, "chemical.multiblock.ui.base_kind");
        assertNotNull(baseKind);
        assertEquals("cstr_reactor", baseKind.args().get(0).value());

        MultiblockUiModel.Line size = find(lines, "chemical.multiblock.ui.size");
        assertNotNull(size);
        assertEquals(List.of("3", "3", "3", "27", "1"),
                size.args().stream().map(MultiblockUiModel.Arg::value).toList());

        MultiblockUiModel.Line capacity = find(lines, "chemical.multiblock.ui.capacity");
        assertNotNull(capacity);
        assertEquals("5000", capacity.args().get(0).value());
        assertEquals("123.4", capacity.args().get(1).value());

        List<MultiblockUiModel.Line> ports = only(lines, "chemical.multiblock.ui.port");
        assertEquals(2, ports.size());
        assertEquals("feed", ports.get(0).args().get(0).value());
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.face.front"), ports.get(0).args().get(1));
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.direction.in"), ports.get(0).args().get(2));
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.port_type.liquid"),
                ports.get(0).args().get(3));
        assertEquals("product", ports.get(1).args().get(0).value());
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.face.right"), ports.get(1).args().get(1));
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.direction.out"), ports.get(1).args().get(2));

        assertNull(find(lines, "chemical.multiblock.ui.stages"), "a pattern without stage scaling hides the line");
        assertEquals("chemical.multiblock.ui.menu_hint", lines.get(lines.size() - 1).key());
        assertFalse(lines.stream().anyMatch(line -> line.key().equals("chemical.multiblock.ui.no_pattern")));
    }

    @Test
    void stageCountIsShownWhenScaleDeclaresIt() throws IOException
    {
        MultiblockPattern tower = MultiblockTestSupport.pattern(
                Files.readString(MultiblockTestSupport.resource(
                        "data/chemical/multiblocks/distillation_tower.json")),
                "chemical:distillation_tower");
        MultiblockUiModel.ViewModel model = MultiblockUiModel.of(tower, MultiblockState.FORMED, tower.id(), 2,
                List.of(), List.of(), 11_500, 10.0, 22);
        MultiblockUiModel.Line stages = find(MultiblockUiModel.infoLines(model), "chemical.multiblock.ui.stages");
        assertNotNull(stages);
        assertEquals("22", stages.args().get(0).value());
    }

    @Test
    void missingPatternDegradesToNoPatternAndNoPorts()
    {
        MultiblockUiModel.ViewModel model = view(null, MultiblockState.IDLE, 0, List.of(), List.of());
        List<MultiblockUiModel.Line> lines = MultiblockUiModel.infoLines(model);
        assertNull(find(lines, "chemical.multiblock.ui.pattern"));
        assertNotNull(find(lines, "chemical.multiblock.ui.no_pattern"));
        assertNotNull(find(lines, "chemical.multiblock.ui.no_ports"));
        assertNull(find(lines, "chemical.multiblock.ui.base_kind"));
        assertNull(find(lines, "chemical.multiblock.ui.size"));
        assertNull(find(lines, "chemical.multiblock.ui.capacity"));
        List<MultiblockUiModel.Line> diagnostics = MultiblockUiModel.diagnosticLines(model);
        assertEquals(List.of("chemical.multiblock.ui.no_diagnostics"),
                diagnostics.stream().map(MultiblockUiModel.Line::key).toList());
    }

    @Test
    void diagnosticLinesCarrySeverityCodeMessageAndWorldPosition()
    {
        List<MultiblockDiagnostic> diagnostics = List.of(
                diag(MultiblockDiagnostic.Severity.ERROR, "MISSING_BLOCK",
                        "expected minecraft:iron_block, found air", new LocalPos(3, 100, -4)),
                diag(MultiblockDiagnostic.Severity.WARNING, "CAPACITY_CLAMPED", "capacity kept", null));
        MultiblockUiModel.ViewModel model = view(MultiblockTestSupport.small(), MultiblockState.BROKEN, 1,
                diagnostics, List.of());
        List<MultiblockUiModel.Line> lines = MultiblockUiModel.diagnosticLines(model);

        assertEquals(2, lines.size());
        MultiblockUiModel.Line located = lines.get(0);
        assertEquals("chemical.multiblock.ui.diag_at", located.key());
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.ui.severity.error"),
                located.args().get(0));
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.diag.MISSING_BLOCK"),
                located.args().get(1));
        assertEquals("expected minecraft:iron_block, found air", located.args().get(2).value());
        assertEquals(List.of("3", "100", "-4"),
                located.args().subList(3, 6).stream().map(MultiblockUiModel.Arg::value).toList());

        MultiblockUiModel.Line unlocated = lines.get(1);
        assertEquals("chemical.multiblock.ui.diag", unlocated.key());
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.ui.severity.warning"),
                unlocated.args().get(0));
        assertEquals(new MultiblockUiModel.Arg(true, "chemical.multiblock.diag.CAPACITY_CLAMPED"),
                unlocated.args().get(1));
        assertEquals(3, unlocated.args().size());
    }

    @Test
    void diagnosticsAndReportAreTruncatedForDisplay()
    {
        List<MultiblockDiagnostic> diagnostics = new ArrayList<>();
        for (int i = 0; i < 40; i++)
            diagnostics.add(diag(MultiblockDiagnostic.Severity.ERROR, "MISSING_BLOCK", "m" + i, null));
        List<MultiblockDiagnostic> report = new ArrayList<>();
        for (int i = 0; i < 10; i++)
            report.add(diag(MultiblockDiagnostic.Severity.WARNING, "PATTERN_STALE", "r" + i, null));
        MultiblockUiModel.ViewModel model = view(MultiblockTestSupport.small(), MultiblockState.IDLE, 1,
                diagnostics, report);
        List<MultiblockUiModel.Line> lines = MultiblockUiModel.diagnosticLines(model);

        long diagLines = lines.stream().filter(line -> line.key().equals("chemical.multiblock.ui.diag")).count();
        assertEquals(MultiblockUiModel.MAX_DIAGNOSTIC_LINES, diagLines);
        assertEquals(MultiblockUiModel.MAX_DIAGNOSTIC_LINES + 1 + MultiblockUiModel.MAX_REPORT_LINES + 1,
                lines.size());
        MultiblockUiModel.Line more = find(lines, "chemical.multiblock.ui.report_more");
        assertNotNull(more);
        assertEquals("2", more.args().get(0).value());
        assertEquals(32, MultiblockUiModel.MAX_DIAGNOSTIC_LINES);
        assertEquals(8, MultiblockUiModel.MAX_REPORT_LINES);
    }

    @Test
    void buttonsFollowStateAndPatternCount()
    {
        assertEquals(List.of(true, false, true, true), enabled(MultiblockState.IDLE, 2));
        assertEquals(List.of(true, false, false, true), enabled(MultiblockState.IDLE, 1));
        assertEquals(List.of(false, true, false, true), enabled(MultiblockState.FORMED, 2));
        assertEquals(List.of(true, true, true, true), enabled(MultiblockState.BROKEN, 2));
        assertEquals(List.of(false, true, false, true), enabled(MultiblockState.UNLOADED, 2));
    }

    private static List<Boolean> enabled(MultiblockState state, int patternCount)
    {
        return MultiblockUiModel.buttons(state, patternCount).stream()
                .map(MultiblockUiModel.ButtonState::enabled).toList();
    }

    @Test
    void actionButtonIdsAndLabelKeysAreStable()
    {
        assertEquals(0, MultiblockUiModel.Action.ASSEMBLE.buttonId());
        assertEquals(1, MultiblockUiModel.Action.DISASSEMBLE.buttonId());
        assertEquals(2, MultiblockUiModel.Action.SELECT_NEXT.buttonId());
        assertEquals(3, MultiblockUiModel.Action.VALIDATE.buttonId());
        for (MultiblockUiModel.Action action : MultiblockUiModel.Action.values())
        {
            assertEquals(action, MultiblockUiModel.Action.fromButtonId(action.buttonId()));
            assertEquals("chemical.multiblock.button." + action.name().toLowerCase(java.util.Locale.ROOT),
                    action.labelKey());
        }
        assertNull(MultiblockUiModel.Action.fromButtonId(-1));
        assertNull(MultiblockUiModel.Action.fromButtonId(4));
        assertFalse(MultiblockUiModel.isEnabled(4, MultiblockState.IDLE, 2));
        assertTrue(MultiblockUiModel.isEnabled(3, MultiblockState.FORMED, 1));
        assertFalse(MultiblockUiModel.isEnabled(2, MultiblockState.FORMED, 2));
        assertFalse(MultiblockUiModel.isEnabled(2, MultiblockState.IDLE, 1));
        assertTrue(MultiblockUiModel.isEnabled(2, MultiblockState.IDLE, 2));
        assertFalse(MultiblockUiModel.isEnabled(0, MultiblockState.FORMED, 2));
        assertFalse(MultiblockUiModel.isEnabled(1, MultiblockState.IDLE, 2));
    }

    @Test
    void permissionGateRejectsClientSpectatorOutOfRangeAndNaN()
    {
        assertTrue(MultiblockUiModel.mayAct(0.0, true, false));
        assertTrue(MultiblockUiModel.mayAct(64.0, true, false));
        assertFalse(MultiblockUiModel.mayAct(64.0001, true, false));
        assertFalse(MultiblockUiModel.mayAct(-1.0, true, false));
        assertFalse(MultiblockUiModel.mayAct(Double.NaN, true, false));
        assertFalse(MultiblockUiModel.mayAct(Double.POSITIVE_INFINITY, true, false));
        assertFalse(MultiblockUiModel.mayAct(0.0, false, false), "client side must never act");
        assertFalse(MultiblockUiModel.mayAct(0.0, true, true), "spectators must never act");
        assertEquals(64.0, MultiblockUiModel.MAX_ACTION_DISTANCE_SQ);
    }

    @Test
    void nextPatternIdCyclesWrapsAndHandlesUnknownSelection()
    {
        List<String> ids = List.of("chemical:distillation_tower", "chemical:large_reactor");
        assertEquals("chemical:distillation_tower", MultiblockUiModel.nextPatternId(ids, null));
        assertEquals("chemical:large_reactor", MultiblockUiModel.nextPatternId(ids, "chemical:distillation_tower"));
        assertEquals("chemical:distillation_tower", MultiblockUiModel.nextPatternId(ids, "chemical:large_reactor"));
        assertEquals("chemical:distillation_tower", MultiblockUiModel.nextPatternId(ids, "chemical:removed"));
        assertEquals("chemical:large_reactor", MultiblockUiModel.nextPatternId(List.of("chemical:large_reactor"),
                "chemical:large_reactor"));
        assertNull(MultiblockUiModel.nextPatternId(List.of(), null));
        assertNull(MultiblockUiModel.nextPatternId(null, "x"));
    }

    @Test
    void viewCarriesSelectedIdAndFiniteVolume()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        MultiblockUiModel.ViewModel model = MultiblockUiModel.of(pattern, MultiblockState.BROKEN,
                "chemical:other", 3, List.of(), List.of(), 4000, Double.NaN, 4);
        assertEquals("test:small", model.patternId());
        assertEquals("chemical:other", model.selectedPatternId());
        assertEquals("EXPERIMENTAL", model.maturity());
        assertEquals(3, model.patternCount());
        assertEquals(0.0, model.volumeMl());
        assertEquals(4, model.stageCount());
        assertEquals(2, model.ports().size());
        assertEquals("feed", model.ports().get(0).name());
        assertEquals("FRONT", model.ports().get(0).face());
        assertEquals("IN", model.ports().get(0).direction());
        assertEquals("LIQUID", model.ports().get(0).type());
    }
}
