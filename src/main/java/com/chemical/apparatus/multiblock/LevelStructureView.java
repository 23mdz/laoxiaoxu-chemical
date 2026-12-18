package com.chemical.apparatus.multiblock;

import com.chemical.apparatus.network.NetworkCompat;
import com.chemical.blockentity.MultiblockControllerBlockEntity;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.StructureView;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * {@link StructureView} backed by a server {@link Level}. Every accessor is
 * only called after the matcher verified that the position is loaded, so this
 * adapter never forces a chunk load. The core uses {@link LocalPos}; this is
 * the only place the world position type is converted.
 */
public final class LevelStructureView implements StructureView
{
    private final Level level;

    public LevelStructureView(Level level)
    {
        if (level == null) throw new IllegalArgumentException("level");
        this.level = level;
    }

    private static BlockPos toBlockPos(LocalPos pos)
    {
        return new BlockPos(pos.x(), pos.y(), pos.z());
    }

    @Override
    public boolean isLoaded(LocalPos worldPos)
    {
        return level.isLoaded(toBlockPos(worldPos));
    }

    @Override
    public boolean isAir(LocalPos worldPos)
    {
        return level.getBlockState(toBlockPos(worldPos)).isAir();
    }

    @Override
    public String blockId(LocalPos worldPos)
    {
        BlockState state = level.getBlockState(toBlockPos(worldPos));
        var key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return key == null ? "minecraft:air" : key.toString();
    }

    @Override
    public boolean hasBlockEntity(LocalPos worldPos)
    {
        return level.getBlockEntity(toBlockPos(worldPos)) != null;
    }

    @Override
    public boolean isPortPassable(LocalPos worldPos)
    {
        BlockState state = level.getBlockState(toBlockPos(worldPos));
        return state.isAir() || NetworkCompat.isTubeParticipant(state);
    }

    @Override
    public boolean isControllerEntity(LocalPos worldPos)
    {
        return level.getBlockEntity(toBlockPos(worldPos)) instanceof MultiblockControllerBlockEntity;
    }
}
