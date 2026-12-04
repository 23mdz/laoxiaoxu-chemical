package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.apparatus.network.NodeKind;
import com.chemical.apparatus.PortType;
import com.chemical.apparatus.SealState;
import com.chemical.block.PipeBlock;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pipe buffer (stage 2). Pipes are nodes with a small fluid buffer; the network
 * scheduler's flow pass equalises neighbouring buffers (liquid mL / gas g), so
 * fluid visibly travels through the player's pipe layout and the geometry of
 * the build matters.
 */
public class PipeBlockEntity extends BlockEntity implements NetworkNode
{
    /** Buffer volume in millilitres per pipe block. */
    public static final int BUFFER_ML = 250;

    private final SimpleChemicalContainer buffer = new SimpleChemicalContainer(BUFFER_ML);

    public PipeBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.PIPE_BLOCK_ENTITY.get(), pos, state);
    }

    public IChemicalContainer getBuffer()
    {
        return buffer;
    }

    /** Buffer NBT for the dropped pipe item. */
    public CompoundTag saveBuffer()
    {
        return buffer.serializeNBT();
    }

    /** Restores a buffer that was carried by the dropped pipe item. */
    public void loadFromItem(CompoundTag tag)
    {
        if (tag != null) buffer.deserializeNBT(tag);
    }

    @Override
    public IChemicalContainer flowContainer()
    {
        return buffer;
    }

    @Override
    public BlockPos getNodePos()
    {
        return worldPosition;
    }

    @Override
    public Level getNodeLevel()
    {
        return level;
    }

    @Override
    public String getNodeKind()
    {
        return NodeKind.PIPE.label();
    }

    @Override
    public NodeKind kind()
    {
        return NodeKind.PIPE;
    }

    @Override
    public List<NetworkPort> getPorts()
    {
        List<NetworkPort> ports = new ArrayList<>(6);
        if (level == null) return ports;
        BlockState state = getBlockState();
        for (Direction dir : Direction.values())
        {
            boolean connects = state.getValue(PipeBlock.propertyFor(dir));
            ports.add(NetworkPort.of(dir, PortType.TUBE, SealState.OPEN, connects));
        }
        return ports;
    }

    @Override
    public Map<String, String> getNodeState()
    {
        Map<String, String> state = new LinkedHashMap<>();
        state.put("buffer", buffer.getContents().isEmpty() ? "empty" : buffer.getContents().toString());
        return state;
    }

    @Override
    public boolean isNetworkActive()
    {
        return !buffer.isEmpty();
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        if (level != null && !level.isClientSide)
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, worldPosition);
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        if (tag.contains("buffer")) buffer.deserializeNBT(tag.getCompound("buffer"));
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.put("buffer", buffer.serializeNBT());
    }
}
