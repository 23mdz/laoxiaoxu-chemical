package com.chemical.core.multiblock;

import java.util.List;

/**
 * Result of a read-only structure check. The matcher never mutates the world
 * and diagnostic lists are truncated to {@link #MAX_DIAGNOSTICS}.
 *
 * @param matched      true when every cell and port passed
 * @param unloaded     true when a member chunk is not loaded (check stopped early)
 * @param checkedCells number of cells read (0 when unloaded)
 * @param mismatches   total number of failing cells/ports before truncation
 * @param interiorCount number of {@code interior} cells in the pattern
 * @param diagnostics  first diagnostics, capped at {@value #MAX_DIAGNOSTICS}
 */
public record MultiblockMatch(boolean matched, boolean unloaded, int checkedCells,
                              int mismatches, int interiorCount,
                              List<MultiblockDiagnostic> diagnostics)
{
    public static final int MAX_DIAGNOSTICS = 32;

    public MultiblockMatch
    {
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }

    public static MultiblockMatch unloaded(int interiorCount, MultiblockDiagnostic diagnostic)
    {
        return new MultiblockMatch(false, true, 0, 1, interiorCount, List.of(diagnostic));
    }

    public boolean hasErrors()
    {
        return unloaded || diagnostics.stream().anyMatch(MultiblockDiagnostic::isError);
    }

    /** First diagnostic code, or {@code "OK"} when the match passed. */
    public String primaryCode()
    {
        if (matched) return "OK";
        if (unloaded) return "MEMBERS_UNLOADED";
        return diagnostics.isEmpty() ? "STRUCTURE_BROKEN" : diagnostics.get(0).code();
    }
}
