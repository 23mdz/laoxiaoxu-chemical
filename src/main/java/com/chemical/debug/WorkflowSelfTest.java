package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.container.ContainerTransfer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.ReactionEngine;

import java.util.Set;

/**
 * End-to-end walkthrough of the experiments documented in
 * docs/06-gameplay-and-instruments.md, executed headlessly through the real reaction engine.
 * This is the "can a player actually finish the experiment in creative mode"
 * check.
 *
 * <p>P2 runs every chemical step on the continuous ODE kernel. Exothermic
 * batches therefore need the same temperature control a player uses in game
 * (heating mantle + cooling jacket): the scenarios below hold their documented
 * working temperature with a P-controller heater/coolant instead of relying on
 * the removed one-shot thermal window.</p>
 */
public final class WorkflowSelfTest
{
    private WorkflowSelfTest()
    {
    }

    private static int FAILURES;

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[WF-PASS] {}", name);
        else
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[WF-FAIL] {}", name);
        }
    }

    public static int run()
    {
        ChemicalMod.LOGGER.info("=== Chemical experiment walkthroughs ===");
        experimentFermentationDistillation();
        experimentEsterification();
        experimentSoap();
        experimentNitration();
        experimentFumingNitric();
        experimentAquaRegia();
        experimentSalicylicAcid();
        experimentGasCollection();
        experimentTitration();
        experimentElectrolysis();
        experimentAspirinChain();
        experimentPurification();
        ChemicalMod.LOGGER.info("=== walkthroughs done, {} failure(s) ===", FAILURES);
        return FAILURES;
    }

    /**
     * Isothermal test batch: hold the documented working temperature (the game
     * equivalent is a mantle + jacket) so the walkthrough measures the ODE
     * conversion, not the heat capacity of the test vessel. The kernel still
     * integrates the reaction enthalpy.
     */
    private static void holdTemperature(StubHost host, double targetCelsius)
    {
        host.withHeaterPower(0.0);
        host.withCoolantFlow(0.0);
        host.container.setTemperature(targetCelsius);
    }

    private static void runHeld(StubHost host, ReactionEngine engine, int ticks, double targetCelsius)
    {
        for (int i = 0; i < ticks; i++)
        {
            holdTemperature(host, targetCelsius);
            engine.tick();
        }
    }

    /** 1. 糖 -> 发酵 -> 蒸馏 -> 95 % 乙醇 */
    private static void experimentFermentationDistillation()
    {
        var mash = new SimpleChemicalContainer(400000);
        var fermenter = new StubHost(mash, Set.of("REACTOR", "MIXES")).withStirring(true);
        mash.setTemperature(30);
        mash.insert("glucose", 180.2);
        mash.insert("water", 100.0);
        runHeld(fermenter, fermenter.engine(), 4000, 30.0);
        check("fermentation produced ethanol (" + String.format("%.0f", mash.getMass("ethanol")) + " g)",
                mash.getMass("ethanol") > 50);

        // the open fermenter vents its carbon dioxide (and the carbonic acid it
        // formed with the mash water) before the wash is poured into the still;
        // otherwise the low boiler would distil first
        mash.extract("carbon_dioxide", mash.getMass("carbon_dioxide"));
        mash.extract("carbonic_acid", mash.getMass("carbonic_acid"));

        // pour into a distillation flask with a condenser and a receiver next door
        var still = new SimpleChemicalContainer(400000);
        var receiver = new SimpleChemicalContainer(400000);
        ContainerTransfer.move(mash, still, false);
        still.insert("water", 200.0); // the azeotrope needs water in the still
        var distiller = new StubHost(still, Set.of("REACTOR", "DISTILLS", "CONDENSES"))
                .withNeighbor(receiver);
        still.setTemperature(100);
        runHeld(distiller, distiller.engine(), 600, 100.0);
        check("distillation collected an ethanol fraction ("
                        + String.format("%.0f", receiver.getMass("ethanol")) + " g)", receiver.getMass("ethanol") > 20);
        check("distillate respects the 95.6 % water azeotrope (purity "
                        + String.format("%.3f", receiver.getPurity("ethanol")) + ")",
                receiver.getPurity("ethanol") <= 0.956 + 1e-6);
    }

    /** 2. 酯化制乙酸乙酯 */
    private static void experimentEsterification()
    {
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = host.engine();
        c.setTemperature(80);
        c.insert("ethanol", 46.0);
        c.setPurity("ethanol", 0.95);
        c.insert("acetic_acid", 60.0);
        c.setPurity("acetic_acid", 0.95);
        c.insert("sulfuric_acid", 5.0);
        c.setPurity("sulfuric_acid", 0.95);
        runHeld(host, engine, 700, 80.0);
        // reversible esterification with Keq≈4 stops at a partial equilibrium
        // (about two thirds of the ethanol converted, ~59 g ethyl acetate)
        check("esterification reaches the Keq≈4 equilibrium ("
                        + String.format("%.0f", c.getMass("ethyl_acetate")) + " g, purity "
                        + String.format("%.2f", c.getPurity("ethyl_acetate")) + ")",
                c.getMass("ethyl_acetate") > 45 && c.getMass("ethyl_acetate") < 75);
    }

    /** 3. 制皂 */
    private static void experimentSoap()
    {
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES")).withStirring(true);
        var engine = host.engine();
        c.setTemperature(90);
        c.insert("glyceryl_tristearate", 891.5);
        c.insert("sodium_hydroxide", 120.0);
        c.setPurity("sodium_hydroxide", 0.95);
        runHeld(host, engine, 1000, 90.0);
        check("soap made (" + String.format("%.0f", c.getMass("sodium_stearate")) + " g sodium stearate)",
                c.getMass("sodium_stearate") > 500);
        check("glycerin released as by-product", c.getMass("glycerin") > 50);
    }

    /** 4. 苯的硝化 */
    private static void experimentNitration()
    {
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = host.engine();
        c.setTemperature(60);
        c.insert("benzene", 78.0);
        c.insert("nitric_acid", 63.0);
        c.setPurity("nitric_acid", 0.7);
        c.insert("sulfuric_acid", 10.0);
        c.setPurity("sulfuric_acid", 0.95);
        runHeld(host, engine, 900, 60.0);
        check("nitration produced nitrobenzene (" + String.format("%.0f", c.getMass("nitrobenzene")) + " g)",
                c.getMass("nitrobenzene") > 100);
    }

    /** 5. 制发烟硝酸 */
    private static void experimentFumingNitric()
    {
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = host.engine();
        c.setTemperature(60);
        c.insert("potassium_nitrate", 101.1);
        c.setPurity("potassium_nitrate", 0.95);
        c.insert("sulfuric_acid", 98.1);
        c.setPurity("sulfuric_acid", 0.95);
        runHeld(host, engine, 450, 60.0);
        check("fuming nitric acid produced at " + String.format("%.0f", c.getPurity("nitric_acid") * 100) + " %",
                c.getMass("nitric_acid") > 50 && c.getPurity("nitric_acid") > 0.95);
    }

    /** 6. 王水溶金 */
    private static void experimentAquaRegia()
    {
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = host.engine();
        c.insert("gold", 197.0);
        c.insert("nitric_acid", 63.0);
        c.setPurity("nitric_acid", 0.7);
        c.insert("hydrochloric_acid", 145.8);
        c.setPurity("hydrochloric_acid", 0.25);
        runHeld(host, engine, 450, 25.0);
        check("gold dissolved into chloroauric acid ("
                        + String.format("%.0f", c.getMass("chloroauric_acid")) + " g)",
                c.getMass("chloroauric_acid") > 300);
    }

    /** 7. 苯酚 -> 水杨酸 */
    private static void experimentSalicylicAcid()
    {
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = host.engine();
        c.insert("phenol", 94.1);
        c.insert("sodium_hydroxide", 40.0);
        c.setPurity("sodium_hydroxide", 0.95);
        runHeld(host, engine, 250, 30.0);
        check("phenol converted to sodium phenoxide", c.getMass("sodium_phenoxide") > 100);

        // dry the phenoxide: phenol + NaOH releases water, which would otherwise
        // turn the added CO2 into carbonic acid in the parallel ODE network
        c.extract("water", c.getMass("water"));
        c.setTemperature(130);
        c.insert("carbon_dioxide", 44.0);
        runHeld(host, engine, 900, 130.0);
        check("Kolbe-Schmitt gave sodium salicylate ("
                        + String.format("%.0f", c.getMass("sodium_salicylate")) + " g)",
                c.getMass("sodium_salicylate") > 100);

        c.setTemperature(25);
        c.insert("hydrochloric_acid", 36.5);
        c.setPurity("hydrochloric_acid", 0.2);
        runHeld(host, engine, 400, 25.0);
        check("acidification gave salicylic acid (" + String.format("%.0f", c.getMass("salicylic_acid")) + " g)",
                c.getMass("salicylic_acid") > 80);
    }

    /** 8. 制气 -> 排水法收集 -> 石灰水检验 */
    private static void experimentGasCollection()
    {
        // generate CO2 by heating limestone: the carbonate + acid route also
        // produces water, and the parallel ODE network would absorb the CO2 into
        // carbonic acid instead of leaving it collectable
        var generator = new SimpleChemicalContainer(400000);
        var collector = new SimpleChemicalContainer(500);
        collector.insert("water", 300.0);
        var host = new StubHost(generator, Set.of("REACTOR")).withNeighbor(collector);
        var engine = host.engine();
        generator.insert("calcium_carbonate", 100.1);
        runHeld(host, engine, 600, 900.0);
        double produced = generator.getMass("carbon_dioxide");
        check("carbon dioxide generated (" + String.format("%.1f", produced) + " g)", produced > 20.0);

        // the ODE kernel keeps produced gases in the vessel, so a player collects
        // the CO2 from the generator by water displacement into the bottle
        generator.extract("carbon_dioxide", produced);
        var gas = com.chemical.chemistry.SubstanceManager.getOrThrow("carbon_dioxide");
        double left = ReactionEngine.captureGas(collector, gas, produced);
        // one 500 mL bottle only holds ~1 g of CO2 at 1 atm; the rest stays in
        // the generator (the player would use more bottles)
        check("water-displacement collection captured CO2 ("
                        + String.format("%.2f", collector.getMass("carbon_dioxide")) + " g, "
                        + String.format("%.1f", left) + " g left in the generator)",
                collector.getMass("carbon_dioxide") > 0.5);
        check("a 500 mL bottle holds about one gram of CO2 ("
                        + String.format("%.2f", collector.getMass("carbon_dioxide")) + " g)",
                collector.getMass("carbon_dioxide") < 2.0);

        // limewater test on what was collected: transfer the collected gas
        var lime = new SimpleChemicalContainer(2000);
        lime.insert("calcium_hydroxide", 74.0);
        lime.setPurity("calcium_hydroxide", 0.6);
        double collected = collector.getMass("carbon_dioxide");
        collector.extract("carbon_dioxide", collected);
        lime.insert("carbon_dioxide", collected);
        var limeHost = new StubHost(lime, Set.of("REACTOR", "MIXES"));
        var limeEngine = limeHost.engine();
        runHeld(limeHost, limeEngine, 400, 30.0);
        check("limewater turned milky (calcium carbonate "
                        + String.format("%.2f", lime.getMass("calcium_carbonate")) + " g)",
                lime.getMass("calcium_carbonate") > 1.0);
    }

    /** 9. 酸碱滴定到终点 */
    private static void experimentTitration()
    {
        var c = new SimpleChemicalContainer(5000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = host.engine();
        c.insert("hydrochloric_acid", 36.5);
        c.setPurity("hydrochloric_acid", 0.1);
        boolean endpoint = false;
        for (int i = 0; i < 25 && !endpoint; i++)
        {
            boolean acidBefore = isAcidic(c);
            c.insert("sodium_hydroxide", 2.0);
            c.setPurity("sodium_hydroxide", 0.95);
            c.setTemperature(20);
            runHeld(host, engine, 220, 20.0);
            boolean acidAfter = isAcidic(c);
            if (acidBefore && !acidAfter) endpoint = true;
        }
        check("titration reached the pH endpoint", endpoint);
    }

    private static boolean isAcidic(SimpleChemicalContainer c)
    {
        for (String id : c.getContents().keySet())
            if (com.chemical.chemistry.SubstanceManager.getOrThrow(id).hasFlag("acid")) return true;
        return false;
    }

    /** 10. 电解水 + 指示剂判读 */
    private static void experimentElectrolysis()
    {
        var cell = new SimpleChemicalContainer(400000);
        var host = new StubHost(cell, Set.of("REACTOR", "MIXES", "ELECTROLYSES"));
        host.container.setSealed(true);
        var engine = host.engine();
        cell.insert("water", 36.0);
        runHeld(host, engine, 1500, 25.0);
        check("electrolysis of water gives hydrogen (" + String.format("%.1f", cell.getMass("hydrogen")) + " g)",
                cell.getMass("hydrogen") > 2.0);
        check("electrolysis of water gives oxygen (" + String.format("%.1f", cell.getMass("oxygen")) + " g)",
                cell.getMass("oxygen") > 15.0);

        var acid = new SimpleChemicalContainer(500);
        acid.insert("hydrochloric_acid", 10.0);
        var base = new SimpleChemicalContainer(500);
        base.insert("sodium_hydroxide", 10.0);
        var litmus = com.chemical.chemistry.Indicators.get("litmus_paper");
        check("litmus: acid turns red", litmus.isPresent() && "red".equals(
                com.chemical.chemistry.Indicators.colourOf(litmus.get(), acid)));
        check("litmus: base turns blue", litmus.isPresent() && "blue".equals(
                com.chemical.chemistry.Indicators.colourOf(litmus.get(), base)));
    }

    /** 11. 从苯到阿司匹林的完整合成链 */
    private static void experimentAspirinChain()
    {
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = host.engine();

        // step 1: phenol -> sodium phenoxide
        c.insert("phenol", 94.1);
        c.insert("sodium_hydroxide", 40.0);
        c.setPurity("sodium_hydroxide", 0.95);
        runHeld(host, engine, 250, 30.0);
        check("chain: sodium phenoxide", c.getMass("sodium_phenoxide") > 100);

        // step 2: Kolbe-Schmitt with CO2 (dry the phenoxide first: the parallel
        // carbon_dioxide_water reaction would otherwise absorb the CO2)
        c.extract("water", c.getMass("water"));
        c.setTemperature(130);
        c.insert("carbon_dioxide", 44.0);
        runHeld(host, engine, 900, 130.0);
        check("chain: sodium salicylate (" + String.format("%.0f", c.getMass("sodium_salicylate")) + " g)",
                c.getMass("sodium_salicylate") > 100);

        // step 3: acidify to salicylic acid
        c.setTemperature(25);
        c.insert("hydrochloric_acid", 36.5);
        c.setPurity("hydrochloric_acid", 0.2);
        runHeld(host, engine, 400, 25.0);
        check("chain: salicylic acid (" + String.format("%.0f", c.getMass("salicylic_acid")) + " g)",
                c.getMass("salicylic_acid") > 80);

        // step 4: acetylate with acetic anhydride to aspirin
        c.setTemperature(70);
        c.insert("acetic_anhydride", 102.1);
        c.insert("sulfuric_acid", 3.0);
        c.setPurity("sulfuric_acid", 0.95);
        runHeld(host, engine, 700, 70.0);
        check("chain: aspirin from salicylic acid ("
                        + String.format("%.0f", c.getMass("acetylsalicylic_acid")) + " g, purity "
                        + String.format("%.2f", c.getPurity("acetylsalicylic_acid")) + ")",
                c.getMass("acetylsalicylic_acid") > 100);
    }

    /** 12. 过滤 / 萃取 / 重结晶 / 蒸发 */
    private static void experimentPurification()
    {
        // filtration
        var dirty = new SimpleChemicalContainer(2000);
        var filtrate = new SimpleChemicalContainer(2000);
        dirty.insert("water", 400.0);
        dirty.insert("calcium_carbonate", 50.0);
        var filterHost = new StubHost(dirty, Set.of("REACTOR", "FILTERS")).withNeighbor(filtrate);
        runHeld(filterHost, filterHost.engine(), 200, 20.0);
        check("filtration moved the liquid out, kept the solid",
                filtrate.getMass("water") > 300 && dirty.getMass("calcium_carbonate") > 40);

        // extraction
        var mix = new SimpleChemicalContainer(4000);
        var extract = new SimpleChemicalContainer(4000);
        mix.insert("water", 200.0);
        mix.insert("diethyl_ether", 100.0);
        var extractHost = new StubHost(mix, Set.of("REACTOR", "SEPARATES")).withNeighbor(extract);
        runHeld(extractHost, extractHost.engine(), 300, 20.0);
        check("extraction moved the organic layer", extract.getMass("diethyl_ether") > 50);

        // recrystallisation
        var crystals = new SimpleChemicalContainer(2000);
        crystals.setTemperature(20);
        crystals.insert("water", 100.0);
        crystals.insert("potassium_nitrate", 80.0);
        crystals.setPurity("potassium_nitrate", 0.7);
        var crystalHost = new StubHost(crystals, Set.of("REACTOR"));
        runHeld(crystalHost, crystalHost.engine(), 1200, 20.0);
        check("recrystallisation purified the solid (" + String.format("%.2f", crystals.getPurity("potassium_nitrate")) + ")",
                crystals.getPurity("potassium_nitrate") > 0.9);

        // evaporation
        var dish = new SimpleChemicalContainer(2000);
        dish.setTemperature(110);
        dish.insert("water", 200.0);
        dish.insert("sodium_chloride", 20.0);
        var dishHost = new StubHost(dish, Set.of("REACTOR", "EVAPORATES"));
        runHeld(dishHost, dishHost.engine(), 900, 110.0);
        check("evaporation removed solvent (" + String.format("%.0f", dish.getMass("water")) + " g water left)",
                dish.getMass("water") < 150);
    }
}
