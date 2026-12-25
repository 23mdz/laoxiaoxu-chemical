package com.chemical.testindustry;

import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.NamespacedId;
import com.chemical.api.SolverSpi;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.testindustry.block.RetortBlockEntity;
import com.chemical.testindustry.device.SinkFlowDevice;
import com.chemical.testindustry.flow.AddonFlowsheet;
import com.chemical.testindustry.world.WorldDeviceExample;
import com.chemical.testindustry.world.WorldDeviceExampleActionCodec;
import com.chemical.testindustry.world.WorldDeviceExampleBlockEntity;
import com.chemical.world.api.WorldDeviceActionEnvelope;
import com.chemical.world.api.WorldDeviceLifecycle;
import com.chemical.world.api.WorldDeviceRegistry;
import com.chemical.world.api.WorldDevices;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Machine-greppable load smoke for the addon.
 *
 * <p>At common setup it checks the Forge registries and the Chemical public
 * API registrations and logs a single {@code [TESTMOD-SMOKE] registration ...}
 * line (including the world-device example's own registry keys and descriptor
 * declaration). When the environment variable
 * {@code CHEMICAL_TEST_INDUSTRY_SMOKE=1}
 * is set, it additionally registers a server-lifecycle hook that:</p>
 * <ul>
 *   <li>runs the headless cross-mod flowsheet line inside the real server
 *       process with the addon solver and {@code chemical:sequential}
 *       (explicitly <em>headless, not in-world</em>), and</li>
 *   <li>places a retort block in a forced overworld chunk, lets the server
 *       tick it, verifies the block entity ticker charged it, logs the
 *       result and halts the server.</li>
 *   <li>places the example world-device block in the same forced chunk,
 *       verifies the platform binding state, the server ticker and one
 *       runtime action, then removes both blocks and halts the server.</li>
 * </ul>
 *
 * <p>The world-mutating part is disabled unless the environment variable is
 * set, so a normal install only logs the registration smoke. This is the
 * dedicated-server verification entry for the addon; a plain JUnit JVM cannot
 * run the frozen-registry binding or a real block placement.</p>
 *
 * <p>Run the dev dedicated server with the addon attached:</p>
 * <pre>
 * set CHEMICAL_TEST_INDUSTRY_SMOKE=1
 * gradlew.bat runServer -Ptestindustry
 * </pre>
 * <p>Use a throwaway dev world. The log lines starting with
 * {@code [TESTMOD-SMOKE]} and {@code [chemical_test_industry] world device}
 * are the evidence. This still does not verify a client screen, a real menu
 * open over the network, a server restart or a dual-side session.</p>
 */
public final class TestIndustrySmoke
{
    /** Environment variable that enables the world smoke. */
    public static final String ENV_SMOKE = "CHEMICAL_TEST_INDUSTRY_SMOKE";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final BlockPos SMOKE_POS = new BlockPos(0, 100, 0);
    private static final BlockPos SMOKE_DEVICE_POS = new BlockPos(1, 100, 0);
    private static final int SMOKE_TICKS = 40;
    private static final AtomicInteger TICKS = new AtomicInteger();
    private static volatile boolean smokeEnabled;
    private static volatile boolean worldSmokeDone;

    private TestIndustrySmoke()
    {
    }

    /** Called from the addon's common setup after every registration pass. */
    public static void afterRegistration(TestIndustryContent.Registration registration)
    {
        boolean modLoaded = ModList.get().getModContainerById(TestIndustryIds.MOD_ID).isPresent();
        boolean block = ForgeRegistries.BLOCKS.containsKey(retortId());
        boolean item = ForgeRegistries.ITEMS.containsKey(retortId());
        boolean blockEntity = ForgeRegistries.BLOCK_ENTITY_TYPES.containsKey(retortId());
        boolean menu = ForgeRegistries.MENU_TYPES.containsKey(retortId());
        ResourceLocation exampleId = exampleDeviceId();
        boolean exampleBlock = ForgeRegistries.BLOCKS.containsKey(exampleId);
        boolean exampleItem = ForgeRegistries.ITEMS.containsKey(exampleId);
        boolean exampleBlockEntity =
                ForgeRegistries.BLOCK_ENTITY_TYPES.containsKey(exampleId);
        boolean exampleMenu = ForgeRegistries.MENU_TYPES.containsKey(exampleId);
        boolean worldDeviceDeclared =
                WorldDevices.find(WorldDeviceExample.deviceId()).isPresent();
        boolean substance = ChemicalApi.substances()
                .find(NamespacedId.parse(TestIndustryIds.SUBSTANCE_DISTILLATE)).isPresent();
        boolean device = ChemicalApi.devices()
                .find(NamespacedId.parse(TestIndustryIds.DEVICE_RETORT)).isPresent();
        int ports = ChemicalApi.devices()
                .find(NamespacedId.parse(TestIndustryIds.DEVICE_RETORT))
                .map(registered -> registered.ports().size()).orElse(-1);
        boolean solver = ChemicalApi.solvers()
                .find(NamespacedId.parse(TestIndustryIds.SOLVER_SINGLE_PASS)).isPresent();
        boolean models = TestIndustryContent.modelIds().stream()
                .allMatch(model -> ApiExtensions.deviceModel(model).isPresent());
        boolean ok = modLoaded && block && item && blockEntity && menu && exampleBlock
                && exampleItem && exampleBlockEntity && exampleMenu && worldDeviceDeclared
                && substance && device && solver && ports == 4 && models;
        LOGGER.info("[TESTMOD-SMOKE] registration {} mod={} block={} item={} block_entity={} menu={} "
                        + "example_block={} example_item={} example_block_entity={} example_menu={} "
                        + "world_device_declared={} "
                        + "substance={} device={} solver={} ports={} models={} api={} "
                        + "chemicalBaseExtended={}",
                ok ? "OK" : "FAIL", modLoaded, block, item, blockEntity, menu, exampleBlock,
                exampleItem, exampleBlockEntity, exampleMenu, worldDeviceDeclared,
                substance, device, solver, ports, models, ChemicalApi.versionString(),
                registration.chemicalBaseExtended());
        if (!ok) throw new IllegalStateException("[TESTMOD-SMOKE] addon registration checks failed");
        smokeEnabled = enabled();
        if (!smokeEnabled) return;
        LOGGER.info("[TESTMOD-SMOKE] world smoke enabled via {}; server hook registered", ENV_SMOKE);
        MinecraftForge.EVENT_BUS.addListener(TestIndustrySmoke::onServerStarted);
        MinecraftForge.EVENT_BUS.addListener(TestIndustrySmoke::onServerTick);
    }

    private static void onServerStarted(ServerStartedEvent event)
    {
        MinecraftServer server = event.getServer();
        runHeadlessLine();
        ServerLevel level = server.overworld();
        boolean forced = level.setChunkForced(0, 0, true);
        Optional<WorldDeviceRegistry.Entry> worldDeviceBinding = WorldDeviceExample.binding();
        boolean worldDeviceBound = worldDeviceBinding.isPresent()
                && worldDeviceBinding.get().bound();
        LOGGER.info("[TESTMOD-SMOKE] world_device bound={} state={} failure={}",
                worldDeviceBound,
                worldDeviceBinding.map(entry -> entry.state()).orElse(null),
                worldDeviceBinding.map(entry -> entry.failure()).orElse(null));
        if (!worldDeviceBound)
        {
            LOGGER.error("[TESTMOD-SMOKE] world_device FAIL binding={}", worldDeviceBinding);
            server.halt(false);
            return;
        }
        BlockState state = TestIndustryRegistries.RETORT_BLOCK.get().defaultBlockState();
        boolean wasRetort = level.getBlockState(SMOKE_POS).is(TestIndustryRegistries.RETORT_BLOCK.get());
        boolean placed = level.setBlockAndUpdate(SMOKE_POS, state);
        boolean present = wasRetort || placed
                || level.getBlockState(SMOKE_POS).is(TestIndustryRegistries.RETORT_BLOCK.get());
        BlockEntity blockEntity = level.getBlockEntity(SMOKE_POS);
        if (blockEntity instanceof RetortBlockEntity retort)
        {
            // A previous smoke run may have persisted the block; reset the
            // fields so the ticker check below is a real fresh signal.
            retort.setMode(0);
            retort.setChargePermille(0);
            retort.setCompletedBatches(0);
            retort.setChanged();
        }
        TICKS.set(0);
        worldSmokeDone = false;
        LOGGER.info("[TESTMOD-SMOKE] world_smoke place forced={} already_or_placed={} block_entity={} pos={}",
                forced, present, blockEntity == null ? "null" : blockEntity.getClass().getSimpleName(),
                SMOKE_POS);
        if (!present || !(blockEntity instanceof RetortBlockEntity))
        {
            LOGGER.error("[TESTMOD-SMOKE] world_smoke FAIL present={} block_entity={}",
                    present, blockEntity);
            server.halt(false);
            return;
        }
        BlockState exampleState =
                TestIndustryRegistries.EXAMPLE_DEVICE_BLOCK.get().defaultBlockState();
        boolean examplePlaced = level.setBlockAndUpdate(SMOKE_DEVICE_POS, exampleState);
        boolean examplePresent = level.getBlockState(SMOKE_DEVICE_POS)
                .is(TestIndustryRegistries.EXAMPLE_DEVICE_BLOCK.get());
        BlockEntity exampleEntity = level.getBlockEntity(SMOKE_DEVICE_POS);
        LOGGER.info("[TESTMOD-SMOKE] world_device place forced={} placed={} present={} block_entity={} pos={}",
                forced, examplePlaced, examplePresent,
                exampleEntity == null ? "null" : exampleEntity.getClass().getSimpleName(),
                SMOKE_DEVICE_POS);
        if (!examplePresent || !(exampleEntity instanceof WorldDeviceExampleBlockEntity))
        {
            LOGGER.error("[TESTMOD-SMOKE] world_device place FAIL present={} block_entity={}",
                    examplePresent, exampleEntity);
            level.setBlockAndUpdate(SMOKE_POS, Blocks.AIR.defaultBlockState());
            level.setChunkForced(0, 0, false);
            server.halt(false);
            return;
        }
    }

    private static void onServerTick(TickEvent.ServerTickEvent event)
    {
        if (!smokeEnabled || worldSmokeDone || event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        if (server == null) return;
        int ticks = TICKS.incrementAndGet();
        if (ticks < SMOKE_TICKS) return;
        worldSmokeDone = true;
        ServerLevel level = server.overworld();
        BlockState state = level.getBlockState(SMOKE_POS);
        BlockEntity blockEntity = level.getBlockEntity(SMOKE_POS);
        boolean blockOk = state.is(TestIndustryRegistries.RETORT_BLOCK.get());
        boolean retortOk = false;
        if (blockEntity instanceof RetortBlockEntity retort)
        {
            boolean tickerOk = retort.chargePermille() > 0 || retort.completedBatches() > 0;
            LOGGER.info("[TESTMOD-SMOKE] world_ticker ticks={} block={} charge={} batches={} "
                            + "temperatureC={} ticker={}",
                    ticks, blockOk, retort.chargePermille(), retort.completedBatches(),
                    retort.lastTemperatureC(), tickerOk ? "OK" : "FAIL");
            retortOk = blockOk && tickerOk;
        }
        else
        {
            LOGGER.error("[TESTMOD-SMOKE] DONE FAIL block_entity={}", blockEntity);
        }
        BlockEntity exampleEntity = level.getBlockEntity(SMOKE_DEVICE_POS);
        boolean exampleOk = false;
        if (exampleEntity instanceof WorldDeviceExampleBlockEntity example)
        {
            boolean usable = example.boundDevice().isPresent() && example.usable();
            boolean active = example.lifecycleState() == WorldDeviceLifecycle.ACTIVE;
            int deviceTicks = example.ticks();
            boolean actionAccepted = example.notifyAction(new WorldDeviceActionEnvelope(
                    WorldDeviceExample.deviceId(), SMOKE_DEVICE_POS,
                    WorldDeviceExample.actionId(),
                    WorldDeviceExampleActionCodec.CODEC_VERSION,
                    WorldDeviceExample.actionCodec().encode(2)));
            boolean levelOk = example.level() == 2;
            exampleOk = usable && active && deviceTicks > 0 && actionAccepted && levelOk;
            LOGGER.info("[TESTMOD-SMOKE] world_device lifecycle usable={} state={} ticks={} "
                            + "actionAccepted={} level={} ok={}",
                    usable, example.lifecycleState(), deviceTicks, actionAccepted,
                    example.level(), exampleOk ? "OK" : "FAIL");
        }
        else
        {
            LOGGER.error("[TESTMOD-SMOKE] world_device lifecycle FAIL block_entity={}",
                    exampleEntity);
        }
        LOGGER.info("[TESTMOD-SMOKE] {}", retortOk && exampleOk ? "DONE OK" : "DONE FAIL");
        // Leave the dev world as we found it and release the forced chunk.
        level.setBlockAndUpdate(SMOKE_POS, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(SMOKE_DEVICE_POS, Blocks.AIR.defaultBlockState());
        level.setChunkForced(0, 0, false);
        server.halt(false);
    }

    /**
     * Runs the Chemical-water -> addon-retort -> addon-distillate flowsheet
     * inside this server process with both registered solvers. This is a
     * headless flowsheet run, not a world/network transfer.
     */
    private static void runHeadlessLine()
    {
        try
        {
            Line addonLine = line();
            SolverSpi addonSolver = ChemicalApi.solvers()
                    .require(NamespacedId.parse(TestIndustryIds.SOLVER_SINGLE_PASS));
            SolveReport addonReport = addonSolver.solve(addonLine.sheet(), 0.05);
            SinkFlowDevice.Snapshot snapshot = addonLine.sink().lastInput();
            double distillate = snapshot == null ? -1.0
                    : snapshot.flows().getOrDefault(TestIndustryIds.SUBSTANCE_DISTILLATE, -1.0);
            double water = snapshot == null ? -1.0
                    : snapshot.flows().getOrDefault(TestIndustryIds.BUILTIN_WATER_SPECIES, 0.0);
            double total = snapshot == null ? -1.0
                    : snapshot.flows().values().stream().mapToDouble(Double::doubleValue).sum();
            LOGGER.info("[TESTMOD-SMOKE] headless_line solver={} status={} distillate={} water={} "
                            + "total={} (headless, not in-world)",
                    addonSolver.id(), addonReport.status(), distillate, water, total);

            Line chemicalLine = line();
            SolverSpi chemicalSolver = ChemicalApi.solvers().defaultSolver().orElseThrow();
            SolveReport chemicalReport = chemicalSolver.solve(chemicalLine.sheet(), 0.05);
            SinkFlowDevice.Snapshot chemicalSnapshot = chemicalLine.sink().lastInput();
            double chemicalDistillate = chemicalSnapshot == null ? -1.0
                    : chemicalSnapshot.flows().getOrDefault(
                    TestIndustryIds.SUBSTANCE_DISTILLATE, -1.0);
            LOGGER.info("[TESTMOD-SMOKE] headless_line solver={} status={} distillate={} "
                            + "(headless, not in-world)",
                    chemicalSolver.id(), chemicalReport.status(), chemicalDistillate);

            boolean ok = addonReport.converged() && chemicalReport.converged()
                    && Math.abs(distillate - 2.0) < 1.0e-9
                    && Math.abs(water - 0.0) < 1.0e-9
                    && Math.abs(total - 2.0) < 1.0e-9
                    && Math.abs(chemicalDistillate - 2.0) < 1.0e-9;
            LOGGER.info("[TESTMOD-SMOKE] headless_line {}", ok ? "OK" : "FAIL");
        }
        catch (RuntimeException error)
        {
            LOGGER.error("[TESTMOD-SMOKE] headless_line FAIL {}", error.toString(), error);
        }
    }

    private static Line line()
    {
        SinkFlowDevice sink = (SinkFlowDevice) ApiExtensions
                .deviceModel(TestIndustryIds.MODEL_SINK).orElseThrow().create("sink", Map.of());
        AddonFlowsheet sheet = new AddonFlowsheet()
                .addDevice(ApiExtensions.deviceModel(TestIndustryIds.MODEL_WATER_FEED).orElseThrow()
                        .create("feed", Map.of("flowMolPerS", 2.0)))
                .addDevice(ApiExtensions.deviceModel(TestIndustryIds.MODEL_RETORT).orElseThrow()
                        .create("retort", Map.of("recovery", 1.0)))
                .addDevice(sink)
                .connect("feed-retort", "feed", "liquid_out", "retort", "liquid_in")
                .connect("retort-sink", "retort", "liquid_out", "sink", "liquid_in");
        return new Line(sheet, sink);
    }

    private static boolean enabled()
    {
        String value = System.getenv(ENV_SMOKE);
        return "1".equals(value) || "true".equalsIgnoreCase(value);
    }

    private static ResourceLocation retortId()
    {
        return new ResourceLocation(TestIndustryIds.MOD_ID, "retort");
    }

    private static ResourceLocation exampleDeviceId()
    {
        return ResourceLocation.fromNamespaceAndPath(TestIndustryIds.MOD_ID, "example_device");
    }

    private record Line(AddonFlowsheet sheet, SinkFlowDevice sink)
    {
    }
}
