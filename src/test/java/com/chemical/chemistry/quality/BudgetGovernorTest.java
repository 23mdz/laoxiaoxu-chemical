package com.chemical.chemistry.quality;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Quality §4 C: the budget governor. The table is replaced with a tight puddle
 * document (0.1 ms budget, 3 consecutive samples, 0.25 factor) so degradation
 * and recovery are deterministic; the shipped 20-sample table is restored after
 * every test.
 */
class BudgetGovernorTest
{
    private static final String TIGHT_PUDDLE = """
            {"systems": {"puddle":
                {"max_ms_per_tick": 0.1, "degrade_after_ticks": 3, "degrade_factor": 0.25}}}
            """;

    @BeforeEach
    void restoreShippedTable()
    {
        BudgetRegistry.reload();
        BudgetGovernor.reset();
    }

    @AfterEach
    void cleanUp()
    {
        BudgetRegistry.reload();
        BudgetGovernor.reset();
    }

    private static void applyTightPuddle()
    {
        assertTrue(BudgetRegistry.applyJson(TIGHT_PUDDLE, "test-governor"));
        BudgetGovernor.reset();
    }

    @Test
    void degradeHappensExactlyAfterTheConfiguredStreak()
    {
        applyTightPuddle();
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.2);
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.2);
        assertFalse(BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE),
                "two samples are below the 3-sample streak");
        assertEquals(1.0, BudgetGovernor.factor(BudgetRegistry.PUDDLE), 1e-9,
                "a running system reports factor 1.0");

        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.2);
        assertTrue(BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE),
                "the third consecutive over-budget sample degrades");
        assertEquals(0.25, BudgetGovernor.factor(BudgetRegistry.PUDDLE), 1e-9,
                "degraded systems report the configured factor");
        assertEquals(3L, BudgetGovernor.samples(BudgetRegistry.PUDDLE));
        assertEquals(0.2, BudgetGovernor.averageMs(BudgetRegistry.PUDDLE), 1e-9,
                "the rolling average is 0.2 ms, not the sample count");
    }

    @Test
    void samplesBelowBudgetNeverDegrade()
    {
        applyTightPuddle();
        for (int i = 0; i < 100; i++) BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.05);
        assertFalse(BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE));
        assertEquals(1.0, BudgetGovernor.factor(BudgetRegistry.PUDDLE), 1e-9);
    }

    @Test
    void recoveryResetsAfterTheSameWindow()
    {
        applyTightPuddle();
        for (int i = 0; i < 3; i++) BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.2);
        assertTrue(BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE));

        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.01);
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.01);
        assertTrue(BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE),
                "two under-budget samples are below the recovery window");
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.01);
        assertFalse(BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE),
                "the recovery window resets the degraded flag");
        assertEquals(1.0, BudgetGovernor.factor(BudgetRegistry.PUDDLE), 1e-9);
    }

    @Test
    void oneOverBudgetSampleRestartsTheRecoveryWindow()
    {
        applyTightPuddle();
        for (int i = 0; i < 3; i++) BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.2);
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.01);
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.01);
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.2);
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.01);
        BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.01);
        assertTrue(BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE),
                "the over-budget sample in between restarts the recovery streak");
    }

    @Test
    void rollingAverageUsesOnlyTheLastWindow()
    {
        assertTrue(BudgetRegistry.applyJson("""
                {"systems": {"hazard": {"max_ms_per_tick": 100.0}}}
                """, "test-window"));
        BudgetGovernor.reset();
        BudgetGovernor.record(BudgetRegistry.HAZARD, 1.0);
        BudgetGovernor.record(BudgetRegistry.HAZARD, 3.0);
        assertEquals(2.0, BudgetGovernor.averageMs(BudgetRegistry.HAZARD), 1e-9);
        for (int i = 0; i < BudgetGovernor.WINDOW; i++)
            BudgetGovernor.record(BudgetRegistry.HAZARD, 5.0);
        assertEquals(5.0, BudgetGovernor.averageMs(BudgetRegistry.HAZARD), 1e-9,
                "the window only holds the last " + BudgetGovernor.WINDOW + " samples");
        assertEquals(5.0, BudgetGovernor.lastMs(BudgetRegistry.HAZARD), 1e-9);
    }

    @Test
    void unknownSystemsAndBadSamplesAreIgnored()
    {
        BudgetGovernor.record("quark", 999.0);
        assertFalse(BudgetGovernor.isDegraded("quark"));
        assertEquals(1.0, BudgetGovernor.factor("quark"), 1e-9);
        assertEquals(0.0, BudgetGovernor.averageMs("quark"), 1e-9);
        assertEquals(0L, BudgetGovernor.samples("quark"));

        BudgetGovernor.record(BudgetRegistry.NETWORK, Double.NaN);
        BudgetGovernor.record(BudgetRegistry.NETWORK, Double.POSITIVE_INFINITY);
        BudgetGovernor.record(BudgetRegistry.NETWORK, -1.0);
        assertEquals(0L, BudgetGovernor.samples(BudgetRegistry.NETWORK),
                "non-finite and negative samples never enter the window");
    }

    @Test
    void reloadGenerationResetsTheGovernor()
    {
        applyTightPuddle();
        for (int i = 0; i < 3; i++) BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.2);
        assertTrue(BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE));

        BudgetRegistry.reload();
        assertFalse(BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE),
                "a new table generation discards the old degraded state");
        assertEquals(0L, BudgetGovernor.samples(BudgetRegistry.PUDDLE));
    }

    @Test
    void shippedDefaultsDoNotChangeNormalTicks()
    {
        BudgetGovernor.reset();
        for (int i = 0; i < 100; i++) BudgetGovernor.record(BudgetRegistry.PUDDLE, 0.001);
        BudgetGovernor.record(BudgetRegistry.NETWORK, 0.05);
        BudgetGovernor.record(BudgetRegistry.REACTION, 0.1);
        assertFalse(BudgetGovernor.isDegraded(BudgetRegistry.PUDDLE));
        assertFalse(BudgetGovernor.isDegraded(BudgetRegistry.NETWORK));
        assertFalse(BudgetGovernor.isDegraded(BudgetRegistry.REACTION));
        assertEquals(1.0, BudgetGovernor.factor(BudgetRegistry.PUDDLE), 1e-9);
    }

    @Test
    void viewsExposeOneRowPerSystem()
    {
        BudgetGovernor.record(BudgetRegistry.NETWORK, 0.05);
        List<BudgetGovernor.View> views = BudgetGovernor.views();
        assertEquals(6, views.size());
        assertEquals(BudgetRegistry.SYSTEM_IDS,
                views.stream().map(BudgetGovernor.View::system).toList());
        BudgetGovernor.View network = views.get(5);
        assertEquals(0.40, network.maxMsPerTick(), 1e-9);
        assertEquals(0.05, network.averageMs(), 1e-9);
        assertFalse(network.degraded());
        assertEquals(1.0, network.factor(), 1e-9);
    }
}
