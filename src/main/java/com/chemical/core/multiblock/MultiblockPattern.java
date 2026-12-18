package com.chemical.core.multiblock;

import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Immutable multiblock pattern (V9-a schema 1).
 *
 * <p>This class is part of the Minecraft-free core: ids are plain strings,
 * positions are {@link LocalPos}, directions are {@link Dir}. The Forge/world
 * adapters convert at the boundary.</p>
 *
 * <p>Local coordinates: {@code +Z} is the controller front ({@code FACING}),
 * {@code +X} is the controller's left, {@code +Y} is up; the controller itself
 * sits at {@code (0,0,0)}. The pattern is defined once and rotated by the four
 * horizontal facings; there is no mirroring, tilt or vertical flip in v1.</p>
 */
public final class MultiblockPattern
{
    /** Pattern maturity shown in the UI/JEI; {@code STABLE} is an acceptance promise, not a parse switch. */
    public enum Maturity
    {
        EXPERIMENTAL,
        STABLE
    }

    /** Cell rule resolved from one legend entry. */
    public enum CellKind
    {
        /** Must be air. */
        AIR,
        /** Must be one of {@link Cell#blocks()}. */
        BLOCKS,
        /** Air is allowed; a placed block must be one of {@link Cell#blocks()}. */
        OPTIONAL_BLOCKS,
        /** Must be air and counts towards the per_interior capacity scaling (V9-b). */
        INTERIOR,
        /** The controller block; exactly one, at {@code (0,0,0)}. */
        CONTROLLER
    }

    /** One legend cell. {@code blocks} is empty except for {@link CellKind#BLOCKS} / {@link CellKind#OPTIONAL_BLOCKS}. */
    public record Cell(CellKind kind, List<String> blocks)
    {
        public Cell
        {
            if (kind == null) throw new IllegalArgumentException("cell kind");
            blocks = blocks == null ? List.of() : List.copyOf(blocks);
        }

        public boolean accepts(String blockId)
        {
            return (kind == CellKind.BLOCKS || kind == CellKind.OPTIONAL_BLOCKS)
                    && blockId != null && blocks.contains(blockId);
        }
    }

    /** Pattern face named in JSON, relative to the controller facing. */
    public enum Face
    {
        FRONT,
        BACK,
        LEFT,
        RIGHT,
        UP,
        DOWN;

        /** Resolves the local face to a world direction for a horizontal controller facing. */
        public Dir toWorld(Dir controllerFacing)
        {
            if (controllerFacing == null || !controllerFacing.horizontal()) controllerFacing = Dir.NORTH;
            return switch (this)
            {
                case FRONT -> controllerFacing;
                case BACK -> controllerFacing.opposite();
                // +X is the controller's left: when facing north (front -Z) left is west (-X)
                case LEFT -> controllerFacing.counterClockWise();
                case RIGHT -> controllerFacing.clockWise();
                case UP -> Dir.UP;
                case DOWN -> Dir.DOWN;
            };
        }

        @Nullable
        public static Face parse(String value)
        {
            if (value == null) return null;
            return switch (value.trim().toLowerCase(Locale.ROOT))
            {
                case "front" -> FRONT;
                case "back" -> BACK;
                case "left" -> LEFT;
                case "right" -> RIGHT;
                case "up" -> UP;
                case "down" -> DOWN;
                default -> null;
            };
        }
    }

    /**
     * A declared semantic port on one controller face. Port types are unified to
     * {@code LIQUID} in v1 (the flowsheet network only models liquid ports).
     */
    public record Port(String name, Face face, PortType type, PortDirection direction)
    {
        public Port
        {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("port name");
            if (face == null) throw new IllegalArgumentException("port face");
            if (type == null) throw new IllegalArgumentException("port type");
            if (direction == null) throw new IllegalArgumentException("port direction");
        }

        /** World direction of this port's face for a controller facing. */
        public Dir worldFace(Dir controllerFacing)
        {
            return face.toWorld(controllerFacing);
        }
    }

    private final String id;
    private final String controller;
    private final String baseKind;
    private final Maturity maturity;
    private final LocalPos min;
    private final LocalPos max;
    private final Map<LocalPos, Cell> cells;
    private final List<Port> ports;
    private final MultiblockScaling scaling;
    private final int interiorCount;
    private final int shellCellCount;
    private final int shellLayerCount;

    public MultiblockPattern(String id, String controller, String baseKind,
                             Maturity maturity, LocalPos min, LocalPos max,
                             Map<LocalPos, Cell> cells, List<Port> ports, MultiblockScaling scaling)
    {
        if (id == null) throw new IllegalArgumentException("id");
        if (controller == null) throw new IllegalArgumentException("controller");
        if (baseKind == null) throw new IllegalArgumentException("baseKind");
        if (maturity == null) throw new IllegalArgumentException("maturity");
        if (min == null || max == null) throw new IllegalArgumentException("bounds");
        if (cells == null || cells.isEmpty()) throw new IllegalArgumentException("cells");
        this.id = id;
        this.controller = controller;
        this.baseKind = baseKind;
        this.maturity = maturity;
        this.min = min;
        this.max = max;
        this.cells = Collections.unmodifiableMap(new LinkedHashMap<>(cells));
        this.ports = ports == null ? List.of() : List.copyOf(ports);
        this.scaling = scaling == null ? MultiblockScaling.NONE : scaling;
        int interior = 0;
        int shell = 0;
        Set<Integer> shellLayers = new HashSet<>();
        for (Cell cell : this.cells.values())
        {
            if (cell.kind() == CellKind.INTERIOR) interior++;
            if (cell.kind() != CellKind.CONTROLLER) shell++;
        }
        for (Map.Entry<LocalPos, Cell> entry : this.cells.entrySet())
        {
            CellKind kind = entry.getValue().kind();
            if (kind == CellKind.BLOCKS || kind == CellKind.OPTIONAL_BLOCKS)
                shellLayers.add(entry.getKey().y());
        }
        this.interiorCount = interior;
        this.shellCellCount = shell;
        this.shellLayerCount = shellLayers.size();
    }

    public String id()
    {
        return id;
    }

    public String controller()
    {
        return controller;
    }

    public String baseKind()
    {
        return baseKind;
    }

    public Maturity maturity()
    {
        return maturity;
    }

    public LocalPos min()
    {
        return min;
    }

    public LocalPos max()
    {
        return max;
    }

    public Map<LocalPos, Cell> cells()
    {
        return cells;
    }

    @Nullable
    public Cell cellAt(LocalPos local)
    {
        return cells.get(local);
    }

    public List<Port> ports()
    {
        return ports;
    }

    public MultiblockScaling scaling()
    {
        return scaling;
    }

    public int interiorCount()
    {
        return interiorCount;
    }

    /** Number of non-controller cells (shell + air / interior). */
    public int shellCellCount()
    {
        return shellCellCount;
    }

    /**
     * Number of y layers that contain at least one shell block (a
     * {@link CellKind#BLOCKS} or {@link CellKind#OPTIONAL_BLOCKS} cell). Air,
     * interior and controller cells do not make a layer count; this is the
     * input of {@code stage_count.mode:"per_shell_layer"} (V9-b).
     */
    public int shellLayerCount()
    {
        return shellLayerCount;
    }

    public int cellCount()
    {
        return cells.size();
    }

    public int spanX()
    {
        return max.x() - min.x() + 1;
    }

    public int spanY()
    {
        return max.y() - min.y() + 1;
    }

    public int spanZ()
    {
        return max.z() - min.z() + 1;
    }

    /** The port declared on a world face, or null when the face carries no port. */
    @Nullable
    public Port portOnWorldFace(Dir worldFace, Dir controllerFacing)
    {
        if (worldFace == null) return null;
        for (Port port : ports)
            if (port.worldFace(controllerFacing) == worldFace) return port;
        return null;
    }

    @Nullable
    public Port portNamed(String name)
    {
        if (name == null) return null;
        for (Port port : ports)
            if (port.name().equals(name)) return port;
        return null;
    }

    /** Name of the semantic port on a world face, or null when that face has none. */
    @Nullable
    public String portNameOnWorldFace(Dir worldFace, Dir controllerFacing)
    {
        Port port = portOnWorldFace(worldFace, controllerFacing);
        return port == null ? null : port.name();
    }

    /**
     * Rotates a pattern-local position into the world, relative to the
     * controller position. The front ({@code +Z}) always maps to the controller
     * {@code FACING} direction, so {@code port.face().toWorld(facing)} and this
     * rotation agree (see {@link Face#toWorld(Dir)}).
     */
    public static LocalPos rotateLocalToWorld(LocalPos local, Dir facing)
    {
        if (local == null) throw new IllegalArgumentException("local");
        if (facing == null || !facing.horizontal()) facing = Dir.NORTH;
        int x = local.x();
        int y = local.y();
        int z = local.z();
        return switch (facing)
        {
            case NORTH -> new LocalPos(-x, y, -z);
            case EAST -> new LocalPos(z, y, -x);
            case SOUTH -> new LocalPos(x, y, z);
            case WEST -> new LocalPos(-z, y, x);
            default -> local;
        };
    }

    /** All world positions of the structure cells for a controller position and facing. */
    public List<LocalPos> memberWorldPositions(LocalPos controllerPos, Dir facing)
    {
        List<LocalPos> result = new ArrayList<>(cells.size());
        for (LocalPos local : cells.keySet())
            result.add(controllerPos.offset(rotateLocalToWorld(local, facing)));
        return result;
    }
}
