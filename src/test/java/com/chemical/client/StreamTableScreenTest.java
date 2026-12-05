package com.chemical.client;

import com.chemical.network.BalanceSnapshot;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.8-2 stream table GUI and world overlay: the row model of every tab, the
 * basic/advanced tier, the overlay row budget and the snapshot cache staleness.
 *
 * <p>Everything asserted here is pure client logic over a server snapshot, so it
 * runs in {@code gradlew test} without a game instance. The pixel rendering and
 * the real server snapshot are covered by the client self-test and the GUI
 * verification run (see {@code docs/p3/p3.8-streams-art.md}).</p>
 */
class StreamTableScreenTest
{
    private static BalanceSnapshot.DeviceRow device(String id, String kind, double holdupMol,
                                                    double holdupGrams, double massResidual,
                                                    double duty, int pumpRpm)
    {
        List<BalanceSnapshot.MetricRow> metrics = List.of(
                new BalanceSnapshot.MetricRow("temperature_k", "340.00"),
                new BalanceSnapshot.MetricRow("duty_w", "500.00"));
        return new BalanceSnapshot.DeviceRow(id, kind, 10, 64, 20, "running", 340.0, 101_325.0,
                holdupMol, holdupGrams, "ethanol", pumpRpm,
                holdupGrams, holdupGrams * 0.9, 500.0, 450.0,
                massResidual, 2.5, duty, metrics);
    }

    private static BalanceSnapshot.StreamRow stream(String edgeId, boolean present,
                                                    double molPerSecond, double gramsPerSecond,
                                                    int components)
    {
        List<BalanceSnapshot.ComponentRow> rows = new ArrayList<>();
        for (int index = 0; index < components; index++)
            rows.add(new BalanceSnapshot.ComponentRow("species" + index,
                    molPerSecond / components, gramsPerSecond / components));
        return new BalanceSnapshot.StreamRow(edgeId, "cstr:0", "out", "heater:0", "in", present,
                molPerSecond, gramsPerSecond, present ? 340.0 : Double.NaN,
                present ? 101_325.0 : Double.NaN, present ? "LIQUID" : "", rows,
                present ? 1 : 0);
    }

    private static BalanceSnapshot snapshot()
    {
        return BalanceSnapshot.of(new BlockPos(10, 64, 20), "CONVERGED", "COMMIT", false, true,
                21, 10.5, true, 500L,
                List.of(device("cstr:0", "cstr", 3.0, 120.0, 0.001, 500.0, 0),
                        device("pump:0", "pump", 0.0, 0.0, Double.NaN, Double.NaN, 300)),
                List.of(stream("e1", true, 0.02, 0.9, 2),
                        stream("e2", false, 0.0, 0.0, 0)),
                List.of(new BalanceSnapshot.DiagnosticRow("SIM_LAG_CLAMPED", "step clamped", "cstr:0")),
                0, 0);
    }

    @Test
    void screenBuildsTheExpectedControls()
    {
        StreamTableScreen screen = new StreamTableScreen(BlockPos.ZERO);
        assertEquals(StreamTableScreen.expectedControls(), screen.buildControlsForTest());
        assertEquals(7, screen.buildControlsForTest(), "3 tabs + advanced + overlay + refresh + close");
    }

    @Test
    void everyTabProducesRowsAndAdvancedAddsDetail()
    {
        BalanceSnapshot snapshot = snapshot();
        StreamTableScreen screen = new StreamTableScreen(BlockPos.ZERO);
        for (StreamTableScreen.Tab tab : StreamTableScreen.Tab.values())
        {
            screen.setTabForTest(tab);
            screen.setAdvancedForTest(false);
            int basic = screen.lineCountForTest(snapshot);
            screen.setAdvancedForTest(true);
            int advanced = screen.lineCountForTest(snapshot);
            assertTrue(basic > 0, tab + " must render rows");
            assertTrue(advanced > basic, tab + " advanced tier must add rows (basic="
                    + basic + ", advanced=" + advanced + ")");
        }
        // streams: two edges, one solved one not; basic = 2 lines per edge
        screen.setTabForTest(StreamTableScreen.Tab.STREAMS);
        screen.setAdvancedForTest(false);
        assertEquals(4, screen.lineCountForTest(snapshot));
    }

    @Test
    void missingSnapshotShowsOnePlaceholderRow()
    {
        StreamTableScreen screen = new StreamTableScreen(BlockPos.ZERO);
        for (StreamTableScreen.Tab tab : StreamTableScreen.Tab.values())
        {
            screen.setTabForTest(tab);
            assertEquals(1, screen.lineCountForTest(null), "waiting placeholder for " + tab);
        }
        BalanceSnapshot none = BalanceSnapshot.empty(BlockPos.ZERO,
                BalanceSnapshot.STATUS_NO_NETWORK);
        for (StreamTableScreen.Tab tab : StreamTableScreen.Tab.values())
        {
            screen.setTabForTest(tab);
            assertEquals(1, screen.lineCountForTest(none), "no-network placeholder for " + tab);
        }
    }

    @Test
    void overlayRowsRespectTheRenderBudget()
    {
        List<BalanceSnapshot.DeviceRow> devices = new ArrayList<>();
        List<BalanceSnapshot.StreamRow> streams = new ArrayList<>();
        for (int index = 0; index < 20; index++)
            devices.add(device("pipe:" + index, "pipe", 0.01, 0.4, Double.NaN, Double.NaN, 0));
        for (int index = 0; index < 20; index++)
            streams.add(stream("e" + index, true, 0.001, 0.01, 1));
        BalanceSnapshot big = BalanceSnapshot.of(BlockPos.ZERO, "CONVERGED", "COMMIT", false, true,
                1, 0.5, false, 0L, devices, streams, List.of(), 0, 0);
        List<TopologyOverlay.Row> rows = TopologyOverlay.rows(big, 100L);
        assertEquals(TopologyOverlay.MAX_RENDER_ROWS, rows.size());
        assertEquals(TopologyOverlay.MAX_RENDER_ROWS, TopologyOverlay.MAX_DEVICE_ROWS
                + TopologyOverlay.MAX_STREAM_ROWS + 4, "budget arithmetic of the panel");
    }

    @Test
    void overlayRowsForEmptyAndMissingSnapshots()
    {
        assertEquals(3, TopologyOverlay.rows(null, 0L).size(), "title + waiting + help");
        assertEquals(3, TopologyOverlay.rows(BalanceSnapshot.empty(BlockPos.ZERO,
                BalanceSnapshot.STATUS_NO_NETWORK), 0L).size(), "title + none + help");
    }

    @Test
    void cacheKeepsGuiAndOverlaySlotsAndExpiresAfterFiveSeconds()
    {
        BalanceSnapshot snapshot = snapshot();
        StreamClientCache.clear();
        assertFalse(StreamClientCache.guiIsFor(snapshot.anchor()), "empty cache");
        StreamClientCache.accept(snapshot, false, 100L);
        StreamClientCache.accept(snapshot, true, 100L);
        assertEquals(snapshot, StreamClientCache.gui());
        assertEquals(snapshot, StreamClientCache.overlay());
        assertTrue(StreamClientCache.guiIsFor(snapshot.anchor()));
        assertFalse(StreamClientCache.stale(StreamClientCache.overlayReceivedTick(), 150L));
        assertTrue(StreamClientCache.stale(StreamClientCache.overlayReceivedTick(), 250L));
        StreamClientCache.clear();
        assertNull(StreamClientCache.gui());
        assertNull(StreamClientCache.overlay());
    }

    @Test
    void overlayToggleIsClientLocalState()
    {
        TopologyOverlay.setEnabledForTest(false);
        assertFalse(TopologyOverlay.enabled());
        TopologyOverlay.setEnabledForTest(true);
        assertTrue(TopologyOverlay.enabled());
        TopologyOverlay.setEnabledForTest(false);
    }
}
