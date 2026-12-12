package com.chemical.item;

import com.chemical.chemistry.ExplosionSafety;
import com.chemical.chemistry.SafetyRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * P5.2 dynamite: a right-click fuse that detonates through
 * {@link ExplosionSafety}, so the product line reuses the same TNT-equivalent
 * blast, drop protection and scorch residue as an over-pressure accident.
 *
 * <p>The simplified fuse is a primed-TNT carrier entity with a 40-tick
 * ({@code 2 s}) fuse instead of a thrown projectile body. The requested blast
 * radius is {@value #BLAST_RADIUS_BLOCKS} blocks; the effective radius is
 * {@link SafetyRegistry#explosionRadiusCap()} capped, exactly like every other
 * blast in the mod (the default cap is 3 blocks and a server/pack can raise it
 * up to 8).</p>
 *
 * <p>Crafted from saltpeter (the {@code potassium_nitrate} substance),
 * paper and string: {@code data/chemical/recipes/dynamite.json}; exposed to
 * packs through the {@code forge:explosives} item tag.</p>
 */
public class DynamiteItem extends Item
{
    /** Fuse length in ticks (40 ticks = 2 seconds). */
    public static final int FUSE_TICKS = 40;
    /** Requested blast radius in blocks, before the safety cap. */
    public static final double BLAST_RADIUS_BLOCKS = 4.0;
    /**
     * TNT equivalent that asks {@link ExplosionSafety} for exactly
     * {@value #BLAST_RADIUS_BLOCKS} blocks: {@code 1 + 2*sqrt(2.25) = 4}.
     */
    public static final double TNT_EQUIVALENT_KG = equivalentKgFor(BLAST_RADIUS_BLOCKS);

    public DynamiteItem(Properties properties)
    {
        super(properties);
    }

    /**
     * Inverts {@link ExplosionSafety#radiusFor(double)}:
     * {@code radius = 1 + 2*sqrt(kg)}.
     */
    public static double equivalentKgFor(double radiusBlocks)
    {
        if (!Double.isFinite(radiusBlocks) || radiusBlocks <= ExplosionSafety.BASE_RADIUS_BLOCKS)
            return 0.0;
        double perSqrt = (radiusBlocks - ExplosionSafety.BASE_RADIUS_BLOCKS)
                / ExplosionSafety.RADIUS_PER_SQRT_KG;
        return perSqrt * perSqrt;
    }

    @Override
    public InteractionResult useOn(UseOnContext context)
    {
        Level level = context.getLevel();
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(level instanceof ServerLevel serverLevel)) return InteractionResult.PASS;
        // A disabled blast would only eat the stick, so keep it in hand and let
        // the click fall through to the block.
        if (!SafetyRegistry.explosionEnabled()) return InteractionResult.PASS;
        BlockPos pos = context.getClickedPos().relative(context.getClickedFace());
        PrimedDynamite primed = new PrimedDynamite(serverLevel,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                context.getPlayer());
        primed.setFuse(FUSE_TICKS);
        serverLevel.addFreshEntity(primed);
        context.getItemInHand().shrink(1);
        return InteractionResult.CONSUME;
    }

    /**
     * A vanilla primed TNT carrier whose explosion is rerouted through
     * {@link ExplosionSafety}, so no second path around the radius cap, the
     * drop policy or the scorch residue exists. The entity is transient (40
     * ticks), so it does not need a registry entry of its own.
     */
    private static final class PrimedDynamite extends PrimedTnt
    {
        PrimedDynamite(Level level, double x, double y, double z, @Nullable LivingEntity owner)
        {
            super(level, x, y, z, owner);
        }

        @Override
        protected void explode()
        {
            if (this.level() instanceof ServerLevel serverLevel)
            {
                ExplosionSafety.explode(serverLevel,
                        BlockPos.containing(this.getX(), this.getY(), this.getZ()),
                        TNT_EQUIVALENT_KG);
            }
            this.discard();
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip,
                                TooltipFlag flag)
    {
        super.appendHoverText(stack, level, tooltip, flag);
        tooltip.add(Component.translatable("chemical.dynamite.hint",
                        String.format(java.util.Locale.ROOT, "%.0f", BLAST_RADIUS_BLOCKS))
                .withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
    }
}
