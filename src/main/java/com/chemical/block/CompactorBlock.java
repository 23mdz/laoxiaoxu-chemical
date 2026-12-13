package com.chemical.block;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.block.compactor.CompactorRules;
import com.chemical.blockentity.CompactorBlockEntity;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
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
 * V7.5 solid compactor. Right-click with a chemical container that holds one
 * solid powder: the whole charge is pressed into a single
 * {@code chemical:compressed_block} whose mass equals the input mass and whose
 * volume follows the substance density (see {@link CompactorRules}).
 *
 * <p>Every rejection is reported on the action bar with the failing limit:
 * empty/unknown container, no solid, a mixed powder, a disallowed substance,
 * a charge below the minimum mass, a block heavier than the rule maximum, a
 * charge that does not fit the die capacity, or a substance that needs more
 * pressure than the press delivers. A bare-hand right-click shows the lifetime
 * counters; the comparator outputs one signal step per pressed block (capped
 * at 15).</p>
 */
public class CompactorBlock extends BaseEntityBlock
{
    public static final String ID = "compactor";

    public CompactorBlock(Properties properties)
    {
        super(properties);
        registerDefaultState(stateDefinition.any());
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        return BlockDrops.self(state);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new CompactorBlockEntity(pos, state);
    }

    @Override
    public boolean hasAnalogOutputSignal(BlockState state)
    {
        return true;
    }

    /** One comparator step per pressed block, capped at 15. */
    @Override
    public int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos)
    {
        if (!(level.getBlockEntity(pos) instanceof CompactorBlockEntity compactor)) return 0;
        long blocks = compactor.blocks();
        return (int) Math.max(0L, Math.min(15L, blocks));
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        ItemStack held = player.getItemInHand(hand);
        // A held block item keeps the normal placement path.
        if (held.getItem() instanceof BlockItem) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(level.getBlockEntity(pos) instanceof CompactorBlockEntity compactor))
            return InteractionResult.PASS;

        if (held.isEmpty())
        {
            player.displayClientMessage(Component.translatable("chemical.compactor.msg.status",
                    Long.toString(compactor.blocks()),
                    format(compactor.totalMassG()),
                    compactor.lastOk() ? compactor.lastSubstance() : "-"), true);
            return InteractionResult.SUCCESS;
        }

        IChemicalContainer container = held.getCapability(ChemicalContainerCapability.CAPABILITY)
                .resolve().orElse(null);
        if (container == null)
        {
            tell(player, CompactorRules.Reason.NO_CONTAINER, "", 0.0, 0.0);
            compactor.recordFailure();
            return InteractionResult.SUCCESS;
        }

        Powder powder = inspect(container);
        if (!powder.ok())
        {
            tell(player, powder.problem(), powder.substanceId(), powder.massG(), 0.0);
            compactor.recordFailure();
            return InteractionResult.SUCCESS;
        }

        CompactorRules.Verdict verdict = CompactorRules.evaluate(
                powder.substanceId(), powder.density(), powder.massG());
        if (!verdict.ok())
        {
            tell(player, verdict.reason(), powder.substanceId(), powder.massG(), verdict.limit());
            compactor.recordFailure();
            return InteractionResult.SUCCESS;
        }

        // Only extract after the rules accepted the charge. A partial extract is
        // rolled back so a container can never lose powder without a block.
        double taken = container.extract(powder.substanceId(), powder.massG());
        if (!(taken >= powder.massG() - 1.0e-6))
        {
            if (taken > 0.0) container.insert(powder.substanceId(), taken);
            player.displayClientMessage(Component.translatable(
                    "chemical.compactor.msg.extract_failed", powder.substanceId()), true);
            compactor.recordFailure();
            return InteractionResult.SUCCESS;
        }

        CompactorRules.Batch batch = verdict.batch();
        ItemStack product = CompressedBlock.createStack(batch.substanceId(), batch.massG(),
                batch.density());
        if (!player.getInventory().add(product)) player.drop(product, false);
        compactor.record(batch);

        player.displayClientMessage(Component.translatable("chemical.compactor.msg.ok",
                format(batch.massG()), batch.substanceId(), format(batch.blockVolumeMl()),
                format(batch.requiredPressureKpa())), true);
        level.playSound(null, pos, SoundEvents.ANVIL_LAND, SoundSource.BLOCKS, 0.55f, 0.8f);
        return InteractionResult.SUCCESS;
    }

    /**
     * Selects the single solid powder in a container. Unknown substance ids are
     * reported before the state is looked at, so a broken data pack cannot be
     * silently compacted. Liquids and gases are ignored (they are not powders).
     */
    public static Powder inspect(IChemicalContainer container)
    {
        if (container == null) return Powder.fail(CompactorRules.Reason.NO_CONTAINER);
        var contents = container.getContents();
        if (contents.isEmpty()) return Powder.fail(CompactorRules.Reason.EMPTY);

        String solidId = null;
        double solidMass = 0.0;
        double solidDensity = 0.0;
        int solidKinds = 0;
        boolean anyMass = false;
        for (var entry : contents.entrySet())
        {
            double mass = entry.getValue() == null ? 0.0 : entry.getValue();
            if (!(mass > 1.0e-6)) continue;
            anyMass = true;
            var substance = SubstanceManager.get(entry.getKey());
            if (substance.isEmpty())
                return Powder.fail(CompactorRules.Reason.UNKNOWN_SUBSTANCE, entry.getKey(), mass);
            Substance value = substance.get();
            if (value.state() != SubstanceState.SOLID) continue;
            solidKinds++;
            if (solidKinds == 1)
            {
                solidId = entry.getKey();
                solidMass = mass;
                solidDensity = value.density();
            }
        }
        if (!anyMass) return Powder.fail(CompactorRules.Reason.EMPTY);
        if (solidId == null) return Powder.fail(CompactorRules.Reason.NO_SOLID);
        if (solidKinds > 1) return Powder.fail(CompactorRules.Reason.MIXED_SOLIDS);
        return new Powder(solidId, solidMass, solidDensity, CompactorRules.Reason.OK);
    }

    private static void tell(Player player, CompactorRules.Reason reason, String substanceId,
                             double massG, double limit)
    {
        player.displayClientMessage(Component.translatable(reason.messageKey(),
                substanceId == null ? "" : substanceId, format(massG), format(limit)), true);
    }

    private static String format(double value)
    {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /** The selected powder charge, or the reason no single powder was found. */
    public record Powder(String substanceId, double massG, double density,
                         CompactorRules.Reason problem)
    {
        public boolean ok()
        {
            return problem == CompactorRules.Reason.OK;
        }

        static Powder fail(CompactorRules.Reason reason)
        {
            return new Powder("", 0.0, 0.0, reason);
        }

        static Powder fail(CompactorRules.Reason reason, String substanceId, double massG)
        {
            return new Powder(substanceId == null ? "" : substanceId, massG, 0.0, reason);
        }
    }
}
