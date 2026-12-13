package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.ReactionEngine;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Performance budget check: run 20 active reactors for 100 ticks and measure
 * the average server cost per reactor per tick. The budget is generous (2 ms)
 * so a passing run means "no obvious tick spike", not "profiled to the nanosecond".
 */
public final class PerfSelfTest
{
    private static final int REACTORS = 20;
    private static final int TICKS = 100;
    private static final double BUDGET_US_PER_TICK = 2000.0;

    private PerfSelfTest()
    {
    }

    public static int run()
    {
        int failures = 0;
        ChemicalMod.LOGGER.info("=== Chemical performance test ({} reactors x {} ticks) ===", REACTORS, TICKS);
        try
        {
            List<ReactionEngine> engines = new ArrayList<>();
            for (int i = 0; i < REACTORS; i++)
            {
                // a slow, heat + stir gated reaction (esterification) keeps the engine busy
                var container = new SimpleChemicalContainer(2000);
                container.setTemperature(70);
                container.insert("ethanol", 46.0);
                container.insert("acetic_acid", 60.0);
                container.insert("sulfuric_acid", 1.0);
                var host = new StubHost(container, Set.of("REACTOR", "MIXES"))
                        .withHeated(true).withStirring(true);
                engines.add(host.engine());
            }

            long start = System.nanoTime();
            for (int tick = 0; tick < TICKS; tick++)
                for (ReactionEngine engine : engines)
                    engine.tick();
            long elapsedNs = System.nanoTime() - start;

            double usPerTickPerReactor = elapsedNs / 1000.0 / TICKS / REACTORS;
            ChemicalMod.LOGGER.info("[PERF] {} reactors x {} ticks: {} us/tick/reactor (budget {} us)",
                    REACTORS, TICKS, String.format("%.2f", usPerTickPerReactor), (int) BUDGET_US_PER_TICK);
            boolean ok = usPerTickPerReactor < BUDGET_US_PER_TICK;
            if (ok) ChemicalMod.LOGGER.info("[PASS] 20 reactors stay within the per-tick budget");
            else
            {
                failures++;
                ChemicalMod.LOGGER.error("[FAIL] 20 reactors exceeded the per-tick budget");
            }
        }
        catch (Exception e)
        {
            failures++;
            ChemicalMod.LOGGER.error("[FAIL] performance test threw", e);
        }
        return failures;
    }
}
