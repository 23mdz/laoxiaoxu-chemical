package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.block.HeatingMantleBlock;
import com.chemical.block.MagneticStirrerBlock;
import com.chemical.blockentity.MachineSettingsBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.network.ChemicalNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ComparatorMode;

/**
 * P2-E redstone control acceptance on a real {@link ServerLevel}:
 *
 * <ul>
 *   <li>closed loop: 5 L vessel + 3 L water + 400 W mantle (SWITCH) + 65 C
 *       switch thermometer + comparator / redstone dust loop, 3600 ticks;
 *       the last 60 s must stay inside +/-0.5 C of the setpoint;</li>
 *   <li>pump ANALOG signal 8 gives 640 RPM, SWITCH gives the full setting;</li>
 *   <li>thermometer SWITCH latch / hysteresis and LINEAR mapping;</li>
 *   <li>C2S packets (encode/decode + server-side clamp) and S2C update tags.</li>
 * </ul>
 *
 * <p>Comparators are ticked explicitly: the headless self-test runs on the
 * server thread outside the level tick loop, so scheduled block ticks are not
 * executed. Dust power propagation is driven by the real neighbour updates
 * that the comparator tick emits.</p>
 */
public final class RedstoneControlTest
{
    private static int FAILURES;
    private static ServerLevel level;
    private static net.minecraftforge.common.util.FakePlayer fake;

    private RedstoneControlTest()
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
        ChemicalMod.LOGGER.info("=== Chemical redstone control tests ===");
        level = serverLevel;
        try
        {
            forceChunks();
            fake = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
            machineControlValues();
            pumpRedstone();
            coolingJacketFlow();
            thermometerAndDose();
            closedLoop();
            clearScheduledTicks();
        }
        catch (RuntimeException e)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] redstone control test threw", e);
        }
        ChemicalMod.LOGGER.info("=== redstone control tests done, {} failure(s) ===", FAILURES);
        return FAILURES;
    }

    // ------------------------------------------------------------- helpers ----

    private static void forceChunks()
    {
        for (int cx = 1; cx <= 6; cx++) level.setChunkForced(cx, 0, true);
    }

    private static void clearScheduledTicks()
    {
        try
        {
            level.getBlockTicks().clearArea(
                    net.minecraft.world.level.levelgen.structure.BoundingBox.fromCorners(
                            new net.minecraft.core.Vec3i(0, 240, -16),
                            new net.minecraft.core.Vec3i(112, 264, 16)));
        }
        catch (RuntimeException ignored)
        {
            // clearing is only hygiene; the assertions above already ran
        }
    }

    /** Clears a box of air around {@code base} so test setups never collide. */
    private static void clear(BlockPos base, int rx, int ry, int rz)
    {
        for (int x = -1; x <= rx; x++)
            for (int y = -3; y <= ry; y++)
                for (int z = -4; z <= rz; z++)
                    level.setBlockAndUpdate(base.offset(x, y, z), Blocks.AIR.defaultBlockState());
    }

    private static net.minecraft.world.level.block.Block blockOf(String apparatusId)
    {
        var item = ChemicalRegistries.apparatusItem(apparatusId);
        if (!(item instanceof net.minecraft.world.item.BlockItem blockItem))
            throw new IllegalStateException("not a block: " + apparatusId);
        return blockItem.getBlock();
    }

    /** Runs the comparator's block tick (server level, no scheduled tick queue). */
    private static void tickComparator(BlockPos pos)
    {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ComparatorBlock)
            state.tick(level, pos, level.random);
    }

    private static BlockPos machinePos(BlockPos base)
    {
        return base;
    }

    // ------------------------------------------------ machine control values ----

    private static void machineControlValues()
    {
        BlockPos base = new BlockPos(80, 250, 0);
        clear(base, 8, 4, 6);
        fake.moveTo(base.getX() + 0.5, base.getY() + 1.5, base.getZ() + 0.5);
        level.setBlockAndUpdate(base, blockOf("heating_mantle").defaultBlockState());
        if (!(level.getBlockEntity(base) instanceof MachineSettingsBlockEntity machine))
        {
            check("machine settings block entity placed", false);
            return;
        }
        machine.setPowerWatts(400);
        machine.setRpm(900);
        machine.setRedstoneSignal(8);
        check("machine default is MANUAL and ignores the signal ("
                        + machine.getControlMode() + ", " + machine.effectivePowerWatts() + " W)",
                machine.getControlMode() == MachineSettingsBlockEntity.ControlMode.MANUAL
                        && machine.effectivePowerWatts() == 400);
        check("MANUAL keeps the full RPM despite signal 8 ("
                        + machine.effectiveRpm() + " RPM)", machine.effectiveRpm() == 900);

        ChemicalNetwork.applyMachineControl(fake, base, 1); // REDSTONE_ANALOG
        check("C2S machine packet selects REDSTONE_ANALOG",
                machine.getControlMode() == MachineSettingsBlockEntity.ControlMode.REDSTONE_ANALOG);
        check("ANALOG signal 8 scales 400 W to 213 W (got " + machine.effectivePowerWatts() + ")",
                machine.effectivePowerWatts() == 213);
        check("ANALOG signal 8 scales 900 RPM to 480 RPM (got " + machine.effectiveRpm() + ")",
                machine.effectiveRpm() == 480);
        check("ANALOG signal 8 keeps the machine heating", machine.isHeatingActive());
        check("ANALOG signal 8 scales the target temperature ("
                        + String.format("%.1f", machine.effectiveTargetTemperature()) + " C)",
                machine.effectiveTargetTemperature() > MachineSettingsBlockEntity.MIN_TEMPERATURE
                        && machine.effectiveTargetTemperature() < machine.getTargetTemperature());

        ChemicalNetwork.applyMachineControl(fake, base, 2); // REDSTONE_SWITCH
        check("SWITCH signal 8 runs at full power ("
                        + machine.effectivePowerWatts() + " W)", machine.effectivePowerWatts() == 400);
        check("SWITCH signal 8 runs at full RPM ("
                        + machine.effectiveRpm() + " RPM)", machine.effectiveRpm() == 900);
        machine.setRedstoneSignal(0);
        check("SWITCH signal 0 stands the machine down ("
                        + machine.effectivePowerWatts() + " W / " + machine.effectiveRpm() + " RPM / "
                        + machine.isHeatingActive() + ")",
                machine.effectivePowerWatts() == 0 && machine.effectiveRpm() == 0
                        && !machine.isHeatingActive());
        machine.setRedstoneSignal(15);
        check("SWITCH signal 15 restores full power", machine.effectivePowerWatts() == 400
                && machine.effectiveRpm() == 900);

        // malformed ids clamp to the valid enum range
        ChemicalNetwork.applyMachineControl(fake, base, 200);
        boolean clampedHigh = machine.getControlMode()
                == MachineSettingsBlockEntity.ControlMode.REDSTONE_SWITCH;
        ChemicalNetwork.applyMachineControl(fake, base, -40);
        boolean clampedLow = machine.getControlMode()
                == MachineSettingsBlockEntity.ControlMode.MANUAL;
        check("C2S machine mode clamps malformed ids (200 -> SWITCH, -40 -> MANUAL)",
                clampedHigh && clampedLow);

        // distance / permission gate
        double px = fake.getX();
        double py = fake.getY();
        double pz = fake.getZ();
        fake.moveTo(0.5, 251.0, 0.5);
        boolean farRejected = !ChemicalNetwork.applyMachineControl(fake, base, 2)
                && machine.getControlMode() == MachineSettingsBlockEntity.ControlMode.MANUAL;
        fake.moveTo(px, py, pz);
        check("C2S machine packet is rejected from further than 8 blocks", farRejected);
        check("C2S machine packet is rejected for a block without a machine BE",
                !ChemicalNetwork.applyMachineControl(fake, base.offset(6, 3, 4), 2));

        // S2C: the update tag carries mode and live signal and is loadable
        ChemicalNetwork.applyMachineControl(fake, base, 1);
        machine.setRedstoneSignal(8);
        var tag = machine.getUpdateTag();
        MachineSettingsBlockEntity copy = new MachineSettingsBlockEntity(base, level.getBlockState(base));
        copy.load(tag);
        check("S2C machine update tag round-trips mode and signal ("
                        + copy.getControlMode() + ", " + copy.getRedstoneSignal() + ")",
                copy.getControlMode() == MachineSettingsBlockEntity.ControlMode.REDSTONE_ANALOG
                        && copy.getRedstoneSignal() == 8 && copy.getPowerWatts() == 400);

        // both machine blocks must tick the signal sampler
        var mantleBlock = (HeatingMantleBlock) blockOf("heating_mantle");
        var stirrerBlock = (MagneticStirrerBlock) blockOf("magnetic_stirrer");
        var mantleTicker = mantleBlock.getTicker(level, mantleBlock.defaultBlockState(),
                ChemicalRegistries.MACHINE_SETTINGS_BLOCK_ENTITY.get());
        var stirrerTicker = stirrerBlock.getTicker(level, stirrerBlock.defaultBlockState(),
                ChemicalRegistries.MACHINE_SETTINGS_BLOCK_ENTITY.get());
        check("heating mantle and stirrer provide machine tickers",
                mantleTicker != null && stirrerTicker != null);
    }

    // ------------------------------------------------------------- pump ----

    private static void pumpRedstone()
    {
        BlockPos base = new BlockPos(48, 250, 0);
        clear(base, 8, 4, 6);
        BlockPos pumpPos = base;
        BlockPos comparatorPos = pumpPos.east();
        BlockPos vesselPos = pumpPos.east(2);
        level.setBlockAndUpdate(pumpPos, blockOf("pump").defaultBlockState());
        level.setBlockAndUpdate(comparatorPos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(vesselPos, blockOf("beaker").defaultBlockState());
        if (!(level.getBlockEntity(pumpPos) instanceof PumpBlockEntity pump)
                || !(level.getBlockEntity(vesselPos) instanceof VesselBlockEntity vessel))
        {
            check("pump redstone setup placed", false);
            return;
        }
        fake.moveTo(pumpPos.getX() + 0.5, pumpPos.getY() + 1.0, pumpPos.getZ() + 0.5);

        vessel.addAttachment("thermometer");
        // LINEAR thermometer: 222.6667 C maps to redstone level 8
        vessel.getContainer().setTemperature(20.0 + 380.0 * 8.0 / 15.0);
        level.setBlockAndUpdate(comparatorPos, Blocks.COMPARATOR.defaultBlockState()
                .setValue(ComparatorBlock.FACING, Direction.EAST)
                .setValue(DiodeBlock.POWERED, false));
        tickComparator(comparatorPos);
        check("linear thermometer drives comparator level 8 ("
                        + level.getBestNeighborSignal(pumpPos) + ")",
                level.getBestNeighborSignal(pumpPos) == 8);

        pump.setSpeedRpm(1200);
        ChemicalNetwork.applyPumpControl(fake, pumpPos, 1); // ANALOG
        PumpBlockEntity.tick(level, pumpPos, level.getBlockState(pumpPos), pump);
        check("pump samples the comparator signal (" + pump.getRedstoneSignal() + ")",
                pump.getRedstoneSignal() == 8);
        check("pump ANALOG signal 8 -> 640 RPM (got " + pump.effectiveSpeedRpm() + ")",
                Math.abs(pump.effectiveSpeedRpm() - 640) <= 1);
        check("pump ANALOG 640 RPM gives a quarter flow budget ("
                        + String.format("%.1f", pump.transferBudgetMl()) + " mL/tick)",
                Math.abs(pump.transferBudgetMl() - 50.0 * 640.0 / 300.0) < 1e-6);

        ChemicalNetwork.applyPumpControl(fake, pumpPos, 2); // SWITCH
        PumpBlockEntity.tick(level, pumpPos, level.getBlockState(pumpPos), pump);
        check("pump SWITCH signal 8 runs the full 1200 RPM (got " + pump.effectiveSpeedRpm() + ")",
                pump.effectiveSpeedRpm() == 1200);

        ChemicalNetwork.applyPumpControl(fake, pumpPos, 0); // MANUAL
        pump.setSpeedRpm(300);
        PumpBlockEntity.tick(level, pumpPos, level.getBlockState(pumpPos), pump);
        check("pump MANUAL ignores signal 8 and keeps 300 RPM (got "
                        + pump.effectiveSpeedRpm() + ")", pump.effectiveSpeedRpm() == 300);

        ChemicalNetwork.applyPumpControl(fake, pumpPos, 99);
        boolean high = pump.getControlMode()
                == MachineSettingsBlockEntity.ControlMode.REDSTONE_SWITCH;
        ChemicalNetwork.applyPumpControl(fake, pumpPos, -1);
        boolean low = pump.getControlMode()
                == MachineSettingsBlockEntity.ControlMode.MANUAL;
        check("pump C2S mode clamps malformed ids (99 -> SWITCH, -1 -> MANUAL)", high && low);

        double px = fake.getX();
        double py = fake.getY();
        double pz = fake.getZ();
        fake.moveTo(0.5, 251.0, 0.5);
        boolean far = !ChemicalNetwork.applyPumpControl(fake, pumpPos, 2);
        fake.moveTo(px, py, pz);
        check("pump C2S packet is rejected from further than 8 blocks", far);

        // S2C: pump update tag carries the redstone state
        ChemicalNetwork.applyPumpControl(fake, pumpPos, 1);
        var pumpTag = pump.getUpdateTag();
        PumpBlockEntity pumpCopy = new PumpBlockEntity(pumpPos, level.getBlockState(pumpPos));
        pumpCopy.load(pumpTag);
        check("S2C pump update tag round-trips mode and signal ("
                        + pumpCopy.getControlMode() + ", " + pumpCopy.getRedstoneSignal() + ")",
                pumpCopy.getControlMode() == MachineSettingsBlockEntity.ControlMode.REDSTONE_ANALOG
                        && pumpCopy.getRedstoneSignal() == 8);
        pumpCopy.setSpeedRpm(1200);
        check("loaded pump reproduces the effective RPM ("
                        + pumpCopy.effectiveSpeedRpm() + ")",
                Math.abs(pumpCopy.effectiveSpeedRpm() - 640) <= 1);
    }

    // --------------------------------------- jacket pump circulation (P2-E2) ----

    /**
     * A redstone-controlled pump next to a cooling jacket must drive the
     * jacket's coolant flow with its EFFECTIVE RPM, not its configured RPM.
     * The flow law is min(2.0 L/s, rpm * 2.0 / 300), so 300 RPM is the pipe
     * cap; below it the flow follows the modulated speed exactly.
     */
    private static void coolingJacketFlow()
    {
        BlockPos base = new BlockPos(96, 250, 0);
        clear(base, 8, 4, 8);
        BlockPos pumpPos = base;
        BlockPos jacketPos = base.east();
        BlockPos comparatorPos = base.north();
        BlockPos vesselPos = comparatorPos.north();
        level.setBlockAndUpdate(pumpPos, blockOf("pump").defaultBlockState());
        level.setBlockAndUpdate(jacketPos,
                ChemicalRegistries.COOLING_JACKET_BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(comparatorPos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(vesselPos, blockOf("beaker").defaultBlockState());
        if (!(level.getBlockEntity(pumpPos) instanceof PumpBlockEntity pump)
                || !(level.getBlockEntity(jacketPos)
                        instanceof com.chemical.blockentity.CoolingJacketBlockEntity jacket)
                || !(level.getBlockEntity(vesselPos) instanceof VesselBlockEntity vessel))
        {
            check("jacket flow setup placed", false);
            return;
        }
        fake.moveTo(pumpPos.getX() + 0.5, pumpPos.getY() + 1.5, pumpPos.getZ() + 0.5);

        vessel.addAttachment("thermometer");
        vessel.getContainer().setTemperature(20.0 + 380.0 * 8.0 / 15.0); // level 8
        level.setBlockAndUpdate(comparatorPos, Blocks.COMPARATOR.defaultBlockState()
                .setValue(ComparatorBlock.FACING, Direction.NORTH)
                .setValue(DiodeBlock.POWERED, false));
        tickComparator(comparatorPos);
        jacket.getCoolant().insert("water", 300.0);
        jacket.getCoolant().setTemperature(20.0);
        pump.setSpeedRpm(300);
        ChemicalNetwork.applyPumpControl(fake, pumpPos, 1); // ANALOG
        PumpBlockEntity.tick(level, pumpPos, level.getBlockState(pumpPos), pump);
        check("jacket test: comparator drives signal 8 (" + pump.getRedstoneSignal() + ")",
                pump.getRedstoneSignal() == 8 && pump.effectiveSpeedRpm() == 160);
        com.chemical.blockentity.CoolingJacketBlockEntity.tick(level, jacketPos,
                level.getBlockState(jacketPos), jacket);
        double flow160 = jacket.getCoolantFlowLPerS();
        check("jacket flow follows the effective 160 RPM (300 configured, signal 8): "
                        + String.format("%.3f", flow160) + " L/s (< 2.0, not saturated)",
                Math.abs(flow160 - 2.0 * 160.0 / 300.0) < 1e-9 && flow160 < 2.0);

        // full redstone signal restores the configured 300 RPM -> pipe cap 2.0 L/s
        vessel.getContainer().setTemperature(400.0);
        tickComparator(comparatorPos);
        PumpBlockEntity.tick(level, pumpPos, level.getBlockState(pumpPos), pump);
        com.chemical.blockentity.CoolingJacketBlockEntity.tick(level, jacketPos,
                level.getBlockState(jacketPos), jacket);
        double flow300 = jacket.getCoolantFlowLPerS();
        check("jacket flow at the effective 300 RPM saturates the 2.0 L/s pipe cap ("
                        + String.format("%.3f", flow300) + " L/s)",
                pump.effectiveSpeedRpm() == 300 && Math.abs(flow300 - 2.0) < 1e-9);

        // 1200 configured + signal 8 -> effective 640 RPM, still capped at 2.0
        vessel.getContainer().setTemperature(20.0 + 380.0 * 8.0 / 15.0);
        tickComparator(comparatorPos);
        pump.setSpeedRpm(1200);
        PumpBlockEntity.tick(level, pumpPos, level.getBlockState(pumpPos), pump);
        com.chemical.blockentity.CoolingJacketBlockEntity.tick(level, jacketPos,
                level.getBlockState(jacketPos), jacket);
        double flow640 = jacket.getCoolantFlowLPerS();
        check("jacket flow at the effective 640 RPM matches min(2.0, 640*2/300) = 2.000 L/s ("
                        + String.format("%.3f", flow640) + " L/s)",
                pump.effectiveSpeedRpm() == 640 && Math.abs(flow640
                        - Math.min(2.0, 2.0 * 640.0 / 300.0)) < 1e-9);
    }

    // --------------------------------------- thermometer + dose + packets ----

    private static void thermometerAndDose()
    {
        BlockPos base = new BlockPos(32, 250, 0);
        clear(base, 8, 4, 6);
        level.setBlockAndUpdate(base, blockOf("beaker").defaultBlockState());
        if (!(level.getBlockEntity(base) instanceof VesselBlockEntity vessel))
        {
            check("thermometer vessel placed", false);
            return;
        }
        fake.moveTo(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);

        vessel.getContainer().setTemperature(210.0);
        check("no thermometer attachment -> output 0",
                vessel.thermometerOutput() == 0
                        && level.getBlockState(base).getAnalogOutputSignal(level, base) == 0);
        vessel.addAttachment("thermometer");
        check("LINEAR thermometer maps 210 C to 8/15 ("
                        + vessel.thermometerOutput() + ")",
                vessel.thermometerOutput() == 8
                        && level.getBlockState(base).getAnalogOutputSignal(level, base) == 8);
        vessel.getContainer().setTemperature(400.0);
        check("LINEAR thermometer saturates at 400 C -> 15",
                vessel.thermometerOutput() == 15);
        vessel.getContainer().setTemperature(20.0);
        check("LINEAR thermometer maps 20 C -> 0", vessel.thermometerOutput() == 0);

        ChemicalNetwork.applyThermometerConfig(fake, base, 1, 65.0, 0.5); // SWITCH
        check("C2S thermometer packet selects SWITCH with setpoint 65 / hysteresis 0.5",
                vessel.getThermoMode() == VesselBlockEntity.ThermoMode.SWITCH
                        && Math.abs(vessel.getThermoSetpointC() - 65.0) < 1e-9
                        && Math.abs(vessel.getThermoHysteresisC() - 0.5) < 1e-9);

        boolean below = switchStep(vessel, base, 64.0, false);
        boolean insideLow = switchStep(vessel, base, 65.1, false);
        boolean above = switchStep(vessel, base, 65.3, true);
        boolean insideHigh = switchStep(vessel, base, 64.9, true);
        boolean crossedLow = switchStep(vessel, base, 64.7, false);
        check("SWITCH thermometer latches with hysteresis (64.0->0, 65.1->0, 65.3->15, 64.9->15, 64.7->0)",
                below && insideLow && above && insideHigh && crossedLow);
        check("thermometer block analog output follows the SWITCH latch",
                level.getBlockState(base).getAnalogOutputSignal(level, base) == 0);

        // malformed configuration is clamped, never applied as NaN
        ChemicalNetwork.applyThermometerConfig(fake, base, 9, 9999.0, -5.0);
        boolean clampedConfig = vessel.getThermoMode() == VesselBlockEntity.ThermoMode.SWITCH
                && Math.abs(vessel.getThermoSetpointC() - VesselBlockEntity.MAX_THERMO_SETPOINT_C) < 1e-9
                && vessel.getThermoHysteresisC() == 0.0;
        ChemicalNetwork.applyThermometerConfig(fake, base, 1, Double.NaN, Double.NaN);
        boolean nanIgnored = Math.abs(vessel.getThermoSetpointC()
                - VesselBlockEntity.MAX_THERMO_SETPOINT_C) < 1e-9
                && vessel.getThermoHysteresisC() == 0.0;
        check("C2S thermometer clamps out-of-range values and ignores NaN",
                clampedConfig && nanIgnored);
        ChemicalNetwork.applyThermometerConfig(fake, base, 1, 65.0, 0.5);

        // ---- dosing: funnel + redstone input ----
        vessel.addAttachment("drop_funnel");
        BlockPos signalPos = base.east();
        level.setBlockAndUpdate(signalPos, Blocks.REDSTONE_BLOCK.defaultBlockState());
        ChemicalNetwork.applyDoseControl(fake, base, 1, 12.5); // REDSTONE, max 12.5
        VesselBlockEntity.tick(level, base, level.getBlockState(base), vessel);
        check("vessel samples the neighbour signal at full scale (" + vessel.getFunnelSignal() + ")",
                vessel.getFunnelSignal() == 15);
        check("REDSTONE dose with signal 15 equals the maximum ("
                        + String.format("%.2f", vessel.getDoseMlPerTick()) + " mL/tick)",
                Math.abs(vessel.getDoseMlPerTick() - 12.5) < 1e-9);
        ChemicalNetwork.applyDoseControl(fake, base, 0, 12.5); // MANUAL
        vessel.setDoseMlPerTick(3.5);
        VesselBlockEntity.tick(level, base, level.getBlockState(base), vessel);
        check("MANUAL dose ignores the signal ("
                        + String.format("%.2f", vessel.getDoseMlPerTick()) + " mL/tick)",
                Math.abs(vessel.getDoseMlPerTick() - 3.5) < 1e-9);
        ChemicalNetwork.applyDoseControl(fake, base, 1, 12.5);
        level.setBlockAndUpdate(signalPos, Blocks.AIR.defaultBlockState());
        VesselBlockEntity.tick(level, base, level.getBlockState(base), vessel);
        check("REDSTONE dose with signal 0 stops the flow ("
                        + String.format("%.2f", vessel.getDoseMlPerTick()) + " mL/tick)",
                vessel.getFunnelSignal() == 0 && vessel.getDoseMlPerTick() < 1e-9);

        ChemicalNetwork.applyDoseControl(fake, base, 1, -7.0);
        boolean lowClamp = vessel.getMaxDoseMlPerTick() == 0.0;
        ChemicalNetwork.applyDoseControl(fake, base, 1, 999.0);
        boolean highClamp = vessel.getMaxDoseMlPerTick() == 50.0;
        ChemicalNetwork.applyDoseControl(fake, base, 1, Double.NaN);
        boolean nanClamp = vessel.getMaxDoseMlPerTick() == 50.0;
        check("C2S dose clamps out-of-range max dose and ignores NaN",
                lowClamp && highClamp && nanClamp);
        check("C2S dose packet is rejected on a vessel without a funnel", !ChemicalNetwork
                .applyDoseControl(fake, base.offset(5, 0, 0), 1, 5.0));

        // S2C: vessel update tag keeps the control configuration
        ChemicalNetwork.applyDoseControl(fake, base, 1, 12.5);
        ChemicalNetwork.applyThermometerConfig(fake, base, 1, 65.0, 0.5);
        level.setBlockAndUpdate(signalPos, Blocks.REDSTONE_BLOCK.defaultBlockState());
        VesselBlockEntity.tick(level, base, level.getBlockState(base), vessel);
        var tag = vessel.getUpdateTag();
        VesselBlockEntity copy = new VesselBlockEntity(base, level.getBlockState(base));
        copy.load(tag);
        check("S2C vessel update tag round-trips thermometer + dose configuration",
                copy.getThermoMode() == VesselBlockEntity.ThermoMode.SWITCH
                        && Math.abs(copy.getThermoSetpointC() - 65.0) < 1e-9
                        && copy.getDoseControlMode() == VesselBlockEntity.DoseControlMode.REDSTONE
                        && Math.abs(copy.getMaxDoseMlPerTick() - 12.5) < 1e-9
                        && copy.getFunnelSignal() == 15);

        // C2S packet encode/decode round-trips (including a malformed NaN payload)
        check("C2S machine control packet round-trips",
                roundTripMachine(new ChemicalNetwork.MachineControlC2S(base, (byte) 2)));
        check("C2S thermometer packet round-trips (NaN survives encode/decode)",
                roundTripThermometer(new ChemicalNetwork.ThermometerConfigC2S(base, (byte) 1,
                        Double.NaN, 0.5)));
        check("C2S dose packet round-trips",
                roundTripDose(new ChemicalNetwork.DoseControlC2S(base, (byte) 1, 12.5)));
    }

    /**
     * Sets the vessel temperature, ticks the vessel once (which updates the
     * SWITCH latch) and checks the expected output state.
     */
    private static boolean switchStep(VesselBlockEntity vessel, BlockPos pos, double temperature,
                                      boolean expected)
    {
        vessel.getContainer().setTemperature(temperature);
        VesselBlockEntity.tick(level, pos, level.getBlockState(pos), vessel);
        return vessel.isThermoLatched() == expected
                && vessel.thermometerOutput() == (expected ? 15 : 0);
    }

    private static boolean roundTripMachine(ChemicalNetwork.MachineControlC2S msg)
    {
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        ChemicalNetwork.MachineControlC2S.encode(msg, buf);
        var decoded = ChemicalNetwork.MachineControlC2S.decode(buf);
        return decoded.pos().equals(msg.pos()) && decoded.mode() == msg.mode();
    }

    private static boolean roundTripThermometer(ChemicalNetwork.ThermometerConfigC2S msg)
    {
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        ChemicalNetwork.ThermometerConfigC2S.encode(msg, buf);
        var decoded = ChemicalNetwork.ThermometerConfigC2S.decode(buf);
        return decoded.pos().equals(msg.pos()) && decoded.mode() == msg.mode()
                && Double.isNaN(decoded.setpoint())
                && Math.abs(decoded.hysteresis() - msg.hysteresis()) < 1e-9;
    }

    private static boolean roundTripDose(ChemicalNetwork.DoseControlC2S msg)
    {
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        ChemicalNetwork.DoseControlC2S.encode(msg, buf);
        var decoded = ChemicalNetwork.DoseControlC2S.decode(buf);
        return decoded.pos().equals(msg.pos()) && decoded.mode() == msg.mode()
                && Math.abs(decoded.maxDose() - msg.maxDose()) < 1e-9;
    }

    // -------------------------------------------------------- closed loop ----

    private static void closedLoop()
    {
        BlockPos mantlePos = new BlockPos(64, 250, 0);
        BlockPos vesselPos = mantlePos.above();
        clear(mantlePos, 8, 4, 8);

        // the machine below the vessel and the 5 L reactor
        level.setBlockAndUpdate(mantlePos, blockOf("heating_mantle").defaultBlockState());
        level.setBlockAndUpdate(vesselPos, blockOf("round_flask").defaultBlockState());
        if (!(level.getBlockEntity(mantlePos) instanceof MachineSettingsBlockEntity machine)
                || !(level.getBlockEntity(vesselPos) instanceof VesselBlockEntity vessel))
        {
            check("closed loop apparatus placed", false);
            return;
        }
        fake.moveTo(vesselPos.getX() + 0.5, vesselPos.getY() + 0.5, vesselPos.getZ() + 0.5);
        vessel.getContainer().setCapacity(5000);
        vessel.getContainer().insert("water", 3000.0);
        vessel.getContainer().setTemperature(64.9);
        vessel.addAttachment("thermometer");
        ChemicalNetwork.applyMachineControl(fake, mantlePos, 2); // SWITCH
        machine.setPowerWatts(400);
        ChemicalNetwork.applyThermometerConfig(fake, vesselPos, 1, 65.0, 0.5); // SWITCH, 65 C +/- 0.25

        // comparator A: thermometer (vessel) on the north side, dust to the south
        BlockPos supportA = mantlePos.south();
        BlockPos aPos = supportA.above();
        BlockPos d0 = aPos.south();
        BlockPos d0Support = d0.below();
        BlockPos d1 = d0.east().below();
        BlockPos d1Support = d1.below();
        BlockPos d2 = d1.north();
        BlockPos d2Support = d2.below();
        BlockPos bPos = d2.north();
        BlockPos bSupport = bPos.below();
        // Back reference of B: a redstone-block-driven line whose last dust is
        // 13 (15 - 1 - 1). Dust loses one level per block, so the thermometer
        // side signal (15 -> 14 -> 13) cancels exactly when the latch is hot.
        // It runs on the NORTH side so it can never cross-feed the side dust.
        BlockPos backDust3 = bPos.east();
        BlockPos backDust2 = backDust3.north();
        BlockPos backDust1 = backDust2.north();
        BlockPos backSource = backDust1.north();

        level.setBlockAndUpdate(supportA, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(d0Support, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(d1Support, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(d2Support, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(bSupport, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(backDust3.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(backDust2.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(backDust1.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(aPos, Blocks.COMPARATOR.defaultBlockState()
                .setValue(ComparatorBlock.FACING, Direction.NORTH)
                .setValue(DiodeBlock.POWERED, false));
        level.setBlockAndUpdate(bPos, Blocks.COMPARATOR.defaultBlockState()
                .setValue(ComparatorBlock.FACING, Direction.EAST)
                .setValue(ComparatorBlock.MODE, ComparatorMode.SUBTRACT)
                .setValue(DiodeBlock.POWERED, false));
        level.setBlockAndUpdate(d0, Blocks.REDSTONE_WIRE.defaultBlockState());
        level.setBlockAndUpdate(d1, Blocks.REDSTONE_WIRE.defaultBlockState());
        level.setBlockAndUpdate(d2, Blocks.REDSTONE_WIRE.defaultBlockState());
        level.setBlockAndUpdate(backDust1, Blocks.REDSTONE_WIRE.defaultBlockState());
        level.setBlockAndUpdate(backDust2, Blocks.REDSTONE_WIRE.defaultBlockState());
        level.setBlockAndUpdate(backDust3, Blocks.REDSTONE_WIRE.defaultBlockState());
        level.setBlockAndUpdate(backSource, Blocks.REDSTONE_BLOCK.defaultBlockState());

        int ticks = 3600;
        int window = 1200; // last 60 s
        int[] signals = new int[ticks];
        int[] powers = new int[ticks];
        double[] temperatures = new double[ticks];
        int latchedToggles = 0;
        boolean lastLatch = false;
        for (int tick = 0; tick < ticks; tick++)
        {
            VesselBlockEntity.tick(level, vesselPos, level.getBlockState(vesselPos), vessel);
            // A updates first, then the dust chain, then B: all real block logic
            tickComparator(aPos);
            tickComparator(bPos);
            MachineSettingsBlockEntity.tick(level, mantlePos, level.getBlockState(mantlePos), machine);
            signals[tick] = machine.getRedstoneSignal();
            powers[tick] = machine.effectivePowerWatts();
            temperatures[tick] = vessel.getContainer().getTemperature();
            if (vessel.isThermoLatched() != lastLatch)
            {
                latchedToggles++;
                lastLatch = vessel.isThermoLatched();
            }
        }

        int signalMin = 15;
        int signalMax = 0;
        int powerMin = Integer.MAX_VALUE;
        int powerMax = Integer.MIN_VALUE;
        for (int tick = 0; tick < ticks; tick++)
        {
            signalMin = Math.min(signalMin, signals[tick]);
            signalMax = Math.max(signalMax, signals[tick]);
            powerMin = Math.min(powerMin, powers[tick]);
            powerMax = Math.max(powerMax, powers[tick]);
        }
        check("closed loop: mantle switch input toggles (signal " + signalMin + ".." + signalMax + ")",
                signalMin == 0 && signalMax > 0);
        check("closed loop: heater power toggles between 0 and 400 W ("
                        + powerMin + ".." + powerMax + " W)", powerMin == 0 && powerMax == 400);
        check("closed loop: thermometer latch cycles repeatedly (" + latchedToggles + " toggles)",
                latchedToggles >= 2);

        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        double worst = 0.0;
        boolean inside = true;
        for (int tick = ticks - window; tick < ticks; tick++)
        {
            double temperature = temperatures[tick];
            min = Math.min(min, temperature);
            max = Math.max(max, temperature);
            double deviation = Math.abs(temperature - 65.0);
            worst = Math.max(worst, deviation);
            if (deviation > 0.5) inside = false;
        }
        check("closed loop: last 60 s stays inside 65 +/- 0.5 C every tick (min "
                        + String.format("%.3f", min) + " C, max " + String.format("%.3f", max)
                        + " C, worst deviation " + String.format("%.3f", worst) + " C)", inside);
        check("closed loop: controlled band is not a frozen reading (span "
                        + String.format("%.3f", max - min) + " K)", max - min > 0.05);
        check("closed loop: 3 L water + 400 W reaches the setpoint from 64.9 C ("
                        + String.format("%.1f", temperatures[ticks - 1]) + " C at the end)",
                temperatures[ticks - 1] > 64.5 && temperatures[ticks - 1] < 65.5);
    }
}
