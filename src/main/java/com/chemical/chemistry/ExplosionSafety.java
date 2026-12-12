package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Accident explosions, scaled by TNT equivalent mass and bounded by the
 * configurable radius cap. The cap (default 3, hard window 1..8 blocks) is the
 * save-safety guarantee: an accident can damage the machine that failed, never
 * the whole base.
 *
 * <p>{@code preserve_explosion_drops} is the drops half of that guardrail. A
 * preserving blast runs with a {@code DropPreservingCalculator}: the vanilla
 * explosion still decides which blocks it destroys (same ray walk and entity
 * damage as an unprotected blast), but instead of letting the game drop and
 * remove those blocks, the calculator records each block with
 * {@link Block#getDrops(BlockState, ServerLevel, BlockPos, BlockEntity)} (the
 * block entity is still there, so container NBT comes along), suppresses the
 * vanilla drop, and the detonation removes the recorded blocks with
 * {@link Level#removeBlock(BlockPos, boolean)} (no drops) and finally pops the
 * saved stacks once at a safe position. With the option off the blast is the
 * plain vanilla call. Invariant: every block is dropped at most once and the
 * saved stacks are the same instances that were captured, so no duplication and
 * no loss.
 */
public final class ExplosionSafety
{
    /** Blast radius at a 1 kg TNT equivalent before the cap is applied. */
    public static final double BASE_RADIUS_BLOCKS = 1.0;
    /** Extra radius per sqrt(kg); 4 kg TNT would ask for 5 blocks without the cap. */
    public static final double RADIUS_PER_SQRT_KG = 2.0;
    /** How many blocks above the blast centre the drop release looks for air. */
    private static final int DROP_SCAN_HEIGHT = 4;

    private ExplosionSafety()
    {
    }

    /**
     * Radius for a given TNT equivalent mass: {@code min(cap, 1 + 2*sqrt(kg))}.
     * Zero for a non-positive or non-finite mass.
     */
    public static double radiusFor(double equivalentKg)
    {
        if (!Double.isFinite(equivalentKg) || equivalentKg <= 0.0) return 0.0;
        double requested = BASE_RADIUS_BLOCKS + RADIUS_PER_SQRT_KG * Math.sqrt(equivalentKg);
        return Math.min(SafetyRegistry.explosionRadiusCap(), requested);
    }

    /**
     * True when the 3x3x3 block neighbourhood around {@code pos} contains an
     * open ignition source: fire or soul fire ({@link BlockTags#FIRE}), lava
     * (the lava block or a {@link FluidTags#LAVA} fluid state), a
     * campfire/soul campfire, or a torch/wall torch. The fire tag keeps modded
     * fire included; the explicit blocks pin the vanilla furniture the tags do
     * not cover.
     *
     * <p>Read-only and side-effect free, so the ignition chain can test a
     * vessel's surroundings before deciding to detonate, and the self-test can
     * place real blocks in a {@link ServerLevel} and assert the predicate.</p>
     */
    public static boolean hasIgnitionSource(BlockGetter level, BlockPos pos)
    {
        if (level == null || pos == null) return false;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dx = -1; dx <= 1; dx++)
            for (int dy = -1; dy <= 1; dy++)
                for (int dz = -1; dz <= 1; dz++)
                {
                    cursor.setWithOffset(pos, dx, dy, dz);
                    if (isIgnitionBlock(level.getBlockState(cursor))) return true;
                }
        return false;
    }

    private static boolean isIgnitionBlock(BlockState state)
    {
        // 1.20.1 has a block tag for fire but not for lava (lava is a fluid and
        // the tag lives in FluidTags), so lava is checked both as a block and
        // through its fluid state.
        return state.is(BlockTags.FIRE)
                || state.is(Blocks.LAVA) || state.getFluidState().is(FluidTags.LAVA)
                || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(Blocks.TORCH) || state.is(Blocks.WALL_TORCH);
    }

    /**
     * Detonates at the centre of {@code pos} when explosions are enabled, using
     * the configured {@link SafetyRegistry#preserveExplosionDrops()} policy.
     *
     * @return true when an explosion was spawned
     */
    public static boolean explode(ServerLevel level, BlockPos pos, double equivalentKg)
    {
        return explode(level, pos, equivalentKg, SafetyRegistry.preserveExplosionDrops());
    }

    /**
     * Detonates with an explicit drops policy instead of the configured one.
     * Callers that already resolved the policy (or the headless self-test that
     * has to cover both branches) can pin it here.
     *
     * @return true when an explosion was spawned
     */
    public static boolean explode(ServerLevel level, BlockPos pos, double equivalentKg,
                                  boolean preserveDrops)
    {
        if (level == null || pos == null) return false;
        if (!SafetyRegistry.explosionEnabled()) return false;
        double radius = radiusFor(equivalentKg);
        if (radius <= 0.0) return false;
        ChemicalMod.LOGGER.info("Explosion at {} ({} kg TNT equivalent, radius {}, preserve drops {})",
                pos, equivalentKg, radius, preserveDrops);
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.5;
        double z = pos.getZ() + 0.5;
        if (!preserveDrops)
        {
            level.explode(null, x, y, z, (float) radius, Level.ExplosionInteraction.TNT);
            return true;
        }
        DropPreservingCalculator calculator = new DropPreservingCalculator(level, pos);
        // The blast only *decides* what it destroys here: the calculator returns
        // false for every recorded block, so the game neither drops nor removes
        // it and the ray walk / entity damage stay identical to vanilla.
        level.explode(null, null, calculator, x, y, z, (float) radius, false,
                Level.ExplosionInteraction.TNT);
        calculator.release();
        return true;
    }

    /**
     * First air block at or above {@code around}, so saved drops never spawn
     * inside the machine that just exploded. Pure with respect to the level, so
     * the fallback scan is unit-testable.
     */
    static BlockPos safeDropPosition(BlockPos around, Predicate<BlockPos> isAir)
    {
        BlockPos candidate = around;
        for (int i = 0; i < DROP_SCAN_HEIGHT; i++)
        {
            if (isAir.test(candidate)) return candidate;
            candidate = candidate.above();
        }
        return around.above();
    }

    private static BlockPos safeDropPosition(ServerLevel level, BlockPos around)
    {
        return safeDropPosition(around, pos -> level.getBlockState(pos).isAir());
    }

    /**
     * Records the blocks the vanilla blast decides to destroy and takes over
     * their removal, so their drops can be released at a safe position instead
     * of being spawned inside the blast. The recorded positions are exactly the
     * vanilla destroy set: {@link #shouldBlockExplode} is the same predicate the
     * game consults after resolving the block's blast resistance.
     */
    private static final class DropPreservingCalculator extends ExplosionDamageCalculator
    {
        private final ServerLevel level;
        private final BlockPos centre;
        private final Map<BlockPos, List<ItemStack>> saved = new LinkedHashMap<>();

        private DropPreservingCalculator(ServerLevel level, BlockPos centre)
        {
            this.level = level;
            this.centre = centre;
        }

        @Override
        public boolean shouldBlockExplode(Explosion explosion, BlockGetter world, BlockPos pos,
                                          BlockState state, float power)
        {
            if (state.isAir()) return true; // nothing to save, keep vanilla's air bookkeeping
            if (this.saved.containsKey(pos)) return false; // already captured by an earlier ray
            BlockEntity blockEntity = state.hasBlockEntity() ? world.getBlockEntity(pos) : null;
            this.saved.put(pos, List.copyOf(Block.getDrops(state, this.level, pos, blockEntity)));
            return false; // the release below removes it once, without a second drop
        }

        /** Removes the saved blocks without drops, then pops every saved stack once. */
        private void release()
        {
            List<ItemStack> released = new ArrayList<>();
            for (Map.Entry<BlockPos, List<ItemStack>> entry : this.saved.entrySet())
            {
                if (!this.level.removeBlock(entry.getKey(), false)) continue;
                released.addAll(entry.getValue());
            }
            BlockPos dropPos = safeDropPosition(this.level, this.centre);
            for (ItemStack stack : released)
            {
                if (!stack.isEmpty()) Block.popResource(this.level, dropPos, stack);
            }
            this.saved.clear();
        }
    }
}
