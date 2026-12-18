package com.chemical.core.multiblock;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Read-only structure check. The matcher never modifies the world; it reads a
 * {@link StructureView}, collects diagnostics (capped at
 * {@link MultiblockMatch#MAX_DIAGNOSTICS}) and returns a {@link MultiblockMatch}.
 *
 * <p>Chunk safety: every member cell and every port-facing neighbour is checked
 * with {@link StructureView#isLoaded(LocalPos)} first. If any is unloaded the
 * match stops immediately with {@code MEMBERS_UNLOADED} and no block state is
 * read, so a check can never force-load a chunk.</p>
 *
 * <p>Port opening: the pattern cell next to a declared port may be a tube
 * participant (pipe/pump/vessel) even when that cell is declared as air. The
 * port check itself rejects any other blocking block with {@code PORT_BLOCKED}.</p>
 *
 * <p>Code map: {@code MISSING_BLOCK} (air where a block is required),
 * {@code WRONG_BLOCK} (other block), {@code UNEXPECTED_BLOCK} (block in an air
 * cell), {@code PORT_BLOCKED}, {@code SHELL_HAS_BLOCK_ENTITY},
 * {@code MEMBERS_UNLOADED}, {@code INVALID_FACING}.</p>
 */
public final class MultiblockMatcher
{
    private MultiblockMatcher()
    {
    }

    public static MultiblockMatch match(MultiblockPattern pattern, LocalPos controllerPos,
                                        Dir facing, StructureView view)
    {
        if (pattern == null) throw new IllegalArgumentException("pattern");
        if (controllerPos == null) throw new IllegalArgumentException("controllerPos");
        if (view == null) throw new IllegalArgumentException("view");
        LocalPos origin = controllerPos;
        int interior = pattern.interiorCount();
        if (facing == null || !facing.horizontal())
        {
            MultiblockDiagnostic invalid = new MultiblockDiagnostic(MultiblockDiagnostic.Severity.ERROR,
                    "INVALID_FACING", "controller facing must be horizontal: " + facing, null, origin);
            return new MultiblockMatch(false, false, 0, 1, interior, List.of(invalid));
        }

        // 1. loaded check for every member and every port-facing neighbour.
        for (Map.Entry<LocalPos, MultiblockPattern.Cell> entry : pattern.cells().entrySet())
        {
            LocalPos local = entry.getKey();
            LocalPos world = worldOf(local, origin, facing);
            if (!view.isLoaded(world))
                return MultiblockMatch.unloaded(interior, unloaded(local, world));
        }
        for (MultiblockPattern.Port port : pattern.ports())
        {
            LocalPos world = origin.relative(port.worldFace(facing));
            if (!view.isLoaded(world))
                return MultiblockMatch.unloaded(interior, unloaded(null, world));
        }
        // A declared port is an opening: its adjacent pattern cell may also be a
        // pipe/pump/vessel (air cells keep their rule everywhere else). This is
        // what lets the sample reactor's "right" product port attach a pipe even
        // though the cell next to the controller is declared as air.
        Set<LocalPos> portAdjacent = new HashSet<>();
        for (MultiblockPattern.Port port : pattern.ports())
            portAdjacent.add(origin.relative(port.worldFace(facing)));

        // 2. read every cell and collect errors.
        List<MultiblockDiagnostic> diagnostics = new ArrayList<>();
        int checked = 0;
        int mismatches = 0;
        for (Map.Entry<LocalPos, MultiblockPattern.Cell> entry : pattern.cells().entrySet())
        {
            LocalPos local = entry.getKey();
            MultiblockPattern.Cell cell = entry.getValue();
            LocalPos world = worldOf(local, origin, facing);
            checked++;
            if (cell.kind() == MultiblockPattern.CellKind.CONTROLLER)
            {
                String actual = view.blockId(world);
                boolean ok = pattern.controller().equals(actual) && view.isControllerEntity(world);
                if (!ok)
                {
                    String code = view.isAir(world) ? "MISSING_BLOCK" : "WRONG_BLOCK";
                    add(diagnostics, error(code,
                            "expected controller " + pattern.controller() + " with a multiblock block entity, found "
                                    + actual + (view.isAir(world) ? "" : " (not the multiblock controller)"),
                            local, world));
                    mismatches++;
                }
                continue;
            }
            String actual = view.blockId(world);
            boolean air = view.isAir(world);
            switch (cell.kind())
            {
                case AIR, INTERIOR -> {
                    boolean portOpening = portAdjacent.contains(world) && view.isPortPassable(world);
                    if (!air && !portOpening)
                    {
                        add(diagnostics, error("UNEXPECTED_BLOCK",
                                "expected air" + (cell.kind() == MultiblockPattern.CellKind.INTERIOR ? " (interior)" : "")
                                        + " but found " + actual, local, world));
                        mismatches++;
                    }
                }
                case OPTIONAL_BLOCKS -> {
                    if (!air)
                    {
                        if (cell.accepts(actual))
                        {
                            if (view.hasBlockEntity(world))
                            {
                                add(diagnostics, error("SHELL_HAS_BLOCK_ENTITY",
                                        "shell block " + actual + " has a block entity; only plain blocks are allowed",
                                        local, world));
                                mismatches++;
                            }
                        }
                        else
                        {
                            add(diagnostics, error("WRONG_BLOCK",
                                    "expected one of " + cell.blocks() + " (or air), found " + actual,
                                    local, world));
                            mismatches++;
                        }
                    }
                }
                case BLOCKS -> {
                    if (air)
                    {
                        add(diagnostics, error("MISSING_BLOCK",
                                "expected one of " + cell.blocks() + ", found air", local, world));
                        mismatches++;
                    }
                    else if (!cell.accepts(actual))
                    {
                        add(diagnostics, error("WRONG_BLOCK",
                                "expected one of " + cell.blocks() + ", found " + actual, local, world));
                        mismatches++;
                    }
                    else if (view.hasBlockEntity(world))
                    {
                        add(diagnostics, error("SHELL_HAS_BLOCK_ENTITY",
                                "shell block " + actual + " has a block entity; only plain blocks are allowed",
                                local, world));
                        mismatches++;
                    }
                }
                default -> { }
            }
        }

        // 3. port faces must be open or attach to a tube participant.
        for (MultiblockPattern.Port port : pattern.ports())
        {
            Dir face = port.worldFace(facing);
            LocalPos world = origin.relative(face);
            if (!view.isPortPassable(world))
            {
                add(diagnostics, error("PORT_BLOCKED",
                        "port '" + port.name() + "' on " + face.name().toLowerCase(Locale.ROOT)
                                + " is blocked by " + view.blockId(world)
                                + "; attach a pipe/pump/vessel or keep the face clear",
                        null, world));
                mismatches++;
            }
        }

        return new MultiblockMatch(mismatches == 0, false, checked, mismatches, interior, diagnostics);
    }

    private static LocalPos worldOf(LocalPos local, LocalPos origin, Dir facing)
    {
        return origin.offset(MultiblockPattern.rotateLocalToWorld(local, facing));
    }

    private static MultiblockDiagnostic unloaded(@Nullable LocalPos local, LocalPos world)
    {
        return error("MEMBERS_UNLOADED",
                "member chunk is not loaded at " + world.toShortString()
                        + "; move closer or load the chunk before validating",
                local, world);
    }

    private static MultiblockDiagnostic error(String code, String message,
                                              @Nullable LocalPos local, @Nullable LocalPos world)
    {
        return new MultiblockDiagnostic(MultiblockDiagnostic.Severity.ERROR, code, message, local, world);
    }

    private static void add(List<MultiblockDiagnostic> diagnostics, MultiblockDiagnostic diagnostic)
    {
        if (diagnostics.size() < MultiblockMatch.MAX_DIAGNOSTICS) diagnostics.add(diagnostic);
    }
}
