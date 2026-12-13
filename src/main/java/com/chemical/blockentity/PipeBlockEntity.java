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
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;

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

    // ------------------------------------------------------------------ P2.10
    // Visible flow: while the buffer holds something, the pipe puffs a particle
    // every few ticks. The rule is server side only and stateless - it reads
    // the buffer and the game time, so nothing is written on the client.

    /** One particle burst every fifth game tick. */
    public static final int FLOW_INTERVAL_TICKS = 5;
    /** Colour used when the dominant buffer substance cannot be resolved. */
    public static final int FLOW_FALLBACK_COLOR = 0x66CCFF;
    /** Distance from the pipe centre towards a connected arm, in blocks. */
    private static final double FLOW_OFFSET = 0.2;
    /** Upper bound of the 1..2 particles per burst. */
    private static final int FLOW_MAX_PARTICLES = 2;

    /**
     * Pure emission rule: an empty buffer never emits, a non-empty buffer
     * emits one burst on every {@value #FLOW_INTERVAL_TICKS}th game tick.
     * Kept free of level state so a plain JUnit test can pin the cadence.
     */
    public static boolean shouldEmit(boolean empty, long gameTime)
    {
        return !empty && gameTime % FLOW_INTERVAL_TICKS == 0;
    }

    /**
     * Server ticker installed by {@code PipeBlock#getTicker}. Emits one or two
     * particles inside the pipe - at the centre for an isolated pipe, otherwise
     * {@value #FLOW_OFFSET} blocks into a random connected arm. Liquids show
     * vanilla water droplets, everything else a dust puff tinted with the
     * dominant substance colour.
     */
    public static void serverTick(Level level, BlockPos pos, BlockState state, PipeBlockEntity pipe)
    {
        if (level == null || pipe == null || level.isClientSide) return;
        if (!shouldEmit(pipe.buffer.isEmpty(), level.getGameTime())) return;

        RandomSource random = level.random;
        ParticleOptions particle = flowParticle(pipe.buffer);
        int particles = 1 + random.nextInt(FLOW_MAX_PARTICLES);
        for (int i = 0; i < particles; i++)
        {
            Direction arm = connectedArm(state, random);
            double x = pos.getX() + 0.5 + (arm == null ? 0.0 : arm.getStepX() * FLOW_OFFSET);
            double y = pos.getY() + 0.5 + (arm == null ? 0.0 : arm.getStepY() * FLOW_OFFSET);
            double z = pos.getZ() + 0.5 + (arm == null ? 0.0 : arm.getStepZ() * FLOW_OFFSET);
            com.chemical.chemistry.Effects.particle(level, particle, x, y, z, 0.02, 0.02, 0.02);
        }
    }

    /** A connected arm picked uniformly, or null when the pipe is isolated. */
    private static Direction connectedArm(BlockState state, RandomSource random)
    {
        Direction picked = null;
        int connected = 0;
        for (Direction dir : Direction.values())
        {
            if (!state.getValue(PipeBlock.propertyFor(dir))) continue;
            connected++;
            if (random.nextInt(connected) == 0) picked = dir;
        }
        return picked;
    }

    /** Dominant buffer component by volume, or "" when the buffer is empty. */
    private static String dominantSubstance(IChemicalContainer container)
    {
        String dominant = "";
        double best = 0.0;
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
        {
            double volume = container.getVolume(entry.getKey());
            if (volume > best)
            {
                best = volume;
                dominant = entry.getKey();
            }
        }
        return dominant;
    }

    /**
     * Particle for the current contents: water droplets for a liquid, coloured
     * dust otherwise. An unknown or broken substance falls back to
     * {@link #FLOW_FALLBACK_COLOR} instead of breaking the tick.
     */
    private static ParticleOptions flowParticle(IChemicalContainer container)
    {
        String dominant = dominantSubstance(container);
        com.chemical.api.Substance substance = null;
        if (!dominant.isEmpty())
        {
            try
            {
                substance = com.chemical.chemistry.SubstanceManager.get(dominant).orElse(null);
            }
            catch (RuntimeException ignored)
            {
                // a broken substance registry must not stop the flow tick
            }
        }
        if (substance != null && substance.state() == com.chemical.api.SubstanceState.LIQUID)
            return ParticleTypes.DRIPPING_WATER;
        // V11.1: share the colour estimator with the pipe renderer, so an
        // estimated salt/gas puffs in its tint instead of black (colour 0).
        int rgb = FLOW_FALLBACK_COLOR;
        if (substance != null)
        {
            com.chemical.chemistry.FluidColorEstimator.ColorEstimate estimate =
                    com.chemical.chemistry.FluidColorEstimator.estimate(substance);
            if (estimate.visible()) rgb = estimate.rgb();
        }
        return new DustParticleOptions(new Vector3f(
                ((rgb >> 16) & 0xFF) / 255.0F,
                ((rgb >> 8) & 0xFF) / 255.0F,
                (rgb & 0xFF) / 255.0F), 0.9F);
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
