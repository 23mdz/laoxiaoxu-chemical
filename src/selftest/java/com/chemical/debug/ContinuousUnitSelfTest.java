package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.flowsheet.FlowsheetScheduler;
import com.chemical.apparatus.flowsheet.FlowsheetRun;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.menu.ProcessMenu;
import com.chemical.reaction.OdeReactionAdapter;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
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
import java.util.Map;

/**
 * P3.4-B in-world acceptance tests for the continuous unit operations:
 *
 * <ol>
 *   <li>CSTR steady-state conversion of the reversible esterification against a
 *       hand CSTR design calculation and an isothermal batch ODE reference;</li>
 *   <li>flash-drum material balance and vapour/liquid enrichment (ethanol/water,
 *       two phase at the drum T/P), plus the explicit single-phase diagnostic;</li>
 *   <li>heat-exchanger energy balance (hot side cools by the LMTD duty);</li>
 *   <li>inline heater duty (outlet temperature rise);</li>
 *   <li>fixed-step determinism: two identical CSTR lines produce identical
 *       results tick for tick;</li>
 *   <li>topology reaction: removing a device recompiles the network, placing it
 *       back restores it, and the saved block-entity NBT keeps the holdup.</li>
 * </ol>
 *
 * <p>Every scenario runs on a real {@link ServerLevel}: the blocks are placed
 * in a forced chunk, the flowsheet scheduler compiles the world graph and the
 * fixed 0.5 s step drives the actual core devices. Commit mode is required for
 * transport/holdup writes, exactly like the P3.3 scheduler contract.</p>
 */
public final class ContinuousUnitSelfTest
{
    private static final int TICKS_PER_STEP = FlowsheetScheduler.STEP_TICKS;
    /** Feed mixture per 1 mol of each organic reactant: 118.35 mL (25 C). */
    private static final double MIXTURE_ML_PER_MOL = 118.35;
    private static final double ETHANOL_G_PER_MOL = 46.07;
    private static final double ACETIC_G_PER_MOL = 60.05;
    private static final double SULFURIC_G_PER_MOL = 98.08 * 0.051;
    private static final double MOLAR_MASS_ESTER = 88.11;

    private static int FAILURES;
    private static ServerLevel level;
    private static BlockPos base;
    private static int chunkX;
    private static int chunkZ;

    private static double feedEthanolMol;
    private static double feedVolumeMl;
    private static double cstrInitialTemperatureC = 80.0;

    private ContinuousUnitSelfTest()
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
        ChemicalMod.LOGGER.info("=== Chemical continuous unit operations (P3.4-B) tests ===");
        level = serverLevel;
        try
        {
            BlockPos spawn = level.getSharedSpawnPos();
            chunkX = (spawn.getX() >> 4) + 24;
            chunkZ = (spawn.getZ() >> 4) + 24;
            base = new BlockPos(chunkX * 16 + 8, 110, chunkZ * 16 + 8);
            level.setChunkForced(chunkX, chunkZ, true);
            level.getChunk(chunkX, chunkZ);
            clearArea();
            NetworkScheduler.resetForTests(level);

            buildCstrLines();
            tickNetwork(TICKS_PER_STEP * 40);
            cstrSteadyState();
            determinism();
            breakAndReplace();
            saveReloadKeepsHoldup();

            buildFlashLine();
            tickNetwork(TICKS_PER_STEP * 20);
            flashTwoPhase();
            tickNetwork(TICKS_PER_STEP * 20);
            flashMassBalance();

            buildExchangerLine();
            tickNetwork(TICKS_PER_STEP * 30);
            exchangerEnergy();

            buildHeaterLine();
            tickNetwork(TICKS_PER_STEP * 30);
            heaterEnergy();
            processPanelSync();
        }
        catch (RuntimeException exception)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] continuous unit test threw", exception);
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
            ChemicalMod.LOGGER.info("=== continuous unit tests done, {} failure(s) ===", FAILURES);
        }
        return FAILURES;
    }

    // ------------------------------------------------------------- layout ----

    private static void clearArea()
    {
        for (int x = -2; x <= 12; x++)
            for (int y = -2; y <= 16; y++)
                for (int z = -22; z <= 22; z++)
                    level.setBlockAndUpdate(base.offset(x, y, z), Blocks.AIR.defaultBlockState());
    }

    private static Block processBlock(String id)
    {
        Item item = ChemicalRegistries.PROCESS_ITEMS.get(id).get();
        if (!(item instanceof BlockItem blockItem))
            throw new IllegalStateException("not a process block item: " + id);
        return blockItem.getBlock();
    }

    private static Block pumpBlock()
    {
        Item item = ChemicalRegistries.apparatusItem("pump");
        if (!(item instanceof BlockItem blockItem)) throw new IllegalStateException("no pump item");
        return blockItem.getBlock();
    }

    private static void place(Block block, BlockPos pos)
    {
        level.setBlockAndUpdate(pos, block.defaultBlockState());
    }

    private static void placePump(BlockPos pos)
    {
        BlockState state = pumpBlock().defaultBlockState()
                .setValue(com.chemical.block.PumpBlock.FACING, Direction.WEST)
                .setValue(com.chemical.block.PumpBlock.EXTRACT, true);
        level.setBlockAndUpdate(pos, state);
    }

    private static ContinuousProcessBlockEntity processAt(BlockPos pos)
    {
        return level.getBlockEntity(pos) instanceof ContinuousProcessBlockEntity be ? be : null;
    }

    private static PumpBlockEntity pumpAt(BlockPos pos)
    {
        return level.getBlockEntity(pos) instanceof PumpBlockEntity pump ? pump : null;
    }

    /** Charges {@code volumeMl} of the 1:1 ethanol/acetic-acid + H2SO4 mixture. */
    private static void chargeMixture(ContinuousProcessBlockEntity be, double volumeMl, double celsius)
    {
        double moles = volumeMl / MIXTURE_ML_PER_MOL;
        be.getContainer().insert("ethanol", ETHANOL_G_PER_MOL * moles);
        be.getContainer().insert("acetic_acid", ACETIC_G_PER_MOL * moles);
        be.getContainer().insert("sulfuric_acid", SULFURIC_G_PER_MOL * moles);
        be.getContainer().setTemperature(celsius);
    }

    private static void leaveOnlyWater(ContinuousProcessBlockEntity be, double litres, double celsius)
    {
        be.getContainer().clear();
        be.getContainer().insert("water", litres * 1000.0);
        be.getContainer().setTemperature(celsius);
    }

    private static double flashInitialMass;

    private static void chargeEthanolWater(ContinuousProcessBlockEntity be, double litres, double celsius)
    {
        // 0.5 mol ethanol + 0.5 mol water occupy (58.39 + 9.01)/2 = 33.7 mL
        double totalMoles = litres * 1000.0 / ((58.39 + 9.01) / 2.0);
        double perSpecies = totalMoles / 2.0;
        be.getContainer().clear();
        be.getContainer().insert("ethanol", perSpecies * 46.07);
        be.getContainer().insert("water", perSpecies * 18.015);
        be.getContainer().setTemperature(celsius);
    }

    private static void tickNetwork(int ticks)
    {
        for (int i = 0; i < ticks; i++) NetworkScheduler.tick(level);
    }

    private static FlowsheetRun runAt(BlockPos pos)
    {
        return FlowsheetScheduler.runAt(level, pos).orElse(null);
    }

    private static void enableCommit(BlockPos pos)
    {
        FlowsheetScheduler.setCommitMode(level, pos, true);
    }

    // ----------------------------------------------------------- CSTR line ----

    private static final int LINE_LENGTH = 4;
    private static BlockPos cstrLineBase() { return base; }
    private static BlockPos cstrLineBBase() { return base.above(6); }
    private static BlockPos feedTank(BlockPos origin) { return origin; }
    private static BlockPos pumpPos(BlockPos origin) { return origin.east(); }
    private static BlockPos cstrPos(BlockPos origin) { return origin.east(2); }
    private static BlockPos productPos(BlockPos origin) { return origin.east(3); }

    private static void buildCstrLines()
    {
        buildCstrLine(cstrLineBase(), true);
        buildCstrLine(cstrLineBBase(), false);
        NetworkScheduler.invalidate(level, cstrLineBase());
        tickNetwork(2);
    }

    private static void buildCstrLine(BlockPos origin, boolean recordReference)
    {
        place(processBlock("process_tank"), feedTank(origin));
        placePump(pumpPos(origin));
        place(processBlock("cstr_reactor"), cstrPos(origin));
        place(processBlock("process_tank"), productPos(origin));
        ContinuousProcessBlockEntity feed = processAt(feedTank(origin));
        ContinuousProcessBlockEntity cstr = processAt(cstrPos(origin));
        if (feed == null || cstr == null) return;
        chargeMixture(feed, 6_000.0, cstrInitialTemperatureC);
        chargeMixture(cstr, 1_000.0, cstrInitialTemperatureC);
        cstr.setSetting(ContinuousProcessBlockEntity.CONTROLLER_MAX_W, 50_000.0);
        cstr.setTargetTemperatureC(cstrInitialTemperatureC);
        PumpBlockEntity pump = pumpAt(pumpPos(origin));
        if (pump != null) pump.setSpeedRpm(60);
        if (recordReference)
        {
            feedEthanolMol = feed.getContainer().getMass("ethanol") / ETHANOL_G_PER_MOL;
            feedVolumeMl = feed.getContainer().getTotalVolume();
        }
        NetworkScheduler.invalidate(level, origin);
        runAt(origin);
        enableCommit(origin);
    }

    private static double conversionOf(ContinuousProcessBlockEntity be)
    {
        double ethanol = be.getContainer().getMass("ethanol") / ETHANOL_G_PER_MOL;
        double ester = be.getContainer().getMass("ethyl_acetate") / MOLAR_MASS_ESTER;
        double total = ethanol + ester;
        return total > 0 ? ester / total : 0.0;
    }

    private static void cstrSteadyState()
    {
        ContinuousProcessBlockEntity cstr = processAt(cstrPos(cstrLineBase()));
        ContinuousProcessBlockEntity feed = processAt(feedTank(cstrLineBase()));
        FlowsheetRun run = runAt(cstrLineBase());
        if (cstr == null || feed == null || run == null)
        {
            check("CSTR line compiled and placed", false);
            return;
        }
        check("CSTR line compiled into a flowsheet run (devices "
                        + run.flowsheet().devices().size() + ")",
                run.flowsheet() != null && run.stats().nodes() == 4
                        && run.flowsheet().devices().size() == 4);
        double conversion = conversionOf(cstr);
        double temperature = cstr.getContainer().getTemperature();
        double catalyst = cstr.getContainer().getMass("sulfuric_acid");
        ChemicalMod.LOGGER.info("[CSTR] X={} T={} catalyst={}g feedLeft={}g",
                String.format(java.util.Locale.ROOT, "%.4f", conversion),
                String.format(java.util.Locale.ROOT, "%.2f", temperature),
                String.format(java.util.Locale.ROOT, "%.2f", catalyst),
                String.format(java.util.Locale.ROOT, "%.1f", feed.getContainer().getTotalMass()));

        double cstrVolume = conversionVolumeLitres(cstr);
        double catalystConc = cstrVolume > 0
                ? cstr.getContainer().getMass("sulfuric_acid") / 98.08 / cstrVolume : 0.0;
        double hand = handConversion(cstrVolume, pumpFlowLitresPerSecond(), catalystConc);
        double batch = batchEquilibriumConversion();
        ChemicalMod.LOGGER.info("[CSTR] hand-calc X={} batch-equilibrium X={}",
                String.format(java.util.Locale.ROOT, "%.4f", hand),
                String.format(java.util.Locale.ROOT, "%.4f", batch));
        check("CSTR reached a steady conversion in (0.30 .. 0.55) (X="
                + String.format(java.util.Locale.ROOT, "%.3f", conversion) + ")",
                conversion > 0.30 && conversion < 0.55);
        check("CSTR conversion matches the hand CSTR design equation within 0.10 (delta="
                        + String.format(java.util.Locale.ROOT, "%.4f", Math.abs(conversion - hand)) + ")",
                Math.abs(conversion - hand) <= 0.10);
        check("CSTR conversion is below the batch equilibrium conversion (batch="
                        + String.format(java.util.Locale.ROOT, "%.3f", batch) + ")",
                batch > conversion + 0.05 && batch > 0.55 && batch < 0.70);
        check("CSTR produced ethyl acetate (" + String.format(java.util.Locale.ROOT, "%.1f",
                cstr.getContainer().getMass("ethyl_acetate")) + " g holdup)", 
                cstr.getContainer().getMass("ethyl_acetate") > 100.0);
        check("CSTR holds its 80 C setpoint (T=" + String.format(java.util.Locale.ROOT, "%.2f",
                temperature) + " C)", Math.abs(temperature - cstrInitialTemperatureC) < 5.0);
        check("CSTR catalyst is present (H2SO4=" + String.format(java.util.Locale.ROOT, "%.2f",
                catalyst) + " g)", catalyst > 10.0);
        check("CSTR line solved converged (" + run.status() + ")",
                run.status() == SolveStatus.CONVERGED);
        check("CSTR outlet is transported to the product tank ("
                        + String.format(java.util.Locale.ROOT, "%.1f",
                        processAt(productPos(cstrLineBase())).getContainer().getTotalMass()) + " g)",
                processAt(productPos(cstrLineBase())) != null
                        && processAt(productPos(cstrLineBase())).getContainer().getMass("ethyl_acetate") > 1.0);

        // total mass balance over the whole line (all species, all containers)
        double initial = 6_000.0 / MIXTURE_ML_PER_MOL
                * (ETHANOL_G_PER_MOL + ACETIC_G_PER_MOL + SULFURIC_G_PER_MOL)
                + 1_000.0 / MIXTURE_ML_PER_MOL
                * (ETHANOL_G_PER_MOL + ACETIC_G_PER_MOL + SULFURIC_G_PER_MOL);
        double finalMass = feed.getContainer().getTotalMass()
                + cstr.getContainer().getTotalMass()
                + processAt(productPos(cstrLineBase())).getContainer().getTotalMass()
                + (pumpAt(pumpPos(cstrLineBase())) == null ? 0.0
                : pumpAt(pumpPos(cstrLineBase())).getTank().getTotalMass());
        check("CSTR line mass balance (initial " + String.format(java.util.Locale.ROOT, "%.2f", initial)
                        + " g, final " + String.format(java.util.Locale.ROOT, "%.2f", finalMass) + " g)",
                Math.abs(initial - finalMass) < 1.0);
    }

    private static double conversionVolumeLitres(ContinuousProcessBlockEntity cstr)
    {
        return cstr.getContainer().getTotalVolume() / 1000.0;
    }

    private static double pumpFlowLitresPerSecond()
    {
        FlowsheetRun run = runAt(cstrLineBase());
        return run == null ? 0.2 : run.pumpBudgetMlPerS() / 1000.0;
    }

    /**
     * Ideal CSTR design equation for A+B &lt;-&gt; C+D with equal feed
     * concentrations and a first-order acid catalyst:
     * {@code X = a(1-X)^2 - (a/K) X^2} where
     * {@code a = k(T) C_cat C_A0 tau}, {@code tau = V/Q}. The rate constants are
     * evaluated exactly like the ODE kernel (298.15 K reference anchor), and the
     * catalyst concentration enters the rate law with its declared order 1.
     */
    private static double handConversion(double reactorLitres, double flowLitresPerSecond,
                                         double catalystMolPerLitre)
    {
        double temperatureK = cstrInitialTemperatureC + 273.15;
        double gasConstant = 8.314462618;
        double k = 0.002 * Math.exp(50_000.0 / gasConstant * (1.0 / 298.15 - 1.0 / temperatureK));
        double equilibrium = 4.0 * Math.exp(5_000.0 / gasConstant * (1.0 / 298.15 - 1.0 / temperatureK));
        double feedConcentration = feedEthanolMol / (feedVolumeMl / 1000.0);
        double tau = flowLitresPerSecond > 0 ? reactorLitres / flowLitresPerSecond : 0.0;
        double a = k * catalystMolPerLitre * feedConcentration * tau;
        double b = a / equilibrium;
        double equilibriumConversion = Math.sqrt(equilibrium) / (1.0 + Math.sqrt(equilibrium));
        double low = 0.0;
        double high = equilibriumConversion;
        for (int iteration = 0; iteration < 200; iteration++)
        {
            double middle = 0.5 * (low + high);
            double residual = a * (1.0 - middle) * (1.0 - middle) - b * middle * middle - middle;
            if (residual > 0) low = middle;
            else high = middle;
        }
        return 0.5 * (low + high);
    }

    /** Isothermal batch reference integrated with the same ODE kernel. */
    private static double batchEquilibriumConversion()
    {
        Reaction esterification = ReactionRegistry.get("esterification").orElse(null);
        if (esterification == null) return 0.0;
        SimpleChemicalContainer batch = new SimpleChemicalContainer(4_000);
        double moles = 1_000.0 / MIXTURE_ML_PER_MOL;
        batch.insert("ethanol", ETHANOL_G_PER_MOL * moles);
        batch.insert("acetic_acid", ACETIC_G_PER_MOL * moles);
        batch.insert("sulfuric_acid", SULFURIC_G_PER_MOL * moles);
        batch.setTemperature(cstrInitialTemperatureC);
        OdeReactionAdapter.KernelCache kernel = new OdeReactionAdapter.KernelCache();
        double[] limiting = {0.0};
        for (int tick = 0; tick < 2_000; tick++)
        {
            batch.setTemperature(cstrInitialTemperatureC);
            OdeReactionAdapter.step(batch, List.of(esterification), esterification,
                    0.0, 293.15, 0.0, null, 0.0, limiting, kernel);
        }
        double ethanol = batch.getMass("ethanol") / ETHANOL_G_PER_MOL;
        double ester = batch.getMass("ethyl_acetate") / MOLAR_MASS_ESTER;
        return ethanol + ester > 0 ? ester / (ethanol + ester) : 0.0;
    }

    private static void determinism()
    {
        ContinuousProcessBlockEntity a = processAt(cstrPos(cstrLineBase()));
        ContinuousProcessBlockEntity b = processAt(cstrPos(cstrLineBBase()));
        if (a == null || b == null)
        {
            check("determinism lines exist", false);
            return;
        }
        double worst = 0.0;
        java.util.LinkedHashSet<String> species = new java.util.LinkedHashSet<>(a.getContainer().getContents().keySet());
        species.addAll(b.getContainer().getContents().keySet());
        for (String id : species)
            worst = Math.max(worst, Math.abs(a.getContainer().getMass(id) - b.getContainer().getMass(id)));
        double deltaT = Math.abs(a.getContainer().getTemperature() - b.getContainer().getTemperature());
        ChemicalMod.LOGGER.info("[CSTR] determinism: worst species delta={} g, T delta={} K",
                String.format(java.util.Locale.ROOT, "%.3e", worst),
                String.format(java.util.Locale.ROOT, "%.3e", deltaT));
        check("fixed-step determinism: two identical CSTR lines agree (delta "
                + String.format(java.util.Locale.ROOT, "%.2e", worst) + " g)", worst < 1.0e-9);
        check("fixed-step determinism: identical reactor temperatures", deltaT < 1.0e-9);
    }

    private static void breakAndReplace()
    {
        BlockPos pos = cstrPos(cstrLineBBase());
        ContinuousProcessBlockEntity before = processAt(pos);
        FlowsheetRun run = runAt(cstrLineBBase());
        if (before == null || run == null)
        {
            check("break/replace setup", false);
            return;
        }
        int devicesBefore = run.flowsheet() == null ? -1 : run.flowsheet().devices().size();
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        NetworkScheduler.invalidate(level, pos);
        tickNetwork(4);
        FlowsheetRun broken = runAt(cstrLineBBase());
        boolean removed = broken == null || broken.flowsheet() == null
                || broken.flowsheet().devices().size() < devicesBefore;
        check("removing the CSTR recompiles the network without it (" + devicesBefore
                + " -> " + (broken == null || broken.flowsheet() == null ? "none"
                : broken.flowsheet().devices().size()) + " devices)", removed);

        level.setBlockAndUpdate(pos, processBlock("cstr_reactor").defaultBlockState());
        NetworkScheduler.invalidate(level, pos);
        tickNetwork(4);
        ContinuousProcessBlockEntity restored = processAt(pos);
        check("replacing the CSTR restores the device", restored != null);
        FlowsheetRun restoredRun = runAt(cstrLineBBase());
        check("replacing the CSTR recompiles the flowsheet",
                restoredRun != null && restoredRun.flowsheet() != null
                        && restoredRun.flowsheet().devices().size() == devicesBefore);
    }

    private static void saveReloadKeepsHoldup()
    {
        BlockPos pos = cstrPos(cstrLineBBase());
        ContinuousProcessBlockEntity be = processAt(pos);
        if (be == null)
        {
            check("save/reload setup", false);
            return;
        }
        // the break/replace test recreated an empty reactor: give it a known
        // charge so the NBT round trip carries real contents
        if (be.getContainer().isEmpty()) chargeMixture(be, 500.0, 55.0);
        double mass = be.getContainer().getTotalMass();
        double temperature = be.getContainer().getTemperature();
        CompoundTag saved = be.saveWithoutMetadata();
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos, processBlock("cstr_reactor").defaultBlockState());
        ContinuousProcessBlockEntity reloaded = processAt(pos);
        check("CSTR block entity is recreated on placement", reloaded != null);
        if (reloaded == null) return;
        reloaded.load(saved);
        check("CSTR holdup survives save/reload ("
                        + String.format(java.util.Locale.ROOT, "%.2f", reloaded.getContainer().getTotalMass())
                        + " g of " + String.format(java.util.Locale.ROOT, "%.2f", mass) + " g)",
                Math.abs(reloaded.getContainer().getTotalMass() - mass) < 1.0e-6);
        check("CSTR temperature survives save/reload ("
                        + String.format(java.util.Locale.ROOT, "%.2f", reloaded.getContainer().getTemperature())
                        + " C)", Math.abs(reloaded.getContainer().getTemperature() - temperature) < 1.0e-6);
    }

    // ---------------------------------------------------------- FLASH line ----

    private static final int FLASH_ORIGIN_Z = 8;
    private static BlockPos flashBase() { return base.offset(0, 0, FLASH_ORIGIN_Z); }
    private static BlockPos flashFeedTank() { return flashBase(); }
    private static BlockPos flashPump() { return flashBase().east(); }
    private static BlockPos flashDrum() { return flashBase().east(2); }
    private static BlockPos flashLiquidTank() { return flashBase().east(3); }

    private static void buildFlashLine()
    {
        BlockPos origin = flashBase();
        place(processBlock("process_tank"), flashFeedTank());
        placePump(flashPump());
        place(processBlock("flash_drum"), flashDrum());
        place(processBlock("process_tank"), flashLiquidTank());
        chargeEthanolWater(processAt(flashFeedTank()), 3.5, 70.0);
        flashInitialMass = processAt(flashFeedTank()).getContainer().getTotalMass();
        processAt(flashDrum()).setTargetTemperatureC(70.0);
        processAt(flashDrum()).setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 45_000.0);
        PumpBlockEntity pump = pumpAt(flashPump());
        if (pump != null) pump.setSpeedRpm(60);
        NetworkScheduler.invalidate(level, origin);
        runAt(origin);
        enableCommit(origin);
    }

    private static void flashTwoPhase()
    {
        ContinuousProcessBlockEntity drum = processAt(flashDrum());
        ContinuousProcessBlockEntity liquid = processAt(flashLiquidTank());
        if (drum == null || liquid == null)
        {
            check("flash line built", false);
            return;
        }
        double vapourFraction = metric(drum, "vapour_fraction");
        double yEthanol = metric(drum, "y_ethanol");
        double xEthanol = metric(drum, "x_ethanol");
        double vapourTotal = metric(drum, "vapour_total_g");
        double liquidTotal = metric(drum, "liquid_total_g");
        double zEthanol = metric(drum, "z_ethanol");
        ChemicalMod.LOGGER.info("[FLASH] z(C2H5OH)={} vapour_fraction={} y(C2H5OH)={} x(C2H5OH)={} "
                        + "vented={} g liquidRouted={} g",
                String.format(java.util.Locale.ROOT, "%.3f", zEthanol),
                String.format(java.util.Locale.ROOT, "%.4f", vapourFraction),
                String.format(java.util.Locale.ROOT, "%.3f", yEthanol),
                String.format(java.util.Locale.ROOT, "%.3f", xEthanol),
                String.format(java.util.Locale.ROOT, "%.1f", vapourTotal),
                String.format(java.util.Locale.ROOT, "%.1f", liquidTotal));
        check("flash feed composition is the charged 50/50 mixture (z(C2H5OH)="
                        + String.format(java.util.Locale.ROOT, "%.3f", zEthanol) + ")",
                Math.abs(zEthanol - 0.5) < 0.01);
        check("flash drum produced both a vapour and a liquid stream ("
                        + String.format(java.util.Locale.ROOT, "%.1f", vapourTotal) + " g vapour, "
                        + String.format(java.util.Locale.ROOT, "%.1f", liquidTotal) + " g liquid)",
                vapourTotal > 100.0 && liquidTotal > 10.0);
        check("flash vapour is ethanol-enriched (y=" + String.format(java.util.Locale.ROOT, "%.3f", yEthanol)
                        + " vs x=" + String.format(java.util.Locale.ROOT, "%.3f", xEthanol) + ")",
                yEthanol > xEthanol + 0.1);
        check("flash vapour fraction is in (0, 1) ("
                        + String.format(java.util.Locale.ROOT, "%.3f", vapourFraction) + ")",
                vapourFraction > 0.3 && vapourFraction < 0.95);
        check("flash liquid product carries the liquid composition (x="
                        + String.format(java.util.Locale.ROOT, "%.3f", xEthanol) + ")",
                xEthanol > 0.2 && xEthanol < 0.45);
    }

    private static void flashMassBalance()
    {
        ContinuousProcessBlockEntity feed = processAt(flashFeedTank());
        ContinuousProcessBlockEntity drum = processAt(flashDrum());
        ContinuousProcessBlockEntity liquid = processAt(flashLiquidTank());
        FlowsheetRun run = runAt(flashBase());
        if (drum == null || feed == null || liquid == null || run == null)
        {
            check("flash mass balance setup", false);
            return;
        }
        double vented = metric(drum, "vapour_total_g");
        double routedLiquid = metric(drum, "liquid_total_g");
        double routerFeed = metric(drum, "feed_total_g");
        double finalMass = feed.getContainer().getTotalMass() + liquid.getContainer().getTotalMass()
                + drum.getContainer().getTotalMass()
                + (pumpAt(flashPump()) == null ? 0.0 : pumpAt(flashPump()).getTank().getTotalMass());
        ChemicalMod.LOGGER.info("[FLASH] mass balance initial={} g final={} g vented={} g feedRouted={} g",
                String.format(java.util.Locale.ROOT, "%.3f", flashInitialMass),
                String.format(java.util.Locale.ROOT, "%.3f", finalMass),
                String.format(java.util.Locale.ROOT, "%.3f", vented),
                String.format(java.util.Locale.ROOT, "%.3f", routerFeed));
        check("flash material balance closes (initial - final - vented = "
                        + String.format(java.util.Locale.ROOT, "%.3f",
                        flashInitialMass - finalMass - vented) + " g)",
                Math.abs(flashInitialMass - finalMass - vented) < 1.0);
        check("flash liquid routed equals the liquid captured in the product tank ("
                        + String.format(java.util.Locale.ROOT, "%.2f", routedLiquid) + " g routed, "
                        + String.format(java.util.Locale.ROOT, "%.2f",
                        liquid.getContainer().getTotalMass()) + " g captured)",
                Math.abs(routedLiquid - liquid.getContainer().getTotalMass()) < 1.0);

        // single-phase feed is routed to the matching outlet and reported, not
        // turned into a fabricated split or a plant failure
        drum.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 200_000.0);
        chargeEthanolWater(feed, 1.0, 70.0);
        tickNetwork(TICKS_PER_STEP * 3);
        FlowsheetRun singlePhase = runAt(flashBase());
        boolean reported = singlePhase != null
                && singlePhase.status() == SolveStatus.CONVERGED
                && "liquid".equals(drum.metrics().get("single_phase"))
                && drum.diagnostics().stream()
                .anyMatch(line -> line.contains("FLASH_SINGLE_PHASE"));
        check("single-phase flash routes the feed and reports FLASH_SINGLE_PHASE", reported);
        drum.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 45_000.0);
        tickNetwork(TICKS_PER_STEP * 3);
        FlowsheetRun recovered = runAt(flashBase());
        check("flash run recovers after restoring the two-phase pressure",
                recovered != null && recovered.status() == SolveStatus.CONVERGED);
    }

    private static double metric(ContinuousProcessBlockEntity be, String key)
    {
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

    // ------------------------------------------------------ EXCHANGER line ----

    private static final int HX_ORIGIN_Z = -8;
    private static BlockPos hxBase() { return base.offset(0, 0, HX_ORIGIN_Z); }

    private static void buildExchangerLine()
    {
        BlockPos origin = hxBase();
        place(processBlock("process_tank"), origin);
        placePump(origin.east());
        place(processBlock("heat_exchanger"), origin.east(2));
        place(processBlock("process_tank"), origin.east(3));
        leaveOnlyWater(processAt(origin), 4.0, 90.0);
        ContinuousProcessBlockEntity hx = processAt(origin.east(2));
        hx.setSetting(ContinuousProcessBlockEntity.UA_W_PER_K, 200.0);
        hx.setSetting(ContinuousProcessBlockEntity.COOLANT_C, 20.0);
        hx.setSetting(ContinuousProcessBlockEntity.COOLANT_FLOW_LPS, 0.5);
        PumpBlockEntity pump = pumpAt(origin.east());
        if (pump != null) pump.setSpeedRpm(60);
        NetworkScheduler.invalidate(level, origin);
        runAt(origin);
        enableCommit(origin);
    }

    private static void exchangerEnergy()
    {
        ContinuousProcessBlockEntity hx = processAt(hxBase().east(2));
        if (hx == null)
        {
            check("heat-exchanger block exists", false);
            return;
        }
        double hotIn = metric(hx, "hot_in_k") - 273.15;
        double hotOut = metric(hx, "hot_out_k") - 273.15;
        double coldOut = metric(hx, "cold_out_k") - 273.15;
        double duty = metric(hx, "duty_w");
        ChemicalMod.LOGGER.info("[HX] hotIn={} C hotOut={} C coldOut={} C duty={} W",
                String.format(java.util.Locale.ROOT, "%.2f", hotIn),
                String.format(java.util.Locale.ROOT, "%.2f", hotOut),
                String.format(java.util.Locale.ROOT, "%.2f", coldOut),
                String.format(java.util.Locale.ROOT, "%.1f", duty));
        check("heat exchanger cools the hot stream below 80 C (hot out="
                + String.format(java.util.Locale.ROOT, "%.2f", hotOut) + " C)",
                hotOut > 70.0 && hotOut < 80.0);
        check("heat exchanger heats the utility stream (cold out="
                + String.format(java.util.Locale.ROOT, "%.2f", coldOut) + " C)",
                coldOut > 23.0 && coldOut < 30.0);
        // hand check: hot side energy loss equals the reported duty
        double hotFlowMolPerS = 0.2 * 1000.0 / 18.015;
        double cp = com.chemical.apparatus.flowsheet.ThermoAdapters
                .molarHeatCapacity("water", com.chemical.core.species.SpeciesApi.Phase.LIQUID);
        double hotSideDuty = hotFlowMolPerS * cp * (hotIn - hotOut);
        check("heat-exchanger energy balance: hot-side Q="
                        + String.format(java.util.Locale.ROOT, "%.0f", hotSideDuty)
                        + " W vs UA/LMTD duty=" + String.format(java.util.Locale.ROOT, "%.0f", duty) + " W",
                duty > 8_000.0 && Math.abs(hotSideDuty - duty) < 0.15 * duty);
        check("heat exchanger reports no diagnostics", hx.diagnostics().isEmpty());
    }

    // --------------------------------------------------------- HEATER line ----

    private static final int HEATER_ORIGIN_Z = -16;
    private static BlockPos heaterBase() { return base.offset(0, 0, HEATER_ORIGIN_Z); }

    private static void buildHeaterLine()
    {
        BlockPos origin = heaterBase();
        place(processBlock("process_tank"), origin);
        placePump(origin.east());
        place(processBlock("process_heater"), origin.east(2));
        place(processBlock("process_tank"), origin.east(3));
        leaveOnlyWater(processAt(origin), 4.0, 20.0);
        processAt(origin.east(2)).setSetting(ContinuousProcessBlockEntity.HEAT_DUTY_W, 5_000.0);
        PumpBlockEntity pump = pumpAt(origin.east());
        if (pump != null) pump.setSpeedRpm(60);
        NetworkScheduler.invalidate(level, origin);
        runAt(origin);
        enableCommit(origin);
    }

    private static void heaterEnergy()
    {
        ContinuousProcessBlockEntity heater = processAt(heaterBase().east(2));
        if (heater == null)
        {
            check("inline heater block exists", false);
            return;
        }
        double in = metric(heater, "in_k") - 273.15;
        double out = metric(heater, "out_k") - 273.15;
        double duty = metric(heater, "duty_w");
        double cp = com.chemical.apparatus.flowsheet.ThermoAdapters
                .molarHeatCapacity("water", com.chemical.core.species.SpeciesApi.Phase.LIQUID);
        double rise = duty / (0.2 * 1000.0 / 18.015 * cp);
        ChemicalMod.LOGGER.info("[HEATER] in={} C out={} C duty={} W expectedRise={} K",
                String.format(java.util.Locale.ROOT, "%.2f", in),
                String.format(java.util.Locale.ROOT, "%.2f", out),
                String.format(java.util.Locale.ROOT, "%.1f", duty),
                String.format(java.util.Locale.ROOT, "%.2f", rise));
        check("inline heater adds the expected temperature rise ("
                        + String.format(java.util.Locale.ROOT, "%.2f", out - in) + " K vs "
                        + String.format(java.util.Locale.ROOT, "%.2f", rise) + " K)",
                Math.abs((out - in) - rise) < 0.5);
        check("inline heater outlet is 24..28 C (out="
                + String.format(java.util.Locale.ROOT, "%.2f", out) + " C)", out > 24.0 && out < 28.0);
        check("inline heater reports no diagnostics", heater.diagnostics().isEmpty());
    }

    // ------------------------------------------------ process screen sync ----

    /**
     * GUI defect regression (P3.4-D): the update tag must carry the transient
     * metrics/diagnostics panel and a client-side {@code load()} must restore it,
     * while a save-game tag must not persist that transient panel. The parameter
     * buttons must render their current value (the ProcessScreen uses
     * {@link ProcessMenu#parameterLabel}).
     */
    private static void processPanelSync()
    {
        BlockPos pos = base.offset(8, 12, 20);
        ContinuousProcessBlockEntity source = new ContinuousProcessBlockEntity(pos,
                processBlock("cstr_reactor").defaultBlockState());
        source.setTargetTemperatureC(80.0);
        source.getContainer().insert("water", 100.0);
        source.getContainer().setTemperature(42.0);

        LinkedHashMap<String, String> metrics = new LinkedHashMap<>();
        metrics.put("temperature_k", "353.15");
        metrics.put("holdup_mol", "17.3300");
        metrics.put("feed_mol_s", "3.4675");
        metrics.put("reactions", "1");
        source.publish("running", metrics, List.of(
                "SUBSTEPPED: 0.5 s step split into 2 numerical substeps",
                "FLOW_THROTTLED: pump 'pump@1,2,3' throttled 200.0 -> 120.0 mL/s"));

        CompoundTag update = source.getUpdateTag();
        check("update tag carries the metrics panel ("
                        + update.getCompound("metrics").size() + " entries)",
                update.getCompound("metrics").size() == metrics.size());
        ContinuousProcessBlockEntity client = new ContinuousProcessBlockEntity(pos.east(),
                processBlock("cstr_reactor").defaultBlockState());
        client.load(update);
        check("client load restores the metrics panel", metrics.equals(client.metrics()));
        check("client load restores the diagnostics panel ("
                        + client.diagnostics().size() + " lines)",
                client.diagnostics().size() == 2
                        && client.diagnostics().get(0).startsWith("SUBSTEPPED"));
        check("client load restores the status and settings",
                "running".equals(client.status())
                        && Math.abs(client.targetTemperatureC() - 80.0) < 1.0e-9
                        && Math.abs(client.getContainer().getMass("water") - 100.0) < 1.0e-9
                        && Math.abs(client.getContainer().getTemperature() - 42.0) < 1.0e-9);

        CompoundTag persisted = source.saveWithoutMetadata();
        check("transient panel is not persisted to disk",
                !persisted.contains("metrics") && !persisted.contains("diagnostics"));
        check("settings and holdup are still persisted", persisted.contains("settings")
                && persisted.contains("container"));

        ContinuousProcessBlockEntity live = processAt(cstrPos(cstrLineBase()));
        check("live CSTR update tag carries a non-empty metrics panel",
                live != null && live.getUpdateTag().getCompound("metrics").size() > 0);

        ContinuousProcessBlockEntity flash = new ContinuousProcessBlockEntity(pos.south(),
                processBlock("flash_drum").defaultBlockState());
        flash.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 45_000.0);
        ContinuousProcessBlockEntity heater = new ContinuousProcessBlockEntity(pos.south().east(),
                processBlock("process_heater").defaultBlockState());
        heater.setSetting(ContinuousProcessBlockEntity.HEAT_DUTY_W, 5_000.0);
        ContinuousProcessBlockEntity exchanger = new ContinuousProcessBlockEntity(pos.south().east(2),
                processBlock("heat_exchanger").defaultBlockState());
        exchanger.setSetting(ContinuousProcessBlockEntity.COOLANT_C, 20.0);
        exchanger.setSetting(ContinuousProcessBlockEntity.COOLANT_FLOW_LPS, 0.5);
        exchanger.setSetting(ContinuousProcessBlockEntity.UA_W_PER_K, 200.0);

        String temperatureLabel = label(source, ProcessMenu.PARAMETER_TEMPERATURE,
                "chemical.process.temperature");
        String pressureLabel = label(flash, ProcessMenu.PARAMETER_PRESSURE,
                "chemical.process.pressure");
        String dutyLabel = label(heater, ProcessMenu.PARAMETER_DUTY, "chemical.process.duty");
        String coolantLabel = label(exchanger, ProcessMenu.PARAMETER_COOLANT,
                "chemical.process.coolant");
        String flowLabel = label(exchanger, ProcessMenu.PARAMETER_COOLANT_FLOW,
                "chemical.process.coolant_flow");
        String uaLabel = label(exchanger, ProcessMenu.PARAMETER_UA, "chemical.process.ua");
        check("temperature button label contains the current value (" + temperatureLabel + ")",
                temperatureLabel.contains("80 C"));
        check("pressure button label contains the current value (" + pressureLabel + ")",
                pressureLabel.contains("45.0 kPa"));
        check("duty button label contains the current value (" + dutyLabel + ")",
                dutyLabel.contains("5000 W"));
        check("coolant/flow/UA button labels contain the current values ("
                        + coolantLabel + " / " + flowLabel + " / " + uaLabel + ")",
                coolantLabel.contains("20.0 C") && flowLabel.contains("0.50 L/s")
                        && uaLabel.contains("200 W/K"));
    }

    private static String label(ContinuousProcessBlockEntity be, int parameter, String labelKey)
    {
        return ProcessMenu.parameterLabel(parameter, labelKey,
                ProcessMenu.parameterValue(be, parameter)).getString();
    }
}
