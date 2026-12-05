package com.chemical.network;

import com.chemical.apparatus.flowsheet.FlowsheetRun;
import com.chemical.apparatus.flowsheet.FlowsheetScheduler;
import com.chemical.apparatus.flowsheet.ThermoAdapters;
import com.chemical.apparatus.flowsheet.WorldFlowDevice;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.SimpleStreamTable;
import com.chemical.network.BalanceSnapshot.ComponentRow;
import com.chemical.network.BalanceSnapshot.DeviceRow;
import com.chemical.network.BalanceSnapshot.DiagnosticRow;
import com.chemical.network.BalanceSnapshot.MetricRow;
import com.chemical.network.BalanceSnapshot.StreamRow;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * P3.8-2 server adapter: turns one live {@link FlowsheetRun} into a
 * {@link BalanceSnapshot}.
 *
 * <p>Resolution order for the anchor position: the run that owns the position
 * (compiled on demand like {@code /chemical stream}), else the nearest tracked
 * run within {@value #NEAREST_NETWORK_RANGE} blocks. The nearest search lets
 * the world overlay and {@code /chemical balance} work when the player stands
 * in front of a device instead of typing its exact coordinates.</p>
 *
 * <p>The snapshot is read-only: no solve, no commit and no network are started
 * here. Streams come from the scheduler's last solve
 * ({@link FlowsheetScheduler#streamTable}); device rows come from the run's
 * devices plus the block entity metrics the device panels already publish.</p>
 */
public final class BalanceSnapshotBuilder
{
    /** Radius of the fallback "nearest network" search, blocks. */
    public static final double NEAREST_NETWORK_RANGE = 32.0;

    /**
     * Metric keys the GUI shows first when a device publishes more than
     * {@link BalanceSnapshot#MAX_METRICS_PER_DEVICE} rows. The order mirrors the
     * device screen: state, separation, flows, balance.
     */
    private static final String[] PRIORITY_METRICS = {
            "temperature_k", "target_k", "level_pct", "mode",
            "xD", "xB", "product_species", "stages", "feed_stage", "reflux_ratio",
            "distillate_mol_s", "bottoms_mol_s", "qc_kw", "qr_kw",
            "feed_mol_s", "in_mol_s", "out_mol_s",
            "mass_balance_g_s", "energy_balance_w", "duty_w",
            "in_enthalpy_w", "out_enthalpy_w",
            "iterations", "material_residual", "energy_available"
    };

    private BalanceSnapshotBuilder()
    {
    }

    /**
     * Finds the run that owns or is nearest to {@code anchor}. {@code runAt}
     * compiles the owning network on demand, so a command works before the next
     * scheduler tick as well.
     */
    public static Optional<FlowsheetRun> findRun(Level level, BlockPos anchor)
    {
        if (level == null || anchor == null) return Optional.empty();
        Optional<FlowsheetRun> owned = FlowsheetScheduler.runAt(level, anchor);
        if (owned.isPresent()) return owned;
        FlowsheetRun best = null;
        double bestDistance = NEAREST_NETWORK_RANGE * NEAREST_NETWORK_RANGE;
        for (FlowsheetRun run : FlowsheetScheduler.runs(level))
        {
            for (BlockPos position : run.positions())
            {
                double distance = position.distSqr(anchor);
                if (distance <= bestDistance)
                {
                    bestDistance = distance;
                    best = run;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Builds the snapshot of the network at (or nearest to) {@code anchor}.
     *
     * @param level  server level the anchor belongs to
     * @param anchor queried position (device position, player position or command position)
     * @param detail true for the full GUI snapshot, false for the compact overlay one
     */
    public static BalanceSnapshot at(Level level, BlockPos anchor, boolean detail)
    {
        if (level == null || anchor == null)
            return BalanceSnapshot.empty(anchor == null ? BlockPos.ZERO : anchor,
                    BalanceSnapshot.STATUS_NO_LEVEL);
        Optional<FlowsheetRun> found = findRun(level, anchor);
        if (found.isEmpty())
            return BalanceSnapshot.empty(anchor, BalanceSnapshot.STATUS_NO_NETWORK);
        return build(level, found.get(), anchor, detail);
    }

    /** Snapshot of an already resolved run (the command reuses its lookup). */
    public static BalanceSnapshot build(Level level, FlowsheetRun run, BlockPos anchor, boolean detail)
    {
        SimpleStreamTable table = FlowsheetScheduler.streamTable(level, run);
        Map<String, ArrayInventory> holdups = run.holdups();

        List<StreamRow> streams = new ArrayList<>();
        Map<String, DeviceFlow> flows = new LinkedHashMap<>();
        int hiddenStreams = 0;
        int maxStreams = detail
                ? BalanceSnapshot.MAX_STREAMS_DETAIL : BalanceSnapshot.MAX_STREAMS_OVERLAY;
        int maxComponents = detail
                ? BalanceSnapshot.MAX_COMPONENTS_DETAIL : BalanceSnapshot.MAX_COMPONENTS_OVERLAY;
        if (run.flowsheet() != null)
        {
            for (PortEdge edge : run.flowsheet().edges())
            {
                MaterialStream stream = table.stream(edge.edgeId()).orElse(null);
                double grams = 0.0;
                double enthalpyWatts = Double.NaN;
                List<ComponentRow> components = new ArrayList<>();
                int hiddenComponents = 0;
                if (stream != null)
                {
                    List<ComponentRow> all = new ArrayList<>();
                    double totalGrams = 0.0;
                    for (SpeciesId species : stream.components())
                    {
                        double molPerSecond = stream.molarFlow(species);
                        if (!Double.isFinite(molPerSecond) || molPerSecond <= 0.0) continue;
                        double componentGrams = molPerSecond * molarMass(species.value());
                        totalGrams += componentGrams;
                        all.add(new ComponentRow(species.value(), molPerSecond, componentGrams));
                    }
                    all.sort(Comparator.comparingDouble(ComponentRow::molPerSecond).reversed());
                    int shown = Math.min(all.size(), maxComponents);
                    components.addAll(all.subList(0, shown));
                    hiddenComponents = all.size() - shown;
                    grams = totalGrams;
                    enthalpyWatts = streamEnthalpyWatts(stream);
                    DeviceFlow to = flows.computeIfAbsent(edge.toDevice(), key -> new DeviceFlow());
                    DeviceFlow from = flows.computeIfAbsent(edge.fromDevice(), key -> new DeviceFlow());
                    to.inletGrams += grams;
                    from.outletGrams += grams;
                    if (Double.isFinite(enthalpyWatts))
                    {
                        to.inletWatts += enthalpyWatts;
                        from.outletWatts += enthalpyWatts;
                    }
                }
                if (streams.size() < maxStreams)
                {
                    streams.add(new StreamRow(edge.edgeId(), edge.fromDevice(), edge.fromPort(),
                            edge.toDevice(), edge.toPort(), stream != null,
                            stream == null ? 0.0 : stream.totalMolarFlow(),
                            stream == null ? 0.0 : grams,
                            stream == null ? Double.NaN : stream.temperatureK(),
                            stream == null ? Double.NaN : stream.pressurePa(),
                            stream == null ? "" : stream.phase().name(),
                            components, hiddenComponents));
                }
                else hiddenStreams++;
            }
        }

        List<DeviceRow> devices = new ArrayList<>();
        List<WorldFlowDevice> worldDevices = run.devices();
        int maxDevices = detail
                ? BalanceSnapshot.MAX_DEVICES_DETAIL : BalanceSnapshot.MAX_DEVICES_OVERLAY;
        int shownDevices = Math.min(worldDevices.size(), maxDevices);
        for (int index = 0; index < shownDevices; index++)
        {
            WorldFlowDevice device = worldDevices.get(index);
            ArrayInventory holdup = holdups.get(device.id());
            if (holdup == null) holdup = device.holdup();
            ContinuousProcessBlockEntity process = processBlockEntity(level, device.pos());
            Map<String, String> metrics = process == null ? Map.of() : process.metrics();
            DeviceFlow flow = flows.get(device.id());
            devices.add(new DeviceRow(
                    device.id(),
                    device.kind().label(),
                    device.pos().getX(), device.pos().getY(), device.pos().getZ(),
                    deviceStatus(device, process),
                    holdup == null ? Double.NaN : holdup.temperatureK(),
                    holdup == null ? Double.NaN : holdup.pressurePa(),
                    holdup == null ? 0.0 : holdup.totalAmount(),
                    holdupGrams(holdup),
                    topComponent(holdup),
                    device.pumpRpm(),
                    flow == null ? 0.0 : flow.inletGrams,
                    flow == null ? 0.0 : flow.outletGrams,
                    flow == null ? 0.0 : flow.inletWatts,
                    flow == null ? 0.0 : flow.outletWatts,
                    metricValue(metrics, "mass_balance_g_s"),
                    metricValue(metrics, "energy_balance_w"),
                    dutyWatts(metrics),
                    detail ? pickMetrics(metrics) : List.of()));
        }

        List<DiagnosticRow> diagnostics = diagnostics(run);
        int hiddenDevices = Math.max(0, worldDevices.size() - shownDevices);
        boolean converged = run.status() == SolveStatus.CONVERGED;
        return BalanceSnapshot.of(anchor, run.status().name(),
                run.commitMode() ? "COMMIT" : "OBSERVE", run.paused(), converged,
                run.stepCount(), run.simulatedSeconds(), detail, level.getGameTime(),
                devices, streams, diagnostics, hiddenDevices, hiddenStreams);
    }

    // ------------------------------------------------------------- helpers ----

    private static ContinuousProcessBlockEntity processBlockEntity(Level level, BlockPos pos)
    {
        if (pos == null || !level.isLoaded(pos)) return null;
        BlockEntity blockEntity = level.getBlockEntity(pos);
        return blockEntity instanceof ContinuousProcessBlockEntity process ? process : null;
    }

    /** Status of a device: the process panel status, else a generic state. */
    private static String deviceStatus(WorldFlowDevice device, ContinuousProcessBlockEntity process)
    {
        if (process != null) return process.status();
        if (device.isPump()) return device.pumpRpm() > 0 ? "pumping" : "idle";
        return "idle";
    }

    /** Molar mass in g/mol, 0 for an unknown species so the row still renders. */
    private static double molarMass(String speciesId)
    {
        double molarMass = SubstanceManager.getOrFallback(speciesId).molarMass();
        return Double.isFinite(molarMass) && molarMass > 0.0 ? molarMass : 0.0;
    }

    private static double holdupGrams(ArrayInventory holdup)
    {
        if (holdup == null) return 0.0;
        double grams = 0.0;
        for (SpeciesId species : holdup.components())
        {
            double mol = holdup.amount(species);
            if (Double.isFinite(mol)) grams += mol * molarMass(species.value());
        }
        return grams;
    }

    /** Species with the largest holdup amount, empty when the device is empty. */
    private static String topComponent(ArrayInventory holdup)
    {
        if (holdup == null) return "";
        String top = "";
        double largest = 0.0;
        for (SpeciesId species : holdup.components())
        {
            double mol = holdup.amount(species);
            if (mol > largest)
            {
                largest = mol;
                top = species.value();
            }
        }
        return top;
    }

    /** Sensible enthalpy flow of one solved stream, NaN when unavailable. */
    private static double streamEnthalpyWatts(MaterialStream stream)
    {
        try
        {
            double watts = ThermoAdapters.enthalpy().enthalpyFlowW(stream);
            return Double.isFinite(watts) ? watts : Double.NaN;
        }
        catch (RuntimeException exception)
        {
            // missing/non-finite thermo data must not break the diagnostic view
            return Double.NaN;
        }
    }

    /** Parses one published metric; unparsable/absent values become NaN. */
    static double metricValue(Map<String, String> metrics, String key)
    {
        if (metrics == null || metrics.isEmpty()) return Double.NaN;
        String text = metrics.get(key);
        if (text == null || text.isBlank()) return Double.NaN;
        try
        {
            double value = Double.parseDouble(text.trim());
            return Double.isFinite(value) ? value : Double.NaN;
        }
        catch (NumberFormatException exception)
        {
            return Double.NaN;
        }
    }

    /**
     * Duty of a device in W: the {@code duty_w} metric, else the distillation
     * {@code qc_kw + qr_kw} pair (Qc negative = heat removed, Qr positive = heat
     * added, both in kW). NaN when the device publishes no duty.
     */
    static double dutyWatts(Map<String, String> metrics)
    {
        double duty = metricValue(metrics, "duty_w");
        if (Double.isFinite(duty)) return duty;
        double condenser = metricValue(metrics, "qc_kw");
        double reboiler = metricValue(metrics, "qr_kw");
        if (!Double.isFinite(condenser) && !Double.isFinite(reboiler)) return Double.NaN;
        double kilowatts = (Double.isFinite(condenser) ? condenser : 0.0)
                + (Double.isFinite(reboiler) ? reboiler : 0.0);
        return kilowatts * 1000.0;
    }

    /** Priority metrics first, then the remaining published metrics in order. */
    static List<MetricRow> pickMetrics(Map<String, String> metrics)
    {
        if (metrics == null || metrics.isEmpty()) return List.of();
        List<MetricRow> rows = new ArrayList<>();
        for (String key : PRIORITY_METRICS)
        {
            if (rows.size() >= BalanceSnapshot.MAX_METRICS_PER_DEVICE) break;
            String value = metrics.get(key);
            if (value != null) rows.add(new MetricRow(key, value));
        }
        for (Map.Entry<String, String> entry : metrics.entrySet())
        {
            if (rows.size() >= BalanceSnapshot.MAX_METRICS_PER_DEVICE) break;
            boolean already = false;
            for (MetricRow row : rows)
            {
                if (row.key().equals(entry.getKey()))
                {
                    already = true;
                    break;
                }
            }
            if (!already) rows.add(new MetricRow(entry.getKey(), entry.getValue()));
        }
        return rows;
    }

    /** Compile, step and report diagnostics plus the pause/missing-device state. */
    private static List<DiagnosticRow> diagnostics(FlowsheetRun run)
    {
        List<DiagnosticRow> rows = new ArrayList<>();
        if (run.paused())
            rows.add(new DiagnosticRow("PAUSED", pauseText(run), ""));
        for (Diagnostic diagnostic : run.compileDiagnostics()) rows.add(row(diagnostic));
        for (Diagnostic diagnostic : run.diagnostics()) rows.add(row(diagnostic));
        for (Diagnostic diagnostic : run.report().diagnostics()) rows.add(row(diagnostic));
        if (!run.missingDevices().isEmpty())
            rows.add(new DiagnosticRow("MISSING_DEVICES",
                    run.missingDevices().size() + " device block(s) are not loaded, topology paused", ""));
        if (rows.size() > BalanceSnapshot.MAX_DIAGNOSTICS)
            return new ArrayList<>(rows.subList(0, BalanceSnapshot.MAX_DIAGNOSTICS));
        return rows;
    }

    private static DiagnosticRow row(Diagnostic diagnostic)
    {
        return new DiagnosticRow(diagnostic.code(), diagnostic.message(),
                diagnostic.deviceId() == null ? "" : diagnostic.deviceId());
    }

    private static String pauseText(FlowsheetRun run)
    {
        String reason = run.pausedReason();
        return reason == null || reason.isBlank() ? "topology paused" : reason;
    }

    /** Mutable per-device edge aggregation used while walking the ports. */
    private static final class DeviceFlow
    {
        double inletGrams;
        double outletGrams;
        double inletWatts;
        double outletWatts;
    }
}
