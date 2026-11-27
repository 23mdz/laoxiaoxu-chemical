package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.ReactionEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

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

    /** Reaction engine host backed by a plain container. */
    private static final class StubHost implements ReactionEngine.Host
    {
        final SimpleChemicalContainer container;
        final Set<String> flags;
        IChemicalContainer neighbor;
        boolean heated = true;

        StubHost(SimpleChemicalContainer container, Set<String> flags)
        {
            this.container = container;
            this.flags = flags;
        }

        @Override
        public IChemicalContainer getContainer()
        {
            return container;
        }

        @Override
        public Level getLevel()
        {
            return null;
        }

        @Override
        public BlockPos getBlockPos()
        {
            return BlockPos.ZERO;
        }

        @Override
        public boolean supports(String flag)
        {
            return flags.contains(flag);
        }

        @Override
        public boolean isHeated()
        {
            return heated;
        }

        @Override
        public boolean isStirring()
        {
            return false;
        }

        @Override
        public IChemicalContainer neighborContainer()
        {
            return neighbor;
        }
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

    public static int run()
    {
        ChemicalMod.LOGGER.info("=== Chemical chemistry self-test ===");
        reactorBasics();
        passivation();
        azeotropeDistillation();
        precipitation();
        ChemicalMod.LOGGER.info("=== chemistry self-test done, {} failure(s) ===", FAILURES);
        return FAILURES;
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
