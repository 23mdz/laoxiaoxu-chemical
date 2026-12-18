package com.chemical.core.multiblock;

/**
 * Read-only world abstraction used by {@link MultiblockMatcher}.
 *
 * <p>Implementations must not load chunks: {@link #isLoaded(LocalPos)} is
 * checked for every member position before any other method is called. That
 * keeps the pure matcher testable without a server level and makes the
 * "unloaded member" contract explicit.</p>
 */
public interface StructureView
{
    /** True when the chunk containing {@code worldPos} is loaded. */
    boolean isLoaded(LocalPos worldPos);

    boolean isAir(LocalPos worldPos);

    /** Exact block id, e.g. {@code minecraft:iron_block}. */
    String blockId(LocalPos worldPos);

    /** True when the block at the position has a block entity. */
    boolean hasBlockEntity(LocalPos worldPos);

    /** True when a pipe/tube participant may attach to this position (air or a network block). */
    boolean isPortPassable(LocalPos worldPos);

    /** True when the block entity at the position is the multiblock controller. */
    boolean isControllerEntity(LocalPos worldPos);
}
