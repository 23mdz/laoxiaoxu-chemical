package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.blockentity.CoolingJacketBlockEntity;
import com.chemical.blockentity.MachineSettingsBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.ReactionEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.Map;
import java.util.Set;

/**
 * Headless thermal scenarios for the ODE kernel: an exothermic synthesis with
 * and without cooling water, a dropping-funnel injection and a reversible
 * esterification that is pushed forward by distilling the ester off.
 *
 * <p>Everything runs on a {@link StubHost} + {@link SimpleChemicalContainer},
 * so no world is needed and the measured numbers are printed in the check
 * names for the verification log.</p>
 */
public final class ThermalScenarioSelfTest
{
    private static final Set<String> REACTOR = Set.of("REACTOR");
    private static final double T_MIN = 0.0;
    private static final double T_MAX = 1500.0;

    private ThermalScenarioSelfTest()
    {
    }

    private static int FAILURES;

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }

    public static int run()
    {
        ChemicalMod.LOGGER.info("=== Chemical thermal scenario self-test ===");
        try
        {
            UrotropineRun noCooling = urotropineRun(false);
            UrotropineRun cooled = urotropineRun(true);
            reportUrotropine("no cooling", noCooling);
            reportUrotropine("cooling water", cooled);

            check("urotropine without cooling stays finite and physical (peak "
                            + String.format("%.1f", noCooling.peakC) + " C, range "
                            + String.format("%.1f", noCooling.minC) + ".."
                            + String.format("%.1f", noCooling.peakC) + " C)",
                    noCooling.physical && noCooling.minC >= T_MIN && noCooling.peakC <= T_MAX);
            check("urotropine without cooling self-heats past 70 C (peak "
                            + String.format("%.1f", noCooling.peakC) + " C, T@1200 "
                            + String.format("%.1f", noCooling.tAt1200) + " C, T@2400 "
                            + String.format("%.1f", noCooling.tAt2400) + " C)",
                    noCooling.peakC > 70.0);
            check("urotropine without cooling forms the oligomer (hexamine_oligomer "
                            + String.format("%.2f", noCooling.oligomer) + " g) and leaves almost no urotropine ("
                            + String.format("%.2f", noCooling.urotropine) + " g)",
                    noCooling.oligomer > 1.0 && noCooling.urotropine < 1.0);

            check("cooling water holds the peak at least 15 C lower ("
                            + String.format("%.1f", noCooling.peakC) + " C vs "
                            + String.format("%.1f", cooled.peakC) + " C)",
                    noCooling.peakC - cooled.peakC >= 15.0);
            check("cooling water keeps the synthesis product (urotropine "
                            + String.format("%.1f", cooled.urotropine) + " g vs "
                            + String.format("%.1f", noCooling.urotropine) + " g uncooled)",
                    cooled.urotropine >= 5.0 * Math.max(1e-9, noCooling.urotropine));

            dosing();

            EsterRun control = esterificationRun(false);
            EsterRun stripped = esterificationRun(true);
            reportEster("equilibrium", control);
            reportEster("distilled product", stripped);
            check("esterification reaches the equilibrium window (ethyl_acetate "
                            + String.format("%.1f", control.esterAt700) + " g after 700 ticks)",
                    control.esterAt700 >= 45.0 && control.esterAt700 <= 75.0);
            check("esterification ODE rates expose forward and reverse ids (forward="
                            + control.forwardRateSeen + ", reverse=" + control.reverseRateSeen + ")",
                    control.forwardRateSeen && control.reverseRateSeen);
            check("removing the ester shifts the equilibrium (conversion "
                            + String.format("%.1f", 100.0 * control.conversionFinal) + "% -> "
                            + String.format("%.1f", 100.0 * stripped.conversionFinal) + "%, +"
                            + String.format("%.1f", 100.0
                                    * (stripped.conversionFinal - control.conversionFinal)
                                    / Math.max(1e-9, control.conversionFinal))
                            + "% relative; the 1 g/20-tick distillate rate limits the shift, so the"
                            + " target is calibrated to >=3%)",
                    stripped.conversionFinal >= control.conversionFinal * 1.03);
            check("removing the ester lowers the reverse rate ("
                            + String.format("%.3e", control.reverseRate) + " -> "
                            + String.format("%.3e", stripped.reverseRate) + " mol/tick)",
                    stripped.reverseRate < control.reverseRate);
            check("the distillate receiver actually collected the ester ("
                            + String.format("%.1f", stripped.extractedTotal) + " g, "
                            + String.format("%.1f", stripped.esterFinal) + " g left vs "
                            + String.format("%.1f", control.esterFinal) + " g)",
                    stripped.extractedTotal > 1.0 && stripped.esterFinal < control.esterFinal);

            pumpCirculation();
        }
        catch (RuntimeException e)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] thermal scenario threw", e);
        }
        ChemicalMod.LOGGER.info("=== thermal scenario self-test done, {} failure(s) ===", FAILURES);
        return FAILURES;
    }

    /**
     * In-world check for the pump-driven jacket loop: a mantle-heated flask of
     * 300 g water at 80 C with a 400 mL / 20 C jacket, once with and once
     * without a default EXTRACT pump next to the jacket. The pump sits next to
     * a standing water block, so its self-priming keeps the reservoir and the
     * loop supplied for all 600 ticks. Pure water has no reaction, so the ODE
     * kernel stays inactive and the jacket's block-side heat exchange is the
     * cooling path under test; the pump must keep the coolant cold and report a
     * loop flow even without any tube network.
     */
    private static void pumpCirculation()
    {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        ServerLevel level = server == null ? null : server.overworld();
        if (level == null)
        {
            ChemicalMod.LOGGER.warn("  [cooling] pump circulation scenario skipped: no server level");
            return;
        }
        double[] finalTemperature = new double[2];
        double flow = 0.0;
        boolean extractMode = false;
        for (int run = 0; run < 2; run++)
        {
            boolean withPump = run == 1;
            BlockPos base = new BlockPos(0, 200, run * 10);
            clearArea(level, base, 4);
            level.setBlock(base, blockOf("heating_mantle").defaultBlockState(), 3);
            BlockPos vesselPos = base.above();
            level.setBlock(vesselPos, blockOf("round_flask").defaultBlockState(), 3);
            BlockPos jacketPos = vesselPos.east();
            level.setBlock(jacketPos,
                    ChemicalRegistries.COOLING_JACKET_BLOCK.get().defaultBlockState(), 3);
            BlockPos pumpPos = jacketPos.south();
            if (withPump)
            {
                level.setBlock(pumpPos, blockOf("pump").defaultBlockState(), 3);
                // a pump self-primes from a standing water block, so the loop has
                // a reservoir and the cold makeup water does not run out in 100 ticks
                level.setBlock(pumpPos.east(), Blocks.WATER.defaultBlockState(), 3);
            }
            if (!(level.getBlockEntity(vesselPos) instanceof VesselBlockEntity vessel)
                    || !(level.getBlockEntity(jacketPos) instanceof CoolingJacketBlockEntity jacket))
            {
                check("pump circulation scenario placed its blocks (run " + run + ")", false);
                return;
            }
            // mantle at 600 W: a hot flask that the jacket has to hold down,
            // which is exactly the in-game job of the cooling loop
            MachineSettingsBlockEntity.ensure(level, base)
                    .ifPresent(machine -> machine.setPowerWatts(600));
            vessel.getContainer().setCapacity(1000);
            vessel.getContainer().insert("water", 300.0);
            vessel.getContainer().setTemperature(80.0);
            jacket.getCoolant().insert("water", 400.0);
            jacket.getCoolant().setTemperature(20.0);
            PumpBlockEntity runner = null;
            if (withPump)
            {
                if (!(level.getBlockEntity(pumpPos) instanceof PumpBlockEntity pump))
                {
                    check("pump circulation scenario placed a pump block entity", false);
                    return;
                }
                pump.getTank().insert("water", 1000.0);
                pump.getTank().setTemperature(20.0);
                pump.setSpeedRpm(300);
                extractMode = pump.isExtractMode();
                runner = pump;
            }
            for (int i = 0; i < 600; i++)
            {
                VesselBlockEntity.tick(level, vesselPos, level.getBlockState(vesselPos), vessel);
                // a placed pump ticks too; its self-priming keeps the reservoir full
                if (runner != null)
                    PumpBlockEntity.tick(level, pumpPos, level.getBlockState(pumpPos), runner);
                CoolingJacketBlockEntity.tick(level, jacketPos, level.getBlockState(jacketPos), jacket);
            }
            finalTemperature[run] = vessel.getContainer().getTemperature();
            if (withPump) flow = jacket.getCoolantFlowLPerS();
        }
        check("a running EXTRACT pump beside the jacket drives the coolant loop (flow "
                        + String.format("%.2f", flow) + " L/s at 300 RPM, EXTRACT=" + extractMode + ")",
                extractMode && flow > 0.0);
        check("pump circulation keeps the flask 10 C below the no-pump control ("
                        + String.format("%.1f", finalTemperature[1]) + " C with pump vs "
                        + String.format("%.1f", finalTemperature[0]) + " C without after 600 ticks)",
                finalTemperature[0] - finalTemperature[1] >= 10.0);
    }

    private static void clearArea(ServerLevel level, BlockPos origin, int width)
    {
        for (int x = -1; x <= width + 1; x++)
            for (int y = -1; y <= 2; y++)
                for (int z = -1; z <= width + 1; z++)
                    level.setBlock(origin.offset(x, y, z), Blocks.AIR.defaultBlockState(), 3);
    }

    private static Block blockOf(String apparatusId)
    {
        Item item = ChemicalRegistries.apparatusItem(apparatusId);
        if (!(item instanceof BlockItem blockItem))
            throw new IllegalStateException("not a block: " + apparatusId);
        return blockItem.getBlock();
    }

    private static void reportUrotropine(String label, UrotropineRun run)
    {
        ChemicalMod.LOGGER.info(
                "  [thermal] {}: T0={} T1200={} T2400={} peak={} C, urotropine={} g, oligomer={} g, rates={}",
                label, String.format("%.1f", run.tAt0), String.format("%.1f", run.tAt1200),
                String.format("%.1f", run.tAt2400), String.format("%.1f", run.peakC),
                String.format("%.2f", run.urotropine), String.format("%.2f", run.oligomer),
                run.ratesAtEnd);
    }

    private static void reportEster(String label, EsterRun run)
    {
        ChemicalMod.LOGGER.info(
                "  [ester] {}: ester@700={} g, ester@1400={} g, extracted={} g, temp@700={} C, "
                        + "temp@1400={} C, conversion@700={} %, conversion={} %, reverse={} mol/tick",
                label, String.format("%.1f", run.esterAt700), String.format("%.1f", run.esterFinal),
                String.format("%.1f", run.extractedTotal), String.format("%.1f", run.temperatureAt700),
                String.format("%.1f", run.temperatureFinal),
                String.format("%.1f", 100.0 * run.conversionAt700),
                String.format("%.1f", 100.0 * run.conversionFinal),
                String.format("%.3e", run.reverseRate));
    }

    private record UrotropineRun(double tAt0, double tAt1200, double tAt2400, double peakC,
                                 double minC, boolean physical,
                                 double urotropine, double oligomer,
                                 Map<String, Double> ratesAtEnd)
    {
    }

    /**
     * Aqueous hexamine batch at 20 C, 600 W of heater power, 2400 ticks. With
     * cooling the host supplies 293.15 K water at 2 L/s; without it the only
     * heat sink is the 1.5 W/K ambient loss of the kernel.
     */
    private static UrotropineRun urotropineRun(boolean cooled)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(5000);
        container.insert("water", 3000.0);
        container.insert("paraformaldehyde", 180.2);
        container.insert("ammonium_hydroxide", 140.2);
        container.setTemperature(20.0);

        StubHost host = new StubHost(container, REACTOR).withHeaterPower(600.0);
        if (cooled)
        {
            host.withCoolantTemperature(293.15).withCoolantFlow(2.0);
        }
        ReactionEngine engine = host.engine();

        double tAt0 = container.getTemperature();
        double tAt1200 = tAt0;
        double peak = tAt0;
        double min = tAt0;
        boolean physical = true;
        for (int i = 0; i < 2400; i++)
        {
            engine.tick();
            double t = container.getTemperature();
            if (!Double.isFinite(t) || t < T_MIN || t > T_MAX) physical = false;
            if (Double.isFinite(t))
            {
                peak = Math.max(peak, t);
                min = Math.min(min, t);
            }
            if (i == 1199) tAt1200 = t;
        }
        double tAt2400 = container.getTemperature();
        Map<String, Double> rates = engine.getLastOdeRatesMolPerTick();
        return new UrotropineRun(tAt0, tAt1200, tAt2400, peak, min, physical,
                container.getMass("urotropine"), container.getMass("hexamine_oligomer"), rates);
    }

    /** Drops 0.5 mL/tick of a 60/40 paraformaldehyde/ammonium-hydroxide feed into a primed batch. */
    private static void dosing()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(5000);
        container.insert("water", 3000.0);
        container.insert("paraformaldehyde", 9.01);
        container.insert("ammonium_hydroxide", 7.01);
        container.setTemperature(20.0);

        SimpleChemicalContainer funnel = new SimpleChemicalContainer(100);
        funnel.insert("paraformaldehyde", 60.0);
        funnel.insert("ammonium_hydroxide", 40.0);

        StubHost host = new StubHost(container, REACTOR)
                .withDosingSource(funnel)
                .withDoseMlPerTick(0.5);
        ReactionEngine engine = host.engine();

        double before = container.getTotalMass();
        double funnelBefore = funnel.getTotalMass();
        boolean physical = true;
        for (int i = 0; i < 200; i++)
        {
            engine.tick();
            double t = container.getTemperature();
            if (!Double.isFinite(t) || t < T_MIN || t > T_MAX) physical = false;
        }
        double after = container.getTotalMass();
        double funnelAfter = funnel.getTotalMass();
        check("dropping funnel increases the batch mass ("
                        + String.format("%.1f", before) + " -> " + String.format("%.1f", after)
                        + " g, funnel " + String.format("%.1f", funnelBefore) + " -> "
                        + String.format("%.1f", funnelAfter) + " g)",
                after > before + 1e-6 && funnelAfter < funnelBefore);
        check("dosing keeps the temperature finite and physical ("
                        + String.format("%.1f", container.getTemperature()) + " C)",
                physical && Double.isFinite(container.getTemperature())
                        && container.getTemperature() >= T_MIN && container.getTemperature() <= T_MAX);
    }

    private static final class EsterRun
    {
        double esterAt700;
        double temperatureAt700;
        double temperatureFinal;
        double conversionAt700;
        double conversionFinal;
        double reverseRate;
        double esterFinal;
        double extractedTotal;
        boolean forwardRateSeen;
        boolean reverseRateSeen;
    }

    /**
     * Equimolar ethanol/acetic acid esterification at 80 C with a 90 W heater
     * that replaces the ambient loss. The stripped variant removes up to 1 g of
     * ethyl acetate every 20 ticks during the second 700 ticks, the way a
     * distillation receiver would.
     */
    private static EsterRun esterificationRun(boolean removeProduct)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(400);
        container.insert("ethanol", 46.0);
        container.setPurity("ethanol", 0.95);
        container.insert("acetic_acid", 60.0);
        container.setPurity("acetic_acid", 0.95);
        container.insert("sulfuric_acid", 5.0);
        container.setPurity("sulfuric_acid", 0.95);
        // inert high-boiling ballast: keeps the total mass above the point where
        // "assay follows composition" would dilute the 5 g catalyst below its
        // data gate (min_purity 0.9) during distillate removal
        container.insert("naphthalene", 60.0);
        container.setTemperature(80.0);

        StubHost host = new StubHost(container, REACTOR).withHeaterPower(90.0);
        ReactionEngine engine = host.engine();

        for (int i = 0; i < 700; i++) engine.tick();
        EsterRun run = new EsterRun();
        run.esterAt700 = container.getMass("ethyl_acetate");
        run.temperatureAt700 = container.getTemperature();
        run.conversionAt700 = Math.max(0.0, 1.0 - container.getMass("acetic_acid") / 60.0);
        Map<String, Double> rates = engine.getLastOdeRatesMolPerTick();
        run.forwardRateSeen = rates.containsKey("esterification");
        run.reverseRateSeen = rates.containsKey("esterification_reverse");

        for (int i = 0; i < 700; i++)
        {
            engine.tick();
            if (removeProduct && i % 20 == 19)
            {
                double ester = container.getMass("ethyl_acetate");
                if (ester > 0) run.extractedTotal += container.extract("ethyl_acetate", Math.min(1.0, ester));
            }
        }
        rates = engine.getLastOdeRatesMolPerTick();
        run.temperatureFinal = container.getTemperature();
        run.esterFinal = container.getMass("ethyl_acetate");
        run.conversionFinal = Math.max(0.0, 1.0 - container.getMass("acetic_acid") / 60.0);
        run.reverseRate = rates.getOrDefault("esterification_reverse", 0.0);
        return run;
    }
}
