package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.blockentity.GasTankBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * V7.6b acceptance of the placeable gas tank, on a real {@link ServerLevel}.
 *
 * <p>The block lifecycle is exercised end to end: registry entries, placement,
 * right-click gas in / gas out through a real {@code gas_bottle} item, the
 * full / empty / over-pressure refusals, the status and drop payload, the
 * vanilla block-item placement restore and the NBT clamp. The pure math is
 * additionally pinned by {@code GasTankBlockEntityTest}; this suite is the
 * evidence that the in-world path uses it.</p>
 *
 * <p>Runs from {@code ContainerSelfTest} when the server was started with
 * {@code -Dchemical.selfTestEnabled=true}.</p>
 */
public final class GasTankSelfTest
{
    private static final String GAS = "chlorine";
    private static final int X = 40;
    private static final int Z = 40;
    private static int FAILURES;

    private GasTankSelfTest()
    {
    }

    public static void run(ServerLevel level)
    {
        ChemicalMod.LOGGER.info("=== V7.6b gas tank self-test ===");
        try
        {
            registered();
            bundledRating();
            lifecycle(level);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("gas tank self-test threw", e);
            FAILURES++;
        }
        finally
        {
            ChemicalMod.LOGGER.info("=== V7.6b gas tank self-test done, {} failure(s) ===", FAILURES);
        }
    }

    // ------------------------------------------------------------ registry ----

    private static void registered()
    {
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("chemical", "gas_tank"));
        check("V7.6b: the gas tank block is registered", block != null);
        if (block == null) return;
        check("V7.6b: the gas tank block has an item", block.asItem() != Items.AIR);
        var entityType = ForgeRegistries.BLOCK_ENTITY_TYPES
                .getValue(new ResourceLocation("chemical", "gas_tank"));
        check("V7.6b: the gas tank block entity type is registered", entityType != null);
        check("V7.6b: the block entity type owns the tank block",
                entityType != null && entityType.isValid(block.defaultBlockState()));
        check("V7.6b: the tank exposes gas in and gas out",
                GasTankBlockEntity.ports().contains(GasTankBlockEntity.PORT_GAS_IN)
                        && GasTankBlockEntity.ports().contains(GasTankBlockEntity.PORT_GAS_OUT));
    }

    private static void bundledRating()
    {
        check("V7.6b: the bundled rating is 5000 mL",
                GasTankBlockEntity.configCapacityMl() == GasTankBlockEntity.DEFAULT_CAPACITY_ML);
        check("V7.6b: the bundled rating is 2000 kPa",
                Math.abs(GasTankBlockEntity.configMaxPressureKpa()
                        - GasTankBlockEntity.DEFAULT_MAX_PRESSURE_KPA) < 1e-9);
    }

    // ----------------------------------------------------------- lifecycle ----

    private static void lifecycle(ServerLevel level)
    {
        FakePlayer player = FakePlayerFactory.getMinecraft(level);
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("chemical", "gas_tank"));
        if (block == null) return;

        BlockPos pos = clear(level, X);
        level.setBlockAndUpdate(pos, block.defaultBlockState());
        if (!(level.getBlockEntity(pos) instanceof GasTankBlockEntity tank))
        {
            check("V7.6b: placing the block creates the tank block entity", false);
            return;
        }
        check("V7.6b: placing the block creates the tank block entity", true);
        BlockEntity blockEntity = level.getBlockEntity(pos);
        check("V7.6b: the placed block entity is the gas tank",
                blockEntity != null && blockEntity.getType() == ForgeRegistries.BLOCK_ENTITY_TYPES
                        .getValue(new ResourceLocation("chemical", "gas_tank")));
        check("V7.6b: a new tank is 5000 mL / 2000 kPa sealed / empty",
                tank.getCapacityMl() == 5000
                        && Math.abs(tank.getMaxPressureKpa() - 2000.0) < 1e-9
                        && tank.getContainer().isSealed()
                        && tank.getContainer().isEmpty()
                        && tank.pressureKpa() == 0.0);

        // ---- empty hand: status (must not change the tank) ----
        double emptyPressure = tank.pressureKpa();
        InteractionResult status = useOnBlock(level, player, pos, ItemStack.EMPTY);
        check("V7.6b: a bare hand reports the status", status == InteractionResult.SUCCESS);
        check("V7.6b: the status read does not change the tank",
                tank.getContainer().isEmpty() && tank.pressureKpa() == emptyPressure);

        // ---- gas in: a filled gas bottle feeds the tank ----
        ItemStack filled = gasBottle(5000, GAS, 8.0);
        double sourceMass = massOf(filled, GAS);
        InteractionResult fillResult = useOnBlock(level, player, pos, filled);
        double tankMass = tank.getContainer().getMass(GAS);
        check("V7.6b: right-click with a filled gas bottle fills the tank",
                fillResult == InteractionResult.SUCCESS && tankMass > 0.0);
        check("V7.6b: the gas bottle is emptied into the tank", massOf(filled, GAS) == 0.0);
        check("V7.6b: filling conserves the gas mass (got " + String.format("%.3f", tankMass)
                        + " of " + String.format("%.3f", sourceMass) + " g)",
                Math.abs(tankMass - sourceMass) < 1e-6);
        double shownPressure = tank.pressureKpa();
        check("V7.6b: the filled tank shows a pressure inside 0..2000 kPa ("
                        + String.format("%.1f", shownPressure) + ")",
                shownPressure > 0.0 && shownPressure <= 2000.0);

        // ---- fill to capacity from a big bottle ----
        ItemStack big = gasBottle(100_000, GAS, 100.0);
        double beforeBig = tank.getContainer().getMass(GAS) + massOf(big, GAS);
        useOnBlock(level, player, pos, big);
        check("V7.6b: the tank fills to its capacity",
                GasTankBlockEntity.isFull(tank.getContainer()));
        check("V7.6b: filling to capacity still conserves the gas mass",
                Math.abs(tank.getContainer().getMass(GAS) + massOf(big, GAS) - beforeBig) < 1e-6);

        // ---- full refusal ----
        double fullTankMass = tank.getContainer().getMass(GAS);
        ItemStack extra = gasBottle(5000, GAS, 5.0);
        useOnBlock(level, player, pos, extra);
        check("V7.6b: a full tank refuses more gas",
                Math.abs(tank.getContainer().getMass(GAS) - fullTankMass) < 1e-9
                        && Math.abs(massOf(extra, GAS) - 5.0) < 1e-9);

        // ---- gas out: an empty sealed gas bottle draws from the tank ----
        ItemStack empty = gasBottle(5000, GAS, 0.0);
        double totalBefore = tank.getContainer().getMass(GAS);
        InteractionResult drawResult = useOnBlock(level, player, pos, empty);
        double drawn = massOf(empty, GAS);
        check("V7.6b: right-click with an empty gas bottle draws gas",
                drawResult == InteractionResult.SUCCESS && drawn > 0.0);
        check("V7.6b: drawing conserves the gas mass",
                Math.abs(tank.getContainer().getMass(GAS) + drawn - totalBefore) < 1e-6);
        check("V7.6b: the drawn gas arrives sealed in the bottle",
                containerOf(empty) != null && containerOf(empty).isSealed());

        // ---- empty refusal on a fresh tank ----
        BlockPos emptyPos = clear(level, X + 2);
        level.setBlockAndUpdate(emptyPos, block.defaultBlockState());
        if (level.getBlockEntity(emptyPos) instanceof GasTankBlockEntity emptyTank)
        {
            ItemStack probe = gasBottle(5000, GAS, 0.0);
            InteractionResult emptyResult = useOnBlock(level, player, emptyPos, probe);
            check("V7.6b: an empty tank refuses to give gas",
                    emptyResult == InteractionResult.SUCCESS && emptyTank.getContainer().isEmpty()
                            && massOf(probe, GAS) == 0.0);
        }
        else check("V7.6b: the second tank placed", false);

        // ---- liquid in a gas bottle is refused by the tank ----
        ItemStack wet = gasBottle(5000, GAS, 0.0);
        IChemicalContainer wetContainer = containerOf(wet);
        if (wetContainer != null) wetContainer.insert("water", 10.0);
        double tankBeforeWet = tank.getContainer().getMass(GAS);
        useOnBlock(level, player, pos, wet);
        check("V7.6b: a liquid-carrying item is not poured into the tank",
                Math.abs(tank.getContainer().getMass(GAS) - tankBeforeWet) < 1e-9);

        // ---- pressure refusal ----
        tank.getContainer().setPressureBoostKpa(3000.0);
        check("V7.6b: the tank reads its 2000 kPa rating when boosted",
                Math.abs(tank.pressureKpa() - 2000.0) < 1e-9);
        ItemStack pressurised = gasBottle(5000, GAS, 3.0);
        useOnBlock(level, player, pos, pressurised);
        check("V7.6b: an over-pressure tank refuses more gas",
                Math.abs(massOf(pressurised, GAS) - 3.0) < 1e-9);
        tank.getContainer().setPressureBoostKpa(0.0);

        // ---- NBT save / load into a second tank ----
        double savedMass = tank.getContainer().getMass(GAS);
        CompoundTag saved = tank.saveWithoutMetadata();
        BlockPos reloadPos = clear(level, X + 4);
        level.setBlockAndUpdate(reloadPos, block.defaultBlockState());
        if (level.getBlockEntity(reloadPos) instanceof GasTankBlockEntity reloaded)
        {
            reloaded.load(saved);
            check("V7.6b: the NBT round trip keeps the gas contents",
                    Math.abs(reloaded.getContainer().getMass(GAS) - savedMass) < 1e-9);
            check("V7.6b: the NBT round trip keeps the rating",
                    reloaded.getCapacityMl() == tank.getCapacityMl()
                            && Math.abs(reloaded.getMaxPressureKpa() - tank.getMaxPressureKpa()) < 1e-9);
            check("V7.6b: the NBT round trip keeps the measured pressure",
                    Math.abs(reloaded.pressureKpa() - tank.pressureKpa()) < 1e-6);
        }
        else check("V7.6b: the NBT target tank placed", false);

        // ---- malformed NBT is clamped ----
        CompoundTag corrupt = saved.copy();
        corrupt.putInt(GasTankBlockEntity.TAG_CAPACITY_ML, -100);
        corrupt.putDouble(GasTankBlockEntity.TAG_MAX_PRESSURE_KPA, 1.0e9);
        BlockPos clampPos = clear(level, X + 6);
        level.setBlockAndUpdate(clampPos, block.defaultBlockState());
        if (level.getBlockEntity(clampPos) instanceof GasTankBlockEntity clamped)
        {
            clamped.load(corrupt);
            check("V7.6b: a corrupt capacity is clamped",
                    clamped.getCapacityMl() == GasTankBlockEntity.MIN_CAPACITY_ML);
            check("V7.6b: a corrupt rating is clamped",
                    Math.abs(clamped.getMaxPressureKpa()
                            - GasTankBlockEntity.MAX_MAX_PRESSURE_KPA) < 1e-9);
        }
        else check("V7.6b: the clamp tank placed", false);

        // ---- drop payload + vanilla placement restore ----
        var state = level.getBlockState(pos);
        var params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                .withParameter(LootContextParams.TOOL, ItemStack.EMPTY)
                .withOptionalParameter(LootContextParams.BLOCK_ENTITY, tank);
        var drops = state.getDrops(params);
        check("V7.6b: breaking the tank drops exactly one item", drops.size() == 1);
        if (drops.size() == 1)
        {
            ItemStack drop = drops.get(0);
            check("V7.6b: the drop carries the BlockEntityTag payload",
                    drop.getTagElement(net.minecraft.world.item.BlockItem.BLOCK_ENTITY_TAG) != null);
            double dropMass = tank.getContainer().getMass(GAS);

            BlockPos support = clear(level, X + 8);
            level.setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
            player.setItemInHand(InteractionHand.MAIN_HAND, drop);
            BlockHitResult hit = new BlockHitResult(
                    Vec3.atCenterOf(support).add(0.0, 0.5, 0.0), Direction.UP, support, false);
            drop.getItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
            var placed = level.getBlockEntity(support.above());
            check("V7.6b: vanilla placement reads the tank payload back",
                    placed instanceof GasTankBlockEntity restored
                            && Math.abs(restored.getContainer().getMass(GAS) - dropMass) < 1e-6);

            level.removeBlock(support.above(), false);
            level.removeBlock(support, false);
        }

        for (int x : new int[]{X, X + 2, X + 4, X + 6}) level.removeBlock(new BlockPos(x, pos.getY(), Z), false);
    }

    // ------------------------------------------------------------- helpers ----

    private static BlockPos clear(ServerLevel level, int x)
    {
        BlockPos pos = new BlockPos(x, 80, Z);
        while (!level.getBlockState(pos).isAir() && pos.getY() < 200) pos = pos.above();
        return pos;
    }

    private static ItemStack gasBottle(int capacity, String gas, double grams)
    {
        ItemStack stack = ContainerItemBehavior.makeStack("gas_bottle", capacity);
        IChemicalContainer container = containerOf(stack);
        if (container != null && grams > 0) container.insert(gas, grams);
        return stack;
    }

    private static IChemicalContainer containerOf(ItemStack stack)
    {
        return stack.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
    }

    private static double massOf(ItemStack stack, String substanceId)
    {
        IChemicalContainer container = containerOf(stack);
        return container == null ? -1.0 : container.getMass(substanceId);
    }

    private static InteractionResult useOnBlock(ServerLevel level, FakePlayer player,
                                                BlockPos pos, ItemStack held)
    {
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        return level.getBlockState(pos).use(level, player, InteractionHand.MAIN_HAND, hit);
    }

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }
}
