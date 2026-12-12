package com.chemical.entity;

import com.chemical.ChemicalRegistries;
import com.chemical.block.HazardPuddleRules;
import com.chemical.block.PuddleBlock;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ThrowableItemProjectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * P3.4 thrown reagent bottle. A full bottle is thrown with a plain right-click,
 * flies like a splash potion and shatters on the first block/entity it hits,
 * leaving the puddle picked by {@link HazardPuddleRules} (acid / flammable /
 * toxic, level 1..5). The empty bottle is still placed as a normal vessel.
 *
 * <p>The payload stack (with its {@code container} NBT) rides on the entity, so
 * the shatter decision is made on the server from the exact contents that were
 * thrown, not from the player's inventory slot.</p>
 */
public class ThrowableVessel extends ThrowableItemProjectile
{
    public ThrowableVessel(EntityType<? extends ThrowableVessel> type, Level level)
    {
        super(type, level);
    }

    public ThrowableVessel(Level level, LivingEntity shooter)
    {
        super(ChemicalRegistries.THROWABLE_VESSEL.get(), shooter, level);
    }

    public ThrowableVessel(Level level, double x, double y, double z)
    {
        super(ChemicalRegistries.THROWABLE_VESSEL.get(), x, y, z, level);
    }

    @Override
    protected Item getDefaultItem()
    {
        Item bottle = ChemicalRegistries.apparatusItem("reagent_bottle");
        return bottle != null ? bottle : Items.GLASS_BOTTLE;
    }

    @Override
    protected void onHit(HitResult result)
    {
        super.onHit(result);
        if (level().isClientSide) return;

        HazardPuddleRules.PuddleSpec spec = puddleSpec();
        BlockPos puddlePos = placementPos(result);
        if (puddlePos != null && spec.isPresent())
            level().setBlockAndUpdate(puddlePos, PuddleBlock.state(spec));

        if (level() instanceof ServerLevel server)
            server.sendParticles(ParticleTypes.SPLASH, getX(), getY(), getZ(),
                    14, 0.25, 0.2, 0.25, 0.05);
        level().playSound(null, getX(), getY(), getZ(),
                SoundEvents.GLASS_BREAK, SoundSource.NEUTRAL, 1.0f, 0.9f + random.nextFloat() * 0.2f);
        discard();
    }

    /** Which puddle the thrown container would leave; none when empty or inert. */
    private HazardPuddleRules.PuddleSpec puddleSpec()
    {
        ItemStack stack = getItem();
        if (stack.isEmpty()) return HazardPuddleRules.PuddleSpec.none();
        IChemicalContainer container = stack.getCapability(ChemicalContainerCapability.CAPABILITY)
                .orElse(null);
        if (container == null || container.isEmpty()) return HazardPuddleRules.PuddleSpec.none();
        return HazardPuddleRules.select(container.getContents());
    }

    /**
     * First replaceable position at the impact: on top of the hit face for a
     * block, in the impact block for an entity. Returns null when the spill
     * would be buried inside a solid block.
     */
    private BlockPos placementPos(HitResult result)
    {
        if (result instanceof BlockHitResult blockHit)
        {
            BlockPos face = blockHit.getBlockPos().relative(blockHit.getDirection());
            if (level().getBlockState(face).canBeReplaced()) return face;
            BlockPos above = blockHit.getBlockPos().above();
            if (level().getBlockState(above).canBeReplaced()) return above;
            return null;
        }
        BlockPos impact = BlockPos.containing(getX(), getY(), getZ());
        if (level().getBlockState(impact).canBeReplaced()) return impact;
        BlockPos above = impact.above();
        if (level().getBlockState(above).canBeReplaced()) return above;
        return null;
    }
}
