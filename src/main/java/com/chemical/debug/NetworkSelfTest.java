package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.block.PipeBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * Stage 1 acceptance: three vessels linked by pipes form one network, removing
 * a pipe splits it, an idle network is not ticked and an active tick stays
 * inside the 2 ms budget.
 */
public final class NetworkSelfTest
{
    private static int FAILURES;
    private static ServerLevel level;
    private static BlockPos origin;

    private NetworkSelfTest()
    {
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

    public static int run(ServerLevel serverLevel)
    {
        ChemicalMod.LOGGER.info("=== Chemical apparatus network tests ===");
        try
        {
            level = serverLevel;
            origin = new BlockPos(0, 250, 0);
            portMating();
            chainAndSplit();
            idleNetwork();
            activeTickBudget();
        }
        catch (RuntimeException e)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] network test threw", e);
        }
        ChemicalMod.LOGGER.info("=== network tests done, {} failure(s) ===", FAILURES);
        return FAILURES;
    }

    private static void portMating()
    {
        var t = com.chemical.apparatus.PortType.class;
        check("ground joint mates with a ground joint",
                com.chemical.apparatus.PortType.canMate(
                        com.chemical.apparatus.PortType.GROUND_JOINT, com.chemical.apparatus.PortType.GROUND_JOINT));
        check("thermometer fits a ground joint",
                com.chemical.apparatus.PortType.canMate(
                        com.chemical.apparatus.PortType.THERMOMETER, com.chemical.apparatus.PortType.GROUND_JOINT));
        check("flange does not mate with a ground joint",
                !com.chemical.apparatus.PortType.canMate(
                        com.chemical.apparatus.PortType.FLANGE, com.chemical.apparatus.PortType.GROUND_JOINT));

        BlockPos base = clearArea(6);
        Block vessel = blockOf("beaker");
        level.setBlock(base, vessel.defaultBlockState(), 3);
        if (!(level.getBlockEntity(base) instanceof VesselBlockEntity be))
        {
            check("port test vessel placed", false);
            return;
        }
        com.chemical.apparatus.PortRegistry.register("test_flange_piece",
                com.chemical.apparatus.PortType.FLANGE);
        be.addAttachment("test_flange_piece");
        be.getContainer().setSealed(true);
        be.setChanged();
        check("mismatched joint reports LEAK", be.getPortSeal() == com.chemical.apparatus.SealState.LEAK);
        VesselBlockEntity.tick(level, base, level.getBlockState(base), be);
        check("leaking joint is treated as unsealed", !be.getContainer().isSealed());

        be.detachLast();
        be.addAttachment("liebig_condenser");
        be.getContainer().setSealed(true);
        be.setChanged();
        VesselBlockEntity.tick(level, base, level.getBlockState(base), be);
        check("matched joint is sealed",
                be.getPortSeal() == com.chemical.apparatus.SealState.SEALED && be.getContainer().isSealed());
    }

    private static void chainAndSplit()
    {
        BlockPos base = clearArea(12);
        Block vessel = blockOf("beaker");
        Block pipe = blockOf("connecting_tube");
        BlockPos v0 = base;
        BlockPos p1 = base.offset(1, 0, 0);
        BlockPos v2 = base.offset(2, 0, 0);
        BlockPos p3 = base.offset(3, 0, 0);
        BlockPos v4 = base.offset(4, 0, 0);

        level.setBlock(v0, vessel.defaultBlockState(), 3);
        level.setBlock(p1, pipe.defaultBlockState(), 3);
        level.setBlock(v2, vessel.defaultBlockState(), 3);
        level.setBlock(p3, pipe.defaultBlockState(), 3);
        level.setBlock(v4, vessel.defaultBlockState(), 3);
        PipeBlock.refreshConnections(level, p1);
        PipeBlock.refreshConnections(level, p3);

        NetworkScheduler.resetForTests(level);
        NetworkScheduler.invalidate(level, v0);
        NetworkScheduler.tick(level);
        ApparatusNetwork net = NetworkScheduler.networkAt(level, v0);
        check("three vessels + pipes form one network (" + (net == null ? "none" : net.nodeCount() + " nodes") + ")",
                net != null && net.nodeCount() == 3 && net.edgeCount() >= 4);

        // remove the second pipe -> the chain splits
        level.setBlock(p3, Blocks.AIR.defaultBlockState(), 3);
        NetworkScheduler.invalidate(level, p3);
        NetworkScheduler.tick(level);
        ApparatusNetwork left = NetworkScheduler.networkAt(level, v0);
        ApparatusNetwork right = NetworkScheduler.networkAt(level, v4);
        check("removing a pipe splits the network (" + (left == null ? 0 : left.nodeCount()) + " / "
                        + (right == null ? 0 : right.nodeCount()) + ")",
                left != null && right != null && left.nodeCount() == 2 && right.nodeCount() == 1
                        && !left.sameNodes(right));
    }

    private static void idleNetwork()
    {
        BlockPos base = clearArea(8);
        Block vessel = blockOf("beaker");
        Block pipe = blockOf("connecting_tube");
        level.setBlock(base, vessel.defaultBlockState(), 3);
        level.setBlock(base.offset(1, 0, 0), pipe.defaultBlockState(), 3);
        level.setBlock(base.offset(2, 0, 0), vessel.defaultBlockState(), 3);
        PipeBlock.refreshConnections(level, base.offset(1, 0, 0));

        NetworkScheduler.resetForTests(level);
        NetworkScheduler.invalidate(level, base);
        NetworkScheduler.tick(level);
        ApparatusNetwork net = NetworkScheduler.networkAt(level, base);
        int before = net == null ? -1 : net.tickCount();
        NetworkScheduler.tick(level);
        check("empty idle network is not ticked", net != null && !net.active() && net.tickCount() == before);
    }

    private static void activeTickBudget()
    {
        BlockPos base = clearArea(8);
        Block vessel = blockOf("beaker");
        Block pipe = blockOf("connecting_tube");
        level.setBlock(base, vessel.defaultBlockState(), 3);
        level.setBlock(base.offset(1, 0, 0), pipe.defaultBlockState(), 3);
        level.setBlock(base.offset(2, 0, 0), vessel.defaultBlockState(), 3);
        PipeBlock.refreshConnections(level, base.offset(1, 0, 0));
        if (level.getBlockEntity(base) instanceof VesselBlockEntity be)
            be.getContainer().insert("water", 100.0);

        NetworkScheduler.resetForTests(level);
        NetworkScheduler.invalidate(level, base);
        NetworkScheduler.tick(level);
        ApparatusNetwork net = NetworkScheduler.networkAt(level, base);
        check("network with contents is active", net != null && net.active());
        long worst = 0;
        for (int i = 0; i < 100; i++)
        {
            long start = System.nanoTime();
            NetworkScheduler.tick(level);
            worst = Math.max(worst, System.nanoTime() - start);
        }
        ChemicalMod.LOGGER.info("[PERF] network tick: worst {} us (budget 2000 us)", worst / 1000);
        check("network tick stays inside the budget (" + worst / 1000 + " us)", worst < 2_000_000);
    }

    // ---------------------------------------------------------------- helpers --

    private static BlockPos clearArea(int width)
    {
        for (int x = -1; x <= width + 1; x++)
            for (int y = -1; y <= 2; y++)
                for (int z = -1; z <= 1; z++)
                    level.setBlock(origin.offset(x, y, z), Blocks.AIR.defaultBlockState(), 3);
        BlockPos base = origin;
        origin = origin.offset(0, 0, 6);
        return base;
    }

    private static Block blockOf(String apparatusId)
    {
        Item item = ChemicalRegistries.apparatusItem(apparatusId);
        if (!(item instanceof BlockItem blockItem))
            throw new IllegalStateException("not a block: " + apparatusId);
        return blockItem.getBlock();
    }
}
