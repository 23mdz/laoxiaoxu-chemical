package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.flowsheet.FlowsheetRun;
import com.chemical.apparatus.flowsheet.FlowsheetScheduler;
import com.chemical.apparatus.flowsheet.ThermoAdapters;
import com.chemical.apparatus.flowsheet.WorldFlowDevice;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.block.DistillationColumnBlock;
import com.chemical.block.P35ProcessBlock;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.stream.impl.SimpleStreamTable;
import com.chemical.core.unitop.distillation.DistillationColumnDevice;
import com.chemical.core.unitop.distillation.DistillationResult;
import com.chemical.core.unitop.distillation.DistillationSolver;
import com.chemical.core.unitop.distillation.StandardDistillationCase;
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
 * P3.5-5b in-world acceptance tests for the {@code distillation_column} block.
 *
 * <p>Every scenario runs on a real {@link ServerLevel}: the column, a feed tank,
 * a pump and the two product tanks are placed, the flowsheet scheduler compiles
 * the world port graph and the fixed 0.5 s step drives the real
 * {@link DistillationColumnDevice}. The suite covers:</p>
 * <ul>
 *   <li>the frozen standard case (N=10, f=5, R=2, D/F=0.154) in the world and
 *       its agreement with a directly evaluated core device on the actual feed
 *       stream;</li>
 *   <li>a single-variable reflux-ratio sweep (R = 1.5 / 2 / 3);</li>
 *   <li>OBSERVE vs commit transport, the product-collection mass balance and the
 *       fired diagnostics (unsupported modes, missing VLE data, invalid D,
 *       condenser setpoint above the overhead dew point);</li>
 *   <li>save/reload of the block entity and the dropped item, chunk unload pause
 *       and resume, the {@code facing} / {@code active} / {@code level}
 *       blockstate and the client update-tag round trip;</li>
 *   <li>the GUI parameter labels and the stage-profile metric the screen
 *       renders.</li>
 * </ul>
 */
public final class DistillationDeviceSelfTest
{
    private static final int TICKS_PER_STEP = FlowsheetScheduler.STEP_TICKS;
    private static final double PRESS_PA = 101_325.0;
    private static final double FEED_ETHANOL_MOL = 12.0;
    private static final double FEED_WATER_MOL = 28.0;
    private static final double COLUMN_HOLDUP_ML = 3_000.0;
    private static final int PUMP_RPM = 15;
    private static final SpeciesId ETHANOL = StandardDistillationCase.ETHANOL;
    private static final SpeciesId WATER = StandardDistillationCase.WATER;

    private static int FAILURES;
    private static ServerLevel level;
    private static BlockPos base;
    private static int chunkX;
    private static int chunkZ;
    private static double feedBubbleC;

    private DistillationDeviceSelfTest()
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
        ChemicalMod.LOGGER.info("=== Chemical P3.5 distillation column device tests ===");
        level = serverLevel;
        try
        {
            BlockPos spawn = level.getSharedSpawnPos();
            chunkX = (spawn.getX() >> 4) + 64;
            chunkZ = (spawn.getZ() >> 4) + 64;
            base = new BlockPos(chunkX * 16 + 4, 110, chunkZ * 16 + 1);
            level.setChunkForced(chunkX, chunkZ, true);
            level.getChunk(chunkX, chunkZ);
            clearArea();
            NetworkScheduler.resetForTests(level);
            FlowsheetScheduler.resetForTests(level);

            feedBubbleC = bubbleTemperatureC(StandardDistillationCase.FEED_ETHANOL_MOLE_FRACTION);
            ChemicalMod.LOGGER.info("[DIST] feed bubble point at 1 atm: {} C", fmt(feedBubbleC, 3));

            standardCase();
            blockStateAndPanel();
            parameterLabels();
        }
        catch (RuntimeException exception)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] P3.5 distillation device test threw", exception);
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
            ChemicalMod.LOGGER.info("=== P3.5 distillation column tests done, {} failure(s) ===", FAILURES);
        }
        return FAILURES;
    }

    // ------------------------------------------------------------- layout ----

    private static BlockPos at(int x, int y, int z)
    {
        return base.offset(x, y, z);
    }

    private static BlockPos feedTank() { return at(2, 0, 0); }
    private static BlockPos feedPump() { return at(3, 0, 0); }
    private static BlockPos column() { return at(4, 0, 0); }
    private static BlockPos distillateTank() { return at(4, 1, 0); }
    private static BlockPos bottomsTank() { return at(4, -1, 0); }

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

    private static boolean hasCode(List<Diagnostic> diagnostics, String code)
    {
        for (Diagnostic diagnostic : diagnostics)
            if (diagnostic.code().equals(code)) return true;
        return false;
    }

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

    private static double molarMass(String substance)
    {
        double mass = SubstanceManager.getOrFallback(substance).molarMass();
        return mass > 1.0e-9 ? mass : 1.0;
    }

    private static double moles(String substance, double grams)
    {
        return grams / molarMass(substance);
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

    private static double moleFraction(ContinuousProcessBlockEntity be, SpeciesId species)
    {
        if (be == null) return Double.NaN;
        double target = 0.0;
        double total = 0.0;
        for (Map.Entry<String, Double> entry : be.getContainer().getContents().entrySet())
        {
            double mol = moles(entry.getKey(), entry.getValue());
            total += mol;
            if (entry.getKey().equals(species.value())) target = mol;
        }
        return total > 0.0 ? target / total : Double.NaN;
    }

    // -------------------------------------------------------- standard case ----

    private static void standardCase()
    {
        ChemicalMod.LOGGER.info("--- distillation column standard case ---");
        place("process_tank", feedTank(), Direction.EAST);
        placePump(feedPump(), Direction.WEST);
        place("distillation_column", column(), Direction.EAST);
        place("process_tank", distillateTank(), Direction.EAST);
        place("process_tank", bottomsTank(), Direction.EAST);
        ContinuousProcessBlockEntity feed = processAt(feedTank());
        ContinuousProcessBlockEntity unit = processAt(column());
        if (feed == null || unit == null)
        {
            check("distillation line built", false);
            return;
        }
        chargeFeed(feed);
        charge(unit, 20.0, "water", COLUMN_HOLDUP_ML);
        PumpBlockEntity pump = pumpAt(feedPump());
        if (pump != null) pump.setSpeedRpm(PUMP_RPM);
        double initialMass = totalWorldMass();

        FlowsheetRun run = compileLine(feedTank(), column());
        checkCompiled("distillation line", run, 5, 5);
        check("distillation port graph uses the documented faces (feed west, distillate up, "
                        + "bottoms down)",
                hasPorts(flowDevice(run, column()), List.of("west"), List.of("up", "down")));
        WorldFlowDevice flow = flowDevice(run, column());
        check("distillation attaches the core unit operation",
                flow != null && flow.isProcessDevice() && flow.processUnit() != null);
        check("distillation declares the four semantic ports (feed/distillate/bottoms/reflux)",
                ContinuousProcessBlockEntity.DISTILLATION_PORTS.equals(
                        List.of("feed", "distillate", "bottoms", "reflux")));
        check("distillation line starts in OBSERVE mode", run != null && !run.commitMode());

        // one observed step solves the plant without writing the world
        double feedMassBefore = processAt(feedTank()).getContainer().getTotalMass();
        tickNetwork(TICKS_PER_STEP);
        FlowsheetRun observed = runAt(column());
        unit = processAt(column());
        check("distillation line solves in OBSERVE mode (" + (observed == null ? "no run"
                : observed.status().toString()) + ")",
                observed != null && observed.status() == SolveStatus.CONVERGED);
        if (observed == null || observed.status() != SolveStatus.CONVERGED) logRun("column observe", observed);
        check("OBSERVE does not write the feed tank ("
                        + fmt(feedMassBefore, 3) + " -> "
                        + fmt(processAt(feedTank()).getContainer().getTotalMass(), 3) + " g)",
                Math.abs(feedMassBefore - processAt(feedTank()).getContainer().getTotalMass()) < 1.0e-9);
        check("distillation publishes the separating status (" + (unit == null ? "no be" : unit.status()) + ")",
                unit != null && "separating".equals(unit.status()));
        double feedFlow = metric(unit, "feed_mol_s");
        check("distillation reports the world feed flow (" + fmt(feedFlow, 6) + " mol/s)",
                feedFlow > 0.5);
        if (!(feedFlow > 0.0))
        {
            check("distillation standard case setup", false);
            return;
        }

        // freeze the standard-case split: D/F = 0.154 (D* of the frozen core case)
        double distillateFlow = Math.round(StandardDistillationCase.DISTILLATE_FLOW_INTERIM
                / StandardDistillationCase.FEED_MOLAR_FLOW * feedFlow * 1.0e6) / 1.0e6;
        unit.setSetting(ContinuousProcessBlockEntity.DISTILLATE_FLOW, distillateFlow);
        double distillateBaseline = metric(unit, "distillate_total_g");
        double bottomsBaseline = metric(unit, "bottoms_total_g");
        check("distillation column accepts commit mode", enableCommit(column()));
        tickNetwork(TICKS_PER_STEP * 3);

        feed = processAt(feedTank());
        unit = processAt(column());
        ContinuousProcessBlockEntity distillate = processAt(distillateTank());
        ContinuousProcessBlockEntity bottoms = processAt(bottomsTank());
        run = runAt(column());
        if (feed == null || unit == null || distillate == null || bottoms == null || run == null)
        {
            check("distillation line after run setup", false);
            return;
        }
        check("distillation committed line converged (" + run.status() + ")",
                run.status() == SolveStatus.CONVERGED);
        if (run.status() != SolveStatus.CONVERGED) logRun("column commit", run);
        check("distillation committed status is separating (" + unit.status() + ")",
                "separating".equals(unit.status()));

        double xD = metric(unit, "xD");
        double xB = metric(unit, "xB");
        double split = metric(unit, "distillate_mol_s") / Math.max(1.0e-12, metric(unit, "feed_mol_s"));
        ChemicalMod.LOGGER.info("[DIST] F={} D={} B={} mol/s, D/F={}, xD={}, xB={}, Qc={} kW Qr={} kW",
                unit.metrics().get("feed_mol_s"), unit.metrics().get("distillate_mol_s"),
                unit.metrics().get("bottoms_mol_s"), fmt(split, 5),
                unit.metrics().get("xD"), unit.metrics().get("xB"),
                unit.metrics().get("qc_kw"), unit.metrics().get("qr_kw"));
        check("distillation runs the frozen N=10 stage count (" + unit.metrics().get("stages") + ")",
                Math.abs(metric(unit, "stages") - 10.0) < 1.0e-9);
        check("distillation runs the frozen feed stage f=5 (" + unit.metrics().get("feed_stage") + ")",
                Math.abs(metric(unit, "feed_stage") - 5.0) < 1.0e-9);
        check("distillation runs the frozen reflux ratio R=2 (" + unit.metrics().get("reflux_ratio") + ")",
                Math.abs(metric(unit, "reflux_ratio") - 2.0) < 1.0e-9);
        check("distillation D/F is the frozen 0.154 (" + fmt(split, 5) + ")",
                Math.abs(split - StandardDistillationCase.DISTILLATE_FLOW_INTERIM
                        / StandardDistillationCase.FEED_MOLAR_FLOW) < 1.0e-3);
        check("distillation xD reproduces the frozen standard case (" + fmt(xD, 5) + " vs 0.759)",
                Math.abs(xD - 0.759) < 1.0e-2);
        check("distillation xB reproduces the frozen standard case (" + fmt(xB, 5) + " vs 0.216)",
                Math.abs(xB - 0.216) < 1.0e-2);
        check("distillation condenser duty is negative (" + unit.metrics().get("qc_kw") + " kW)",
                metric(unit, "qc_kw") < 0.0);
        check("distillation reboiler duty is positive (" + unit.metrics().get("qr_kw") + " kW)",
                metric(unit, "qr_kw") > 0.0);
        check("distillation material closure is within 1e-4 mol/s ("
                        + unit.metrics().get("material_residual") + ")",
                metric(unit, "material_residual") < 1.0e-4);
        check("distillation energy residual is within 5% ("
                        + unit.metrics().get("relative_energy_residual") + ")",
                metric(unit, "relative_energy_residual") <= 0.05);
        check("distillation reports the internal reflux flow ("
                        + unit.metrics().get("reflux_mol_s") + " mol/s)",
                metric(unit, "reflux_mol_s") > 0.0);
        check("distillation reports the boil-up flow (" + unit.metrics().get("boilup_mol_s") + " mol/s)",
                metric(unit, "boilup_mol_s") > 0.0);
        checkStageProfile(unit);
        check("distillate tank collected product (" + fmt(distillate.getContainer().getTotalMass(), 2) + " g)",
                distillate.getContainer().getTotalMass() > 5.0);
        check("bottoms tank collected product (" + fmt(bottoms.getContainer().getTotalMass(), 2) + " g)",
                bottoms.getContainer().getTotalMass() > 15.0);
        double distillateEthanol = moleFraction(distillate, ETHANOL);
        double bottomsEthanol = moleFraction(bottoms, ETHANOL);
        check("distillate is ethanol-rich (" + fmt(100.0 * distillateEthanol, 1) + " mol% vs bottoms "
                        + fmt(100.0 * bottomsEthanol, 1) + " mol%)",
                distillateEthanol > bottomsEthanol + 0.1);
        check("distillation routed distillate matches the product tank ("
                        + fmt(metric(unit, "distillate_total_g") - distillateBaseline, 2) + " g vs "
                        + fmt(distillate.getContainer().getTotalMass(), 2) + " g)",
                Math.abs((metric(unit, "distillate_total_g") - distillateBaseline)
                        - distillate.getContainer().getTotalMass()) < 1.0);
        check("distillation routed bottoms matches the product tank ("
                        + fmt(metric(unit, "bottoms_total_g") - bottomsBaseline, 2) + " g vs "
                        + fmt(bottoms.getContainer().getTotalMass(), 2) + " g)",
                Math.abs((metric(unit, "bottoms_total_g") - bottomsBaseline)
                        - bottoms.getContainer().getTotalMass()) < 1.0);
        double finalMass = totalWorldMass();
        check("distillation line mass balance (initial " + fmt(initialMass, 2) + " g, final "
                        + fmt(finalMass, 2) + " g)",
                Math.abs(initialMass - finalMass) < 1.0);
        columnMatchesCore("standard case", unit);

        // single-variable reflux sweep
        double xDBase = xD;
        double xBBase = xB;
        unit.setSetting(ContinuousProcessBlockEntity.REFLUX_RATIO, 1.5);
        tickNetwork(TICKS_PER_STEP);
        unit = processAt(column());
        double xDLow = metric(unit, "xD");
        double xBLow = metric(unit, "xB");
        check("lower reflux (R=1.5) does not raise xD (" + fmt(xDBase, 5) + " -> " + fmt(xDLow, 5) + ")",
                xDLow <= xDBase + 1.0e-6);
        check("lower reflux (R=1.5) does not lower xB (" + fmt(xBBase, 5) + " -> " + fmt(xBLow, 5) + ")",
                xBLow >= xBBase - 1.0e-6);
        columnMatchesCore("R=1.5", unit);
        unit.setSetting(ContinuousProcessBlockEntity.REFLUX_RATIO, 3.0);
        tickNetwork(TICKS_PER_STEP);
        unit = processAt(column());
        double xDHigh = metric(unit, "xD");
        double xBHigh = metric(unit, "xB");
        check("higher reflux (R=3.0) does not lower xD (" + fmt(xDBase, 5) + " -> " + fmt(xDHigh, 5) + ")",
                xDHigh >= xDBase - 1.0e-6);
        check("higher reflux (R=3.0) does not raise xB (" + fmt(xBBase, 5) + " -> " + fmt(xBHigh, 5) + ")",
                xBHigh <= xBBase + 1.0e-6);
        columnMatchesCore("R=3.0", unit);
        unit.setSetting(ContinuousProcessBlockEntity.REFLUX_RATIO, 2.0);
        tickNetwork(TICKS_PER_STEP);
        unit = processAt(column());
        check("distillation returns to the frozen reflux ratio ("
                        + unit.metrics().get("reflux_ratio") + ")",
                Math.abs(metric(unit, "reflux_ratio") - 2.0) < 1.0e-9);

        diagnostics(unit);
        saveReloadAndPause();
    }

    private static void chargeFeed(ContinuousProcessBlockEntity feed)
    {
        feed.getContainer().clear();
        feed.getContainer().insert("ethanol", FEED_ETHANOL_MOL * molarMass("ethanol"));
        feed.getContainer().insert("water", FEED_WATER_MOL * molarMass("water"));
        feed.getContainer().setTemperature(feedBubbleC);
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

    private static double totalWorldMass()
    {
        double total = 0.0;
        for (BlockPos pos : List.of(feedTank(), feedPump(), column(), distillateTank(), bottomsTank()))
        {
            if (pos.equals(feedPump()))
            {
                PumpBlockEntity pump = pumpAt(pos);
                if (pump != null) total += pump.getTank().getTotalMass();
                continue;
            }
            ContinuousProcessBlockEntity be = processAt(pos);
            if (be != null) total += be.getContainer().getTotalMass();
        }
        return total;
    }

    private static double bubbleTemperatureC(double ethanolMoleFraction)
    {
        LinkedHashMap<SpeciesId, Double> composition = new LinkedHashMap<>();
        composition.put(ETHANOL, ethanolMoleFraction);
        composition.put(WATER, 1.0 - ethanolMoleFraction);
        return ThermoAdapters.distillationVle().bubblePoint(composition, PRESS_PA).temperatureK() - 273.15;
    }

    private static void checkCompiled(String name, FlowsheetRun run, int nodes, int devices)
    {
        check(name + " compiles the world port graph (" + (run == null ? "no run"
                        : run.stats().nodes() + " nodes / "
                        + (run.flowsheet() == null ? 0 : run.flowsheet().devices().size()) + " devices)")
                        + ")",
                run != null && run.flowsheet() != null && run.stats().nodes() == nodes
                        && run.flowsheet().devices().size() == devices);
    }

    private static void checkStageProfile(ContinuousProcessBlockEntity unit)
    {
        String profile = unit.metrics().get("stage_profile");
        if (profile == null || profile.isBlank())
        {
            check("distillation publishes the per-stage x/y/T profile", false);
            return;
        }
        String[] stages = profile.split(";");
        check("distillation profile carries every equilibrium stage (" + stages.length + " of 10)", stages.length == 10);
        String[] first = stages.length > 0 ? stages[0].split(":") : new String[0];
        String[] last = stages.length > 0 ? stages[stages.length - 1].split(":") : new String[0];
        if (first.length != 2 || last.length != 2)
        {
            check("distillation profile rows are well formed", false);
            return;
        }
        String[] firstValues = first[1].split("/");
        String[] lastValues = last[1].split("/");
        check("distillation stage rows carry x, y and T", firstValues.length >= 3 && lastValues.length >= 3);
        if (firstValues.length >= 3 && lastValues.length >= 3)
        {
            double topX = Double.parseDouble(firstValues[0]);
            double bottomX = Double.parseDouble(lastValues[0]);
            double topT = Double.parseDouble(firstValues[2]);
            double bottomT = Double.parseDouble(lastValues[2]);
            check("distillation profile is monotone (top x " + fmt(topX, 4) + " > bottom x "
                    + fmt(bottomX, 4) + ")", topX > bottomX + 0.1);
            check("distillation reboiler is hotter than the condenser ("
                            + fmt(topT, 2) + " -> " + fmt(bottomT, 2) + " C)",
                    bottomT > topT + 1.0);
        }
        String distillateComposition = unit.metrics().get("distillate_composition");
        check("distillation publishes the product compositions ("
                        + distillateComposition + ")",
                distillateComposition != null && distillateComposition.contains("ethanol="));
    }

    // ---------------------------------------------------- core-parity check ----

    private static LinkedHashMap<String, Double> parameters(ContinuousProcessBlockEntity unit)
    {
        LinkedHashMap<String, Double> parameters = new LinkedHashMap<>();
        parameters.put(DistillationColumnDevice.PARAMETER_STAGE_COUNT, (double) unit.columnStageCount());
        parameters.put(DistillationColumnDevice.PARAMETER_FEED_STAGE, (double) unit.columnFeedStage());
        parameters.put(DistillationColumnDevice.PARAMETER_REFLUX_RATIO, unit.refluxRatio());
        parameters.put(DistillationColumnDevice.PARAMETER_DISTILLATE_FLOW, unit.distillateFlowMolPerS());
        parameters.put(DistillationColumnDevice.PARAMETER_PRESSURE, unit.pressurePa());
        parameters.put(DistillationColumnDevice.PARAMETER_CMO, unit.cmoEnabled() ? 1.0 : 0.0);
        parameters.put(DistillationColumnDevice.PARAMETER_CONDENSER_TOTAL, unit.totalCondenser() ? 1.0 : 0.0);
        parameters.put(DistillationColumnDevice.PARAMETER_REBOILER_PARTIAL,
                unit.equilibriumReboiler() ? 1.0 : 0.0);
        return parameters;
    }

    /**
     * The Minecraft adapter must reproduce the core device on the actual feed
     * stream of the last solve. The feed stream is taken from the solver's last
     * stream table, so the comparison uses exactly the composition, temperature
     * and flow the in-world column saw - no re-derived test input.
     */
    private static void columnMatchesCore(String name, ContinuousProcessBlockEntity unit)
    {
        FlowsheetRun run = runAt(column());
        WorldFlowDevice flow = flowDevice(run, column());
        if (run == null || flow == null || run.flowsheet() == null)
        {
            check(name + " core comparison setup", false);
            return;
        }
        SimpleStreamTable table = FlowsheetScheduler.streamTable(level, run);
        MaterialStream worldFeed = null;
        for (PortEdge edge : run.flowsheet().edges())
        {
            if (!edge.toDevice().equals(flow.id())) continue;
            worldFeed = table.stream(edge.edgeId()).orElse(null);
            if (worldFeed != null) break;
        }
        if (worldFeed == null)
        {
            check(name + " core comparison feed stream", false);
            return;
        }
        ArrayMaterialStream feed = new ArrayMaterialStream();
        double feedFlow = worldFeed.totalMolarFlow();
        for (SpeciesId species : worldFeed.components())
        {
            double flowValue = worldFeed.molarFlow(species);
            if (flowValue > 0.0) feed.setMolarFlow(species, flowValue);
        }
        feed.setTemperatureK(worldFeed.temperatureK());
        feed.setPressurePa(worldFeed.pressurePa());
        feed.setPhase(Phase.LIQUID);
        ArrayMaterialStream distillate = new ArrayMaterialStream();
        ArrayMaterialStream bottoms = new ArrayMaterialStream();
        DistillationColumnDevice core = new DistillationColumnDevice("p35-column-direct",
                ThermoAdapters.distillationVle(), ThermoAdapters.distillationEnthalpy());
        DistillationResult result;
        try
        {
            core.evaluate(new DeviceContext("p35-column-direct", 0.5,
                    Map.of("feed", feed),
                    Map.of("distillate", distillate, "bottoms", bottoms),
                    flow.holdup(), parameters(unit)));
            result = core.lastResult();
        }
        catch (DeviceException exception)
        {
            check(name + " core comparison evaluates (" + exception.diagnosticCode() + ")", false);
            return;
        }
        if (result == null || !result.converged())
        {
            check(name + " core comparison converged", false);
            return;
        }
        SpeciesId light = result.lightComponent();
        if (light == null)
        {
            check(name + " core comparison light component", false);
            return;
        }
        double coreXD = result.distillateComposition().getOrDefault(light, 0.0);
        double coreXB = result.bottomsComposition().getOrDefault(light, 0.0);
        ChemicalMod.LOGGER.info("[DIST-core] {}: world xD={} xB={} D={} B={} | core xD={} xB={} D={} B={}",
                name, unit.metrics().get("xD"), unit.metrics().get("xB"),
                unit.metrics().get("distillate_mol_s"), unit.metrics().get("bottoms_mol_s"),
                fmt(coreXD, 5), fmt(coreXB, 5), fmt(result.distillateFlow(), 6),
                fmt(result.bottomsFlow(), 6));
        check(name + " xD matches the core device (" + unit.metrics().get("xD") + " vs "
                        + fmt(coreXD, 5) + ")",
                Math.abs(metric(unit, "xD") - coreXD) < 2.0e-4);
        check(name + " xB matches the core device (" + unit.metrics().get("xB") + " vs "
                        + fmt(coreXB, 5) + ")",
                Math.abs(metric(unit, "xB") - coreXB) < 2.0e-4);
        check(name + " feed flow matches the core input ("
                        + unit.metrics().get("feed_mol_s") + " vs " + fmt(feedFlow, 6) + " mol/s)",
                relative(feedFlow, metric(unit, "feed_mol_s")) < 5.0e-6);
        check(name + " distillate flow matches the core device ("
                        + unit.metrics().get("distillate_mol_s") + " vs "
                        + fmt(result.distillateFlow(), 6) + " mol/s)",
                relative(result.distillateFlow(), metric(unit, "distillate_mol_s")) < 1.0e-5);
        check(name + " bottoms flow matches the core device ("
                        + unit.metrics().get("bottoms_mol_s") + " vs "
                        + fmt(result.bottomsFlow(), 6) + " mol/s)",
                relative(result.bottomsFlow(), metric(unit, "bottoms_mol_s")) < 1.0e-5);
        check(name + " Qc matches the core device ("
                        + unit.metrics().get("qc_kw") + " vs "
                        + fmt(result.condenserDutyW() / 1000.0, 4) + " kW)",
                Math.abs(metric(unit, "qc_kw") - result.condenserDutyW() / 1000.0) < 1.0e-3);
        check(name + " Qr matches the core device ("
                        + unit.metrics().get("qr_kw") + " vs "
                        + fmt(result.reboilerDutyW() / 1000.0, 4) + " kW)",
                Math.abs(metric(unit, "qr_kw") - result.reboilerDutyW() / 1000.0) < 1.0e-3);
        // convergence state and residual agreement: the in-world column keeps a
        // warm-started solver, so its iteration count may be far below a cold
        // core solve. That is a performance property, not a result difference;
        // the converged products/residuals below must still agree.
        boolean worldConverged = run.status() == SolveStatus.CONVERGED
                && "separating".equals(unit.status())
                && Double.isFinite(metric(unit, "xD"))
                && Double.isFinite(metric(unit, "xB"));
        check(name + " converges like the core device (world " + run.status() + ", core "
                        + (result.converged() ? "CONVERGED" : "FAILED") + ")",
                worldConverged && result.converged());
        int worldIterations = (int) Math.round(metric(unit, "iterations"));
        int coreIterations = result.iterations();
        ChemicalMod.LOGGER.info("[DIST-core] {}: iterations world={} core={} "
                        + "(warm start is allowed to differ; results compared instead)",
                name, worldIterations, coreIterations);
        check(name + " reports a bounded iteration count (world " + worldIterations + ", core "
                        + coreIterations + ", cap " + DistillationSolver.MAX_OUTER_ITERATIONS + ")",
                worldIterations >= 1 && worldIterations <= DistillationSolver.MAX_OUTER_ITERATIONS
                        && coreIterations >= 1 && coreIterations <= DistillationSolver.MAX_OUTER_ITERATIONS);
        check(name + " material residual matches the core device ("
                        + unit.metrics().get("material_residual") + " vs "
                        + fmt(result.materialResidual(), 3) + ")",
                Double.isFinite(metric(unit, "material_residual"))
                        && Math.abs(metric(unit, "material_residual")
                        - result.materialResidual()) < 2.0e-3);
        check(name + " temperature residual matches the core device ("
                        + unit.metrics().get("temperature_residual") + " vs "
                        + fmt(result.temperatureResidual(), 3) + ")",
                Double.isFinite(metric(unit, "temperature_residual"))
                        && Math.abs(metric(unit, "temperature_residual")
                        - result.temperatureResidual()) < 2.0e-3);
        check(name + " composition residual matches the core device ("
                        + unit.metrics().get("composition_residual") + " vs "
                        + fmt(result.compositionResidual(), 3) + ")",
                Double.isFinite(metric(unit, "composition_residual"))
                        && Math.abs(metric(unit, "composition_residual")
                        - result.compositionResidual()) < 2.0e-3);
        if (result.energyAvailable())
        {
            check(name + " energy residual matches the core device ("
                            + unit.metrics().get("relative_energy_residual") + " vs "
                            + fmt(result.relativeEnergyResidual(), 3) + ")",
                    Double.isFinite(metric(unit, "relative_energy_residual"))
                            && Math.abs(metric(unit, "relative_energy_residual")
                            - result.relativeEnergyResidual()) < 5.0e-3);
        }
        else
        {
            check(name + " reports the same missing energy data as the core device",
                    "0".equals(unit.metrics().get("energy_available")));
        }
        check(name + " core material residual is within 1e-6 mol/s ("
                        + fmt(result.materialResidual(), 6) + ")",
                result.materialResidual() <= 1.0e-6);
        if (result.energyAvailable())
        {
            check(name + " core energy residual is within 5% ("
                            + fmt(result.relativeEnergyResidual(), 4) + ")",
                    result.relativeEnergyResidual() <= 0.05);
        }
        if (!result.stages().isEmpty())
        {
            DistillationResult.Stage firstStage = result.stages().get(0);
            String profile = unit.metrics().get("stage_profile");
            if (profile != null && !profile.isBlank())
            {
                String[] first = profile.split(";")[0].split(":");
                String[] values = first.length == 2 ? first[1].split("/") : new String[0];
                if (values.length >= 3)
                {
                    double coreX = firstStage.liquidMoleFractions().getOrDefault(light, 0.0);
                    check(name + " stage-1 x matches the core device ("
                                    + values[0] + " vs " + fmt(coreX, 5) + ")",
                            Math.abs(Double.parseDouble(values[0]) - coreX) < 2.0e-4);
                }
            }
        }
    }

    /**
     * True when the column network converged again; a failure logs the whole
     * run + block-entity panel so the headless suite reports the real code.
     */
    private static boolean recovered(String name)
    {
        FlowsheetRun run = runAt(column());
        ContinuousProcessBlockEntity be = processAt(column());
        boolean ok = run != null && run.status() == SolveStatus.CONVERGED;
        if (!ok)
        {
            logRun(name, run);
            ChemicalMod.LOGGER.warn("[{}] be status={} error={} metrics={}", name,
                    be == null ? "no be" : be.status(),
                    be == null ? "-" : be.metrics().get("error"),
                    be == null ? "-" : be.metrics());
        }
        return ok;
    }

    // ------------------------------------------------------- diagnostics ----

    private static void diagnostics(ContinuousProcessBlockEntity unit)
    {
        ChemicalMod.LOGGER.info("--- distillation column diagnostics ---");
        FlowsheetRun run;

        unit = processAt(column());
        unit.setSetting(ContinuousProcessBlockEntity.CMO, 0.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(column());
        unit = processAt(column());
        if (run == null || !hasCode(run.diagnostics(), "DIST_UNSUPPORTED_MODE"))
            logRun("column cmo=0", run);
        check("cmo = false is rejected with DIST_UNSUPPORTED_MODE",
                run != null && hasCode(run.diagnostics(), "DIST_UNSUPPORTED_MODE"));
        check("cmo = false diagnostics reach the GUI panel (status "
                        + (unit == null ? "no be" : unit.status()) + ")",
                unit != null && "error".equals(unit.status())
                        && "DIST_UNSUPPORTED_MODE".equals(unit.metrics().get("error")));
        unit.setSetting(ContinuousProcessBlockEntity.CMO, 1.0);
        // a failed fixed step leaves the run one step behind (the scheduler
        // reports the failure on one step and re-solves on the next fixed step)
        tickNetwork(TICKS_PER_STEP * 2);
        check("distillation recovers after CMO is restored",
                recovered("cmo restored"));

        unit = processAt(column());
        unit.setSetting(ContinuousProcessBlockEntity.CONDENSER_TOTAL, 0.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(column());
        check("a partial condenser is rejected with DIST_UNSUPPORTED_MODE",
                run != null && hasCode(run.diagnostics(), "DIST_UNSUPPORTED_MODE"));
        unit = processAt(column());
        unit.setSetting(ContinuousProcessBlockEntity.CONDENSER_TOTAL, 1.0);
        tickNetwork(TICKS_PER_STEP);

        unit = processAt(column());
        unit.setSetting(ContinuousProcessBlockEntity.REBOILER_PARTIAL, 0.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(column());
        check("a non-equilibrium reboiler is rejected with DIST_UNSUPPORTED_MODE",
                run != null && hasCode(run.diagnostics(), "DIST_UNSUPPORTED_MODE"));
        unit = processAt(column());
        unit.setSetting(ContinuousProcessBlockEntity.REBOILER_PARTIAL, 1.0);
        tickNetwork(TICKS_PER_STEP * 2);
        check("distillation recovers after the reboiler mode is restored",
                recovered("reboiler restored"));

        unit = processAt(column());
        unit.setSetting(ContinuousProcessBlockEntity.CONDENSER_C, 200.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(column());
        check("a total condenser above the overhead dew point is rejected with DIST_INVALID_INPUT",
                run != null && hasCode(run.diagnostics(), "DIST_INVALID_INPUT"));
        unit = processAt(column());
        unit.setSetting(ContinuousProcessBlockEntity.CONDENSER_C, 25.0);
        tickNetwork(TICKS_PER_STEP);

        unit = processAt(column());
        unit.setSetting(ContinuousProcessBlockEntity.DISTILLATE_FLOW, 100.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(column());
        check("D >= F is rejected with DIST_INVALID_INPUT",
                run != null && hasCode(run.diagnostics(), "DIST_INVALID_INPUT"));
        unit = processAt(column());
        unit.setSetting(ContinuousProcessBlockEntity.DISTILLATE_FLOW,
                StandardDistillationCase.DISTILLATE_FLOW_INTERIM
                        * metric(unit, "feed_mol_s") / StandardDistillationCase.FEED_MOLAR_FLOW);
        tickNetwork(TICKS_PER_STEP * 2);
        check("distillation recovers after D is restored", recovered("D restored"));

        // a feed pair without NRTL parameters must fail explicitly, not fake a split
        ContinuousProcessBlockEntity feed = processAt(feedTank());
        charge(feed, 60.0, "water", 400.0, "ethyl_acetate", 400.0);
        tickNetwork(TICKS_PER_STEP);
        run = runAt(column());
        unit = processAt(column());
        if (run == null || !hasCode(run.diagnostics(), "DIST_VLE_UNAVAILABLE"))
            logRun("column missing data", run);
        check("feed without a water/NRTL pair reports DIST_VLE_UNAVAILABLE",
                run != null && hasCode(run.diagnostics(), "DIST_VLE_UNAVAILABLE"));
        check("missing-data diagnostics reach the GUI panel",
                unit != null && "error".equals(unit.status())
                        && "DIST_VLE_UNAVAILABLE".equals(unit.metrics().get("error")));
        chargeFeed(feed);
        tickNetwork(TICKS_PER_STEP * 2);
        check("distillation recovers after the standard feed is restored",
                recovered("feed restored"));

        // a stopped pump is an idle column, not a fake product
        PumpBlockEntity pump = pumpAt(feedPump());
        if (pump != null) pump.setSpeedRpm(0);
        tickNetwork(TICKS_PER_STEP);
        unit = processAt(column());
        check("a stopped feed pump leaves the column idle (" + (unit == null ? "no be" : unit.status())
                        + ", xD=" + (unit == null ? "-" : unit.metrics().get("xD")) + ")",
                unit != null && "idle".equals(unit.status()));
        if (pump != null) pump.setSpeedRpm(PUMP_RPM);
        tickNetwork(TICKS_PER_STEP * 2);
        check("distillation resumes after the pump restarts", recovered("pump restarted"));
    }

    // ------------------------------------------------ save/reload/pause ----

    private static String settingSignature(ContinuousProcessBlockEntity be)
    {
        return be.columnStageCount() + "/" + be.columnFeedStage() + "/"
                + fmt(be.refluxRatio(), 4) + "/" + fmt(be.distillateFlowMolPerS(), 6) + "/"
                + fmt(be.pressurePa(), 3) + "/" + fmt(be.condenserTemperatureC(), 3) + "/"
                + (be.cmoEnabled() ? 1 : 0) + (be.totalCondenser() ? 1 : 0) + (be.equilibriumReboiler() ? 1 : 0);
    }

    private static void saveReloadAndPause()
    {
        ChemicalMod.LOGGER.info("--- distillation column save/reload + unload ---");
        ContinuousProcessBlockEntity be = processAt(column());
        if (be == null)
        {
            check("distillation save/reload setup", false);
            return;
        }
        double mass = be.getContainer().getTotalMass();
        double temperature = be.getContainer().getTemperature();
        String settings = settingSignature(be);
        CompoundTag saved = be.saveWithoutMetadata();
        CompoundTag itemData = be.saveProcessData();
        ContinuousProcessBlockEntity.tick(level, column(), level.getBlockState(column()), be);
        int levelBefore = level.getBlockState(column()).getValue(DistillationColumnBlock.LEVEL);

        level.setBlockAndUpdate(column(), Blocks.AIR.defaultBlockState());
        NetworkScheduler.invalidate(level, column());
        level.setBlockAndUpdate(column(), processState("distillation_column", Direction.EAST));
        NetworkScheduler.invalidate(level, column());
        ContinuousProcessBlockEntity reloaded = processAt(column());
        check("distillation block entity is recreated on placement", reloaded != null);
        if (reloaded == null) return;
        reloaded.load(saved);
        check("distillation holdup survives save/reload (" + fmt(mass, 2) + " g)",
                Math.abs(reloaded.getContainer().getTotalMass() - mass) < 1.0e-6);
        check("distillation inventory temperature survives save/reload ("
                        + fmt(temperature, 2) + " C)",
                Math.abs(reloaded.getContainer().getTemperature() - temperature) < 1.0e-6);
        check("distillation settings survive save/reload", settingSignature(reloaded).equals(settings));
        ContinuousProcessBlockEntity dropped = new ContinuousProcessBlockEntity(column().east(),
                level.getBlockState(column()));
        dropped.loadProcessData(itemData);
        check("distillation dropped item keeps the holdup",
                Math.abs(dropped.getContainer().getTotalMass() - mass) < 1.0e-6);
        check("distillation dropped item keeps the settings",
                settingSignature(dropped).equals(settings));

        // the level property is restored from the charged sight glass
        ContinuousProcessBlockEntity restored = processAt(column());
        ContinuousProcessBlockEntity.tick(level, column(), level.getBlockState(column()), restored);
        int levelAfter = level.getBlockState(column()).getValue(DistillationColumnBlock.LEVEL);
        check("distillation sight-glass level survives save/reload (" + levelBefore + " -> " + levelAfter + ")",
                levelAfter == levelBefore);

        // recompile the line and confirm the column still runs after the reload
        compileLine(feedTank(), column());
        tickNetwork(TICKS_PER_STEP * 2);
        check("distillation line runs after save/reload ("
                        + (runAt(column()) == null ? "no run" : runAt(column()).status()) + ")",
                runAt(column()) != null && runAt(column()).status() == SolveStatus.CONVERGED);

        check("distillation run can be paused for an unloaded chunk",
                FlowsheetScheduler.pauseForUnload(level, column()));
        FlowsheetRun paused = runAt(column());
        check("distillation run reports PAUSED_UNLOADED while a device is unloaded",
                paused != null && paused.status() == SolveStatus.PAUSED_UNLOADED);
        tickNetwork(2);
        FlowsheetRun resumed = runAt(column());
        check("distillation run resumes and verifies the topology after the pause",
                resumed != null && resumed.status() == SolveStatus.CONVERGED
                        && resumed.topologyRestored());
    }

    // ------------------------------------------------ blockstate / panel ----

    private static void blockStateAndPanel()
    {
        ChemicalMod.LOGGER.info("--- distillation column blockstate + panel ---");
        ContinuousProcessBlockEntity unit = processAt(column());
        if (unit == null)
        {
            check("distillation blockstate setup", false);
            return;
        }
        check("distillation uses the directional P3.5 block model",
                level.getBlockState(column()).getBlock() instanceof DistillationColumnBlock);
        check("distillation facing is preserved",
                level.getBlockState(column()).getValue(P35ProcessBlock.FACING) == Direction.EAST);
        ContinuousProcessBlockEntity.tick(level, column(), level.getBlockState(column()), unit);
        check("distillation block is active while working",
                level.getBlockState(column()).getValue(P35ProcessBlock.ACTIVE));
        int levelNow = level.getBlockState(column()).getValue(DistillationColumnBlock.LEVEL);
        int expected = DistillationColumnBlock.levelForPercent(unit.liquidLevelPercent());
        check("distillation sight-glass level follows the column inventory ("
                        + fmt(unit.liquidLevelPercent(), 1) + "% -> " + levelNow + ")",
                levelNow == expected && levelNow == 2);

        // the client update tag carries the live panel (metrics + diagnostics)
        CompoundTag update = unit.getUpdateTag();
        ContinuousProcessBlockEntity client = new ContinuousProcessBlockEntity(column().west(),
                level.getBlockState(column()));
        client.load(update);
        check("distillation update tag carries the live metrics (" + client.metrics().size()
                        + " rows) and diagnostics (" + client.diagnostics().size() + ")",
                client.metrics().equals(unit.metrics())
                        && !update.getCompound("metrics").isEmpty());
        check("distillation client load restores status / settings / holdup",
                client.status().equals(unit.status())
                        && Math.abs(client.getContainer().getTotalMass()
                        - unit.getContainer().getTotalMass()) < 1.0e-6
                        && Math.abs(client.refluxRatio() - unit.refluxRatio()) < 1.0e-9
                        && Math.abs(client.distillateFlowMolPerS()
                        - unit.distillateFlowMolPerS()) < 1.0e-9);

        // the empty sight glass returns the level to zero and the idle column is quiet
        unit.getContainer().clear();
        unit.publish("idle", Map.of("level_pct", "0"), List.of());
        ContinuousProcessBlockEntity.tick(level, column(), level.getBlockState(column()), unit);
        check("an empty column drains the sight-glass model to level 0",
                level.getBlockState(column()).getValue(DistillationColumnBlock.LEVEL) == 0);
        check("an idle column switches its active blockstate off",
                !level.getBlockState(column()).getValue(P35ProcessBlock.ACTIVE));
    }

    /** The distillation parameters show their current values on the GUI buttons. */
    private static void parameterLabels()
    {
        BlockState state = processState("distillation_column", Direction.NORTH);
        ContinuousProcessBlockEntity unit = new ContinuousProcessBlockEntity(base.offset(8, 20, 0), state);
        unit.setSetting(ContinuousProcessBlockEntity.STAGE_COUNT, 14.0);
        unit.setSetting(ContinuousProcessBlockEntity.FEED_STAGE, 7.0);
        unit.setSetting(ContinuousProcessBlockEntity.REFLUX_RATIO, 2.5);
        unit.setSetting(ContinuousProcessBlockEntity.DISTILLATE_FLOW, 0.42);
        unit.setSetting(ContinuousProcessBlockEntity.CONDENSER_C, 15.0);
        String stages = label(unit, ProcessMenu.PARAMETER_STAGES, "chemical.process.stages");
        String feedStage = label(unit, ProcessMenu.PARAMETER_FEED_STAGE, "chemical.process.feed_stage");
        String reflux = label(unit, ProcessMenu.PARAMETER_REFLUX_RATIO, "chemical.process.reflux_ratio");
        String distillate = label(unit, ProcessMenu.PARAMETER_DISTILLATE_FLOW,
                "chemical.process.distillate_flow");
        String condenser = label(unit, ProcessMenu.PARAMETER_CONDENSER, "chemical.process.condenser");
        check("distillation stage-count button label carries the current value (" + stages + ")",
                stages.contains("14"));
        check("distillation feed-stage button label carries the current value (" + feedStage + ")",
                feedStage.contains("7"));
        check("distillation reflux button label carries the current value (" + reflux + ")",
                reflux.contains("2.50"));
        check("distillation D button label carries the current value (" + distillate + ")",
                distillate.contains("0.420 mol/s"));
        check("distillation condenser button label carries the current value (" + condenser + ")",
                condenser.contains("15 C"));
        check("distillation title is localized",
                !ProcessMenu.metricTitle("xD").getString().isEmpty());
        check("distillation metric titles resolve for the GUI (" + ProcessMenu.metricTitle("qc_kw").getString()
                        + " / " + ProcessMenu.metricTitle("stage_profile").getString() + ")",
                !ProcessMenu.metricTitle("qc_kw").getString().isEmpty()
                        && !ProcessMenu.metricTitle("stage_profile").getString().isEmpty());
    }

    private static String label(ContinuousProcessBlockEntity be, int parameter, String labelKey)
    {
        return ProcessMenu.parameterLabel(parameter, labelKey,
                ProcessMenu.parameterValue(be, parameter)).getString();
    }
}
