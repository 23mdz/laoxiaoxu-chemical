package com.chemical.core.multiblock;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * V9-a.1 Minecraft-free presentation and permission model for the multiblock
 * menu / screen and the JEI pattern page.
 *
 * <p>The Forge adapters ({@code MultiblockMenu}, {@code MultiblockScreen},
 * {@code MultiblockUiPayload}) and the client JEI page only translate and draw
 * the data produced here. Keeping the rules in this class lets the plain JUnit
 * suite assert what the UI shows (state, maturity, ports, diagnostics) and
 * which buttons are enabled without booting a client.</p>
 *
 * <p>Diagnostics are display-only: nothing in this class mutates a world or a
 * block entity.</p>
 */
public final class MultiblockUiModel
{
    /** Maximum squared distance (64 blocks, matching {@code ProcessMenu}). */
    public static final double MAX_ACTION_DISTANCE_SQ = 64.0;

    /** Button ids use the vanilla menu-button channel ({@code clickMenuButton}). */
    public static final int BUTTON_ASSEMBLE = 0;
    public static final int BUTTON_DISASSEMBLE = 1;
    public static final int BUTTON_SELECT_NEXT = 2;
    public static final int BUTTON_VALIDATE = 3;

    /** Cap of diagnostics shown per page (the matcher already caps at 32). */
    public static final int MAX_DIAGNOSTIC_LINES = MultiblockMatch.MAX_DIAGNOSTICS;
    /** Cap of load-report entries shown in the menu (the report itself is not truncated). */
    public static final int MAX_REPORT_LINES = 8;

    private MultiblockUiModel()
    {
    }

    /** A server-validated menu action. */
    public enum Action
    {
        ASSEMBLE,
        DISASSEMBLE,
        SELECT_NEXT,
        VALIDATE;

        /** Translation key of the button label. */
        public String labelKey()
        {
            return "chemical.multiblock.button." + name().toLowerCase(Locale.ROOT);
        }

        /** Menu button id of this action. */
        public int buttonId()
        {
            return switch (this)
            {
                case ASSEMBLE -> BUTTON_ASSEMBLE;
                case DISASSEMBLE -> BUTTON_DISASSEMBLE;
                case SELECT_NEXT -> BUTTON_SELECT_NEXT;
                case VALIDATE -> BUTTON_VALIDATE;
            };
        }

        /** Parses a menu button id; out-of-range ids are ignored. */
        @Nullable
        public static Action fromButtonId(int id)
        {
            return switch (id)
            {
                case BUTTON_ASSEMBLE -> ASSEMBLE;
                case BUTTON_DISASSEMBLE -> DISASSEMBLE;
                case BUTTON_SELECT_NEXT -> SELECT_NEXT;
                case BUTTON_VALIDATE -> VALIDATE;
                default -> null;
            };
        }
    }

    /** Declared port shown as name / face / direction / type. */
    public record PortView(String name, String face, String direction, String type)
    {
    }

    /**
     * One argument of a translated line: either a literal text or the key of a
     * nested translation (state name, maturity, diagnostic code, ...).
     */
    public record Arg(boolean translatable, String value)
    {
        public Arg
        {
            value = value == null ? "" : value;
        }

        public static Arg text(String value)
        {
            return new Arg(false, value);
        }

        public static Arg key(String key)
        {
            return new Arg(true, key);
        }
    }

    /** One rendered row; the screen translates it with {@link #args()}. */
    public record Line(String key, List<Arg> args)
    {
        public Line
        {
            args = args == null ? List.of() : List.copyOf(args);
        }

        public static Line of(String key, Arg... args)
        {
            return new Line(key, List.of(args));
        }
    }

    /** Immutable snapshot rendered by the menu screen. */
    public record ViewModel(MultiblockState state, @Nullable String selectedPatternId,
                            @Nullable String patternId, @Nullable String maturity,
                            @Nullable String baseKind, int spanX, int spanY, int spanZ,
                            int cells, int interiorCount, int capacityMl, double volumeMl,
                            int stageCount, int patternCount, List<PortView> ports,
                            List<MultiblockDiagnostic> diagnostics,
                            List<MultiblockDiagnostic> report)
    {
        public ViewModel
        {
            state = state == null ? MultiblockState.IDLE : state;
            ports = ports == null ? List.of() : List.copyOf(ports);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
            report = report == null ? List.of() : List.copyOf(report);
            if (!Double.isFinite(volumeMl) || volumeMl < 0.0) volumeMl = 0.0;
            if (capacityMl < 0) capacityMl = 0;
            if (patternCount < 0) patternCount = 0;
        }
    }

    /** One button and whether it is currently enabled. */
    public record ButtonState(Action action, boolean enabled)
    {
    }

    /**
     * Builds the view snapshot from a loaded pattern (or {@code null} when no
     * pattern resolves) and the controller's transient values.
     */
    public static ViewModel of(@Nullable MultiblockPattern pattern, MultiblockState state,
                               @Nullable String selectedPatternId, int patternCount,
                               List<MultiblockDiagnostic> diagnostics,
                               List<MultiblockDiagnostic> report,
                               int capacityMl, double volumeMl, int stageCount)
    {
        List<PortView> ports = new ArrayList<>();
        if (pattern != null)
        {
            for (MultiblockPattern.Port port : pattern.ports())
                ports.add(new PortView(port.name(), port.face().name(), port.direction().name(), port.type().name()));
        }
        return new ViewModel(
                state == null ? MultiblockState.IDLE : state,
                selectedPatternId,
                pattern == null ? selectedPatternId : pattern.id(),
                pattern == null ? null : pattern.maturity().name(),
                pattern == null ? null : pattern.baseKind(),
                pattern == null ? 0 : pattern.spanX(),
                pattern == null ? 0 : pattern.spanY(),
                pattern == null ? 0 : pattern.spanZ(),
                pattern == null ? 0 : pattern.cellCount(),
                pattern == null ? 0 : pattern.interiorCount(),
                capacityMl, volumeMl, stageCount, patternCount,
                ports, diagnostics, report);
    }

    /**
     * True when a menu action may run: server side, non-spectator, within the
     * 64-block squared distance. A NaN distance is rejected.
     */
    public static boolean mayAct(double distanceSq, boolean serverSide, boolean spectator)
    {
        return serverSide && !spectator && Double.isFinite(distanceSq)
                && distanceSq >= 0.0 && distanceSq <= MAX_ACTION_DISTANCE_SQ;
    }

    /** Assemble only from IDLE or BROKEN (a FORMED controller is already formed). */
    public static boolean canAssemble(MultiblockState state)
    {
        return state == MultiblockState.IDLE || state == MultiblockState.BROKEN;
    }

    /** Disassemble any non-IDLE controller (contents are always kept). */
    public static boolean canDisassemble(MultiblockState state)
    {
        return state != null && state != MultiblockState.IDLE;
    }

    /** Pattern changes need a controller that is neither formed nor unloaded. */
    public static boolean canSelectNext(MultiblockState state)
    {
        return state == MultiblockState.IDLE || state == MultiblockState.BROKEN;
    }

    /** Validate is always available; it is read-only. */
    public static boolean canValidate(MultiblockState state)
    {
        return state != null;
    }

    /** Enabled flags for the four action buttons. */
    public static List<ButtonState> buttons(MultiblockState state, int patternCount)
    {
        return List.of(
                new ButtonState(Action.ASSEMBLE, canAssemble(state)),
                new ButtonState(Action.DISASSEMBLE, canDisassemble(state)),
                new ButtonState(Action.SELECT_NEXT, canSelectNext(state) && patternCount > 1),
                new ButtonState(Action.VALIDATE, canValidate(state)));
    }

    /** True when the action with this id is enabled for the given state and pattern count. */
    public static boolean isEnabled(int buttonId, MultiblockState state, int patternCount)
    {
        Action action = Action.fromButtonId(buttonId);
        if (action == null) return false;
        return switch (action)
        {
            case ASSEMBLE -> canAssemble(state);
            case DISASSEMBLE -> canDisassemble(state);
            case SELECT_NEXT -> canSelectNext(state) && patternCount > 1;
            case VALIDATE -> canValidate(state);
        };
    }

    /**
     * Next pattern id in display order, wrapping around. When the current id is
     * unknown (or null) the first pattern is selected. Returns {@code null} only
     * when no pattern is available.
     */
    @Nullable
    public static String nextPatternId(List<String> patternIds, @Nullable String currentId)
    {
        if (patternIds == null || patternIds.isEmpty()) return null;
        int index = currentId == null ? -1 : patternIds.indexOf(currentId);
        return patternIds.get((index + 1) % patternIds.size());
    }

    /** Header/status/ports lines (left side of the screen). */
    public static List<Line> infoLines(ViewModel view)
    {
        List<Line> lines = new ArrayList<>();
        MultiblockState state = view.state();
        lines.add(Line.of("chemical.multiblock.ui.state",
                Arg.key("chemical.multiblock.state." + state.persistedName())));
        if (view.patternId() == null)
        {
            lines.add(Line.of("chemical.multiblock.ui.no_pattern"));
        }
        else
        {
            String maturityKey = view.maturity() == null
                    ? "chemical.multiblock.maturity.experimental"
                    : "chemical.multiblock.maturity." + view.maturity().toLowerCase(Locale.ROOT);
            lines.add(Line.of("chemical.multiblock.ui.pattern",
                    Arg.text(view.patternId()), Arg.key(maturityKey)));
        }
        if (view.baseKind() != null)
            lines.add(Line.of("chemical.multiblock.ui.base_kind", Arg.text(view.baseKind())));
        if (view.patternId() != null)
        {
            lines.add(Line.of("chemical.multiblock.ui.size",
                    Arg.text(Integer.toString(view.spanX())),
                    Arg.text(Integer.toString(view.spanY())),
                    Arg.text(Integer.toString(view.spanZ())),
                    Arg.text(Integer.toString(view.cells())),
                    Arg.text(Integer.toString(view.interiorCount()))));
            lines.add(Line.of("chemical.multiblock.ui.capacity",
                    Arg.text(Integer.toString(view.capacityMl())),
                    Arg.text(String.format(Locale.ROOT, "%.1f", view.volumeMl()))));
        }
        if (view.stageCount() >= 0)
            lines.add(Line.of("chemical.multiblock.ui.stages", Arg.text(Integer.toString(view.stageCount()))));
        if (view.patternId() == null)
        {
            lines.add(Line.of("chemical.multiblock.ui.no_ports"));
        }
        else if (view.ports().isEmpty())
        {
            lines.add(Line.of("chemical.multiblock.ui.no_ports"));
        }
        else
        {
            for (PortView port : view.ports())
            {
                lines.add(Line.of("chemical.multiblock.ui.port",
                        Arg.text(port.name()),
                        faceArg(port.face()),
                        directionArg(port.direction()),
                        typeArg(port.type())));
            }
        }
        lines.add(Line.of("chemical.multiblock.ui.menu_hint"));
        return lines;
    }

    /**
     * Diagnostics and the pattern load report, in display order. At most
     * {@link #MAX_DIAGNOSTIC_LINES} diagnostics and {@link #MAX_REPORT_LINES}
     * report entries are kept; the full list stays in the view.
     */
    public static List<Line> diagnosticLines(ViewModel view)
    {
        List<Line> lines = new ArrayList<>();
        int diagnostics = Math.min(view.diagnostics().size(), MAX_DIAGNOSTIC_LINES);
        for (int i = 0; i < diagnostics; i++)
        {
            MultiblockDiagnostic diagnostic = view.diagnostics().get(i);
            lines.add(diagnosticLine(diagnostic));
        }
        if (!view.report().isEmpty())
        {
            lines.add(Line.of("chemical.multiblock.ui.report_header"));
            int report = Math.min(view.report().size(), MAX_REPORT_LINES);
            for (int i = 0; i < report; i++)
                lines.add(reportLine(view.report().get(i)));
            if (view.report().size() > report)
            {
                lines.add(Line.of("chemical.multiblock.ui.report_more",
                        Arg.text(Integer.toString(view.report().size() - report))));
            }
        }
        if (lines.isEmpty())
            lines.add(Line.of("chemical.multiblock.ui.no_diagnostics"));
        return lines;
    }

    /** All lines: info lines followed by diagnostics/report lines. */
    public static List<Line> lines(ViewModel view)
    {
        List<Line> lines = new ArrayList<>(infoLines(view));
        lines.addAll(diagnosticLines(view));
        return lines;
    }

    private static Line diagnosticLine(MultiblockDiagnostic diagnostic)
    {
        Arg severity = Arg.key(severityKey(diagnostic.severity()));
        Arg code = Arg.key("chemical.multiblock.diag." + diagnostic.code());
        Arg message = Arg.text(diagnostic.message());
        if (diagnostic.world() != null)
        {
            return Line.of("chemical.multiblock.ui.diag_at", severity, code, message,
                    Arg.text(Integer.toString(diagnostic.world().x())),
                    Arg.text(Integer.toString(diagnostic.world().y())),
                    Arg.text(Integer.toString(diagnostic.world().z())));
        }
        return Line.of("chemical.multiblock.ui.diag", severity, code, message);
    }

    private static Line reportLine(MultiblockDiagnostic diagnostic)
    {
        return Line.of("chemical.multiblock.ui.report_line",
                Arg.key(severityKey(diagnostic.severity())),
                Arg.key("chemical.multiblock.diag." + diagnostic.code()),
                Arg.text(diagnostic.message()));
    }

    public static String severityKey(MultiblockDiagnostic.Severity severity)
    {
        String name = severity == null ? "info" : severity.name().toLowerCase(Locale.ROOT);
        return "chemical.multiblock.ui.severity." + name;
    }

    private static Arg faceArg(String face)
    {
        String lower = face == null ? "" : face.toLowerCase(Locale.ROOT);
        return switch (lower)
        {
            case "front", "back", "left", "right", "up", "down" -> Arg.key("chemical.multiblock.face." + lower);
            default -> Arg.text(face == null ? "" : face);
        };
    }

    private static Arg directionArg(String direction)
    {
        String lower = direction == null ? "" : direction.toLowerCase(Locale.ROOT);
        return switch (lower)
        {
            case "in", "out" -> Arg.key("chemical.multiblock.direction." + lower);
            default -> Arg.text(direction == null ? "" : direction);
        };
    }

    private static Arg typeArg(String type)
    {
        String lower = type == null ? "" : type.toLowerCase(Locale.ROOT);
        if ("liquid".equals(lower)) return Arg.key("chemical.multiblock.port_type.liquid");
        return Arg.text(type == null ? "" : type);
    }
}
