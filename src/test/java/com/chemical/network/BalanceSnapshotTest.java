package com.chemical.network;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.8-2 balance snapshot: the aggregation rules of the material/energy
 * summary, the diagnostic text of {@code /chemical balance}, the row budgets and
 * the GUI packet round trip.
 *
 * <p>The snapshot is the single source of the GUI, the world overlay and the
 * command, so these checks cover all three without a running world: the world
 * adapter ({@code BalanceSnapshotBuilder}) only converts block entities and the
 * solved stream table into the rows tested here.</p>
 */
class BalanceSnapshotTest
{
    private static final BlockPos ANCHOR = new BlockPos(10, 64, 20);

    private static BalanceSnapshot.DeviceRow device(String id, String kind, double holdupMol,
                                                    double holdupGrams, double massResidual,
                                                    double energyResidual, double duty,
                                                    List<BalanceSnapshot.MetricRow> metrics)
    {
        return new BalanceSnapshot.DeviceRow(id, kind, 10, 64, 20, "running", 340.0, 101_325.0,
                holdupMol, holdupGrams, "ethanol", 0,
                holdupGrams, holdupGrams, 500.0, 450.0,
                massResidual, energyResidual, duty, metrics);
    }

    private static BalanceSnapshot.StreamRow stream(String edgeId, boolean present,
                                                    double molPerSecond, double gramsPerSecond)
    {
        List<BalanceSnapshot.ComponentRow> components = present
                ? List.of(new BalanceSnapshot.ComponentRow("ethanol", molPerSecond * 0.5,
                        gramsPerSecond * 0.5),
                new BalanceSnapshot.ComponentRow("water", molPerSecond * 0.5,
                        gramsPerSecond * 0.5))
                : List.of();
        return new BalanceSnapshot.StreamRow(edgeId, "cstr:0", "out", "heater:0", "in", present,
                molPerSecond, gramsPerSecond, present ? 340.0 : Double.NaN,
                present ? 101_325.0 : Double.NaN, present ? "LIQUID" : "", components, 1);
    }

    private static BalanceSnapshot sample()
    {
        List<BalanceSnapshot.DeviceRow> devices = List.of(
                device("cstr:0", "cstr", 3.0, 120.0, 0.001, 2.5, 500.0,
                        List.of(new BalanceSnapshot.MetricRow("temperature_k", "340.00"),
                                new BalanceSnapshot.MetricRow("duty_w", "500.00"))),
                device("heater:0", "heater", 1.0, 40.0, Double.NaN, Double.NaN, -200.0,
                        List.of()),
                device("pump:0", "pump", 0.0, 0.0, Double.NaN, Double.NaN, Double.NaN,
                        List.of()));
        List<BalanceSnapshot.StreamRow> streams = List.of(
                stream("e1", true, 0.02, 0.9),
                stream("e2", true, 0.01, 0.4),
                stream("e3", false, 0.0, 0.0));
        return BalanceSnapshot.of(ANCHOR, "CONVERGED", "COMMIT", false, true, 7, 3.5,
                true, 400L, devices, streams,
                List.of(new BalanceSnapshot.DiagnosticRow("SIM_LAG_CLAMPED", "step clamped", "cstr:0")),
                1, 2);
    }

    @Test
    void summariesAggregateDeviceAndStreamRows()
    {
        BalanceSnapshot snapshot = sample();
        assertTrue(snapshot.present());
        assertEquals(4.0, snapshot.material().inventoryMol(), 1.0e-9);
        assertEquals(160.0, snapshot.material().inventoryGrams(), 1.0e-9);
        assertEquals(0.03, snapshot.material().circulationMolPerSecond(), 1.0e-9);
        assertEquals(1.3, snapshot.material().circulationGramsPerSecond(), 1.0e-9);
        assertEquals(0.001, snapshot.material().massResidualMaxGramsPerSecond(), 1.0e-12);
        assertEquals(1, snapshot.material().massResidualDevices());
        assertEquals(500.0, snapshot.energy().heatingWatts(), 1.0e-9);
        assertEquals(-200.0, snapshot.energy().coolingWatts(), 1.0e-9);
        assertEquals(2.5, snapshot.energy().residualMaxWatts(), 1.0e-12);
        assertEquals(1, snapshot.energy().residualDevices());
        assertEquals(2, snapshot.energy().dutyDevices());
    }

    @Test
    void nonFiniteRowsAreNotCounted()
    {
        BalanceSnapshot snapshot = BalanceSnapshot.of(ANCHOR, "INVALID_TOPOLOGY", "OBSERVE",
                true, false, 0, 0.0, false, 0L,
                List.of(device("cstr:0", "cstr", 2.0, 80.0, Double.NaN, Double.NaN, Double.NaN,
                                List.of()),
                        device("cstr:1", "cstr", Double.NaN, Double.NaN, Double.NaN,
                                Double.NaN, Double.NaN, List.of())),
                List.of(stream("e1", false, 0.0, 0.0)), List.of(), 0, 0);
        assertEquals(2.0, snapshot.material().inventoryMol(), 1.0e-9);
        assertEquals(80.0, snapshot.material().inventoryGrams(), 1.0e-9);
        assertEquals(0.0, snapshot.material().circulationMolPerSecond(), 1.0e-9);
        assertTrue(Double.isNaN(snapshot.material().massResidualMaxGramsPerSecond()));
        assertEquals(0, snapshot.material().massResidualDevices());
        assertTrue(Double.isNaN(snapshot.energy().residualMaxWatts()));
        assertEquals(0, snapshot.energy().dutyDevices());
        assertEquals(0.0, snapshot.energy().heatingWatts(), 1.0e-9);
        assertTrue(snapshot.paused());
        assertFalse(snapshot.converged());
    }

    @Test
    void describeBasicAndAdvancedShowTheSameSummary()
    {
        BalanceSnapshot snapshot = sample();
        List<String> basic = snapshot.describe(false);
        List<String> advanced = snapshot.describe(true);
        assertTrue(basic.size() < advanced.size());
        String header = basic.get(0);
        assertTrue(header.contains("status=CONVERGED"), header);
        assertTrue(header.contains("mode=COMMIT"), header);
        assertTrue(header.contains("steps=7"), header);
        String summary = String.join("\n", basic);
        assertTrue(summary.contains("inventory=4.0000 mol"), summary);
        assertTrue(summary.contains("circulation=0.030000 mol/s"), summary);
        assertTrue(summary.contains("heating=500.00 W cooling=-200.00 W"), summary);
        assertTrue(summary.contains("max |residual|=0.001000 g/s over 1 device(s)"), summary);
        assertTrue(summary.contains("devices=4 streams=5"), summary);
        // component rows are advanced-only; the edge total is in both
        assertFalse(summary.contains("ethanol 0.010000 mol/s"), "basic must not list components");
        String advancedText = String.join("\n", advanced);
        assertTrue(advancedText.contains("ethanol 0.010000 mol/s"), advancedText);
        assertTrue(advancedText.contains("water 0.010000 mol/s"), advancedText);
        assertTrue(advancedText.contains("1 component(s) not shown"), advancedText);
        // never leak a NaN into the player-visible report
        assertFalse(advancedText.contains("NaN"), advancedText);
    }

    @Test
    void describeTruncatesLongDeviceAndStreamLists()
    {
        List<BalanceSnapshot.DeviceRow> devices = new java.util.ArrayList<>();
        for (int index = 0; index < 10; index++)
            devices.add(device("d" + index, "pipe", 0.1, 4.0, Double.NaN, Double.NaN,
                    Double.NaN, List.of()));
        List<BalanceSnapshot.StreamRow> streams = new java.util.ArrayList<>();
        for (int index = 0; index < 10; index++)
            streams.add(stream("e" + index, true, 0.001, 0.01));
        BalanceSnapshot snapshot = BalanceSnapshot.of(ANCHOR, "CONVERGED", "COMMIT", false, true,
                1, 0.5, true, 0L, devices, streams, List.of(), 0, 0);
        List<String> basic = snapshot.describe(false);
        String text = String.join("\n", basic);
        assertTrue(text.contains("4 device(s) not shown (advanced shows all)"), text);
        assertTrue(text.contains("2 stream(s) not shown (advanced shows all)"), text);
        assertTrue(snapshot.describe(true).size() > basic.size());
    }

    @Test
    void emptySnapshotIsNotPresent()
    {
        BalanceSnapshot empty = BalanceSnapshot.empty(ANCHOR, BalanceSnapshot.STATUS_NO_NETWORK);
        assertFalse(empty.present());
        List<String> lines = empty.describe(false);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("no flowsheet network"), lines.get(0));
        assertEquals(0.0, empty.material().inventoryMol(), 1.0e-9);
        assertEquals(0, empty.devices().size());
    }

    @Test
    void snapshotPacketRoundTripPreservesEveryRow()
    {
        BalanceSnapshot snapshot = sample();
        ChemicalNetwork.StreamSnapshotS2C packet =
                new ChemicalNetwork.StreamSnapshotS2C(ChemicalNetwork.SNAPSHOT_GUI, snapshot);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        ChemicalNetwork.StreamSnapshotS2C.encode(packet, buffer);
        ChemicalNetwork.StreamSnapshotS2C decoded = ChemicalNetwork.StreamSnapshotS2C.decode(buffer);
        assertEquals(ChemicalNetwork.SNAPSHOT_GUI, decoded.detail());
        assertEquals(snapshot, decoded.snapshot());
        assertEquals(snapshot.anchor(), decoded.snapshot().anchor());
        assertEquals(snapshot.devices().get(0).metrics(),
                decoded.snapshot().devices().get(0).metrics());
        assertEquals(snapshot.streams().get(0).components(),
                decoded.snapshot().streams().get(0).components());
        assertEquals(snapshot.diagnostics(), decoded.snapshot().diagnostics());
        assertEquals(0, buffer.readableBytes(), "decode must consume the whole packet");

        // the overlay detail flag travels on the wrapper, not on the snapshot
        ChemicalNetwork.StreamSnapshotS2C overlay = new ChemicalNetwork.StreamSnapshotS2C(
                ChemicalNetwork.SNAPSHOT_OVERLAY, BalanceSnapshot.empty(ANCHOR,
                BalanceSnapshot.STATUS_NO_NETWORK));
        FriendlyByteBuf second = new FriendlyByteBuf(Unpooled.buffer());
        ChemicalNetwork.StreamSnapshotS2C.encode(overlay, second);
        ChemicalNetwork.StreamSnapshotS2C overlayDecoded =
                ChemicalNetwork.StreamSnapshotS2C.decode(second);
        assertEquals(ChemicalNetwork.SNAPSHOT_OVERLAY, overlayDecoded.detail());
        assertFalse(overlayDecoded.snapshot().present());
    }

    @Test
    void diagnosticMessagesAreBounded()
    {
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < 40; index++) builder.append("failing stage ");
        BalanceSnapshot.DiagnosticRow row = new BalanceSnapshot.DiagnosticRow(
                "DIST_NOT_CONVERGED", builder.toString(), "column:0");
        assertEquals(BalanceSnapshot.MAX_TEXT_CHARS + 3, row.message().length());
        assertTrue(row.message().endsWith("..."));
    }

    @Test
    void dutyUsesPublishedDutyOrTheCondenserReboilerPair()
    {
        assertEquals(500.0, BalanceSnapshotBuilder.dutyWatts(Map.of("duty_w", "500.0")), 1.0e-9);
        assertEquals(500_000.0, BalanceSnapshotBuilder.dutyWatts(
                Map.of("qc_kw", "-1500.0", "qr_kw", "2000.0")), 1.0e-6);
        assertEquals(-1_500_000.0, BalanceSnapshotBuilder.dutyWatts(
                Map.of("qc_kw", "-1500.0")), 1.0e-6);
        assertTrue(Double.isNaN(BalanceSnapshotBuilder.dutyWatts(Map.of())));
        assertTrue(Double.isNaN(BalanceSnapshotBuilder.dutyWatts(Map.of("duty_w", "N/A"))));
        assertTrue(Double.isNaN(BalanceSnapshotBuilder.dutyWatts(Map.of("duty_w", "Infinity"))));
        assertTrue(Double.isNaN(BalanceSnapshotBuilder.metricValue(Map.of(), "duty_w")));
        assertEquals(0.25, BalanceSnapshotBuilder.metricValue(Map.of("level_pct", "0.25"),
                "level_pct"), 1.0e-12);
    }

    @Test
    void priorityMetricsComeFirstAndTheRowCountIsBounded()
    {
        Map<String, String> metrics = new LinkedHashMap<>();
        metrics.put("other_a", "1");
        metrics.put("iterations", "3");
        metrics.put("temperature_k", "340.00");
        metrics.put("other_b", "2");
        metrics.put("level_pct", "55.0");
        metrics.put("other_c", "3");
        metrics.put("mass_balance_g_s", "0.000001");
        metrics.put("other_d", "4");
        metrics.put("other_e", "5");
        metrics.put("other_f", "6");
        metrics.put("other_g", "7");
        metrics.put("other_h", "8");
        List<BalanceSnapshot.MetricRow> rows = BalanceSnapshotBuilder.pickMetrics(metrics);
        assertEquals(BalanceSnapshot.MAX_METRICS_PER_DEVICE, rows.size());
        assertEquals("temperature_k", rows.get(0).key());
        assertEquals("level_pct", rows.get(1).key());
        assertEquals("mass_balance_g_s", rows.get(2).key());
        assertEquals("iterations", rows.get(3).key());
        trueForAllKeysUnique(rows);
    }

    private static void trueForAllKeysUnique(List<BalanceSnapshot.MetricRow> rows)
    {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (BalanceSnapshot.MetricRow row : rows)
            assertTrue(keys.add(row.key()), "duplicate metric key " + row.key());
    }
}
