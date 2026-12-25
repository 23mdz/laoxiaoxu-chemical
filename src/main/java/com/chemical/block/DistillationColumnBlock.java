package com.chemical.block;

import com.chemical.blockentity.ContinuousProcessBlockEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

import javax.annotation.Nullable;
import java.util.List;

/**
 * P3.5-5b distillation column block.
 *
 * <p>Extends the P3.5 directional process block ({@code facing} + {@code active})
 * with a discrete {@code level} property (0..3). The level follows the column's
 * real liquid inventory (the block entity mirrors it every tick), so the sight
 * glass of the original model shows the actual fill instead of a decorative
 * animation. {@code active} switches the animated reflux/vapour glow model and
 * gates the client particles.</p>
 *
 * <p>Semantic ports (documented in the tooltip and the GUI):</p>
 * <ul>
 *   <li>{@code feed} - liquid feed inlet, merged from every connected face;</li>
 *   <li>{@code distillate} - top liquid product (default: the {@code up} face);</li>
 *   <li>{@code bottoms} - bottom liquid product (default: the {@code down} face);</li>
 *   <li>{@code reflux} - internal total-condenser reflux; it is reported in the
 *       metrics and drawn by the model but is not an external material edge
 *       (the frozen CMO core returns the reflux inside the column).</li>
 * </ul>
 */
public class DistillationColumnBlock extends P35ProcessBlock
{
    /** Sight-glass fill level, 0 (empty) .. 3 (full). */
    public static final IntegerProperty LEVEL = IntegerProperty.create("level", 0, 3);

    public DistillationColumnBlock(ContinuousProcessBlockEntity.Kind kind)
    {
        super(kind);
        registerDefaultState(defaultBlockState().setValue(LEVEL, 0));
    }

    @Override
    protected void createBlockStateDefinition(
            StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder)
    {
        super.createBlockStateDefinition(builder);
        builder.add(LEVEL);
    }

    /** Discrete level for a fill fraction in percent (mirrored by the block entity). */
    public static int levelForPercent(double percent)
    {
        if (!Double.isFinite(percent) || percent < 2.0) return 0;
        if (percent < 34.0) return 1;
        if (percent < 67.0) return 2;
        return 3;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable BlockGetter level,
                                List<Component> tooltip, TooltipFlag flag)
    {
        super.appendHoverText(stack, level, tooltip, flag);
        tooltip.add(Component.translatable("chemical.process.info.distillation"));
        tooltip.add(Component.translatable("chemical.process.info.distillation_ports"));
        tooltip.add(Component.translatable("chemical.process.info.distillation_modes"));
    }
}
