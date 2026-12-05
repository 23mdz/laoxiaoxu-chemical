package com.chemical.block;

import com.chemical.blockentity.ContinuousProcessBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

import javax.annotation.Nullable;

/**
 * P3.5 process device block: a tube reactor, an extractor, a crystalliser or a
 * dryer.
 *
 * <p>Adds two blockstate properties on top of {@link ContinuousProcessBlock}:</p>
 * <ul>
 *   <li>{@code facing} - horizontal orientation, chosen when the block is
 *       placed. The model is rotated with it ({@code y} in the blockstate) so a
 *       PFR tube, a settler or a dryer duct faces the right way;</li>
 *   <li>{@code active} - true while the unit publishes an operating status. The
 *       blockstate selects the second (glowing / animated) model and gates the
 *       work particles, so an idle machine is visually quiet.</li>
 * </ul>
 *
 * <p>Particles are client-only, one to two per {@code animateTick} call and
 * gated on {@code active}, which keeps the rendering cost bounded (no block
 * entity renderer is registered for these blocks).</p>
 */
public class P35ProcessBlock extends ContinuousProcessBlock
{
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");

    public P35ProcessBlock(ContinuousProcessBlockEntity.Kind kind)
    {
        super(kind);
        registerDefaultState(defaultBlockState()
                .setValue(FACING, Direction.NORTH)
                .setValue(ACTIVE, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder)
    {
        super.createBlockStateDefinition(builder);
        builder.add(FACING, ACTIVE);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context)
    {
        return defaultBlockState().setValue(FACING,
                context.getHorizontalDirection().getOpposite());
    }

    /** True when the given state is an actively working P3.5 device. */
    public static boolean isActive(BlockState state)
    {
        return state.getBlock() instanceof P35ProcessBlock && state.getValue(ACTIVE);
    }

    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random)
    {
        if (!state.getValue(ACTIVE)) return;
        if (!(level.getBlockEntity(pos) instanceof ContinuousProcessBlockEntity be)) return;
        Direction facing = state.getValue(FACING);
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.5;
        double z = pos.getZ() + 0.5;
        switch (be.deviceKind())
        {
            case PFR -> pfrParticles(level, random, x, y, z, facing);
            case EXTRACTOR -> extractorParticles(level, random, x, y, z);
            case CRYSTALLIZER -> crystallizerParticles(level, random, x, y, z);
            case DRYER -> dryerParticles(level, random, x, y, z);
            case DISTILLATION -> distillationParticles(level, random, x, y, z, facing);
            default -> { }
        }
    }

    /** A thin plume off the tube outlet, oriented with the tube axis. */
    private static void pfrParticles(Level level, RandomSource random, double x, double y, double z,
                                     Direction facing)
    {
        if (random.nextInt(3) != 0) return;
        double along = (random.nextDouble() - 0.5) * 1.2;
        double side = (random.nextDouble() - 0.5) * 0.5;
        double px = x + facing.getStepX() * 0.52 - facing.getStepZ() * side;
        double pz = z + facing.getStepZ() * 0.52 + facing.getStepX() * side;
        spawn(level, ParticleTypes.SMOKE, px, y + 0.15, pz, 0.0, 0.004, 0.0);
        if (random.nextInt(4) == 0)
            spawn(level, ParticleTypes.CLOUD, x - facing.getStepX() * 0.4,
                    y + 0.1 + random.nextDouble() * 0.2,
                    z - facing.getStepZ() * 0.4, 0.0, 0.01, 0.0);
        if (Math.abs(along) > 0.6) spawn(level, ParticleTypes.ASH, x, y + 0.3, z, 0.0, 0.0, 0.0);
    }

    /** Teal mixing swirl on top of the mixer and droplets at the settler. */
    private static void extractorParticles(Level level, RandomSource random, double x, double y, double z)
    {
        if (random.nextInt(3) == 0)
        {
            double angle = random.nextDouble() * Math.PI * 2.0;
            spawn(level, ParticleTypes.CLOUD,
                    x + Math.cos(angle) * 0.22, y + 0.62, z + Math.sin(angle) * 0.22,
                    Math.cos(angle) * 0.01, 0.01, Math.sin(angle) * 0.01);
        }
        if (random.nextInt(4) == 0)
            spawn(level, ParticleTypes.DRIPPING_WATER, x + (random.nextDouble() - 0.5) * 0.7,
                    y + 0.05, z + (random.nextDouble() - 0.5) * 0.7, 0.0, 0.0, 0.0);
    }

    /** Slow crystal sparkles around the sight glass. */
    private static void crystallizerParticles(Level level, RandomSource random, double x, double y, double z)
    {
        if (random.nextInt(4) == 0)
            spawn(level, ParticleTypes.SNOWFLAKE,
                    x + (random.nextDouble() - 0.5) * 0.8,
                    y + 0.1 + random.nextDouble() * 0.5,
                    z + (random.nextDouble() - 0.5) * 0.8, 0.0, 0.002, 0.0);
        if (random.nextInt(6) == 0)
            spawn(level, ParticleTypes.CLOUD, x, y + 0.72, z, 0.0, 0.004, 0.0);
    }

    /** Warm vapour out of the drying duct. */
    private static void dryerParticles(Level level, RandomSource random, double x, double y, double z)
    {
        if (random.nextInt(3) != 0) return;
        spawn(level, ParticleTypes.CLOUD,
                x + (random.nextDouble() - 0.5) * 0.4,
                y + 0.55 + random.nextDouble() * 0.3,
                z + (random.nextDouble() - 0.5) * 0.4, 0.0, 0.02, 0.0);
        if (random.nextInt(5) == 0)
            spawn(level, ParticleTypes.SMOKE,
                    x + (random.nextDouble() - 0.5) * 0.5, y + 0.6,
                    z + (random.nextDouble() - 0.5) * 0.5, 0.0, 0.015, 0.0);
    }

    /**
     * Distillation column: vapour at the condenser head, reflux droplets running
     * down the column wall and a faint warm shimmer at the reboiler. At most two
     * particles per animateTick are spawned, so a large column hall stays cheap.
     */
    private static void distillationParticles(Level level, RandomSource random, double x, double y, double z,
                                              Direction facing)
    {
        double side = 0.34;
        if (random.nextInt(3) != 0)
        {
            // overhead vapour leaving the total condenser
            spawn(level, ParticleTypes.CLOUD,
                    x + (random.nextDouble() - 0.5) * 0.3,
                    y + 0.95, z + (random.nextDouble() - 0.5) * 0.3,
                    0.0, 0.012, 0.0);
        }
        if (random.nextInt(4) == 0)
        {
            // reflux dripping back from the condenser into the column
            double px = x + facing.getStepX() * side - facing.getStepZ() * side;
            double pz = z + facing.getStepZ() * side + facing.getStepX() * side;
            spawn(level, ParticleTypes.DRIPPING_WATER, px, y + 0.78, pz, 0.0, -0.02, 0.0);
        }
        if (random.nextInt(6) == 0)
        {
            // reboiler warmth at the base
            spawn(level, ParticleTypes.SMOKE,
                    x + (random.nextDouble() - 0.5) * 0.5, y + 0.18,
                    z + (random.nextDouble() - 0.5) * 0.5, 0.0, 0.01, 0.0);
        }
    }

    private static void spawn(Level level, ParticleOptions type, double x, double y, double z,
                              double vx, double vy, double vz)
    {
        level.addParticle(type, x, y, z, vx, vy, vz);
    }
}
