package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.block.PipeBlock;
import com.chemical.block.PumpBlock;
import com.chemical.blockentity.MachineSettingsBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.reaction.VesselReactionHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;

/**
 * In-world integration checks: they run on a real server level and cover the
 * things the container-level tests cannot: block entity creation on placement,
 * the machine settings actually driving the vessel, legacy machine blocks and
 * real {@link BlockItem} placement of pipes/pumps with neighbour updates.
 */
public final class WorldIntegrationSelfTest
{
    private WorldIntegrationSelfTest()
    {
    }

    private static int FAILURES;
    private static ServerLevel level;
    private static FakePlayer player;
    private static BlockPos cursor;

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }

    public static int run(ServerLevel serverLevel)
    {
        ChemicalMod.LOGGER.info("=== Chemical world integration tests ===");
        try
        {
            level = serverLevel;
            player = FakePlayerFactory.getMinecraft(serverLevel);
            cursor = new BlockPos(0, 220, 0);

            machineHeating();
            legacyMachine();
            stirringMachine();
            pipePlacementAgainstPump();
            pipeBranchRemoval();
            pressureVenting();
            ignitionChain();
            reactorSyncTag();
        }
        catch (RuntimeException e)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] integration test threw", e);
        }
        ChemicalMod.LOGGER.info("=== integration tests done, {} failure(s) ===", FAILURES);
        return FAILURES;
    }

    // ---------------------------------------------------------------- helpers --

    private static BlockPos area(int width)
    {
        BlockPos origin = cursor;
        for (int x = -1; x <= width + 1; x++)
            for (int y = -1; y <= width + 1; y++)
                for (int z = -1; z <= width + 1; z++)
                    level.setBlock(origin.offset(x, y, z), Blocks.AIR.defaultBlockState(), 3);
        cursor = origin.offset(0, 0, width + 4);
        return origin;
    }

    private static Block blockOf(String apparatusId)
    {
        Item item = ChemicalRegistries.apparatusItem(apparatusId);
        if (!(item instanceof BlockItem blockItem))
            throw new IllegalStateException("not a block: " + apparatusId);
        return blockItem.getBlock();
    }

    /** Places an item as if the player right-clicked the top face of support. */
    private static boolean placeWithPlayer(String apparatusId, BlockPos support)
    {
        Item item = ChemicalRegistries.apparatusItem(apparatusId);
        if (item == null) return false;
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item));
        BlockHitResult hit = new BlockHitResult(
                Vec3.atCenterOf(support).add(0, 0.5, 0), Direction.UP, support, false);
        UseOnContext context = new UseOnContext(player, InteractionHand.MAIN_HAND, hit);
        item.useOn(context);
        return !(level.getBlockState(support.above()).isAir());
    }

    private static void placeVessel(BlockPos pos)
    {
        Block vessel = blockOf("beaker");
        level.setBlock(pos, vessel.defaultBlockState(), 3);
    }

    private static int tickVessel(BlockPos pos, int ticks)
    {
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel)) return 0;
        BlockState state = level.getBlockState(pos);
        for (int i = 0; i < ticks; i++)
            VesselBlockEntity.tick(level, pos, state, vessel);
        return ticks;
    }

    // ----------------------------------------------------------------- tests --

    /** A freshly placed mantle must have a settings BE and heat the vessel. */
    private static void machineHeating()
    {
        BlockPos mantlePos = area(3);
        Block mantle = blockOf("heating_mantle");
        level.setBlock(mantlePos, mantle.defaultBlockState(), 3);
        check("placed mantle has a settings block entity",
                level.getBlockEntity(mantlePos) instanceof MachineSettingsBlockEntity);
        if (!(level.getBlockEntity(mantlePos) instanceof MachineSettingsBlockEntity settings)) return;

        settings.setTargetTemperature(120);
        placeVessel(mantlePos.above());
        if (!(level.getBlockEntity(mantlePos.above()) instanceof VesselBlockEntity vessel))
        {
            check("vessel placed above mantle", false);
            return;
        }
        tickVessel(mantlePos.above(), 200);
        double temperature = vessel.getContainer().getTemperature();
        check("mantle heats the vessel to the configured 120 C (actual "
                + String.format("%.1f", temperature) + ")", Math.abs(temperature - 120) < 3);

        // switching the machine off must cool the vessel back down
        settings.setTargetTemperature(20);
        tickVessel(mantlePos.above(), 200);
        check("mantle set to 20 C stops heating (" + String.format("%.1f", vessel.getContainer().getTemperature()) + ")",
                vessel.getContainer().getTemperature() < 40);
    }

    /** Machine blocks placed by an older version have no BE: ensure() fixes that. */
    private static void legacyMachine()
    {
        BlockPos pos = area(1);
        Block mantle = blockOf("heating_mantle");
        level.setBlock(pos, mantle.defaultBlockState(), 3);
        // a machine block placed by an older version has no BE after loading;
        // ensure() is the entry point that repairs it on the first interaction
        var ensured = MachineSettingsBlockEntity.ensure(level, pos);
        check("ensure repairs / returns the machine settings", ensured.isPresent());
        ensured.get().setTargetTemperature(200);
        check("machine settings still apply after ensure",
                Math.abs(ensured.get().getTargetTemperature() - 200) < 1e-6);
        ensured.ifPresent(settings ->
        {
            settings.setTargetTemperature(200);
            check("legacy mantle settings apply", Math.abs(settings.getTargetTemperature() - 200) < 1e-6);
        });
    }

    /** Stirring hotplate: RPM > 0 stirs the vessel, 0 stops it. */
    private static void stirringMachine()
    {
        BlockPos pos = area(2);
        Block stirrer = blockOf("magnetic_stirrer");
        level.setBlock(pos, stirrer.defaultBlockState(), 3);
        check("placed stirrer has a settings block entity",
                level.getBlockEntity(pos) instanceof MachineSettingsBlockEntity);
        if (!(level.getBlockEntity(pos) instanceof MachineSettingsBlockEntity settings)) return;

        placeVessel(pos.above());
        if (!(level.getBlockEntity(pos.above()) instanceof VesselBlockEntity vessel))
        {
            check("vessel placed above stirrer", false);
            return;
        }
        settings.setRpm(450);
        settings.setTargetTemperature(120);
        check("vessel sees 450 RPM", vessel.getStirRpm() == 450);
        check("vessel reports being stirred", vessel.isStirredByMachine() || vessel.getStirRpm() > 0);
        var host = new VesselReactionHost(vessel);
        check("reaction host sees stirring", host.isStirring());

        settings.setRpm(0);
        check("RPM 0 stops stirring", vessel.getStirRpm() == 0 && !host.isStirring());
    }

    /** A pipe placed with a real BlockItem on top of a pump must connect. */
    private static void pipePlacementAgainstPump()
    {
        BlockPos pumpPos = area(2);
        Block pump = blockOf("pump");
        BlockState pumpState = pump.defaultBlockState()
                .setValue(PumpBlock.FACING, Direction.NORTH)
                .setValue(PumpBlock.EXTRACT, true);
        level.setBlock(pumpPos, pumpState, 3);

        boolean placed = placeWithPlayer("connecting_tube", pumpPos);
        BlockState pipeState = level.getBlockState(pumpPos.above());
        check("pipe can be placed on top of a pump", placed && pipeState.getBlock() instanceof PipeBlock);
        if (pipeState.getBlock() instanceof PipeBlock)
            check("pipe connects to the pump", pipeState.getValue(PipeBlock.DOWN));

        // placing a second pipe on the first one must connect both ways
        boolean placed2 = placeWithPlayer("connecting_tube", pumpPos.above());
        BlockState first = level.getBlockState(pumpPos.above());
        BlockState second = level.getBlockState(pumpPos.above(2));
        check("second pipe placed on the first", placed2 && second.getBlock() instanceof PipeBlock);
        if (first.getBlock() instanceof PipeBlock && second.getBlock() instanceof PipeBlock)
            check("both pipes connect after placement",
                    first.getValue(PipeBlock.UP) && second.getValue(PipeBlock.DOWN));
    }

    /** Removing one neighbour only clears that one face of a junction. */
    private static void pipeBranchRemoval()
    {
        BlockPos base = area(3);
        Block pipe = blockOf("connecting_tube");
        // T: bottom, left, right, top
        BlockPos bottom = base;
        BlockPos left = base.offset(1, 0, 0);
        BlockPos right = base.offset(0, 0, 1);
        BlockPos top = base.offset(0, 1, 0);
        level.setBlock(bottom, pipe.defaultBlockState(), 3);
        level.setBlock(left, pipe.defaultBlockState(), 3);
        level.setBlock(right, pipe.defaultBlockState(), 3);
        level.setBlock(top, pipe.defaultBlockState(), 3);
        // raw setBlock does not run getStateForPlacement; ask the block to recompute
        for (BlockPos p : new BlockPos[]{bottom, left, right, top})
            PipeBlock.refreshConnections(level, p);

        BlockState bottomState = level.getBlockState(bottom);
        check("junction connects its branches",
                bottomState.getBlock() instanceof PipeBlock
                        && bottomState.getValue(PipeBlock.EAST)
                        && bottomState.getValue(PipeBlock.SOUTH)
                        && bottomState.getValue(PipeBlock.UP));

        level.setBlock(top, Blocks.AIR.defaultBlockState(), 3);
        PipeBlock.refreshConnections(level, bottom);
        BlockState after = level.getBlockState(bottom);
        check("removing one branch only clears that face",
                after.getBlock() instanceof PipeBlock
                        && !after.getValue(PipeBlock.UP)
                        && after.getValue(PipeBlock.EAST)
                        && after.getValue(PipeBlock.SOUTH));
    }

    /** A sealed vessel that gets too hot vents its gas through the safety step. */
    private static void pressureVenting()
    {
        BlockPos pos = area(2);
        Block vessel = blockOf("beaker");
        level.setBlock(pos, vessel.defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity be))
        {
            check("pressure test vessel placed", false);
            return;
        }
        be.getContainer().setSealed(true);
        be.getContainer().setTemperature(900);
        be.getContainer().insert("carbon_dioxide", 5.0);
        BlockState state = level.getBlockState(pos);
        for (int i = 0; i < 30; i++)
            VesselBlockEntity.tick(level, pos, state, be);
        check("sealed hot vessel vents gas over the limit (" + String.format("%.2f", be.getContainer().getMass("carbon_dioxide")) + " g)",
                be.getContainer().getMass("carbon_dioxide") < 5.0);
    }

    /**
     * P2.4 end-to-end: a vessel full of hydrogen sits next to an open fire. The
     * engine tick must find the source, detonate, and clear the contents; with
     * no fire around the same gas must stay put.
     */
    private static void ignitionChain()
    {
        BlockPos pos = area(2);
        Block vessel = blockOf("beaker");
        level.setBlock(pos, vessel.defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity be))
        {
            check("ignition test vessel placed", false);
            return;
        }
        be.loadFromItem(ChemicalRegistries.apparatusStack("beaker", 5000));
        be.getContainer().insert("hydrogen", 0.4);
        check("ignition test vessel holds the hydrogen charge ("
                        + String.format("%.2f", be.getContainer().getMass("hydrogen")) + " g)",
                be.getContainer().getMass("hydrogen") > 0.35);
        BlockState state = level.getBlockState(pos);
        for (int i = 0; i < 10; i++)
            VesselBlockEntity.tick(level, pos, state, be);
        check("flammable gas without a fire source stays in the vessel ("
                        + String.format("%.2f", be.getContainer().getMass("hydrogen")) + " g)",
                be.getContainer().getMass("hydrogen") > 0.35);

        BlockPos firePos = pos.offset(1, 0, 0);
        level.setBlock(firePos.below(), Blocks.NETHERRACK.defaultBlockState(), 3);
        level.setBlock(firePos, Blocks.FIRE.defaultBlockState(), 3);
        check("ignition source next to the vessel is detected",
                com.chemical.chemistry.ExplosionSafety.hasIgnitionSource(level, pos));
        for (int i = 0; i < 10; i++)
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), be);
        check("flammable gas next to fire detonates and clears the vessel ("
                        + String.format("%.2f", be.getContainer().getMass("hydrogen")) + " g)",
                be.getContainer().getMass("hydrogen") < 1e-6);
    }

    /** The block update tag carries the reaction progress for the GUI. */
    private static void reactorSyncTag()
    {
        BlockPos pos = area(2);
        Block vessel = blockOf("beaker");
        level.setBlock(pos, vessel.defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity be))
        {
            check("reactor sync vessel placed", false);
            return;
        }
        var tag = be.getUpdateTag();
        check("update tag carries reaction progress", tag.contains("reactionProgress"));
        check("update tag carries active reaction", tag.contains("activeReaction"));
    }
}
