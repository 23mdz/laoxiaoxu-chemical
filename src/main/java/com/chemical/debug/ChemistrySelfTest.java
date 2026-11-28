package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.ReactionEngine;

import java.util.Set;

/**
 * Headless chemistry scenarios: purity gating, passivation, azeotropic
 * distillation and precipitation, executed without a world.
 */
public final class ChemistrySelfTest
{
    private ChemistrySelfTest()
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
        ChemicalMod.LOGGER.info("=== Chemical chemistry self-test ===");
        reactorBasics();
        passivation();
        azeotropeDistillation();
        precipitation();
        fumingNitricAndSoap();
        dilutionSafety();
        gasDisplacement();
        concentrationSelection();
        organicRoundThree();
        recrystallisation();
        fractionalDistillation();
        roundFiveReactions();
        dissolutionCrystallisation();
        roundSevenReactions();
        roundTenReactions();
        pipeBranching();
        placementPriority();
        machineSettings();
        phMeasurement();
        energyBalance();
        kineticsAndEquilibrium();
        sideReactions();
        conditionGates();
        visualEffects();
        condenserEfficiency();
        receiverOverflow();
        compressorBoost();
        genericEngineP0();
        odeMigrationChecks();
        solverDepth();
        serialReactions();
        solventSystem();
        compatMapping();
        pressureSafety();
        titrationEndpoint();
        dataReload();
        metalActivity();
        electrolysisAndIndicators();
        roundThirteenReactions();
        roundFourteenReactions();
        roundFifteenReactions();
        roundSixteenReactions();
        legacyNbtTolerance();
        tooltipTolerance();
        equipmentDisplay();
        attachmentModelCoverage();
        engineBenchmark();
        ChemicalMod.LOGGER.info("=== chemistry self-test done, {} failure(s) ===", FAILURES);
        return FAILURES;
    }

    /**
     * Every apparatus that can be mounted must have a 3D model family, so new
     * attachable equipment can never silently fall back to nothing. The client
     * render-side check additionally emits the geometry (see
     * ClientRenderSelfTest, run from the client verify step).
     */
    private static void attachmentModelCoverage()
    {
        int attachable = 0;
        var missing = new java.util.ArrayList<String>();
        for (var type : com.chemical.apparatus.ApparatusRegistry.all())
        {
            if (!type.hasFlag("ATTACH")) continue;
            attachable++;
            if (!com.chemical.apparatus.AttachmentShape.hasModel(type.shape()))
                missing.add(type.id() + ":" + type.shape());
        }
        check("all mountable apparatus have a 3D model family (" + attachable + " items, "
                + com.chemical.apparatus.AttachmentShape.modelCount() + " families)", missing.isEmpty());
        if (!missing.isEmpty())
            ChemicalMod.LOGGER.error("[FAIL] attachments without a model: {}", missing);
    }

    /** 安装的器材必须显示出来：物品提示列出器材，方块更新包带上器材列表。 */
    private static void equipmentDisplay()
    {
        var item = com.chemical.ChemicalRegistries.apparatusItem("beaker");
        if (item == null)
        {
            check("beaker item is registered", false);
            return;
        }
        var stack = new net.minecraft.world.item.ItemStack(item);
        var containerTag = new net.minecraft.nbt.CompoundTag();
        containerTag.putInt("capacity", 500);
        stack.getOrCreateTag().put("container", containerTag);
        var plainTooltip = new java.util.ArrayList<net.minecraft.network.chat.Component>();
        com.chemical.util.ContainerItemBehavior.appendHoverText(
                stack, com.chemical.apparatus.ApparatusRegistry.getOrFallback("beaker"), plainTooltip);

        var attached = new net.minecraft.nbt.ListTag();
        attached.add(net.minecraft.nbt.StringTag.valueOf("condenser"));
        attached.add(net.minecraft.nbt.StringTag.valueOf("funnel"));
        stack.getOrCreateTag().put("attachments", attached);
        var attachedTooltip = new java.util.ArrayList<net.minecraft.network.chat.Component>();
        com.chemical.util.ContainerItemBehavior.appendHoverText(
                stack, com.chemical.apparatus.ApparatusRegistry.getOrFallback("beaker"), attachedTooltip);
        check("item tooltip lists attached equipment (+"
                        + (attachedTooltip.size() - plainTooltip.size()) + " line)",
                attachedTooltip.size() > plainTooltip.size());

        // the client must receive the attachment list with the block update
        var block = com.chemical.ChemicalRegistries.VESSEL_BLOCKS.get("beaker");
        check("beaker block registered", block != null && block.isPresent());
        if (block == null || !block.isPresent()) return;
        var be = new com.chemical.blockentity.VesselBlockEntity(
                net.minecraft.core.BlockPos.ZERO, block.get().defaultBlockState());
        be.addAttachment("condenser");
        var updateTag = be.getUpdateTag();
        var list = updateTag.getList("attachments", net.minecraft.nbt.Tag.TAG_STRING);
        check("block update carries the equipment list (" + list.size() + " entries)", list.size() == 1);
        check("a beaker offers at least one neck", be.ports() >= 1);
    }

    /**
     * Regression for the creative-inventory crash: an item whose NBT holds an
     * unknown / generated substance id must render its tooltip without throwing.
     */
    private static void tooltipTolerance()
    {
        var item = com.chemical.ChemicalRegistries.apparatusItem("beaker");
        check("beaker item is registered", item != null);
        if (item == null) return;

        for (String unknownId : new String[]{"generated_kho3", "removed_by_datapack"})
        {
            var stack = new net.minecraft.world.item.ItemStack(item);
            var containerTag = new net.minecraft.nbt.CompoundTag();
            containerTag.putInt("capacity", 500);
            var list = new net.minecraft.nbt.ListTag();
            var entry = new net.minecraft.nbt.CompoundTag();
            entry.putString("id", unknownId);
            entry.putDouble("mass", 50.0);
            entry.putDouble("purity", 0.9);
            list.add(entry);
            containerTag.put("contents", list);
            stack.getOrCreateTag().put("container", containerTag);

            var tooltip = new java.util.ArrayList<net.minecraft.network.chat.Component>();
            var type = com.chemical.apparatus.ApparatusRegistry.getOrFallback("beaker");
            try
            {
                com.chemical.util.ContainerItemBehavior.appendHoverText(stack, type, tooltip);
                check("tooltip renders for unknown substance '" + unknownId + "'",
                        !tooltip.isEmpty());
            }
            catch (RuntimeException e)
            {
                ChemicalMod.LOGGER.error("[FAIL] tooltip threw for " + unknownId, e);
                FAILURES++;
            }
        }

        // a guessed formula must become a real registry entry (was the crash cause)
        var guessed = com.chemical.chemistry.SubstanceManager.getOrGuess("KHO3");
        check("guessed substance becomes known (id " + guessed.id() + ")",
                com.chemical.chemistry.SubstanceManager.get(guessed.id()).isPresent());
        check("guessed substance keeps its formula", "KHO3".equals(guessed.formula()));
    }

    /**
     * Old worlds / removed data-pack substances: an unknown id in NBT must not
     * throw while measuring, transferring or ticking the vessel.
     */
    private static void legacyNbtTolerance()
    {
        var tag = new net.minecraft.nbt.CompoundTag();
        tag.putInt("capacity", 1000);
        var list = new net.minecraft.nbt.ListTag();
        var entry = new net.minecraft.nbt.CompoundTag();
        entry.putString("id", "substance_removed_by_a_datapack");
        entry.putDouble("mass", 100.0);
        entry.putDouble("purity", 1.0);
        list.add(entry);
        tag.put("contents", list);

        SimpleChemicalContainer container = null;
        check("legacy NBT loads without throwing", (container = SimpleChemicalContainer.fromNbt(tag, 1000)) != null);
        if (container == null) return;
        try
        {
            double volume = container.getTotalVolume();
            double perGram = container.getVolume("substance_removed_by_a_datapack");
            check("legacy container reports a volume (" + String.format("%.1f", volume) + " mL)",
                    volume > 0 && perGram > 0);
            var host = new StubHost(container, Set.of("REACTOR", "MIXES"));
            var engine = engine(host);
            for (int i = 0; i < 200; i++) engine.tick();
            check("legacy container ticks without throwing", true);
            check("placeholder substance has no chemistry flags",
                    com.chemical.chemistry.SubstanceManager
                            .getOrFallback("substance_removed_by_a_datapack").hasFlag("placeholder"));
        }
        catch (RuntimeException e)
        {
            ChemicalMod.LOGGER.error("[FAIL] legacy container threw", e);
            FAILURES++;
        }
    }

    /** 反应引擎性能冒烟测试：空闲容器 20k tick 应远低于一秒量级。 */
    private static void engineBenchmark()
    {
        var c = new SimpleChemicalContainer(1000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        c.insert("water", 500.0);
        for (int i = 0; i < 3000; i++) engine.tick(); // warm up the JIT
        double best = Double.MAX_VALUE;
        for (int round = 0; round < 3; round++)
        {
            long start = System.nanoTime();
            for (int i = 0; i < 20000; i++) engine.tick();
            best = Math.min(best, (System.nanoTime() - start) / 1_000_000.0);
        }
        ChemicalMod.LOGGER.info("[PERF] idle vessel: 20000 ticks in {} ms ({} us/tick)",
                String.format("%.1f", best), String.format("%.1f", best * 1000.0 / 20000));
        check("idle engine stays under 50 ms per 1000 ticks (" + String.format("%.1f", best) + " ms)",
                best < 1000);

        // busy vessel: contents that keep re-matching
        var c2 = new SimpleChemicalContainer(4000);
        var host2 = new StubHost(c2, Set.of("REACTOR"));
        var engine2 = engine(host2);
        c2.setTemperature(60);
        c2.insert("benzene", 78.0);
        c2.insert("nitric_acid", 63.0);
        c2.setPurity("nitric_acid", 0.3);
        c2.insert("sulfuric_acid", 10.0);
        c2.setPurity("sulfuric_acid", 0.95);
        for (int i = 0; i < 2000; i++) engine2.tick(); // warm up
        double best2 = Double.MAX_VALUE;
        for (int round = 0; round < 3; round++)
        {
            long start = System.nanoTime();
            for (int i = 0; i < 20000; i++) engine2.tick();
            best2 = Math.min(best2, (System.nanoTime() - start) / 1_000_000.0);
        }
        ChemicalMod.LOGGER.info("[PERF] 125-reaction vessel: 20000 ticks in {} ms",
                String.format("%.1f", best2));
        check("reaction scan stays under 50 ms per 1000 ticks (" + String.format("%.1f", best2) + " ms)",
                best2 < 1000);
    }

    /** 阿司匹林、苯酚酯化、氯苯水解、酰胺脱水 */
    private static void roundSixteenReactions()
    {
        // salicylic acid + acetic anhydride -> aspirin
        var c = new SimpleChemicalContainer(4000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = engine(host);
        c.setTemperature(70);
        c.insert("salicylic_acid", 138.1);
        c.insert("acetic_anhydride", 102.1);
        c.insert("sulfuric_acid", 3.0);
        c.setPurity("sulfuric_acid", 0.95);
        engine.tick();
        check("aspirin synthesis matches", "aspirin_synthesis".equals(engine.getActiveReaction()));
        for (int i = 0; i < 650; i++) engine.tick();
        check("aspirin produced (" + String.format("%.2f", c.getPurity("acetylsalicylic_acid")) + ")",
                c.getMass("acetylsalicylic_acid") > 150);

        var c2 = new SimpleChemicalContainer(4000);
        var host2 = new StubHost(c2, Set.of("REACTOR"));
        var engine2 = engine(host2);
        c2.setTemperature(110);
        c2.insert("phenol", 94.1);
        c2.insert("acetic_acid", 60.1);
        c2.insert("sulfuric_acid", 3.0);
        c2.setPurity("sulfuric_acid", 0.95);
        for (int i = 0; i < 750; i++) engine2.tick();
        check("phenyl acetate formed", c2.getMass("phenyl_acetate") > 100);

        var c3 = new SimpleChemicalContainer(4000);
        var host3 = new StubHost(c3, Set.of("REACTOR"));
        var engine3 = engine(host3);
        c3.setTemperature(330);
        c3.insert("chlorobenzene", 112.6);
        c3.insert("sodium_hydroxide", 40.0);
        for (int i = 0; i < 950; i++) engine3.tick();
        check("chlorobenzene hydrolysed to phenol", c3.getMass("phenol") > 80);

        var c4 = new SimpleChemicalContainer(4000);
        var host4 = new StubHost(c4, Set.of("REACTOR"));
        var engine4 = engine(host4);
        c4.setTemperature(230);
        c4.insert("acetamide", 59.1);
        c4.insert("sulfuric_acid", 5.0);
        c4.setPurity("sulfuric_acid", 0.95);
        for (int i = 0; i < 650; i++) engine4.tick();
        check("acetonitrile formed by amide dehydration", c4.getMass("acetonitrile") > 30);
    }

    /** 酯的氨解、乙烯加溴、羟醛缩合、异丙醇氧化、受热分解规则 */
    private static void roundFifteenReactions()
    {
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        c.insert("ethyl_acetate", 88.1);
        c.insert("ammonia", 17.0);
        for (int i = 0; i < 450; i++) engine.tick();
        check("ammonolysis gives acetamide", c.getMass("acetamide") > 50);

        var c2 = new SimpleChemicalContainer(400000);
        var host2 = new StubHost(c2, Set.of("REACTOR"));
        var engine2 = engine(host2);
        c2.insert("ethene", 28.1);
        c2.insert("bromine", 159.8);
        for (int i = 0; i < 250; i++) engine2.tick();
        check("ethene adds bromine", c2.getMass("dibromoethane") > 150);

        var c3 = new SimpleChemicalContainer(4000);
        var host3 = new StubHost(c3, Set.of("REACTOR"));
        var engine3 = engine(host3);
        c3.setTemperature(90);
        c3.insert("acetaldehyde", 88.1);
        c3.insert("sodium_hydroxide", 4.0);
        c3.setPurity("sodium_hydroxide", 0.95);
        for (int i = 0; i < 650; i++) engine3.tick();
        check("aldol condensation gives crotonaldehyde", c3.getMass("crotonaldehyde") > 50);

        var c4 = new SimpleChemicalContainer(400000);
        var host4 = new StubHost(c4, Set.of("REACTOR"));
        var engine4 = engine(host4);
        c4.setSealed(true);
        c4.setTemperature(260);
        c4.insert("isopropanol", 60.1);
        c4.insert("oxygen", 16.0);
        c4.insert("copper", 1.0);
        for (int i = 0; i < 550; i++) engine4.tick();
        check("isopropanol oxidised to acetone", c4.getMass("acetone") > 45);

        // thermal decomposition: nitric acid breaks down above 90 C
        var c5 = new SimpleChemicalContainer(400000);
        var host5 = new StubHost(c5, Set.of("REACTOR"));
        var engine5 = engine(host5);
        c5.setSealed(true);
        c5.setTemperature(120);
        c5.insert("nitric_acid", 252.0);
        c5.setPurity("nitric_acid", 0.7);
        for (int i = 0; i < 100; i++) engine5.tick();
        check("hot nitric acid decomposes into NO2 (" + String.format("%.0f", c5.getMass("nitrogen_dioxide")) + " g)",
                c5.getMass("nitrogen_dioxide") > 100 && c5.getMass("nitric_acid") < 60);

        // below the threshold nothing decomposes
        var c6 = new SimpleChemicalContainer(400000);
        var host6 = new StubHost(c6, Set.of("REACTOR"));
        var engine6 = engine(host6);
        c6.setTemperature(60);
        c6.insert("nitric_acid", 252.0);
        c6.setPurity("nitric_acid", 0.7);
        for (int i = 0; i < 100; i++) engine6.tick();
        check("cold nitric acid is stable", c6.getMass("nitric_acid") > 250);
    }

    /** 沉淀反应与溶解度规则、聚乙烯 */
    private static void roundFourteenReactions()
    {
        var c = new SimpleChemicalContainer(4000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        c.insert("barium_chloride", 208.2);
        c.insert("sodium_sulfate", 142.0);
        for (int i = 0; i < 350; i++) engine.tick();
        check("barium sulfate precipitated", c.getMass("barium_sulfate") > 200);
        check("BaSO4 is flagged insoluble by the rules",
                com.chemical.chemistry.SolubilityRules.isInsoluble("barium_sulfate"));

        var c2 = new SimpleChemicalContainer(4000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.insert("lead_nitrate", 331.2);
        c2.insert("potassium_iodide", 332.0);
        for (int i = 0; i < 350; i++) engine2.tick();
        check("golden lead iodide precipitated", c2.getMass("lead_iodide") > 400);

        var c3 = new SimpleChemicalContainer(4000);
        var host3 = new StubHost(c3, Set.of("REACTOR", "MIXES"));
        var engine3 = engine(host3);
        c3.insert("copper_sulfate", 159.6);
        c3.insert("sodium_hydroxide", 80.0);
        for (int i = 0; i < 350; i++) engine3.tick();
        check("copper hydroxide precipitated", c3.getMass("copper_hydroxide") > 80);
        check("sodium sulfate stays soluble",
                !com.chemical.chemistry.SolubilityRules.isInsoluble("sodium_sulfate"));

        // polyethylene from ethene
        var c4 = new SimpleChemicalContainer(400000);
        var host4 = new StubHost(c4, Set.of("REACTOR"));
        var engine4 = engine(host4);
        c4.setTemperature(200);
        c4.insert("ethene", 28.1);
        c4.setPurity("ethene", 0.95);
        c4.insert("iron_trichloride", 1.0);
        for (int i = 0; i < 750; i++) engine4.tick();
        check("polyethylene formed", c4.getMass("polyethylene") > 20);
    }

    /** 氯化氢合成、漂白液、热分解、电解精炼铜 */
    private static void roundThirteenReactions()
    {
        // H2 + Cl2 -> 2 HCl
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = engine(host);
        c.setSealed(true);
        c.setTemperature(260);
        c.insert("hydrogen", 2.0);
        c.insert("chlorine", 71.0);
        for (int i = 0; i < 350; i++) engine.tick();
        check("hydrogen chloride synthesised", c.getMass("hydrogen_chloride") > 60);

        // cold dilute alkali + chlorine -> bleach
        var c2 = new SimpleChemicalContainer(400000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setTemperature(25);
        c2.insert("chlorine", 71.0);
        c2.insert("sodium_hydroxide", 80.0);
        engine2.tick();
        check("bleach formation matches", "bleach_formation".equals(engine2.getActiveReaction()));
        for (int i = 0; i < 350; i++) engine2.tick();
        check("sodium hypochlorite formed", c2.getMass("sodium_hypochlorite") > 60);

        // baking soda decomposes when heated
        var c3 = new SimpleChemicalContainer(400000);
        var host3 = new StubHost(c3, Set.of("REACTOR"));
        var engine3 = engine(host3);
        c3.setSealed(true);
        c3.setTemperature(150);
        c3.insert("sodium_bicarbonate", 168.0);
        engine3.tick();
        check("baking soda decomposition matches",
                "sodium_bicarbonate_decomposition".equals(engine3.getActiveReaction()));
        for (int i = 0; i < 450; i++) engine3.tick();
        check("sodium carbonate left behind", c3.getMass("sodium_carbonate") > 90);

        // hydrogen peroxide decomposes
        var c4 = new SimpleChemicalContainer(400000);
        var host4 = new StubHost(c4, Set.of("REACTOR"));
        var engine4 = engine(host4);
        c4.setSealed(true);
        c4.setTemperature(70);
        c4.insert("hydrogen_peroxide", 68.0);
        for (int i = 0; i < 350; i++) engine4.tick();
        check("peroxide decomposes into water and oxygen",
                c4.getMass("water") > 30 && c4.getMass("oxygen") > 25);

        // electrolytic refining of copper
        var c5 = new SimpleChemicalContainer(4000);
        var host5 = new StubHost(c5, Set.of("REACTOR", "ELECTROLYSES"));
        var engine5 = engine(host5);
        c5.insert("copper", 100.0);
        c5.setPurity("copper", 0.7);
        c5.insert("copper_sulfate", 100.0);
        engine5.tick();
        check("copper refining matches", "copper_refining".equals(engine5.getActiveReaction()));
        for (int i = 0; i < 1300; i++) engine5.tick();
        check("copper refined to " + String.format("%.2f", c5.getPurity("copper")),
                c5.getPurity("copper") > 0.95);
    }

    /** 电解（需电极槽）与酸碱指示剂显色 */
    private static void electrolysisAndIndicators()
    {
        // water electrolysis needs an ELECTROLYSES vessel
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR", "ELECTROLYSES"));
        host.container.setSealed(true);
        var engine = engine(host);
        c.insert("water", 36.0);
        engine.tick();
        check("water electrolysis matches in an electrolysis cell",
                "water_electrolysis".equals(engine.getActiveReaction()));
        for (int i = 0; i < 550; i++) engine.tick();
        check("electrolysis gives hydrogen and oxygen",
                c.getMass("hydrogen") > 3 && c.getMass("oxygen") > 25);

        // without the cell flag nothing happens
        var c2 = new SimpleChemicalContainer(400000);
        var host2 = new StubHost(c2, Set.of("REACTOR"));
        var engine2 = engine(host2);
        c2.insert("water", 36.0);
        engine2.tick();
        check("plain reactor does not electrolyse water", engine2.getActiveReaction() == null);

        // molten salt electrolysis needs 800 C
        var c3 = new SimpleChemicalContainer(400000);
        var host3 = new StubHost(c3, Set.of("REACTOR", "ELECTROLYSES"));
        c3.setSealed(true);
        var engine3 = engine(host3);
        c3.insert("sodium_chloride", 117.0);
        c3.setTemperature(900);
        engine3.tick();
        check("molten salt electrolysis matches",
                "molten_salt_electrolysis".equals(engine3.getActiveReaction()));

        // indicators: phenolphthalein is colourless in acid, pink in base
        var acid = new SimpleChemicalContainer(500);
        acid.insert("hydrochloric_acid", 10);
        var base = new SimpleChemicalContainer(500);
        base.insert("sodium_hydroxide", 10);
        var neutral = new SimpleChemicalContainer(500);
        neutral.insert("water", 100);
        var ph = com.chemical.chemistry.Indicators.get("phenolphthalein");
        check("indicator data loaded", ph.isPresent());
        if (ph.isPresent())
        {
            check("phenolphthalein: acid stays colourless",
                    "colorless".equals(com.chemical.chemistry.Indicators.colourOf(ph.get(), acid)));
            check("phenolphthalein: base turns pink",
                    "pink".equals(com.chemical.chemistry.Indicators.colourOf(ph.get(), base)));
            check("phenolphthalein: neutral is colourless",
                    "colorless".equals(com.chemical.chemistry.Indicators.colourOf(ph.get(), neutral)));
        }
        var mo = com.chemical.chemistry.Indicators.get("methyl_orange");
        check("methyl orange: acid turns red", mo.isPresent() && "red".equals(
                com.chemical.chemistry.Indicators.colourOf(mo.get(), acid)));
        var litmus = com.chemical.chemistry.Indicators.get("litmus_paper");
        check("litmus: base turns blue", litmus.isPresent() && "blue".equals(
                com.chemical.chemistry.Indicators.colourOf(litmus.get(), base)));
    }

    /** 金属活动性：活泼金属置换不活泼金属，反过来不反应 */
    private static void metalActivity()
    {
        var c = new SimpleChemicalContainer(4000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        c.insert("copper", 63.5);
        c.insert("silver_nitrate", 339.8);
        engine.tick();
        check("copper displaces silver from silver nitrate",
                "copper_silver_nitrate".equals(engine.getActiveReaction()));

        var c2 = new SimpleChemicalContainer(4000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.insert("silver", 215.8);
        c2.insert("copper_sulfate", 159.6);
        engine2.tick();
        check("silver cannot displace copper (inactive pair does nothing)",
                engine2.getActiveReaction() == null);

        var c3 = new SimpleChemicalContainer(4000);
        var host3 = new StubHost(c3, Set.of("REACTOR", "MIXES"));
        var engine3 = engine(host3);
        c3.insert("aluminium", 54.0);
        c3.insert("copper_sulfate", 479.0);
        engine3.tick();
        check("aluminium displaces copper", "aluminium_copper_sulfate".equals(engine3.getActiveReaction()));
    }

    /**
     * Create-style plumbing: a pipe connects per face, so a junction with four
     * branches keeps the other three when one neighbour is removed.
     */
    private static void pipeBranching()
    {
        var pipeItem = com.chemical.ChemicalRegistries.BLOCK_APPARATUS_ITEMS.get("connecting_tube");
        check("connecting tube block item is registered", pipeItem != null && pipeItem.isPresent());
        if (pipeItem == null || !pipeItem.isPresent()) return;
        if (!(pipeItem.get() instanceof net.minecraft.world.item.BlockItem blockItem))
        {
            check("connecting tube is a block item", false);
            return;
        }
        var pipeState = blockItem.getBlock().defaultBlockState();
        var vessel = com.chemical.ChemicalRegistries.VESSEL_BLOCKS.get("beaker");
        var pump = com.chemical.ChemicalRegistries.PUMP_BLOCKS.isEmpty()
                ? null : com.chemical.ChemicalRegistries.PUMP_BLOCKS.get(0);
        check("pipe connects to another pipe",
                com.chemical.block.PipeBlock.canConnectTo(pipeState));
        check("pipe connects to a vessel",
                vessel != null && vessel.isPresent()
                        && com.chemical.block.PipeBlock.canConnectTo(vessel.get().defaultBlockState()));
        check("pipe connects to a pump",
                pump != null && pump.isPresent()
                        && com.chemical.block.PipeBlock.canConnectTo(pump.get().defaultBlockState()));
        check("pipe does not connect to air",
                !com.chemical.block.PipeBlock.canConnectTo(
                        net.minecraft.world.level.block.Blocks.AIR.defaultBlockState()));
    }

    /**
     * Placement priority: interactive blocks must not swallow right clicks
     * while the player holds a block item (pipe, vessel, ...), otherwise new
     * parts can never be attached next to them.
     */
    private static void placementPriority()
    {
        var pipeItem = com.chemical.ChemicalRegistries.BLOCK_APPARATUS_ITEMS.get("connecting_tube");
        var vesselItem = com.chemical.ChemicalRegistries.apparatusItem("beaker");
        check("pipe and vessel items are block items",
                pipeItem != null && pipeItem.isPresent() && vesselItem != null);

        if (pipeItem != null && pipeItem.isPresent())
        {
            var stack = new net.minecraft.world.item.ItemStack(pipeItem.get());
            check("pump yields to a held pipe", !com.chemical.block.PumpBlock.shouldToggle(stack));
            check("dispenser yields to a held pipe", !com.chemical.block.FormulaBlock.shouldOpen(stack));
            check("vessel yields to a held pipe",
                    com.chemical.interaction.VesselInteractions.yieldsToPlacement(stack, null));
        }
        check("pump toggles with a bare hand",
                com.chemical.block.PumpBlock.shouldToggle(net.minecraft.world.item.ItemStack.EMPTY));
        check("dispenser opens with a bare hand",
                com.chemical.block.FormulaBlock.shouldOpen(net.minecraft.world.item.ItemStack.EMPTY));

        if (vesselItem != null)
        {
            var vesselStack = new net.minecraft.world.item.ItemStack(vesselItem);
            var capability = vesselStack.getCapability(
                    com.chemical.container.ChemicalContainerCapability.CAPABILITY).orElse(null);
            check("empty vessel item yields to placement",
                    com.chemical.interaction.VesselInteractions.yieldsToPlacement(vesselStack, capability));
        }
    }

    /** 电加热套 / 磁搅拌电加热套的设置与钳位。 */
    private static void machineSettings()
    {
        var mantleItem = com.chemical.ChemicalRegistries.BLOCK_APPARATUS_ITEMS.get("heating_mantle");
        var stirrerItem = com.chemical.ChemicalRegistries.BLOCK_APPARATUS_ITEMS.get("magnetic_stirrer");
        check("mantle and stirrer blocks are registered",
                mantleItem != null && mantleItem.isPresent() && stirrerItem != null && stirrerItem.isPresent());
        if (mantleItem == null || !mantleItem.isPresent() || stirrerItem == null || !stirrerItem.isPresent())
            return;

        var mantleBlock = ((net.minecraft.world.item.BlockItem) mantleItem.get()).getBlock();
        var stirrerBlock = ((net.minecraft.world.item.BlockItem) stirrerItem.get()).getBlock();
        var mantle = new com.chemical.blockentity.MachineSettingsBlockEntity(
                net.minecraft.core.BlockPos.ZERO, mantleBlock.defaultBlockState());
        var stirrer = new com.chemical.blockentity.MachineSettingsBlockEntity(
                net.minecraft.core.BlockPos.ZERO, stirrerBlock.defaultBlockState());

        check("mantle defaults to 250 C and no stirring (" + mantle.getTargetTemperature() + ")",
                Math.abs(mantle.getTargetTemperature() - 250.0) < 1e-6 && mantle.getRpm() == 0);
        check("stirring hotplate defaults to 120 C and 300 RPM ("
                        + stirrer.getTargetTemperature() + " C, " + stirrer.getRpm() + ")",
                Math.abs(stirrer.getTargetTemperature() - 120.0) < 1e-6 && stirrer.getRpm() == 300);

        mantle.setTargetTemperature(999);
        check("temperature clamps at 400 C", Math.abs(mantle.getTargetTemperature() - 400.0) < 1e-6);
        mantle.setTargetTemperature(-50);
        check("temperature clamps at 20 C", Math.abs(mantle.getTargetTemperature() - 20.0) < 1e-6);
        mantle.setTargetTemperature(20);
        check("20 C means not heating", !mantle.isHeating());
        mantle.setTargetTemperature(180);
        check("180 C means heating", mantle.isHeating());

        stirrer.setRpm(5000);
        check("RPM clamps at 1200", stirrer.getRpm() == 1200);
        stirrer.setRpm(-10);
        check("negative RPM clamps to 0", stirrer.getRpm() == 0 && !stirrer.isStirring());
        stirrer.setRpm(450);
        check("positive RPM means stirring", stirrer.isStirring());

        var tag = mantle.serializeNBT();
        var copy = new com.chemical.blockentity.MachineSettingsBlockEntity(
                net.minecraft.core.BlockPos.ZERO, mantleBlock.defaultBlockState());
        copy.load(tag);
        check("machine settings survive NBT roundtrip ("
                        + copy.getTargetTemperature() + " C)", Math.abs(copy.getTargetTemperature() - 180.0) < 1e-6);
    }

    /** 数值 pH：强酸/强碱/弱酸/非水体系。 */
    private static void phMeasurement()
    {
        java.util.function.Function<IChemicalContainer, java.util.OptionalDouble> ph =
                com.chemical.chemistry.PhCalculator::estimate;
        check("acidity data loaded", !com.chemical.chemistry.AcidityRegistry.isEmpty());

        // 0.1 M HCl in ~1 L water -> pH ~ 1
        var c1 = new SimpleChemicalContainer(2000);
        c1.insert("water", 1000.0);
        c1.insert("hydrochloric_acid", 3.65);
        var p1 = ph.apply(c1);
        check("0.1 M HCl is strongly acidic (pH " + fmt(p1) + ")", p1.isPresent() && Math.abs(p1.getAsDouble() - 1.0) < 0.2);

        // 0.1 M NaOH -> pH ~ 13
        var c2 = new SimpleChemicalContainer(2000);
        c2.insert("water", 1000.0);
        c2.insert("sodium_hydroxide", 4.0);
        var p2 = ph.apply(c2);
        check("0.1 M NaOH is strongly basic (pH " + fmt(p2) + ")", p2.isPresent() && Math.abs(p2.getAsDouble() - 13.0) < 0.3);

        // 0.1 M acetic -> pH ~ 2.9 (Henderson-Hasselbalch)
        var c3 = new SimpleChemicalContainer(2000);
        c3.insert("water", 1000.0);
        c3.insert("acetic_acid", 6.0);
        var p3 = ph.apply(c3);
        check("0.1 M acetic is weakly acidic (pH " + fmt(p3) + ")", p3.isPresent() && Math.abs(p3.getAsDouble() - 2.9) < 0.2);

        // pure water -> 7
        var c4 = new SimpleChemicalContainer(1000);
        c4.insert("water", 100.0);
        var p4 = ph.apply(c4);
        check("pure water is neutral (pH " + fmt(p4) + ")", p4.isPresent() && Math.abs(p4.getAsDouble() - 7.0) < 0.01);

        // no water -> undefined
        var c5 = new SimpleChemicalContainer(1000);
        c5.insert("acetic_acid", 60.0);
        check("non-aqueous system has no pH", ph.apply(c5).isEmpty());

        // concentrated acid is more acidic than dilute
        var c6 = new SimpleChemicalContainer(2000);
        c6.insert("water", 100.0);
        c6.insert("hydrochloric_acid", 36.5);
        var p6 = ph.apply(c6);
        check("concentrated acid has lower pH (" + fmt(p6) + ")", p6.isPresent() && p6.getAsDouble() < p1.getAsDouble());
    }

    private static String fmt(java.util.OptionalDouble value)
    {
        return value.isPresent() ? String.format("%.2f", value.getAsDouble()) : "n/a";
    }

    /** 能量平衡：反应焓 + 比热容 → 温度变化（旧 exotherm 仍作回退）。 */
    private static void energyBalance()
    {
        var liq = com.chemical.api.SubstanceState.LIQUID;
        var sol = com.chemical.api.SubstanceState.SOLID;
        var gas = com.chemical.api.SubstanceState.GAS;
        check("water specific heat is 4.18 J/g/K", Math.abs(com.chemical.chemistry.ThermoRegistry.specificHeat("water", liq) - 4.18) < 1e-3);
        check("solid default is 0.9 J/g/K", Math.abs(com.chemical.chemistry.ThermoRegistry.specificHeat("iron", sol) - 0.9) < 1e-3);
        check("gas default is 1.0 J/g/K", Math.abs(com.chemical.chemistry.ThermoRegistry.specificHeat("chlorine", gas) - 1.0) < 1e-3);

        var water = new SimpleChemicalContainer(1000);
        water.insert("water", 1000.0);
        check("heat capacity of 1 kg water is ~4180 J/K",
                Math.abs(com.chemical.chemistry.EnergyBalance.heatCapacity(water) - 4180.0) < 20.0);

        // dilute neutralisation: HCl + NaOH in 1 L water -> +13.7 C
        var neutral = new SimpleChemicalContainer(2000);
        neutral.setTemperature(20);
        neutral.insert("water", 1000.0);
        neutral.insert("hydrochloric_acid", 36.5);
        neutral.insert("sodium_hydroxide", 40.0);
        var host = new StubHost(neutral, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        for (int i = 0; i < 300; i++) engine.tick();
        check("dilute neutralisation rises ~14 C (actual " + String.format("%.1f", neutral.getTemperature()) + ")",
                neutral.getTemperature() > 30 && neutral.getTemperature() < 40);

        // methane combustion is strongly exothermic -> clamped to a high value
        var flame = new SimpleChemicalContainer(400000);
        flame.setSealed(true);
        flame.setTemperature(400);
        flame.insert("methane", 16.0);
        flame.insert("oxygen", 64.0);
        var host2 = new StubHost(flame, Set.of("REACTOR"));
        var engine2 = engine(host2);
        for (int i = 0; i < 300; i++) engine2.tick();
        check("methane combustion releases a large amount of heat (" + String.format("%.0f", flame.getTemperature()) + " C)",
                flame.getTemperature() > 500);

        // legacy exotherm fallback still works (lime slaking has no enthalpy)
        var slake = new SimpleChemicalContainer(2000);
        slake.setTemperature(20);
        slake.insert("calcium_oxide", 56.1);
        slake.insert("water", 18.0);
        var host3 = new StubHost(slake, Set.of("REACTOR", "MIXES"));
        var engine3 = engine(host3);
        for (int i = 0; i < 300; i++) engine3.tick();
        check("legacy exotherm fallback still heats (" + String.format("%.0f", slake.getTemperature()) + " C)",
                slake.getTemperature() > 100);
    }

    /** 动力学：温度/催化剂/搅拌影响速率，可逆反应停在部分转化。 */
    private static void kineticsAndEquilibrium()
    {
        // data-driven reversible reaction ships correctly
        var so2 = com.chemical.reaction.ReactionRegistry.get("sulfur_dioxide_water");
        check("sulfur dioxide + water is reversible", so2.isPresent() && so2.get().kinetics() != null
                && so2.get().kinetics().reversible());

        // duration from rate: k0=1, Ea=0 -> 20 ticks; catalyst x5 -> 4; stir x4 -> 5
        var base = kinetics(1.0, 0.0, false, 1.0, 1.0, 1.0);
        int dBase = com.chemical.reaction.KineticSolver.durationTicks(base, 25.0, false, false);
        int dCat = com.chemical.reaction.KineticSolver.durationTicks(kinetics(1.0, 0.0, false, 1.0, 5.0, 1.0), 25.0, true, false);
        int dStir = com.chemical.reaction.KineticSolver.durationTicks(kinetics(1.0, 0.0, false, 1.0, 1.0, 4.0), 25.0, false, true);
        check("baseline duration ~20 ticks (" + dBase + ")", Math.abs(dBase - 20) <= 1);
        check("catalyst shortens the duration (" + dCat + ")", dCat < dBase);
        check("stirring shortens the duration (" + dStir + ")", dStir < dBase);

        var cold = kinetics(0.01, 60.0, false, 1.0, 1.0, 1.0);
        int dCold = com.chemical.reaction.KineticSolver.durationTicks(cold, 20.0, false, false);
        int dHot = com.chemical.reaction.KineticSolver.durationTicks(cold, 200.0, false, false);
        check("higher temperature is faster (" + dCold + " -> " + dHot + ")", dHot < dCold);

        // reversible conversion fraction
        check("Keq 4 -> 0.8 conversion", Math.abs(com.chemical.reaction.KineticSolver.conversionFraction(
                kinetics(0.1, 0, true, 4.0, 1.0, 1.0)) - 0.8) < 1e-6);
        check("Keq 0.5 -> ~0.333 conversion", Math.abs(com.chemical.reaction.KineticSolver.conversionFraction(
                kinetics(0.1, 0, true, 0.5, 1.0, 1.0)) - 1.0 / 3.0) < 1e-3);
        check("irreversible -> full conversion", com.chemical.reaction.KineticSolver.conversionFraction(base) == 1.0);

        // engine-level reversible: H2 + Cl2 -> HCl only converts partially
        var reversible = new com.chemical.reaction.Reaction("test_hcl_reversible", "", "", "none",
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("hydrogen", 2.0, 0, 1, "container"),
                        new com.chemical.reaction.Reaction.Amount("chlorine", 71.0, 0, 1, "container")),
                java.util.List.of(), java.util.List.of("REACTOR"), 20.0, Double.MAX_VALUE,
                false, false, false, 100, 0, 0,
                com.chemical.reaction.Reaction.Kinetics.simple(1, 0.1, 0, true, 0.5, 1.0, 1.0),
                null, 1.0, java.util.List.of(),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("hydrogen_chloride", 73.0, 0.9, 1, "container")), java.util.List.of(), 0, null, null, null, java.util.List.of(), null, null);
        com.chemical.reaction.ReactionRegistry.register(reversible);
        var vessel = new SimpleChemicalContainer(400000);
        vessel.setSealed(true);
        vessel.setTemperature(20);
        vessel.insert("hydrogen", 2.0);
        vessel.insert("chlorine", 71.0);
        var host = new StubHost(vessel, Set.of("REACTOR"));
        var engine = engine(host);
        for (int i = 0; i < 600; i++) engine.tick();
        check("reversible reaction stops at partial conversion (HCl "
                        + String.format("%.1f", vessel.getMass("hydrogen_chloride")) + " g, chlorine left "
                        + String.format("%.1f", vessel.getMass("chlorine")) + " g)",
                vessel.getMass("hydrogen_chloride") > 15 && vessel.getMass("hydrogen_chloride") < 40
                        && vessel.getMass("chlorine") > 20);
    }

    private static com.chemical.reaction.Reaction kinetics(double k0, double ea, boolean reversible,
                                                            double keq, double cat, double stir)
    {
        return new com.chemical.reaction.Reaction("kin_test", "", "", "none",
                java.util.List.of(), java.util.List.of(), java.util.List.of(),
                20.0, Double.MAX_VALUE, false, false, false, 100, 0, 0,
                com.chemical.reaction.Reaction.Kinetics.simple(1, k0, ea, reversible, keq, cat, stir),
                null, 1.0, java.util.List.of(), java.util.List.of(), java.util.List.of(), 0, null, null, null, java.util.List.of(), null, null);
    }

    /** 压力模型与安全：超压泄气、暴沸判定。 */
    private static void pressureSafety()
    {
        // sealed 500 mL with 0.5 g CO2 at 25 C -> ~56 kPa
        var vessel = new SimpleChemicalContainer(500);
        vessel.setSealed(true);
        vessel.insert("carbon_dioxide", 0.5);
        double p1 = com.chemical.chemistry.PressureModel.pressureKpa(vessel);
        check("ideal-gas pressure ~56 kPa (actual " + String.format("%.1f", p1) + ")", p1 > 50 && p1 < 62);

        // condensed water reduces free volume -> higher pressure
        vessel.insert("water", 200.0);
        double p2 = com.chemical.chemistry.PressureModel.pressureKpa(vessel);
        check("less free volume -> higher pressure (" + String.format("%.1f", p2) + ")", p2 > p1);

        // unsealed -> no pressure
        var open = new SimpleChemicalContainer(500);
        open.insert("carbon_dioxide", 5.0);
        check("unsealed vessel has no pressure",
                com.chemical.chemistry.PressureModel.pressureKpa(open) == 0.0);

        // overpressure venting brings pressure back under the limit
        var hot = new SimpleChemicalContainer(500);
        hot.setSealed(true);
        hot.setTemperature(900);
        hot.insert("carbon_dioxide", 5.0);
        double before = com.chemical.chemistry.PressureModel.pressureKpa(hot);
        double vented = com.chemical.chemistry.Safety.vent(hot);
        double after = com.chemical.chemistry.PressureModel.pressureKpa(hot);
        check("over-pressure vessel vents gas (" + String.format("%.1f -> %.1f kPa, vented %.2f g)",
                        before, after, vented),
                vented > 0 && after <= com.chemical.chemistry.SafetyRegistry.pressureLimitKpa() + 1e-3);

        // bumping: liquid above its boiling point, unsealed, not stirred
        var boil = new SimpleChemicalContainer(1000);
        boil.setTemperature(105);
        boil.insert("water", 100.0);
        check("unsealed boiling liquid without stirring bumps",
                com.chemical.chemistry.Safety.isBumping(boil, false));
        check("stirring suppresses bumping", !com.chemical.chemistry.Safety.isBumping(boil, true));
        boil.setTemperature(90);
        check("below boiling point no bumping", !com.chemical.chemistry.Safety.isBumping(boil, false));
        boil.setTemperature(105);
        boil.setSealed(true);
        check("sealed vessel no bumping", !com.chemical.chemistry.Safety.isBumping(boil, false));
    }

    /** 滴定终点：数值 pH 越过目标即到达终点。 */
    private static void titrationEndpoint()
    {
        java.util.function.DoubleFunction<java.util.OptionalDouble> of = java.util.OptionalDouble::of;
        check("pH rising across 7 marks the endpoint", com.chemical.chemistry.Titration.endpointCrossing(of.apply(1.5), of.apply(8.0), 7.0).isPresent());
        check("still below target is not the endpoint", com.chemical.chemistry.Titration.endpointCrossing(of.apply(1.0), of.apply(5.0), 7.0).isEmpty());
        check("acid into base also endpoints (downward)", com.chemical.chemistry.Titration.endpointCrossing(of.apply(9.0), of.apply(4.0), 7.0).isPresent());
        check("non-aqueous never endpoints", com.chemical.chemistry.Titration.endpointCrossing(java.util.OptionalDouble.empty(), of.apply(8.0), 7.0).isEmpty());
    }

    /** /chemistry reload：热重载数据表后关键定义仍在。 */
    private static void dataReload()
    {
        int reactions = com.chemical.reaction.ReactionRegistry.all().size();
        com.chemical.ChemicalMod.reloadData();
        int after = com.chemical.reaction.ReactionRegistry.all().size();
        check("reload keeps the reaction table (" + reactions + " -> " + after + ")", after >= 120);
        check("reload restores a known reaction",
                com.chemical.reaction.ReactionRegistry.get("neutralization_hcl_naoh").isPresent());
        check("reload restores a known substance",
                com.chemical.chemistry.SubstanceManager.get("water").isPresent());
        check("reload restores acidity data",
                !com.chemical.chemistry.AcidityRegistry.isEmpty()
                        && com.chemical.chemistry.AcidityRegistry.get("acetic_acid").isPresent());
    }

    /** 副反应/选择性：主产物按 selectivity 收率，副产物按 1-selectivity 生成。 */
    private static void sideReactions()
    {
        var r = new com.chemical.reaction.Reaction("test_side_reaction", "", "", "none",
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("water", 18, 0, 1, "container"),
                        new com.chemical.reaction.Reaction.Amount("ethanol", 46, 0, 1, "container")),
                java.util.List.of(), java.util.List.of("REACTOR", "MIXES"), 20.0, Double.MAX_VALUE,
                false, false, false, 100, 0, 0, null, null,
                0.7,
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("carbon_dioxide", 44, 1, 1, "container"),
                        new com.chemical.reaction.Reaction.Amount("water", 20, 1, 1, "container")),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("acetic_acid", 60, 1, 1, "container"),
                        new com.chemical.reaction.Reaction.Amount("water", 4, 1, 1, "container")), java.util.List.of(), 0, null, null, null, java.util.List.of(), null, null);
        com.chemical.reaction.ReactionRegistry.register(r);

        var vessel = new SimpleChemicalContainer(400000);
        vessel.setSealed(true);
        vessel.setTemperature(20);
        vessel.insert("water", 18.0);
        vessel.insert("ethanol", 46.0);
        var host = new StubHost(vessel, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        for (int i = 0; i < 300; i++) engine.tick();

        double main = vessel.getMass("acetic_acid");
        double side = vessel.getMass("carbon_dioxide");
        check("selectivity 0.7 yields ~70% of the main product (acetic " + String.format("%.1f", main) + " g)",
                main > 35 && main < 50);
        check("side product appears at ~30% (CO2 " + String.format("%.1f", side) + " g)",
                side > 8 && side < 18);
        check("limiting reactant is consumed (ethanol " + String.format("%.2f", vessel.getMass("ethanol")) + " g)",
                vessel.getMass("ethanol") < 1e-3);
        check("total produced mass equals consumed (acetic+CO2+water " + String.format("%.1f",
                        main + side + vessel.getMass("water")) + " g)",
                Math.abs((main + side + vessel.getMass("water")) - 64.0) < 1.0);
    }

    /** pH 条件门控：反应只在指定 pH 区间内发生。 */
    private static void conditionGates()
    {
        var gate = new com.chemical.reaction.Reaction("test_ph_gated", "", "", "none",
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("sodium_carbonate", 106, 0, 1, "container")),
                java.util.List.of(), java.util.List.of("REACTOR", "MIXES"), 20.0, Double.MAX_VALUE,
                false, false, false, 100, 0, 0, null,
                new com.chemical.reaction.Reaction.Condition(0, 2, 0, Double.MAX_VALUE),
                1.0, java.util.List.of(),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("sodium_hydroxide", 106, 1, 1, "container")), java.util.List.of(), 0, null, null, null, java.util.List.of(), null, null);
        com.chemical.reaction.ReactionRegistry.register(gate);

        // neutral: carbonate in water has pH ~7 -> gate blocks the reaction
        var neutral = new SimpleChemicalContainer(2000);
        neutral.setTemperature(20);
        neutral.insert("water", 1000.0);
        neutral.insert("sodium_carbonate", 106.0);
        var host1 = new StubHost(neutral, Set.of("REACTOR", "MIXES"));
        var engine1 = engine(host1);
        for (int i = 0; i < 300; i++) engine1.tick();
        check("neutral pH blocks the pH-gated reaction (carbonate " + String.format("%.1f", neutral.getMass("sodium_carbonate")) + " g)",
                Math.abs(neutral.getMass("sodium_carbonate") - 106.0) < 1.0);

        // acidic: add HCl -> pH ~1 -> gate opens
        var acidic = new SimpleChemicalContainer(2000);
        acidic.setTemperature(20);
        acidic.insert("water", 1000.0);
        acidic.insert("sodium_carbonate", 106.0);
        acidic.insert("hydrochloric_acid", 36.5);
        var host2 = new StubHost(acidic, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        for (int i = 0; i < 300; i++) engine2.tick();
        check("acidic pH opens the gate (carbonate " + String.format("%.1f", acidic.getMass("sodium_carbonate")) + " g)",
                acidic.getMass("sodium_carbonate") < 106.0);
    }

    /** 可视化状态分类：反应气泡、回流、沉淀。 */
    private static void visualEffects()
    {

        // idle water: nothing
        var idle = new SimpleChemicalContainer(1000);
        idle.insert("water", 100.0);
        check("idle water shows no effects", com.chemical.chemistry.VisualState.effects(idle, null, false).isEmpty());

        // active reaction -> bubbling
        var reacting = new SimpleChemicalContainer(1000);
        reacting.insert("water", 100.0);
        check("active reaction bubbles", com.chemical.chemistry.VisualState.effects(reacting, "neutralization_hcl_naoh", false).contains(com.chemical.chemistry.VisualState.Effect.BUBBLING));

        // boiling liquid under a condenser -> reflux
        var boil = new SimpleChemicalContainer(1000);
        boil.setTemperature(105);
        boil.insert("water", 100.0);
        check("boiling liquid under condenser refluxes", com.chemical.chemistry.VisualState.effects(boil, null, true).contains(com.chemical.chemistry.VisualState.Effect.REFLUX));
        check("no condenser means no reflux", !com.chemical.chemistry.VisualState.effects(boil, null, false).contains(com.chemical.chemistry.VisualState.Effect.REFLUX));

        // solid suspended in liquid -> precipitate
        var precip = new SimpleChemicalContainer(1000);
        precip.insert("water", 100.0);
        precip.insert("sodium_chloride", 10.0);
        check("solid in liquid shows precipitate", com.chemical.chemistry.VisualState.effects(precip, null, false).contains(com.chemical.chemistry.VisualState.Effect.PRECIPITATE));
    }

    /** 冷凝效率：蒸馏回收率按冷凝管效率缩放（无冷凝管=全额，空气冷凝管=半额）。 */
    private static void condenserEfficiency()
    {
        var flags = Set.of("REACTOR", "DISTILLS", "CONDENSES");

        var still = new SimpleChemicalContainer(2000);
        still.setTemperature(90);
        still.insert("ethanol", 40.0);
        var receiver = new SimpleChemicalContainer(2000);
        var engine = new StubHost(still, flags).withNeighbor(receiver).engine();
        for (int i = 0; i < 105; i++) engine.tick();
        double full = receiver.getMass("ethanol");
        check("distillation without condenser keeps full recovery (" + String.format("%.1f", full) + " g)", full > 15);

        var still2 = new SimpleChemicalContainer(2000);
        still2.setTemperature(90);
        still2.insert("ethanol", 40.0);
        var receiver2 = new SimpleChemicalContainer(2000);
        var engine2 = new StubHost(still2, flags).withNeighbor(receiver2).withCondenserEfficiency(0.5).engine();
        for (int i = 0; i < 105; i++) engine2.tick();
        double half = receiver2.getMass("ethanol");
        check("50% condenser recovers about half (" + String.format("%.1f", half) + " g)", half > 5 && half < full - 5);
    }

    /** 接收瓶溢出：超出自由体积的液体被判定为溢出。 */
    private static void receiverOverflow()
    {
        var roomy = new SimpleChemicalContainer(2000);
        check("roomy receiver holds it all (overflow " + String.format("%.1f",
                        com.chemical.chemistry.Overflow.amount(roomy, "water", 100.0)) + " g)",
                com.chemical.chemistry.Overflow.amount(roomy, "water", 100.0) < 1e-6);

        var full = new SimpleChemicalContainer(500);
        full.insert("water", 480.0);
        double spill = com.chemical.chemistry.Overflow.amount(full, "water", 100.0);
        check("nearly-full receiver overflows (" + String.format("%.1f", spill) + " g)", spill > 70 && spill < 100);

        var totallyFull = new SimpleChemicalContainer(500);
        totallyFull.insert("water", 500.0);
        check("completely full receiver overflows everything",
                Math.abs(com.chemical.chemistry.Overflow.amount(totallyFull, "water", 50.0) - 50.0) < 1e-6);
    }

    /** 压缩机压力增压：密封容器在压缩机下方获得固定 kPa 增压，且可存档。 */
    private static void compressorBoost()
    {
        var c = new SimpleChemicalContainer(500);
        c.setSealed(true);
        c.setPressureBoostKpa(200);
        c.insert("carbon_dioxide", 0.5);
        double p = com.chemical.chemistry.PressureModel.pressureKpa(c);
        check("compressor boost raises pressure (" + String.format("%.1f", p) + " kPa)", p > 200 && p < 270);

        var hot = new SimpleChemicalContainer(500);
        hot.setSealed(true);
        hot.setPressureBoostKpa(400);
        hot.setTemperature(400);
        hot.insert("carbon_dioxide", 5.0);
        double vented = com.chemical.chemistry.Safety.vent(hot);
        check("boosted sealed vessel vents (" + String.format("%.2f", vented) + " g)", vented > 0);

        var tag = c.serializeNBT();
        var restored = SimpleChemicalContainer.fromNbt(tag, 500);
        check("pressure boost survives NBT round-trip",
                Math.abs(restored.getPressureBoostKpa() - 200.0) < 1e-6);
    }

    /** P1：8 条样板反应迁移到 ODE + 速率/温度有限性。 */
    private static void odeMigrationChecks()
    {
        String[] ids = {"neutralization_hcl_naoh", "esterification", "barium_sulfate_precipitation",
                "silver_nitrate_chloride", "methane_combustion", "hydrogen_peroxide_decomposition",
                "copper_silver_nitrate", "fuming_nitric_acid"};
        int migrated = 0;
        for (String id : ids)
        {
            var reaction = com.chemical.reaction.ReactionRegistry.get(id);
            if (reaction.isPresent() && reaction.get().kinetics() != null
                    && reaction.get().kinetics().solver() == com.chemical.reaction.Reaction.Solver.ODE)
                migrated++;
        }
        check("8 sample legacy reactions migrated to solver=ode (" + migrated + "/8)", migrated == 8);

        var vessel = new SimpleChemicalContainer(4000);
        vessel.setTemperature(30);
        vessel.insert("hydrochloric_acid", 3.65);
        vessel.insert("sodium_hydroxide", 4.0);
        var host = new StubHost(vessel, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        for (int i = 0; i < 20; i++) engine.tick();
        check("neutralisation reports ODE rates",
                !engine.getLastOdeRatesMolPerTick().isEmpty());
        check("neutralisation dT/dt is finite", Double.isFinite(engine.getLastOdeDtPerTickK()));
        boolean finite = true;
        for (double rate : engine.getLastOdeRatesMolPerTick().values())
            if (!Double.isFinite(rate)) finite = false;
        for (double mass : vessel.getContents().values())
            if (!Double.isFinite(mass)) finite = false;
        check("ODE network stays finite (mass, temperature, rates)",
                finite && Double.isFinite(vessel.getTemperature()));
    }

    /** 阶段 P0：extent/优先级/状态机/持久化/乌洛托品数据。 */
    private static void genericEngineP0()
    {
        var amount = new com.chemical.reaction.Reaction.Amount("water", 18.0, 0, 1, "container");
        var nacl = new com.chemical.reaction.Reaction.Amount("sodium_chloride", 58.5, 0, 1, "container");
        var two = new com.chemical.reaction.Reaction("test_stoich", "", "", "none",
                java.util.List.of(amount, nacl), java.util.List.of(), java.util.List.of("REACTOR"),
                20, 100, false, false, false, 10, 0, 0, null, null, 1.0,
                java.util.List.of(), java.util.List.of(), java.util.List.of(), 0,
                null, null, null, java.util.List.of(), null, null);
        var stoich = com.chemical.reaction.Stoichiometry.of(two);
        check("stoichiometry derives one limiting reagent (" + stoich.limiting() + ")",
                !stoich.limiting().isEmpty() && stoich.moles().size() == 2);
        check("stoichiometry ratios are near 1:1",
                Math.abs(stoich.ratio().get("water") - stoich.ratio().get("sodium_chloride")) < 0.05);

        Reaction priorityA = new com.chemical.reaction.Reaction("test_priority_a", "", "", "none",
                java.util.List.of(amount), java.util.List.of(), java.util.List.of("REACTOR"),
                20, 100, false, false, false, 100, 0, 0, null, null, 1.0,
                java.util.List.of(), java.util.List.of(), java.util.List.of(), 50,
                null, null, null, java.util.List.of(), null, null);
        Reaction priorityB = new com.chemical.reaction.Reaction("test_priority_b", "", "", "none",
                java.util.List.of(amount, nacl), java.util.List.of(), java.util.List.of("REACTOR"),
                20, 100, false, false, false, 100, 0, 0, null, null, 1.0,
                java.util.List.of(), java.util.List.of(), java.util.List.of(), 0,
                null, null, null, java.util.List.of(), null, null);
        ReactionRegistry.register(priorityA);
        ReactionRegistry.register(priorityB);
        var priorityVessel = new SimpleChemicalContainer(1000);
        priorityVessel.insert("water", 18.0);
        priorityVessel.insert("sodium_chloride", 58.5);
        priorityVessel.setTemperature(25);
        var priorityHost = new StubHost(priorityVessel, Set.of("REACTOR"));
        var priorityEngine = engine(priorityHost);
        for (int i = 0; i < 5; i++) priorityEngine.tick();
        check("explicit priority wins over input count",
                "test_priority_a".equals(priorityEngine.getActiveReaction()));
        ReactionRegistry.remove("test_priority_a");
        ReactionRegistry.remove("test_priority_b");

        // state machine: thermal window, over-reaction, side reaction, cold start
        var windowReaction = new com.chemical.reaction.Reaction("test_window", "", "", "none",
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("paraformaldehyde", 30.03, 0, 1, "container"),
                        new com.chemical.reaction.Reaction.Amount("ammonium_hydroxide", 35.05, 0, 1, "container")),
                java.util.List.of(), java.util.List.of("REACTOR"),
                20, 200, false, false, true, 10, 0, 0, null, null, 1.0,
                java.util.List.of(), java.util.List.of(new com.chemical.reaction.Reaction.Amount("urotropine", 140.19, 1, 1, "container")),
                java.util.List.of(), 100,
                new com.chemical.reaction.Reaction.ThermalWindow(60, 65, 50, 70, 0.4),
                new com.chemical.reaction.Reaction.TimeBehavior(0, 30, 100),
                new com.chemical.reaction.Reaction.OverReaction(
                        java.util.List.of(new com.chemical.reaction.Reaction.Amount("hexamine_oligomer", 10, 1, 1, "container")),
                        0.7, java.util.List.of()),
                java.util.List.of(new com.chemical.reaction.Reaction.SideReaction("temperature_above", "", 75,
                        java.util.List.of(new com.chemical.reaction.Reaction.Amount("hexamine_oligomer", 5, 1, 1, "container")), 10)),
                new com.chemical.reaction.Reaction.ConversionCurve(0, 10), null);
        ReactionRegistry.register(windowReaction);

        var optimal = new SimpleChemicalContainer(2000);
        optimal.setSealed(true);
        optimal.insert("paraformaldehyde", 30.03);
        optimal.insert("ammonium_hydroxide", 35.05);
        optimal.setTemperature(62);
        var optimalEngine = engine(new StubHost(optimal, Set.of("REACTOR")));
        for (int i = 0; i < 5; i++) { optimalEngine.tick(); optimal.setTemperature(62); }
        check("phase reports optimal while inside the window", "optimal".equals(optimalEngine.getPhase()));
        for (int i = 0; i < 10; i++) { optimalEngine.tick(); optimal.setTemperature(62); }
        check("thermal window optimal produces the main product (" + String.format("%.2f", optimal.getMass("urotropine")) + " g)",
                optimal.getMass("urotropine") > 1.0);

        var hot = new SimpleChemicalContainer(2000);
        hot.setSealed(true);
        hot.insert("paraformaldehyde", 30.03);
        hot.insert("ammonium_hydroxide", 35.05);
        hot.setTemperature(80);
        var hotEngine = engine(new StubHost(hot, Set.of("REACTOR")));
        for (int i = 0; i < 15; i++) { hotEngine.tick(); hot.setTemperature(80); }
        check("over-temperature runs the side reaction (" + String.format("%.2f", hot.getMass("hexamine_oligomer")) + " g)",
                hot.getMass("hexamine_oligomer") > 1.0 && hot.getMass("urotropine") < 0.01);

        var cold = new SimpleChemicalContainer(2000);
        cold.setSealed(true);
        cold.insert("paraformaldehyde", 30.03);
        cold.insert("ammonium_hydroxide", 35.05);
        cold.setTemperature(40);
        var coldEngine = engine(new StubHost(cold, Set.of("REACTOR")));
        for (int i = 0; i < 15; i++) { coldEngine.tick(); cold.setTemperature(40); }
        check("below the safe window the reaction is too slow", cold.getMass("urotropine") < 0.01);
        check("phase reports cold", "cold".equals(coldEngine.getPhase()));
        ReactionRegistry.remove("test_window");

        // persistence: a serial reaction resumes at the saved step
        var step0 = new com.chemical.reaction.Reaction.Step(
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("water", 18, 1, 1, "container")),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("sodium_chloride", 58.5, 1, 1, "container")), 5);
        var step1 = new com.chemical.reaction.Reaction.Step(
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("sodium_chloride", 58.5, 1, 1, "container")),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("water", 18, 1, 1, "container")), 5);
        var serial = new com.chemical.reaction.Reaction("test_serial_persist", "", "", "none",
                java.util.List.of(), java.util.List.of(), java.util.List.of("REACTOR"),
                20, 100, false, false, false, 5, 0, 0, null, null, 1.0,
                java.util.List.of(), java.util.List.of(), java.util.List.of(step0, step1), 0,
                null, null, null, java.util.List.of(), null, null);
        ReactionRegistry.register(serial);
        var persistContainer = new SimpleChemicalContainer(1000);
        persistContainer.insert("water", 18.0);
        var persistHost = new StubHost(persistContainer, Set.of("REACTOR"));
        var persistEngine = engine(persistHost);
        for (int i = 0; i < 8; i++) persistEngine.tick();
        var saved = persistEngine.save();
        check("engine state saved with the current step (" + saved.getInt("step") + ", progress "
                        + saved.getInt("progress") + ", chloride "
                        + String.format("%.1f", persistContainer.getMass("sodium_chloride")) + " g)",
                saved.getInt("step") >= 1 && persistContainer.getMass("sodium_chloride") > 50);
        var resumedEngine = engine(persistHost);
        resumedEngine.load(saved);
        check("resumed engine restored the step (" + resumedEngine.getStepIndex() + ")",
                resumedEngine.getStepIndex() >= 1);
        for (int i = 0; i < 8; i++) resumedEngine.tick();
        check("serial reaction resumes after reload (water " + String.format("%.1f", persistContainer.getMass("water")) + " g)",
                persistContainer.getMass("water") > 17.0 && persistContainer.getMass("sodium_chloride") < 1.0);
        ReactionRegistry.remove("test_serial_persist");

        // shipped urotropine data
        var urotropine = ReactionRegistry.get("urotropine_synthesis");
        check("urotropine reaction is loaded", urotropine.isPresent());
        if (urotropine.isPresent())
        {
            var r = urotropine.get();
            check("urotropine uses the continuous ODE solver",
                    r.kinetics() != null
                            && r.kinetics().solver() == com.chemical.reaction.Reaction.Solver.ODE
                            && r.priority() == 10);
            var vessel = new SimpleChemicalContainer(5000);
            vessel.setSealed(true);
            vessel.insert("water", 3000.0);
            vessel.insert("paraformaldehyde", 1.8);
            vessel.insert("ammonium_hydroxide", 1.4);
            vessel.setTemperature(62);
            double massBefore = vessel.getMass("paraformaldehyde") + vessel.getMass("ammonium_hydroxide")
                    + vessel.getMass("water");
            var engine = engine(new StubHost(vessel, Set.of("REACTOR")));
            for (int i = 0; i < 130; i++) engine.tick();
            check("urotropine ODE yields product from sub-batch amounts ("
                            + String.format("%.3f", vessel.getMass("urotropine")) + " g)",
                    vessel.getMass("urotropine") > 0.05);
            check("urotropine ODE consumes reagent continuously",
                    vessel.getMass("paraformaldehyde") < 1.8);
            check("urotropine ODE reports a conversion phase",
                    "ode".equals(engine.getPhase()) || "finished".equals(engine.getPhase()));
            double massAfter = vessel.getMass("paraformaldehyde") + vessel.getMass("ammonium_hydroxide")
                    + vessel.getMass("water") + vessel.getMass("urotropine");
            check("urotropine ODE conserves mass (" + String.format("%.2f", massBefore) + " -> "
                            + String.format("%.2f", massAfter) + " g)",
                    Math.abs(massBefore - massAfter) < 0.5);
        }
    }

    /** 阶段 5：浓度依赖速率 + 催化剂失活。 */
    private static void solverDepth()
    {
        var orders = java.util.Map.of("sodium_chloride", 1);
        var kinetics = new com.chemical.reaction.Reaction.Kinetics(1, 0.1, 0.0, false, 1.0, 1.0, 1.0,
                orders, 0.0, com.chemical.reaction.Reaction.Solver.LEGACY);
        var reaction = new com.chemical.reaction.Reaction("test_conc", "", "", "none",
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("sodium_chloride", 58.5, 0, 1, "container")),
                java.util.List.of(), java.util.List.of("REACTOR"), 20.0, Double.MAX_VALUE,
                false, false, false, 100, 0, 0, kinetics, null, 1.0, java.util.List.of(),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("sodium_chloride", 58.5, 1, 1, "container")), java.util.List.of(), 0, null, null, null, java.util.List.of(), null, null);

        var dilute = new SimpleChemicalContainer(2000);
        dilute.insert("water", 1000.0);
        dilute.insert("sodium_chloride", 5.85);
        var concentrated = new SimpleChemicalContainer(2000);
        concentrated.insert("water", 1000.0);
        concentrated.insert("sodium_chloride", 58.5);
        int diluteTicks = com.chemical.reaction.KineticSolver.durationTicks(reaction, dilute, 25.0, false, false);
        int concentratedTicks = com.chemical.reaction.KineticSolver.durationTicks(reaction, concentrated, 25.0, false, false);
        check("higher concentration is faster (" + concentratedTicks + " vs " + diluteTicks + " ticks)",
                concentratedTicks < diluteTicks / 3);

        // catalyst deactivation: 50% loss per execution
        var lossy = new com.chemical.reaction.Reaction("test_catalyst_loss", "", "", "none",
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("water", 18, 0, 1, "container")),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("sulfuric_acid", 1.0, 0, 1, "container")),
                java.util.List.of("REACTOR"), 20.0, Double.MAX_VALUE, false, false, false, 100, 0, 0,
                new com.chemical.reaction.Reaction.Kinetics(1, 1.0, 0.0, false, 1.0, 1.0, 1.0,
                        java.util.Map.of(), 0.5, com.chemical.reaction.Reaction.Solver.LEGACY),
                null, 1.0, java.util.List.of(),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("water", 18, 1, 1, "container")), java.util.List.of(), 0, null, null, null, java.util.List.of(), null, null);
        com.chemical.reaction.ReactionRegistry.register(lossy);
        var vessel = new SimpleChemicalContainer(1000);
        vessel.insert("water", 18.0);
        vessel.insert("sulfuric_acid", 1.0);
        var host = new StubHost(vessel, Set.of("REACTOR"));
        var engine = engine(host);
        for (int i = 0; i < 200; i++) engine.tick();
        check("catalyst deactivates after use (" + String.format("%.2f", vessel.getMass("sulfuric_acid")) + " g left)",
                vessel.getMass("sulfuric_acid") < 0.9 && vessel.getMass("sulfuric_acid") > 0.1);
    }

    /** 阶段 5：两步串联反应 + 反应图查询。 */
    private static void serialReactions()
    {
        var step1 = new com.chemical.reaction.Reaction.Step(
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("calcium_carbonate", 100, 1, 1, "container")),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("calcium_oxide", 56, 1, 1, "container"),
                        new com.chemical.reaction.Reaction.Amount("carbon_dioxide", 44, 1, 1, "container")),
                50);
        var step2 = new com.chemical.reaction.Reaction.Step(
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("calcium_oxide", 56, 1, 1, "container"),
                        new com.chemical.reaction.Reaction.Amount("water", 18, 1, 1, "container")),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("calcium_hydroxide", 74, 1, 1, "container")),
                50);
        // reaction-level inputs/catalysts only raise the match priority; only the
        // current step is consumed by the engine
        var serial = new com.chemical.reaction.Reaction("test_serial_lime", "", "", "none",
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("calcium_carbonate", 100, 1, 1, "container")),
                java.util.List.of(new com.chemical.reaction.Reaction.Amount("water", 18, 1, 1, "container"),
                        new com.chemical.reaction.Reaction.Amount("sodium_chloride", 1, 1, 1, "container")),
                java.util.List.of("REACTOR"), 20.0, 100.0, false, false, true, 100, 0, 0,
                null, null, 1.0, java.util.List.of(), java.util.List.of(), java.util.List.of(step1, step2), 0, null, null, null, java.util.List.of(), null, null);
        com.chemical.reaction.ReactionRegistry.register(serial);

        var vessel = new SimpleChemicalContainer(400000);
        vessel.setSealed(true);
        vessel.setTemperature(20.0);
        vessel.insert("calcium_carbonate", 100.0);
        vessel.insert("water", 18.0);
        vessel.insert("sodium_chloride", 1.0);
        var host = new StubHost(vessel, Set.of("REACTOR"));
        var engine = engine(host);
        for (int i = 0; i < 400; i++) engine.tick();

        check("serial reaction consumes both steps (carbonate " + String.format("%.1f", vessel.getMass("calcium_carbonate"))
                        + " g, lime " + String.format("%.1f", vessel.getMass("calcium_oxide")) + " g)",
                vessel.getMass("calcium_carbonate") < 1e-3 && vessel.getMass("calcium_oxide") < 1e-3);
        check("serial reaction ends in calcium hydroxide ("
                        + String.format("%.1f", vessel.getMass("calcium_hydroxide")) + " g)",
                Math.abs(vessel.getMass("calcium_hydroxide") - 74.0) < 1.0);
        check("graph query finds producers of calcium hydroxide",
                com.chemical.reaction.ReactionRegistry.reactionsProducing("calcium_hydroxide").stream()
                        .anyMatch(r -> r.id().equals("test_serial_lime")));
        check("graph query finds consumers of calcium carbonate",
                com.chemical.reaction.ReactionRegistry.reactionsConsuming("calcium_carbonate").stream()
                        .anyMatch(r -> r.id().equals("test_serial_lime")));
    }

    /** 阶段 6：Create 映射（无 Create 时保持默认，不崩）。 */
    private static void compatMapping()
    {
        check("Create compat reports presence without crashing",
                com.chemical.compat.CreateCompat.present() == net.minecraftforge.fml.ModList.get().isLoaded("create"));
        check("Create compat maps rotation to rpm",
                Math.abs(com.chemical.compat.CreateCompat.stirringRpm(64.0)
                        - 64.0 * com.chemical.compat.CreateCompat.rpmPerRotation()) < 1e-6);
        check("Create compat maps rotation to pump flow",
                com.chemical.compat.CreateCompat.pumpMlPerTick(64.0) >= 0.0
                        && com.chemical.compat.CreateCompat.pumpMlPerTick(0.0) == 0.0);
    }

    /** 阶段 5：溶剂系统（水相 pH / 非水酸碱性等级）。 */
    private static void solventSystem()
    {
        var aqueous = new SimpleChemicalContainer(2000);
        aqueous.insert("water", 1000.0);
        aqueous.insert("hydrochloric_acid", 3.65);
        check("aqueous system reports a numeric pH",
                com.chemical.chemistry.SolventSystem.kindOf(aqueous) == com.chemical.chemistry.SolventSystem.Kind.AQUEOUS
                        && com.chemical.chemistry.SolventSystem.ph(aqueous).isPresent());
        check("aqueous acid is labelled strongly acidic",
                com.chemical.chemistry.SolventSystem.acidity(aqueous)
                        == com.chemical.chemistry.SolventSystem.Acidity.STRONGLY_ACIDIC);

        var organic = new SimpleChemicalContainer(2000);
        organic.insert("ethanol", 100.0);
        organic.insert("hydrochloric_acid", 3.65);
        check("non-aqueous system reports no pH",
                com.chemical.chemistry.SolventSystem.kindOf(organic) == com.chemical.chemistry.SolventSystem.Kind.NON_AQUEOUS
                        && com.chemical.chemistry.SolventSystem.ph(organic).isEmpty());
        check("non-aqueous acid is labelled strongly acidic",
                com.chemical.chemistry.SolventSystem.acidity(organic)
                        == com.chemical.chemistry.SolventSystem.Acidity.STRONGLY_ACIDIC);

        var neutral = new SimpleChemicalContainer(2000);
        neutral.insert("ethanol", 100.0);
        check("plain organic solvent is neutral",
                com.chemical.chemistry.SolventSystem.acidity(neutral)
                        == com.chemical.chemistry.SolventSystem.Acidity.NEUTRAL);
    }

    /** 分段蒸馏、回流冷凝、Claisen 缩合、成肽、酰基化、酯的酸水解 */
    private static void roundTenReactions()
    {
        // staged distillation: ether (35 C) -> ethanol (78 C) -> water (100 C)
        var still = new SimpleChemicalContainer(5000);
        var receiver = new SimpleChemicalContainer(5000);
        var host = new StubHost(still, Set.of("REACTOR", "DISTILLS", "CONDENSES")).withNeighbor(receiver);
        var engine = engine(host);
        still.insert("diethyl_ether", 50.0);
        still.insert("ethanol", 50.0);
        still.insert("water", 50.0);
        still.setTemperature(45);
        for (int i = 0; i < 400; i++) engine.tick();
        check("first fraction is the low boiler (ether "
                        + String.format("%.0f", receiver.getMass("diethyl_ether")) + " g)",
                receiver.getMass("diethyl_ether") > 20 && receiver.getMass("ethanol") < 1e-6);

        // reflux condenser: nothing is collected
        var refluxStill = new SimpleChemicalContainer(5000);
        var refluxReceiver = new SimpleChemicalContainer(5000);
        var refluxHost = new StubHost(refluxStill, Set.of("REACTOR", "DISTILLS", "CONDENSES", "REFLUX"))
                .withNeighbor(refluxReceiver);
        var refluxEngine = engine(refluxHost);
        refluxStill.insert("ethanol", 50.0);
        refluxStill.setTemperature(100);
        for (int i = 0; i < 300; i++) refluxEngine.tick();
        check("reflux condenser keeps the condensate in the flask",
                refluxReceiver.getMass("ethanol") < 1e-6);

        // Claisen condensation
        var c = new SimpleChemicalContainer(4000);
        var clHost = new StubHost(c, Set.of("REACTOR"));
        var clEngine = engine(clHost);
        c.setTemperature(80);
        c.insert("ethyl_acetate", 176.2);
        c.setPurity("ethyl_acetate", 0.95);
        c.insert("sodium_ethoxide", 68.1);
        c.setPurity("sodium_ethoxide", 0.9);
        clEngine.tick();
        check("Claisen condensation matches", "claisen_condensation".equals(clEngine.getActiveReaction()));
        for (int i = 0; i < 650; i++) clEngine.tick();
        check("ethyl acetoacetate formed", c.getMass("ethyl_acetoacetate") > 100);

        // peptide bond
        var c2 = new SimpleChemicalContainer(4000);
        var pepHost = new StubHost(c2, Set.of("REACTOR"));
        var pepEngine = engine(pepHost);
        c2.setTemperature(180);
        c2.insert("glycine", 75.1);
        c2.insert("glycine", 75.1);
        for (int i = 0; i < 950; i++) pepEngine.tick();
        check("dipeptide formed", c2.getMass("glycylglycine") > 100);

        // Friedel-Crafts acylation
        var c3 = new SimpleChemicalContainer(4000);
        var acHost = new StubHost(c3, Set.of("REACTOR"));
        var acEngine = engine(acHost);
        c3.setTemperature(40);
        c3.insert("benzene", 78.1);
        c3.setPurity("benzene", 0.95);
        c3.insert("acetyl_chloride", 78.5);
        c3.setPurity("acetyl_chloride", 0.95);
        c3.insert("iron_trichloride", 1.0);
        acEngine.tick();
        check("Friedel-Crafts acylation matches", "friedel_crafts_acylation".equals(acEngine.getActiveReaction()));
        for (int i = 0; i < 650; i++) acEngine.tick();
        check("acetophenone formed", c3.getMass("acetophenone") > 100);

        // acid hydrolysis of an ester
        var c4 = new SimpleChemicalContainer(4000);
        var hyHost = new StubHost(c4, Set.of("REACTOR"));
        var hyEngine = engine(hyHost);
        c4.setTemperature(90);
        c4.insert("ethyl_acetate", 88.1);
        c4.insert("water", 18.0);
        c4.insert("sulfuric_acid", 5.0);
        c4.setPurity("sulfuric_acid", 0.95);
        hyEngine.tick();
        check("ester acid hydrolysis matches", "ester_hydrolysis_acid".equals(hyEngine.getActiveReaction()));
        for (int i = 0; i < 700; i++) hyEngine.tick();
        check("hydrolysis gave ethanol and acetic acid",
                c4.getMass("ethanol") > 30 && c4.getMass("acetic_acid") > 40);
    }

    /** 生石灰/石灰石、接触法制硫酸、NO2 与水、CO 燃烧、水解、钠与水 */
    private static void roundSevenReactions()
    {
        // quicklime slaking (exothermic)
        var c = new SimpleChemicalContainer(1000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        c.insert("calcium_oxide", 56.1);
        c.insert("water", 18.0);
        c.setTemperature(20);
        for (int i = 0; i < 250; i++) engine.tick();
        check("quicklime slaking gives calcium hydroxide", c.getMass("calcium_hydroxide") > 60);
        check("slaking releases heat (" + String.format("%.0f", c.getTemperature()) + " C)",
                c.getTemperature() > 100);

        // contact process: SO2 -> SO3 -> H2SO4
        var c2 = new SimpleChemicalContainer(400000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setTemperature(450);
        c2.insert("sulfur_dioxide", 64.1);
        c2.insert("oxygen", 16.0);
        c2.insert("iron_trichloride", 1.0);
        for (int i = 0; i < 650; i++) engine2.tick();
        check("sulphur dioxide oxidised to trioxide", c2.getMass("sulfur_trioxide") > 60);
        c2.setTemperature(25);
        c2.insert("water", 18.0);
        for (int i = 0; i < 250; i++) engine2.tick();
        check("sulphur trioxide gives sulfuric acid", c2.getMass("sulfuric_acid") > 70);

        // NO2 + water -> nitric acid
        var c3 = new SimpleChemicalContainer(400000);
        var host3 = new StubHost(c3, Set.of("REACTOR", "MIXES"));
        var engine3 = engine(host3);
        c3.insert("nitrogen_dioxide", 138.0);
        c3.insert("water", 36.0);
        for (int i = 0; i < 350; i++) engine3.tick();
        check("NO2 + water gives nitric acid", c3.getMass("nitric_acid") > 100);

        // CO combustion (sealed so the gas stays)
        var c4 = new SimpleChemicalContainer(400000);
        var host4 = new StubHost(c4, Set.of("REACTOR"));
        var engine4 = engine(host4);
        c4.setSealed(true);
        c4.setTemperature(350);
        c4.insert("carbon_monoxide", 28.0);
        c4.insert("oxygen", 16.0);
        for (int i = 0; i < 150; i++) engine4.tick();
        check("CO burns to CO2", c4.getMass("carbon_dioxide") > 35);

        // chloroethane hydrolysis (substitution) at low temperature
        var c5 = new SimpleChemicalContainer(400000);
        var host5 = new StubHost(c5, Set.of("REACTOR", "MIXES"));
        var engine5 = engine(host5);
        c5.setTemperature(40);
        c5.insert("chloroethane", 64.5);
        c5.setPurity("chloroethane", 0.95);
        c5.insert("sodium_hydroxide", 40.0);
        c5.setPurity("sodium_hydroxide", 0.95);
        engine5.tick();
        check("chloroethane hydrolysis matches", "chloroethane_hydrolysis".equals(engine5.getActiveReaction()));
        for (int i = 0; i < 450; i++) engine5.tick();
        check("hydrolysis gives ethanol", c5.getMass("ethanol") > 35);

        // sodium + water (sealed, hydrogen stays)
        var c6 = new SimpleChemicalContainer(400000);
        var host6 = new StubHost(c6, Set.of("REACTOR"));
        var engine6 = engine(host6);
        c6.setSealed(true);
        c6.setTemperature(20);
        c6.insert("sodium", 46.0);
        c6.insert("water", 36.0);
        for (int i = 0; i < 150; i++) engine6.tick();
        check("sodium + water gives sodium hydroxide and hydrogen",
                c6.getMass("sodium_hydroxide") > 60 && c6.getMass("hydrogen") > 1);
        check("sodium + water is violently exothermic (" + String.format("%.0f", c6.getTemperature()) + " C)",
                c6.getTemperature() > 100);
    }

    /** 高温溶解 → 降温结晶（冷却结晶提纯） */
    private static void dissolutionCrystallisation()
    {
        var c = new SimpleChemicalContainer(2000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        c.setTemperature(80);
        c.insert("water", 100);
        c.insert("potassium_nitrate", 100);
        c.setPurity("potassium_nitrate", 0.7);
        for (int i = 0; i < 250; i++) engine.tick();
        check("hot solvent dissolves the salt", c.isDissolved("potassium_nitrate"));

        c.setTemperature(20);
        for (int i = 0; i < 400; i++) engine.tick();
        check("cooling crystallises the salt out", !c.isDissolved("potassium_nitrate"));
        check("crystal became purer (" + String.format("%.2f", c.getPurity("potassium_nitrate")) + ")",
                c.getPurity("potassium_nitrate") > 0.8);
    }

    /** 不饱和溶液不会重结晶；酯交换、消去、聚合、蔗糖水解、醇钠 */
    private static void roundFiveReactions()
    {
        // undersaturated potassium nitrate stays dissolved: no purification
        var c0 = new SimpleChemicalContainer(1000);
        var host0 = new StubHost(c0, Set.of("REACTOR"));
        var engine0 = engine(host0);
        c0.setTemperature(20);
        c0.insert("water", 100);
        c0.insert("potassium_nitrate", 20);
        c0.setPurity("potassium_nitrate", 0.6);
        for (int i = 0; i < 600; i++) engine0.tick();
        check("undersaturated solution does not recrystallise",
                Math.abs(c0.getPurity("potassium_nitrate") - 0.6) < 0.02);

        var c = new SimpleChemicalContainer(1000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = engine(host);
        c.setTemperature(75);
        c.insert("ethyl_acetate", 88.1);
        c.insert("methanol", 32.0);
        c.setPurity("methanol", 0.95);
        c.insert("sulfuric_acid", 3.0);
        c.setPurity("sulfuric_acid", 0.95);
        engine.tick();
        check("transesterification matches", "transesterification".equals(engine.getActiveReaction()));

        var c2 = new SimpleChemicalContainer(400000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setSealed(true);
        c2.setTemperature(90);
        c2.insert("chloroethane", 64.5);
        c2.setPurity("chloroethane", 0.95);
        c2.insert("sodium_hydroxide", 40.0);
        c2.setPurity("sodium_hydroxide", 0.95);
        engine2.tick();
        check("elimination of chloroethane matches", "haloalkane_elimination".equals(engine2.getActiveReaction()));
        for (int i = 0; i < 450; i++) engine2.tick();
        check("ethene released by elimination", c2.getMass("ethene") > 20);

        var c3 = new SimpleChemicalContainer(2000);
        var host3 = new StubHost(c3, Set.of("REACTOR"));
        var engine3 = engine(host3);
        c3.setTemperature(100);
        c3.insert("styrene", 104.2);
        c3.setPurity("styrene", 0.9);
        c3.insert("iron_trichloride", 1.0);
        engine3.tick();
        check("styrene polymerisation matches", "styrene_polymerisation".equals(engine3.getActiveReaction()));

        var c4 = new SimpleChemicalContainer(2000);
        var host4 = new StubHost(c4, Set.of("REACTOR"));
        var engine4 = engine(host4);
        c4.setTemperature(80);
        c4.insert("sucrose", 342.3);
        c4.insert("water", 18.0);
        c4.insert("hydrochloric_acid", 3.0);
        c4.setPurity("hydrochloric_acid", 0.15);
        for (int i = 0; i < 700; i++) engine4.tick();
        check("sucrose hydrolysed to glucose and fructose",
                c4.getMass("glucose") > 150 && c4.getMass("fructose") > 150);

        var c5 = new SimpleChemicalContainer(400000);
        var host5 = new StubHost(c5, Set.of("REACTOR"));
        var engine5 = engine(host5);
        c5.insert("ethanol", 46.1);
        c5.setPurity("ethanol", 0.98);
        c5.insert("sodium", 23.0);
        for (int i = 0; i < 250; i++) engine5.tick();
        check("sodium ethoxide formed", c5.getMass("sodium_ethoxide") > 50);
    }

    /** 重结晶：低温下不纯晶体变纯 */
    private static void recrystallisation()
    {
        var c = new SimpleChemicalContainer(1000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = engine(host);
        c.setTemperature(20);
        c.insert("water", 100);
        c.insert("potassium_nitrate", 40);
        c.setPurity("potassium_nitrate", 0.75);
        for (int i = 0; i < 900; i++) engine.tick();
        check("recrystallisation purifies the crystal ("
                        + String.format("%.2f", c.getPurity("potassium_nitrate")) + ")",
                c.getPurity("potassium_nitrate") > 0.93);
    }

    /** 分馏：无分馏柱时近沸点两组分共蒸馏，装分馏柱后分开 */
    private static void fractionalDistillation()
    {
        // without column: ethanol (78 C) + isopropanol (82.5 C) co-distil
        var still = new SimpleChemicalContainer(5000);
        var receiver = new SimpleChemicalContainer(5000);
        var host = new StubHost(still, Set.of("REACTOR", "DISTILLS", "CONDENSES"));
        host.neighbor = receiver;
        var engine = engine(host);
        still.setTemperature(90);
        still.insert("ethanol", 50);
        still.setPurity("ethanol", 1.0);
        still.insert("isopropanol", 50);
        still.setPurity("isopropanol", 1.0);
        for (int i = 0; i < 400; i++) engine.tick();
        check("no column: distillate is a mixture (ethanol purity "
                        + String.format("%.2f", receiver.getPurity("ethanol")) + ")",
                receiver.getMass("isopropanol") > 5 && receiver.getPurity("ethanol") <= 0.85);

        // with a fractionating column: clean ethanol fraction
        var still2 = new SimpleChemicalContainer(5000);
        var receiver2 = new SimpleChemicalContainer(5000);
        var host2 = new StubHost(still2, Set.of("REACTOR", "DISTILLS", "CONDENSES", "FRACTIONATES"));
        host2.neighbor = receiver2;
        var engine2 = engine(host2);
        still2.setTemperature(90);
        still2.insert("ethanol", 50);
        still2.insert("isopropanol", 50);
        for (int i = 0; i < 250; i++) engine2.tick();
        check("with column: isopropanol stays behind", receiver2.getMass("isopropanol") < 1e-6);
        check("with column: ethanol distilled cleanly (purity "
                        + String.format("%.2f", receiver2.getPurity("ethanol")) + ")",
                receiver2.getMass("ethanol") > 20 && receiver2.getPurity("ethanol") > 0.95);
    }

    /** 浓度决定反应：锌与浓/稀硫酸、铜与浓/稀硝酸；加水稀释解除钝化 */
    private static void concentrationSelection()
    {
        var c = new SimpleChemicalContainer(1000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = engine(host);
        c.setTemperature(180);
        c.insert("zinc", 65.4);
        c.insert("sulfuric_acid", 196.2);
        c.setPurity("sulfuric_acid", 0.95);
        engine.tick();
        check("zinc + concentrated sulfuric acid", "zinc_concentrated_sulfuric".equals(engine.getActiveReaction()));

        var c2 = new SimpleChemicalContainer(1000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setTemperature(30);
        c2.insert("zinc", 65.4);
        c2.insert("sulfuric_acid", 98.1);
        c2.setPurity("sulfuric_acid", 0.2);
        engine2.tick();
        check("zinc + dilute sulfuric acid", "zinc_dilute_sulfuric".equals(engine2.getActiveReaction()));

        var c3 = new SimpleChemicalContainer(1000);
        var host3 = new StubHost(c3, Set.of("REACTOR", "MIXES"));
        var engine3 = engine(host3);
        c3.insert("copper", 64);
        c3.insert("nitric_acid", 252);
        c3.setPurity("nitric_acid", 0.7);
        engine3.tick();
        check("copper + concentrated nitric acid",
                "copper_concentrated_nitric".equals(engine3.getActiveReaction()));

        // passivation is undone by dilution: adding water lowers the assay
        var c4 = new SimpleChemicalContainer(2000);
        var host4 = new StubHost(c4, Set.of("REACTOR", "MIXES"));
        var engine4 = engine(host4);
        c4.setTemperature(20);
        c4.insert("aluminium", 27);
        c4.insert("nitric_acid", 252);
        c4.setPurity("nitric_acid", 0.95);
        engine4.tick();
        check("aluminium passivated before dilution", engine4.getActiveReaction() == null);
        c4.insert("water", 300);
        c4.setTemperature(20);
        engine4.tick();
        check("diluting with water ends the passivation "
                        + "(nitric assay now " + String.format("%.2f", c4.getPurity("nitric_acid")) + ")",
                "aluminium_dilute_nitric".equals(engine4.getActiveReaction()));
    }

    /** 硝基苯还原、碘量滴定、水杨酸路线 */
    private static void organicRoundThree()
    {
        var c = new SimpleChemicalContainer(400000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = engine(host);
        c.setTemperature(160);
        c.insert("nitrobenzene", 123.1);
        c.insert("hydrogen", 6.0);
        c.insert("iron_trichloride", 1.0);
        engine.tick();
        check("nitrobenzene reduction matches", "nitrobenzene_reduction".equals(engine.getActiveReaction()));
        for (int i = 0; i < 700; i++) engine.tick();
        check("aniline produced (purity " + String.format("%.2f", c.getPurity("aniline")) + ")",
                c.getMass("aniline") > 80);

        var c2 = new SimpleChemicalContainer(1000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.insert("iodine", 253.8);
        c2.insert("sodium_thiosulfate", 316.2);
        engine2.tick();
        check("iodometric titration matches", "iodine_titration".equals(engine2.getActiveReaction()));
        for (int i = 0; i < 250; i++) engine2.tick();
        check("iodide formed, iodine consumed",
                c2.getMass("sodium_iodide") > 200 && c2.getMass("iodine") < 1);

        // phenol -> phenoxide -> salicylate -> salicylic acid
        var c3 = new SimpleChemicalContainer(400000);
        var host3 = new StubHost(c3, Set.of("REACTOR", "MIXES"));
        var engine3 = engine(host3);
        c3.insert("phenol", 94.1);
        c3.insert("sodium_hydroxide", 40.0);
        c3.setPurity("sodium_hydroxide", 0.95);
        for (int i = 0; i < 220; i++) engine3.tick();
        check("sodium phenoxide formed", c3.getMass("sodium_phenoxide") > 100);
        c3.setTemperature(130);
        c3.insert("carbon_dioxide", 44.0);
        for (int i = 0; i < 900; i++) engine3.tick();
        check("sodium salicylate formed (Kolbe-Schmitt)", c3.getMass("sodium_salicylate") > 100);
        c3.setTemperature(25);
        c3.insert("hydrochloric_acid", 36.5);
        c3.setPurity("hydrochloric_acid", 0.2);
        for (int i = 0; i < 250; i++) engine3.tick();
        check("salicylic acid liberated", c3.getMass("salicylic_acid") > 80);
    }

    /** 制发烟硝酸 + 油脂皂化 + 甲苯硝化 + 氨基酸成盐 */
    private static void fumingNitricAndSoap()
    {
        // KNO3 + conc H2SO4 -> 98 % nitric acid
        var c = new SimpleChemicalContainer(1000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = engine(host);
        c.setTemperature(60);
        c.insert("potassium_nitrate", 101.1);
        c.setPurity("potassium_nitrate", 0.95);
        c.insert("sulfuric_acid", 98.1);
        c.setPurity("sulfuric_acid", 0.95);
        engine.tick();
        check("fuming nitric acid reaction matches", "fuming_nitric_acid".equals(engine.getActiveReaction()));
        for (int i = 0; i < 450; i++) engine.tick();
        check("produced nitric acid at ~98 % purity ("
                        + String.format("%.2f", c.getPurity("nitric_acid")) + ", "
                        + String.format("%.1f", c.getMass("nitric_acid")) + " g)",
                c.getMass("nitric_acid") > 50 && c.getPurity("nitric_acid") > 0.95);

        // fat + lye -> glycerin + soap (needs heat + stirring)
        var c2 = new SimpleChemicalContainer(2000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        host2.stirring = true;
        var engine2 = engine(host2);
        c2.setTemperature(90);
        c2.insert("glyceryl_tristearate", 891.5);
        c2.insert("sodium_hydroxide", 120.0);
        c2.setPurity("sodium_hydroxide", 0.95);
        engine2.tick();
        check("fat saponification matches", "fat_saponification".equals(engine2.getActiveReaction()));
        for (int i = 0; i < 1000; i++) engine2.tick();
        check("soap (sodium stearate) formed", c2.getMass("sodium_stearate") > 500);
        check("glycerin released", c2.getMass("glycerin") > 50);

        // toluene nitration
        var c3 = new SimpleChemicalContainer(1000);
        var host3 = new StubHost(c3, Set.of("REACTOR"));
        var engine3 = engine(host3);
        c3.setTemperature(60);
        c3.insert("toluene", 92.1);
        c3.setPurity("toluene", 0.95);
        c3.insert("nitric_acid", 63.0);
        c3.setPurity("nitric_acid", 0.7);
        c3.insert("sulfuric_acid", 10.0);
        c3.setPurity("sulfuric_acid", 0.95);
        engine3.tick();
        check("toluene nitration matches", "toluene_nitration".equals(engine3.getActiveReaction()));

        // amino acid salt formation
        var c4 = new SimpleChemicalContainer(500);
        var host4 = new StubHost(c4, Set.of("REACTOR", "MIXES"));
        var engine4 = engine(host4);
        c4.insert("glycine", 75.1);
        c4.insert("hydrochloric_acid", 36.5);
        c4.setPurity("hydrochloric_acid", 0.2);
        engine4.tick();
        check("glycine salt matches", "glycine_salt".equals(engine4.getActiveReaction()));
    }

    /** 稀释放热与"不能把水倒进浓硫酸" */
    private static void dilutionSafety()
    {
        var water = new SimpleChemicalContainer(1000);
        water.insert("water", 200);
        double heat = com.chemical.chemistry.DilutionSafety.heatDelta("sulfuric_acid", 0.98, water);
        check("pouring conc sulfuric acid into water heats up (+" + String.format("%.0f", heat) + " C)", heat > 40);
        check("acid into water is not the dangerous direction",
                !com.chemical.chemistry.DilutionSafety.waterIntoConcentratedAcid("sulfuric_acid", 0.98, water));

        var acid = new SimpleChemicalContainer(1000);
        acid.insert("sulfuric_acid", 200);
        acid.setPurity("sulfuric_acid", 0.98);
        double heat2 = com.chemical.chemistry.DilutionSafety.heatDelta("water", 1.0, acid);
        check("pouring water into conc acid is dangerous (+" + String.format("%.0f", heat2) + " C)",
                heat2 > 100 && com.chemical.chemistry.DilutionSafety.waterIntoConcentratedAcid("water", 1.0, acid));
    }

    /** 排水法集气：气体进入含水的开口集气瓶，水被排出 */
    private static void gasDisplacement()
    {
        var bottle = new SimpleChemicalContainer(500);
        bottle.insert("water", 300);
        double left = ReactionEngine.captureGas(bottle,
                com.chemical.chemistry.SubstanceManager.getOrThrow("carbon_dioxide"), 0.5);
        check("gas captured by water-filled bottle (left " + String.format("%.3f", left) + " g)", left < 1e-6);
        check("carbon dioxide stored", bottle.getMass("carbon_dioxide") > 0.49);
        check("water displaced (排水法) - water left " + String.format("%.1f", bottle.getMass("water")) + " g",
                bottle.getMass("water") < 290);
        check("capture did not exceed bottle capacity", bottle.getTotalVolume() <= 500 + 1e-6);
    }

    private static ReactionEngine engine(StubHost host)
    {
        return new ReactionEngine(host);
    }

    private static void reactorBasics()
    {
        var c = new SimpleChemicalContainer(1000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);

        // dilute nitric acid: nitration must NOT match (needs >= 68 %)
        c.setTemperature(60);
        c.insert("benzene", 78);
        c.insert("nitric_acid", 63);
        c.setPurity("nitric_acid", 0.30);
        c.insert("sulfuric_acid", 10);
        c.setPurity("sulfuric_acid", 0.95);
        engine.tick();
        check("nitration rejected with dilute nitric acid", engine.getActiveReaction() == null);

        // concentrated acid: nitration matches
        SimpleChemicalContainer c2 = new SimpleChemicalContainer(1000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setTemperature(60);
        c2.insert("benzene", 78);
        c2.insert("nitric_acid", 63);
        c2.setPurity("nitric_acid", 0.68);
        c2.insert("sulfuric_acid", 10);
        c2.setPurity("sulfuric_acid", 0.95);
        engine2.tick();
        check("nitration accepted with 68% nitric acid",
                "benzene_nitration".equals(engine2.getActiveReaction()));

        // esterification needs concentrated catalyst
        SimpleChemicalContainer c3 = new SimpleChemicalContainer(1000);
        var host3 = new StubHost(c3, Set.of("REACTOR"));
        var engine3 = engine(host3);
        c3.setTemperature(80);
        c3.insert("ethanol", 46);
        c3.setPurity("ethanol", 0.95);
        c3.insert("acetic_acid", 60);
        c3.setPurity("acetic_acid", 0.95);
        c3.insert("sulfuric_acid", 5);
        c3.setPurity("sulfuric_acid", 0.5);
        engine3.tick();
        check("esterification rejected with dilute catalyst", engine3.getActiveReaction() == null);

        c3.setPurity("sulfuric_acid", 0.95);
        engine3.tick();
        check("esterification accepted with concentrated catalyst",
                "esterification".equals(engine3.getActiveReaction()));
    }

    private static void passivation()
    {
        // aluminium + concentrated nitric acid: passivated, no reaction
        var c = new SimpleChemicalContainer(1000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        c.setTemperature(20);
        c.insert("aluminium", 27);
        c.insert("nitric_acid", 252);
        c.setPurity("nitric_acid", 0.68);
        engine.tick();
        check("aluminium passivated by 68% nitric acid", engine.getActiveReaction() == null);

        // dilute acid: reacts
        SimpleChemicalContainer c2 = new SimpleChemicalContainer(1000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setTemperature(20);
        c2.insert("aluminium", 27);
        c2.insert("nitric_acid", 252);
        c2.setPurity("nitric_acid", 0.15);
        engine2.tick();
        check("aluminium reacts with dilute nitric acid",
                "aluminium_dilute_nitric".equals(engine2.getActiveReaction()));

        // concentrated sulfuric acid also passivates iron
        SimpleChemicalContainer c3 = new SimpleChemicalContainer(1000);
        var host3 = new StubHost(c3, Set.of("REACTOR", "MIXES"));
        var engine3 = engine(host3);
        c3.setTemperature(20);
        c3.insert("iron", 56);
        c3.insert("sulfuric_acid", 98);
        c3.setPurity("sulfuric_acid", 0.95);
        engine3.tick();
        check("iron passivated by concentrated sulfuric acid", engine3.getActiveReaction() == null);
    }

    private static void azeotropeDistillation()
    {
        var still = new SimpleChemicalContainer(1000);
        var receiver = new SimpleChemicalContainer(1000);
        var host = new StubHost(still, Set.of("REACTOR", "DISTILLS", "CONDENSES"));
        host.neighbor = receiver;
        var engine = engine(host);

        still.setTemperature(100);
        still.insert("water", 60);
        still.insert("ethanol", 60);
        still.setPurity("ethanol", 0.95);

        for (int i = 0; i < 300; i++) engine.tick();

        double distilled = receiver.getMass("ethanol");
        double distilledWater = receiver.getMass("water");
        check("distillation produced distillate (ethanol " + String.format("%.1f", distilled) + " g)",
                distilled > 0);
        check("distillate rich in ethanol but below azeotrope (purity "
                        + String.format("%.3f", receiver.getPurity("ethanol")) + ")",
                receiver.getPurity("ethanol") <= 0.956 + 1e-6 && receiver.getPurity("ethanol") > 0.8);
        check("azeotrope co-distils water (" + String.format("%.1f", distilledWater) + " g)", distilledWater > 0);
    }

    private static void precipitation()
    {
        var c = new SimpleChemicalContainer(1000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        c.insert("silver_nitrate", 170);
        c.setPurity("silver_nitrate", 0.95);
        c.insert("sodium_chloride", 58.5);
        c.setPurity("sodium_chloride", 0.95);
        for (int i = 0; i < 300; i++) engine.tick();
        check("silver chloride precipitate formed", c.getMass("silver_chloride") > 100);
        check("sodium nitrate co-product formed", c.getMass("sodium_nitrate") > 50);
    }
}
