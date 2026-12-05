package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.blockentity.ControllerBlockEntity;
import com.chemical.blockentity.MachineSettingsBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.core.telemetry.PidController;
import com.chemical.core.telemetry.TrendRecorder;
import com.chemical.menu.ControllerMenu;
import com.chemical.network.ChemicalNetwork;
import com.chemical.telemetry.TrendService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.registries.ForgeRegistries;
import io.netty.buffer.Unpooled;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * P3.8 headless self-test: a real ServerLevel closed loop through real blocks
 * (beaker + heating mantle + controller), the manual/auto transfer, the sensor
 * fail-safe, the controller GUI sync and the trend service wire path.
 *
 * <p>The controller reads the beaker temperature, drives its analogue redstone
 * output, the mantle samples that signal in {@code REDSTONE_ANALOG} mode and
 * heats the beaker. The loop runs with the same 1 Hz control period as a live
 * server; the last 60 s must stay inside the declared ±0.5 °C band.</p>
 */
public final class ControllerSelfTest
{
    private static final int BASE_X = 60;
    private static final int BASE_Y = 80;
    private static final int BASE_Z = 40;
    private static final double SETPOINT_C = 40.0;
    private static final int CONTROL_TICKS = 20;
    private static final int CLOSED_LOOP_TICKS = 4000;
    private static final int BAND_WINDOW_TICKS = 1200;

    private ControllerSelfTest()
    {
    }

    public static void run(ServerLevel level)
    {
        ChemicalMod.LOGGER.info("=== P3.8 controller / trend self-test ===");
        int before = FAILURES;
        try
        {
            closedLoop(level);
            manualAutoAndGuiSync(level);
            sensorFault(level);
            trendService(level);
        }
        catch (Exception exception)
        {
            ChemicalMod.LOGGER.error("controller self-test threw", exception);
            FAILURES++;
        }
        finally
        {
            int checks = CHECKS;
            ChemicalMod.LOGGER.info(
                    "=== P3.8 controller self-test done: {} checks, {} failure(s) ===",
                    checks, FAILURES - before);
        }
    }

    // ------------------------------------------------------------ closed loop ----

    private static void closedLoop(ServerLevel level)
    {
        Scene scene = placeScene(level, BASE_X, BASE_Z);
        if (scene == null) return;
        VesselBlockEntity vessel = scene.vessel;
        vessel.getContainer().insert("water", 400.0);
        vessel.getContainer().setTemperature(20.0);

        scene.machine.setPowerWatts(600);
        scene.machine.setControlMode(MachineSettingsBlockEntity.ControlMode.REDSTONE_ANALOG);
        ControllerBlockEntity controller = scene.controller;
        controller.setPvSource(ControllerBlockEntity.PvSource.VESSEL_TEMPERATURE);
        controller.setSetpointC(SETPOINT_C);
        controller.setGains(8.0, 0.02, 0.0);
        controller.setOutputLimits(0.0, 100.0);
        controller.setSafeOutputPercent(0.0);
        controller.setMode(PidController.Mode.AUTO);
        tickScene(level, scene, CONTROL_TICKS);
        check("controller resolves the beaker within 2 blocks (sensor="
                        + controller.sensorPos() + ")",
                controller.sensorFound() && scene.vesselPos.equals(controller.sensorPos()));

        final double[] band = {0.0};
        double peak = 20.0;
        for (int tick = 0; tick < CLOSED_LOOP_TICKS; tick++)
        {
            tickScene(level, scene, 1);
            double temperature = vessel.getContainer().getTemperature();
            peak = Math.max(peak, temperature);
            if (tick >= CLOSED_LOOP_TICKS - BAND_WINDOW_TICKS)
                band[0] = Math.max(band[0], Math.abs(temperature - SETPOINT_C));
        }
        double finalTemperature = vessel.getContainer().getTemperature();
        check(String.format(Locale.ROOT,
                        "closed loop settles at %.3f C (setpoint %.1f C, peak %.2f C)",
                        finalTemperature, SETPOINT_C, peak),
                Math.abs(finalTemperature - SETPOINT_C) <= 0.5);
        check(String.format(Locale.ROOT,
                        "closed-loop band over the last 60 s is %.3f C (limit 0.5 C)",
                        band[0]), band[0] <= 0.5);
        check("closed loop stays free of sensor faults", !controller.isFaulted());
        check("controller output is not saturated at the end ("
                        + String.format(Locale.ROOT, "%.2f%%", controller.outputPercent()) + ")",
                controller.outputPercent() > 0.0 && controller.outputPercent() < 100.0);
        check("analogue output is the quantised PID output ("
                        + controller.analogSignal() + "/15)",
                controller.analogSignal() == Math.round(controller.outputPercent() * 15.0 / 100.0));
        check("the mantle reads the controller analogue output ("
                        + level.getBestNeighborSignal(scene.mantlePos) + ")",
                level.getBestNeighborSignal(scene.mantlePos) == controller.analogSignal());
        // sample the final signal once so the mantle reports the steady-state power
        MachineSettingsBlockEntity.tick(level, scene.mantlePos,
                level.getBlockState(scene.mantlePos), scene.machine);
        int expectedWatts = (int) Math.round(600.0 * controller.analogSignal() / 15.0);
        check("the analogue signal scales the mantle power to " + expectedWatts + " W (got "
                        + scene.machine.effectivePowerWatts() + " W)",
                scene.machine.effectivePowerWatts() == expectedWatts);
        check("the active blockstate follows the analogue output",
                level.getBlockState(scene.controllerPos)
                        .getValue(com.chemical.block.ControllerBlock.ACTIVE)
                        == (controller.analogSignal() > 0));

        TrendRecorder recorder = controller.trendRecorder();
        check("controller trend recorded " + controller.trendSamples() + " samples at 1 Hz",
                controller.trendSamples() >= 150 && controller.trendSamples() <= TrendRecorder.DEFAULT_CAPACITY);
        check("controller trend has 5 channels", recorder.channelCount() == 5);
        TrendRecorder.Snapshot snapshot = recorder.snapshot();
        boolean finite = true;
        boolean setpointsCorrect = true;
        boolean faultsClear = true;
        for (int index = 0; index < snapshot.count(); index++)
        {
            for (int channel = 0; channel < snapshot.channelCount(); channel++)
                if (!Double.isFinite(snapshot.value(channel, index))) finite = false;
            if (Math.abs(snapshot.value(1, index) - SETPOINT_C) > 1e-9) setpointsCorrect = false;
            if (snapshot.value(4, index) != 0.0) faultsClear = false;
        }
        check("every recorded trend value is finite", finite);
        check("the recorded setpoint channel is constant", setpointsCorrect);
        check("the recorded fault channel is clear during the healthy loop", faultsClear);
    }

    // ---------------------------------------------- manual/auto and GUI sync ----

    private static void manualAutoAndGuiSync(ServerLevel level)
    {
        ControllerBlockEntity controller = controllerAt(level, new BlockPos(BASE_X + 1, BASE_Y, BASE_Z));
        if (controller == null)
        {
            check("closed-loop controller still present for the GUI test", false);
            return;
        }
        Scene scene = scene(level);
        ServerPlayer fake = FakePlayerFactory.getMinecraft(level);
        fake.moveTo(BASE_X + 1.5, BASE_Y + 0.5, BASE_Z + 0.5);
        ControllerMenu menu = new ControllerMenu(1, fake.getInventory(),
                new BlockPos(BASE_X + 1, BASE_Y, BASE_Z));
        check("the controller menu accepts a nearby player", menu.stillValid(fake));
        check("opening the controller menu subscribes the trend ("
                        + TrendService.get(level).subscriberCount(menu.blockPos) + ")",
                TrendService.get(level).subscriberCount(menu.blockPos) == 1);

        double setpoint = controller.setpointC();
        menu.clickMenuButton(fake, ControllerMenu.BUTTON_SETPOINT_PLUS);
        check("the setpoint button raises the setpoint by 5 C",
                Math.abs(controller.setpointC() - (setpoint + 5.0)) < 1e-9);
        menu.clickMenuButton(fake, ControllerMenu.BUTTON_SETPOINT_MINUS);
        check("the setpoint button lowers the setpoint back",
                Math.abs(controller.setpointC() - setpoint) < 1e-9);

        double kp = controller.kp();
        menu.clickMenuButton(fake, ControllerMenu.BUTTON_KP_PLUS);
        check("the Kp button changes the gain",
                Math.abs(controller.kp() - (kp + 0.5)) < 1e-9);
        menu.clickMenuButton(fake, ControllerMenu.BUTTON_KP_MINUS);

        // GUI sync: the update tag is the client-facing snapshot
        CompoundTag tag = controller.getUpdateTag();
        ControllerBlockEntity reloaded = new ControllerBlockEntity(
                new BlockPos(BASE_X + 1, BASE_Y, BASE_Z),
                level.getBlockState(new BlockPos(BASE_X + 1, BASE_Y, BASE_Z)));
        reloaded.load(tag);
        check("GUI update tag syncs the setpoint and gains",
                Math.abs(reloaded.setpointC() - controller.setpointC()) < 1e-9
                        && Math.abs(reloaded.kp() - controller.kp()) < 1e-9
                        && Math.abs(reloaded.ki() - controller.ki()) < 1e-9
                        && Math.abs(reloaded.kd() - controller.kd()) < 1e-9);
        check("GUI update tag syncs PV, SP, output and the analogue signal",
                Math.abs(reloaded.pvValue() - controller.pvValue()) < 1e-6
                        && Math.abs(reloaded.setpointC() - controller.setpointC()) < 1e-9
                        && Math.abs(reloaded.outputPercent() - controller.outputPercent()) < 1e-6
                        && reloaded.analogSignal() == controller.analogSignal());
        check("GUI update tag syncs mode, fault and sensor state",
                reloaded.mode() == controller.mode()
                        && reloaded.isFaulted() == controller.isFaulted()
                        && reloaded.sensorFound() == controller.sensorFound());

        // manual takeover starts from the current automatic output
        double automaticOutput = controller.outputPercent();
        menu.clickMenuButton(fake, ControllerMenu.BUTTON_TOGGLE_MODE);
        check("switching to MANUAL keeps the current output as the manual output ("
                        + String.format(Locale.ROOT, "%.2f%%/%.2f%%", controller.manualOutputPercent(),
                        automaticOutput) + ")",
                controller.mode() == PidController.Mode.MANUAL
                        && Math.abs(controller.manualOutputPercent() - automaticOutput) < 1e-6);
        // the manual output button moves by its documented 5 % step
        double manualBefore = controller.manualOutputPercent();
        menu.clickMenuButton(fake, ControllerMenu.BUTTON_MANUAL_PLUS);
        check(String.format(Locale.ROOT,
                        "the manual output button adds 5 %% (%.1f%% -> %.1f%%)",
                        manualBefore, controller.manualOutputPercent()),
                Math.abs(controller.manualOutputPercent() - (manualBefore + 5.0)) < 1e-6);
        // then set the exact value the signal assertion needs through the same
        // setter the menu button uses on the server
        controller.setManualOutputPercent(40.0);
        check("the manual output reaches exactly 40 % ("
                        + String.format(Locale.ROOT, "%.1f%%", controller.manualOutputPercent()) + ")",
                Math.abs(controller.manualOutputPercent() - 40.0) < 1e-6);
        tickScene(level, scene, CONTROL_TICKS);
        int manualSignal = controller.analogSignal();
        check("MANUAL drives the analogue output to signal 6 ("
                        + manualSignal + "/15)", manualSignal == 6);
        check("MANUAL is reflected by the redstone wiring ("
                        + level.getBestNeighborSignal(scene.mantlePos) + ")",
                level.getBestNeighborSignal(scene.mantlePos) == manualSignal);

        // auto takeover must not bump the output
        menu.clickMenuButton(fake, ControllerMenu.BUTTON_TOGGLE_MODE);
        check("switching back to AUTO re-enables the loop",
                controller.mode() == PidController.Mode.AUTO);
        tickScene(level, scene, CONTROL_TICKS);
        check("AUTO takeover is bumpless (signal " + manualSignal + " -> "
                        + controller.analogSignal() + ")",
                Math.abs(controller.analogSignal() - manualSignal) <= 1);

        // output limits apply to the manual path too
        controller.setOutputLimits(10.0, 80.0);
        controller.setMode(PidController.Mode.MANUAL);
        controller.setManualOutputPercent(100.0);
        tickScene(level, scene, CONTROL_TICKS);
        check("output limits clamp the manual path to 80 % (signal "
                        + controller.analogSignal() + "/15)", controller.analogSignal() == 12);
        controller.setOutputLimits(0.0, 100.0);
        controller.setMode(PidController.Mode.AUTO);

        menu.removed(fake);
        check("closing the menu releases the trend subscription ("
                        + TrendService.get(level).subscriberCount(menu.blockPos) + ")",
                TrendService.get(level).subscriberCount(menu.blockPos) == 0);
    }

    // ------------------------------------------------------------- fault safe ----

    private static void sensorFault(ServerLevel level)
    {
        Scene scene = scene(level);
        if (scene == null) return;
        ControllerBlockEntity controller = scene.controller;
        controller.setMode(PidController.Mode.AUTO);
        tickScene(level, scene, CONTROL_TICKS);
        double healthyOutput = controller.outputPercent();

        level.removeBlock(scene.vesselPos, false);
        tickScene(level, scene, CONTROL_TICKS);
        check("losing the sensor latches a fault", controller.isFaulted());
        check("the fault is reported as a missing sensor ("
                        + controller.faultReason() + ")", !controller.sensorFound());
        check("the fail-safe output is 0 % (was " + healthyOutput + " %)",
                controller.outputPercent() == 0.0);
        check("the fail-safe forces signal 0", controller.analogSignal() == 0);
        check("the fail-safe clears the redstone wiring",
                level.getBestNeighborSignal(scene.mantlePos) == 0);
        check("the active blockstate is off while faulted",
                !level.getBlockState(scene.controllerPos)
                        .getValue(com.chemical.block.ControllerBlock.ACTIVE));

        controller.acknowledgeFault();
        tickScene(level, scene, CONTROL_TICKS);
        check("a missing sensor re-faults after acknowledge", controller.isFaulted());

        // restore a sensor and acknowledge: the loop must recover cleanly
        level.setBlockAndUpdate(scene.vesselPos, ChemicalRegistries.VESSEL_BLOCKS.get("beaker")
                .get().defaultBlockState());
        VesselBlockEntity restored = level.getBlockEntity(scene.vesselPos)
                instanceof VesselBlockEntity vessel ? vessel : null;
        check("a replacement sensor vessel is present", restored != null);
        if (restored != null) restored.getContainer().insert("water", 200.0);
        controller.acknowledgeFault();
        tickScene(level, scene, CONTROL_TICKS);
        check("a recovered sensor clears the fault",
                controller.sensorFound() && !controller.isFaulted());
    }

    // ---------------------------------------------------------------- trends ----

    private static void trendService(ServerLevel level)
    {
        Scene scene = scene(level);
        if (scene == null) return;
        ControllerBlockEntity controller = scene.controller;
        ServerPlayer fake = FakePlayerFactory.getMinecraft(level);
        fake.moveTo(BASE_X + 1.5, BASE_Y + 0.5, BASE_Z + 0.5);
        TrendService service = TrendService.get(level);
        service.setPacketSink(ChemicalNetwork::sendTrend); // no real client in the test
        List<ChemicalNetwork.TrendDataS2C> packets = new ArrayList<>();
        service.setPacketSink((player, packet) -> packets.add(packet));

        ControllerMenu menu = new ControllerMenu(2, fake.getInventory(), scene.controllerPos);
        check("trend subscription is registered for the controller",
                service.isSubscribed(fake) && service.subscriberCount(scene.controllerPos) == 1);
        TrendRecorder recorder = service.recorder(scene.controllerPos);
        check("the service exposes the controller's own recorder",
                recorder == controller.trendRecorder());
        int recorded = recorder.size();

        for (int tick = 0; tick < 6; tick++) service.tick();
        check("the service replays the recorded window in bounded packets",
                !packets.isEmpty() && packets.get(0).count() <= TrendService.MAX_SAMPLES_PER_PACKET
                        && packets.get(0).reset()
                        && packets.get(0).channelCount() == 5
                        && scene.controllerPos.equals(packets.get(0).pos()));
        int replayed = packets.stream().mapToInt(ChemicalNetwork.TrendDataS2C::count).sum();
        check("the initial replay covers the " + recorded + " recorded samples (got "
                        + replayed + ")", replayed == recorded);
        long firstSequence = packets.get(0).firstSequence();
        ChemicalNetwork.TrendDataS2C first = packets.get(0);
        for (int sample = 0; sample < first.count(); sample++)
        {
            boolean sampleFinite = true;
            for (int channel = 0; channel < first.channelCount(); channel++)
                if (!Double.isFinite(first.value(sample, channel))) sampleFinite = false;
            check("initial trend sample " + sample + " is finite", sampleFinite);
            if (sample > 2) break; // three samples are enough for the log
        }
        check("the initial replay starts at the oldest stored sequence",
                firstSequence == recorder.oldestSequence());

        // wire format round trip
        ChemicalNetwork.TrendDataS2C decoded = roundTrip(first);
        check("trend packets survive the network codec",
                decoded.count() == first.count()
                        && decoded.channelCount() == first.channelCount()
                        && decoded.firstSequence() == first.firstSequence()
                        && decoded.reset() == first.reset()
                        && Math.abs(decoded.time(0) - first.time(0)) < 1e-4);

        // one new controller sample, then the incremental packet
        int packetsBefore = packets.size();
        tickScene(level, scene, CONTROL_TICKS);
        int ticks = 0;
        while (packets.size() == packetsBefore && ticks < 40)
        {
            service.tick();
            ticks++;
        }
        check("a new controller sample is pushed incrementally", packets.size() > packetsBefore);
        if (packets.size() > packetsBefore)
        {
            ChemicalNetwork.TrendDataS2C incremental = packets.get(packets.size() - 1);
            check("incremental packets do not reset the client window", !incremental.reset());
            check("incremental packets continue the sequence (" + incremental.firstSequence()
                            + " after " + (firstSequence + replayed) + ")",
                    incremental.firstSequence() == firstSequence + replayed);
        }
        int afterIncrement = packets.size();
        for (int tick = 0; tick < 5; tick++) service.tick();
        check("incremental packets are rate limited to 1 Hz",
                packets.size() == afterIncrement);
        menu.removed(fake);

        // a device without its own recorder is sampled only while subscribed
        BlockPos genericVessel = new BlockPos(BASE_X + 4, BASE_Y, BASE_Z);
        level.setBlockAndUpdate(genericVessel,
                ChemicalRegistries.VESSEL_BLOCKS.get("beaker").get().defaultBlockState());
        if (level.getBlockEntity(genericVessel) instanceof VesselBlockEntity vessel)
            vessel.getContainer().insert("water", 100.0);
        check("subscribing to a vessel without a recorder succeeds",
                service.subscribe(fake, genericVessel));
        for (int tick = 0; tick < 10; tick++) service.tick();
        TrendRecorder generic = service.recorder(genericVessel);
        check("the service recorder samples at 1 Hz, not every tick ("
                        + (generic == null ? "none" : generic.size()) + " samples / 10 ticks)",
                generic != null && generic.size() == 1);
        int extraTicks = 0;
        while (generic != null && generic.size() < 2 && extraTicks++ < 40)
            service.tick();
        check("a second sample appears after one simulated second ("
                        + (generic == null ? "none" : generic.size())
                        + " samples, " + extraTicks + " extra ticks)",
                generic != null && generic.size() == 2);
        check("the vessel adapter publishes 4 finite channels",
                generic != null && generic.channelCount() == 4
                        && finiteSnapshot(generic.snapshot()));
        service.unsubscribe(fake);
        check("an unsubscribed device recorder is dropped",
                service.recorder(genericVessel) == null);
        check("unsupported blocks cannot be subscribed",
                !service.subscribe(fake, new BlockPos(BASE_X, BASE_Y, BASE_Z + 6)));
        service.setPacketSink(null);
    }

    private static ChemicalNetwork.TrendDataS2C roundTrip(ChemicalNetwork.TrendDataS2C packet)
    {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        ChemicalNetwork.TrendDataS2C.encode(packet, buffer);
        return ChemicalNetwork.TrendDataS2C.decode(buffer);
    }

    private static boolean finiteSnapshot(TrendRecorder.Snapshot snapshot)
    {
        for (int index = 0; index < snapshot.count(); index++)
            for (int channel = 0; channel < snapshot.channelCount(); channel++)
                if (!Double.isFinite(snapshot.value(channel, index))) return false;
        return true;
    }

    // --------------------------------------------------------------- helpers ----

    /** The three placed blocks of the closed loop. */
    private static final class Scene
    {
        final VesselBlockEntity vessel;
        final MachineSettingsBlockEntity machine;
        final ControllerBlockEntity controller;
        final BlockPos mantlePos;
        final BlockPos vesselPos;
        final BlockPos controllerPos;

        Scene(VesselBlockEntity vessel, MachineSettingsBlockEntity machine,
              ControllerBlockEntity controller, BlockPos mantlePos, BlockPos vesselPos,
              BlockPos controllerPos)
        {
            this.vessel = vessel;
            this.machine = machine;
            this.controller = controller;
            this.mantlePos = mantlePos;
            this.vesselPos = vesselPos;
            this.controllerPos = controllerPos;
        }
    }

    private static Scene scene(ServerLevel level)
    {
        BlockPos mantlePos = new BlockPos(BASE_X, BASE_Y, BASE_Z);
        BlockPos vesselPos = mantlePos.above();
        BlockPos controllerPos = mantlePos.east();
        if (!(level.getBlockEntity(vesselPos) instanceof VesselBlockEntity vessel)) return null;
        if (!(level.getBlockEntity(mantlePos) instanceof MachineSettingsBlockEntity machine))
            return null;
        if (!(level.getBlockEntity(controllerPos) instanceof ControllerBlockEntity controller))
            return null;
        return new Scene(vessel, machine, controller, mantlePos, vesselPos, controllerPos);
    }

    private static Scene placeScene(ServerLevel level, int x, int z)
    {
        BlockPos base = new BlockPos(x, BASE_Y, z);
        for (BlockPos pos : BlockPos.betweenClosed(base.offset(-1, 0, -1), base.offset(2, 3, 1)))
            if (!level.getBlockState(pos).isAir())
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());

        Block mantle = ForgeRegistries.BLOCKS.getValue(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("chemical",
                        "heating_mantle"));
        if (mantle == null || mantle == Blocks.AIR)
        {
            check("heating mantle block is registered", false);
            return null;
        }
        level.setBlockAndUpdate(base, mantle.defaultBlockState());
        BlockPos vesselPos = base.above();
        level.setBlockAndUpdate(vesselPos, ChemicalRegistries.VESSEL_BLOCKS.get("beaker")
                .get().defaultBlockState());
        BlockPos controllerPos = base.east();
        level.setBlockAndUpdate(controllerPos,
                ChemicalRegistries.CONTROLLER_BLOCK.get().defaultBlockState());
        if (!(level.getBlockEntity(vesselPos) instanceof VesselBlockEntity vessel)
                || !(level.getBlockEntity(base) instanceof MachineSettingsBlockEntity machine)
                || !(level.getBlockEntity(controllerPos) instanceof ControllerBlockEntity controller))
        {
            check("closed-loop block entities were created", false);
            return null;
        }
        check("heating mantle, beaker and controller are placed", true);
        return new Scene(vessel, machine, controller, base, vesselPos, controllerPos);
    }

    /** Runs one block tick of every loop member, optionally recording the PV. */
    private static void tickScene(ServerLevel level, Scene scene, int ticks)
    {
        BlockState mantleState = level.getBlockState(scene.mantlePos);
        BlockState vesselState = level.getBlockState(scene.vesselPos);
        BlockState controllerState = level.getBlockState(scene.controllerPos);
        for (int tick = 0; tick < ticks; tick++)
        {
            MachineSettingsBlockEntity.tick(level, scene.mantlePos, mantleState, scene.machine);
            ControllerBlockEntity.tick(level, scene.controllerPos, controllerState, scene.controller);
            if (level.getBlockEntity(scene.vesselPos) instanceof VesselBlockEntity current
                    && !current.isRemoved())
                VesselBlockEntity.tick(level, scene.vesselPos, vesselState, current);
        }
    }

    private static ControllerBlockEntity controllerAt(ServerLevel level, BlockPos pos)
    {
        return level.getBlockEntity(pos) instanceof ControllerBlockEntity controller
                ? controller : null;
    }

    private static int CHECKS;

    private static void check(String name, boolean ok)
    {
        CHECKS++;
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }

    private static int FAILURES;
}
