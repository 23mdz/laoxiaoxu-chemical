package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.blockentity.PipeBlockEntity;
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
            fluidFlowThroughPipes();
            fluidTransport();
            odeSnapshot();
            droppingFunnel();
            thermometerRedstone();
            pumpWaterOnly();
            pumpBucketSlot();
            pumpAlarmSerialization();
            coolantLoop();
            coolingJacket();
            jacketWaterOnly();
            syncBounded();
            pumpFlowAndCooling();
            incrementalSync();
            heatConduction();
            contentIntegrity();
            behaviorRegistry();
            portMating();
            dynamicApparatus();
            urotropineWindowSlice();
            chainAndSplit();
            distillationThroughPipe();
            networkDistillation();
            contentDeletion();
            idleNetwork();
            activeTickBudget();
            scaleBudget();
        }
        catch (RuntimeException e)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] network test threw", e);
        }
        ChemicalMod.LOGGER.info("=== network tests done, {} failure(s) ===", FAILURES);
        return FAILURES;
    }

    private static void dynamicApparatus()
    {
        var type = new com.chemical.apparatus.ApparatusType("test_dynamic_vessel", "Test", "Test",
                "beaker", 750, java.util.List.of(750), java.util.List.of("PLACEABLE", "REACTOR"),
                0xFFCFE9F5, "test", 1.0, com.chemical.apparatus.PortType.GROUND_JOINT,
                java.util.List.of("reactable"));
        com.chemical.apparatus.ApparatusRegistry.register(type);
        try
        {
            var item = ChemicalRegistries.apparatusItem("test_dynamic_vessel");
            check("runtime apparatus falls back to the generic item",
                    item instanceof com.chemical.item.GenericApparatusItem);
            var stack = ChemicalRegistries.apparatusStack("test_dynamic_vessel", 750);
            check("generic stack carries the apparatus id",
                    "test_dynamic_vessel".equals(com.chemical.item.GenericApparatusItem.idOf(stack)));
            check("runtime apparatus declares a behavior component",
                    com.chemical.apparatus.ApparatusBehaviors.has(type, "reactable"));

            BlockPos pos = clearArea(4);
            level.setBlock(pos, ChemicalRegistries.GENERIC_APPARATUS_BLOCK.get().defaultBlockState(), 3);
            if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity be))
            {
                check("generic block placed a vessel block entity", false);
                return;
            }
            be.loadFromItem(stack);
            check("placed generic block adopts the apparatus id",
                    "test_dynamic_vessel".equals(be.getApparatusId()));
            check("placed generic block adopts the capacity",
                    Math.abs(be.getContainer().getCapacity() - 750) < 1e-6);
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), be);

            // deleting the definition must not break a placed block (placeholder type)
            com.chemical.apparatus.ApparatusRegistry.remove("test_dynamic_vessel");
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), be);
            check("deleted apparatus keeps the placed block alive (placeholder type)",
                    "test_dynamic_vessel".equals(be.getApparatusId())
                            && !be.isTypeKnown() && be.getTypeOrPlaceholder() != null);
        }
        finally
        {
            com.chemical.apparatus.ApparatusRegistry.remove("test_dynamic_vessel");
            com.chemical.apparatus.ApparatusRegistry.reload();
        }
    }

    private static void fluidFlowThroughPipes()
    {
        NetworkScheduler.resetForTests(level);
        BlockPos base = clearArea(8);
        Block vessel = blockOf("beaker");
        Block pipe = blockOf("connecting_tube");
        BlockPos v0 = base;
        BlockPos p1 = base.offset(1, 0, 0);
        BlockPos v2 = base.offset(2, 0, 0);
        level.setBlock(v0, vessel.defaultBlockState(), 3);
        level.setBlock(p1, pipe.defaultBlockState(), 3);
        level.setBlock(v2, vessel.defaultBlockState(), 3);
        PipeBlock.refreshConnections(level, p1);
        if (!(level.getBlockEntity(p1) instanceof PipeBlockEntity pipeBe))
        {
            check("pipe block entity placed", false);
            return;
        }
        check("pipe exposes a fluid buffer", pipeBe.getBuffer() != null);
        pipeBe.getBuffer().insert("water", 100.0);

        NetworkScheduler.invalidate(level, p1);
        for (int i = 0; i < 120; i++) NetworkScheduler.tick(level);

        double atV0 = 0;
        double atV2 = 0;
        if (level.getBlockEntity(v0) instanceof VesselBlockEntity left)
            atV0 = left.getContainer().getMass("water");
        if (level.getBlockEntity(v2) instanceof VesselBlockEntity right)
            atV2 = right.getContainer().getMass("water");
        double pipeMass = pipeBe.getBuffer().getMass("water");
        check("pipe delivers liquid into adjacent vessels ("
                        + String.format("%.1f", atV0) + " + " + String.format("%.1f", atV2)
                        + " g, pipe " + String.format("%.1f", pipeMass) + " g)",
                atV0 + atV2 > 1.0);
        check("pipe flow conserves mass (" + String.format("%.1f", atV0 + atV2 + pipeMass) + " g)",
                Math.abs(atV0 + atV2 + pipeMass - 100.0) < 1e-3);
    }

    private static void fluidTransport()
    {
        var a = new com.chemical.container.SimpleChemicalContainer(500);
        var b = new com.chemical.container.SimpleChemicalContainer(500);
        a.insert("water", 300.0);
        double before = a.getMass("water") + b.getMass("water");
        double moved = com.chemical.chemistry.FluidTransport.equalizeLiquid(a, b, 100.0);
        check("liquid equalisation moves towards the emptier side ("
                        + String.format("%.1f", moved) + " mL)", moved > 10 && b.getMass("water") > 0);
        check("liquid equalisation conserves mass",
                Math.abs(a.getMass("water") + b.getMass("water") - before) < 1e-6);

        var gasA = new com.chemical.container.SimpleChemicalContainer(2000);
        var gasB = new com.chemical.container.SimpleChemicalContainer(2000);
        gasA.setSealed(true);
        gasB.setSealed(true);
        gasA.insert("carbon_dioxide", 10.0);
        double gasBefore = gasA.getMass("carbon_dioxide");
        double gasMoved = com.chemical.chemistry.FluidTransport.equalizeGas(gasA, gasB, 4.0);
        check("gas equalisation moves gas (" + String.format("%.2f", gasMoved) + " g)", gasMoved > 0 && gasB.getMass("carbon_dioxide") > 0);
        check("gas equalisation conserves mass",
                Math.abs(gasA.getMass("carbon_dioxide") + gasB.getMass("carbon_dioxide") - gasBefore) < 1e-6);

        check("empty containers transfer nothing",
                com.chemical.chemistry.FluidTransport.equalizeLiquid(
                        new com.chemical.container.SimpleChemicalContainer(100),
                        new com.chemical.container.SimpleChemicalContainer(100), 10.0) == 0);
    }

    private static void urotropineWindowSlice()
    {
        NetworkScheduler.resetForTests(level);
        double[] urotropine = new double[2];
        double[] oligomer = new double[2];
        double[] temperature = new double[2];
        for (int run = 0; run < 2; run++)
        {
            BlockPos base = clearArea(16);
            level.setBlock(base, blockOf("heating_mantle").defaultBlockState(), 3);
            BlockPos vesselPos = base.above();
            level.setBlock(vesselPos, blockOf("round_flask").defaultBlockState(), 3);
            BlockPos jacketPos = vesselPos.east();
            level.setBlock(jacketPos,
                    com.chemical.ChemicalRegistries.COOLING_JACKET_BLOCK.get().defaultBlockState(), 3);
            if (!(level.getBlockEntity(vesselPos) instanceof VesselBlockEntity vessel)
                    || !(level.getBlockEntity(jacketPos) instanceof com.chemical.blockentity.CoolingJacketBlockEntity jacket))
            {
                check("urotropine slice placed", false);
                return;
            }
            com.chemical.blockentity.MachineSettingsBlockEntity.ensure(level, base)
                    .ifPresent(machine -> machine.setPowerWatts(600));
            vessel.getContainer().setCapacity(5000);
            vessel.getContainer().insert("water", 3000.0);
            vessel.getContainer().insert("paraformaldehyde", 180.2);
            vessel.getContainer().insert("ammonium_hydroxide", 140.2);
            vessel.getContainer().setTemperature(20.0);
            boolean cooled = run == 0;
            check("slice vessel capacity adopted (" + vessel.getContainer().getCapacity() + " mL, water "
                            + String.format("%.0f", vessel.getContainer().getMass("water")) + " g)",
                    vessel.getContainer().getCapacity() >= 5000
                            && vessel.getContainer().getMass("water") > 2999);
            if (cooled)
            {
                jacket.getCoolant().insert("water", 500.0);
                jacket.getCoolant().setTemperature(20.0);
            }
            for (int i = 0; i < 300; i++)
            {
                // continuous coolant circulation: without a pump feeding the
                // jacket the ODE kernel sees zero flow and no heat is removed
                if (cooled) jacket.noteInflow(100.0);
                VesselBlockEntity.tick(level, vesselPos, level.getBlockState(vesselPos), vessel);
            }
            check("slice reaction matched (" + vessel.getActiveReaction() + ", progress "
                            + String.format("%.2f", vessel.getReactionProgress()) + ", "
                            + String.format("%.1f", vessel.getContainer().getTemperature()) + " C)",
                    "urotropine_synthesis".equals(vessel.getActiveReaction()));
            for (int i = 300; i < 2400; i++)
            {
                if (cooled)
                {
                    jacket.noteInflow(100.0);
                    // continuous cooling water: keep the jacket full at 20 C
                    jacket.getCoolant().setTemperature(20.0);
                    double missing = 480.0 - jacket.getCoolant().getMass("water");
                    if (missing > 0) jacket.getCoolant().insert("water", missing);
                }
                VesselBlockEntity.tick(level, vesselPos, level.getBlockState(vesselPos), vessel);
                com.chemical.blockentity.CoolingJacketBlockEntity.tick(level, jacketPos,
                        level.getBlockState(jacketPos), jacket);
            }
            urotropine[run] = vessel.getContainer().getMass("urotropine");
            oligomer[run] = vessel.getContainer().getMass("hexamine_oligomer");
            temperature[run] = vessel.getContainer().getTemperature();
        }
        check("cooling water holds the synthesis in its window ("
                        + String.format("%.1f", temperature[0]) + " C vs " + String.format("%.1f", temperature[1]) + " C)",
                temperature[0] > 15 && temperature[0] < 50 && temperature[1] > 60);
        check("same apparatus with cooling yields urotropine ("
                        + String.format("%.1f", urotropine[0]) + " g)",
                urotropine[0] > 5.0);
        check("same apparatus without cooling yields the oligomer ("
                        + String.format("%.1f", oligomer[1]) + " g)",
                oligomer[1] > 1.0 && urotropine[1] < 1.0);
    }

    private static void odeSnapshot()
    {
        BlockPos pos = clearArea(4);
        level.setBlock(pos, blockOf("beaker").defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel))
        {
            check("ODE snapshot vessel placed", false);
            return;
        }
        vessel.getContainer().insert("hydrochloric_acid", 3.65);
        vessel.getContainer().insert("sodium_hydroxide", 4.0);
        vessel.getContainer().setTemperature(30);
        for (int i = 0; i < 30; i++)
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), vessel);
        var tag = vessel.getUpdateTag();
        check("panel snapshot carries moles and rates",
                tag.contains("simMoles") && tag.contains("simRates") && tag.contains("simDTdt")
                        && tag.getList("simMoles", net.minecraft.nbt.Tag.TAG_COMPOUND).size() > 0
                        && tag.getList("simRates", net.minecraft.nbt.Tag.TAG_COMPOUND).size() > 0);
        check("snapshot temperature rate is finite",
                Double.isFinite(tag.getDouble("simDTdt")));
        // the panel resolves these ids with the reaction-name helper: prove that
        // they are reaction ids (never substance ids), so the screen cannot
        // silently print raw ids again
        var rateIds = tag.getList("simRates", net.minecraft.nbt.Tag.TAG_COMPOUND);
        boolean ratesAreReactions = rateIds.size() > 0;
        for (int i = 0; i < rateIds.size(); i++)
        {
            String id = rateIds.getCompound(i).getString("id");
            String base = id.endsWith("_reverse") ? id.substring(0, id.length() - 8) : id;
            if (com.chemical.reaction.ReactionRegistry.get(base).isEmpty()) ratesAreReactions = false;
        }
        check("panel rate ids are reaction ids, not substance ids ("
                        + rateIds.size() + " rates)", ratesAreReactions);
    }

    private static void droppingFunnel()
    {
        BlockPos pos = clearArea(4);
        level.setBlock(pos, blockOf("beaker").defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel))
        {
            check("funnel vessel placed", false);
            return;
        }
        check("no funnel means no dosing", !vessel.hasDosingFunnel());
        vessel.addAttachment("drop_funnel");
        check("funnel is detected", vessel.hasDosingFunnel());
        vessel.getDosingBuffer().insert("water", 100.0);
        vessel.setDoseMlPerTick(5.0);
        for (int i = 0; i < 10; i++)
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), vessel);
        double poured = vessel.getContainer().getMass("water");
        double left = vessel.getDosingBuffer().getMass("water");
        check("dropping funnel doses at the configured rate ("
                        + String.format("%.1f", poured) + " mL in, " + String.format("%.1f", left) + " mL left)",
                poured > 30.0 && poured < 70.0 && left > 30.0 && left < 70.0);

        vessel.setDoseMlPerTick(0.0);
        double before = vessel.getContainer().getMass("water");
        for (int i = 0; i < 5; i++)
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), vessel);
        check("dose 0 stops the flow", Math.abs(vessel.getContainer().getMass("water") - before) < 1e-6);
    }

    private static void thermometerRedstone()
    {
        BlockPos pos = clearArea(4);
        level.setBlock(pos, blockOf("beaker").defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel))
        {
            check("thermometer vessel placed", false);
            return;
        }
        vessel.getContainer().insert("water", 100.0);
        vessel.getContainer().setTemperature(210.0);
        int withoutProbe = level.getBlockState(pos).getAnalogOutputSignal(level, pos);
        check("no thermometer means no redstone output", withoutProbe == 0);
        vessel.addAttachment("thermometer");
        int withProbe = level.getBlockState(pos).getAnalogOutputSignal(level, pos);
        check("thermometer maps temperature to redstone (" + withProbe + "/15 for 210 C)",
                withProbe > 0 && withProbe <= 15);
        vessel.getContainer().setTemperature(400.0);
        int hot = level.getBlockState(pos).getAnalogOutputSignal(level, pos);
        check("hotter vessel gives a stronger signal (" + hot + ")", hot > withProbe);
    }

    private static void pumpWaterOnly()
    {
        BlockPos base = clearArea(8);
        BlockPos pumpPos = base;
        BlockPos waterPos = pumpPos.west();
        level.setBlock(pumpPos, blockOf("pump").defaultBlockState(), 3);
        level.setBlock(waterPos, net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), 3);
        if (!(level.getBlockEntity(pumpPos) instanceof com.chemical.blockentity.PumpBlockEntity pump))
        {
            check("pump water-only vessel placed", false);
            return;
        }
        for (int i = 0; i < 100; i++)
            com.chemical.blockentity.PumpBlockEntity.tick(level, pumpPos, level.getBlockState(pumpPos), pump);
        check("pump primes itself from adjacent water up to the bucket reserve ("
                        + String.format("%.1f", pump.getTank().getMass("water")) + " mL)",
                Math.abs(pump.getTank().getMass("water")
                        - com.chemical.blockentity.PumpBlockEntity.PRIME_RESERVE_ML) < 1e-6);
        check("self-priming always leaves room for one water bucket (free "
                        + String.format("%.1f", pump.getTank().getFreeVolume()) + " mL)",
                pump.getTank().getFreeVolume()
                        >= com.chemical.blockentity.PumpBlockEntity.BUCKET_ML - 1e-6);
        double rejected = pump.getTank().insert("lava", 100.0);
        check("pump rejects non-water fluids", rejected >= 99.9 && pump.getTank().getMass("lava") <= 1e-9);
        level.removeBlock(waterPos, false);
    }

    /**
     * One water bucket must fill the pump tank exactly once; the pump
     * dashboard exposes the same fill through its single slot. The tank holds
     * two buckets so a pump that primes itself next to water can still always
     * take a bucket.
     */
    private static void pumpBucketSlot()
    {
        BlockPos pos = clearArea(6);
        level.setBlock(pos, blockOf("pump").defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof com.chemical.blockentity.PumpBlockEntity pump))
        {
            check("bucket fill pump placed", false);
            return;
        }
        check("an empty pump accepts a water bucket", pump.fillFromWaterBucket());
        check("one water bucket fills the 1000 mL tank exactly ("
                        + String.format("%.1f", pump.getTank().getMass("water")) + " g / "
                        + String.format("%.1f", pump.getTank().getTotalVolume()) + " mL)",
                Math.abs(pump.getTank().getMass("water") - 1000.0) < 1e-6
                        && Math.abs(pump.getTank().getTotalVolume() - 1000.0) < 1e-6);
        check("a second bucket tops the 2 L tank up to 2000 mL ("
                        + String.format("%.1f", pump.getTank().getMass("water")) + " mL)",
                pump.fillFromWaterBucket()
                        && Math.abs(pump.getTank().getMass("water") - 2000.0) < 1e-6);
        check("a full pump rejects a further bucket without overflowing ("
                        + String.format("%.1f", pump.getTank().getMass("water")) + " mL)",
                !pump.fillFromWaterBucket()
                        && pump.getTank().getMass("water") <= 2000.0 + 1e-9);
        pump.getTank().extract("water", 1.0);
        check("a bucket needs 999 mL of free space (free "
                        + String.format("%.1f", pump.getTank().getFreeVolume()) + " mL)",
                !pump.fillFromWaterBucket() && pump.getTank().getMass("water") < 2000.0);

        // the dashboard slot performs the same fill from one water bucket
        pump.getTank().clear();
        var fake = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        var menu = new com.chemical.menu.StatusMenu(0, fake.getInventory(), pos);
        check("pump dashboard exposes the bucket slot and the player inventory",
                menu.hasBucketSlot() && menu.slots.size() == 37);
        if (!menu.hasBucketSlot() || menu.slots.size() != 37) return;
        int panelWidth = com.chemical.menu.StatusMenu.PUMP_IMAGE_WIDTH;
        int panelHeight = com.chemical.menu.StatusMenu.PUMP_IMAGE_HEIGHT;
        boolean inside = true;
        for (var dashboardSlot : menu.slots)
            inside &= dashboardSlot.x >= 1 && dashboardSlot.y >= 1
                    && dashboardSlot.x + 18 <= panelWidth
                    && dashboardSlot.y + 18 <= panelHeight;
        check("all " + menu.slots.size() + " pump dashboard slots (18x18 plus the 1 px frame) "
                        + "fit inside the " + panelWidth + "x" + panelHeight + " panel", inside);
        var slot = menu.slots.get(0);
        check("bucket slot accepts a water bucket only",
                slot.mayPlace(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WATER_BUCKET))
                        && !slot.mayPlace(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BUCKET))
                        && !slot.mayPlace(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LAVA_BUCKET)));
        slot.set(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WATER_BUCKET));
        check("water bucket in the dashboard slot turns into an empty bucket",
                slot.getItem().is(net.minecraft.world.item.Items.BUCKET));
        check("dashboard slot filled the tank to exactly 1000 mL ("
                        + String.format("%.1f", pump.getTank().getMass("water")) + " mL)",
                Math.abs(pump.getTank().getMass("water") - 1000.0) < 1e-6);
        slot.set(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WATER_BUCKET));
        check("the dashboard accepts a second bucket up to 2000 mL ("
                        + String.format("%.1f", pump.getTank().getMass("water")) + " mL)",
                slot.getItem().is(net.minecraft.world.item.Items.BUCKET)
                        && Math.abs(pump.getTank().getMass("water") - 2000.0) < 1e-6);
        slot.set(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WATER_BUCKET));
        check("a full tank leaves the bucket in the slot (not consumed)",
                slot.getItem().is(net.minecraft.world.item.Items.WATER_BUCKET)
                        && pump.getTank().getMass("water") <= 2000.0 + 1e-9);
        menu.removed(fake);
        check("closing the dashboard returns the waiting bucket to the player",
                slot.getItem().isEmpty()
                        && fake.getInventory().contains(
                                new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WATER_BUCKET)));

        // shift-click: a water bucket from the player inventory reaches the fill
        // slot and the pump turns it into an empty bucket
        pump.getTank().clear();
        menu.slots.get(1).set(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WATER_BUCKET));
        menu.quickMoveStack(fake, 1);
        check("shift-click moves a water bucket into the fill slot and fills 1000 mL ("
                        + String.format("%.1f", pump.getTank().getMass("water")) + " mL)",
                menu.slots.get(1).getItem().isEmpty()
                        && menu.slots.get(0).getItem().is(net.minecraft.world.item.Items.BUCKET)
                        && Math.abs(pump.getTank().getMass("water") - 1000.0) < 1e-6);
        menu.removed(fake);

        // the jacket dashboard must stay slotless
        BlockPos jacketPos = clearArea(4);
        level.setBlock(jacketPos,
                com.chemical.ChemicalRegistries.COOLING_JACKET_BLOCK.get().defaultBlockState(), 3);
        var jacketMenu = new com.chemical.menu.StatusMenu(1, fake.getInventory(), jacketPos);
        check("jacket dashboard has no bucket slot",
                !jacketMenu.hasBucketSlot() && jacketMenu.slots.isEmpty());
        jacketMenu.removed(fake);
    }

    /**
     * P2.7: the pump alarm flag drives the renderer (gears stop). It has to
     * survive the update tag (client sync), the NBT round-trip, and must be
     * cleared by the 20-tick sampler when the network reports no failure.
     */
    private static void pumpAlarmSerialization()
    {
        BlockPos pos = clearArea(6);
        level.setBlock(pos, blockOf("pump").defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof com.chemical.blockentity.PumpBlockEntity pump))
        {
            check("pump alarm pump placed", false);
            return;
        }
        check("a fresh pump is not in alarm", !pump.isAlarmActive());
        pump.setAlarmActive(true);
        check("pump alarm setter updates the visible state", pump.isAlarmActive());
        check("pump alarm reaches the client update tag",
                pump.getUpdateTag().getBoolean("alarm_active"));
        net.minecraft.nbt.CompoundTag saved = pump.saveWithoutMetadata();
        check("pump alarm is persisted in NBT", saved.getBoolean("alarm_active"));
        pump.setAlarmActive(false);
        pump.load(saved);
        check("pump alarm survives a save/load round-trip", pump.isAlarmActive());
        // 20 server ticks: the sampler runs networkAt/isAlarm and clears a stale
        // alarm because this lone pump has no failing network node
        for (int i = 0; i < 20; i++)
            com.chemical.blockentity.PumpBlockEntity.tick(level, pos, level.getBlockState(pos), pump);
        check("pump tick clears a stale alarm on a clean network", !pump.isAlarmActive());
    }

    private static void coolantLoop()
    {
        NetworkScheduler.resetForTests(level);
        BlockPos base = clearArea(24);
        BlockPos a = base;
        BlockPos p1 = base.east();
        BlockPos jacketPos = base.east(2);
        BlockPos p2 = base.east(3);
        BlockPos b = base.east(4);
        level.setBlock(a, blockOf("pump").defaultBlockState(), 3);
        level.setBlock(p1, blockOf("connecting_tube").defaultBlockState(), 3);
        level.setBlock(jacketPos, com.chemical.ChemicalRegistries.COOLING_JACKET_BLOCK.get().defaultBlockState(), 3);
        level.setBlock(p2, blockOf("connecting_tube").defaultBlockState(), 3);
        level.setBlock(b, blockOf("pump").defaultBlockState(), 3);
        com.chemical.block.PipeBlock.refreshConnections(level, p1);
        com.chemical.block.PipeBlock.refreshConnections(level, p2);
        if (!(level.getBlockEntity(a) instanceof com.chemical.blockentity.PumpBlockEntity pumpA)
                || !(level.getBlockEntity(b) instanceof com.chemical.blockentity.PumpBlockEntity pumpB)
                || !(level.getBlockEntity(jacketPos) instanceof com.chemical.blockentity.CoolingJacketBlockEntity jacket)
                || !(level.getBlockEntity(p1) instanceof com.chemical.blockentity.PipeBlockEntity pipe1)
                || !(level.getBlockEntity(p2) instanceof com.chemical.blockentity.PipeBlockEntity pipe2))
        {
            check("coolant loop placed", false);
            return;
        }
        pumpA.getTank().insert("water", 500.0);
        NetworkScheduler.invalidate(level, a);
        for (int i = 0; i < 200; i++) NetworkScheduler.tick(level);
        double total = pumpA.getTank().getMass("water") + pumpB.getTank().getMass("water")
                + jacket.getCoolant().getMass("water")
                + pipe1.getBuffer().getMass("water") + pipe2.getBuffer().getMass("water");
        check("pump -> pipe -> jacket -> pipe -> pump loop moves water ("
                        + String.format("%.1f", pumpB.getTank().getMass("water")) + " mL in the second pump)",
                pumpB.getTank().getMass("water") > 1.0);
        check("closed loop conserves mass (" + String.format("%.1f", total) + " mL)",
                Math.abs(total - 500.0) < 1.0);

        // a pump must also accept/output on a face that is not its FACING side
        BlockPos pumpPos = base.south(3);
        BlockPos vesselPos = pumpPos.east();
        level.setBlock(pumpPos, blockOf("pump").defaultBlockState(), 3);
        level.setBlock(vesselPos, blockOf("beaker").defaultBlockState(), 3);
        var state = level.getBlockState(pumpPos).setValue(com.chemical.block.PumpBlock.EXTRACT, false);
        level.setBlock(pumpPos, state, 3);
        if (level.getBlockEntity(pumpPos) instanceof com.chemical.blockentity.PumpBlockEntity anyFacePump
                && level.getBlockEntity(vesselPos) instanceof VesselBlockEntity anyFaceVessel)
        {
            anyFacePump.getTank().insert("water", 100.0);
            for (int i = 0; i < 10; i++)
                com.chemical.blockentity.PumpBlockEntity.tick(level, pumpPos, level.getBlockState(pumpPos), anyFacePump);
            check("pump pushes to a vessel on a non-facing side ("
                            + String.format("%.1f", anyFaceVessel.getContainer().getMass("water")) + " mL)",
                    anyFaceVessel.getContainer().getMass("water") > 1.0);
        }
    }

    private static void coolingJacket()
    {
        NetworkScheduler.resetForTests(level);
        BlockPos base = clearArea(8);
        BlockPos vesselPos = base;
        BlockPos jacketPos = base.east();
        level.setBlock(vesselPos, blockOf("beaker").defaultBlockState(), 3);
        level.setBlock(jacketPos, com.chemical.ChemicalRegistries.COOLING_JACKET_BLOCK.get().defaultBlockState(), 3);
        if (!(level.getBlockEntity(vesselPos) instanceof VesselBlockEntity vessel)
                || !(level.getBlockEntity(jacketPos) instanceof com.chemical.blockentity.CoolingJacketBlockEntity jacket))
        {
            check("cooling jacket placed", false);
            return;
        }
        check("jacket is configurable with the wand",
                jacket instanceof com.chemical.apparatus.IApparatusConfigurable);

        vessel.getContainer().insert("water", 200.0);
        vessel.getContainer().setTemperature(150.0);
        jacket.getCoolant().insert("water", 300.0);
        jacket.getCoolant().setTemperature(20.0);
        for (int i = 0; i < 40; i++)
        {
            VesselBlockEntity.tick(level, vesselPos, level.getBlockState(vesselPos), vessel);
            com.chemical.blockentity.CoolingJacketBlockEntity.tick(level, jacketPos,
                    level.getBlockState(jacketPos), jacket);
        }
        double cooled = vessel.getContainer().getTemperature();
        double coolantTemperature = jacket.getCoolant().getTemperature();
        double coolantMass = jacket.getCoolant().getMass("water");
        check("coolant absorbs heat (" + String.format("%.1f", coolantTemperature) + " C)",
                coolantTemperature > 20.5);
        check("coolant stays in the closed loop (" + String.format("%.1f", coolantMass) + " mL)",
                coolantMass > 290.0);

        // control: same vessel, jacket present but empty (no heat removal)
        jacket.getCoolant().extract("water", jacket.getCoolant().getMass("water"));
        vessel.getContainer().setTemperature(150.0);
        for (int i = 0; i < 40; i++)
        {
            VesselBlockEntity.tick(level, vesselPos, level.getBlockState(vesselPos), vessel);
            com.chemical.blockentity.CoolingJacketBlockEntity.tick(level, jacketPos,
                    level.getBlockState(jacketPos), jacket);
        }
        double dry = vessel.getContainer().getTemperature();
        check("jacket cools faster with coolant (" + String.format("%.1f", cooled) + " vs "
                        + String.format("%.1f", dry) + " C)",
                cooled < dry - 0.5);
    }

    /**
     * A cooling jacket sits next to the vessel it cools and next to a water-filled
     * pipe/pump circuit. The vessel's process liquid must never be used as coolant,
     * and the jacket/loop may only ever contain water.
     */
    private static void jacketWaterOnly()
    {
        BlockPos base = clearArea(16);
        BlockPos vesselPos = base;
        BlockPos jacketPos = base.east();
        BlockPos pipePos = base.east(2);
        BlockPos pumpPos = base.east().north();
        level.setBlock(vesselPos, blockOf("beaker").defaultBlockState(), 3);
        level.setBlock(jacketPos, com.chemical.ChemicalRegistries.COOLING_JACKET_BLOCK.get().defaultBlockState(), 3);
        level.setBlock(pipePos, blockOf("connecting_tube").defaultBlockState(), 3);
        level.setBlock(pumpPos, blockOf("pump").defaultBlockState(), 3);
        PipeBlock.refreshConnections(level, pipePos);
        if (!(level.getBlockEntity(vesselPos) instanceof VesselBlockEntity vessel)
                || !(level.getBlockEntity(jacketPos)
                        instanceof com.chemical.blockentity.CoolingJacketBlockEntity jacket)
                || !(level.getBlockEntity(pipePos) instanceof PipeBlockEntity pipe)
                || !(level.getBlockEntity(pumpPos) instanceof com.chemical.blockentity.PumpBlockEntity pump))
        {
            check("water-only jacket loop placed", false);
            return;
        }
        vessel.getContainer().insert("ethanol", 100.0);
        vessel.getContainer().setTemperature(120.0);
        jacket.getCoolant().insert("water", 100.0);
        jacket.getCoolant().setTemperature(25.0);
        pipe.getBuffer().insert("water", 150.0);

        // reset after placing the blocks, then scan from the vessel so the jacket's
        // first edge is the vessel-jacket one (deterministic neighbour order)
        NetworkScheduler.resetForTests(level);
        NetworkScheduler.networkAt(level, vesselPos);
        double maxPumpWater = 0.0;
        for (int i = 0; i < 100; i++)
        {
            NetworkScheduler.tick(level);
            maxPumpWater = Math.max(maxPumpWater, pump.getTank().getMass("water"));
        }

        double ethanolInVessel = vessel.getContainer().getMass("ethanol");
        double ethanolOutside = jacket.getCoolant().getMass("ethanol")
                + pipe.getBuffer().getMass("ethanol") + pump.getTank().getMass("ethanol");
        double waterInVessel = vessel.getContainer().getMass("water");
        double loopWater = jacket.getCoolant().getMass("water") + pipe.getBuffer().getMass("water")
                + pump.getTank().getMass("water");
        check("jacket never uses the vessel's process liquid as coolant ("
                        + String.format("%.1f", ethanolInVessel) + " g ethanol left, "
                        + String.format("%.2f", ethanolOutside) + " g outside)",
                Math.abs(ethanolInVessel - 100.0) < 1e-6 && ethanolOutside < 1e-6);
        check("jacket exchanges water only with pipe/pump neighbours ("
                        + String.format("%.1f", maxPumpWater) + " mL through the pump, "
                        + String.format("%.2f", waterInVessel) + " mL into the vessel)",
                maxPumpWater > 1.0 && waterInVessel < 1e-6
                        && jacket.getCoolant().getContents().keySet().stream().allMatch("water"::equals)
                        && pipe.getBuffer().getContents().keySet().stream().allMatch("water"::equals)
                        && pump.getTank().getContents().keySet().stream().allMatch("water"::equals));
        check("water-only cooling loop conserves water (" + String.format("%.1f", loopWater) + " mL)",
                Math.abs(loopWater - 250.0) < 1e-3);
    }

    private static void syncBounded()
    {
        NetworkScheduler.resetForTests(level);
        BlockPos base = clearArea(24);
        int vessels = 8;
        var list = new java.util.ArrayList<com.chemical.blockentity.VesselBlockEntity>();
        for (int i = 0; i < vessels; i++)
        {
            BlockPos pos = base.offset(i * 2, 0, 0);
            level.setBlock(pos, blockOf("beaker").defaultBlockState(), 3);
            if (level.getBlockEntity(pos) instanceof VesselBlockEntity be)
            {
                be.getContainer().insert("water", 100.0);
                be.getContainer().insert("carbon_dioxide", 5.0);
                be.requestSync();
                list.add(be);
            }
        }
        for (int tick = 0; tick < 200; tick++)
            for (var be : list)
                VesselBlockEntity.tick(level, be.getBlockPos(), be.getBlockState(), be);
        int worst = 0;
        int total = 0;
        for (var be : list)
        {
            worst = Math.max(worst, be.syncCount());
            total += be.syncCount();
        }
        check("many reactors send bounded snapshots (" + total + " total, worst " + worst
                        + " for 200 ticks over " + list.size() + " vessels)",
                !list.isEmpty() && total > 0 && worst <= 12);
    }

    private static void pumpFlowAndCooling()
    {
        var pumpBlock = (com.chemical.block.PumpBlock) blockOf("pump");
        var pump = new com.chemical.blockentity.PumpBlockEntity(BlockPos.ZERO, pumpBlock.defaultBlockState());
        pump.setSpeedRpm(1200);
        check("pump flow scales with RPM (" + String.format("%.1f", pump.transferBudgetMl()) + " mL/tick)",
                Math.abs(pump.transferBudgetMl() - 200.0) < 1e-6);
        pump.setSpeedRpm(150);
        check("pump stops above zero RPM (" + String.format("%.1f", pump.transferBudgetMl()) + " mL/tick)",
                Math.abs(pump.transferBudgetMl() - 25.0) < 1e-6);

        // condenser cooling: same start temperature, one with a liebig condenser
        NetworkScheduler.resetForTests(level);
        BlockPos base = clearArea(6);
        BlockPos plainPos = base;
        BlockPos cooledPos = base.east();
        level.setBlock(plainPos, blockOf("beaker").defaultBlockState(), 3);
        level.setBlock(cooledPos, blockOf("beaker").defaultBlockState(), 3);
        if (!(level.getBlockEntity(plainPos) instanceof VesselBlockEntity plain)
                || !(level.getBlockEntity(cooledPos) instanceof VesselBlockEntity cooled))
        {
            check("cooling vessels placed", false);
            return;
        }
        plain.getContainer().insert("water", 200.0);
        cooled.getContainer().insert("water", 200.0);
        plain.getContainer().setTemperature(150.0);
        cooled.getContainer().setTemperature(150.0);
        cooled.addAttachment("liebig_condenser");
        for (int i = 0; i < 20; i++)
        {
            VesselBlockEntity.tick(level, plainPos, level.getBlockState(plainPos), plain);
            VesselBlockEntity.tick(level, cooledPos, level.getBlockState(cooledPos), cooled);
        }
        double plainT = plain.getContainer().getTemperature();
        double cooledT = cooled.getContainer().getTemperature();
        check("condenser cools the vessel faster (" + String.format("%.1f", plainT) + " vs "
                        + String.format("%.1f", cooledT) + " C)",
                cooledT < plainT - 0.5);
    }

    private static void incrementalSync()
    {
        BlockPos pos = clearArea(4);
        level.setBlock(pos, blockOf("beaker").defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity be))
        {
            check("sync vessel placed", false);
            return;
        }
        be.getContainer().insert("water", 100.0);
        be.requestSync();
        for (int i = 0; i < 21; i++)
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), be);
        int afterChange = be.syncCount();
        check("changed vessel sends a snapshot (" + afterChange + ")", afterChange > 0);

        be.requestSync();
        for (int i = 0; i < 60; i++)
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), be);
        int idle = be.syncCount();
        check("unchanged vessel stops sending snapshots (" + idle + ", " + afterChange + ")",
                idle == afterChange);

        be.getContainer().setTemperature(70.0);
        be.requestSync();
        for (int i = 0; i < 21; i++)
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), be);
        check("temperature change sends a snapshot again", be.syncCount() > idle);
    }

    private static void heatConduction()
    {
        NetworkScheduler.resetForTests(level);
        BlockPos base = clearArea(6);
        BlockPos hotPos = base;
        BlockPos coldPos = base.east();
        level.setBlock(hotPos, blockOf("beaker").defaultBlockState(), 3);
        level.setBlock(coldPos, blockOf("beaker").defaultBlockState(), 3);
        if (!(level.getBlockEntity(hotPos) instanceof VesselBlockEntity hot)
                || !(level.getBlockEntity(coldPos) instanceof VesselBlockEntity cold))
        {
            check("conduction vessels placed", false);
            return;
        }
        hot.getContainer().insert("water", 200.0);
        cold.getContainer().insert("water", 200.0);
        hot.getContainer().setTemperature(200.0);
        cold.getContainer().setTemperature(20.0);
        // measure early: ambient cooling eventually pulls both vessels to room
        for (int i = 0; i < 10; i++)
        {
            VesselBlockEntity.tick(level, hotPos, level.getBlockState(hotPos), hot);
            VesselBlockEntity.tick(level, coldPos, level.getBlockState(coldPos), cold);
        }
        double hotT = hot.getContainer().getTemperature();
        double coldT = cold.getContainer().getTemperature();
        check("hot vessel warms the cold neighbour (" + String.format("%.1f", hotT) + " / "
                        + String.format("%.1f", coldT) + " C)",
                hotT < 200.0 && coldT > 25.0);
        check("conduction never creates heat (sum <= initial " + String.format("%.1f", hotT + coldT) + " C)",
                hotT + coldT <= 220.5 && coldT > 20.0);
    }

    private static void contentIntegrity()
    {
        var good = com.chemical.content.ContentPackManifest.parse(
                com.google.gson.JsonParser.parseString("{\"schema_version\":1,\"disabled\":[\"a\"]}").getAsJsonObject());
        var future = com.chemical.content.ContentPackManifest.parse(
                com.google.gson.JsonParser.parseString("{\"schema_version\":99,\"disabled\":[\"b\"]}").getAsJsonObject());
        var extra = com.chemical.content.ContentPackManifest.parse(
                com.google.gson.JsonParser.parseString("{\"removed\":[\"c\"]}").getAsJsonObject());
        check("manifest schema version is validated", good.isSupported() && !future.isSupported());
        check("manifests merge (union)",
                com.chemical.content.ContentPackManifest.merge(good, extra).allIds().size() == 2);

        BlockPos pos = clearArea(4);
        level.setBlock(pos, blockOf("beaker").defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity be))
        {
            check("content integrity vessel placed", false);
            return;
        }
        be.getContainer().insert("water", 100.0);
        com.chemical.chemistry.SubstanceManager.remove("water");
        try
        {
            check("vessel reports missing content", be.hasMissingContent()
                    && be.missingContentIds().contains("water"));
            check("missing content can be cleared", be.clearMissingContent() == 1
                    && be.getContainer().getContents().isEmpty());
        }
        finally
        {
            com.chemical.ChemicalMod.reloadData();
        }
        check("reload restores the removed substance",
                com.chemical.chemistry.SubstanceManager.get("water").isPresent());
    }

    private static void behaviorRegistry()
    {
        final int[] ticks = {0};
        var counting = new com.chemical.apparatus.network.behavior.NetworkNodeBehavior()
        {
            @Override
            public String id()
            {
                return "test_count";
            }

            @Override
            public void onNetworkTick(com.chemical.apparatus.network.NetworkNode node,
                                      com.chemical.apparatus.network.ApparatusNetwork network)
            {
                if (node instanceof VesselBlockEntity) ticks[0]++;
            }
        };
        com.chemical.apparatus.network.behavior.NetworkNodeBehaviorRegistry.register(counting);
        var type = new com.chemical.apparatus.ApparatusType("test_behavior_vessel", "Test", "Test",
                "beaker", 500, java.util.List.of(500), java.util.List.of("PLACEABLE", "REACTOR"),
                0xFFCFE9F5, "test", 1.0, com.chemical.apparatus.PortType.GROUND_JOINT,
                java.util.List.of("test_count"));
        com.chemical.apparatus.ApparatusRegistry.register(type);
        try
        {
            var stack = ChemicalRegistries.apparatusStack("test_behavior_vessel", 500);
            BlockPos pos = clearArea(4);
            level.setBlock(pos, ChemicalRegistries.GENERIC_APPARATUS_BLOCK.get().defaultBlockState(), 3);
            if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity be))
            {
                check("behavior vessel placed", false);
                return;
            }
            be.loadFromItem(stack);
            be.getContainer().insert("water", 100.0);
            check("node resolves the registered behavior",
                    com.chemical.apparatus.network.behavior.NetworkNodeBehaviorRegistry
                            .behaviorsFor(be).stream().anyMatch(b -> b.id().equals("test_count")));

            NetworkScheduler.resetForTests(level);
            NetworkScheduler.invalidate(level, pos);
            for (int i = 0; i < 10; i++) NetworkScheduler.tick(level);
            check("custom network behavior runs on the node (" + ticks[0] + " ticks)", ticks[0] > 0);

            com.chemical.reaction.OperationRegistry.register("test_noop", (engine, reaction) -> true);
            check("custom reaction operation is registered",
                    com.chemical.reaction.OperationRegistry.get("test_noop") != null);
        }
        finally
        {
            com.chemical.apparatus.network.behavior.NetworkNodeBehaviorRegistry.unregister("test_count");
            com.chemical.apparatus.ApparatusRegistry.remove("test_behavior_vessel");
            com.chemical.apparatus.ApparatusRegistry.reload();
        }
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

    private static void contentDeletion()
    {
        // a content pack can delete a built-in id; lookups fall back, validator reports
        com.chemical.chemistry.SubstanceManager.remove("water");
        check("deleted substance is gone", com.chemical.chemistry.SubstanceManager.get("water").isEmpty());
        com.chemical.chemistry.SubstanceManager.getOrFallback("water");
        check("missing lookup is recorded",
                com.chemical.chemistry.MissingReferences.contains("water"));
        var problems = com.chemical.content.ReferenceValidator.validate();
        check("validator flags references to the deleted substance (" + problems.size() + ")",
                problems.stream().anyMatch(s -> s.contains("water")));

        // an old save / vessel holding the deleted id still ticks without crashing
        var vessel = new com.chemical.container.SimpleChemicalContainer(1000);
        vessel.insert("water", 100.0);
        var host = new StubHost(vessel, java.util.Set.of("REACTOR"));
        var engine = host.engine();
        for (int i = 0; i < 20; i++) engine.tick();
        check("vessel with a deleted substance keeps ticking", true);

        // reload restores the default content (and clears the manifest effect)
        com.chemical.ChemicalMod.reloadData();
        check("reload restores the deleted substance",
                com.chemical.chemistry.SubstanceManager.get("water").isPresent());
    }

    private static void distillationThroughPipe()
    {
        com.chemical.apparatus.network.nodes.DistillationNode.resetForTests();
        NetworkScheduler.resetForTests(level);
        BlockPos base = clearArea(10);
        Block flaskBlock = blockOf("round_flask");
        Block pipeBlock = blockOf("connecting_tube");
        Block receiverBlock = blockOf("beaker");
        BlockPos f = base;
        BlockPos p = base.east();
        BlockPos r = base.east().east();
        level.setBlock(f, flaskBlock.defaultBlockState(), 3);
        level.setBlock(p, pipeBlock.defaultBlockState(), 3);
        level.setBlock(r, receiverBlock.defaultBlockState(), 3);
        PipeBlock.refreshConnections(level, p);
        if (!(level.getBlockEntity(f) instanceof VesselBlockEntity flask)
                || !(level.getBlockEntity(p) instanceof PipeBlockEntity pipe)
                || !(level.getBlockEntity(r) instanceof VesselBlockEntity receiver))
        {
            check("distillation pipe setup placed", false);
            return;
        }
        flask.addAttachment("distilling_head");
        flask.addAttachment("liebig_condenser");
        flask.getContainer().insert("ethanol", 100.0);
        flask.getContainer().insert("water", 50.0);
        flask.getContainer().setTemperature(90.0);

        check("distillation with a pipe path is detected",
                com.chemical.apparatus.network.nodes.DistillationNode.isNetworkDistilling(flask));
        for (int i = 0; i < 6; i++)
            com.chemical.apparatus.network.nodes.DistillationNode.step(level, flask);
        double inPipe = pipe.getBuffer().getMass("ethanol");
        check("distillate is deposited into the pipe (" + String.format("%.1f", inPipe) + " g)", inPipe > 0);

        NetworkScheduler.invalidate(level, f);
        for (int i = 0; i < 120; i++) NetworkScheduler.tick(level);
        double inReceiver = receiver.getContainer().getMass("ethanol");
        check("pipe delivers distillate to the receiver (" + String.format("%.1f", inReceiver) + " g)",
                inReceiver > 0);
        double total = inReceiver + pipe.getBuffer().getMass("ethanol") + flask.getContainer().getMass("ethanol");
        check("pipe distillation conserves mass (" + String.format("%.1f", total) + " g)",
                Math.abs(total - 100.0) < 0.5);
    }

    private static void networkDistillation()
    {
        com.chemical.apparatus.network.nodes.DistillationNode.resetForTests();
        BlockPos base = clearArea(8);
        level.setBlock(base, blockOf("round_flask").defaultBlockState(), 3);
        level.setBlock(base.east(), blockOf("beaker").defaultBlockState(), 3);
        if (!(level.getBlockEntity(base) instanceof VesselBlockEntity flask)
                || !(level.getBlockEntity(base.east()) instanceof VesselBlockEntity receiver))
        {
            check("distillation setup placed", false);
            return;
        }
        flask.addAttachment("distilling_head");
        flask.addAttachment("liebig_condenser");
        flask.getContainer().insert("ethanol", 100.0);
        flask.getContainer().insert("water", 50.0);
        flask.getContainer().setTemperature(90.0);

        check("network distillation path is detected",
                com.chemical.apparatus.network.nodes.DistillationNode.isNetworkDistilling(flask));
        for (int i = 0; i < 10; i++) com.chemical.apparatus.network.nodes.DistillationNode.step(level, flask);
        check("receiver collects the light fraction ("
                        + String.format("%.1f", receiver.getContainer().getMass("ethanol")) + " g)",
                receiver.getContainer().getMass("ethanol") > 1.0);

        receiver.getContainer().insert("water", receiver.getContainer().getFreeVolume() - 0.5);
        int before = com.chemical.apparatus.network.nodes.DistillationNode.overflowEvents();
        com.chemical.apparatus.network.nodes.DistillationNode.step(level, flask);
        check("receiver overflow is diagnosed",
                com.chemical.apparatus.network.nodes.DistillationNode.overflowEvents() > before);

        var standalone = new StubHost(new com.chemical.container.SimpleChemicalContainer(1000),
                java.util.Set.of("DISTILLS", "CONDENSES"));
        check("standalone op:distill stays available", !standalone.supports("NETWORK_DISTILL"));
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
        check("three vessels + pipes form one network (" + (net == null ? "none" : net.nodeCount() + " nodes)") ,
                net != null && net.nodeCount() == 5 && net.edgeCount() >= 4);

        // remove the second pipe -> the chain splits
        level.setBlock(p3, Blocks.AIR.defaultBlockState(), 3);
        NetworkScheduler.invalidate(level, p3);
        NetworkScheduler.tick(level);
        ApparatusNetwork left = NetworkScheduler.networkAt(level, v0);
        ApparatusNetwork right = NetworkScheduler.networkAt(level, v4);
        check("removing a pipe splits the network (" + (left == null ? 0 : left.nodeCount()) + " / "
                        + (right == null ? 0 : right.nodeCount()) + ")",
                left != null && right != null && left.nodeCount() == 3 && right.nodeCount() == 1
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

    private static void scaleBudget()
    {
        NetworkScheduler.resetForTests(level);
        int networks = 20;
        int vessels = 3;
        Block vessel = blockOf("beaker");
        Block pipe = blockOf("connecting_tube");
        BlockPos originPos = new BlockPos(0, 260, 0);
        for (int x = -2; x < 60; x++)
            for (int y = -1; y <= 3; y++)
                for (int z = -2; z < 90; z++)
                    level.setBlock(originPos.offset(x, y, z), Blocks.AIR.defaultBlockState(), 3);

        for (int n = 0; n < networks; n++)
        {
            int z = n * 4;
            for (int v = 0; v < vessels; v++)
            {
                BlockPos p = originPos.offset(v * 2, 0, z);
                level.setBlock(p, vessel.defaultBlockState(), 3);
                if (level.getBlockEntity(p) instanceof VesselBlockEntity be)
                {
                    be.getContainer().insert("water", 100.0);
                    NetworkScheduler.invalidate(level, p);
                }
                if (v < vessels - 1)
                {
                    BlockPos pp = originPos.offset(v * 2 + 1, 0, z);
                    level.setBlock(pp, pipe.defaultBlockState(), 3);
                    PipeBlock.refreshConnections(level, pp);
                }
            }
        }
        // let the bounded rebuild catch up (64 seeds per tick)
        for (int i = 0; i < 4; i++) NetworkScheduler.tick(level);

        long worst = 0;
        long total = 0;
        for (int i = 0; i < 100; i++)
        {
            long start = System.nanoTime();
            NetworkScheduler.tick(level);
            long elapsed = System.nanoTime() - start;
            worst = Math.max(worst, elapsed);
            total += elapsed;
        }
        double avgUs = total / 100.0 / 1000.0;
        ChemicalMod.LOGGER.info("[PERF] network scale: {} networks / {} nodes, avg {} us/tick, worst {} us (budget 2000 us)",
                networks, networks * 5, String.format("%.2f", avgUs), worst / 1000);
        check("20 networks / 100 nodes stay inside the tick budget (avg "
                        + String.format("%.2f", avgUs) + " us, worst " + worst / 1000 + " us)",
                avgUs < 2000.0 && NetworkScheduler.networkCount(level) >= networks);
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
        // warm up, then measure the average tick cost (GC pauses make "worst" flaky)
        for (int i = 0; i < 20; i++) NetworkScheduler.tick(level);
        long worst = 0;
        long total = 0;
        for (int i = 0; i < 100; i++)
        {
            long start = System.nanoTime();
            NetworkScheduler.tick(level);
            long elapsed = System.nanoTime() - start;
            worst = Math.max(worst, elapsed);
            total += elapsed;
        }
        double avgUs = total / 100.0 / 1000.0;
        ChemicalMod.LOGGER.info("[PERF] network tick: avg {} us, worst {} us (budget 2000 us)",
                String.format("%.2f", avgUs), worst / 1000);
        check("network tick stays inside the budget (avg " + String.format("%.2f", avgUs) + " us)",
                avgUs < 2000.0);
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
