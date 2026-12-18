package com.chemical.core.multiblock;

/**
 * Minecraft-free six-way direction used by the multiblock core. The world
 * adapter maps the game's {@code Direction} enum to this enum at the
 * boundary; the rotation math stays in pure Java.
 */
public enum Dir
{
    NORTH(0, 0, -1),
    EAST(1, 0, 0),
    SOUTH(0, 0, 1),
    WEST(-1, 0, 0),
    UP(0, 1, 0),
    DOWN(0, -1, 0);

    private final int stepX;
    private final int stepY;
    private final int stepZ;

    Dir(int stepX, int stepY, int stepZ)
    {
        this.stepX = stepX;
        this.stepY = stepY;
        this.stepZ = stepZ;
    }

    public int stepX()
    {
        return stepX;
    }

    public int stepY()
    {
        return stepY;
    }

    public int stepZ()
    {
        return stepZ;
    }

    public boolean horizontal()
    {
        return this == NORTH || this == EAST || this == SOUTH || this == WEST;
    }

    public Dir opposite()
    {
        return switch (this)
        {
            case NORTH -> SOUTH;
            case EAST -> WEST;
            case SOUTH -> NORTH;
            case WEST -> EAST;
            case UP -> DOWN;
            case DOWN -> UP;
        };
    }

    /** Clockwise turn around Y for horizontal directions; vertical directions return themselves. */
    public Dir clockWise()
    {
        return switch (this)
        {
            case NORTH -> EAST;
            case EAST -> SOUTH;
            case SOUTH -> WEST;
            case WEST -> NORTH;
            default -> this;
        };
    }

    /** Counter-clockwise turn around Y for horizontal directions; vertical directions return themselves. */
    public Dir counterClockWise()
    {
        return switch (this)
        {
            case NORTH -> WEST;
            case WEST -> SOUTH;
            case SOUTH -> EAST;
            case EAST -> NORTH;
            default -> this;
        };
    }
}
