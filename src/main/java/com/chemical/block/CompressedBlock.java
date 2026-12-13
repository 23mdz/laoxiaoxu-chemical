package com.chemical.block;

import com.chemical.block.compactor.CompactorRules;
import com.chemical.blockentity.CompressedBlockEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;

/**
 * V7.5 compressed block: the compacted product of {@link CompactorBlock}.
 *
 * <p>One block carries exactly one press batch. The item and the placed block
 * entity store the same three NBT keys - {@code substance}, {@code mass_g} and
 * {@code density} - so breaking the block returns the very same payload. The
 * block is a plain building material; the burn time of the item comes from the
 * data-driven {@code fuel_ticks_per_g} of the source substance (0 = not a
 * fuel). The {@code explosive_precursor} flag is only an informational marker (
 * there is no crafting recipe that turns it into an explosive), and a bare-hand
 * right-click reads the block's content.</p>
 */
public class CompressedBlock extends BaseEntityBlock
{
    public static final String ID = "compressed_block";
    /** Substance id of the pressed powder. */
    public static final String TAG_SUBSTANCE = "substance";
    /** Conserved mass of the press batch, in grams. */
    public static final String TAG_MASS = "mass_g";
    /** Density of the source substance, in g/mL. */
    public static final String TAG_DENSITY = "density";

    public CompressedBlock(Properties properties)
    {
        super(properties);
        registerDefaultState(stateDefinition.any());
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new CompressedBlockEntity(pos, state);
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        CompressedBlockEntity blockEntity = BlockDrops.blockEntity(params, CompressedBlockEntity.class);
        if (blockEntity == null || blockEntity.data().isEmpty()) return BlockDrops.self(state);
        return List.of(createStack(blockEntity.data()));
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack)
    {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.getBlockEntity(pos) instanceof CompressedBlockEntity blockEntity)
            blockEntity.setData(Data.fromTag(stack.getTag()));
    }

    /** Bare-hand right-click reads the stored batch; any held item passes. */
    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(level.getBlockEntity(pos) instanceof CompressedBlockEntity blockEntity))
            return InteractionResult.PASS;
        Data data = blockEntity.data();
        if (data.isEmpty())
        {
            player.displayClientMessage(Component.translatable(
                    "chemical.compactor.msg.compressed_block_empty"), true);
            return InteractionResult.SUCCESS;
        }
        player.displayClientMessage(Component.translatable(
                "chemical.compactor.msg.compressed_block", data.substanceId(),
                format(data.massG()), format(data.density()), format(data.blockVolumeMl())), true);
        return InteractionResult.SUCCESS;
    }

    /** Item stack of one press batch, carrying the three data keys. */
    public static ItemStack createStack(Data data)
    {
        ItemStack stack = new ItemStack(
                com.chemical.ChemicalRegistries.COMPRESSED_BLOCK_ITEM.get());
        if (data != null && !data.isEmpty()) stack.setTag(data.toTag());
        return stack;
    }

    public static ItemStack createStack(String substanceId, double massG, double density)
    {
        return createStack(new Data(substanceId, massG, density));
    }

    private static String format(double value)
    {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /**
     * The payload of one compressed block. {@link #EMPTY} is used for a
     * creative-placed block and for malformed NBT instead of guessing values.
     */
    public record Data(String substanceId, double massG, double density)
    {
        public static final Data EMPTY = new Data("", 0.0, 0.0);

        public boolean isEmpty()
        {
            return substanceId == null || substanceId.isBlank()
                    || !(massG > 0.0) || !Double.isFinite(massG)
                    || !(density > 0.0) || !Double.isFinite(density);
        }

        /** Loose powder volume before pressing, in millilitres. */
        public double looseVolumeMl()
        {
            return isEmpty() ? 0.0 : massG / density;
        }

        /** Volume of the compacted block, in millilitres. */
        public double blockVolumeMl()
        {
            return looseVolumeMl() * CompactorRules.press().compactionRatio();
        }

        public double fuelTicks()
        {
            return isEmpty() ? 0.0 : CompactorRules.fuelTicks(substanceId, massG);
        }

        public boolean explosivePrecursor()
        {
            return !isEmpty() && CompactorRules.isExplosivePrecursor(substanceId);
        }

        /** The exact three-key NBT shape stored on the item and the block entity. */
        public CompoundTag toTag()
        {
            CompoundTag tag = new CompoundTag();
            tag.putString(TAG_SUBSTANCE, substanceId == null ? "" : substanceId);
            tag.putDouble(TAG_MASS, massG);
            tag.putDouble(TAG_DENSITY, density);
            return tag;
        }

        /** Reads the three keys; missing/non-finite values yield {@link #EMPTY}. */
        public static Data fromTag(@Nullable CompoundTag tag)
        {
            if (tag == null || !tag.contains(TAG_SUBSTANCE)) return EMPTY;
            Data data = new Data(tag.getString(TAG_SUBSTANCE), tag.getDouble(TAG_MASS),
                    tag.getDouble(TAG_DENSITY));
            return data.isEmpty() ? EMPTY : data;
        }

        public static Data of(@Nullable ItemStack stack)
        {
            return stack == null || stack.isEmpty() ? EMPTY : fromTag(stack.getTag());
        }
    }

    /** The block item; adds the data-driven fuel value and a data tooltip. */
    public static class Item extends BlockItem
    {
        public Item(net.minecraft.world.level.block.Block block, Properties properties)
        {
            super(block, properties);
        }

        @Override
        public int getBurnTime(ItemStack stack, @Nullable RecipeType<?> recipeType)
        {
            Data data = Data.of(stack);
            if (data.isEmpty()) return 0;
            double ticks = data.fuelTicks();
            if (!(ticks > 0.0)) return 0;
            return (int) Math.min(Integer.MAX_VALUE, Math.round(ticks));
        }

        @Override
        public void appendHoverText(ItemStack stack, @Nullable Level level,
                                    List<Component> tooltip, TooltipFlag flag)
        {
            super.appendHoverText(stack, level, tooltip, flag);
            Data data = Data.of(stack);
            if (data.isEmpty()) return;
            tooltip.add(Component.translatable("chemical.tooltip.compressed_block",
                    data.substanceId(), format(data.massG()), format(data.density()),
                    format(data.blockVolumeMl())).withStyle(ChatFormatting.GRAY));
            double ticks = data.fuelTicks();
            if (ticks > 0.0)
                tooltip.add(Component.translatable("chemical.tooltip.compressed_block_fuel",
                        format(ticks / 20.0)).withStyle(ChatFormatting.DARK_GRAY));
            if (data.explosivePrecursor())
                tooltip.add(Component.translatable("chemical.tooltip.compressed_block_precursor")
                        .withStyle(ChatFormatting.DARK_RED));
        }
    }
}
