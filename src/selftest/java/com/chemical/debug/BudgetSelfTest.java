package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.chemistry.quality.BudgetGovernor;
import com.chemical.chemistry.quality.BudgetRegistry;

import java.util.List;

/**
 * SELFTEST guard for the unified tick budget table (design-platform-quality §4 C).
 *
 * <p>The headless JUnit suite drives the same parser/governor with in-memory
 * documents; this check runs inside the real server so a missing or renamed
 * shipped {@code data/chemical/quality/budgets.json} cannot pass CI. It
 * deliberately reloads the table and resets the governor several times, then
 * restores the shipped table at the end so the live server keeps measuring with
 * the built-in defaults.</p>
 *
 * <p>Every check is a plain boolean; the last line restores the shipped state
 * even when an earlier check failed.</p>
 */
public final class BudgetSelfTest
{
    private static int failures;

    private BudgetSelfTest()
    {
    }

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            failures++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }

    public static int run()
    {
        BudgetRegistry.reload();
        BudgetGovernor.reset();

        // ---------------------------------------------------- shipped table ----
        check("shipped budgets.json declares six systems",
                BudgetRegistry.systems().size() == 6);
        check("budget systems are puddle/explosion/reaction/hazard/generator/network",
                BudgetRegistry.systems().stream().map(BudgetRegistry.Budget::system)
                        .toList().equals(BudgetRegistry.SYSTEM_IDS));
        check("shared budget is 2.00 ms/tick",
                Math.abs(BudgetRegistry.totalMaxMsPerTick() - 2.0) < 1e-9);
        defaultMax("puddle", 0.20);
        defaultMax("explosion", 0.15);
        defaultMax("reaction", 0.50);
        defaultMax("hazard", 0.20);
        defaultMax("generator", 0.30);
        defaultMax("network", 0.40);
        check("every system degrades after 20 consecutive over-budget samples",
                BudgetRegistry.systems().stream()
                        .allMatch(b -> b.degradeAfterTicks() == 20));
        check("every system keeps a 0.5 degrade factor",
                BudgetRegistry.systems().stream()
                        .allMatch(b -> Math.abs(b.degradeFactor() - 0.5) < 1e-9));

        // ------------------------------------------------ missing fields -----
        boolean partial = BudgetRegistry.applyJson("""
                {"systems": {"puddle": {"max_ms_per_tick": 0.1}}}
                """, "selftest-partial");
        check("a partial budget document is accepted", partial);
        BudgetRegistry.Budget puddle = BudgetRegistry.budget("puddle").orElse(null);
        check("partial puddle max is 0.1 ms", puddle != null
                && Math.abs(puddle.maxMsPerTick() - 0.1) < 1e-9);
        check("missing degrade_after_ticks falls back to 20",
                puddle != null && puddle.degradeAfterTicks() == 20);
        check("missing degrade_factor falls back to 0.5",
                puddle != null && Math.abs(puddle.degradeFactor() - 0.5) < 1e-9);
        check("a system the document omits keeps its built-in default",
                Math.abs(BudgetRegistry.budget("explosion").orElseThrow().maxMsPerTick()
                        - 0.15) < 1e-9);

        // ------------------------------------------------- unknown system ----
        boolean withUnknown = BudgetRegistry.applyJson("""
                {"systems": {"puddle": {"max_ms_per_tick": 0.1}, "quark": {"max_ms_per_tick": 9}}}
                """, "selftest-unknown");
        check("an unknown system row is ignored, not appended", withUnknown
                && BudgetRegistry.systems().size() == 6
                && BudgetRegistry.budget("quark").isEmpty());

        // ------------------------------------------------------ bad JSON -----
        boolean corrupt = BudgetRegistry.applyJson("{ not json", "selftest-corrupt");
        check("corrupt budget JSON is rejected", !corrupt);
        check("corrupt budget JSON keeps the previous good table",
                BudgetRegistry.systems().size() == 6
                        && Math.abs(BudgetRegistry.budget("puddle").orElseThrow()
                        .maxMsPerTick() - 0.1) < 1e-9);

        // ---------------------------------------------------- degradation ----
        boolean tight = BudgetRegistry.applyJson("""
                {"systems": {"puddle":
                    {"max_ms_per_tick": 0.1, "degrade_after_ticks": 3, "degrade_factor": 0.25}}}
                """, "selftest-degrade");
        check("a tight budget document is accepted", tight);
        BudgetGovernor.reset();
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.2);
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.2);
        check("two over-budget samples do not degrade before the configured streak",
                !BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE));
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.2);
        check("the configured third over-budget sample degrades the system",
                BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE));
        check("a degraded system reports its configured factor",
                Math.abs(BudgetGovernor.factor(BudgetRegistry.PUDDLE) - 0.25) < 1e-9);
        check("degradation keeps the rolling average above the budget",
                BudgetGovernor.averageMs(BudgetRegistry.PUDDLE) > 0.19);

        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.01);
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.01);
        check("two under-budget samples do not recover before the recovery window",
                BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE));
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.01);
        check("the recovery window resets the degraded flag",
                !BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE));
        check("a recovered system reports factor 1.0",
                Math.abs(BudgetGovernor.factor(BudgetRegistry.PUDDLE) - 1.0) < 1e-9);

        // --------------------------------------------- unknown / bad samples --
        BudgetGovernor.record("quark", 999.0);
        check("recording an unknown system is a silent no-op",
                !BudgetGovernor.isDegraded("quark")
                        && Math.abs(BudgetGovernor.factor("quark") - 1.0) < 1e-9);
        BudgetGovernor.record(BudgetRegistry.NETWORK, Double.NaN);
        BudgetGovernor.record(BudgetRegistry.NETWORK, -5.0);
        check("NaN and negative samples are ignored", BudgetGovernor.samples(
                BudgetRegistry.NETWORK) == 0L);

        // ------------------------------------- defaults do not change play ----
        BudgetRegistry.reload();
        BudgetGovernor.reset();
        for (int i = 0; i < 100; i++) BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.001);
        check("the shipped table leaves a normal 1 us puddle tick undegraded",
                !BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE));
        check("the puddle rolling average tracks the 1 us samples",
                Math.abs(BudgetGovernor.averageMs(BudgetRegistry.PUDDLE) - 0.001) < 1e-9);
        BudgetGovernor.record(BudgetRegistry.NETWORK, 0.05);
        check("the shipped table leaves a normal 0.05 ms network tick undegraded",
                !BudgetGovernor.isDegraded(BudgetRegistry.NETWORK));
        List<BudgetGovernor.View> views = BudgetGovernor.views();
        check("the budget report has one row per system", views.size() == 6);
        check("the budget report exposes max, average and degraded",
                views.get(0).maxMsPerTick() > 0.0
                        && views.get(0).averageMs() > 0.0
                        && !views.get(0).degraded());

        // Restore the shipped table and a clean governor for the live server.
        BudgetRegistry.reload();
        BudgetGovernor.reset();
        check("shipped budget table and governor are restored after the selftest",
                BudgetRegistry.systems().size() == 6
                        && !BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE));
        return failures;
    }

    private static void defaultMax(String system, double expected)
    {
        BudgetRegistry.Budget budget = BudgetRegistry.budget(system).orElse(null);
        check("shipped " + system + " budget is " + expected + " ms/tick",
                budget != null && Math.abs(budget.maxMsPerTick() - expected) < 1e-9);
    }
}
