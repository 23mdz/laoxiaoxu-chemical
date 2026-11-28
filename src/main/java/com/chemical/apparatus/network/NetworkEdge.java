package com.chemical.apparatus.network;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * An undirected link between two blocks in a network. {@code pipe} marks a
 * pipe-to-pipe segment; otherwise it is a link between a pipe and a node (or
 * two nodes). {@code dir} always points from {@code a} towards {@code b}.
 */
public record NetworkEdge(BlockPos a, BlockPos b, Direction dir, boolean pipe)
{
    public static NetworkEdge of(BlockPos from, BlockPos to, Direction dir, boolean pipe)
    {
        if (from.compareTo(to) > 0)
            return new NetworkEdge(to, from, dir.getOpposite(), pipe);
        return new NetworkEdge(from, to, dir, pipe);
    }

    public boolean touches(BlockPos pos)
    {
        return a.equals(pos) || b.equals(pos);
    }

    public BlockPos other(BlockPos pos)
    {
        return a.equals(pos) ? b : a;
    }
}
