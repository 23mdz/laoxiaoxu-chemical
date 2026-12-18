package com.chemical.core.multiblock;

/**
 * Immutable integer position used by the Minecraft-free multiblock core.
 *
 * <p>It stands for both a pattern-local coordinate and a resolved world
 * position; the world adapter converts to/from the game's block-position type
 * at the boundary.</p>
 */
public record LocalPos(int x, int y, int z)
{
    public static final LocalPos ZERO = new LocalPos(0, 0, 0);

    public LocalPos offset(int dx, int dy, int dz)
    {
        return new LocalPos(x + dx, y + dy, z + dz);
    }

    public LocalPos offset(LocalPos other)
    {
        return new LocalPos(x + other.x, y + other.y, z + other.z);
    }

    public LocalPos relative(Dir dir)
    {
        return new LocalPos(x + dir.stepX(), y + dir.stepY(), z + dir.stepZ());
    }

    /** Compact display form matching {@code BlockPos#toShortString()}: {@code x, y, z}. */
    public String toShortString()
    {
        return x + ", " + y + ", " + z;
    }
}
