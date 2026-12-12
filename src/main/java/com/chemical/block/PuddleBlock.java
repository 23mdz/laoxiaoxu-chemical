package com.chemical.block;

import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.util.StringRepresentable;
import net.minecraftforge.common.util.LazyOptional;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * P3.5 spilled chemical puddle. Three flavours share one blockstate:
 * {@code type=acid|flammable|toxic} and {@code level=1..5}.
 *
 * <ul>
 *   <li>ACID: contact damage, tiered armour damage, level 3+ eats blocks,
 *       level 5 also eats metal; a base container neutralizes it.</li>
 *   <li>FLAMMABLE: waits for a fire/lava/burning entity, then ignites and
 *       disappears (level 4+ explodes).</li>
 *   <li>TOXIC: poisons nearby entities for a level-scaled duration and slowly
 *       evaporates.</li>
 * </ul>
 *
 * <p>No block entity on purpose: the blockstate is the complete state, so a
 * puddle survives save/load and chunks unload without any NBT. The pure rules
 * live in {@link HazardPuddleRules} and are unit-tested without Minecraft.</p>
 */
public class PuddleBlock extends Block
{
    /** Blockstate flavour. Kept separate from the pure rules enum so this class
     *  can implement {@link StringRepresentable} without dragging Minecraft
     *  classes into {@link HazardPuddleRules} (plain-JUnit contract). */
    public enum Type implements StringRepresentable
    {
        ACID,
        FLAMMABLE,
        TOXIC;

        private final String name = name().toLowerCase(Locale.ROOT);

        @Override
        public String getSerializedName()
        {
            return name;
        }

        static Type of(HazardPuddleRules.PuddleType type)
        {
            return valueOf(type.name());
        }
    }

    public static final EnumProperty<Type> TYPE =
            EnumProperty.create("type", Type.class);
    public static final IntegerProperty LEVEL = IntegerProperty.create("level", 1, 5);

    private static final EquipmentSlot[] ARMOUR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    public PuddleBlock(Properties properties)
    {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(TYPE, Type.ACID)
                .setValue(LEVEL, 1));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder)
    {
        builder.add(TYPE, LEVEL);
    }

    /** The puddle is a spill, not loot: breaking it must not hand out a portable acid block. */
    @Override
    public List<ItemStack> getDrops(BlockState state,
                                    net.minecraft.world.level.storage.loot.LootParams.Builder params)
    {
        return Collections.emptyList();
    }

    // ------------------------------------------------------------ random tick ----

    @Override
    public void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random)
    {
        long start = System.nanoTime();
        try
        {
            // design-platform-quality §4 C: each puddle records its own random-tick
            // cost. While the puddle budget is degraded the tick keeps only the
            // harmless lifetime bookkeeping (see tickDegraded) - no entity damage,
            // no corrosion, no ignition and no poison.
            if (com.chemical.chemistry.quality.BudgetGovernor.isDegraded(
                    com.chemical.chemistry.quality.BudgetRegistry.PUDDLE))
            {
                tickDegraded(level, pos, state, random);
                return;
            }
            int puddleLevel = state.getValue(LEVEL);
            switch (state.getValue(TYPE))
            {
                case ACID -> tickAcid(level, pos, puddleLevel, random);
                case FLAMMABLE -> tickFlammable(level, pos, puddleLevel, random);
                case TOXIC -> tickToxic(level, pos, puddleLevel, random);
            }
        }
        finally
        {
            com.chemical.chemistry.quality.BudgetGovernor.recordNanos(
                    com.chemical.chemistry.quality.BudgetRegistry.PUDDLE,
                    System.nanoTime() - start);
        }
    }

    /**
     * Degraded puddle tick: one merged, harmless pass. It only applies the slow
     * evaporation that keeps a puddle finite; the damaging or explosive effects
     * (contact damage, armour/shield wear, block corrosion, ignition and poison)
     * are skipped for this tick and resume once the governor leaves the degraded
     * state. Nothing here can throw: a budget failure must never crash a chunk.
     */
    private void tickDegraded(ServerLevel level, BlockPos pos, BlockState state,
                              RandomSource random)
    {
        if (state.getValue(TYPE) != Type.TOXIC) return;
        int puddleLevel = state.getValue(LEVEL);
        if (random.nextDouble() >= HazardPuddleRules.evaporationChance(puddleLevel)) return;
        if (puddleLevel <= 1) level.removeBlock(pos, false);
        else level.setBlock(pos, state.setValue(LEVEL, puddleLevel - 1), 3);
    }

    private void tickAcid(ServerLevel level, BlockPos pos, int puddleLevel, RandomSource random)
    {
        int radius = HazardPuddleRules.acidRadiusBlocks(puddleLevel);
        AABB area = new AABB(pos).inflate(radius);
        double damage = HazardPuddleRules.acidContactDamage(puddleLevel);
        int armorDamage = HazardPuddleRules.armorDamagePerHit(puddleLevel);
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, area))
        {
            entity.hurt(com.chemical.chemistry.ChemicalDamage.chemicalBurn(level), (float) damage);
            damageArmour(entity, armorDamage);
            if (entity instanceof Player player) damageShield(player, puddleLevel);
        }

        if (random.nextDouble() >= HazardPuddleRules.destructionChance(puddleLevel)) return;
        // eat one random neighbour: soft blocks from level 3, common blocks from
        // level 4, metal too at level 5
        BlockPos target = pos.offset(random.nextInt(3) - 1, random.nextInt(3) - 1, random.nextInt(3) - 1);
        if (target.equals(pos)) return;
        BlockState targetState = level.getBlockState(target);
        if (targetState.isAir() || targetState.getBlock() == this) return;
        float hardness = targetState.getDestroySpeed(level, target);
        boolean metal = targetState.getSoundType() == SoundType.METAL;
        if (!HazardPuddleRules.canCorrodeBlock(puddleLevel, hardness, metal)) return;
        level.destroyBlock(target, false);
        level.playSound(null, pos, SoundEvents.LAVA_EXTINGUISH, SoundSource.BLOCKS, 0.35f, 0.6f);
    }

    private void tickFlammable(ServerLevel level, BlockPos pos, int puddleLevel, RandomSource random)
    {
        if (!isIgnited(level, pos, Math.max(1, HazardPuddleRules.flammableRadiusBlocks(puddleLevel))))
            return;
        if (HazardPuddleRules.explodesWhenIgnited(puddleLevel))
        {
            level.explode(null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    1.0f + 0.5f * puddleLevel, Level.ExplosionInteraction.NONE);
            level.removeBlock(pos, false);
        }
        else
        {
            level.removeBlock(pos, false);
            BlockPos firePos = pos.above();
            if (level.getBlockState(firePos).isAir())
                level.setBlockAndUpdate(firePos, BaseFireBlock.getState(level, firePos));
        }
        level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.8f, 0.7f);
    }

    private void tickToxic(ServerLevel level, BlockPos pos, int puddleLevel, RandomSource random)
    {
        int duration = HazardPuddleRules.poisonDurationTicks(puddleLevel);
        int amplifier = HazardPuddleRules.poisonAmplifier(puddleLevel);
        AABB area = new AABB(pos).inflate(HazardPuddleRules.toxicRadiusBlocks(puddleLevel));
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, area))
            entity.addEffect(new MobEffectInstance(MobEffects.POISON, duration, amplifier));

        if (random.nextDouble() < HazardPuddleRules.evaporationChance(puddleLevel))
        {
            if (puddleLevel <= 1)
            {
                level.removeBlock(pos, false);
                return;
            }
            level.setBlock(pos, level.getBlockState(pos).setValue(LEVEL, puddleLevel - 1), 3);
        }
        if (random.nextFloat() < 0.1f)
            level.sendParticles(ParticleTypes.SMOKE, pos.getX() + 0.5, pos.getY() + 0.15,
                    pos.getZ() + 0.5, 1, 0.2, 0.05, 0.2, 0.005);
    }

    /** FIRE / SOUL_FIRE / LAVA / burning entity within the radius counts as ignition. */
    private static boolean isIgnited(ServerLevel level, BlockPos pos, int radius)
    {
        for (BlockPos probe : BlockPos.betweenClosed(pos.offset(-radius, -1, -radius),
                pos.offset(radius, 1, radius)))
        {
            BlockState state = level.getBlockState(probe);
            if (state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.LAVA)
                    || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CAMPFIRE)
                    || state.is(Blocks.SOUL_CAMPFIRE))
                return true;
        }
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class,
                new AABB(pos).inflate(radius)))
            if (entity.isOnFire()) return true;
        return false;
    }

    // ----------------------------------------------------------- neutralization ----

    /**
     * Right-click with a basic container to neutralize an acid puddle. Without
     * a base the player takes the normal acid contact damage.
     */
    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        if (state.getValue(TYPE) != Type.ACID)
            return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        ItemStack held = player.getItemInHand(hand);
        LazyOptional<IChemicalContainer> capability =
                held.getCapability(ChemicalContainerCapability.CAPABILITY);
        IChemicalContainer container = capability.orElse(null);
        if (container != null && HazardPuddleRules.isBasic(container))
            return neutralize((ServerLevel) level, pos, state, container);
        burnPlayer((ServerLevel) level, player, state.getValue(LEVEL));
        return InteractionResult.SUCCESS;
    }

    private InteractionResult neutralize(ServerLevel level, BlockPos pos, BlockState state,
                                         IChemicalContainer container)
    {
        int puddleLevel = state.getValue(LEVEL);
        double acidMass = HazardPuddleRules.acidMassForLevel(puddleLevel);
        String baseId = bestUsableBase(container);
        if (baseId == null)
        {
            // a base without a matching salt recipe: still no safe reaction
            return InteractionResult.SUCCESS;
        }
        double baseMass = container.getMass(baseId);
        HazardPuddleRules.Neutralization reaction = HazardPuddleRules.neutralize(
                HazardPuddleRules.representativeAcid(puddleLevel), acidMass, baseId, baseMass);
        if (!reaction.reacted()) return InteractionResult.SUCCESS;

        container.extract(baseId, reaction.baseConsumed());
        level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7f, 1.3f);
        level.sendParticles(ParticleTypes.CLOUD, pos.getX() + 0.5, pos.getY() + 0.2,
                pos.getZ() + 0.5, 8, 0.3, 0.1, 0.3, 0.01);

        if (reaction.acidFullyConsumed())
        {
            level.removeBlock(pos, false);
        }
        else
        {
            double fraction = reaction.acidLeft() / Math.max(acidMass, 1.0e-9);
            int newLevel = Math.max(1, (int) Math.ceil(puddleLevel * fraction));
            level.setBlock(pos, state.setValue(LEVEL, newLevel), 3);
        }
        return InteractionResult.SUCCESS;
    }

    /** First basic substance (largest mass first) that has a real neutralization recipe. */
    private static String bestUsableBase(IChemicalContainer container)
    {
        for (String id : HazardPuddleRules.baseCandidates(container))
            if (HazardPuddleRules.canNeutralize("hydrochloric_acid", id)
                    || HazardPuddleRules.canNeutralize("sulfuric_acid", id))
                return id;
        return null;
    }

    private static void burnPlayer(ServerLevel level, Player player, int puddleLevel)
    {
        player.hurt(com.chemical.chemistry.ChemicalDamage.chemicalBurn(level),
                (float) HazardPuddleRules.acidContactDamage(puddleLevel));
        damageArmour(player, HazardPuddleRules.armorDamagePerHit(puddleLevel));
        damageShield(player, puddleLevel);
    }

    private static void damageArmour(LivingEntity entity, int amount)
    {
        if (amount <= 0) return;
        for (EquipmentSlot slot : ARMOUR_SLOTS)
        {
            ItemStack armour = entity.getItemBySlot(slot);
            if (armour.isEmpty()) continue;
            Consumer<LivingEntity> broken = brokenEntity -> brokenEntity.broadcastBreakEvent(slot);
            armour.hurtAndBreak(amount, entity, broken);
        }
    }

    private static void damageShield(Player player, int puddleLevel)
    {
        int amount = HazardPuddleRules.shieldDamage(puddleLevel);
        if (amount <= 0 || !player.isBlocking()) return;
        ItemStack shield = player.getUseItem();
        if (!shield.is(Items.SHIELD)) return;
        shield.hurtAndBreak(amount, player,
                broken -> broken.broadcastBreakEvent(player.getUsedItemHand()));
    }

    /** Convenience factory used by the entity and by data/commands. */
    public static BlockState state(HazardPuddleRules.PuddleSpec spec)
    {
        return com.chemical.ChemicalRegistries.PUDDLE_BLOCK.get().defaultBlockState()
                .setValue(TYPE, Type.of(spec.type()))
                .setValue(LEVEL, HazardPuddleRules.clampLevel(spec.level()));
    }

    /** Properties shared by the registry and by tests that inspect the spill look. */
    public static Properties properties()
    {
        return Properties.of()
                .mapColor(MapColor.COLOR_GREEN)
                .strength(0.1f)
                .sound(SoundType.SLIME_BLOCK)
                .noCollission()
                .noOcclusion()
                .randomTicks()
                .replaceable()
                .noLootTable();
    }
}
