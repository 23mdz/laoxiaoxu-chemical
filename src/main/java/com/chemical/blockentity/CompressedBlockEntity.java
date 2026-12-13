package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import com.chemical.block.CompressedBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * V7.5 compressed block data: the source substance, the conserved mass and the
 * substance density. The same three keys are stored on the item NBT, so a
 * placed block keeps the payload when it is broken and picked up again.
 */
public class CompressedBlockEntity extends BlockEntity
{
    private String substanceId = "";
    private double massG;
    private double density;

    public CompressedBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.COMPRESSED_BLOCK_ENTITY.get(), pos, state);
    }

    public CompressedBlock.Data data()
    {
        return new CompressedBlock.Data(substanceId, massG, density);
    }

    public void setData(CompressedBlock.Data data)
    {
        CompressedBlock.Data value = data == null ? CompressedBlock.Data.EMPTY : data;
        substanceId = value.substanceId();
        massG = value.massG();
        density = value.density();
        setChanged();
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.putString(CompressedBlock.TAG_SUBSTANCE, substanceId);
        tag.putDouble(CompressedBlock.TAG_MASS, massG);
        tag.putDouble(CompressedBlock.TAG_DENSITY, density);
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        CompressedBlock.Data data = CompressedBlock.Data.fromTag(tag);
        substanceId = data.substanceId();
        massG = data.massG();
        density = data.density();
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        tag.putString(CompressedBlock.TAG_SUBSTANCE, substanceId);
        tag.putDouble(CompressedBlock.TAG_MASS, massG);
        tag.putDouble(CompressedBlock.TAG_DENSITY, density);
        return tag;
    }

    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
