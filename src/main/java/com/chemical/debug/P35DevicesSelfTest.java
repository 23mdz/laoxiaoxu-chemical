package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.flowsheet.FlowsheetRun;
import com.chemical.apparatus.flowsheet.FlowsheetScheduler;
import com.chemical.apparatus.flowsheet.ThermoAdapters;
import com.chemical.apparatus.flowsheet.WorldCstrReactionModel;
import com.chemical.apparatus.flowsheet.WorldFlowDevice;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.block.P35ProcessBlock;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.pfr.PfrDevice;
import com.chemical.menu.ProcessMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * P3.5 in-world acceptance tests for the new continuous devices
 * ({@code pfr_reactor}, {@code extractor}, {@code crystallizer}, {@code dryer}).
 *
 * <p>Every scenario runs on a real {@link ServerLevel}: the directional blocks
 * are placed in a forced chunk with an explicit {@code facing}, charged through
 * the world container, the flowsheet scheduler compiles the port graph from the
 * world blocks and the fixed 0.5 s step drives the actual {@code core/unitop}
 * device. The suite covers, per device:</p>
 * <ul>
 *   <li>placement, charging, parameters and the compiled flowsheet (ports and
 *       OBSERVE-by-default / commit transport);</li>
 *   <li>the live metrics + diagnostics panel and the client update-tag round
 *       trip (the same data the ProcessScreen renders);</li>
 *   <li>save/reload of the block entity and of the dropped-item NBT;</li>
 *   <li>the {@code facing} / {@code active} blockstate and the structured
 *       diagnostic path with recovery;</li>
 *   <li>PFR agreement with a directly evaluated core {@link PfrDevice};
 *       material balance of the extractor / crystalliser / dryer and the dryer
 *       energy account.</li>
 * </ul>
 */
public final class P35DevicesSelfTest
{
    private static final int TICKS_PER_STEP = FlowsheetScheduler.STEP_TICKS;
    private static final double PFR_MIXTURE_ML_PER_MOL = 118.35;
    private static final double ETHANOL_G_PER_MOL = 46.07;
    private static final double ACETIC_G_PER_MOL = 60.05;
    private static final double SULFURIC_G_PER_MOL = 98.08 * 0.051;
    private static final double ESTER_G_PER_MOL = 88.11;

    private static final double EXTRACT_FEED_WATER_G = 900.0;
    private static final double EXTRACT_FEED_ACID_G = 100.0;
    private static final double EXTRACT_SOLVENT_G = 4_000.0;
    private static final double CRYSTAL_WATER_G = 1_000.0;
    private static final double CRYSTAL_KNO3_G = 900.0;
    private static final double DRYER_WATER_G = 700.0;
    private static final double DRYER_NACL_G = 300.0;

    private static int FAILURES;
    private static ServerLevel level;
    private static BlockPos base;
    private static int chunkX;
    private static int chunkZ;

    private P35DevicesSelfTest()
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
        ChemicalMod.LOGGER.info("=== Chemical P3.5 devices (PFR/extractor/crystallizer/dryer) tests ===");
        level = serverLevel;
        try
        {
            BlockPos spawn = level.getSharedSpawnPos();
            chunkX = (spawn.getX() >> 4) + 56;
            chunkZ = (spawn.getZ() >> 4) + 56;
            base = new BlockPos(chunkX * 16 + 4, 110, chunkZ * 16 + 1);
            level.setChunkForced(chunkX, chunkZ, true);
            level.getChunk(chunkX, chunkZ);
            clearArea();
            NetworkScheduler.resetForTests(level);

            pfrLine();
            extractorLine();
            crystallizerLine();
            dryerLine();
            flashSinglePhaseLine();
            multiInletLine();
            extractorTargetIsolation();
            parameterLabels();
        }
        catch (RuntimeException exception)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] P3.5 device test threw", exception);
        }
        finally
        {
            try
            {
                level.setChunkForced(chunkX, chunkZ, false);
            }
            catch (RuntimeException ignored)
            {
                // hygiene only
            }
            ChemicalMod.LOGGER.info("=== P3.5 device tests done, {} failure(s) ===", FAILURES);
        }
        return FAILURES;
    }

    // ------------------------------------------------------------- layout ----

    private static BlockPos at(int x, int y, int z)
    {
        return base.offset(x, y, z);
    }

    private static void clearArea()
    {
        for (int x = -2; x <= 8; x++)
            for (int y = -2; y <= 16; y++)
                for (int z = -1; z <= 14; z++)
                    level.setBlockAndUpdate(base.offset(x, y, z), Blocks.AIR.defaultBlockState());
    }

    private static Block processBlock(String id)
    {
        Item item = ChemicalRegistries.PROCESS_ITEMS.get(id).get();
        if (!(item instanceof BlockItem blockItem))
            throw new IllegalStateException("not a process block item: " + id);
        return blockItem.getBlock();
    }

    private static BlockState processState(String id, Direction facing)
    {
        BlockState state = processBlock(id).defaultBlockState();
        if (state.hasProperty(P35ProcessBlock.FACING))
            state = state.setValue(P35ProcessBlock.FACING, facing);
        return state;
    }

    private static BlockState pumpState(Direction facing)
    {
        Item item = ChemicalRegistries.apparatusItem("pump");
        if (!(item instanceof BlockItem blockItem)) throw new IllegalStateException("no pump item");
        return blockItem.getBlock().defaultBlockState()
                .setValue(com.chemical.block.PumpBlock.FACING, facing)
                .setValue(com.chemical.block.PumpBlock.EXTRACT, true);
    }

    private static void place(String id, BlockPos pos, Direction facing)
    {
        level.setBlockAndUpdate(pos, processState(id, facing));
    }

    private static void placePump(BlockPos pos, Direction facing)
    {
        level.setBlockAndUpdate(pos, pumpState(facing));
    }

    private static ContinuousProcessBlockEntity processAt(BlockPos pos)
    {
        return level.getBlockEntity(pos) instanceof ContinuousProcessBlockEntity be ? be : null;
    }

    private static PumpBlockEntity pumpAt(BlockPos pos)
    {
        return level.getBlockEntity(pos) instanceof PumpBlockEntity pump ? pump : null;
    }

    private static void tickNetwork(int ticks)
    {
        for (int i = 0; i < ticks; i++) NetworkScheduler.tick(level);
    }

    private static FlowsheetRun runAt(BlockPos pos)
    {
        return FlowsheetScheduler.runAt(level, pos).orElse(null);
    }

    /** Places the line, lets the scheduler compile it and returns the run. */
    private static FlowsheetRun compileLine(BlockPos origin, BlockPos devicePos)
    {
        NetworkScheduler.invalidate(level, origin);
        tickNetwork(2);
        return runAt(devicePos);
    }

    private static boolean enableCommit(BlockPos pos)
    {
        return FlowsheetScheduler.setCommitMode(level, pos, true);
    }

    private static void checkCompiled(String name, FlowsheetRun run, int nodes, int devices)
    {
        check(name + " compiles the world port graph (" + (run == null ? "no run"
                        : run.stats().nodes() + " nodes / "
                        + (run.flowsheet() == null ? 0 : run.flowsheet().devices().size()) + " devices")
                        + ")",
                run != null && run.flowsheet() != null && run.stats().nodes() == nodes
                        && run.flowsheet().devices().size() == devices);
    }

    private static void checkObserve(String name, FlowsheetRun run, ContinuousProcessBlockEntity feed)
    {
        if (run == null || feed == null)
        {
            check(name + " OBSERVE check setup", false);
            return;
        }
        check(name + " starts in OBSERVE mode (commit off)", !run.commitMode());
        double before = feed.getContainer().getTotalMass();
        tickNetwork(TICKS_PER_STEP);
        FlowsheetRun observed = runAt(feed.getBlockPos());
        check(name + " OBSERVE solves without writing the world ("
                        + String.format(Locale.ROOT, "%.3f", before) + " -> "
                        + String.format(Locale.ROOT, "%.3f", feed.getContainer().getTotalMass()) + " g)",
                Math.abs(before - feed.getContainer().getTotalMass()) < 1.0e-9
                        && observed != null && observed.status() == SolveStatus.CONVERGED);
    }

    private static void checkActive(String name, BlockPos pos, boolean expected)
    {
        ContinuousProcessBlockEntity be = processAt(pos);
        if (be == null)
        {
            check(name + " active blockstate setup", false);
            return;
        }
        ContinuousProcessBlockEntity.tick(level, pos, level.getBlockState(pos), be);
        BlockState state = level.getBlockState(pos);
        check(name + " active blockstate is " + (expected ? "on" : "off"),
                state.hasProperty(P35ProcessBlock.ACTIVE)
                        && state.getValue(P35ProcessBlock.ACTIVE) == expected);
        check(name + " facing blockstate preserved",
                state.hasProperty(P35ProcessBlock.FACING)
                        && state.getValue(P35ProcessBlock.FACING) == Direction.EAST);
    }

    private static double metric(ContinuousProcessBlockEntity be, String key)
    {
        if (be == null) return Double.NaN;
        String value = be.metrics().get(key);
        if (value == null) return Double.NaN;
        try
        {
            return Double.parseDouble(value);
        }
        catch (NumberFormatException exception)
        {
            return Double.NaN;
        }
    }

    private static boolean hasCode(List<Diagnostic> diagnostics, String code)
    {
        for (Diagnostic diagnostic : diagnostics)
            if (diagnostic.code().equals(code)) return true;
        return false;
    }

    /** Logs the solver diagnostics (used on the failure paths of this suite). */
    private static void logRun(String name, FlowsheetRun run)
    {
        if (run == null)
        {
            ChemicalMod.LOGGER.warn("[{}] no flowsheet run", name);
            return;
        }
        ChemicalMod.LOGGER.warn("[{}] status={} commit={} paused={} diagnostics={}", name,
                run.status(), run.commitMode(), run.paused(), run.diagnostics().size());
        for (Diagnostic diagnostic : run.diagnostics())
            ChemicalMod.LOGGER.warn("[{}]   {}: {}", name, diagnostic.code(), diagnostic.message());
    }

    private static double relative(double a, double b)
    {
        if (!Double.isFinite(a) || !Double.isFinite(b)) return Double.POSITIVE_INFINITY;
        return Math.abs(a - b) / Math.max(1.0e-12, Math.abs(b));
    }

    private static String fmt(double value, int decimals)
    {
        return String.format(Locale.ROOT, "%." + decimals + "f", value);
    }

    private static double moles(String substance, double grams)
    {
        double molar = SubstanceManager.getOrFallback(substance).molarMass();
        return grams / (molar > 1.0e-9 ? molar : 1.0);
    }

    private static void charge(ContinuousProcessBlockEntity be, double celsius, Object... gramsPerSubstance)
    {
        be.getContainer().clear();
        for (int index = 0; index + 1 < gramsPerSubstance.length; index += 2)
        {
            String id = String.valueOf(gramsPerSubstance[index]);
            double grams = ((Number) gramsPerSubstance[index + 1]).doubleValue();
            be.getContainer().insert(id, grams);
        }
        be.getContainer().setTemperature(celsius);
    }

    private static void chargePfrMixture(ContinuousProcessBlockEntity be, double volumeMl, double celsius)
    {
        double moles = volumeMl / PFR_MIXTURE_ML_PER_MOL;
        charge(be, celsius,
                "ethanol", ETHANOL_G_PER_MOL * moles,
                "acetic_acid", ACETIC_G_PER_MOL * moles,
                "sulfuric_acid", SULFURIC_G_PER_MOL * moles);
    }

    private static WorldFlowDevice flowDevice(FlowsheetRun run, BlockPos pos)
    {
        if (run == null) return null;
        for (WorldFlowDevice device : run.devices())
            if (device.pos().equals(pos)) return device;
        return null;
    }

    private static boolean hasPorts(WorldFlowDevice device, List<String> inputs, List<String> outputs)
    {
        if (device == null) return false;
        return device.inputPortNames().containsAll(inputs)
                && device.outputPortNames().containsAll(outputs);
    }

    // ------------------------------------------------------------ PFR line ----

    private static final int PFR_Z = 0;
    private static BlockPos pfrFeedTank() { return at(2, 0, PFR_Z); }
    private static BlockPos pfrPump() { return at(3, 0, PFR_Z); }
    private static BlockPos pfrReactor() { return at(4, 0, PFR_Z); }
    private static BlockPos pfrProduct() { return at(5, 0, PFR_Z); }

    private static void pfrLine()
    {
        ChemicalMod.LOGGER.info("--- PFR reactor line ---");
        place("process_tank", pfrFeedTank(), Direction.EAST);
        placePump(pfrPump(), Direction.WEST);
        place("pfr_reactor", pfrReactor(), Direction.EAST);
        place("process_tank", pfrProduct(), Direction.EAST);
        ContinuousProcessBlockEntity feed = processAt(pfrFeedTank());
        ContinuousProcessBlockEntity pfr = processAt(pfrReactor());
        if (feed == null || pfr == null)
        {
            check("PFR line built", false);
            return;
        }
        chargePfrMixture(feed, 3_000.0, 80.0);
        chargePfrMixture(pfr, 800.0, 80.0);
        pfr.setTargetTemperatureC(80.0);
        pfr.setSetting(ContinuousProcessBlockEntity.SEGMENT_COUNT, 20.0);
        pfr.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 101_325.0);
        PumpBlockEntity pump = pumpAt(pfrPump());
        if (pump != null) pump.setSpeedRpm(60);
        double initialMass = feed.getContainer().getTotalMass() + pfr.getContainer().getTotalMass();

        FlowsheetRun run = compileLine(pfrFeedTank(), pfrReactor());
        checkCompiled("PFR line", run, 4, 4);
        checkObserve("PFR line", run, feed);
        check("PFR line accepts commit mode", enableCommit(pfrReactor()));
        tickNetwork(TICKS_PER_STEP * 16);

        feed = processAt(pfrFeedTank());
        pfr = processAt(pfrReactor());
        ContinuousProcessBlockEntity product = processAt(pfrProduct());
        run = runAt(pfrReactor());
        if (feed == null || pfr == null || product == null || run == null)
        {
            check("PFR line after run setup", false);
            return;
        }
        check("PFR line solved converged (" + run.status() + ")", run.status() == SolveStatus.CONVERGED);
        if (run.status() != SolveStatus.CONVERGED) logRun("PFR", run);
        check("PFR unit publishes the running status (" + pfr.status() + ")",
                "running".equals(pfr.status()));
        check("PFR reactor holdup produced ethyl acetate ("
                        + fmt(pfr.getContainer().getMass("ethyl_acetate"), 1) + " g)",
                pfr.getContainer().getMass("ethyl_acetate") > 20.0);
        check("PFR product tank collected ethyl acetate ("
                        + fmt(product.getContainer().getMass("ethyl_acetate"), 1) + " g)",
                product.getContainer().getMass("ethyl_acetate") > 20.0);
        check("PFR publishes a positive residence time ("
                        + pfr.metrics().get("residence_time_s") + " s)",
                metric(pfr, "residence_time_s") > 0.1);
        check("PFR publishes the configured cascade size ("
                        + pfr.metrics().get("segments") + " segments)",
                Math.abs(metric(pfr, "segments") - 20.0) < 1.0e-9);
        check("PFR holdup temperature follows the isothermal setpoint ("
                        + fmt(pfr.getContainer().getTemperature(), 2) + " C)",
                Math.abs(pfr.getContainer().getTemperature() - 80.0) < 2.0);
        double inGrams = metric(pfr, "feed_g_s");
        double outGrams = metric(pfr, "outlet_g_s");
        check("PFR feed and outlet mass flow agree (in " + fmt(inGrams, 2) + " g/s, out "
                        + fmt(outGrams, 2) + " g/s)",
                inGrams > 50.0 && relative(outGrams, inGrams) < 1.0e-3);
        double finalMass = feed.getContainer().getTotalMass() + pfr.getContainer().getTotalMass()
                + product.getContainer().getTotalMass()
                + (pumpAt(pfrPump()) == null ? 0.0 : pumpAt(pfrPump()).getTank().getTotalMass());
        check("PFR line mass balance (initial " + fmt(initialMass, 2) + " g, final "
                        + fmt(finalMass, 2) + " g)",
                Math.abs(initialMass - finalMass) < 2.0);
        check("PFR line exposes its ports (in west / out east)",
                hasPorts(flowDevice(run, pfrReactor()), List.of("west"), List.of("east")));
        checkActive("PFR", pfrReactor(), true);
        pfrMatchesCore(feed, pfr);
        panelSync("PFR", pfr);
        saveReload("PFR", pfrReactor());

        // diagnostic: a reactor without the required pre-charged holdup
        level.setBlockAndUpdate(pfrReactor(), Blocks.AIR.defaultBlockState());
        NetworkScheduler.invalidate(level, pfrReactor());
        level.setBlockAndUpdate(pfrReactor(), processState("pfr_reactor", Direction.EAST));
        NetworkScheduler.invalidate(level, pfrReactor());
        tickNetwork(TICKS_PER_STEP);
        run = runAt(pfrReactor());
        ContinuousProcessBlockEntity empty = processAt(pfrReactor());
        if (run == null || !hasCode(run.diagnostics(), "PFR_NO_HOLDUP"))
        {
            logRun("PFR (empty)", run);
            ChemicalMod.LOGGER.warn("[PFR (empty)] be status={} metrics={}",
                    empty == null ? "no be" : empty.status(),
                    empty == null ? "-" : empty.metrics());
        }
        check("PFR without holdup reports PFR_NO_HOLDUP (status "
                        + (run == null ? "no run" : run.status()) + ")",
                run != null && hasCode(run.diagnostics(), "PFR_NO_HOLDUP"));
        check("PFR error is published to the GUI panel (status "
                        + (empty == null ? "no be" : empty.status()) + ")",
                empty != null && "error".equals(empty.status())
                        && "PFR_NO_HOLDUP".equals(empty.metrics().get("error")));
        checkActive("PFR (empty)", pfrReactor(), false);
    }

    /**
     * The Minecraft adapter must reproduce the core {@link PfrDevice} exactly:
     * evaluate the core device directly with the same holdup, feed composition
     * and parameters and compare the interface values the GUI publishes.
     */
    private static void pfrMatchesCore(ContinuousProcessBlockEntity feed, ContinuousProcessBlockEntity pfr)
    {
        double feedFlow = metric(pfr, "in_mol_s");
        double publishedTau = metric(pfr, "residence_time_s");
        double publishedOutlet = metric(pfr, "out_mol_s");
        double publishedTemperature = metric(pfr, "outlet_temp_k");
        if (!(feedFlow > 0.0) || !(publishedTau > 0.0) || !(publishedOutlet > 0.0)
                || !Double.isFinite(publishedTemperature))
        {
            check("PFR core comparison setup (metrics present)", false);
            return;
        }
        Map<String, Double> feedGrams = feed.getContainer().getContents();
        double feedMoles = 0.0;
        for (Map.Entry<String, Double> entry : feedGrams.entrySet())
            feedMoles += moles(entry.getKey(), entry.getValue());
        ArrayMaterialStream feedStream = new ArrayMaterialStream();
        for (Map.Entry<String, Double> entry : feedGrams.entrySet())
        {
            double flow = moles(entry.getKey(), entry.getValue()) / feedMoles * feedFlow;
            if (flow > 0.0) feedStream.setMolarFlow(new SpeciesId(entry.getKey()), flow);
        }
        feedStream.setTemperatureK(feed.getContainer().getTemperature() + 273.15);
        feedStream.setPressurePa(101_325.0);
        feedStream.setPhase(Phase.LIQUID);

        ArrayInventory holdup = new ArrayInventory();
        for (Map.Entry<String, Double> entry : pfr.getContainer().getContents().entrySet())
        {
            double mol = moles(entry.getKey(), entry.getValue());
            if (mol > 0.0) holdup.add(new SpeciesId(entry.getKey()), mol);
        }
        holdup.setTemperatureK(pfr.getContainer().getTemperature() + 273.15);
        holdup.setPressurePa(101_325.0);
        holdup.setPhase(Phase.LIQUID);
        ArrayMaterialStream outlet = new ArrayMaterialStream();
        LinkedHashMap<String, Double> parameters = new LinkedHashMap<>();
        parameters.put(PfrDevice.PARAMETER_TEMPERATURE, pfr.targetTemperatureK());
        parameters.put(PfrDevice.PARAMETER_SEGMENT_COUNT, (double) pfr.segmentCount());
        parameters.put(PfrDevice.PARAMETER_PRESSURE, pfr.pressurePa());
        PfrDevice core = new PfrDevice("p35-pfr-direct", ThermoAdapters.enthalpy(),
                ThermoAdapters.energyBalance(), new WorldCstrReactionModel());
        try
        {
            core.evaluate(new DeviceContext("p35-pfr-direct", 0.5,
                    Map.of("in", feedStream), Map.of("out", outlet), holdup, parameters));
        }
        catch (DeviceException exception)
        {
            check("PFR core comparison evaluates", false);
            return;
        }
        ChemicalMod.LOGGER.info("[PFR] adapter: tau={} out={} T={} | core: tau={} out={} T={}",
                fmt(publishedTau, 6), fmt(publishedOutlet, 6), fmt(publishedTemperature, 4),
                fmt(core.residenceTimeSeconds(), 6), fmt(outlet.totalMolarFlow(), 6),
                fmt(core.outletTemperatureK(), 4));
        check("PFR adapter residence time matches the core (adapter " + fmt(publishedTau, 4)
                        + " s, core " + fmt(core.residenceTimeSeconds(), 4) + " s)",
                relative(core.residenceTimeSeconds(), publishedTau) < 1.0e-3);
        check("PFR adapter outlet flow matches the core (adapter " + fmt(publishedOutlet, 6)
                        + ", core " + fmt(outlet.totalMolarFlow(), 6) + " mol/s)",
                relative(outlet.totalMolarFlow(), publishedOutlet) < 1.0e-3);
        check("PFR adapter outlet temperature matches the core (delta "
                        + fmt(Math.abs(core.outletTemperatureK() - publishedTemperature), 6) + " K)",
                Math.abs(core.outletTemperatureK() - publishedTemperature) < 0.05);
        String target = pfr.metrics().get("target_species");
        if (target != null)
        {
            MaterialStream coreOutlet = core.lastOutlet().orElse(null);
            double coreTarget = coreOutlet == null ? Double.NaN
                    : coreOutlet.molarFlow(new SpeciesId(target));
            check("PFR adapter target flow matches the core (" + target + ": adapter "
                            + pfr.metrics().get("target_out_mol_s") + ", core "
                            + fmt(coreTarget, 6) + " mol/s)",
                    relative(coreTarget, metric(pfr, "target_out_mol_s")) < 1.0e-3);
        }
    }

    // ------------------------------------------------------- extractor line ----

    private static final int EXTRACT_Z = 4;
    private static BlockPos extractFeedTank() { return at(2, 0, EXTRACT_Z); }
    private static BlockPos extractFeedPump() { return at(3, 0, EXTRACT_Z); }
    private static BlockPos extractor() { return at(4, 0, EXTRACT_Z); }
    private static BlockPos extractTank() { return at(5, 0, EXTRACT_Z); }
    private static BlockPos extractRaffinateTank() { return at(4, -1, EXTRACT_Z); }
    private static BlockPos extractSolventTank() { return at(4, 1, EXTRACT_Z - 1); }
    private static BlockPos extractSolventPump() { return at(4, 1, EXTRACT_Z); }

    private static void extractorLine()
    {
        ChemicalMod.LOGGER.info("--- extractor line ---");
        place("process_tank", extractFeedTank(), Direction.EAST);
        placePump(extractFeedPump(), Direction.WEST);
        place("extractor", extractor(), Direction.EAST);
        place("process_tank", extractTank(), Direction.EAST);
        place("process_tank", extractRaffinateTank(), Direction.EAST);
        place("process_tank", extractSolventTank(), Direction.EAST);
        placePump(extractSolventPump(), Direction.NORTH);
        ContinuousProcessBlockEntity feed = processAt(extractFeedTank());
        ContinuousProcessBlockEntity solvent = processAt(extractSolventTank());
        ContinuousProcessBlockEntity unit = processAt(extractor());
        if (feed == null || solvent == null || unit == null)
        {
            check("extractor line built", false);
            return;
        }
        charge(feed, 25.0, "water", EXTRACT_FEED_WATER_G, "acetic_acid", EXTRACT_FEED_ACID_G);
        charge(solvent, 25.0, "ethyl_acetate", EXTRACT_SOLVENT_G);
        unit.setTargetTemperatureC(25.0);
        unit.setSetting(ContinuousProcessBlockEntity.STAGES, 3.0);
        unit.setSetting(ContinuousProcessBlockEntity.EXTRACT_K, 6.0);
        unit.setSolute("acetic_acid");
        PumpBlockEntity feedPump = pumpAt(extractFeedPump());
        if (feedPump != null) feedPump.setSpeedRpm(60);
        PumpBlockEntity solventPump = pumpAt(extractSolventPump());
        if (solventPump != null) solventPump.setSpeedRpm(60);
        double initialMass = feed.getContainer().getTotalMass() + solvent.getContainer().getTotalMass();

        FlowsheetRun run = compileLine(extractFeedTank(), extractor());
        checkCompiled("extractor line", run, 7, 7);
        check("extractor port graph uses the documented faces (feed west, solvent up, "
                        + "extract east, raffinate down)",
                hasPorts(flowDevice(run, extractor()), List.of("west", "up"),
                        List.of("east", "down")));
        checkObserve("extractor line", run, feed);
        double extractBaseline = metric(processAt(extractor()), "extract_total_g");
        double raffinateBaseline = metric(processAt(extractor()), "raffinate_total_g");
        check("extractor line accepts commit mode", enableCommit(extractor()));
        tickNetwork(TICKS_PER_STEP * 6);

        feed = processAt(extractFeedTank());
        solvent = processAt(extractSolventTank());
        unit = processAt(extractor());
        ContinuousProcessBlockEntity extract = processAt(extractTank());
        ContinuousProcessBlockEntity raffinate = processAt(extractRaffinateTank());
        run = runAt(extractor());
        if (feed == null || solvent == null || unit == null || extract == null || raffinate == null
                || run == null)
        {
            check("extractor line after run setup", false);
            return;
        }
        check("extractor line solved converged (" + run.status() + ")", run.status() == SolveStatus.CONVERGED);
        check("extractor publishes the extracting status (" + unit.status() + ")",
                "extracting".equals(unit.status()));
        double fraction = metric(unit, "extraction_fraction");
        ChemicalMod.LOGGER.info("[EXTRACT] stages={} K={} fraction={} extract={} g raffinate={} g",
                unit.metrics().get("stages"), unit.metrics().get("distribution_k"),
                unit.metrics().get("extraction_fraction"),
                unit.metrics().get("extract_total_g"), unit.metrics().get("raffinate_total_g"));
        check("extractor extracted most of the acetic acid (X=" + fmt(fraction, 4) + ")",
                fraction > 0.45);
        double acidInExtract = extract.getContainer().getMass("acetic_acid");
        double acidInRaffinate = raffinate.getContainer().getMass("acetic_acid");
        check("extract is acid-enriched (extract " + fmt(acidInExtract, 2) + " g vs raffinate "
                        + fmt(acidInRaffinate, 2) + " g)",
                acidInExtract > acidInRaffinate + 10.0);
        check("extractor material balance closes (feed - extract - raffinate = "
                        + unit.metrics().get("mass_balance_g_s") + " g/s)",
                Math.abs(metric(unit, "mass_balance_g_s")) < 0.01);
        double metricExtract = metric(unit, "extract_total_g") - extractBaseline;
        double metricRaffinate = metric(unit, "raffinate_total_g") - raffinateBaseline;
        check("extractor routed masses match the product tanks (extract " + fmt(metricExtract, 1)
                        + "/" + fmt(extract.getContainer().getTotalMass(), 1) + " g, raffinate "
                        + fmt(metricRaffinate, 1) + "/" + fmt(raffinate.getContainer().getTotalMass(), 1) + " g)",
                Math.abs(metricExtract - extract.getContainer().getTotalMass()) < 1.0
                        && Math.abs(metricRaffinate - raffinate.getContainer().getTotalMass()) < 1.0);
        double finalMass = feed.getContainer().getTotalMass() + solvent.getContainer().getTotalMass()
                + extract.getContainer().getTotalMass() + raffinate.getContainer().getTotalMass()
                + pumpMass(extractFeedPump()) + pumpMass(extractSolventPump());
        check("extractor line mass balance (initial " + fmt(initialMass, 2) + " g, final "
                        + fmt(finalMass, 2) + " g)",
                Math.abs(initialMass - finalMass) < 1.0);
        checkActive("extractor", extractor(), true);
        panelSync("extractor", unit);
        saveReload("extractor", extractor());
        check("extractor solute parameter survives save/reload",
                "acetic_acid".equals(processAt(extractor()).solute()));

        // the scheduler's unload pause must keep the holdup and resume cleanly
        check("extractor run can be paused for an unloaded chunk",
                FlowsheetScheduler.pauseForUnload(level, extractor()));
        FlowsheetRun paused = runAt(extractor());
        check("extractor run reports PAUSED_UNLOADED while a device is unloaded",
                paused != null && paused.status() == SolveStatus.PAUSED_UNLOADED);
        tickNetwork(2);
        FlowsheetRun resumed = runAt(extractor());
        check("extractor run resumes and verifies the topology after the pause",
                resumed != null && resumed.status() == SolveStatus.CONVERGED
                        && resumed.topologyRestored());

        // diagnostic: no solvent feed must be explicit, not a fake split
        level.setBlockAndUpdate(extractSolventPump(), Blocks.AIR.defaultBlockState());
        NetworkScheduler.invalidate(level, extractor());
        tickNetwork(TICKS_PER_STEP);
        run = runAt(extractor());
        unit = processAt(extractor());
        if (run == null || !hasCode(run.diagnostics(), "SEP_EXTRACTOR_NO_SOLVENT"))
            logRun("extractor no-solvent", run);
        check("extractor without solvent reports SEP_EXTRACTOR_NO_SOLVENT",
                run != null && hasCode(run.diagnostics(), "SEP_EXTRACTOR_NO_SOLVENT"));
        check("extractor diagnostics reach the GUI panel",
                unit != null && "error".equals(unit.status())
                        && "SEP_EXTRACTOR_NO_SOLVENT".equals(unit.metrics().get("error")));
        level.setBlockAndUpdate(extractSolventPump(), pumpState(Direction.NORTH));
        NetworkScheduler.invalidate(level, extractor());
        tickNetwork(TICKS_PER_STEP * 2);
        run = runAt(extractor());
        check("extractor recovers after the solvent feed returns ("
                        + (run == null ? "no run" : run.status()) + ")",
                run != null && run.status() == SolveStatus.CONVERGED);

        // P3.5-8: 120 s (240 fixed steps) world-container conservation, first
        // with equal pump speeds (the supported rig operating point) and then
        // with the server rig's differential speeds (2/5 rpm) to cover the
        // pass-through case of two pumps that do not share one budget.
        extractorLongRun("equal pumps", 2, 2, 240);
        extractorLongRun("differential pumps", 2, 5, 240);
        extractorStarvedPhase();
        extractorCapacityFullPhase();
    }

    /**
     * P3.9-9: a full product container must pause the network with an explicit
     * diagnostic and keep all material, not fail with CAPACITY_EXCEEDED and not
     * drop the stream. Draining the container resumes the same run.
     */
    private static void extractorCapacityFullPhase()
    {
        ChemicalMod.LOGGER.info("--- extractor product-tank capacity pause ---");
        ContinuousProcessBlockEntity feed = processAt(extractFeedTank());
        ContinuousProcessBlockEntity solvent = processAt(extractSolventTank());
        ContinuousProcessBlockEntity extract = processAt(extractTank());
        PumpBlockEntity feedPump = pumpAt(extractFeedPump());
        PumpBlockEntity solventPump = pumpAt(extractSolventPump());
        if (feed == null || solvent == null || extract == null
                || feedPump == null || solventPump == null)
        {
            check("extractor capacity-pause setup", false);
            return;
        }
        charge(feed, 25.0, "water", EXTRACT_FEED_WATER_G, "acetic_acid", EXTRACT_FEED_ACID_G);
        charge(solvent, 25.0, "ethyl_acetate", EXTRACT_SOLVENT_G);
        extract.getContainer().clear();
        feedPump.getTank().clear();
        solventPump.getTank().clear();
        feedPump.setSpeedRpm(2);
        solventPump.setSpeedRpm(2);
        FlowsheetScheduler.setCommitMode(level, extractor(), true);
        NetworkScheduler.invalidate(level, extractor());
        tickNetwork(2);
        tickNetwork(TICKS_PER_STEP * 2);
        // fill the extract tank to its capacity: the next fixed step cannot be
        // absorbed by the product tank any more
        double leftover = extract.getContainer().insert("ethyl_acetate", 20_000.0);
        double startWorld = extractorRigMass();
        int startSteps = runAt(extractor()).stepCount();
        tickNetwork(TICKS_PER_STEP * 6);
        FlowsheetRun blocked = runAt(extractor());
        double endWorld = extractorRigMass();
        if (blocked == null)
        {
            check("extractor capacity-pause run exists", false);
            return;
        }
        check("full extract tank keeps the network CONVERGED (" + blocked.status() + ")",
                blocked.status() == SolveStatus.CONVERGED);
        check("full extract tank reports a controlled pause (capacityBlocked="
                        + blocked.capacityBlocked() + ")",
                blocked.capacityBlocked());
        check("full extract tank publishes OUTLET_CAPACITY_FULL",
                hasCode(blocked.diagnostics(), FlowsheetRun.CODE_OUTLET_CAPACITY_FULL));
        check("full extract tank does not lose world mass (drift "
                        + fmt(endWorld - startWorld, 3) + " g)",
                Math.abs(endWorld - startWorld) < 1.0e-6);
        check("full extract tank does not advance simulation steps ("
                        + startSteps + " -> " + blocked.stepCount() + ")",
                blocked.stepCount() == startSteps);
        check("full extract tank keeps its filled holdup (" + fmt(leftover, 1) + " g rejected)",
                leftover > 0.0);
        int blockedSteps = blocked.stepCount();

        // drain the product tank: the same run must resume automatically
        extract.getContainer().clear();
        tickNetwork(TICKS_PER_STEP * 6);
        FlowsheetRun resumed = runAt(extractor());
        if (resumed == null)
        {
            check("extractor capacity-pause resume setup", false);
            return;
        }
        check("drained extract tank resumes the network (" + resumed.status() + ")",
                resumed.status() == SolveStatus.CONVERGED && !resumed.capacityBlocked());
        check("drained extract tank advances simulation steps ("
                        + blockedSteps + " -> " + resumed.stepCount() + ")",
                resumed.stepCount() > blockedSteps);
        check("drained extract tank accepts product again ("
                        + fmt(extract.getContainer().getTotalMass(), 1) + " g)",
                extract.getContainer().getTotalMass() > 1.0);
    }

    /**
     * Recharges the extractor rig, runs {@code steps} fixed 0.5 s steps in
     * commit mode and checks that the world containers conserve mass.
     *
     * <p>The rig contains every container of the network: feed tank, both pump
     * tanks (even though a pump tank is water-only), the extractor holdup, the
     * extract tank and the raffinate tank. The extractor has no vent/open
     * outlet, so the balance must be closed (unlike the dryer).</p>
     */
    private static void extractorLongRun(String label, int feedRpm, int solventRpm, int steps)
    {
        ContinuousProcessBlockEntity feed = processAt(extractFeedTank());
        ContinuousProcessBlockEntity solvent = processAt(extractSolventTank());
        ContinuousProcessBlockEntity unit = processAt(extractor());
        ContinuousProcessBlockEntity extract = processAt(extractTank());
        ContinuousProcessBlockEntity raffinate = processAt(extractRaffinateTank());
        PumpBlockEntity feedPump = pumpAt(extractFeedPump());
        PumpBlockEntity solventPump = pumpAt(extractSolventPump());
        if (feed == null || solvent == null || unit == null || extract == null
                || raffinate == null || feedPump == null || solventPump == null)
        {
            check("extractor long run (" + label + ") setup", false);
            return;
        }
        charge(feed, 25.0, "water", EXTRACT_FEED_WATER_G, "acetic_acid", EXTRACT_FEED_ACID_G);
        charge(solvent, 25.0, "ethyl_acetate", EXTRACT_SOLVENT_G);
        extract.getContainer().clear();
        raffinate.getContainer().clear();
        feedPump.getTank().clear();
        solventPump.getTank().clear();
        feedPump.setSpeedRpm(feedRpm);
        solventPump.setSpeedRpm(solventRpm);
        unit.setTargetTemperatureC(25.0);
        unit.setSetting(ContinuousProcessBlockEntity.STAGES, 3.0);
        unit.setSetting(ContinuousProcessBlockEntity.EXTRACT_K, 6.0);
        unit.setSolute("acetic_acid");
        FlowsheetScheduler.setCommitMode(level, extractor(), true);
        NetworkScheduler.invalidate(level, extractor());
        tickNetwork(2);

        double startMass = extractorRigMass();
        double startSolventMass = extractorRigSpeciesMass("ethyl_acetate");
        double startSolventTank = solvent.getContainer().getMass("ethyl_acetate");
        for (int step = 1; step <= steps; step++)
        {
            tickNetwork(TICKS_PER_STEP);
            if (step % 40 == 0)
            {
                ChemicalMod.LOGGER.info("[EXTRACT-LONG {}] step={} world={} g solventTank={} g "
                                + "extractTank={} g raffTank={} g pumpSolvent={} g "
                                + "adapter feed={} mol/s solvent={} mol/s extract={} mol/s",
                        label, step, fmt(extractorRigMass(), 3),
                        fmt(solvent.getContainer().getMass("ethyl_acetate"), 3),
                        fmt(extract.getContainer().getTotalMass(), 3),
                        fmt(raffinate.getContainer().getTotalMass(), 3),
                        fmt(solventPump.getTank().getTotalMass(), 3),
                        unit.metrics().get("feed_mol_s"), unit.metrics().get("solvent_mol_s"),
                        unit.metrics().get("extract_mol_s"));
            }
        }
        FlowsheetRun run = runAt(extractor());
        unit = processAt(extractor());
        double endMass = extractorRigMass();
        double endSolventMass = extractorRigSpeciesMass("ethyl_acetate");
        double solventDrainedMl = (startSolventTank
                - solvent.getContainer().getMass("ethyl_acetate")) / 0.902;
        double extractSolventMl = extract.getContainer().getMass("ethyl_acetate") / 0.902;
        double pumpFlowedMl = solventDrainedMl;
        StringBuilder state = new StringBuilder();
        state.append("feed ").append(fmt(feed.getContainer().getTotalMass(), 1)).append(" g, solvent ")
                .append(fmt(solvent.getContainer().getMass("ethyl_acetate"), 1)).append(" g, extract ")
                .append(fmt(extract.getContainer().getTotalMass(), 1)).append(" g, raffinate ")
                .append(fmt(raffinate.getContainer().getTotalMass(), 1)).append(" g");
        ChemicalMod.LOGGER.info("[EXTRACT-LONG {}] {} steps: world {} -> {} g (drift {}, EtOAc drift {}), "
                        + "solvent pump moved {} mL but the extract tank received {} mL EtOAc; "
                        + "adapter mass balance {} g/s; status {}",
                label, steps, fmt(startMass, 3), fmt(endMass, 3), fmt(endMass - startMass, 3),
                fmt(endSolventMass - startSolventMass, 3), fmt(pumpFlowedMl, 1),
                fmt(extractSolventMl, 1), unit == null ? "-" : unit.metrics().get("mass_balance_g_s"),
                run == null ? "no run" : run.status());
        check("extractor long run (" + label + ", " + steps + " steps) solves converged ("
                        + (run == null ? "no run" : run.status()) + ")",
                run != null && run.status() == SolveStatus.CONVERGED);
        check("extractor long run (" + label + ") closed world mass balance ("
                        + state + ", drift " + fmt(endMass - startMass, 2) + " g)",
                Math.abs(endMass - startMass) < 1.0);
        check("extractor long run (" + label + ") closed ethyl-acetate balance (drift "
                        + fmt(endSolventMass - startSolventMass, 2) + " g)",
                Math.abs(endSolventMass - startSolventMass) < 1.0);
        check("extractor long run (" + label + ") adapter stream balance closes ("
                        + (unit == null ? "-" : unit.metrics().get("mass_balance_g_s")) + " g/s)",
                unit != null && Math.abs(metric(unit, "mass_balance_g_s")) < 0.01);
        check("extractor long run (" + label + ") routed totals match the product tanks",
                extract.getContainer().getTotalMass() > 1.0
                        && Math.abs(metric(unit, "extract_total_g")
                        - extract.getContainer().getTotalMass()) < 1.0
                        && Math.abs(metric(unit, "raffinate_total_g")
                        - raffinate.getContainer().getTotalMass()) < 1.0);
    }

    private static double extractorRigMass()
    {
        double mass = 0.0;
        for (BlockPos pos : List.of(extractFeedTank(), extractSolventTank(), extractor(),
                extractTank(), extractRaffinateTank()))
        {
            ContinuousProcessBlockEntity be = processAt(pos);
            if (be != null) mass += be.getContainer().getTotalMass();
        }
        return mass + pumpMass(extractFeedPump()) + pumpMass(extractSolventPump());
    }

    private static double extractorRigSpeciesMass(String species)
    {
        double mass = 0.0;
        for (BlockPos pos : List.of(extractFeedTank(), extractSolventTank(), extractor(),
                extractTank(), extractRaffinateTank()))
        {
            ContinuousProcessBlockEntity be = processAt(pos);
            if (be != null) mass += be.getContainer().getMass(species);
        }
        PumpBlockEntity feedPump = pumpAt(extractFeedPump());
        if (feedPump != null) mass += feedPump.getTank().getMass(species);
        PumpBlockEntity solventPump = pumpAt(extractSolventPump());
        if (solventPump != null) mass += solventPump.getTank().getMass(species);
        return mass;
    }

    /**
     * P3.9-7 soak regression: an extractor whose feed tank ran dry while the
     * solvent pump still runs must not fail the plant. It routes the solvent
     * through the extract outlet (mass stays in the world) and publishes the
     * explicit {@code SEP_EXTRACTOR_NO_FEED} diagnostic.
     */
    private static void extractorStarvedPhase()
    {
        ChemicalMod.LOGGER.info("--- extractor starved feed (solvent bypass) ---");
        ContinuousProcessBlockEntity feed = processAt(extractFeedTank());
        ContinuousProcessBlockEntity solvent = processAt(extractSolventTank());
        ContinuousProcessBlockEntity unit = processAt(extractor());
        ContinuousProcessBlockEntity extract = processAt(extractTank());
        PumpBlockEntity feedPump = pumpAt(extractFeedPump());
        PumpBlockEntity solventPump = pumpAt(extractSolventPump());
        if (feed == null || solvent == null || unit == null || extract == null
                || feedPump == null || solventPump == null)
        {
            check("extractor starved-feed setup", false);
            return;
        }
        charge(feed, 25.0, "water", EXTRACT_FEED_WATER_G, "acetic_acid", EXTRACT_FEED_ACID_G);
        charge(solvent, 25.0, "ethyl_acetate", EXTRACT_SOLVENT_G);
        extract.getContainer().clear();
        feedPump.getTank().clear();
        solventPump.getTank().clear();
        feedPump.setSpeedRpm(2);
        solventPump.setSpeedRpm(2);
        unit.setSolute("acetic_acid");
        FlowsheetScheduler.setCommitMode(level, extractor(), true);
        NetworkScheduler.invalidate(level, extractor());
        tickNetwork(2);
        tickNetwork(TICKS_PER_STEP * 2);
        // the feed tank runs dry, the solvent pump keeps running
        feed.getContainer().clear();
        double startWorld = extractorRigMass();
        double startExtract = extract.getContainer().getTotalMass();
        double startSolvent = solvent.getContainer().getMass("ethyl_acetate");
        tickNetwork(TICKS_PER_STEP * 20);
        FlowsheetRun run = runAt(extractor());
        unit = processAt(extractor());
        double endWorld = extractorRigMass();
        double endExtract = extract.getContainer().getTotalMass();
        double endSolvent = solvent.getContainer().getMass("ethyl_acetate");
        if (run == null || unit == null)
        {
            check("extractor starved-feed run exists", false);
            return;
        }
        if (run.status() != SolveStatus.CONVERGED) logRun("extractor starved feed", run);
        double moved = startSolvent - endSolvent;
        double gained = endExtract - startExtract;
        check("extractor with an empty feed keeps the run CONVERGED (" + run.status() + ")",
                run.status() == SolveStatus.CONVERGED);
        check("extractor with an empty feed does not lose world mass (drift "
                        + fmt(endWorld - startWorld, 3) + " g)",
                Math.abs(endWorld - startWorld) < 1.0);
        check("extractor with an empty feed bypasses the solvent to the extract tank ("
                        + fmt(moved, 1) + " g moved, " + fmt(gained, 1) + " g received)",
                moved > 1.0 && Math.abs(moved - gained) < 1.0);
        check("extractor with an empty feed reports SEP_EXTRACTOR_NO_FEED",
                unit.diagnostics().stream().anyMatch(line -> line.contains("SEP_EXTRACTOR_NO_FEED")));
        check("extractor with an empty feed keeps its configured solute ("
                        + unit.metrics().get("solute") + ")",
                "acetic_acid".equals(unit.metrics().get("solute")));
        check("extractor with an empty feed publishes the bypass status (" + unit.status() + ")",
                "bypass".equals(unit.status()));

        // auto mode with no separable component must be an explicit diagnostic,
        // not a silent solvent pick
        unit.setSolute("");
        charge(feed, 25.0, "water", EXTRACT_FEED_WATER_G, "ethyl_acetate", 100.0);
        charge(solvent, 25.0, "ethyl_acetate", EXTRACT_SOLVENT_G);
        NetworkScheduler.invalidate(level, extractor());
        tickNetwork(TICKS_PER_STEP * 3);
        FlowsheetRun autoRun = runAt(extractor());
        if (autoRun == null)
        {
            check("extractor auto-no-solute run exists", false);
            return;
        }
        if (autoRun.status() != SolveStatus.DEVICE_FAILED) logRun("extractor auto no solute", autoRun);
        check("extractor auto mode without a separable feed component fails explicitly ("
                        + autoRun.status() + ")",
                autoRun.status() == SolveStatus.DEVICE_FAILED);
        check("extractor auto mode without a separable feed component reports "
                        + "SEP_EXTRACTOR_NO_SOLUTE",
                hasCode(autoRun.diagnostics(), "SEP_EXTRACTOR_NO_SOLUTE"));
        unit.setSolute("acetic_acid");
        charge(feed, 25.0, "water", EXTRACT_FEED_WATER_G, "acetic_acid", EXTRACT_FEED_ACID_G);
        tickNetwork(TICKS_PER_STEP * 3);
        FlowsheetRun recoveredRun = runAt(extractor());
        check("extractor recovers after auto mode finds a separable solute ("
                        + (recoveredRun == null ? "no run" : recoveredRun.status()) + ")",
                recoveredRun != null && recoveredRun.status() == SolveStatus.CONVERGED);
    }

    // --------------------------------- extractor solute vs plant target ----

    private static final int TARGET_Z = 2;
    private static BlockPos targetFeedTank() { return at(1, 0, TARGET_Z); }
    private static BlockPos targetFeedPump() { return at(2, 0, TARGET_Z); }
    private static BlockPos targetCstr() { return at(3, 0, TARGET_Z); }
    private static BlockPos targetCollector() { return at(4, 0, TARGET_Z); }
    private static BlockPos targetExtractPump() { return at(5, 0, TARGET_Z); }
    private static BlockPos targetExtractor() { return at(6, 0, TARGET_Z); }
    private static BlockPos targetSolventPump() { return at(6, 1, TARGET_Z); }
    private static BlockPos targetSolventTank() { return at(6, 1, TARGET_Z - 1); }
    private static BlockPos targetExtractTank() { return at(7, 0, TARGET_Z); }
    private static BlockPos targetRaffinateTank() { return at(6, -1, TARGET_Z); }

    /**
     * P3.9-7: the extractor's solute comes from its own {@code solute} parameter
     * (or from auto mode), never from the plant's shared target, even when an
     * upstream CSTR in the same flowsheet runs esterification
     * (target = ethyl_acetate). Auto mode must pick a feed component with
     * extraction data that the solvent can actually take out.
     */
    private static void extractorTargetIsolation()
    {
        ChemicalMod.LOGGER.info("--- extractor solute vs plant target ---");
        place("process_tank", targetFeedTank(), Direction.EAST);
        placePump(targetFeedPump(), Direction.WEST);
        place("cstr_reactor", targetCstr(), Direction.NORTH);
        place("process_tank", targetCollector(), Direction.EAST);
        placePump(targetExtractPump(), Direction.WEST);
        place("extractor", targetExtractor(), Direction.EAST);
        place("process_tank", targetSolventTank(), Direction.EAST);
        placePump(targetSolventPump(), Direction.NORTH);
        place("process_tank", targetExtractTank(), Direction.EAST);
        place("process_tank", targetRaffinateTank(), Direction.EAST);
        ContinuousProcessBlockEntity feed = processAt(targetFeedTank());
        ContinuousProcessBlockEntity cstr = processAt(targetCstr());
        ContinuousProcessBlockEntity collector = processAt(targetCollector());
        ContinuousProcessBlockEntity extractorBE = processAt(targetExtractor());
        ContinuousProcessBlockEntity solvent = processAt(targetSolventTank());
        PumpBlockEntity feedPump = pumpAt(targetFeedPump());
        PumpBlockEntity extractPump = pumpAt(targetExtractPump());
        PumpBlockEntity solventPump = pumpAt(targetSolventPump());
        if (feed == null || cstr == null || collector == null || extractorBE == null
                || solvent == null || feedPump == null || extractPump == null
                || solventPump == null)
        {
            check("extractor target-isolation line built", false);
            return;
        }
        // the P3.4-C line charge: esterification mixture + sulfuric acid catalyst
        charge(feed, 20.0, "ethanol", 1_563.313, "acetic_acid", 6_113.107,
                "sulfuric_acid", 361.760);
        charge(cstr, 80.0, "ethanol", 44.093, "acetic_acid", 1_585.018,
                "ethyl_acetate", 1_036.338, "water", 211.949, "sulfuric_acid", 135.595);
        cstr.setTargetTemperatureC(80.0);
        cstr.setSetting(ContinuousProcessBlockEntity.CONTROLLER_MAX_W, 50_000.0);
        charge(solvent, 25.0, "ethyl_acetate", 2_000.0);
        extractorBE.setTargetTemperatureC(25.0);
        extractorBE.setSetting(ContinuousProcessBlockEntity.STAGES, 3.0);
        extractorBE.setSetting(ContinuousProcessBlockEntity.EXTRACT_K, 6.0);
        extractorBE.setSolute("acetic_acid");
        feedPump.setSpeedRpm(20);
        extractPump.setSpeedRpm(20);
        solventPump.setSpeedRpm(5);
        FlowsheetRun run = compileLine(targetFeedTank(), targetExtractor());
        checkCompiled("extractor target-isolation line", run, 10, 10);
        check("extractor target-isolation line accepts commit mode",
                enableCommit(targetExtractor()));
        tickNetwork(TICKS_PER_STEP * 6);
        run = runAt(targetExtractor());
        cstr = processAt(targetCstr());
        extractorBE = processAt(targetExtractor());
        if (run == null || cstr == null || extractorBE == null)
        {
            check("extractor target-isolation run exists", false);
            return;
        }
        if (run.status() != SolveStatus.CONVERGED) logRun("extractor target isolation", run);
        String plantTarget = cstr.metrics().get("target_species");
        check("upstream CSTR publishes the ethyl-acetate plant target ("
                        + plantTarget + ")",
                "ethyl_acetate".equals(plantTarget));
        check("extractor keeps its configured acetic-acid solute with target=ethyl_acetate ("
                        + extractorBE.metrics().get("solute") + ")",
                "acetic_acid".equals(extractorBE.metrics().get("solute")));
        check("extractor stays CONVERGED with target=ethyl_acetate (" + run.status() + ")",
                run.status() == SolveStatus.CONVERGED);
        check("extractor target-isolation line runs the extracting status ("
                        + extractorBE.status() + ")",
                "extracting".equals(extractorBE.status()));

        // auto mode: feed contains the plant target/solvent as a trace (the CSTR
        // product) but the solvent phase is ethyl acetate. It must pick the
        // acetic acid that actually distributes, not ethyl acetate.
        extractorBE.setSolute("");
        feedPump.setSpeedRpm(0);
        charge(collector, 25.0, "water", 900.0, "acetic_acid", 100.0, "ethyl_acetate", 10.0);
        tickNetwork(TICKS_PER_STEP * 4);
        run = runAt(targetExtractor());
        extractorBE = processAt(targetExtractor());
        if (run == null || extractorBE == null)
        {
            check("extractor auto-solute run exists", false);
            return;
        }
        if (run.status() != SolveStatus.CONVERGED) logRun("extractor auto solute", run);
        check("extractor auto mode ignores target=ethyl_acetate and picks acetic_acid ("
                        + extractorBE.metrics().get("solute") + ")",
                "acetic_acid".equals(extractorBE.metrics().get("solute")));
        check("extractor auto mode stays CONVERGED (" + run.status() + ")",
                run.status() == SolveStatus.CONVERGED);

        // explicit solute is device NBT, including the dropped item and update tag
        extractorBE.setSolute("acetic_acid");
        CompoundTag saved = extractorBE.saveWithoutMetadata();
        CompoundTag item = extractorBE.saveProcessData();
        CompoundTag update = extractorBE.getUpdateTag();
        check("extractor stores the configured solute in its own NBT (saved '"
                        + saved.getString("solute") + "', update '" + update.getString("solute")
                        + "', item '" + item.getString("solute") + "')",
                "acetic_acid".equals(saved.getString("solute"))
                        && "acetic_acid".equals(update.getString("solute"))
                        && "acetic_acid".equals(item.getString("solute")));
        ContinuousProcessBlockEntity dropped = new ContinuousProcessBlockEntity(
                targetExtractor().east(), level.getBlockState(targetExtractor()));
        dropped.loadProcessData(item);
        check("extractor dropped item keeps the configured solute ("
                        + dropped.solute() + ")", "acetic_acid".equals(dropped.solute()));

        // explicit solute that is not in the feed must be an explicit diagnostic
        extractorBE.setSolute("benzene");
        tickNetwork(TICKS_PER_STEP * 3);
        run = runAt(targetExtractor());
        extractorBE = processAt(targetExtractor());
        if (run == null || extractorBE == null)
        {
            check("extractor missing-solute run exists", false);
            return;
        }
        if (run.status() != SolveStatus.CONVERGED) logRun("extractor missing solute", run);
        check("extractor with an absent configured solute fails explicitly ("
                        + run.status() + ")", run.status() == SolveStatus.DEVICE_FAILED);
        check("extractor with an absent configured solute reports SEP_EXTRACTOR_SOLUTE_ABSENT",
                hasCode(run.diagnostics(), "SEP_EXTRACTOR_SOLUTE_ABSENT"));
        check("extractor absent-solute diagnostic reaches the GUI panel ("
                        + extractorBE.metrics().get("error") + ")",
                "SEP_EXTRACTOR_SOLUTE_ABSENT".equals(extractorBE.metrics().get("error"))
                        && extractorBE.diagnostics().stream()
                        .anyMatch(line -> line.contains("SEP_EXTRACTOR_SOLUTE_ABSENT")));
        extractorBE.setSolute("acetic_acid");
        tickNetwork(TICKS_PER_STEP * 3);
        run = runAt(targetExtractor());
        check("extractor recovers after the configured solute returns ("
                        + (run == null ? "no run" : run.status()) + ")",
                run != null && run.status() == SolveStatus.CONVERGED);
    }

    private static double pumpMass(BlockPos pos)
    {
        PumpBlockEntity pump = pumpAt(pos);
        return pump == null ? 0.0 : pump.getTank().getTotalMass();
    }

    // ----------------------------------------------------- crystallizer line ----

    private static final int CRYSTAL_Z = 8;
    private static BlockPos crystalFeedTank() { return at(2, 0, CRYSTAL_Z); }
    private static BlockPos crystalPump() { return at(3, 0, CRYSTAL_Z); }
    private static BlockPos crystallizer() { return at(4, 0, CRYSTAL_Z); }
    private static BlockPos crystalMotherTank() { return at(5, 0, CRYSTAL_Z); }
    private static BlockPos crystalSolidTank() { return at(4, -1, CRYSTAL_Z); }

    private static void crystallizerLine()
    {
        ChemicalMod.LOGGER.info("--- crystallizer line ---");
        place("process_tank", crystalFeedTank(), Direction.EAST);
        placePump(crystalPump(), Direction.WEST);
        place("crystallizer", crystallizer(), Direction.EAST);
        place("process_tank", crystalMotherTank(), Direction.EAST);
        place("process_tank", crystalSolidTank(), Direction.EAST);
        ContinuousProcessBlockEntity feed = processAt(crystalFeedTank());
        ContinuousProcessBlockEntity unit = processAt(crystallizer());
        if (feed == null || unit == null)
        {
            check("crystallizer line built", false);
            return;
        }
        charge(feed, 80.0, "water", CRYSTAL_WATER_G, "potassium_nitrate", CRYSTAL_KNO3_G);
        unit.setTargetTemperatureC(10.0);
        unit.setSetting(ContinuousProcessBlockEntity.EVAPORATION_G_PER_S, 0.0);
        PumpBlockEntity pump = pumpAt(crystalPump());
        if (pump != null) pump.setSpeedRpm(60);
        double initialMass = feed.getContainer().getTotalMass();

        FlowsheetRun run = compileLine(crystalFeedTank(), crystallizer());
        checkCompiled("crystallizer line", run, 5, 5);
        check("crystallizer port graph uses the documented faces (feed west, solid down, "
                        + "mother liquor east)",
                hasPorts(flowDevice(run, crystallizer()), List.of("west"),
                        List.of("down", "east")));
        checkObserve("crystallizer line", run, feed);
        double solidBaseline = metric(processAt(crystallizer()), "solid_total_g");
        check("crystallizer line accepts commit mode", enableCommit(crystallizer()));
        tickNetwork(TICKS_PER_STEP * 5);

        feed = processAt(crystalFeedTank());
        unit = processAt(crystallizer());
        ContinuousProcessBlockEntity mother = processAt(crystalMotherTank());
        ContinuousProcessBlockEntity solid = processAt(crystalSolidTank());
        run = runAt(crystallizer());
        if (feed == null || unit == null || mother == null || solid == null || run == null)
        {
            check("crystallizer line after run setup", false);
            return;
        }
        check("crystallizer line solved converged (" + run.status() + ")",
                run.status() == SolveStatus.CONVERGED);
        if (run.status() != SolveStatus.CONVERGED) logRun("crystallizer", run);
        check("crystallizer publishes the crystallising status (" + unit.status() + ")",
                "crystallising".equals(unit.status()));
        ChemicalMod.LOGGER.info("[CRYSTAL] T={} C duty={} W solid={} g mother={} g fraction={}",
                unit.metrics().get("temperature_k"), unit.metrics().get("duty_w"),
                unit.metrics().get("solid_g_s"), unit.metrics().get("mother_liquor_g_s"),
                unit.metrics().get("solid_mol_s"));
        check("crystallizer chosen the KNO3/water solubility route (solute "
                        + unit.metrics().get("solute") + ", carrier " + unit.metrics().get("carrier") + ")",
                "potassium_nitrate".equals(unit.metrics().get("solute"))
                        && "water".equals(unit.metrics().get("carrier")));
        check("crystallizer produced a solid stream (" + fmt(metric(unit, "solid_g_s"), 1) + " g/s)",
                metric(unit, "solid_g_s") > 20.0);
        check("solid product tank received KNO3 crystals ("
                        + fmt(solid.getContainer().getMass("potassium_nitrate"), 1) + " g)",
                solid.getContainer().getMass("potassium_nitrate") > 100.0);
        check("solid product is predominantly pure solute ("
                        + fmt(100.0 * solid.getContainer().getMass("potassium_nitrate")
                        / Math.max(1.0, solid.getContainer().getTotalMass()), 1) + " wt%)",
                solid.getContainer().getMass("potassium_nitrate")
                        > 0.9 * solid.getContainer().getTotalMass());
        check("mother liquor tank received the remaining solution ("
                        + fmt(mother.getContainer().getTotalMass(), 1) + " g)",
                mother.getContainer().getTotalMass() > 100.0);
        check("crystallizer material balance closes (balance "
                        + unit.metrics().get("mass_balance_g_s") + " g/s)",
                Math.abs(metric(unit, "mass_balance_g_s")) < 0.01);
        check("crystallizer energy account closes (duty " + unit.metrics().get("duty_w")
                        + " W, residual " + unit.metrics().get("energy_balance_w") + " W)",
                Double.isFinite(metric(unit, "duty_w"))
                        && Math.abs(metric(unit, "energy_balance_w")) < 0.05);
        double metricSolid = metric(unit, "solid_total_g") - solidBaseline;
        check("crystallizer solid total matches the product tank ("
                        + fmt(metricSolid, 1) + " g routed vs "
                        + fmt(solid.getContainer().getTotalMass(), 1) + " g captured)",
                Math.abs(metricSolid - solid.getContainer().getTotalMass()) < 1.0);
        double finalMass = feed.getContainer().getTotalMass()
                + mother.getContainer().getTotalMass() + solid.getContainer().getTotalMass()
                + pumpMass(crystalPump());
        check("crystallizer line mass balance (initial " + fmt(initialMass, 2) + " g, final "
                        + fmt(finalMass, 2) + " g)",
                Math.abs(initialMass - finalMass) < 1.0);
        checkActive("crystallizer", crystallizer(), true);
        panelSync("crystallizer", unit);
        saveReload("crystallizer", crystallizer());

        // diagnostic: a feed without solubility data must fail explicitly
        charge(feed, 80.0, "water", 1_000.0, "ethanol", 1_000.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(crystallizer());
        unit = processAt(crystallizer());
        check("crystallizer without solubility data reports SEP_CRYSTALLIZER_NOT_AVAILABLE",
                run != null && hasCode(run.diagnostics(), "SEP_CRYSTALLIZER_NOT_AVAILABLE"));
        check("crystallizer diagnostics reach the GUI panel",
                unit != null && "error".equals(unit.status())
                        && "SEP_CRYSTALLIZER_NOT_AVAILABLE".equals(unit.metrics().get("error")));
        charge(feed, 80.0, "water", CRYSTAL_WATER_G, "potassium_nitrate", CRYSTAL_KNO3_G);
        tickNetwork(TICKS_PER_STEP * 2);
        run = runAt(crystallizer());
        check("crystallizer recovers after the feed is restored ("
                        + (run == null ? "no run" : run.status()) + ")",
                run != null && run.status() == SolveStatus.CONVERGED);
    }

    // ------------------------------------------------------------ dryer line ----

    private static final int DRYER_Z = 12;
    private static BlockPos dryerFeedTank() { return at(2, 0, DRYER_Z); }
    private static BlockPos dryerPump() { return at(3, 0, DRYER_Z); }
    private static BlockPos dryer() { return at(4, 0, DRYER_Z); }
    private static BlockPos dryerProductTank() { return at(5, 0, DRYER_Z); }

    private static void dryerLine()
    {
        ChemicalMod.LOGGER.info("--- dryer line ---");
        place("process_tank", dryerFeedTank(), Direction.EAST);
        placePump(dryerPump(), Direction.WEST);
        place("dryer", dryer(), Direction.EAST);
        place("process_tank", dryerProductTank(), Direction.EAST);
        ContinuousProcessBlockEntity feed = processAt(dryerFeedTank());
        ContinuousProcessBlockEntity unit = processAt(dryer());
        if (feed == null || unit == null)
        {
            check("dryer line built", false);
            return;
        }
        charge(feed, 30.0, "water", DRYER_WATER_G, "sodium_chloride", DRYER_NACL_G);
        unit.setSetting(ContinuousProcessBlockEntity.HEAT_DUTY_W, 120_000.0);
        unit.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 101_325.0);
        PumpBlockEntity pump = pumpAt(dryerPump());
        if (pump != null) pump.setSpeedRpm(20);
        double initialMass = feed.getContainer().getTotalMass();

        FlowsheetRun run = compileLine(dryerFeedTank(), dryer());
        checkCompiled("dryer line", run, 4, 4);
        check("dryer port graph uses the documented faces (wet west, dried east, vapour up)",
                hasPorts(flowDevice(run, dryer()), List.of("west"), List.of("east")));
        checkObserve("dryer line", run, feed);
        double feedBaseline = metric(processAt(dryer()), "feed_total_g");
        double driedBaseline = metric(processAt(dryer()), "dried_total_g");
        double vapourBaseline = metric(processAt(dryer()), "vapour_total_g");
        double energyBaseline = metric(processAt(dryer()), "energy_used_total_j");
        double suppliedBaseline = metric(processAt(dryer()), "energy_supplied_total_j");
        check("dryer line accepts commit mode", enableCommit(dryer()));
        tickNetwork(TICKS_PER_STEP * 5);

        feed = processAt(dryerFeedTank());
        unit = processAt(dryer());
        ContinuousProcessBlockEntity product = processAt(dryerProductTank());
        run = runAt(dryer());
        if (feed == null || unit == null || product == null || run == null)
        {
            check("dryer line after run setup", false);
            return;
        }
        check("dryer line solved converged (" + run.status() + ")", run.status() == SolveStatus.CONVERGED);
        if (run.status() != SolveStatus.CONVERGED) logRun("dryer", run);
        check("dryer publishes the drying status (" + unit.status() + ")",
                "drying".equals(unit.status()));
        ChemicalMod.LOGGER.info("[DRYER] duty={} W moisture={} evap_total={} g dried_total={} g "
                        + "energy_used={} J energy_supplied={} J",
                unit.metrics().get("duty_w"), unit.metrics().get("moisture"),
                unit.metrics().get("vapour_total_g"), unit.metrics().get("dried_total_g"),
                unit.metrics().get("energy_used_total_j"), unit.metrics().get("energy_supplied_total_j"));
        check("dryer identifies the volatile moisture (moisture="
                + unit.metrics().get("moisture") + ")", "water".equals(unit.metrics().get("moisture")));
        double metricVapour = metric(unit, "vapour_total_g") - vapourBaseline;
        double metricDried = metric(unit, "dried_total_g") - driedBaseline;
        double metricFeed = metric(unit, "feed_total_g") - feedBaseline;
        check("dryer evaporated moisture (" + fmt(metricVapour, 1) + " g)",
                metricVapour > 20.0);
        check("dryer produced a dried solid product ("
                        + fmt(product.getContainer().getMass("sodium_chloride"), 1) + " g NaCl)",
                product.getContainer().getMass("sodium_chloride") > 40.0);
        check("dryer dried product is drier than the feed (inlet "
                        + unit.metrics().get("inlet_moisture_fraction") + " -> outlet "
                        + unit.metrics().get("outlet_moisture_fraction") + ")",
                metric(unit, "outlet_moisture_fraction") < metric(unit, "inlet_moisture_fraction"));
        check("dryer material balance closes (wet " + fmt(metricFeed, 2) + " = dried "
                        + fmt(metricDried, 2) + " + vapour " + fmt(metricVapour, 2) + " g)",
                relative(metricDried + metricVapour, metricFeed) < 1.0e-6);
        double used = metric(unit, "energy_used_total_j") - energyBaseline;
        double supplied = metric(unit, "energy_supplied_total_j") - suppliedBaseline;
        check("dryer energy account is closed (used " + fmt(used, 0) + " J, supplied "
                        + fmt(supplied, 0) + " J)",
                used > 0.0 && used <= supplied * (1.0 + 1.0e-9) + 1.0);
        check("dryer dried total matches the product tank ("
                        + fmt(metricDried, 1) + " g routed vs "
                        + fmt(product.getContainer().getTotalMass(), 1) + " g captured)",
                Math.abs(metricDried - product.getContainer().getTotalMass()) < 1.0);
        double finalMass = feed.getContainer().getTotalMass()
                + product.getContainer().getTotalMass() + pumpMass(dryerPump());
        check("dryer line mass balance: the world lost exactly the vented vapour ("
                        + fmt(initialMass - finalMass, 1) + " g lost vs " + fmt(metricVapour, 1)
                        + " g vapour)",
                Math.abs((initialMass - finalMass) - metricVapour) < 1.0);
        checkActive("dryer", dryer(), true);
        panelSync("dryer", unit);
        saveReload("dryer", dryer());

        // diagnostic: an invalid operating pressure must be explicit
        unit = processAt(dryer());
        unit.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 0.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(dryer());
        unit = processAt(dryer());
        check("dryer with an invalid pressure reports INVALID_PARAMETER",
                run != null && hasCode(run.diagnostics(), "INVALID_PARAMETER"));
        check("dryer diagnostics reach the GUI panel",
                unit != null && "error".equals(unit.status()));
        unit.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 101_325.0);
        tickNetwork(TICKS_PER_STEP * 2);
        run = runAt(dryer());
        check("dryer recovers after the pressure is restored ("
                        + (run == null ? "no run" : run.status()) + ")",
                run != null && run.status() == SolveStatus.CONVERGED);
    }

    // -------------------------------------------------- save / reload / GUI ----

    private static String settingSignature(ContinuousProcessBlockEntity be)
    {
        return fmt(be.targetTemperatureC(), 3) + "/" + fmt(be.pressurePa(), 3) + "/"
                + fmt(be.heatDutyW(), 3) + "/" + be.segmentCount() + "/" + be.stageCount()
                + "/" + fmt(be.extractK(), 6) + "/" + fmt(be.evaporationGPerS(), 6)
                + "/" + be.solute();
    }

    /** Breaks the block, re-places it and reloads the saved NBT + dropped item. */
    private static void saveReload(String name, BlockPos pos)
    {
        ContinuousProcessBlockEntity be = processAt(pos);
        if (be == null)
        {
            check(name + " save/reload setup", false);
            return;
        }
        double mass = be.getContainer().getTotalMass();
        double temperature = be.getContainer().getTemperature();
        String settings = settingSignature(be);
        CompoundTag saved = be.saveWithoutMetadata();
        CompoundTag itemData = be.saveProcessData();
        Block block = level.getBlockState(pos).getBlock();
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        NetworkScheduler.invalidate(level, pos);
        if (!(block.defaultBlockState().hasProperty(P35ProcessBlock.FACING)))
        {
            check(name + " save/reload setup", false);
            return;
        }
        level.setBlockAndUpdate(pos, block.defaultBlockState()
                .setValue(P35ProcessBlock.FACING, Direction.EAST));
        NetworkScheduler.invalidate(level, pos);
        ContinuousProcessBlockEntity reloaded = processAt(pos);
        check(name + " block entity is recreated on placement", reloaded != null);
        if (reloaded == null) return;
        reloaded.load(saved);
        check(name + " holdup survives save/reload (" + fmt(mass, 2) + " g)",
                Math.abs(reloaded.getContainer().getTotalMass() - mass) < 1.0e-6);
        check(name + " temperature survives save/reload ("
                        + fmt(temperature, 2) + " C)",
                Math.abs(reloaded.getContainer().getTemperature() - temperature) < 1.0e-6);
        check(name + " settings survive save/reload", settingSignature(reloaded).equals(settings));

        ContinuousProcessBlockEntity dropped = new ContinuousProcessBlockEntity(pos.east(),
                level.getBlockState(pos));
        dropped.loadProcessData(itemData);
        check(name + " dropped item keeps the holdup (" + fmt(mass, 2) + " g)",
                Math.abs(dropped.getContainer().getTotalMass() - mass) < 1.0e-6);
        check(name + " dropped item keeps the settings", settingSignature(dropped).equals(settings));
        tickNetwork(2);
    }

    /** Client-side round trip of the live metrics/diagnostics panel. */
    private static void panelSync(String name, ContinuousProcessBlockEntity live)
    {
        if (live == null || live.metrics().isEmpty())
        {
            check(name + " panel sync setup", false);
            return;
        }
        CompoundTag update = live.getUpdateTag();
        ContinuousProcessBlockEntity client = new ContinuousProcessBlockEntity(live.getBlockPos().west(),
                live.getBlockState());
        client.load(update);
        check(name + " update tag carries the live metrics (" + client.metrics().size()
                        + " rows) and diagnostics (" + client.diagnostics().size() + ")",
                client.metrics().equals(live.metrics())
                        && !update.getCompound("metrics").isEmpty());
        check(name + " client load restores status / settings / holdup",
                client.status().equals(live.status())
                        && Math.abs(client.getContainer().getTotalMass()
                        - live.getContainer().getTotalMass()) < 1.0e-6
                        && Math.abs(client.targetTemperatureC()
                        - live.targetTemperatureC()) < 1.0e-9);
    }

    /** GUI parameter labels of the new P3.5 parameters carry their values. */
    // ------------------------------------------------ flash single phase ----

    private static final int FLASH_Z = 10;

    private static BlockPos flashFeedTank() { return at(2, 0, FLASH_Z); }
    private static BlockPos flashPump() { return at(3, 0, FLASH_Z); }
    private static BlockPos flashDrum() { return at(4, 0, FLASH_Z); }
    private static BlockPos flashVapourTank() { return at(4, 1, FLASH_Z); }
    private static BlockPos flashLiquidTank() { return at(5, 0, FLASH_Z); }

    /**
     * P3.9-14: a single-phase flash is a physical state, not a plant failure.
     * The whole feed leaves through the matching outlet (vapour for superheated
     * vapour, liquid for subcooled liquid), the adapter publishes
     * FLASH_SINGLE_PHASE, the run stays CONVERGED and the material balance is
     * closed. Two-phase operation must keep working afterwards, and only a real
     * invalid parameter may fail the device.
     */
    private static void flashSinglePhaseLine()
    {
        ChemicalMod.LOGGER.info("--- flash drum single-phase line ---");
        place("process_tank", flashFeedTank(), Direction.EAST);
        placePump(flashPump(), Direction.WEST);
        place("flash_drum", flashDrum(), Direction.EAST);
        place("process_tank", flashVapourTank(), Direction.EAST);
        place("process_tank", flashLiquidTank(), Direction.EAST);
        ContinuousProcessBlockEntity feed = processAt(flashFeedTank());
        ContinuousProcessBlockEntity flash = processAt(flashDrum());
        ContinuousProcessBlockEntity vapour = processAt(flashVapourTank());
        ContinuousProcessBlockEntity liquid = processAt(flashLiquidTank());
        PumpBlockEntity pump = pumpAt(flashPump());
        if (feed == null || flash == null || vapour == null || liquid == null || pump == null)
        {
            check("flash single-phase line built", false);
            return;
        }
        charge(feed, 25.0, "ethanol", 2.0, "ethyl_acetate", 1.0);
        vapour.getContainer().clear();
        liquid.getContainer().clear();
        pump.getTank().clear();
        pump.setSpeedRpm(2);
        flash.setTargetTemperatureC(20.0);
        flash.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 5_700.0);
        FlowsheetRun run = compileLine(flashFeedTank(), flashDrum());
        checkCompiled("flash single-phase line", run, 5, 5);
        check("flash single-phase line accepts commit mode", enableCommit(flashDrum()));
        double startMass = flashRigMass();
        tickNetwork(TICKS_PER_STEP);
        run = runAt(flashDrum());
        flash = processAt(flashDrum());
        double endMass = flashRigMass();
        if (run == null || flash == null)
        {
            check("flash all-vapour run exists", false);
            return;
        }
        if (run.status() != SolveStatus.CONVERGED) logRun("flash all vapour", run);
        check("all-vapour flash keeps the network CONVERGED (" + run.status() + ")",
                run.status() == SolveStatus.CONVERGED);
        check("all-vapour flash reports single_phase=vapour ("
                        + flash.metrics().get("single_phase") + ")",
                "vapour".equals(flash.metrics().get("single_phase")));
        check("all-vapour flash publishes FLASH_SINGLE_PHASE",
                flash.diagnostics().stream().anyMatch(line -> line.contains("FLASH_SINGLE_PHASE")));
        check("all-vapour flash routes the whole feed to the vapour outlet ("
                        + fmt(vapour.getContainer().getTotalMass(), 3) + " g, liquid "
                        + fmt(liquid.getContainer().getTotalMass(), 3) + " g)",
                vapour.getContainer().getTotalMass() > 0.1
                        && liquid.getContainer().getTotalMass() < 1.0e-6);
        check("all-vapour flash conserves world mass (drift "
                        + fmt(endMass - startMass, 4) + " g)",
                Math.abs(endMass - startMass) < 1.0e-6);

        // all-liquid: water at 25 C / 1 atm is subcooled liquid
        charge(feed, 25.0, "water", 1_000.0);
        vapour.getContainer().clear();
        liquid.getContainer().clear();
        flash.setTargetTemperatureC(25.0);
        flash.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 101_325.0);
        tickNetwork(TICKS_PER_STEP * 6);
        run = runAt(flashDrum());
        flash = processAt(flashDrum());
        if (run == null || flash == null)
        {
            check("flash all-liquid run exists", false);
            return;
        }
        if (run.status() != SolveStatus.CONVERGED) logRun("flash all liquid", run);
        check("all-liquid flash keeps the network CONVERGED (" + run.status() + ")",
                run.status() == SolveStatus.CONVERGED);
        check("all-liquid flash reports single_phase=liquid ("
                        + flash.metrics().get("single_phase") + ")",
                "liquid".equals(flash.metrics().get("single_phase")));
        check("all-liquid flash routes the whole feed to the liquid outlet ("
                        + fmt(liquid.getContainer().getTotalMass(), 2) + " g)",
                liquid.getContainer().getTotalMass() > 10.0
                        && vapour.getContainer().getTotalMass() < 1.0);
        check("all-liquid flash publishes FLASH_SINGLE_PHASE",
                flash.diagnostics().stream().anyMatch(line -> line.contains("FLASH_SINGLE_PHASE")));

        // two-phase: the genuine P3.4-line flash state (20 C / 5.7 kPa) must
        // still split into vapour and liquid
        charge(feed, 80.0, "ethanol", 44.093, "acetic_acid", 1_585.018,
                "ethyl_acetate", 1_036.338, "water", 211.949, "sulfuric_acid", 135.595);
        vapour.getContainer().clear();
        liquid.getContainer().clear();
        flash.setTargetTemperatureC(20.0);
        flash.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 5_700.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(flashDrum());
        flash = processAt(flashDrum());
        if (run == null || flash == null)
        {
            check("flash two-phase run exists", false);
            return;
        }
        if (run.status() != SolveStatus.CONVERGED) logRun("flash two phase", run);
        check("two-phase flash keeps the network CONVERGED (" + run.status() + ")",
                run.status() == SolveStatus.CONVERGED);
        check("two-phase flash does not report a single phase (single_phase="
                        + flash.metrics().get("single_phase") + ")",
                flash.metrics().get("single_phase") == null);
        check("two-phase flash reports a 0..1 vapour fraction ("
                        + flash.metrics().get("vapour_fraction") + ")",
                metric(flash, "vapour_fraction") > 0.0 && metric(flash, "vapour_fraction") < 1.0);
        check("two-phase flash does not publish FLASH_SINGLE_PHASE",
                flash.diagnostics().stream().noneMatch(line -> line.contains("FLASH_SINGLE_PHASE")));

        // recovery: back to the all-vapour state on the same running device
        charge(feed, 25.0, "ethanol", 2.0, "ethyl_acetate", 1.0);
        flash.setTargetTemperatureC(20.0);
        flash.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 5_700.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(flashDrum());
        flash = processAt(flashDrum());
        check("flash recovers to single_phase=vapour after two phases ("
                        + (flash == null ? "no device" : flash.metrics().get("single_phase")) + ")",
                flash != null && "vapour".equals(flash.metrics().get("single_phase"))
                        && run != null && run.status() == SolveStatus.CONVERGED);

        // only a genuinely invalid parameter may fail the device
        charge(feed, 25.0, "water", 100.0);
        flash.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 0.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(flashDrum());
        flash = processAt(flashDrum());
        if (run != null) logRun("flash invalid parameter", run);
        check("flash with an invalid pressure fails explicitly ("
                        + (run == null ? "no run" : run.status()) + ")",
                run != null && run.status() == SolveStatus.DEVICE_FAILED);
        check("flash invalid pressure reports INVALID_PARAMETER",
                run != null && hasCode(run.diagnostics(), "INVALID_PARAMETER"));
        flash.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 101_325.0);
        charge(feed, 25.0, "water", 1_000.0);
        flash.setTargetTemperatureC(25.0);
        tickNetwork(TICKS_PER_STEP * 2);
        run = runAt(flashDrum());
        check("flash recovers after the invalid parameter is corrected ("
                        + (run == null ? "no run" : run.status()) + ")",
                run != null && run.status() == SolveStatus.CONVERGED);
    }

    private static double flashRigMass()
    {
        double mass = 0.0;
        for (BlockPos pos : List.of(flashFeedTank(), flashDrum(), flashVapourTank(), flashLiquidTank()))
        {
            ContinuousProcessBlockEntity be = processAt(pos);
            if (be != null) mass += be.getContainer().getTotalMass();
        }
        return mass + pumpMass(flashPump());
    }

    // ------------------------------------ multi-inlet (pump pass-through) ----

    /**
     * P3.5-8 regression for <b>other multi-inlet devices</b>: a plain storage
     * device fed by two pumps at different speeds (2/5 rpm) and drained to one
     * product tank. Before the planner fix the downstream demand propagation
     * lowered the faster pump's discharge edge to the average of both pumps
     * while its suction edge kept its own budget, and the water-only pump tank
     * discarded the non-water remainder every commit. The rig has no process
     * unit and no vent, so a closed world mass balance is the only correct
     * outcome (240 fixed steps = 120 s, same as the dedicated-server rig).
     */
    private static final int MULTI_Z = 6;

    private static BlockPos multiFeedA() { return at(2, 0, MULTI_Z); }
    private static BlockPos multiPumpA() { return at(3, 0, MULTI_Z); }
    private static BlockPos multiStorage() { return at(4, 0, MULTI_Z); }
    private static BlockPos multiProduct() { return at(5, 0, MULTI_Z); }
    private static BlockPos multiFeedB() { return at(4, 1, MULTI_Z + 1); }
    private static BlockPos multiPumpB() { return at(4, 1, MULTI_Z); }

    private static void multiInletLine()
    {
        ChemicalMod.LOGGER.info("--- multi-inlet pump pass-through line ---");
        place("process_tank", multiFeedA(), Direction.EAST);
        placePump(multiPumpA(), Direction.WEST);
        place("process_tank", multiStorage(), Direction.EAST);
        place("process_tank", multiProduct(), Direction.EAST);
        place("process_tank", multiFeedB(), Direction.EAST);
        placePump(multiPumpB(), Direction.SOUTH);
        ContinuousProcessBlockEntity feedA = processAt(multiFeedA());
        ContinuousProcessBlockEntity feedB = processAt(multiFeedB());
        PumpBlockEntity pumpA = pumpAt(multiPumpA());
        PumpBlockEntity pumpB = pumpAt(multiPumpB());
        if (feedA == null || feedB == null || pumpA == null || pumpB == null)
        {
            check("multi-inlet line built", false);
            return;
        }
        charge(feedA, 25.0, "ethyl_acetate", 3_000.0);
        charge(feedB, 25.0, "ethyl_acetate", 3_000.0);
        pumpA.setSpeedRpm(2);
        pumpB.setSpeedRpm(5);
        FlowsheetRun run = compileLine(multiFeedA(), multiStorage());
        checkCompiled("multi-inlet line", run, 6, 6);
        check("multi-inlet line accepts commit mode", enableCommit(multiStorage()));
        double startMass = multiInletMass();
        double startSolvent = multiInletSpeciesMass("ethyl_acetate");
        tickNetwork(TICKS_PER_STEP * 240);
        run = runAt(multiStorage());
        ContinuousProcessBlockEntity product = processAt(multiProduct());
        double endMass = multiInletMass();
        double endSolvent = multiInletSpeciesMass("ethyl_acetate");
        ChemicalMod.LOGGER.info("[MULTI-INLET] 240 steps: world {} -> {} g (drift {}, EtOAc drift {}), "
                        + "product {} g, feedA {} g, feedB {} g, pump tanks {} / {} g, status {}",
                fmt(startMass, 3), fmt(endMass, 3), fmt(endMass - startMass, 3),
                fmt(endSolvent - startSolvent, 3),
                product == null ? "-" : fmt(product.getContainer().getTotalMass(), 3),
                fmt(feedA.getContainer().getTotalMass(), 3), fmt(feedB.getContainer().getTotalMass(), 3),
                fmt(pumpA.getTank().getTotalMass(), 3), fmt(pumpB.getTank().getTotalMass(), 3),
                run == null ? "no run" : run.status());
        check("multi-inlet long run (240 steps) solves converged ("
                        + (run == null ? "no run" : run.status()) + ")",
                run != null && run.status() == SolveStatus.CONVERGED);
        check("multi-inlet long run closes the world mass balance (drift "
                        + fmt(endMass - startMass, 3) + " g)",
                Math.abs(endMass - startMass) < 1.0);
        check("multi-inlet long run closes the ethyl-acetate balance (drift "
                        + fmt(endSolvent - startSolvent, 3) + " g)",
                Math.abs(endSolvent - startSolvent) < 1.0);
        check("multi-inlet line transported the product ("
                        + (product == null ? "-" : fmt(product.getContainer().getTotalMass(), 1)) + " g)",
                product != null && product.getContainer().getTotalMass() > 100.0);
        double drained = (3_000.0 - feedA.getContainer().getTotalMass())
                + (3_000.0 - feedB.getContainer().getTotalMass());
        check("multi-inlet pump tanks stay empty (pass-through: "
                        + fmt(pumpA.getTank().getTotalMass(), 3) + " / "
                        + fmt(pumpB.getTank().getTotalMass(), 3) + " g)",
                pumpA.getTank().getTotalMass() < 1.0e-6 && pumpB.getTank().getTotalMass() < 1.0e-6);
        check("multi-inlet product equals the drained feed (" + fmt(drained, 1) + " g drained, "
                        + (product == null ? "-" : fmt(product.getContainer().getTotalMass(), 1))
                        + " g collected)",
                product != null
                        && Math.abs(drained - product.getContainer().getTotalMass()) < 1.0);
    }

    private static double multiInletMass()
    {
        double mass = 0.0;
        for (BlockPos pos : List.of(multiFeedA(), multiFeedB(), multiStorage(), multiProduct()))
        {
            ContinuousProcessBlockEntity be = processAt(pos);
            if (be != null) mass += be.getContainer().getTotalMass();
        }
        return mass + pumpMass(multiPumpA()) + pumpMass(multiPumpB());
    }

    private static double multiInletSpeciesMass(String species)
    {
        double mass = 0.0;
        for (BlockPos pos : List.of(multiFeedA(), multiFeedB(), multiStorage(), multiProduct()))
        {
            ContinuousProcessBlockEntity be = processAt(pos);
            if (be != null) mass += be.getContainer().getMass(species);
        }
        PumpBlockEntity pumpA = pumpAt(multiPumpA());
        if (pumpA != null) mass += pumpA.getTank().getMass(species);
        PumpBlockEntity pumpB = pumpAt(multiPumpB());
        if (pumpB != null) mass += pumpB.getTank().getMass(species);
        return mass;
    }

    private static void parameterLabels()
    {
        BlockState pfrState = processState("pfr_reactor", Direction.NORTH);
        ContinuousProcessBlockEntity pfr = new ContinuousProcessBlockEntity(base.offset(8, 20, 0), pfrState);
        pfr.setSetting(ContinuousProcessBlockEntity.SEGMENT_COUNT, 35.0);
        BlockState extractorState = processState("extractor", Direction.NORTH);
        ContinuousProcessBlockEntity extractor = new ContinuousProcessBlockEntity(
                base.offset(8, 20, 1), extractorState);
        extractor.setSetting(ContinuousProcessBlockEntity.STAGES, 7.0);
        extractor.setSetting(ContinuousProcessBlockEntity.EXTRACT_K, 2.5);
        BlockState crystallizerState = processState("crystallizer", Direction.NORTH);
        ContinuousProcessBlockEntity crystallizer = new ContinuousProcessBlockEntity(
                base.offset(8, 20, 2), crystallizerState);
        crystallizer.setSetting(ContinuousProcessBlockEntity.EVAPORATION_G_PER_S, 12.5);
        BlockState dryerState = processState("dryer", Direction.NORTH);
        ContinuousProcessBlockEntity dryer = new ContinuousProcessBlockEntity(
                base.offset(8, 20, 3), dryerState);
        dryer.setSetting(ContinuousProcessBlockEntity.HEAT_DUTY_W, 120_000.0);

        String segments = label(pfr, ProcessMenu.PARAMETER_SEGMENTS, "chemical.process.segments");
        String stages = label(extractor, ProcessMenu.PARAMETER_STAGES, "chemical.process.stages");
        String distribution = label(extractor, ProcessMenu.PARAMETER_EXTRACT_K,
                "chemical.process.extract_k");
        String evaporation = label(crystallizer, ProcessMenu.PARAMETER_EVAPORATION,
                "chemical.process.evaporation");
        String duty = label(dryer, ProcessMenu.PARAMETER_DRYER_DUTY, "chemical.process.duty");
        check("PFR segment-count button label carries the current value (" + segments + ")",
                segments.contains("35"));
        check("extractor stages button label carries the current value (" + stages + ")",
                stages.contains("7"));
        check("extractor distribution-K label carries the current value (" + distribution + ")",
                distribution.contains("2.50"));
        check("crystalliser evaporation label carries the current value (" + evaporation + ")",
                evaporation.contains("12.5 g/s"));
        check("dryer duty label is shown in kW (" + duty + ")", duty.contains("120.0 kW"));
        check("P3.5 device titles are localized",
                !ProcessMenu.metricTitle("solute").getString().isEmpty());
    }

    private static String label(ContinuousProcessBlockEntity be, int parameter, String labelKey)
    {
        return ProcessMenu.parameterLabel(parameter, labelKey,
                ProcessMenu.parameterValue(be, parameter)).getString();
    }
}
