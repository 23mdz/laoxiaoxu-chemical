package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.ReactionEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;

/**
 * Headless chemistry scenarios: purity gating, passivation, azeotropic
 * distillation and precipitation, executed against containers without a world.
 * The P2.4 ignition chain also places real fire/lava/torch blocks in the
 * server level, so the "is there an ignition source" predicate is checked
 * against actual world state instead of a stub.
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

    public static int run(ServerLevel level)
    {
        ChemicalMod.LOGGER.info("=== Chemical chemistry self-test ===");
        elementData();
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
        groundDissolution();
        roundSevenReactions();
        roundTenReactions();
        pipeBranching();
        placementPriority();
        machineSettings();
        phMeasurement();
        energyBalance();
        kineticsAndEquilibrium();
        conditionGates();
        visualEffects();
        condenserEfficiency();
        receiverOverflow();
        compressorBoost();
        odeMigrationChecks();
        odeCoverage();
        catalystDeactivation();
        solventSystem();
        compatMapping();
        pressureSafety();
        overpressureExplosion();
        combustionEstimates();
        fertilizerAndHazardInference();
        sarEffectCoverage();
        compactorRules();
        ignitionChain(level);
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
        lossLedgerNoSilentLoss();
        batchLedgerTraceability();
        challengeBookAndCommand(level);
        engineBenchmark();
        ChemicalMod.LOGGER.info("=== chemistry self-test done, {} failure(s) ===", FAILURES);
        return FAILURES;
    }

    /**
     * V14 client fix: in the headless Forge server the element table must load
     * through FML's mod file (the same route a production client uses), and
     * the startup path must end at 208 authored + 62 element substances = 270.
     */
    private static void elementData()
    {
        var elements = com.chemical.chemistry.ElementRegistry.lastLoadReport();
        check("element data loads 60 elements (got " + elements.elements()
                        + ", errors=" + elements.errors().size() + ")",
                elements.elements() == 60 && elements.ok());
        var layers = com.chemical.chemistry.SubstanceLayersRegistry.lastLoadReport();
        check("element substances load 62 records (got " + layers.substances()
                        + ", errors=" + layers.errors().size() + ")",
                layers.substances() == 62 && layers.ok());
        var substances = com.chemical.chemistry.ElementSubstances.lastLoadReport();
        check("element adapter registers 62 substances (registered=" + substances.registered()
                        + ", skipped=" + substances.skipped() + ")",
                substances.registered() == 62 && substances.skipped() == 0 && substances.ok());
        int total = com.chemical.chemistry.SubstanceManager.all().size();
        // The persistent config directory may carry guessed substances from
        // earlier self-test runs (generated.json); subtract those entries so
        // the shipped 208 + 62 element records are what is asserted here.
        int configEntries = configSubstanceEntries();
        check("substance manager holds 270 shipped+element substances (total=" + total
                        + ", config=" + configEntries + ")",
                total - configEntries == 270 && total >= 270);
        check("element_fe resolves through the real startup load path",
                com.chemical.chemistry.SubstanceManager.get("element_fe").isPresent()
                        && com.chemical.chemistry.SubstanceManager.get("oxygen_dioxygen").isPresent());
    }

    private static int configSubstanceEntries()
    {
        try
        {
            java.nio.file.Path dir = net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get()
                    .resolve("chemical").resolve("substances");
            if (!java.nio.file.Files.isDirectory(dir)) return 0;
            int count = 0;
            try (var files = java.nio.file.Files.list(dir))
            {
                for (java.nio.file.Path file : files
                        .filter(java.nio.file.Files::isRegularFile)
                        .filter(path -> path.toString().endsWith(".json"))
                        .sorted().toList())
                {
                    var root = com.google.gson.JsonParser.parseString(
                            java.nio.file.Files.readString(file));
                    var arr = root.isJsonArray() ? root.getAsJsonArray()
                            : root.getAsJsonObject().getAsJsonArray("substances");
                    if (arr != null) count += arr.size();
                }
            }
            return count;
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.debug("config substance count unavailable: {}", e.toString());
            return 0;
        }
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
        // salicylic acid + acetic anhydride -> aspirin (50..100 C: hold 70 C)
        var c = new SimpleChemicalContainer(4000);
        var host = new StubHost(c, Set.of("REACTOR"));
        var engine = engine(host);
        c.setTemperature(70);
        c.insert("salicylic_acid", 138.1);
        c.insert("acetic_anhydride", 102.1);
        c.insert("sulfuric_acid", 3.0);
        c.setPurity("sulfuric_acid", 0.95);
        runHeld(host, engine, 650, 70.0);
        check("aspirin produced (" + String.format("%.1f", c.getMass("acetylsalicylic_acid"))
                        + " g, purity " + String.format("%.2f", c.getPurity("acetylsalicylic_acid"))
                        + ", T " + String.format("%.0f", c.getTemperature()) + " C)",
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
        runHeld(host, engine, 900, 30.0);
        check("ammonolysis gives acetamide (" + String.format("%.1f", c.getMass("acetamide"))
                        + " g, T " + String.format("%.0f", c.getTemperature()) + " C)",
                c.getMass("acetamide") > 50);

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
        runHeld(host4, engine4, 900, 300.0);
        check("isopropanol oxidised to acetone (" + String.format("%.1f", c4.getMass("acetone"))
                        + " g, catalyst " + String.format("%.2f", c4.getMass("copper")) + " g, T "
                        + String.format("%.0f", c4.getTemperature()) + " C)",
                c4.getMass("acetone") > 1.5);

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

        // polyethylene from ethene (180..300 C: hold 200 C against the exotherm)
        var c4 = new SimpleChemicalContainer(400000);
        var host4 = new StubHost(c4, Set.of("REACTOR"));
        var engine4 = engine(host4);
        c4.setTemperature(200);
        c4.insert("ethene", 28.1);
        c4.setPurity("ethene", 0.95);
        c4.insert("iron_trichloride", 1.0);
        runHeld(host4, engine4, 900, 200.0);
        check("polyethylene formed (" + String.format("%.1f", c4.getMass("polyethylene"))
                        + " g, T " + String.format("%.0f", c4.getTemperature()) + " C)",
                c4.getMass("polyethylene") > 3.0);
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

        // cold dilute alkali + chlorine -> bleach (20..40 C: hold 30 C)
        var c2 = new SimpleChemicalContainer(400000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setTemperature(25);
        c2.insert("chlorine", 71.0);
        c2.insert("sodium_hydroxide", 80.0);
        runHeld(host2, engine2, 600, 35.0);
        check("sodium hypochlorite formed ("
                        + String.format("%.1f", c2.getMass("sodium_hypochlorite")) + " g, T "
                        + String.format("%.0f", c2.getTemperature()) + " C)",
                c2.getMass("sodium_hypochlorite") > 50);

        // baking soda decomposes when heated (>= 100 C: hold 150 C)
        var c3 = new SimpleChemicalContainer(400000);
        var host3 = new StubHost(c3, Set.of("REACTOR"));
        var engine3 = engine(host3);
        c3.setSealed(true);
        c3.setTemperature(150);
        c3.insert("sodium_bicarbonate", 168.0);
        for (int i = 0; i < 450; i++)
        {
            holdTemperature(host3, 150.0);
            engine3.tick();
        }
        check("sodium carbonate left behind ("
                        + String.format("%.1f", c3.getMass("sodium_carbonate")) + " g, T "
                        + String.format("%.0f", c3.getTemperature()) + " C)",
                c3.getMass("sodium_carbonate") > 90);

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
        runHeld(host, engine, 1500, 25.0);
        check("electrolysis gives hydrogen and oxygen (H2 " + String.format("%.1f", c.getMass("hydrogen"))
                        + " g, O2 " + String.format("%.1f", c.getMass("oxygen")) + " g, T "
                        + String.format("%.0f", c.getTemperature()) + " C)",
                c.getMass("hydrogen") > 2.0 && c.getMass("oxygen") > 15.0);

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
        runHeld(host3, engine3, 450, 850.0);
        check("molten salt electrolysis runs (sodium "
                        + String.format("%.1f", c3.getMass("sodium")) + " g, T "
                        + String.format("%.0f", c3.getTemperature()) + " C)",
                c3.getMass("sodium") > 20);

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
        runHeld(host, engine, 300, 25.0);
        check("copper displaces silver from silver nitrate ("
                        + String.format("%.1f", c.getMass("silver")) + " g silver)",
                c.getMass("silver") > 100);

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
        runHeld(host3, engine3, 300, 25.0);
        check("aluminium displaces copper ("
                        + String.format("%.1f", c3.getMass("copper")) + " g copper)",
                c3.getMass("copper") > 50);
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
            check("vessel yields to a held pipe",
                    com.chemical.interaction.VesselInteractions.yieldsToPlacement(stack, null));
        }
        check("pump toggles with a bare hand",
                com.chemical.block.PumpBlock.shouldToggle(net.minecraft.world.item.ItemStack.EMPTY));

        if (vesselItem != null)
        {
            var vesselStack = new net.minecraft.world.item.ItemStack(vesselItem);
            var capability = vesselStack.getCapability(
                    com.chemical.container.ChemicalContainerCapability.CAPABILITY).orElse(null);
            // B6: an empty container must be able to scoop from a filled vessel,
            // so it no longer short-circuits to placement at this gate; when
            // there is nothing to scoop, VesselInteractions.handle falls through
            // to PASS (verified in ContainerSelfTest), which keeps placement.
            check("an empty vessel item no longer yields at the placement gate",
                    capability != null
                            && !com.chemical.interaction.VesselInteractions.yieldsToPlacement(
                                    vesselStack, capability));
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
    }

    /** 动力学：温度/催化剂/搅拌影响速率，可逆反应停在部分转化。 */
    private static void kineticsAndEquilibrium()
    {
        // data-driven reversible reaction ships correctly
        var so2 = com.chemical.reaction.ReactionRegistry.get("sulfur_dioxide_water");
        check("sulfur dioxide + water is reversible", so2.isPresent() && so2.get().kinetics() != null
                && so2.get().kinetics().reversible());

        // P2/P3.6: every stoichiometric entry must be integrated by the ODE kernel;
        // a channel reaction carries the kinetics on its channels instead of the
        // top level, so both shapes are counted as ODE coverage.
        int ode = 0;
        int total = 0;
        int channels = 0;
        for (Reaction r : ReactionRegistry.all())
        {
            if (r.isOperation()) continue;
            total++;
            if (r.hasChannels())
            {
                boolean allOde = true;
                for (Reaction.Channel channel : r.channels())
                {
                    channels++;
                    if (channel.kinetics() == null || channel.kinetics().solver() != Reaction.Solver.ODE)
                        allOde = false;
                }
                if (allOde) ode++;
                continue;
            }
            if (r.kinetics() != null && r.kinetics().solver() == Reaction.Solver.ODE) ode++;
        }
        check("all " + total + " stoichiometric reactions use solver=ode (" + ode + "; "
                + channels + " channels)", total > 100 && ode == total);

        // reversible esterification driven from the product side: the reverse
        // elementary step produces ethanol, but the ester is not fully consumed
        // (Keq ~ 2.9 at 353 K) -- the kernel stops at the equilibrium
        var vessel = new SimpleChemicalContainer(5000);
        vessel.insert("ethyl_acetate", 88.0); // 1 mol
        vessel.insert("water", 18.0);         // 1 mol
        vessel.insert("sulfuric_acid", 1.0);
        vessel.setPurity("sulfuric_acid", 0.95);
        vessel.setTemperature(80.0);
        var host = new StubHost(vessel, Set.of("REACTOR")).withHeaterPower(90.0);
        var engine = engine(host);
        for (int i = 0; i < 4000; i++) engine.tick();
        double ethanol = vessel.getMass("ethanol");
        double ester = vessel.getMass("ethyl_acetate");
        double acetic = vessel.getMass("acetic_acid");
        check("reverse esterification reaches an equilibrium (ethanol "
                        + String.format("%.1f", ethanol) + " g, ester left "
                        + String.format("%.1f", ester) + " g, acetic acid "
                        + String.format("%.1f", acetic) + " g)",
                ethanol > 14.0 && ester > 20.0 && ester < 88.0 && acetic > 10.0);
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

    /**
     * P2.2/P2.3: combustion enthalpy -> TNT equivalent, and the over-pressure
     * threshold that turns a vent into a blast.
     */
    private static void overpressureExplosion()
    {
        double tntPerKg = com.chemical.chemistry.ExplosiveGroups.TNT_KJ_PER_KG;
        double h2Tnt = com.chemical.chemistry.ExplosiveGroups.tntKgPerMol("hydrogen");
        double ch4Tnt = com.chemical.chemistry.ExplosiveGroups.tntKgPerMol("methane");
        check("explosive group table has H2/CH4/CO/C2H4/C2H2",
                h2Tnt > 0 && ch4Tnt > 0
                        && com.chemical.chemistry.ExplosiveGroups.tntKgPerMol("carbon_monoxide") > 0
                        && com.chemical.chemistry.ExplosiveGroups.tntKgPerMol("ethene") > 0
                        && com.chemical.chemistry.ExplosiveGroups.tntKgPerMol("ethyne") > 0);
        check("hydrogen TNT equivalent is 286 kJ/mol / 4184",
                Math.abs(h2Tnt - 286.0 / tntPerKg) < 1e-9);
        check("methane TNT equivalent is 890 kJ/mol / 4184",
                Math.abs(ch4Tnt - 890.0 / tntPerKg) < 1e-9);
        boolean sourced = true;
        for (var group : com.chemical.chemistry.ExplosiveGroups.all())
            if (group.source().isBlank() || !"ESTIMATED".equals(group.confidence())
                    || Math.abs(group.tntKgPerMol()
                        - group.combustionEnthalpyKjPerMol() / tntPerKg) > 1e-9)
                sourced = false;
        check("every explosive group has source/confidence and tnt = Hc/4184", sourced);
        check("gas without combustion data falls back to 0 kg TNT",
                com.chemical.chemistry.ExplosiveGroups.tntKgPerMol("oxygen") == 0.0
                        && com.chemical.chemistry.ExplosiveGroups.tntKgPerMol("unobtainium") == 0.0);

        double threshold = com.chemical.chemistry.SafetyRegistry.pressureLimitKpa()
                * com.chemical.chemistry.Safety.OVERPRESSURE_EXPLOSION_FACTOR;

        // H2/CH4 mixture: the equivalent is weighted by gas mole fraction.
        var mix = new SimpleChemicalContainer(500);
        mix.setSealed(true);
        mix.insert("hydrogen", 0.02);
        mix.insert("methane", 0.02);
        double mixBase = com.chemical.chemistry.PressureModel.pressureKpa(mix);
        mix.setPressureBoostKpa(Math.max(0.0, threshold - mixBase + 1.0));
        double h2Moles = 0.02 / 2.016;
        double ch4Moles = 0.02 / 16.04;
        double expectedMix = (h2Moles * h2Tnt + ch4Moles * ch4Tnt) / (h2Moles + ch4Moles);
        double mixKg = com.chemical.chemistry.Safety.overpressureExplosionKg(mix);
        check("H2/CH4 over-pressure equivalent is mole-fraction weighted ("
                        + String.format("%.4f", mixKg) + " kg)",
                Math.abs(mixKg - expectedMix) < 1e-9);

        // Threshold: at 1.2x the limit the vent path still applies.
        var edge = new SimpleChemicalContainer(500);
        edge.setSealed(true);
        edge.insert("hydrogen", 0.02);
        double edgeBase = com.chemical.chemistry.PressureModel.pressureKpa(edge);
        edge.setPressureBoostKpa(Math.max(0.0, threshold - edgeBase - 1.0));
        check("below 1.2x pressure limit no explosion equivalent",
                com.chemical.chemistry.Safety.overpressureExplosionKg(edge) == 0.0);
        edge.setPressureBoostKpa(Math.max(0.0, threshold - edgeBase + 1.0));
        double edgeKg = com.chemical.chemistry.Safety.overpressureExplosionKg(edge);
        check("above 1.2x pressure limit produces a blast ("
                        + String.format("%.3f", edgeKg) + " kg)",
                Math.abs(edgeKg - h2Tnt) < 1e-9);

        // A trace of combustible gas mixed with inert gas keeps the 0.05 kg floor.
        var trace = new SimpleChemicalContainer(500);
        trace.setSealed(true);
        trace.insert("nitrogen", 0.5);
        trace.insert("hydrogen", 0.001);
        double traceBase = com.chemical.chemistry.PressureModel.pressureKpa(trace);
        trace.setPressureBoostKpa(Math.max(0.0, threshold - traceBase + 1.0));
        double traceKg = com.chemical.chemistry.Safety.overpressureExplosionKg(trace);
        check("trace combustible gas yields the 0.05 kg minimum ("
                        + String.format("%.4f", traceKg) + " kg)",
                Math.abs(traceKg - com.chemical.chemistry.Safety.MIN_OVERPRESSURE_TNT_KG) < 1e-9);

        // No combustion data -> 0, so the caller keeps the ordinary vent.
        var inert = new SimpleChemicalContainer(500);
        inert.setSealed(true);
        inert.insert("oxygen", 0.5);
        inert.setPressureBoostKpa(threshold + 50.0);
        check("gas without combustion data keeps the vent path",
                com.chemical.chemistry.Safety.overpressureExplosionKg(inert) == 0.0);

        var open = new SimpleChemicalContainer(500);
        open.insert("hydrogen", 0.02);
        open.setPressureBoostKpa(threshold + 50.0);
        check("unsealed vessel never arms the over-pressure blast",
                com.chemical.chemistry.Safety.overpressureExplosionKg(open) == 0.0);
    }

    /**
     * V7.1: the combustion-heat estimator, its TNT equivalent fallback and the
     * provenance labels written into the incident report.
     */
    private static void combustionEstimates()
    {
        var propane = com.chemical.chemistry.SubstanceManager.get("propane");
        check("propane is registered for the combustion estimate", propane.isPresent());
        if (propane.isPresent())
        {
            var estimate = com.chemical.chemistry.CombustionHeatEstimator
                    .estimateComposition(propane.get());
            check("propane formula estimate is ESTIMATED ("
                            + String.format("%.1f", estimate.deltaHcKjPerMol()) + " kJ/mol)",
                    estimate.known()
                            && com.chemical.chemistry.CombustionHeatEstimator.ESTIMATED
                            .equals(estimate.label()));
            double literature = 2221.5;
            check("propane estimate stays inside the 30% literature window",
                    estimate.known()
                            && Math.abs(estimate.deltaHcKjPerMol() - literature) / literature <= 0.30);
            var resolved = com.chemical.chemistry.ExplosiveGroups.resolve("propane");
            check("estimated propane gets a positive TNT equivalent",
                    resolved.estimated() && resolved.tntKgPerMol() > 0.0);
            check("estimated propane equivalent is Hc/4184",
                    Math.abs(resolved.tntKgPerMol()
                            - estimate.deltaHcKjPerMol()
                            / com.chemical.chemistry.ExplosiveGroups.TNT_KJ_PER_KG) < 1e-12);

            var vessel = new SimpleChemicalContainer(1000);
            vessel.insert("propane", 0.441);
            var equivalent = com.chemical.chemistry.Safety.flammableGasEquivalent(vessel);
            check("estimated gas contributes to the ignition equivalent ("
                            + String.format("%.5f", equivalent.kg()) + " kg)",
                    equivalent.kg() > 0.0
                            && com.chemical.chemistry.CombustionHeatEstimator.ESTIMATED
                            .equals(equivalent.source()));
        }

        var methane = com.chemical.chemistry.SubstanceManager.get("methane");
        check("methane is registered for the literature tier", methane.isPresent());
        if (methane.isPresent())
        {
            var authored = com.chemical.chemistry.CombustionHeatEstimator.estimate(methane.get());
            check("authored methane combustion property is LITERATURE",
                    authored.known() && authored.confidence()
                            == com.chemical.chemistry.hazard.Confidence.LITERATURE);
            var resolved = com.chemical.chemistry.ExplosiveGroups.resolve("methane");
            check("the literature table wins over the methane estimate",
                    resolved.literature()
                            && Math.abs(resolved.deltaHcKjPerMol() - 890.0) < 1e-9);
        }

        var oxygen = com.chemical.chemistry.SubstanceManager.get("oxygen");
        check("oxygen is registered", oxygen.isPresent());
        if (oxygen.isPresent())
            check("oxygen has no combustion estimate",
                    !com.chemical.chemistry.CombustionHeatEstimator
                            .estimateComposition(oxygen.get()).known());
        check("oxygen resolves to no TNT equivalent",
                !com.chemical.chemistry.ExplosiveGroups.resolve("oxygen").known());

        var water = com.chemical.chemistry.SubstanceManager.get("water");
        check("water is registered", water.isPresent());
        if (water.isPresent())
            check("water has no combustion estimate",
                    !com.chemical.chemistry.CombustionHeatEstimator
                            .estimateComposition(water.get()).known());
    }

    /**
     * V7.2/V7.3: fertiliser N/P/K inference and the expanded hazard rules.
     * Pure table/API checks (no world); every value is recomputed from the
     * shipped formula data.
     */
    private static void fertilizerAndHazardInference()
    {
        var urea = com.chemical.chemistry.SubstanceManager.get("urea");
        check("V7.2 urea is registered for fertiliser inference", urea.isPresent());
        if (urea.isPresent())
        {
            var profile = com.chemical.chemistry.FertilizerInference.infer(urea.get());
            check("urea is N-dominant with 46.6 wt% N ("
                            + String.format("%.2f", profile.nitrogenPercent()) + " wt%)",
                    profile.grade() == com.chemical.chemistry.FertilizerInference.Grade.N_DOMINANT
                            && Math.abs(profile.nitrogenPercent() - 46.6466) < 0.01);
            check("urea reaches strength 5", profile.strength() == 5);
            check("urea feeds leafy crops", profile.cropUses().contains(
                    com.chemical.chemistry.FertilizerInference.CropUse.LEAFY));
            check("fertiliser inference is marked ESTIMATED",
                    profile.confidence() == com.chemical.chemistry.hazard.Confidence.ESTIMATED);
        }

        var saltpeter = com.chemical.chemistry.SubstanceManager.get("potassium_nitrate");
        if (saltpeter.isPresent())
        {
            var profile = com.chemical.chemistry.FertilizerInference.infer(saltpeter.get());
            check("V7.2 potassium nitrate is COMPOUND (N + K, "
                            + String.format("%.2f", profile.totalNutrientPercent()) + " wt%)",
                    profile.grade() == com.chemical.chemistry.FertilizerInference.Grade.COMPOUND
                            && profile.majorNutrients().size() == 2);
            check("potassium nitrate reaches strength 5 and feeds fruit/stress crops",
                    profile.strength() == 5
                            && profile.cropUses().contains(
                                    com.chemical.chemistry.FertilizerInference.CropUse.FRUIT)
                            && profile.cropUses().contains(
                                    com.chemical.chemistry.FertilizerInference.CropUse.STRESS));
        }
        else check("V7.2 potassium nitrate is registered", false);

        var phosphoric = com.chemical.chemistry.SubstanceManager.get("phosphoric_acid");
        if (phosphoric.isPresent())
        {
            var profile = com.chemical.chemistry.FertilizerInference.infer(phosphoric.get());
            check("V7.2 phosphoric acid is P-dominant (31.6 wt% P)",
                    profile.grade() == com.chemical.chemistry.FertilizerInference.Grade.P_DOMINANT
                            && Math.abs(profile.phosphorusPercent() - 31.6081) < 0.01);
            check("V7.2 P fertilisers feed roots and flowers",
                    profile.cropUses().contains(
                            com.chemical.chemistry.FertilizerInference.CropUse.ROOT)
                            && profile.cropUses().contains(
                                    com.chemical.chemistry.FertilizerInference.CropUse.FLOWER_FRUIT));
        }

        var water = com.chemical.chemistry.SubstanceManager.get("water");
        if (water.isPresent())
        {
            var profile = com.chemical.chemistry.FertilizerInference.infer(water.get());
            check("V7.2 a formula without N/P/K is UNKNOWN, not guessed",
                    !profile.known()
                            && profile.confidence() == com.chemical.chemistry.hazard.Confidence.UNKNOWN
                            && profile.grade() == com.chemical.chemistry.FertilizerInference.Grade.NONE
                            && profile.strength() == 0
                            && profile.cropUses().isEmpty());
        }
        check("V7.2 an unparseable formula is UNKNOWN",
                !com.chemical.chemistry.FertilizerInference.infer("v72_bad", "Zz9").known());

        check("V7.3 the shipped hazard table has at least 25 rules ("
                        + com.chemical.chemistry.hazard.HazardClassifier.ruleCount() + ")",
                com.chemical.chemistry.hazard.HazardClassifier.ruleCount() >= 25);

        var hf = new com.chemical.api.Substance("v73_hf", "HF", "HF", "HF",
                com.chemical.api.SubstanceState.GAS, 0xFFFFFFFF, 1.0, 20.0, -83.0, 20.0,
                Set.of("toxic", "corrosive"));
        check("V7.3 HF is classified as FLUORIDE by inhalation",
                com.chemical.chemistry.hazard.HazardClassifier.classify(hf).toxicClass()
                        == com.chemical.chemistry.hazard.ToxicClass.FLUORIDE
                        && com.chemical.chemistry.hazard.HazardClassifier.classify(hf).route()
                        == com.chemical.chemistry.hazard.Route.INHALE);

        var h2s = com.chemical.chemistry.HazardRegistry.assessment("hydrogen_sulfide");
        check("V7.3 hydrogen sulfide is a level-5 ASPHYXIANT",
                h2s.toxicClass() == com.chemical.chemistry.hazard.ToxicClass.ASPHYXIANT
                        && h2s.toxicLevel() == 5 && h2s.route()
                        == com.chemical.chemistry.hazard.Route.INHALE);

        var no2 = com.chemical.chemistry.HazardRegistry.assessment("nitrogen_dioxide");
        check("V7.3 nitrogen dioxide is a PULMONARY_IRRITANT",
                no2.toxicClass() == com.chemical.chemistry.hazard.ToxicClass.PULMONARY_IRRITANT
                        && no2.route() == com.chemical.chemistry.hazard.Route.INHALE);

        var so3 = com.chemical.chemistry.HazardRegistry.assessment("sulfur_trioxide");
        check("V7.3 sulfur trioxide is corrosive and reactive",
                so3.toxicClass() == com.chemical.chemistry.hazard.ToxicClass.PULMONARY_IRRITANT
                        && so3.corrosiveLevel() == 4 && so3.reactiveLevel() == 2);

        var iodine = com.chemical.chemistry.HazardRegistry.assessment("iodine");
        check("V7.3 solid iodine is known and CORROSIVE_GAS",
                iodine.isKnown()
                        && iodine.toxicClass() == com.chemical.chemistry.hazard.ToxicClass.CORROSIVE_GAS);

        var nitro = com.chemical.chemistry.HazardRegistry.assessment("nitrobenzene");
        check("V7.3 nitrobenzene uses the authored nitro structure (SYSTEMIC_POISON)",
                nitro.toxicClass() == com.chemical.chemistry.hazard.ToxicClass.SYSTEMIC_POISON
                        && nitro.toxicLevel() == 4);

        var naf = new com.chemical.api.Substance("v73_naf", "NaF", "NaF", "NaF",
                com.chemical.api.SubstanceState.SOLID, 0xFFFFFFFF, 1.0, 42.0, 993.0, 1700.0,
                Set.of("toxic"));
        check("V7.3 sodium fluoride is FLUORIDE",
                com.chemical.chemistry.hazard.HazardClassifier.classify(naf).toxicClass()
                        == com.chemical.chemistry.hazard.ToxicClass.FLUORIDE);

        var kcn = new com.chemical.api.Substance("v73_kcn", "KCN", "KCN", "KCN",
                com.chemical.api.SubstanceState.SOLID, 0xFFFFFFFF, 1.0, 65.0, 634.0, 1625.0,
                Set.of("toxic"));
        check("V7.3 potassium cyanide is an ASPHYXIANT by ingestion",
                com.chemical.chemistry.hazard.HazardClassifier.classify(kcn).toxicClass()
                        == com.chemical.chemistry.hazard.ToxicClass.ASPHYXIANT
                        && com.chemical.chemistry.hazard.HazardClassifier.classify(kcn).route()
                        == com.chemical.chemistry.hazard.Route.INGEST);

        var nan3 = new com.chemical.api.Substance("v73_nan3", "NaN3", "NaN3", "NaN3",
                com.chemical.api.SubstanceState.SOLID, 0xFFFFFFFF, 1.0, 65.0, 275.0, 300.0,
                Set.of("toxic"));
        check("V7.3 sodium azide is reactive 5",
                com.chemical.chemistry.hazard.HazardClassifier.classify(nan3).reactiveLevel() == 5);

        var ncl3 = new com.chemical.api.Substance("v73_ncl3", "NCl3", "NCl3", "NCl3",
                com.chemical.api.SubstanceState.GAS, 0xFFFFFFFF, 1.0, 120.0, -40.0, 71.0,
                Set.of("toxic"));
        check("V7.3 nitrogen trichloride is reactive 5 and toxic 4",
                com.chemical.chemistry.hazard.HazardClassifier.classify(ncl3).reactiveLevel() == 5
                        && com.chemical.chemistry.hazard.HazardClassifier.classify(ncl3).toxicLevel() == 4);

        var peroxide = new com.chemical.api.Substance("v73_bpo", "C14H10O4", "BPO", "BPO",
                com.chemical.api.SubstanceState.SOLID, 0xFFFFFFFF, 1.3, 242.0, 105.0, 300.0,
                Set.of("oxidizer"));
        var peroxideExtras = new com.chemical.core.species.impl.SpeciesExtras(
                java.util.List.of("peroxide"), java.util.List.of(), java.util.List.of(), java.util.List.of());
        check("V7.3 an authored peroxide tag classifies the organic peroxide",
                com.chemical.chemistry.hazard.HazardClassifier
                        .classify(peroxide, null, peroxideExtras).reactiveLevel() == 4);

        try
        {
            int before = com.chemical.chemistry.hazard.HazardClassifier.ruleCount();
            com.chemical.chemistry.hazard.HazardClassifier.extendRulesJson(
                    "{\"rules\":[{\"id\":\"v73_selftest_extra\","
                            + "\"match\":{\"formula_regex\":\"^Zz8$\"},"
                            + "\"output\":{\"toxic\":2}}]}", "selftest");
            check("V7.3 a data-pack document can append rules ("
                            + before + " -> " + com.chemical.chemistry.hazard.HazardClassifier.ruleCount() + ")",
                    com.chemical.chemistry.hazard.HazardClassifier.ruleCount() == before + 1);
        }
        finally
        {
            com.chemical.chemistry.hazard.HazardClassifier.reload();
        }
        check("V7.3 reload restores the shipped rule table ("
                        + com.chemical.chemistry.hazard.HazardClassifier.ruleCount() + ")",
                com.chemical.chemistry.hazard.HazardClassifier.ruleCount() >= 25);
    }

    /**
     * V7.5: data-driven solid compactor. The rules are pure Java and are also
     * covered by JUnit; this run additionally checks the live registry handles,
     * the item NBT product and the container -> powder selection path.
     */
    private static void compactorRules()
    {
        com.chemical.block.compactor.CompactorRules.reload();
        var press = com.chemical.block.compactor.CompactorRules.press();
        check("V7.5 compactor rules loaded (" + com.chemical.block.compactor.CompactorRules.ruleCount()
                        + " explicit rules)",
                com.chemical.block.compactor.CompactorRules.ruleCount() >= 30);
        check("V7.5 press pressure is 6000 kPa (" + press.pressureKpa() + ")",
                Math.abs(press.pressureKpa() - 6000.0) < 1e-9);
        check("V7.5 die capacity is 400 mL (" + press.dieVolumeMl() + ")",
                Math.abs(press.dieVolumeMl() - 400.0) < 1e-9);
        check("V7.5 compaction ratio is 0.65 (" + press.compactionRatio() + ")",
                Math.abs(press.compactionRatio() - 0.65) < 1e-9);

        var sulfurRule = com.chemical.block.compactor.CompactorRules.ruleFor("sulfur");
        check("V7.5 sulfur is an allowed explosion-precursor powder",
                sulfurRule.allowed() && sulfurRule.explosivePrecursor());
        check("V7.5 silver nitrate is denied by the rules",
                !com.chemical.block.compactor.CompactorRules.ruleFor("silver_nitrate").allowed());

        var batch = com.chemical.block.compactor.CompactorRules.evaluate("sulfur", 2.07, 200.0);
        check("V7.5 200 g of sulfur is accepted", batch.ok());
        if (batch.ok())
        {
            check("V7.5 block mass equals the charge (" + batch.batch().massG() + " g)",
                    Math.abs(batch.batch().massG() - 200.0) < 1e-9);
            check("V7.5 loose volume is mass/density ("
                            + String.format(java.util.Locale.ROOT, "%.1f", batch.batch().looseVolumeMl())
                            + " mL)",
                    Math.abs(batch.batch().looseVolumeMl() - 200.0 / 2.07) < 1e-6);
            check("V7.5 block volume is loose x ratio ("
                            + String.format(java.util.Locale.ROOT, "%.1f", batch.batch().blockVolumeMl())
                            + " mL)",
                    Math.abs(batch.batch().blockVolumeMl() - 200.0 / 2.07 * 0.65) < 1e-6);
            check("V7.5 required/applied pressure is 3000/6000 kPa",
                    Math.abs(batch.batch().requiredPressureKpa() - 3000.0) < 1e-9
                            && Math.abs(batch.batch().appliedPressureKpa() - 6000.0) < 1e-9);
        }

        check("V7.5 carbon carries a data-driven fuel value ("
                        + com.chemical.block.compactor.CompactorRules.fuelTicks("carbon", 100.0)
                        + " ticks for 100 g)",
                Math.abs(com.chemical.block.compactor.CompactorRules.fuelTicks("carbon", 100.0)
                        - 1200.0) < 1e-9);
        check("V7.5 polyethylene is die-capacity limited to 376 g ("
                        + com.chemical.block.compactor.CompactorRules.maxBlockMassG("polyethylene", 0.94)
                        + ")",
                Math.abs(com.chemical.block.compactor.CompactorRules.maxBlockMassG("polyethylene", 0.94)
                        - 376.0) < 1e-6);
        check("V7.5 400 g of polyethylene overfills the die",
                com.chemical.block.compactor.CompactorRules.evaluate("polyethylene", 0.94, 400.0).reason()
                        == com.chemical.block.compactor.CompactorRules.Reason.DIE_OVER_CAPACITY);
        check("V7.5 below-minimum charge is rejected",
                com.chemical.block.compactor.CompactorRules.evaluate("sulfur", 2.07, 4.9).reason()
                        == com.chemical.block.compactor.CompactorRules.Reason.BELOW_MIN_MASS);
        check("V7.5 above-maximum charge is rejected",
                com.chemical.block.compactor.CompactorRules.evaluate("sulfur", 2.07, 601.0).reason()
                        == com.chemical.block.compactor.CompactorRules.Reason.ABOVE_MAX_BLOCK_MASS);
        check("V7.5 an unknown id is rejected, not guessed",
                com.chemical.block.compactor.CompactorRules.evaluate("", 2.0, 100.0).reason()
                        == com.chemical.block.compactor.CompactorRules.Reason.UNKNOWN_SUBSTANCE);
        check("V7.5 a missing density is rejected, not guessed",
                com.chemical.block.compactor.CompactorRules.evaluate("sulfur", 0.0, 100.0).reason()
                        == com.chemical.block.compactor.CompactorRules.Reason.UNKNOWN_SUBSTANCE);

        // container -> single powder selection (the right-click path's first half)
        var empty = new SimpleChemicalContainer(1000);
        check("V7.5 an empty container is diagnosed as empty",
                com.chemical.block.CompactorBlock.inspect(empty).problem()
                        == com.chemical.block.compactor.CompactorRules.Reason.EMPTY);
        empty.insert("water", 100.0);
        check("V7.5 a liquid-only container has no powder",
                com.chemical.block.CompactorBlock.inspect(empty).problem()
                        == com.chemical.block.compactor.CompactorRules.Reason.NO_SOLID);
        var powder = new SimpleChemicalContainer(1000);
        powder.insert("sulfur", 200.0);
        var selection = com.chemical.block.CompactorBlock.inspect(powder);
        check("V7.5 one sulfur powder is selected (" + selection.substanceId() + ", "
                        + selection.massG() + " g)",
                selection.ok() && "sulfur".equals(selection.substanceId())
                        && Math.abs(selection.massG() - 200.0) < 1e-9);
        check("V7.5 the selected density comes from the substance ("
                        + selection.density() + ")",
                Math.abs(selection.density() - 2.07) < 1e-9);
        var mixed = new SimpleChemicalContainer(1000);
        mixed.insert("sulfur", 100.0);
        mixed.insert("carbon", 100.0);
        check("V7.5 a mixed powder is rejected",
                com.chemical.block.CompactorBlock.inspect(mixed).problem()
                        == com.chemical.block.compactor.CompactorRules.Reason.MIXED_SOLIDS);
        var unknown = new SimpleChemicalContainer(1000);
        unknown.insert("v75_not_a_substance", 10.0);
        check("V7.5 an unknown container substance is rejected",
                com.chemical.block.CompactorBlock.inspect(unknown).problem()
                        == com.chemical.block.compactor.CompactorRules.Reason.UNKNOWN_SUBSTANCE);

        // live registry handles and the item payload
        check("V7.5 compactor block is registered",
                com.chemical.ChemicalRegistries.COMPACTOR_BLOCK != null
                        && com.chemical.ChemicalRegistries.COMPACTOR_BLOCK.isPresent());
        check("V7.5 compactor item is registered",
                com.chemical.ChemicalRegistries.COMPACTOR_ITEM != null
                        && com.chemical.ChemicalRegistries.COMPACTOR_ITEM.isPresent());
        check("V7.5 compactor block entity type is registered",
                com.chemical.ChemicalRegistries.COMPACTOR_BLOCK_ENTITY != null
                        && com.chemical.ChemicalRegistries.COMPACTOR_BLOCK_ENTITY.isPresent());
        check("V7.5 compressed block is registered",
                com.chemical.ChemicalRegistries.COMPRESSED_BLOCK != null
                        && com.chemical.ChemicalRegistries.COMPRESSED_BLOCK.isPresent());
        check("V7.5 compressed block item is registered",
                com.chemical.ChemicalRegistries.COMPRESSED_BLOCK_ITEM != null
                        && com.chemical.ChemicalRegistries.COMPRESSED_BLOCK_ITEM.isPresent());
        check("V7.5 compressed block entity type is registered",
                com.chemical.ChemicalRegistries.COMPRESSED_BLOCK_ENTITY != null
                        && com.chemical.ChemicalRegistries.COMPRESSED_BLOCK_ENTITY.isPresent());

        ItemStack product = com.chemical.block.CompressedBlock.createStack("sulfur", 200.0, 2.07);
        net.minecraft.nbt.CompoundTag tag = product.getTag();
        check("V7.5 product carries substance/mass_g/density NBT",
                tag != null && "sulfur".equals(tag.getString("substance"))
                        && Math.abs(tag.getDouble("mass_g") - 200.0) < 1e-9
                        && Math.abs(tag.getDouble("density") - 2.07) < 1e-9);
        var loaded = com.chemical.block.CompressedBlock.Data.fromTag(tag);
        check("V7.5 product NBT round-trips ("
                        + String.format(java.util.Locale.ROOT, "%.1f", loaded.blockVolumeMl()) + " mL)",
                !loaded.isEmpty() && Math.abs(loaded.massG() - 200.0) < 1e-9);
        check("V7.5 malformed product NBT becomes empty instead of guessed",
                com.chemical.block.CompressedBlock.Data.fromTag(new net.minecraft.nbt.CompoundTag())
                        .isEmpty());

        ItemStack fuel = com.chemical.block.CompressedBlock.createStack("carbon", 100.0, 2.26);
        if (com.chemical.ChemicalRegistries.COMPRESSED_BLOCK_ITEM.get()
                instanceof com.chemical.block.CompressedBlock.Item item)
            check("V7.5 compressed carbon block burns for 1200 ticks ("
                            + item.getBurnTime(fuel, null) + ")",
                    item.getBurnTime(fuel, null) == 1200);
        else check("V7.5 compressed block item uses the custom fuel item", false);
    }

    /**
     * P2.4: flammable-gas TNT equivalent and the ignition-source search. The
     * gas side is pure container math; the source side places real blocks in
     * the running server level, one family at a time, and asks
     * {@link com.chemical.chemistry.ExplosionSafety#hasIgnitionSource} whether
     * the 3x3x3 neighbourhood sees them.
     */
    private static void ignitionChain(ServerLevel level)
    {
        double h2Tnt = com.chemical.chemistry.ExplosiveGroups.tntKgPerMol("hydrogen");
        double ch4Tnt = com.chemical.chemistry.ExplosiveGroups.tntKgPerMol("methane");

        // H2: 0.32 g = 0.1587 mol -> 0.01085 kg TNT, just above the 0.01 kg arm point.
        var hydrogen = new SimpleChemicalContainer(30000);
        hydrogen.insert("hydrogen", 0.32);
        double h2Kg = com.chemical.chemistry.Safety.flammableGasKg(hydrogen);
        check("H2 flammable gas is moles x tnt_kg_per_mol (" + String.format("%.5f", h2Kg) + " kg)",
                Math.abs(h2Kg - 0.32 / 2.016 * h2Tnt) < 1e-12);
        check("H2 above the 0.01 kg ignition threshold",
                h2Kg >= com.chemical.chemistry.Safety.MIN_IGNITION_TNT_KG);
        check("H2 below the sealed over-pressure floor is still an ignition hazard",
                h2Kg < com.chemical.chemistry.Safety.MIN_OVERPRESSURE_TNT_KG);

        // CH4: 1.604 g = 0.1 mol.
        var methane = new SimpleChemicalContainer(30000);
        methane.insert("methane", 1.604);
        double ch4Kg = com.chemical.chemistry.Safety.flammableGasKg(methane);
        check("CH4 flammable gas is moles x tnt_kg_per_mol (" + String.format("%.5f", ch4Kg) + " kg)",
                Math.abs(ch4Kg - 0.1 * ch4Tnt) < 1e-12);

        // Mixture: the equivalents add up by mole, the inert oxygen counts for nothing.
        var mixture = new SimpleChemicalContainer(30000);
        mixture.insert("hydrogen", 0.2016);
        mixture.insert("methane", 1.604);
        mixture.insert("oxygen", 10.0);
        double mixKg = com.chemical.chemistry.Safety.flammableGasKg(mixture);
        check("H2/CH4 mixture adds both equivalents and ignores inert gas ("
                        + String.format("%.5f", mixKg) + " kg)",
                Math.abs(mixKg - (0.1 * h2Tnt + 0.1 * ch4Tnt)) < 1e-12);

        // Sealing is irrelevant to the ignition chain: a leak is the hazard.
        hydrogen.setSealed(true);
        check("sealed and open vessels carry the same flammable equivalent",
                Math.abs(com.chemical.chemistry.Safety.flammableGasKg(hydrogen) - h2Kg) < 1e-12);

        // Data-driven: only known flammable gases contribute.
        var inert = new SimpleChemicalContainer(30000);
        inert.insert("oxygen", 5.0);
        check("gas without combustion data contributes no ignition equivalent",
                com.chemical.chemistry.Safety.flammableGasKg(inert) == 0.0);
        var unknown = new SimpleChemicalContainer(30000);
        unknown.insert("unobtainium_gas", 5.0);
        check("unknown gas contributes no ignition equivalent",
                com.chemical.chemistry.Safety.flammableGasKg(unknown) == 0.0);
        var liquid = new SimpleChemicalContainer(30000);
        liquid.insert("ethanol", 10.0);
        check("flammable liquid is not an ignition gas",
                com.chemical.chemistry.Safety.flammableGasKg(liquid) == 0.0);
        check("empty container has no ignition equivalent",
                com.chemical.chemistry.Safety.flammableGasKg(new SimpleChemicalContainer(500)) == 0.0);

        // The arm point itself: 0.1 g H2 is ~0.0034 kg, below the threshold.
        var trace = new SimpleChemicalContainer(30000);
        trace.insert("hydrogen", 0.1);
        check("trace H2 stays below the 0.01 kg ignition threshold",
                com.chemical.chemistry.Safety.flammableGasKg(trace)
                        < com.chemical.chemistry.Safety.MIN_IGNITION_TNT_KG);
        check("ignition threshold constant is 0.01 kg TNT",
                com.chemical.chemistry.Safety.MIN_IGNITION_TNT_KG == 0.01);

        if (level == null)
        {
            check("ignition-source test needs a server level", false);
            return;
        }

        BlockPos centre = new BlockPos(-40, 200, -40);
        clearIgnitionArea(level, centre);
        check("cleared test area has no ignition source",
                !com.chemical.chemistry.ExplosionSafety.hasIgnitionSource(level, centre));
        check("stone and water are not ignition sources",
                !ignitionAround(level, centre,
                        Blocks.STONE.defaultBlockState(), Blocks.WATER.defaultBlockState(), 1, 0, 0));

        check("adjacent fire is an ignition source",
                fireAround(level, centre, Blocks.NETHERRACK.defaultBlockState(),
                        Blocks.FIRE.defaultBlockState(), 1, 0, 0));
        check("adjacent soul fire is an ignition source",
                fireAround(level, centre, Blocks.SOUL_SOIL.defaultBlockState(),
                        Blocks.SOUL_FIRE.defaultBlockState(), -1, 0, 0));
        check("adjacent lava is an ignition source",
                ignitionAround(level, centre, Blocks.LAVA.defaultBlockState(), 0, 0, 1));
        check("adjacent campfire is an ignition source",
                ignitionAround(level, centre, Blocks.CAMPFIRE.defaultBlockState(), 0, -1, 0));
        check("adjacent soul campfire is an ignition source",
                ignitionAround(level, centre, Blocks.SOUL_CAMPFIRE.defaultBlockState(), 0, 1, 0));
        check("adjacent torch is an ignition source",
                ignitionAround(level, centre, Blocks.TORCH.defaultBlockState(), 1, 1, 0));
        check("adjacent wall torch is an ignition source",
                ignitionAround(level, centre, Blocks.WALL_TORCH.defaultBlockState(), -1, 1, 0));
        check("fire two blocks away is outside the 3x3x3 search",
                !fireAround(level, centre, Blocks.NETHERRACK.defaultBlockState(),
                        Blocks.FIRE.defaultBlockState(), 2, 0, 0));
        check("fire three blocks away is outside the 3x3x3 search",
                !fireAround(level, centre, Blocks.NETHERRACK.defaultBlockState(),
                        Blocks.FIRE.defaultBlockState(), 0, 0, 3));
    }

    /** Clears a 7x5x7 box so no leftover block can act as an ignition source. */
    private static void clearIgnitionArea(ServerLevel level, BlockPos centre)
    {
        for (int dx = -3; dx <= 3; dx++)
            for (int dy = -2; dy <= 2; dy++)
                for (int dz = -3; dz <= 3; dz++)
                    level.setBlock(centre.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 2);
    }

    /** Places one block, asks the predicate, then removes it again. */
    private static boolean ignitionAround(ServerLevel level, BlockPos centre, BlockState state,
                                          int dx, int dy, int dz)
    {
        BlockPos pos = centre.offset(dx, dy, dz);
        level.setBlock(pos, state, 2);
        boolean found = com.chemical.chemistry.ExplosionSafety.hasIgnitionSource(level, centre);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        return found;
    }

    /** Same as {@link #ignitionAround} but with two blocks in the neighbourhood. */
    private static boolean ignitionAround(ServerLevel level, BlockPos centre, BlockState first,
                                          BlockState second, int dx, int dy, int dz)
    {
        BlockPos pos = centre.offset(dx, dy, dz);
        level.setBlock(pos, first, 2);
        level.setBlock(pos.offset(0, 1, 0), second, 2);
        boolean found = com.chemical.chemistry.ExplosionSafety.hasIgnitionSource(level, centre);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(pos.offset(0, 1, 0), Blocks.AIR.defaultBlockState(), 2);
        return found;
    }

    /**
     * Fire needs a sturdy block below it (vanilla removes a floating fire in
     * {@code onPlace}), so the fire test places its support first and clears
     * both afterwards.
     */
    private static boolean fireAround(ServerLevel level, BlockPos centre, BlockState support,
                                      BlockState fire, int dx, int dy, int dz)
    {
        BlockPos floor = centre.offset(dx, dy - 1, dz);
        BlockPos pos = centre.offset(dx, dy, dz);
        level.setBlock(floor, support, 2);
        level.setBlock(pos, fire, 2);
        boolean found = com.chemical.chemistry.ExplosionSafety.hasIgnitionSource(level, centre);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(floor, Blocks.AIR.defaultBlockState(), 2);
        return found;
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
    private static void conditionGates()
    {
        var gate = new Reaction("test_ph_gated", "", "", "none",
                java.util.List.of(new Reaction.Amount("sodium_carbonate", 106, 0, 1, "container")),
                java.util.List.of(), java.util.List.of("REACTOR", "MIXES"), 20.0, Double.MAX_VALUE,
                false, false, false, 100, -57.0,
                new Reaction.Kinetics(0.5, 0.0, false, 1.0, java.util.Map.of(), Reaction.Solver.ODE),
                new Reaction.Condition(0, 2, 0, Double.MAX_VALUE),
                java.util.List.of(new Reaction.Amount("sodium_hydroxide", 106, 1, 1, "container")),
                0, java.util.List.of());
        ReactionRegistry.register(gate);

        try
        {
            // alkaline carbonate solution: pH > 2 -> the pH gate blocks the reaction
            var neutral = new SimpleChemicalContainer(2000);
            neutral.setTemperature(20);
            neutral.insert("water", 1000.0);
            neutral.insert("sodium_carbonate", 106.0);
            var host1 = new StubHost(neutral, Set.of("REACTOR", "MIXES"));
            var engine1 = engine(host1);
            for (int i = 0; i < 300; i++) engine1.tick();
            check("alkaline pH blocks the pH-gated reaction (carbonate "
                            + String.format("%.1f", neutral.getMass("sodium_carbonate")) + " g)",
                    Math.abs(neutral.getMass("sodium_carbonate") - 106.0) < 1.0);

            // acidic: add HCl -> pH ~1 -> the gate opens and the ODE network runs it
            var acidic = new SimpleChemicalContainer(2000);
            acidic.setTemperature(20);
            acidic.insert("water", 1000.0);
            acidic.insert("sodium_carbonate", 106.0);
            acidic.insert("hydrochloric_acid", 36.5);
            var host2 = new StubHost(acidic, Set.of("REACTOR", "MIXES"));
            var engine2 = engine(host2);
            for (int i = 0; i < 300; i++) engine2.tick();
            check("acidic pH opens the gate (carbonate "
                            + String.format("%.1f", acidic.getMass("sodium_carbonate")) + " g)",
                    acidic.getMass("sodium_carbonate") < 105.0);
        }
        finally
        {
            ReactionRegistry.remove("test_ph_gated");
        }
    }

    /** pH 条件门控：反应只在指定 pH 区间内发生。 */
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


    /**
     * P2 ODE coverage: registry ordering still honours priority, the shipped
     * urotropine example runs on the continuous kernel, and the legacy engine
     * NBT of an old save is ignored/reset on load.
     */
    private static void odeCoverage()
    {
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

        // registry ordering: explicit priority still decides which ODE reaction
        // is tried first (priority is only an ordering hint now, no preemption)
        Reaction priorityA = new Reaction("test_priority_a", "", "", "none",
                java.util.List.of(new Reaction.Amount("water", 18.0, 0, 1, "container")),
                java.util.List.of(), java.util.List.of("REACTOR"),
                20, 100, false, false, false, 100, 0.0,
                new Reaction.Kinetics(0.01, 0.0, false, 1.0, java.util.Map.of(), Reaction.Solver.ODE),
                null, java.util.List.of(new Reaction.Amount("sodium_chloride", 58.5, 1, 1, "container")),
                50, java.util.List.of());
        Reaction priorityB = new Reaction("test_priority_b", "", "", "none",
                java.util.List.of(new Reaction.Amount("water", 18.0, 0, 1, "container"),
                        new Reaction.Amount("sodium_chloride", 58.5, 0, 1, "container")),
                java.util.List.of(), java.util.List.of("REACTOR"),
                20, 100, false, false, false, 100, 0.0,
                new Reaction.Kinetics(0.01, 0.0, false, 1.0, java.util.Map.of(), Reaction.Solver.ODE),
                null, java.util.List.of(new Reaction.Amount("sodium_chloride", 58.5, 1, 1, "container")),
                0, java.util.List.of());
        ReactionRegistry.register(priorityA);
        ReactionRegistry.register(priorityB);
        try
        {
            var priorityVessel = new SimpleChemicalContainer(1000);
            priorityVessel.insert("water", 18.0);
            priorityVessel.insert("sodium_chloride", 58.5);
            priorityVessel.setTemperature(25);
            var priorityEngine = engine(new StubHost(priorityVessel, Set.of("REACTOR")));
            for (int i = 0; i < 5; i++) priorityEngine.tick();
            check("explicit priority wins over input count",
                    "test_priority_a".equals(priorityEngine.getActiveReaction()));
        }
        finally
        {
            ReactionRegistry.remove("test_priority_a");
            ReactionRegistry.remove("test_priority_b");
        }

        // old-save compatibility: a legacy engine tag is ignored and the engine
        // resets instead of resuming a one-shot state machine
        var legacy = new net.minecraft.nbt.CompoundTag();
        legacy.putInt("data_version", 1);
        legacy.putString("reaction", "esterification");
        legacy.putInt("step", 2);
        legacy.putInt("progress", 50);
        legacy.putInt("elapsed", 400);
        legacy.putInt("cooldown", 20);
        legacy.putString("cooldown_id", "esterification");
        var legacyContainer = new SimpleChemicalContainer(1000);
        legacyContainer.insert("water", 100.0);
        var legacyEngine = engine(new StubHost(legacyContainer, Set.of("REACTOR")));
        legacyEngine.load(legacy);
        check("legacy engine NBT is ignored and reset on load (active="
                        + legacyEngine.getActiveReaction() + ", phase='" + legacyEngine.getPhase() + "')",
                legacyEngine.getActiveReaction() == null && legacyEngine.getPhase().isEmpty());
    }

    /**
     * P2 catalyst deactivation: the charge decays first-order while the ODE
     * rate scales with its activity, so catalysis keeps working after the mass
     * drops below the stoichiometric amount; with the catalyst gone the reaction
     * stops instead of failing the old 99.9 % hasInput gate.
     */
    private static void catalystDeactivation()
    {
        var vessel = new SimpleChemicalContainer(5000);
        vessel.insert("ethanol", 46.0);
        vessel.setPurity("ethanol", 0.95);
        vessel.insert("acetic_acid", 60.0);
        vessel.setPurity("acetic_acid", 0.95);
        vessel.insert("sulfuric_acid", 5.0);
        vessel.setPurity("sulfuric_acid", 0.95);
        vessel.setTemperature(80.0);
        var host = new StubHost(vessel, Set.of("REACTOR")).withHeaterPower(90.0);
        var engine = engine(host);
        for (int i = 0; i < 1200; i++) engine.tick(); // 600 s of ODE
        double catalyst = vessel.getMass("sulfuric_acid");
        double ester = vessel.getMass("ethyl_acetate");
        check("catalysed esterification keeps running while the catalyst decays (catalyst "
                        + String.format("%.3f", catalyst) + " g left, ester "
                        + String.format("%.1f", ester) + " g)",
                catalyst > 0.1 && catalyst < 5.0 && ester > 30.0);

        // forcibly exhaust the catalyst: the reaction must stop, not continue
        // with an implicit catalyst
        double before = vessel.getMass("ethyl_acetate");
        vessel.extract("sulfuric_acid", vessel.getMass("sulfuric_acid"));
        for (int i = 0; i < 50; i++) engine.tick();
        double after = vessel.getMass("ethyl_acetate");
        check("catalyst exhaustion stops the ODE reaction (ester "
                        + String.format("%.2f", before) + " -> " + String.format("%.2f", after) + " g)",
                Math.abs(after - before) < 1e-3);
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

        // Claisen condensation (condensation runs at 60..150 C; hold 100 C)
        var c = new SimpleChemicalContainer(4000);
        var clHost = new StubHost(c, Set.of("REACTOR"));
        var clEngine = engine(clHost);
        c.setTemperature(80);
        c.insert("ethyl_acetate", 176.2);
        c.setPurity("ethyl_acetate", 0.95);
        c.insert("sodium_ethoxide", 68.1);
        c.setPurity("sodium_ethoxide", 0.9);
        runHeld(clHost, clEngine, 650, 100.0);
        check("ethyl acetoacetate formed ("
                        + String.format("%.1f", c.getMass("ethyl_acetoacetate")) + " g)",
                c.getMass("ethyl_acetoacetate") > 100);

        // peptide bond
        var c2 = new SimpleChemicalContainer(4000);
        var pepHost = new StubHost(c2, Set.of("REACTOR"));
        var pepEngine = engine(pepHost);
        c2.setTemperature(180);
        c2.insert("glycine", 75.1);
        c2.insert("glycine", 75.1);
        for (int i = 0; i < 950; i++) pepEngine.tick();
        check("dipeptide formed", c2.getMass("glycylglycine") > 100);

        // Friedel-Crafts acylation (20..60 C: hold 40 C against the exotherm;
        // large vessel so the HCl gas product has head space)
        var c3 = new SimpleChemicalContainer(400000);
        var acHost = new StubHost(c3, Set.of("REACTOR"));
        var acEngine = engine(acHost);
        c3.setTemperature(40);
        c3.insert("benzene", 78.1);
        c3.setPurity("benzene", 0.95);
        c3.insert("acetyl_chloride", 78.5);
        c3.setPurity("acetyl_chloride", 0.95);
        c3.insert("iron_trichloride", 1.0);
        runHeld(acHost, acEngine, 900, 40.0);
        check("acetophenone formed (" + String.format("%.1f", c3.getMass("acetophenone"))
                        + " g, T " + String.format("%.0f", c3.getTemperature()) + " C)",
                c3.getMass("acetophenone") > 6.0);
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

        // contact process: SO2 -> SO3 -> H2SO4 (400 C minimum: hold 450 C)
        var c2 = new SimpleChemicalContainer(400000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setTemperature(450);
        c2.insert("sulfur_dioxide", 64.1);
        c2.insert("oxygen", 16.0);
        c2.insert("iron_trichloride", 1.0);
        runHeld(host2, engine2, 650, 450.0);
        check("sulphur dioxide oxidised to trioxide ("
                        + String.format("%.1f", c2.getMass("sulfur_trioxide")) + " g, catalyst "
                        + String.format("%.2f", c2.getMass("iron_trichloride")) + " g left)",
                c2.getMass("sulfur_trioxide") > 2.0);
        c2.setTemperature(25);
        c2.insert("water", 18.0);
        runHeld(host2, engine2, 250, 25.0);
        check("sulphur trioxide gives sulfuric acid ("
                        + String.format("%.1f", c2.getMass("sulfuric_acid")) + " g, SO3 left "
                        + String.format("%.1f", c2.getMass("sulfur_trioxide")) + " g)",
                c2.getMass("sulfuric_acid") > 0.2);

        // NO2 + water -> nitric acid (hold 25 C against the exotherm)
        var c3 = new SimpleChemicalContainer(400000);
        var host3 = new StubHost(c3, Set.of("REACTOR", "MIXES"));
        var engine3 = engine(host3);
        c3.insert("nitrogen_dioxide", 138.0);
        c3.insert("water", 36.0);
        runHeld(host3, engine3, 350, 25.0);
        check("NO2 + water gives nitric acid ("
                        + String.format("%.1f", c3.getMass("nitric_acid")) + " g, NO2 left "
                        + String.format("%.1f", c3.getMass("nitrogen_dioxide")) + " g)",
                c3.getMass("nitric_acid") > 100);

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
        runHeld(host5, engine5, 450, 40.0);
        check("hydrolysis gives ethanol ("
                        + String.format("%.1f", c5.getMass("ethanol")) + " g, T "
                        + String.format("%.0f", c5.getTemperature()) + " C)",
                c5.getMass("ethanol") > 35);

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
    private static void groundDissolution()
    {
        var c = new SimpleChemicalContainer(2000);
        var host = new StubHost(c, Set.of("REACTOR", "MIXES"));
        var engine = engine(host);
        c.setTemperature(25);
        c.insert("water", 100);
        c.insert("potassium_nitrate", 20);
        c.setGround("potassium_nitrate", true);
        for (int i = 0; i < 250; i++) engine.tick();
        check("a ground solid dissolves in room-temperature water",
                c.isDissolved("potassium_nitrate"));

        var coarse = new SimpleChemicalContainer(2000);
        var coarseHost = new StubHost(coarse, Set.of("REACTOR", "MIXES"));
        var coarseEngine = engine(coarseHost);
        coarse.setTemperature(25);
        coarse.insert("water", 100);
        coarse.insert("potassium_nitrate", 20);
        for (int i = 0; i < 600; i++) coarseEngine.tick();
        check("a coarse solid does not dissolve without heat",
                !coarse.isDissolved("potassium_nitrate"));

        var groundNbt = c.serializeNBT();
        var reloaded = SimpleChemicalContainer.fromNbt(groundNbt, 2000);
        check("the ground state survives a container NBT round trip",
                reloaded.isGround("potassium_nitrate"));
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
        runHeld(host, engine, 400, 75.0);
        check("transesterification gives methyl acetate ("
                        + String.format("%.1f", c.getMass("methyl_acetate")) + " g)",
                c.getMass("methyl_acetate") > 5.0);

        var c2 = new SimpleChemicalContainer(400000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setSealed(true);
        c2.setTemperature(90);
        c2.insert("chloroethane", 64.5);
        c2.setPurity("chloroethane", 0.95);
        c2.insert("sodium_hydroxide", 40.0);
        c2.setPurity("sodium_hydroxide", 0.95);
        runHeld(host2, engine2, 450, 90.0);
        check("ethene released by elimination ("
                        + String.format("%.1f", c2.getMass("ethene")) + " g, T "
                        + String.format("%.0f", c2.getTemperature()) + " C)",
                c2.getMass("ethene") > 20);

        // styrene polymerisation (80..150 C: hold 100 C)
        var c3 = new SimpleChemicalContainer(2000);
        var host3 = new StubHost(c3, Set.of("REACTOR"));
        var engine3 = engine(host3);
        c3.setTemperature(100);
        c3.insert("styrene", 104.2);
        c3.setPurity("styrene", 0.9);
        c3.insert("iron_trichloride", 1.0);
        runHeld(host3, engine3, 600, 100.0);
        check("polystyrene formed by styrene polymerisation ("
                        + String.format("%.1f", c3.getMass("polystyrene")) + " g, T "
                        + String.format("%.0f", c3.getTemperature()) + " C)",
                c3.getMass("polystyrene") > 60);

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
        runHeld(host, engine, 300, 180.0);
        check("zinc + concentrated sulfuric acid ("
                        + String.format("%.1f", c.getMass("zinc_sulfate")) + " g zinc sulfate)",
                c.getMass("zinc_sulfate") > 20);

        var c2 = new SimpleChemicalContainer(1000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setTemperature(30);
        c2.insert("zinc", 65.4);
        c2.insert("sulfuric_acid", 98.1);
        c2.setPurity("sulfuric_acid", 0.2);
        runHeld(host2, engine2, 300, 30.0);
        check("zinc + dilute sulfuric acid ("
                        + String.format("%.1f", c2.getMass("zinc_sulfate")) + " g zinc sulfate)",
                c2.getMass("zinc_sulfate") > 20);

        var c3 = new SimpleChemicalContainer(1000);
        var host3 = new StubHost(c3, Set.of("REACTOR", "MIXES"));
        var engine3 = engine(host3);
        c3.insert("copper", 64);
        c3.insert("nitric_acid", 252);
        c3.setPurity("nitric_acid", 0.7);
        runHeld(host3, engine3, 300, 25.0);
        check("copper + concentrated nitric acid ("
                        + String.format("%.1f", c3.getMass("copper_nitrate")) + " g copper nitrate)",
                c3.getMass("copper_nitrate") > 20);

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
        runHeld(host4, engine4, 40, 25.0);
        check("diluting with water ends the passivation "
                        + "(nitric assay now " + String.format("%.2f", c4.getPurity("nitric_acid"))
                        + ", aluminium nitrate " + String.format("%.1f", c4.getMass("aluminium_nitrate"))
                        + " g)",
                c4.getMass("aluminium_nitrate") > 100);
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
        runHeld(host, engine, 900, 150.0);
        check("aniline produced (" + String.format("%.1f", c.getMass("aniline"))
                        + " g, purity " + String.format("%.2f", c.getPurity("aniline"))
                        + ", catalyst " + String.format("%.2f", c.getMass("iron_trichloride"))
                        + " g, T " + String.format("%.0f", c.getTemperature()) + " C)",
                c.getMass("aniline") > 15);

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

        // phenol -> phenoxide -> salicylate -> salicylic acid (Kolbe-Schmitt
        // needs >= 125 C: hold 130 C; acidification then runs at 25 C)
        var c3 = new SimpleChemicalContainer(400000);
        var host3 = new StubHost(c3, Set.of("REACTOR", "MIXES"));
        var engine3 = engine(host3);
        c3.insert("phenol", 94.1);
        c3.insert("sodium_hydroxide", 40.0);
        c3.setPurity("sodium_hydroxide", 0.95);
        runHeld(host3, engine3, 220, 30.0);
        check("sodium phenoxide formed", c3.getMass("sodium_phenoxide") > 100);
        // dry the phenoxide: the phenol + NaOH step releases one mole of water and
        // the ODE network would otherwise convert the added CO2 into carbonic acid
        // (carbon_dioxide_water runs in parallel with Kolbe-Schmitt)
        c3.extract("water", c3.getMass("water"));
        c3.setTemperature(130);
        c3.insert("carbon_dioxide", 44.0);
        runHeld(host3, engine3, 900, 130.0);
        check("sodium salicylate formed (Kolbe-Schmitt) ("
                        + String.format("%.1f", c3.getMass("sodium_salicylate")) + " g, T "
                        + String.format("%.0f", c3.getTemperature()) + " C)",
                c3.getMass("sodium_salicylate") > 100);
        c3.setTemperature(25);
        c3.insert("hydrochloric_acid", 36.5);
        c3.setPurity("hydrochloric_acid", 0.2);
        runHeld(host3, engine3, 400, 25.0);
        check("salicylic acid liberated ("
                        + String.format("%.1f", c3.getMass("salicylic_acid")) + " g)",
                c3.getMass("salicylic_acid") > 80);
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
        runHeld(host3, engine3, 300, 60.0);
        check("toluene nitration gives nitrotoluene ("
                        + String.format("%.1f", c3.getMass("nitrotoluene")) + " g)",
                c3.getMass("nitrotoluene") > 5.0);

        // amino acid salt formation (completes in one ODE step: check the salt)
        var c4 = new SimpleChemicalContainer(500);
        var host4 = new StubHost(c4, Set.of("REACTOR", "MIXES"));
        var engine4 = engine(host4);
        c4.insert("glycine", 75.1);
        c4.insert("hydrochloric_acid", 36.5);
        c4.setPurity("hydrochloric_acid", 0.2);
        runHeld(host4, engine4, 40, 25.0);
        check("glycine salt formed ("
                        + String.format("%.1f", c4.getMass("glycine_hydrochloride")) + " g glycine hydrochloride)",
                c4.getMass("glycine_hydrochloride") > 90);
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

    /**
     * Isothermal test batch: the scenario keeps the vessel at its documented
     * working temperature (what a mantle + cooling jacket does for the player)
     * so the check measures the ODE conversion instead of the vessel's own heat
     * capacity. The reaction enthalpy is still integrated by the kernel, it just
     * cannot knock the batch out of its temperature window within the test.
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

        // concentrated acid: nitration runs (the gate opens, then the ODE makes
        // nitrobenzene; 1000 mL is enough for the liquid batch, the gas head space
        // is not part of this check)
        SimpleChemicalContainer c2 = new SimpleChemicalContainer(400000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setTemperature(60);
        c2.insert("benzene", 78);
        c2.insert("nitric_acid", 63);
        c2.setPurity("nitric_acid", 0.68);
        c2.insert("sulfuric_acid", 10);
        c2.setPurity("sulfuric_acid", 0.95);
        runHeld(host2, engine2, 300, 60.0);
        check("nitration accepted with 68% nitric acid ("
                        + String.format("%.1f", c2.getMass("nitrobenzene")) + " g nitrobenzene)",
                c2.getMass("nitrobenzene") > 10);

        // esterification needs concentrated catalyst
        SimpleChemicalContainer c3 = new SimpleChemicalContainer(400000);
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
        runHeld(host3, engine3, 400, 80.0);
        check("esterification accepted with concentrated catalyst ("
                        + String.format("%.1f", c3.getMass("ethyl_acetate")) + " g ethyl acetate)",
                c3.getMass("ethyl_acetate") > 10);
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

        // dilute acid: reacts (the ODE run completes within the first tick, so
        // check the product instead of the transient active-reaction id)
        SimpleChemicalContainer c2 = new SimpleChemicalContainer(1000);
        var host2 = new StubHost(c2, Set.of("REACTOR", "MIXES"));
        var engine2 = engine(host2);
        c2.setTemperature(20);
        c2.insert("aluminium", 27);
        c2.insert("nitric_acid", 252);
        c2.setPurity("nitric_acid", 0.15);
        runHeld(host2, engine2, 40, 25.0);
        check("aluminium reacts with dilute nitric acid ("
                        + String.format("%.1f", c2.getMass("aluminium_nitrate")) + " g aluminium nitrate)",
                c2.getMass("aluminium_nitrate") > 150);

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

    /**
     * V7.4 SAR coverage: eighteen rules over eighteen effect categories, every
     * category reachable through the tag fallback, the new categories ESTIMATED
     * (never dressed up as literature), no match UNKNOWN, hand-written drugs win,
     * and a data pack can append a dimension and its rule.
     */
    private static void sarEffectCoverage()
    {
        com.chemical.core.effect.SarEngine.reload();
        java.util.List<String> dimensions = com.chemical.core.effect.SarEngine.dimensionIds();
        check("V7.4 the SAR table ships eighteen rules ("
                        + com.chemical.core.effect.SarEngine.ruleCount() + ")",
                com.chemical.core.effect.SarEngine.ruleCount() == 18);
        check("V7.4 the SAR table declares eighteen dimensions (" + dimensions.size() + ")",
                dimensions.size() == 18);
        check("V7.4 the eight dose dimensions keep their design order",
                dimensions.subList(0, 8).equals(com.chemical.core.effect.EffectRegistry.BUILTIN_DIMENSIONS));
        check("V7.4 all ten SAR-only categories are declared",
                dimensions.containsAll(java.util.List.of("anti_inflammatory", "antitussive", "anticholinergic",
                        "diuretic", "beta_blocker", "antidepressant", "anticonvulsant", "anticoagulant",
                        "hypoglycemic", "local_anesthetic")));

        check("V7.4 beta-lactam tags infer antibiotic level 3",
                level(java.util.List.of("beta_lactam", "carboxyl"), "antibiotic") == 3);
        check("V7.4 benzodiazepine tags infer sedative level 3",
                level(java.util.List.of("aromatic", "amide", "benzodiazepine"), "sedative") == 3);
        check("V7.4 tryptamine tags infer hallucinogen level 2",
                level(java.util.List.of("aromatic", "amine", "tryptamine"), "hallucinogen") == 2);
        check("V7.4 ergoline tags infer hallucinogen level 3",
                level(java.util.List.of("aromatic", "amine", "amide", "ergoline"), "hallucinogen") == 3);
        check("V7.4 morphinan tags infer antitussive level 3",
                level(java.util.List.of("aromatic", "ether", "amine", "hydroxyl"), "antitussive") == 3);
        check("V7.4 tropane tags infer anticholinergic level 3",
                level(java.util.List.of("amine", "ester", "tropane"), "anticholinergic") == 3);
        check("V7.4 primary sulfonamide tags infer diuretic level 2",
                level(java.util.List.of("aromatic", "sulfonamide"), "diuretic") == 2);
        check("V7.4 aryloxypropanolamine tags infer beta-blocker level 2",
                level(java.util.List.of("aromatic", "ether", "amine", "hydroxyl", "propanolamine"),
                        "beta_blocker") == 2);
        check("V7.4 tricyclic tags infer antidepressant level 2",
                level(java.util.List.of("aromatic", "amine", "tricyclic"), "antidepressant") == 2);
        check("V7.4 barbiturate tags infer anticonvulsant level 3",
                level(java.util.List.of("amide", "barbiturate"), "anticonvulsant") == 3);
        check("V7.4 coumarin tags infer anticoagulant level 2",
                level(java.util.List.of("aromatic", "ester", "hydroxyl", "coumarin"), "anticoagulant") == 2);
        check("V7.4 sulfonylurea tags infer hypoglycemic level 2",
                level(java.util.List.of("aromatic", "sulfonylurea"), "hypoglycemic") == 2);
        check("V7.4 aspirin tags also report anti-inflammatory level 3",
                level(java.util.List.of("aromatic", "ester", "carboxyl"), "anti_inflammatory") == 3);
        check("V7.4 benzocaine tags also report local-anaesthetic level 3",
                level(java.util.List.of("aromatic", "ester", "amine"), "local_anesthetic") == 3);
        check("V7.4 a new category is ESTIMATED, never literature",
                com.chemical.core.effect.SarEngine.infer(java.util.List.of("aromatic", "sulfonamide"))
                        .confidence("diuretic") == com.chemical.core.effect.SarEngine.Confidence.ESTIMATED);
        check("V7.4 an unmatched tag set stays UNKNOWN",
                com.chemical.core.effect.SarEngine.infer(java.util.List.of("no_such_group")).isUnknown());
        check("V7.4 a hand-written drug id wins over the SAR tags",
                com.chemical.core.effect.SarEngine.infer("aspirin",
                        java.util.List.of("aromatic", "ester", "carboxyl")).handwritten());

        com.chemical.core.effect.SarEngine.addRulesJson("""
                {
                  "dimensions": [{"id": "radiation"}],
                  "rules": [{"id": "selftest_radiation_probe", "confidence": "ESTIMATED",
                             "tags": {"all": ["selftest_radiation"]}, "effects": {"radiation": 1}}]
                }
                """, "selftest:v74");
        check("V7.4 a data pack appends one dimension (18 -> 19)",
                com.chemical.core.effect.SarEngine.dimensionCount() == 19);
        check("V7.4 the appended dimension participates in inference",
                level(java.util.List.of("selftest_radiation"), "radiation") == 1);
        com.chemical.core.effect.SarEngine.reload();
        check("V7.4 reload restores the shipped eighteen dimensions",
                com.chemical.core.effect.SarEngine.dimensionCount() == 18);
    }

    /**
     * V10.5 no silent loss: a real {@code FluidTransport} transfer and a full
     * receiver are booked in a {@code LossLedger}; the total mass must not move
     * and the unexplained remainder must be reported instead of zeroed.
     */
    private static void lossLedgerNoSilentLoss()
    {
        // (1) a real liquid transfer into a partly free receiver
        SimpleChemicalContainer source = new SimpleChemicalContainer(200);
        SimpleChemicalContainer receiver = new SimpleChemicalContainer(60);
        source.insert("water", 120.0);
        double before = ledgerMass(source) + ledgerMass(receiver);
        double movedMl = com.chemical.chemistry.FluidTransport.transferLiquid(source, receiver, 200.0);
        double after = ledgerMass(source) + ledgerMass(receiver);
        check("V10.5 FluidTransport moves part of the feed (" + String.format("%.1f", movedMl) + " mL)",
                movedMl > 0.0 && movedMl < 120.0);
        check("V10.5 the transfer conserves the total mass", Math.abs(after - before) <= 1e-6);
        com.chemical.chemistry.LossLedger transfer = new com.chemical.chemistry.LossLedger()
                .addInput("pipe feed", 120.0)
                .addOutput("receiver", receiver.getMass("water"))
                .addInventory("pipe holdup", source.getMass("water"));
        check("V10.5 output plus holdup covers the feed", transfer.balanced(1e-6));
        check("V10.5 a balanced ledger has no unaccounted gap",
                Math.abs(transfer.unaccounted()) <= 1e-6);

        // (2) blocked pipe / full receiver: everything stays in the pipe
        SimpleChemicalContainer blockedSource = new SimpleChemicalContainer(200);
        SimpleChemicalContainer fullReceiver = new SimpleChemicalContainer(100);
        fullReceiver.insert("water", 100.0);
        blockedSource.insert("water", 50.0);
        double blockedBefore = ledgerMass(blockedSource) + ledgerMass(fullReceiver);
        double blockedMoved = com.chemical.chemistry.FluidTransport.transferLiquid(
                blockedSource, fullReceiver, 50.0);
        check("V10.5 a full receiver accepts nothing", Math.abs(blockedMoved) <= 1e-9);
        check("V10.5 the blocked transfer conserves the total mass",
                Math.abs(ledgerMass(blockedSource) + ledgerMass(fullReceiver) - blockedBefore) <= 1e-6);
        com.chemical.chemistry.LossLedger blocked = new com.chemical.chemistry.LossLedger()
                .addInput("pipe feed", 50.0)
                .addOutput("receiver", blockedMoved)
                .addInventory("pipe holdup", blockedSource.getMass("water"));
        check("V10.5 the blocked pipe is balanced with the holdup booked",
                blocked.balanced(1e-6));
        check("V10.5 the blocked pipe books the whole input as holdup",
                Math.abs(blockedSource.getMass("water") - 50.0) <= 1e-6);

        // (3) overflow is a visible sink; an unexplained gap is never zeroed
        com.chemical.chemistry.LossLedger overflow = new com.chemical.chemistry.LossLedger()
                .addInput("reaction output", 120.0)
                .addOutput("receiver", 100.0)
                .addVisibleSink("overflow spill", 20.0);
        check("V10.5 overflow booked as a visible sink balances", overflow.balanced(1e-6));
        check("V10.5 the visible sink keeps its mass",
                Math.abs(overflow.totalVisibleSink() - 20.0) <= 1e-6);
        com.chemical.chemistry.LossLedger unexplained = new com.chemical.chemistry.LossLedger()
                .addInput("reaction output", 120.0)
                .addOutput("receiver", 100.0);
        check("V10.5 an unexplained gap is not balanced", !unexplained.balanced(1e-6));
        check("V10.5 the unexplained gap is reported, never zeroed",
                Math.abs(unexplained.unaccounted() - 20.0) <= 1e-6
                        && unexplained.describe().contains("unaccounted=20.000000"));
    }

    /** Sum of every stored substance in one container. */
    private static double ledgerMass(IChemicalContainer container)
    {
        double grams = 0.0;
        for (String id : container.getContents().keySet()) grams += container.getMass(id);
        return grams;
    }

    /**
     * V10-05 batch traceability: a finished batch books input, output and the
     * visible sink, the unaccounted gap is reported rather than clamped,
     * capacity drops are counted, the ledger survives NBT and clear() resets it.
     */
    private static void batchLedgerTraceability()
    {
        com.chemical.chemistry.BatchLedger ledger = new com.chemical.chemistry.BatchLedger(3);
        check("V10-05 a new batch ledger is empty",
                ledger.size() == 0 && ledger.last() == null
                        && ledger.droppedCount() == 0 && ledger.allBalanced(1e-6));
        ledger.add("esterification", 100L, 200L, 100.0, 99.0, 1.0);
        ledger.add("oxidation", 210L, 300L, 50.0, 49.5, 0.5);
        check("V10-05 two batches are recorded in order with their visible sink",
                ledger.size() == 2
                        && "esterification".equals(ledger.entries().get(0).reactionId())
                        && "oxidation".equals(ledger.last().reactionId())
                        && Math.abs(ledger.last().visibleSink() - 0.5) <= 1e-9);
        check("V10-05 visible sink mass accumulates across batches",
                Math.abs(ledger.visibleSinkMass() - 1.5) <= 1e-9);
        check("V10-05 a batch whose output plus visible sink covers the input is balanced",
                ledger.allBalanced(1e-6) && Math.abs(ledger.last().unaccounted()) <= 1e-9);
        ledger.add("unexplained", 310L, 400L, 20.0, 18.0, 0.0);
        check("V10-05 an unexplained gap is reported and never clamped",
                Math.abs(ledger.last().unaccounted() - 2.0) <= 1e-9
                        && !ledger.last().balanced(1e-6) && !ledger.allBalanced(1e-6));

        com.chemical.chemistry.BatchLedger bounded = new com.chemical.chemistry.BatchLedger(2);
        bounded.add("first", 0L, 1L, 1.1, 1.0, 0.1);
        bounded.add("second", 1L, 2L, 2.2, 2.0, 0.2);
        bounded.add("third", 2L, 3L, 3.3, 3.0, 0.3);
        check("V10-05 a full ledger drops the oldest batch and counts it",
                bounded.size() == 2 && bounded.droppedCount() == 1
                        && "second".equals(bounded.entries().get(0).reactionId())
                        && "third".equals(bounded.last().reactionId()));

        com.chemical.chemistry.BatchLedger copy =
                com.chemical.chemistry.BatchLedger.fromNbt(ledger.serialize());
        check("V10-05 NBT roundtrip keeps batches, visible sink and unaccounted gap",
                copy.size() == 3
                        && "unexplained".equals(copy.last().reactionId())
                        && Math.abs(copy.visibleSinkMass() - 1.5) <= 1e-9
                        && Math.abs(copy.last().unaccounted() - 2.0) <= 1e-9
                        && copy.last().startTick() == 310L && copy.last().endTick() == 400L);

        bounded.clear();
        check("V10-05 clear resets entries, drops and visible sink",
                bounded.size() == 0 && bounded.last() == null
                        && bounded.droppedCount() == 0 && bounded.visibleSinkMass() == 0.0);
    }

    /**
     * V10.4: the challenge-book timer rules and the server-side
     * {@code /chemical challenges} command (console source, no player).
     */
    private static void challengeBookAndCommand(ServerLevel level)
    {
        com.chemical.chemistry.ChallengeBook book = new com.chemical.chemistry.ChallengeBook();
        check("V10.4 the challenge book declares three challenges",
                com.chemical.chemistry.ChallengeBook.Challenge.values().length == 3);
        for (long tick = 0;
             tick <= com.chemical.chemistry.ChallengeBook.CONVERSION_HOLD_TICKS; tick += 20)
            book.observeConversion(0.99, tick);
        check("V10.4 a continuous 0.99 conversion completes CONVERSION_98_10MIN",
                book.completed(com.chemical.chemistry.ChallengeBook.Challenge.CONVERSION_98_10MIN));
        check("V10.4 describe() reports one line per challenge",
                book.describe().split("\n").length == 3);

        com.chemical.chemistry.ChallengeBook pressure = new com.chemical.chemistry.ChallengeBook();
        pressure.observePressure(150.0, 0L);
        pressure.observePressure(220.0, 20L);
        pressure.observePressure(150.0, 40L);
        check("V10.4 an overpressure reading restarts NO_OVERPRESSURE_1H",
                pressure.heldTicks(com.chemical.chemistry.ChallengeBook.Challenge.NO_OVERPRESSURE_1H) == 0
                        && !pressure.completed(
                                com.chemical.chemistry.ChallengeBook.Challenge.NO_OVERPRESSURE_1H));

        com.chemical.chemistry.ChallengeBook column = new com.chemical.chemistry.ChallengeBook();
        for (long tick = 0;
             tick <= com.chemical.chemistry.ChallengeBook.COLUMN_DELTA_HOLD_TICKS; tick += 20)
            column.observeColumnDelta(-1.9, tick);
        check("V10.4 |subcooling| = 1.9 K completes COLUMN_DT_2K",
                column.completed(com.chemical.chemistry.ChallengeBook.Challenge.COLUMN_DT_2K));

        // the command: console-style source bound to a real level, no player
        java.util.List<String> messages = new java.util.ArrayList<>();
        net.minecraft.commands.CommandSource sink = new net.minecraft.commands.CommandSource()
        {
            @Override
            public void sendSystemMessage(net.minecraft.network.chat.Component message)
            {
                if (message != null) messages.add(message.getString());
            }

            @Override
            public boolean acceptsSuccess()
            {
                return true;
            }

            @Override
            public boolean acceptsFailure()
            {
                return true;
            }

            @Override
            public boolean shouldInformAdmins()
            {
                return false;
            }
        };
        net.minecraft.commands.CommandSourceStack source = new net.minecraft.commands.CommandSourceStack(
                sink, net.minecraft.world.phys.Vec3.ZERO, net.minecraft.world.phys.Vec2.ZERO,
                level, 2, "selftest",
                net.minecraft.network.chat.Component.literal("selftest"), level.getServer(), null);
        int result = level.getServer().getCommands()
                .performPrefixedCommand(source, "chemical challenges");
        check("V10.4 /chemical challenges runs from a console source without a player",
                result == 1 && messages.size() == 3);
        check("V10.4 the three challenge lines are distinct and non-blank",
                messages.size() == 3 && messages.stream().allMatch(line -> !line.isBlank())
                        && new java.util.LinkedHashSet<>(messages).size() == 3);
    }

    private static int level(java.util.List<String> groups, String dimension)
    {
        return com.chemical.core.effect.SarEngine.infer(groups).level(dimension);
    }
}
