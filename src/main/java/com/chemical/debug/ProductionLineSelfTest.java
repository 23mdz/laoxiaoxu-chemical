package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.flowsheet.FlowsheetRun;
import com.chemical.apparatus.flowsheet.MetricSpec;
import com.chemical.apparatus.flowsheet.PlantIndicators;
import com.chemical.apparatus.flowsheet.FlowsheetScheduler;
import com.chemical.apparatus.flowsheet.ThermoAdapters;
import com.chemical.apparatus.flowsheet.WorldFlowDevice;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.block.PumpBlock;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.chemistry.FormulaParser;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.impl.SimpleStreamTable;
import com.chemical.core.thermo.impl.AntoineVaporPressureModel;
import com.chemical.core.thermo.impl.ThermoProperties;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * P3.4-C end-to-end acceptance test of the first complete production line:
 * <b>ethanol + acetic acid &rarr; ethyl acetate</b>.
 *
 * <p>The line is built from the P3.4 continuous blocks and driven by the real
 * {@link FlowsheetScheduler} on a {@link ServerLevel}:</p>
 *
 * <pre>
 *  feed tank --pump--&gt; heater --&gt; CSTR (80 C) --&gt; flash 1 --&gt; flash 2 --&gt; condenser --&gt; product tank
 *                                            |     |          |           (HX)
 *                                            |     |          +-- liquid --&gt; reflux pump --&gt; CSTR
 *                                            |     +-- liquid --&gt; recycle pump --&gt; feed tank
 *                                            |                    (or waste tank in the recycle-off control)
 *                                            +-- CSTR feed/outlet
 * </pre>
 *
 * <p>The separation section has <b>two equilibrium stages</b>. Flash 1 is the
 * original 20 C vacuum flash of the reactor liquid; its vapour is fed to a
 * second flash drum which runs at the same 20 C with its own vacuum controller
 * (90 % of the bubble pressure of the stage-1 vapour, computed from the solved
 * stage-1 vapour stream - never a hard-coded product composition). The stage-2
 * vapour is the product (the HX only cools it); the stage-2 liquid is the
 * reflux and is pumped back into the CSTR. The second stage is an equilibrium
 * stage of the same tier-1 Raoult/Antoine VLE model, so the purity gain follows
 * from the relative volatilities and is not imposed.</p>
 *
 * <p>Reaction parameters are never invented here: the CSTR runs the shipped
 * {@code esterification} reaction through the real ODE kernel (k0, Ea, K,
 * &Delta;H and the acid-catalysed rate law all come from the data file). The
 * four plant indicators are <b>not hard-coded to ethyl acetate</b>: a
 * {@link MetricSpec} derived from the loaded reaction (target product = first
 * declared output, candidate limiting reactants = the inputs, coefficients from
 * the data amounts) drives {@link PlantIndicators}, and the same plant state is
 * additionally scored against {@code water} as a second target in
 * {@code checkGenericTarget()}. Bases:</p>
 *
 * <ol>
 *   <li><b>single-pass conversion</b> X<sub>sp</sub> (molar): limiting reactant
 *       in the CSTR outlet vs its flow in every solved feed edge;</li>
 *   <li><b>overall conversion</b> X<sub>ov</sub> (molar): limiting reactant
 *       consumed by the reaction over the whole line / charged (target
 *       independent);</li>
 *   <li><b>yield</b> Y (molar and mass): target product in the product tank
 *       (stoichiometrically normalized) / charged limiting reactant;</li>
 *   <li><b>selectivity</b> S (stoichiometric): target formed / target
 *       coefficient divided by limiting consumed / its coefficient;</li>
 *   <li><b>purity</b> (mass): target product / total product-tank mass.</li>
 * </ol>
 *
 * <p>The recycle on/off pair runs the identical line and charge; the control
 * routes the flash liquid to a waste tank instead of returning it. Element
 * conservation is checked for C/H/O/S over every container.</p>
 *
 * <p>The vacuum flash is operated by a bubble-point tracking controller: every
 * fixed step the flash pressure is set to 95 % of the bubble pressure of the
 * current reactor liquid (computed with the same tier-1 Antoine data the flash
 * uses). That keeps the drum in the two-phase window while the recycled water
 * and acid shift the bubble point - a real vacuum controller does the same.
 * The fixed step is deterministic, so two identical lines agree tick for
 * tick.</p>
 */
public final class ProductionLineSelfTest
{
    private static final int TICKS_PER_STEP = FlowsheetScheduler.STEP_TICKS;
    /** Fixed steps each line runs before the indicators are read (100 s). */
    private static final int STEPS = 200;

    /** H2SO4 charge of the data reaction: 5 g per 46 g ethanol. */
    private static final double CATALYST_PER_ETHANOL = 5.0 / 46.0;
    /**
     * The esterification catalyst deactivates (the ODE kernel removes it at the
     * data's deactivation rate); that sink is intentional, so the element/mass
     * conservation checks are made on the non-catalyst inventory.
     */
    private static final String CATALYST_SINK = "sulfuric_acid";
    /** Flash pressure as a fraction of the bubble pressure (two-phase safety). */
    private static final double FLASH_PRESSURE_FRACTION = 0.95;
    /**
     * Stage-2 vacuum controller: 90 % of the bubble pressure of the stage-1
     * vapour. A lower fraction leaves more vapour (a larger product stream but a
     * weaker enrichment); 0.90 is the trade-off that keeps the second-stage
     * vapour fraction two-phase and the product above the 90 wt% target.
     */
    private static final double SECOND_STAGE_PRESSURE_FRACTION = 0.90;
    /** Stage-2 pressure before the first solved vapour stream is available, Pa. */
    private static final double SECOND_STAGE_INITIAL_PRESSURE_PA = 7_000.0;
    private static final double FLASH_TEMPERATURE_C = 20.0;
    /**
     * Documented 1.35.0 automation baseline of the main line (docs/11 §11.7).
     * The generic MetricSpec/PlantIndicators refactor must not move these
     * indicators; the tolerances cover log rounding only.
     */
    private static final double BASELINE_XSP = 0.7069;
    private static final double BASELINE_XOV = 0.4076;
    private static final double BASELINE_YIELD_MOL = 0.0803;
    private static final double BASELINE_SELECTIVITY = 1.0003;
    private static final double BASELINE_PURITY = 0.9276;

    private static int FAILURES;
    private static ServerLevel level;
    private static int chunkX;
    private static int chunkZ;
    /** The 6-line plant spans into the next chunk along +X. */
    private static int chunkX2;
    private static BlockPos base;

    private static final List<Line> LINES = new ArrayList<>();
    private static Line mainLine;
    private static Line controlLine;
    private static Line duplicateLine;
    private static Line equimolarLine;
    private static Line coldLine;
    private static Line shortTauLine;

    /**
     * The plant target/normalization derived from the loaded reaction. The whole
     * four-indicator computation is driven by this spec: no substance id is
     * hard-coded below (only the water-target generality check names one, and it
     * asks the reaction for that output).
     */
    private static MetricSpec lineSpec;

    private static final AntoineVaporPressureModel ANTOINE =
            new AntoineVaporPressureModel(ThermoProperties.loadBundled());

    private ProductionLineSelfTest()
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

    private static String f(double value, int decimals)
    {
        return String.format(Locale.ROOT, "%." + decimals + "f", value);
    }

    // --------------------------------------------------------------- setup ----

    /** One line configuration; only the listed parameter differs from the main line. */
    private record Config(String label, double acidPerEthanol, int feedTankMl, int cstrMl,
                          double cstrC, int feedRpm, boolean recycle, boolean duplicate)
    {
    }

    private static final class Line
    {
        final Config config;
        final BlockPos origin;
        ContinuousProcessBlockEntity feedTank;
        ContinuousProcessBlockEntity cstr;
        ContinuousProcessBlockEntity flash;
        ContinuousProcessBlockEntity flash2;
        ContinuousProcessBlockEntity condenser;
        ContinuousProcessBlockEntity productTank;
        ContinuousProcessBlockEntity wasteTank;
        PumpBlockEntity feedPump;
        PumpBlockEntity recyclePump;
        PumpBlockEntity refluxPump;

        final Map<String, Double> initialAtoms = new LinkedHashMap<>();
        final Map<String, Double> initialSpeciesMol = new LinkedHashMap<>();
        double initialMass;
        double initialCatalystMass;

        // generic four-indicator result (MetricSpec + PlantIndicators)
        PlantIndicators indicators;
        final Map<String, Double> currentMoles = new LinkedHashMap<>();
        final Map<String, Double> productMoles = new LinkedHashMap<>();
        final Map<String, Double> cstrFeedMol = new LinkedHashMap<>();
        final Map<String, Double> cstrOutletMol = new LinkedHashMap<>();

        // measured indicators (copied from the generic PlantIndicators)
        double xPass;
        double xOverall;
        double yieldMol;
        double yieldMass;
        double selectivity;
        double purityWt;
        double productTargetG;
        double productMassG;
        double wasteLimitingMol;
        double wasteTargetG;
        double wasteMassG;
        double targetFormedMol;
        double recoverableTargetG;
        double catalystLostG;
        double cstrTemperatureC;
        double flashPressurePa;
        double flash2PressurePa;
        double vaporFraction;
        double secondStageVaporFraction;
        double stage1VaporPurityWt;
        double stage2VaporPurityWt;
        double stage1LiquidPurityWt;
        double stage2LiquidPurityWt;
        final Map<String, Double> stage1FeedMol = new LinkedHashMap<>();
        final Map<String, Double> stage1VapourMol = new LinkedHashMap<>();
        final Map<String, Double> stage1LiquidMol = new LinkedHashMap<>();
        final Map<String, Double> stage2FeedMol = new LinkedHashMap<>();
        final Map<String, Double> stage2VapourMol = new LinkedHashMap<>();
        final Map<String, Double> stage2LiquidMol = new LinkedHashMap<>();
        double productEthanolMol;
        double productWaterG;
        double productAcidG;

        Line(Config config, BlockPos origin)
        {
            this.config = config;
            this.origin = origin;
        }

        BlockPos feedPos() { return origin; }
        BlockPos feedPumpPos() { return origin.north(); }
        BlockPos heaterPos() { return origin.north().east(); }
        BlockPos cstrPos() { return origin.north().east().above(); }
        BlockPos flashPos() { return origin.east().above(); }
        BlockPos flash2Pos() { return origin.east().above(2); }
        BlockPos refluxPumpPos() { return origin.east().above(2).north(); }
        BlockPos recyclePumpPos() { return origin.above(); }
        BlockPos condenserPos() { return origin.east().above(3); }
        BlockPos productPos() { return origin.east(2).above(3); }
        BlockPos wastePos() { return origin.east(2).above(); }

        List<IChemicalContainer> containers()
        {
            List<IChemicalContainer> all = new ArrayList<>();
            if (feedTank != null) all.add(feedTank.getContainer());
            if (cstr != null) all.add(cstr.getContainer());
            if (flash != null) all.add(flash.getContainer());
            if (flash2 != null) all.add(flash2.getContainer());
            if (condenser != null) all.add(condenser.getContainer());
            if (productTank != null) all.add(productTank.getContainer());
            if (wasteTank != null) all.add(wasteTank.getContainer());
            if (feedPump != null) all.add(feedPump.getTank());
            if (recyclePump != null) all.add(recyclePump.getTank());
            if (refluxPump != null) all.add(refluxPump.getTank());
            return all;
        }
    }

    public static int run(ServerLevel serverLevel)
    {
        ChemicalMod.LOGGER.info("=== Chemical ethyl-acetate production line (P3.4-C) tests ===");
        level = serverLevel;
        LINES.clear();
        try
        {
            BlockPos spawn = level.getSharedSpawnPos();
            chunkX = (spawn.getX() >> 4) + 40;
            chunkZ = (spawn.getZ() >> 4) + 40;
            chunkX2 = chunkX + 1;
            base = new BlockPos(chunkX * 16 + 4, 110, chunkZ * 16 + 4);
            level.setChunkForced(chunkX, chunkZ, true);
            level.setChunkForced(chunkX2, chunkZ, true);
            level.getChunk(chunkX, chunkZ);
            level.getChunk(chunkX2, chunkZ);
            clearArea();
            NetworkScheduler.resetForTests(level);

            if (!configureMetricSpec()) return FAILURES;
            survivalItem();
            buildLines();
            captureInitialState();
            compileLines();
            tickSteps(true);

            measureLines();
            determinism();
            saveReload();
            diagnosticsAreVisible();
        }
        catch (RuntimeException exception)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] production line test threw", exception);
        }
        finally
        {
            try
            {
                level.setChunkForced(chunkX, chunkZ, false);
                level.setChunkForced(chunkX2, chunkZ, false);
            }
            catch (RuntimeException ignored)
            {
                // hygiene only
            }
            ChemicalMod.LOGGER.info("=== production line tests done, {} failure(s) ===", FAILURES);
        }
        return FAILURES;
    }

    /**
     * Derives the plant target from the shipped reaction: target product = the
     * first declared output, candidate limiting reactants = the inputs, all
     * coefficients from the data amounts. Nothing below names a substance.
     */
    private static boolean configureMetricSpec()
    {
        Reaction reaction = ReactionRegistry.get("esterification").orElse(null);
        if (reaction == null)
        {
            ChemicalMod.LOGGER.error("the shipped esterification reaction is not loaded");
            return false;
        }
        lineSpec = MetricSpec.fromReaction(reaction);
        ChemicalMod.LOGGER.info("[LINE] metric spec derived from the reaction: {}",
                lineSpec.describe());
        check("plant metric spec is derived from the loaded reaction ("
                        + lineSpec.targetProduct() + " from " + lineSpec.sourceReactionId() + ")",
                lineSpec.targetCoefficient() == 1.0
                        && lineSpec.sourceReactionId() != null
                        && lineSpec.limitingReactants().size() >= 2);
        return true;
    }

    private static double molarMass(String substance)
    {
        return SubstanceManager.getOrFallback(substance).molarMass();
    }

    /** Moles of every component of one container. */
    private static Map<String, Double> containerMoles(IChemicalContainer container)
    {
        Map<String, Double> moles = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
        {
            double mol = entry.getValue() / molarMass(entry.getKey());
            if (mol > 0.0) moles.put(entry.getKey(), mol);
        }
        return moles;
    }

    /** Accumulates the molar flows of every named edge into {@code target}. */
    private static void addEdgeFlows(Map<String, Double> target, SimpleStreamTable table,
                                     Iterable<PortEdge> edges)
    {
        for (PortEdge edge : edges)
        {
            MaterialStream stream = edge == null ? null : table.stream(edge.edgeId()).orElse(null);
            if (stream == null) continue;
            for (SpeciesId species : stream.components())
            {
                double flow = stream.molarFlow(species);
                if (flow > 0.0 && Double.isFinite(flow))
                    target.merge(species.value(), flow, Double::sum);
            }
        }
    }

    private static void clearArea()
    {
        for (int x = -3; x <= 30; x++)
            for (int y = -2; y <= 6; y++)
                for (int z = -4; z <= 4; z++)
                    level.setBlockAndUpdate(base.offset(x, y, z), Blocks.AIR.defaultBlockState());
    }

    // --------------------------------------------------------------- build ----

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

    private static void placePump(BlockPos pos, Direction facing)
    {
        BlockState state = pumpBlock().defaultBlockState()
                .setValue(PumpBlock.FACING, facing)
                .setValue(PumpBlock.EXTRACT, true);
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

    private static void buildLines()
    {
        // 6 independent plants, laid out along +X with a 4 block pitch
        mainLine = buildLine(new Config("main-recycle-on", 3.0, 8_000, 3_000,
                80.0, 20, true, false), base);
        controlLine = buildLine(new Config("control-recycle-off", 3.0, 8_000, 3_000,
                80.0, 20, false, false), base.offset(5, 0, 0));
        duplicateLine = buildLine(new Config("duplicate-recycle-on", 3.0, 8_000, 3_000,
                80.0, 20, true, true), base.offset(10, 0, 0));
        equimolarLine = buildLine(new Config("equimolar-feed", 1.0, 8_000, 3_000,
                80.0, 20, false, false), base.offset(15, 0, 0));
        coldLine = buildLine(new Config("colder-cstr", 3.0, 8_000, 1_000,
                72.0, 20, false, false), base.offset(20, 0, 0));
        shortTauLine = buildLine(new Config("short-residence", 3.0, 8_000, 1_000,
                80.0, 20, false, false), base.offset(25, 0, 0));
    }

    private static Line buildLine(Config config, BlockPos origin)
    {
        Line line = new Line(config, origin);
        LINES.add(line);
        place(processBlock("process_tank"), line.feedPos());
        placePump(line.feedPumpPos(), Direction.SOUTH);
        place(processBlock("process_heater"), line.heaterPos());
        place(processBlock("cstr_reactor"), line.cstrPos());
        place(processBlock("flash_drum"), line.flashPos());
        place(processBlock("flash_drum"), line.flash2Pos());
        placePump(line.refluxPumpPos(), Direction.SOUTH);
        place(processBlock("heat_exchanger"), line.condenserPos());
        place(processBlock("process_tank"), line.productPos());
        if (config.recycle())
        {
            placePump(line.recyclePumpPos(), Direction.EAST);
        }
        else
        {
            place(processBlock("process_tank"), line.wastePos());
        }

        line.feedTank = processAt(line.feedPos());
        line.cstr = processAt(line.cstrPos());
        line.flash = processAt(line.flashPos());
        line.flash2 = processAt(line.flash2Pos());
        line.condenser = processAt(line.condenserPos());
        line.productTank = processAt(line.productPos());
        line.wasteTank = processAt(line.wastePos());
        line.feedPump = pumpAt(line.feedPumpPos());
        line.recyclePump = pumpAt(line.recyclePumpPos());
        line.refluxPump = pumpAt(line.refluxPumpPos());
        if (line.feedTank == null || line.cstr == null || line.flash == null
                || line.flash2 == null || line.condenser == null || line.productTank == null
                || line.feedPump == null || line.refluxPump == null
                || (config.recycle() && line.recyclePump == null))
            throw new IllegalStateException("line " + config.label() + " was not built completely");

        // process feed: fresh ethanol/acetic acid mixture in the storage tank
        chargeFreshMixture(line.feedTank, config.feedTankMl(), config.acidPerEthanol(), 20.0);
        // the reactor starts at its equilibrium composition (the same state a
        // running plant is in): a flash of the unreacted fresh mixture would be
        // single phase and the line would never start
        chargeEquilibriumMixture(line.cstr, config.cstrMl(), config.acidPerEthanol(),
                config.cstrC());
        line.cstr.setSetting(ContinuousProcessBlockEntity.CONTROLLER_MAX_W, 50_000.0);
        line.cstr.setTargetTemperatureC(config.cstrC());
        line.flash.setTargetTemperatureC(FLASH_TEMPERATURE_C);
        line.flash2.setTargetTemperatureC(FLASH_TEMPERATURE_C);
        line.flash2.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA,
                SECOND_STAGE_INITIAL_PRESSURE_PA);
        line.condenser.setSetting(ContinuousProcessBlockEntity.UA_W_PER_K, 150.0);
        line.condenser.setSetting(ContinuousProcessBlockEntity.COOLANT_C, 5.0);
        line.condenser.setSetting(ContinuousProcessBlockEntity.COOLANT_FLOW_LPS, 1.0);
        line.feedPump.setSpeedRpm(config.feedRpm());
        if (line.recyclePump != null) line.recyclePump.setSpeedRpm(60);
        line.refluxPump.setSpeedRpm(60);
        updateFlashPressure(line);
        return line;
    }

    private static double volumeMl(String substance, double mol)
    {
        var data = SubstanceManager.getOrFallback(substance);
        return data.volumeOf(mol * data.molarMass());
    }

    private static double freshVolumePerEthanolMol(double acidPerEthanol)
    {
        return volumeMl("ethanol", 1.0) + volumeMl("acetic_acid", acidPerEthanol)
                + volumeMl("sulfuric_acid", CATALYST_PER_ETHANOL);
    }

    private static void insert(IChemicalContainer container, String substance, double mol)
    {
        double leftover = container.insert(substance,
                mol * SubstanceManager.getOrFallback(substance).molarMass());
        if (leftover > 1.0e-6)
            throw new IllegalStateException("container overflow while charging " + substance
                    + " (" + f(leftover, 3) + " g rejected)");
    }

    private static void chargeFreshMixture(ContinuousProcessBlockEntity tank, double volumeMl,
                                           double acidPerEthanol, double celsius)
    {
        double perMol = freshVolumePerEthanolMol(acidPerEthanol);
        double ethanolMol = volumeMl / perMol;
        insert(tank.getContainer(), "ethanol", ethanolMol);
        insert(tank.getContainer(), "acetic_acid", ethanolMol * acidPerEthanol);
        insert(tank.getContainer(), "sulfuric_acid", ethanolMol * CATALYST_PER_ETHANOL);
        tank.getContainer().setTemperature(celsius);
    }

    /** Equilibrium constant of the data reaction at T (Van't Hoff from the shipped keq/dH). */
    private static double equilibriumConstant(double temperatureK)
    {
        // K(T) = keq * exp[(dH/R)(1/T - 1/Tref)] with dH = -5 kJ/mol, keq = 4
        return 4.0 * Math.exp((-5_000.0 / 8.314462618)
                * (1.0 / temperatureK - 1.0 / 298.15));
    }

    /** Extent of ethanol (mol per mol ethanol) at equilibrium for A + rB <=> C + D. */
    private static double equilibriumExtent(double acidPerEthanol, double temperatureK)
    {
        double k = equilibriumConstant(temperatureK);
        // x^2 / ((1-x)(r-x)) = k  ->  (k-1)x^2 - k(1+r)x + kr = 0
        double a = k - 1.0;
        double b = -k * (1.0 + acidPerEthanol);
        double c = k * acidPerEthanol;
        double discriminant = b * b - 4.0 * a * c;
        if (a == 0.0 || discriminant < 0.0) return 0.0;
        double x = (-b - Math.sqrt(discriminant)) / (2.0 * a);
        return Math.max(0.0, Math.min(1.0, x));
    }

    private static void chargeEquilibriumMixture(ContinuousProcessBlockEntity reactor,
                                                 double volumeMl, double acidPerEthanol,
                                                 double celsius)
    {
        double temperatureK = celsius + 273.15;
        double x = equilibriumExtent(acidPerEthanol, temperatureK);
        // moles per 1 mol ethanol fed at start
        double ethanol = 1.0 - x;
        double acid = Math.max(0.0, acidPerEthanol - x);
        double volumePerEthanol = volumeMl("ethanol", ethanol) + volumeMl("acetic_acid", acid)
                + volumeMl("ethyl_acetate", x) + volumeMl("water", x)
                + volumeMl("sulfuric_acid", CATALYST_PER_ETHANOL);
        double scale = volumeMl / Math.max(1.0e-9, volumePerEthanol);
        insert(reactor.getContainer(), "ethanol", ethanol * scale);
        insert(reactor.getContainer(), "acetic_acid", acid * scale);
        insert(reactor.getContainer(), "ethyl_acetate", x * scale);
        insert(reactor.getContainer(), "water", x * scale);
        insert(reactor.getContainer(), "sulfuric_acid", CATALYST_PER_ETHANOL * scale);
        reactor.getContainer().setTemperature(celsius);
    }

    // ------------------------------------------------------------ control ----

    private static double flashTemperatureK()
    {
        return FLASH_TEMPERATURE_C + 273.15;
    }

    /**
     * Bubble pressure of the reactor liquid's VLE-capable fraction. Species
     * without tier-1 Antoine data are non-volatile and do not enter it.
     */
    private static double bubblePressurePa(ContinuousProcessBlockEntity reactor)
    {
        Map<String, Double> vleSpecies = new LinkedHashMap<>();
        double total = 0.0;
        for (Map.Entry<String, Double> entry : reactor.getContainer().getContents().entrySet())
        {
            if (!ThermoAdapters.hasVleData(entry.getKey())) continue;
            double mol = entry.getValue() / SubstanceManager.getOrFallback(entry.getKey()).molarMass();
            if (mol <= 0.0) continue;
            vleSpecies.merge(entry.getKey(), mol, Double::sum);
            total += mol;
        }
        if (!(total > 0.0)) return 0.0;
        double pressure = 0.0;
        for (Map.Entry<String, Double> entry : vleSpecies.entrySet())
        {
            pressure += entry.getValue() / total
                    * ANTOINE.requireSaturationPressurePa(new SpeciesId(entry.getKey()),
                    flashTemperatureK());
        }
        return pressure;
    }

    /** Runs both vacuum controllers (one per equilibrium stage). */
    private static void updateFlashPressure(Line line)
    {
        updateFirstStagePressure(line);
        updateSecondStagePressure(line);
    }

    /** Vacuum controller: keep stage 1 just below the current bubble point. */
    private static void updateFirstStagePressure(Line line)
    {
        if (line.flash == null || line.cstr == null) return;
        double bubble;
        try
        {
            bubble = bubblePressurePa(line.cstr);
        }
        catch (RuntimeException exception)
        {
            // out of the Antoine validity window: keep the previous setting
            return;
        }
        if (!(bubble > 0.0)) return;
        double target = Math.max(1_000.0, Math.min(101_325.0, FLASH_PRESSURE_FRACTION * bubble));
        if (Math.abs(target - line.flash.setting(ContinuousProcessBlockEntity.PRESSURE_PA)) > 20.0)
            line.flash.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, target);
        line.flashPressurePa = line.flash.setting(ContinuousProcessBlockEntity.PRESSURE_PA);
    }

    /**
     * Stage-2 vacuum controller. The stage-2 feed is the stage-1 vapour, whose
     * composition is read from the last solved flowsheet edge (never a
     * hard-coded composition). The drum is set to 90 % of that vapour's bubble
     * pressure, which guarantees a two-phase split and the highest ester
     * enrichment for that stage.
     */
    private static void updateSecondStagePressure(Line line)
    {
        if (line.flash2 == null) return;
        FlowsheetRun run = runAt(line);
        if (run == null) return;
        WorldFlowDevice stage1 = deviceAt(run, line.flashPos());
        if (stage1 == null) return;
        PortEdge vapourEdge = stage1.outputEdges().get("up");
        if (vapourEdge == null) return;
        MaterialStream vapour = FlowsheetScheduler.streamTable(level, run)
                .stream(vapourEdge.edgeId()).orElse(null);
        if (vapour == null) return;
        double total = vapour.totalMolarFlow();
        if (!(total > 0.0)) return;
        double bubble = 0.0;
        for (SpeciesId species : vapour.components())
        {
            double flow = vapour.molarFlow(species);
            if (!(flow > 0.0) || !ThermoAdapters.hasVleData(species.value())) continue;
            try
            {
                bubble += flow / total
                        * ANTOINE.requireSaturationPressurePa(species, flashTemperatureK());
            }
            catch (RuntimeException exception)
            {
                // out of the Antoine validity window: keep the previous setting
                return;
            }
        }
        if (!(bubble > 0.0)) return;
        double target = Math.max(1_000.0, Math.min(101_325.0,
                SECOND_STAGE_PRESSURE_FRACTION * bubble));
        if (Math.abs(target - line.flash2.setting(ContinuousProcessBlockEntity.PRESSURE_PA)) > 20.0)
            line.flash2.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, target);
        line.flash2PressurePa = line.flash2.setting(ContinuousProcessBlockEntity.PRESSURE_PA);
    }

    private static WorldFlowDevice deviceAt(FlowsheetRun run, BlockPos pos)
    {
        for (WorldFlowDevice device : run.devices())
        {
            if (device.pos().equals(pos)) return device;
        }
        return null;
    }

    // -------------------------------------------------------- survival ----

    /** The protective-coating item, its ethyl-acetate recipe and the advanced apparatus recipes. */
    private static void survivalItem()
    {
        Item coating = ChemicalRegistries.PROTECTIVE_COATING_ITEM.get();
        check("protective coating item is registered (chemical:protective_coating)", coating != null);
        if (coating == null) return;

        Recipe<?> recipe = level.getRecipeManager()
                .byKey(new ResourceLocation("chemical", "protective_coating")).orElse(null);
        check("protective coating recipe is loaded from the data pack", recipe != null);
        if (recipe != null)
        {
            ItemStack filled = filledBottle("ethyl_acetate", 12.0);
            ItemStack empty = ContainerItemBehavior.makeStack("reagent_bottle", 1000);
            boolean needsEster = recipe.getIngredients().stream().anyMatch(i -> i.test(filled));
            boolean rejectsEmpty = recipe.getIngredients().stream().noneMatch(i -> i.test(empty));
            boolean needsIron = recipe.getIngredients().stream()
                    .anyMatch(i -> i.test(new ItemStack(Items.IRON_INGOT)));
            check("coating recipe consumes ethyl acetate held in a chemical container", needsEster);
            check("coating recipe rejects the same empty container", rejectsEmpty);
            check("coating recipe consumes an iron ingot", needsIron);
            ItemStack result = recipe.getResultItem(level.registryAccess());
            check("coating recipe yields 2 protective coatings (got "
                            + result.getCount() + " x " + result.getItem(),
                    result.is(coating) && result.getCount() == 2);
        }
        for (String id : List.of("heat_exchanger", "flash_drum"))
        {
            Recipe<?> advanced = level.getRecipeManager()
                    .byKey(new ResourceLocation("chemical", id)).orElse(null);
            boolean requiresCoating = advanced != null && advanced.getIngredients().stream()
                    .anyMatch(ingredient -> ingredient.test(new ItemStack(coating)));
            check(id + " recipe requires the protective coating", requiresCoating);
        }
    }

    private static ItemStack filledBottle(String substance, double grams)
    {
        ItemStack stack = ContainerItemBehavior.makeStack("reagent_bottle", 1000);
        stack.getCapability(ChemicalContainerCapability.CAPABILITY).ifPresent(container ->
                container.insert(substance, grams));
        return stack;
    }

    private static void compileLines()
    {
        for (Line line : LINES)
        {
            NetworkScheduler.invalidate(level, line.origin);
            runAt(line);
            enableCommit(line);
        }
        // The first tick after commit can race a topology rebuild: the forced
        // warm-up step (commit-mode signature change) is lost when a run is
        // recompiled in that tick, and a recompile resets the run's fixed-step
        // accumulator. Which line wins that race depends on block-position hash
        // order, so two identical lines could enter the measured window one
        // fixed step apart (this made the determinism check fail by 5 g while
        // the lines themselves were identical). Drain the placement dirty set
        // while repeatedly recompiling: a recompile clears the accumulator, so
        // no line can take a step during this warm-up, and the measured window
        // starts from a uniform zero accumulator.
        for (int round = 0; round < 4; round++)
        {
            FlowsheetScheduler.recompileAll(level);
            tickNetwork(TICKS_PER_STEP / 2);
        }
        FlowsheetScheduler.recompileAll(level);
    }

    private static FlowsheetRun runAt(Line line)
    {
        return FlowsheetScheduler.runAt(level, line.origin).orElse(null);
    }

    private static void enableCommit(Line line)
    {
        FlowsheetScheduler.setCommitMode(level, line.origin, true);
    }

    private static void tickNetwork(int ticks)
    {
        for (int i = 0; i < ticks; i++) NetworkScheduler.tick(level);
    }

    /** Runs {@link #STEPS} fixed steps; the vacuum controller runs between steps. */
    private static void tickSteps(boolean trackFlashPressure)
    {
        for (int step = 0; step < STEPS; step++)
        {
            for (int tick = 0; tick < TICKS_PER_STEP; tick++) NetworkScheduler.tick(level);
            if (trackFlashPressure)
                for (Line line : LINES) updateFlashPressure(line);
        }
    }

    // ------------------------------------------------------- initial state ----

    private static void captureInitialState()
    {
        for (Line line : LINES)
        {
            line.initialAtoms.putAll(atoms(line.containers()));
            line.initialSpeciesMol.putAll(speciesMoles(line.containers()));
            line.initialMass = totalMass(line.containers());
            line.initialCatalystMass = gramsOf(line.containers(), CATALYST_SINK);
            String limiting = lineSpec.limitingReactant(line.initialSpeciesMol);
            String target = lineSpec.targetProduct();
            ChemicalMod.LOGGER.info("[LINE] {} charged: {} g, limiting {} {} mol, target {} {} mol, "
                            + "volume {} mL",
                    line.config.label(), f(line.initialMass, 1),
                    limiting, f(line.initialSpeciesMol.getOrDefault(limiting, 0.0), 3),
                    target, f(line.initialSpeciesMol.getOrDefault(target, 0.0), 3),
                    f(totalVolume(line.containers()), 0));
        }
    }

    private static double totalMass(List<IChemicalContainer> containers)
    {
        double total = 0.0;
        for (IChemicalContainer container : containers)
        {
            total += container.getTotalMass() - container.getMass(CATALYST_SINK);
        }
        return total;
    }

    private static double totalVolume(List<IChemicalContainer> containers)
    {
        double total = 0.0;
        for (IChemicalContainer container : containers) total += container.getTotalVolume();
        return total;
    }

    private static double gramsOf(List<IChemicalContainer> containers, String substance)
    {
        double grams = 0.0;
        for (IChemicalContainer container : containers) grams += container.getMass(substance);
        return grams;
    }

    private static Map<String, Double> speciesMoles(List<IChemicalContainer> containers)
    {
        Map<String, Double> moles = new TreeMap<>();
        for (IChemicalContainer container : containers)
        {
            for (Map.Entry<String, Double> entry : container.getContents().entrySet())
            {
                double mol = entry.getValue()
                        / SubstanceManager.getOrFallback(entry.getKey()).molarMass();
                if (mol > 0.0) moles.merge(entry.getKey(), mol, Double::sum);
            }
        }
        return moles;
    }

    /** Element moles (C, H, O, S, ...) over every container; unknown formulas are skipped. */
    private static Map<String, Double> atoms(List<IChemicalContainer> containers)
    {
        Map<String, Double> atoms = new TreeMap<>();
        for (IChemicalContainer container : containers)
        {
            for (Map.Entry<String, Double> entry : container.getContents().entrySet())
            {
                double grams = entry.getValue();
                if (!(grams > 0.0)) continue;
                if (CATALYST_SINK.equals(entry.getKey())) continue;
                var substance = SubstanceManager.getOrFallback(entry.getKey());
                double mol = grams / substance.molarMass();
                FormulaParser.Composition composition;
                try
                {
                    composition = FormulaParser.parse(substance.formula());
                }
                catch (RuntimeException exception)
                {
                    continue;
                }
                for (Map.Entry<String, Integer> element : composition.elements().entrySet())
                    atoms.merge(element.getKey(), mol * element.getValue(), Double::sum);
            }
        }
        return atoms;
    }

    // ----------------------------------------------------------- measuring ----

    private static void measureLines()
    {
        for (Line line : LINES)
        {
            FlowsheetRun run = runAt(line);
            if (run == null)
            {
                check(line.config.label() + " line compiled", false);
                continue;
            }
            SolveStatus status = run.status();
            check(line.config.label() + " line solved CONVERGED (got " + status + ")"
                            + diagnosticSuffix(run),
                    status == SolveStatus.CONVERGED);
            measure(line, run);
            logIndicators(line);
            PlantIndicators indicators = line.indicators;
            check(line.config.label() + " produced the target product " + indicators.targetProduct()
                            + " in the product tank (" + f(line.productTargetG, 1) + " g)",
                    line.productTargetG > 5.0);
            check(line.config.label() + " product purity "
                            + f(line.purityWt * 100.0, 2) + " wt% above 50 wt%",
                    line.purityWt > 0.50);
            checkElementConservation(line);
            checkMassBalance(line);
        }

        PlantIndicators main = mainLine.indicators;
        // four indicators of the main line against acceptance bands: the target
        // product and the limiting reactant come from the MetricSpec (derived
        // from the shipped reaction), never from a literal
        check("main line single-pass conversion of " + main.limitingReactant()
                        + " is in (0.30..0.99) (Xsp=" + f(mainLine.xPass, 3) + ")",
                mainLine.xPass > 0.30 && mainLine.xPass < 0.99);
        check("main line overall conversion of " + main.limitingReactant()
                        + " is in (0.20..0.99) (Xov=" + f(mainLine.xOverall, 3) + ")",
                mainLine.xOverall > 0.20 && mainLine.xOverall < 0.99);
        check("main line selectivity is stoichiometric (S="
                + f(mainLine.selectivity, 4) + ")", mainLine.selectivity > 0.99);
        check("main line " + main.targetProduct() + " yield above 5 mol% of the charged "
                        + main.limitingReactant() + " (Y="
                        + f(mainLine.yieldMol * 100.0, 2) + " mol%)", mainLine.yieldMol > 0.05);
        check("main line four indicators match the 1.35.0 automation baseline (Xsp "
                        + f(BASELINE_XSP, 4) + "->" + f(mainLine.xPass, 4) + ", Xov "
                        + f(BASELINE_XOV, 4) + "->" + f(mainLine.xOverall, 4) + ", Y "
                        + f(BASELINE_YIELD_MOL * 100.0, 2) + "->" + f(mainLine.yieldMol * 100.0, 2)
                        + " mol%, S " + f(BASELINE_SELECTIVITY, 4) + "->"
                        + f(mainLine.selectivity, 4) + ", P " + f(BASELINE_PURITY * 100.0, 2) + "->"
                        + f(mainLine.purityWt * 100.0, 2) + " wt%)",
                Math.abs(mainLine.xPass - BASELINE_XSP) < 0.005
                        && Math.abs(mainLine.xOverall - BASELINE_XOV) < 0.005
                        && Math.abs(mainLine.yieldMol - BASELINE_YIELD_MOL) < 0.002
                        && Math.abs(mainLine.selectivity - BASELINE_SELECTIVITY) < 0.005
                        && Math.abs(mainLine.purityWt - BASELINE_PURITY) < 0.002);
        double mainRecovery = mainLine.targetFormedMol > 0.0
                ? (mainLine.productTargetG / molarMass(main.targetProduct()))
                / mainLine.targetFormedMol : 0.0;
        ChemicalMod.LOGGER.info("[LINE] main product recovery: {} of the {} formed in the window "
                        + "reached the product tank (the rest is the circulating inventory)",
                f(mainRecovery * 100.0, 2) + " mol%", main.targetProduct());
        check("main line product recovery above 10 mol% ("
                + f(mainRecovery * 100.0, 2) + " mol%)", mainRecovery > 0.10);
        ChemicalMod.LOGGER.info("[LINE] main product purity {} wt% (90 wt% target, two equilibrium "
                        + "stages); stage-1 vapour {} wt%, stage-2 vapour {} wt%",
                f(mainLine.purityWt * 100.0, 2), f(mainLine.stage1VaporPurityWt * 100.0, 2),
                f(mainLine.stage2VaporPurityWt * 100.0, 2));
        check("main line product purity at or above 90 wt% (P="
                        + f(mainLine.purityWt * 100.0, 2) + " wt%)",
                mainLine.purityWt >= 0.90);
        check("second equilibrium stage enriches the vapour above the first stage ("
                        + f(mainLine.stage1VaporPurityWt * 100.0, 2) + " -> "
                        + f(mainLine.stage2VaporPurityWt * 100.0, 2) + " wt%)",
                mainLine.stage2VaporPurityWt > mainLine.stage1VaporPurityWt + 0.01);
        check("stage-2 flash stays in the two-phase window (beta2="
                        + f(mainLine.secondStageVaporFraction, 3) + ")",
                mainLine.secondStageVaporFraction > 0.0 && mainLine.secondStageVaporFraction < 1.0);

        // recycle on/off comparison at identical conditions (generic target and
        // limiting ids, so the messages follow the spec)
        ChemicalMod.LOGGER.info("[LINE] recycle comparison: on product={} g {}Leave={} g | "
                        + "off product={} g waste={} g waste{}={} g waste{}={} g",
                f(mainLine.productMassG, 1),
                main.limitingReactant(),
                f(gramsOf(mainLine.containers(), main.limitingReactant()), 1),
                f(controlLine.productMassG, 1), f(controlLine.wasteMassG, 1),
                main.limitingReactant(),
                f(controlLine.wasteLimitingMol * molarMass(main.limitingReactant()), 1),
                main.targetProduct(), f(controlLine.wasteTargetG, 1));
        mainLine.recoverableTargetG = gramsOf(mainLine.containers(), main.targetProduct());
        controlLine.recoverableTargetG = gramsOf(controlLine.containers(), main.targetProduct())
                - controlLine.wasteTank.getContainer().getMass(main.targetProduct());
        ChemicalMod.LOGGER.info("[LINE] recycle comparison: recoverable {} on={} g off={} g "
                        + "(off case dumps {} g of it with the flash liquid)",
                main.targetProduct(), f(mainLine.recoverableTargetG, 1),
                f(controlLine.recoverableTargetG, 1),
                f(controlLine.wasteTank.getContainer().getMass(main.targetProduct()), 1));
        check("recycle-on keeps substantially more recoverable " + main.targetProduct()
                        + " inside the plant than the recycle-off control ("
                        + f(mainLine.recoverableTargetG, 1) + " g vs "
                        + f(controlLine.recoverableTargetG, 1) + " g)",
                mainLine.recoverableTargetG > controlLine.recoverableTargetG * 1.10);
        check("recycle-on loses no liquid to waste while the recycled line operates",
                mainLine.wasteMassG < 1.0);
        check("recycle-off dumps a substantial liquid waste stream ("
                        + f(controlLine.wasteMassG, 1) + " g)",
                controlLine.wasteMassG > 100.0);
        check("recycle-off waste contains unreacted " + main.limitingReactant() + " ("
                        + f(controlLine.wasteLimitingMol * molarMass(main.limitingReactant()), 1)
                        + " g) that the recycled line returns",
                controlLine.wasteLimitingMol > 0.0);
        check("recycle-off waste contains " + main.targetProduct()
                        + " that the recycled line recovers ("
                        + f(controlLine.wasteTargetG, 1) + " g)",
                controlLine.wasteTargetG > 0.0);

        // feed ratio: excess acid drives the equilibrium forward (purity + conversion)
        check("excess-acid feed raises the single-pass conversion above the equimolar line ("
                        + f(mainLine.xPass, 3) + " vs " + f(equimolarLine.xPass, 3) + ")",
                mainLine.xPass > equimolarLine.xPass + 0.05);
        check("excess-acid feed raises the product purity above the equimolar line ("
                        + f(mainLine.purityWt * 100.0, 2) + " vs "
                        + f(equimolarLine.purityWt * 100.0, 2) + " wt%)",
                mainLine.purityWt > equimolarLine.purityWt + 0.03);

        // temperature
        check("colder CSTR (72 C) converts less per pass than 80 C at equal residence time ("
                        + f(coldLine.xPass, 3) + " vs " + f(shortTauLine.xPass, 3) + ")",
                coldLine.xPass < shortTauLine.xPass - 0.03);

        // residence time
        check("shorter CSTR residence time lowers the single-pass conversion ("
                        + f(shortTauLine.xPass, 3) + " vs " + f(controlLine.xPass, 3) + ")",
                shortTauLine.xPass < controlLine.xPass - 0.03);
        check("colder CSTR also lowers the product purity ("
                        + f(coldLine.purityWt * 100.0, 2) + " vs "
                        + f(shortTauLine.purityWt * 100.0, 2) + " wt%)",
                coldLine.purityWt < shortTauLine.purityWt - 0.01);
        check("shorter residence time also lowers the product purity ("
                        + f(shortTauLine.purityWt * 100.0, 2) + " vs "
                        + f(controlLine.purityWt * 100.0, 2) + " wt%)",
                shortTauLine.purityWt < controlLine.purityWt - 0.02);

        // generality: score the same live plant against a different product
        checkGenericTarget();
    }

    private static void measure(Line line, FlowsheetRun run)
    {
        SimpleStreamTable table = FlowsheetScheduler.streamTable(level, run);
        // every solved feed (process feed plus the stage-2 reflux) and every
        // outlet edge of the reactor: the generic spec picks the limiting one
        String cstrId = "vessel@" + line.cstrPos().getX() + ","
                + line.cstrPos().getY() + "," + line.cstrPos().getZ();
        WorldFlowDevice cstrDevice = run.device(cstrId).orElse(null);
        line.cstrFeedMol.clear();
        line.cstrOutletMol.clear();
        if (cstrDevice != null)
        {
            addEdgeFlows(line.cstrFeedMol, table, cstrDevice.inputEdges().values());
            addEdgeFlows(line.cstrOutletMol, table, cstrDevice.outputEdges().values());
        }
        line.currentMoles.clear();
        line.currentMoles.putAll(speciesMoles(line.containers()));
        line.productMoles.clear();
        line.productMoles.putAll(containerMoles(line.productTank.getContainer()));

        // the four indicators are computed by PlantIndicators from the spec: the
        // target product, the limiting reactant and the stoichiometry all come
        // from the reaction this plant runs
        line.indicators = PlantIndicators.compute(lineSpec, line.initialSpeciesMol,
                line.currentMoles, line.cstrFeedMol, line.cstrOutletMol, line.productMoles,
                ProductionLineSelfTest::molarMass);
        PlantIndicators indicators = line.indicators;
        line.xPass = indicators.singlePassConversion();
        line.xOverall = indicators.overallConversion();
        line.yieldMol = indicators.yieldMolar();
        line.yieldMass = indicators.yieldMass();
        line.selectivity = indicators.selectivity();
        line.purityWt = indicators.purityByMass();
        line.productMassG = indicators.productTotalGrams();
        line.productTargetG = indicators.productTargetGrams();
        line.targetFormedMol = indicators.targetFormedMol();

        // line-specific diagnostics of this test's plant (product composition)
        line.productEthanolMol = line.productMoles.getOrDefault("ethanol", 0.0);
        line.productWaterG = line.productMoles.getOrDefault("water", 0.0) * molarMass("water");
        line.productAcidG = line.productMoles.getOrDefault("acetic_acid", 0.0) * molarMass("acetic_acid")
                + line.productMoles.getOrDefault("sulfuric_acid", 0.0) * molarMass("sulfuric_acid");

        if (line.wasteTank != null)
        {
            Map<String, Double> wasteMoles = containerMoles(line.wasteTank.getContainer());
            line.wasteMassG = line.wasteTank.getContainer().getTotalMass();
            line.wasteLimitingMol = wasteMoles.getOrDefault(indicators.limitingReactant(), 0.0);
            line.wasteTargetG = wasteMoles.getOrDefault(indicators.targetProduct(), 0.0)
                    * molarMass(indicators.targetProduct());
        }
        line.cstrTemperatureC = line.cstr.getContainer().getTemperature();
        line.vaporFraction = parseDouble(line.flash.metrics().get("vapour_fraction"), Double.NaN);
        line.secondStageVaporFraction = parseDouble(line.flash2.metrics().get("vapour_fraction"),
                Double.NaN);
        line.flashPressurePa = line.flash.setting(ContinuousProcessBlockEntity.PRESSURE_PA);
        line.flash2PressurePa = line.flash2.setting(ContinuousProcessBlockEntity.PRESSURE_PA);
        measureStages(line, run, table);
    }

    /** Final-step composition of both equilibrium stages (mol/s per species). */
    private static void measureStages(Line line, FlowsheetRun run, SimpleStreamTable table)
    {
        WorldFlowDevice stage1 = deviceAt(run, line.flashPos());
        WorldFlowDevice stage2 = deviceAt(run, line.flash2Pos());
        if (stage1 == null || stage2 == null) return;
        fillMoles(line.stage1FeedMol, table, stage1.inputEdges().get("north"));
        fillMoles(line.stage1VapourMol, table, stage1.outputEdges().get("up"));
        PortEdge stage1Liquid = stage1.outputEdges().get("west");
        if (stage1Liquid == null) stage1Liquid = stage1.outputEdges().get("east");
        fillMoles(line.stage1LiquidMol, table, stage1Liquid);
        fillMoles(line.stage2FeedMol, table, stage2.inputEdges().get("down"));
        fillMoles(line.stage2VapourMol, table, stage2.outputEdges().get("up"));
        PortEdge stage2Liquid = stage2.outputEdges().get("north");
        if (stage2Liquid == null) stage2Liquid = stage2.outputEdges().get("south");
        fillMoles(line.stage2LiquidMol, table, stage2Liquid);
        line.stage1VaporPurityWt = massPurity(line.stage1VapourMol);
        line.stage2VaporPurityWt = massPurity(line.stage2VapourMol);
        line.stage1LiquidPurityWt = massPurity(line.stage1LiquidMol);
        line.stage2LiquidPurityWt = massPurity(line.stage2LiquidMol);
    }

    private static void fillMoles(Map<String, Double> target, SimpleStreamTable table, PortEdge edge)
    {
        target.clear();
        if (edge == null) return;
        MaterialStream stream = table.stream(edge.edgeId()).orElse(null);
        if (stream == null) return;
        for (SpeciesId species : stream.components())
        {
            double flow = stream.molarFlow(species);
            if (flow > 0.0 && Double.isFinite(flow)) target.put(species.value(), flow);
        }
    }

    /** Mass fraction of the plant's target product in a mol/s composition map. */
    private static double massPurity(Map<String, Double> moles)
    {
        String target = lineSpec.targetProduct();
        double targetGrams = 0.0;
        double total = 0.0;
        for (Map.Entry<String, Double> entry : moles.entrySet())
        {
            double grams = entry.getValue() * molarMass(entry.getKey());
            total += grams;
            if (target.equals(entry.getKey())) targetGrams += grams;
        }
        return total > 0.0 ? targetGrams / total : 0.0;
    }

    private static String composition(Map<String, Double> moles)
    {
        if (moles.isEmpty()) return "(no flow)";
        double total = 0.0;
        for (double value : moles.values()) total += value;
        StringBuilder builder = new StringBuilder();
        List<String> keys = new ArrayList<>(moles.keySet());
        java.util.Collections.sort(keys);
        for (String key : keys)
        {
            double fraction = moles.get(key) / total;
            if (fraction < 1.0e-4) continue;
            if (builder.length() > 0) builder.append(' ');
            builder.append(key).append('=').append(f(fraction, 4));
        }
        return builder.toString();
    }

    private static double parseDouble(String text, double fallback)
    {
        if (text == null) return fallback;
        try
        {
            return Double.parseDouble(text);
        }
        catch (NumberFormatException exception)
        {
            return fallback;
        }
    }

    private static String diagnosticSuffix(FlowsheetRun run)
    {
        if (run.status() == SolveStatus.CONVERGED) return "";
        StringBuilder builder = new StringBuilder();
        for (Diagnostic diagnostic : run.diagnostics())
            builder.append(" [").append(diagnostic.code()).append(": ")
                    .append(diagnostic.message()).append(']');
        return builder.toString();
    }

    // --------------------------------------------------- generic target ----

    /**
     * Generality proof of the four-indicator pipeline: the same live plant state
     * is scored against a different product of the same reaction. The
     * conversions are based on the limiting reactant and therefore stay
     * identical, while yield and purity switch to the other product - which is
     * only possible because neither the indicator math nor the published
     * metrics know the substance.
     */
    private static void checkGenericTarget()
    {
        PlantIndicators main = mainLine.indicators;
        Reaction reaction = ReactionRegistry.get("esterification").orElse(null);
        if (reaction == null || main == null)
        {
            check("generic target check has a reaction and a measured plant", false);
            return;
        }
        MetricSpec waterSpec = MetricSpec.fromReaction(reaction, "water");
        PlantIndicators water = PlantIndicators.compute(waterSpec, mainLine.initialSpeciesMol,
                mainLine.currentMoles, mainLine.cstrFeedMol, mainLine.cstrOutletMol,
                mainLine.productMoles, ProductionLineSelfTest::molarMass);
        ChemicalMod.LOGGER.info("[LINE] generic-target check (same plant, other product): {}",
                water.describe());
        check("explicit MetricSpec target switches the plant product to water (target="
                        + waterSpec.targetProduct() + ", reaction=" + waterSpec.sourceReactionId() + ")",
                "water".equals(waterSpec.targetProduct()) && "water".equals(water.targetProduct()));
        check("derived limiting reactant is target-independent ("
                        + main.limitingReactant() + ")",
                main.limitingReactant().equals(water.limitingReactant()));
        check("conversions are target-independent: Xsp " + f(main.singlePassConversion(), 4)
                        + " vs " + f(water.singlePassConversion(), 4) + ", Xov "
                        + f(main.overallConversion(), 4) + " vs " + f(water.overallConversion(), 4),
                Math.abs(main.singlePassConversion() - water.singlePassConversion()) < 1.0e-9
                        && Math.abs(main.overallConversion() - water.overallConversion()) < 1.0e-9);
        check("water yield is computed from the water in the product tank (Y="
                        + f(water.yieldMolar() * 100.0, 2) + " mol%)",
                water.yieldMolar() > 0.0 && water.yieldMolar() < main.yieldMolar());
        check("water purity is the product water mass fraction ("
                        + f(water.purityByMass() * 100.0, 2) + " wt%) and differs from the "
                        + main.targetProduct() + " purity (" + f(main.purityByMass() * 100.0, 2)
                        + " wt%)",
                water.purityByMass() > 0.0 && water.purityByMass() < 0.5
                        && Math.abs(water.purityByMass() - main.purityByMass()) > 0.3);
        check("water selectivity is stoichiometrically normalized (S="
                        + f(water.selectivity(), 4) + ")",
                water.selectivity() > 0.95 && water.selectivity() < 1.05);
        var byProduct = MetricSpec.forProduct("water");
        check("MetricSpec.forProduct derives a spec from the reaction registry ("
                        + (byProduct.isPresent() ? byProduct.get().sourceReactionId() : "none") + ")",
                byProduct.isPresent() && "water".equals(byProduct.get().targetProduct()));
        // in-world metrics carry the derived target: this is what the GUI and
        // /chemical flowsheet devices display (no substance literal involved)
        String cstrTarget = mainLine.cstr.metrics().get("target_species");
        String flashTarget = mainLine.flash.metrics().get("target_species");
        String flash2Target = mainLine.flash2.metrics().get("target_species");
        check("CSTR/flash metrics name the derived target species ("
                        + cstrTarget + " / " + flashTarget + " / " + flash2Target + ")",
                main.targetProduct().equals(cstrTarget) && main.targetProduct().equals(flashTarget)
                        && main.targetProduct().equals(flash2Target));
        check("CSTR publishes the derived limiting reactant ("
                        + mainLine.cstr.metrics().get("limiting_reactant") + ")",
                main.limitingReactant().equals(mainLine.cstr.metrics().get("limiting_reactant")));
        double zTarget = parseDouble(mainLine.flash.metrics().get("z_target"), Double.NaN);
        double yTarget = parseDouble(mainLine.flash.metrics().get("y_target"), Double.NaN);
        double xTarget = parseDouble(mainLine.flash.metrics().get("x_target"), Double.NaN);
        check("flash publishes the generic target split (z=" + f(zTarget, 4) + ", y="
                        + f(yTarget, 4) + ", x=" + f(xTarget, 4) + ")",
                Double.isFinite(zTarget) && Double.isFinite(yTarget) && Double.isFinite(xTarget)
                        && zTarget > 0.0 && yTarget > 0.0 && xTarget > 0.0);
    }

    private static void logIndicators(Line line)
    {
        PlantIndicators indicators = line.indicators;
        ChemicalMod.LOGGER.info("[LINE] {} target={} limiting={} Xsp={} Xov={} Y={} mol% ({} g target) "
                        + "S={} P={} wt% product={} g flash1P={} kPa beta1={} flash2P={} kPa beta2={} "
                        + "T={} C",
                line.config.label(), indicators.targetProduct(), indicators.limitingReactant(),
                f(line.xPass, 4), f(line.xOverall, 4), f(line.yieldMol * 100.0, 2),
                f(line.productTargetG, 1), f(line.selectivity, 4), f(line.purityWt * 100.0, 2),
                f(line.productMassG, 1), f(line.flashPressurePa / 1000.0, 2),
                f(line.vaporFraction, 3), f(line.flash2PressurePa / 1000.0, 2),
                f(line.secondStageVaporFraction, 3), f(line.cstrTemperatureC, 2));
        ChemicalMod.LOGGER.info("[STAGE] {} flash-1 feed {{{}}} | vapour {{{}}} x={} wt% | "
                        + "liquid {{{}}} x={} wt%",
                line.config.label(), composition(line.stage1FeedMol),
                composition(line.stage1VapourMol), f(line.stage1VaporPurityWt * 100.0, 2),
                composition(line.stage1LiquidMol), f(line.stage1LiquidPurityWt * 100.0, 2));
        ChemicalMod.LOGGER.info("[STAGE] {} flash-2 feed {{{}}} | vapour {{{}}} x={} wt% | "
                        + "liquid (reflux) {{{}}} x={} wt%",
                line.config.label(), composition(line.stage2FeedMol),
                composition(line.stage2VapourMol), f(line.stage2VaporPurityWt * 100.0, 2),
                composition(line.stage2LiquidMol), f(line.stage2LiquidPurityWt * 100.0, 2));
        ChemicalMod.LOGGER.info("[STAGE] {} product tank: {} g ({} {} g, ethanol {} g, water {} g, "
                        + "acid+catalyst {} g), purity {} wt%",
                line.config.label(), f(line.productMassG, 2), indicators.targetProduct(),
                f(line.productTargetG, 2), f(line.productEthanolMol * molarMass("ethanol"), 2),
                f(line.productWaterG, 2), f(line.productAcidG, 2), f(line.purityWt * 100.0, 2));
    }

    private static void checkElementConservation(Line line)
    {
        double catalystBefore = line.initialCatalystMass;
        double catalystAfter = gramsOf(line.containers(), CATALYST_SINK);
        line.catalystLostG = Math.max(0.0, catalystBefore - catalystAfter);
        ChemicalMod.LOGGER.info("[LINE] {} catalyst sink: H2SO4 {} g -> {} g ({} g deactivated)",
                line.config.label(), f(catalystBefore, 2), f(catalystAfter, 2),
                f(line.catalystLostG, 2));
        check(line.config.label() + " catalyst deactivation stays a bounded sink ("
                        + f(line.catalystLostG, 2) + " g H2SO4)",
                catalystBefore <= 0.0 || (catalystAfter >= 0.0
                        && line.catalystLostG < catalystBefore * 0.25));
        Map<String, Double> finalAtoms = atoms(line.containers());
        List<String> failures = new ArrayList<>();
        for (String element : List.of("C", "H", "O", "S"))
        {
            double before = line.initialAtoms.getOrDefault(element, 0.0);
            double after = finalAtoms.getOrDefault(element, 0.0);
            double scale = Math.max(1.0, before);
            if (before > 0.0 && Math.abs(after - before) / scale > 1.0e-4)
                failures.add(String.format(Locale.ROOT, "%s %.4f -> %.4f mol", element, before, after));
        }
        check(line.config.label() + " conserves non-catalyst C/H/O/S atoms"
                + (failures.isEmpty() ? "" : " (drift: " + String.join(", ", failures) + ")"),
                failures.isEmpty());
    }

    private static void checkMassBalance(Line line)
    {
        double finalMass = totalMass(line.containers());
        double delta = finalMass - line.initialMass;
        check(line.config.label() + " closes the non-catalyst mass balance ("
                        + f(line.initialMass, 1) + " g -> " + f(finalMass, 1)
                        + " g, delta " + f(delta, 3) + " g)",
                Math.abs(delta) < Math.max(1.0, line.initialMass * 2.0e-4));
    }

    // ------------------------------------------------------- determinism ----

    private static void determinism()
    {
        if (mainLine == null || duplicateLine == null
                || mainLine.cstr == null || duplicateLine.cstr == null)
        {
            check("determinism lines exist", false);
            return;
        }
        double worstSpecies = 0.0;
        LinkedHashSet<String> species = new LinkedHashSet<>();
        for (IChemicalContainer container : mainLine.containers())
            species.addAll(container.getContents().keySet());
        for (IChemicalContainer container : duplicateLine.containers())
            species.addAll(container.getContents().keySet());
        for (String id : species)
        {
            double a = gramsOf(mainLine.containers(), id);
            double b = gramsOf(duplicateLine.containers(), id);
            worstSpecies = Math.max(worstSpecies, Math.abs(a - b));
        }
        double deltaT = Math.abs(mainLine.cstr.getContainer().getTemperature()
                - duplicateLine.cstr.getContainer().getTemperature());
        ChemicalMod.LOGGER.info("[LINE] determinism: worst species delta={} g, CSTR T delta={} K",
                String.format(Locale.ROOT, "%.3e", worstSpecies),
                String.format(Locale.ROOT, "%.3e", deltaT));
        check("fixed-step determinism: two identical lines agree (delta "
                + String.format(Locale.ROOT, "%.2e", worstSpecies) + " g)", worstSpecies < 1.0e-9);
        check("fixed-step determinism: identical reactor temperatures", deltaT < 1.0e-9);
    }

    // --------------------------------------------------------- save/reload ----

    private static void saveReload()
    {
        Line line = duplicateLine;
        BlockPos pos = line.cstrPos();
        BlockPos productPos = line.productPos();
        ContinuousProcessBlockEntity cstr = processAt(pos);
        ContinuousProcessBlockEntity product = processAt(productPos);
        if (cstr == null || product == null)
        {
            check("save/reload setup", false);
            return;
        }
        CompoundTag cstrSaved = cstr.saveWithoutMetadata();
        CompoundTag productSaved = product.saveWithoutMetadata();
        double cstrMass = cstr.getContainer().getTotalMass();
        double cstrTemperature = cstr.getContainer().getTemperature();
        double productEster = product.getContainer().getMass("ethyl_acetate");

        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(productPos, Blocks.AIR.defaultBlockState());
        NetworkScheduler.invalidate(level, pos);
        NetworkScheduler.invalidate(level, productPos);
        tickNetwork(4);
        level.setBlockAndUpdate(pos, processBlock("cstr_reactor").defaultBlockState());
        level.setBlockAndUpdate(productPos, processBlock("process_tank").defaultBlockState());
        NetworkScheduler.invalidate(level, pos);
        NetworkScheduler.invalidate(level, productPos);
        tickNetwork(4);

        ContinuousProcessBlockEntity reloadedCstr = processAt(pos);
        ContinuousProcessBlockEntity reloadedProduct = processAt(productPos);
        check("CSTR block entity is recreated on placement", reloadedCstr != null);
        check("product tank block entity is recreated on placement", reloadedProduct != null);
        if (reloadedCstr != null)
        {
            reloadedCstr.load(cstrSaved);
            line.cstr = reloadedCstr;
            check("CSTR holdup survives save/reload ("
                            + f(reloadedCstr.getContainer().getTotalMass(), 2) + " g of "
                            + f(cstrMass, 2) + " g)",
                    Math.abs(reloadedCstr.getContainer().getTotalMass() - cstrMass) < 1.0e-6);
            check("CSTR temperature survives save/reload ("
                            + f(reloadedCstr.getContainer().getTemperature(), 2) + " C)",
                    Math.abs(reloadedCstr.getContainer().getTemperature() - cstrTemperature) < 1.0e-6);
        }
        if (reloadedProduct != null)
        {
            reloadedProduct.load(productSaved);
            line.productTank = reloadedProduct;
            check("product-tank product survives save/reload ("
                            + f(reloadedProduct.getContainer().getMass("ethyl_acetate"), 2) + " g of "
                            + f(productEster, 2) + " g)",
                    Math.abs(reloadedProduct.getContainer().getMass("ethyl_acetate") - productEster) < 1.0e-6);
        }
        // the rebuilt line must recompile and keep solving
        tickNetwork(TICKS_PER_STEP * 3);
        FlowsheetRun restored = runAt(line);
        check("reloaded line recompiles and solves again",
                restored != null && restored.status() == SolveStatus.CONVERGED
                        && restored.flowsheet() != null && restored.flowsheet().devices().size() >= 8);
    }

    // -------------------------------------------------------- diagnostics ----

    private static void diagnosticsAreVisible()
    {
        Line line = controlLine;
        if (line == null || line.flash == null)
        {
            check("diagnostics setup", false);
            return;
        }
        double savedPressure = line.flash.setting(ContinuousProcessBlockEntity.PRESSURE_PA);
        // 101 kPa is far above the bubble point of the reactor liquid at 25 C:
        // the flash routes the single-phase liquid to its liquid outlet and
        // reports FLASH_SINGLE_PHASE instead of failing the plant
        line.flash.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, 101_325.0);
        tickNetwork(TICKS_PER_STEP * 3);
        FlowsheetRun failed = runAt(line);
        boolean runReports = failed != null && failed.status() == SolveStatus.CONVERGED
                && "liquid".equals(line.flash.metrics().get("single_phase"))
                && line.flash.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.contains("FLASH_SINGLE_PHASE"));
        check("single-phase flash stays converged and reports FLASH_SINGLE_PHASE", runReports);
        String panel = String.join(" | ", line.flash.diagnostics());
        check("flash device panel shows the failure reason (" + panel + ")",
                panel.contains("FLASH_SINGLE_PHASE"));

        line.flash.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA, savedPressure);
        updateFlashPressure(line);
        tickNetwork(TICKS_PER_STEP * 3);
        FlowsheetRun recovered = runAt(line);
        check("flash recovers after restoring the vacuum pressure",
                recovered != null && recovered.status() == SolveStatus.CONVERGED);
    }

    private static boolean hasCode(List<Diagnostic> diagnostics, String code)
    {
        for (Diagnostic diagnostic : diagnostics)
            if (diagnostic.code().equals(code)) return true;
        return false;
    }
}
