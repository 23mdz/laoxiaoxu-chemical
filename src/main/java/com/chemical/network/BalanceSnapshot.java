package com.chemical.network;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * P3.8-2 server snapshot of one flowsheet network: the solved stream table, the
 * device rows and the material/energy balance summary.
 *
 * <p>The snapshot is the single source for the three viewers added in P3.8-2:
 * the {@code StreamTableScreen} GUI (full detail), the world topology overlay
 * (compact detail) and {@code /chemical balance}. The GUI never reads block
 * entities or the flowsheet state directly; it renders whatever the server put
 * into this record.</p>
 *
 * <p>The record itself is plain data plus the diagnostic text formatter. The
 * {@link #of} factory derives the two summaries from the rows, so a synthetic
 * snapshot built by a test and one built from a live {@code FlowsheetRun} obey
 * the same aggregation rules. Limits are explicit: a network with hundreds of
 * pipes must not blow up a GUI packet or a command output.</p>
 */
public record BalanceSnapshot(
        BlockPos anchor,
        String status,
        String mode,
        boolean paused,
        boolean converged,
        int stepCount,
        double simulatedSeconds,
        boolean detail,
        long gameTime,
        MaterialSummary material,
        EnergySummary energy,
        List<DeviceRow> devices,
        List<StreamRow> streams,
        List<DiagnosticRow> diagnostics,
        int hiddenDevices,
        int hiddenStreams)
{
    /** Devices carried by a full-detail (GUI) snapshot. */
    public static final int MAX_DEVICES_DETAIL = 40;
    /** Devices carried by a compact (overlay) snapshot. */
    public static final int MAX_DEVICES_OVERLAY = 12;
    /** Streams carried by a full-detail snapshot. */
    public static final int MAX_STREAMS_DETAIL = 40;
    /** Streams carried by a compact snapshot. */
    public static final int MAX_STREAMS_OVERLAY = 6;
    /** Components per stream in a full-detail snapshot. */
    public static final int MAX_COMPONENTS_DETAIL = 8;
    /** Components per stream in a compact snapshot. */
    public static final int MAX_COMPONENTS_OVERLAY = 3;
    /** Metric rows per device in a full-detail snapshot. */
    public static final int MAX_METRICS_PER_DEVICE = 10;
    /** Diagnostics carried by a snapshot. */
    public static final int MAX_DIAGNOSTICS = 24;
    /** Longest diagnostic/user text field; keeps one packet bounded. */
    public static final int MAX_TEXT_CHARS = 96;
    /** Hard cap of {@link #describe(boolean)} output lines. */
    public static final int MAX_DESCRIBE_LINES = 96;

    /** Status of a snapshot without a level (client-side placeholder/error). */
    public static final String STATUS_NO_LEVEL = "NO_LEVEL";
    /** Status of a snapshot whose anchor has no loaded flowsheet network. */
    public static final String STATUS_NO_NETWORK = "NO_NETWORK";

    public BalanceSnapshot
    {
        if (anchor == null) anchor = BlockPos.ZERO;
        if (status == null || status.isBlank()) status = STATUS_NO_NETWORK;
        if (mode == null) mode = "OBSERVE";
        if (material == null) material = MaterialSummary.EMPTY;
        if (energy == null) energy = EnergySummary.EMPTY;
        devices = List.copyOf(devices == null ? List.of() : devices);
        streams = List.copyOf(streams == null ? List.of() : streams);
        diagnostics = List.copyOf(diagnostics == null ? List.of() : diagnostics);
        hiddenDevices = Math.max(0, hiddenDevices);
        hiddenStreams = Math.max(0, hiddenStreams);
    }

    /** True when the snapshot describes a found network (even if it is paused). */
    public boolean present()
    {
        return !STATUS_NO_LEVEL.equals(status) && !STATUS_NO_NETWORK.equals(status);
    }

    /** Snapshot of an anchor without a network; the viewers show one "none" line. */
    public static BalanceSnapshot empty(BlockPos anchor, String status)
    {
        return of(anchor, status, "OBSERVE", false, false, 0, 0.0, false, 0L,
                List.of(), List.of(), List.of(), 0, 0);
    }

    /**
     * Builds a snapshot and derives the material/energy summaries from its rows.
     * Every aggregation ignores non-finite numbers, so a device that does not
     * publish a balance metric is simply not counted.
     */
    public static BalanceSnapshot of(BlockPos anchor, String status, String mode, boolean paused,
                                     boolean converged, int stepCount, double simulatedSeconds,
                                     boolean detail, long gameTime, List<DeviceRow> devices,
                                     List<StreamRow> streams, List<DiagnosticRow> diagnostics,
                                     int hiddenDevices, int hiddenStreams)
    {
        List<DeviceRow> deviceRows = devices == null ? List.of() : devices;
        List<StreamRow> streamRows = streams == null ? List.of() : streams;

        double inventoryMol = 0.0;
        double inventoryGrams = 0.0;
        double massResidualMax = Double.NaN;
        int massResidualDevices = 0;
        double heatingWatts = 0.0;
        double coolingWatts = 0.0;
        double energyResidualMax = Double.NaN;
        int energyResidualDevices = 0;
        int dutyDevices = 0;
        for (DeviceRow device : deviceRows)
        {
            if (finite(device.holdupMol())) inventoryMol += device.holdupMol();
            if (finite(device.holdupGrams())) inventoryGrams += device.holdupGrams();
            if (finite(device.massBalanceGramsPerSecond()))
            {
                massResidualDevices++;
                double magnitude = Math.abs(device.massBalanceGramsPerSecond());
                massResidualMax = Double.isNaN(massResidualMax)
                        ? magnitude : Math.max(massResidualMax, magnitude);
            }
            if (finite(device.dutyWatts()) && device.dutyWatts() != 0.0)
            {
                dutyDevices++;
                if (device.dutyWatts() > 0.0) heatingWatts += device.dutyWatts();
                else coolingWatts += device.dutyWatts();
            }
            if (finite(device.energyBalanceWatts()))
            {
                energyResidualDevices++;
                double magnitude = Math.abs(device.energyBalanceWatts());
                energyResidualMax = Double.isNaN(energyResidualMax)
                        ? magnitude : Math.max(energyResidualMax, magnitude);
            }
        }
        double circulationMol = 0.0;
        double circulationGrams = 0.0;
        for (StreamRow stream : streamRows)
        {
            if (!stream.present()) continue;
            if (finite(stream.totalMolPerSecond())) circulationMol += stream.totalMolPerSecond();
            if (finite(stream.gramsPerSecond())) circulationGrams += stream.gramsPerSecond();
        }

        MaterialSummary material = new MaterialSummary(inventoryMol, inventoryGrams,
                circulationMol, circulationGrams, massResidualMax, massResidualDevices);
        EnergySummary energy = new EnergySummary(heatingWatts, coolingWatts,
                energyResidualMax, energyResidualDevices, dutyDevices);
        return new BalanceSnapshot(anchor, status, mode, paused, converged, stepCount,
                simulatedSeconds, detail, gameTime, material, energy,
                deviceRows, streamRows, diagnostics, hiddenDevices, hiddenStreams);
    }

    /**
     * Diagnostic English text used by {@code /chemical balance} (players and
     * console get the same lines). The GUI renders the same record with
     * localized labels instead, so both viewers always show the same numbers.
     *
     * @param advanced include the component rows, every device/stream row and
     *                 the full diagnostic list
     */
    public List<String> describe(boolean advanced)
    {
        List<String> lines = new ArrayList<>();
        if (!present())
        {
            lines.add("no flowsheet network at " + anchor.toShortString()
                    + (STATUS_NO_LEVEL.equals(status) ? " (no server level in this source)" : ""));
            return lines;
        }
        lines.add(String.format(Locale.ROOT,
                "flowsheet %s status=%s%s mode=%s steps=%d sim=%ss",
                anchor.toShortString(), status, paused ? " PAUSED" : "", mode, stepCount,
                fmt(simulatedSeconds, 1)));
        int deviceTotal = devices.size() + hiddenDevices;
        int streamTotal = streams.size() + hiddenStreams;
        lines.add("  devices=" + deviceTotal + " streams=" + streamTotal
                + " diagnostics=" + diagnostics.size());
        lines.add(String.format(Locale.ROOT,
                "  material: inventory=%s mol / %s g, circulation=%s mol/s / %s g/s",
                fmt(material.inventoryMol(), 4), fmt(material.inventoryGrams(), 3),
                fmt(material.circulationMolPerSecond(), 6), fmt(material.circulationGramsPerSecond(), 4)));
        if (material.massResidualDevices() > 0)
            lines.add(String.format(Locale.ROOT,
                    "  material closure: max |residual|=%s g/s over %d device(s)",
                    fmt(material.massResidualMaxGramsPerSecond(), 6),
                    material.massResidualDevices()));
        else
            lines.add("  material closure: no device publishes a mass balance metric");
        lines.add(String.format(Locale.ROOT,
                "  energy: heating=%s W cooling=%s W over %d device(s)",
                fmt(energy.heatingWatts(), 2), fmt(energy.coolingWatts(), 2), energy.dutyDevices()));
        if (energy.residualDevices() > 0)
            lines.add(String.format(Locale.ROOT,
                    "  energy closure: max |residual|=%s W over %d device(s)",
                    fmt(energy.residualMaxWatts(), 4), energy.residualDevices()));
        else
            lines.add("  energy closure: no device publishes an energy balance metric");

        int deviceLimit = advanced ? devices.size() : Math.min(devices.size(), 6);
        lines.add("  devices:");
        for (int index = 0; index < deviceLimit; index++)
        {
            DeviceRow device = devices.get(index);
            lines.add(String.format(Locale.ROOT,
                    "    %s %s @%d,%d,%d status=%s T=%s K P=%s kPa holdup=%s mol / %s g",
                    device.kind(), device.id(), device.x(), device.y(), device.z(),
                    device.status(), fmt(device.temperatureK(), 2), fmt(device.pressurePa() / 1000.0, 2),
                    fmt(device.holdupMol(), 4), fmt(device.holdupGrams(), 3)));
            if (advanced)
            {
                if (!device.topComponent().isBlank())
                    lines.add("      top component: " + device.topComponent());
                if (device.pumpRpm() > 0)
                    lines.add("      pump " + device.pumpRpm() + " RPM");
                lines.add(String.format(Locale.ROOT,
                        "      mass in=%s g/s out=%s g/s, enthalpy in=%s W out=%s W",
                        fmt(device.massInGramsPerSecond(), 4), fmt(device.massOutGramsPerSecond(), 4),
                        fmt(device.enthalpyInWatts(), 2), fmt(device.enthalpyOutWatts(), 2)));
                if (finite(device.massBalanceGramsPerSecond()))
                    lines.add("      mass balance residual: "
                            + fmt(device.massBalanceGramsPerSecond(), 6) + " g/s");
                if (finite(device.energyBalanceWatts()))
                    lines.add("      energy balance residual: "
                            + fmt(device.energyBalanceWatts(), 4) + " W");
                if (finite(device.dutyWatts()))
                    lines.add("      duty: " + fmt(device.dutyWatts(), 2) + " W");
                for (MetricRow metric : device.metrics())
                    lines.add("      " + metric.key() + "=" + metric.value());
            }
        }
        if (!advanced && devices.size() > deviceLimit)
            lines.add("    ... " + (devices.size() - deviceLimit) + " device(s) not shown (advanced shows all)");

        int streamLimit = advanced ? streams.size() : Math.min(streams.size(), 8);
        lines.add("  streams:");
        for (int index = 0; index < streamLimit; index++)
        {
            StreamRow stream = streams.get(index);
            if (!stream.present())
            {
                lines.add("    " + stream.edgeId() + " " + stream.fromDevice() + "." + stream.fromPort()
                        + " -> " + stream.toDevice() + "." + stream.toPort() + " no solved stream");
                continue;
            }
            lines.add(String.format(Locale.ROOT,
                    "    %s %s.%s -> %s.%s %s mol/s %s g/s %s K %s kPa %s",
                    stream.edgeId(), stream.fromDevice(), stream.fromPort(),
                    stream.toDevice(), stream.toPort(),
                    fmt(stream.totalMolPerSecond(), 6), fmt(stream.gramsPerSecond(), 4),
                    fmt(stream.temperatureK(), 2), fmt(stream.pressurePa() / 1000.0, 2),
                    stream.phase().toLowerCase(Locale.ROOT)));
            if (advanced)
                for (ComponentRow component : stream.components())
                    lines.add(String.format(Locale.ROOT,
                            "      %s %s mol/s %s g/s", component.speciesId(),
                            fmt(component.molPerSecond(), 6), fmt(component.gramsPerSecond(), 4)));
            if (advanced && stream.hiddenComponents() > 0)
                lines.add("      ... " + stream.hiddenComponents() + " component(s) not shown");
        }
        if (!advanced && streams.size() > streamLimit)
            lines.add("    ... " + (streams.size() - streamLimit) + " stream(s) not shown (advanced shows all)");
        if (hiddenStreams > 0)
            lines.add("    ... " + hiddenStreams + " stream(s) truncated by the packet budget");

        if (!diagnostics.isEmpty())
        {
            lines.add("  diagnostics:");
            for (DiagnosticRow diagnostic : diagnostics)
                lines.add("    " + diagnostic.code() + ": " + diagnostic.message()
                        + (diagnostic.deviceId() == null || diagnostic.deviceId().isBlank()
                        ? "" : " [" + diagnostic.deviceId() + "]"));
        }
        if (lines.size() > MAX_DESCRIBE_LINES)
            return new ArrayList<>(lines.subList(0, MAX_DESCRIBE_LINES));
        return lines;
    }

    /** Formats a value, "-" when it is not a finite measurement. */
    public static String fmt(double value, int decimals)
    {
        if (!finite(value)) return "-";
        return String.format(Locale.ROOT, "%." + decimals + "f", value);
    }

    private static boolean finite(double value)
    {
        return Double.isFinite(value);
    }

    /** Lower-case phase label used by the text output; never null. */
    public static String phaseText(String phase)
    {
        return phase == null || phase.isBlank() ? "-" : phase.toLowerCase(Locale.ROOT);
    }

    /**
     * Material balance part of the snapshot.
     *
     * @param inventoryMol                total holdup of the network, mol
     * @param inventoryGrams              total holdup, g
     * @param circulationMolPerSecond     sum over all solved edges, mol/s
     * @param circulationGramsPerSecond   sum over all solved edges, g/s
     * @param massResidualMaxGramsPerSecond largest published mass residual, NaN when none
     * @param massResidualDevices         devices publishing a mass balance metric
     */
    public record MaterialSummary(double inventoryMol, double inventoryGrams,
                                  double circulationMolPerSecond, double circulationGramsPerSecond,
                                  double massResidualMaxGramsPerSecond, int massResidualDevices)
    {
        public static final MaterialSummary EMPTY = new MaterialSummary(
                0.0, 0.0, 0.0, 0.0, Double.NaN, 0);
    }

    /**
     * Energy balance part of the snapshot. Duties follow the core convention
     * ({@code StreamApi.EnergyFlow}: positive = into the device), so the heating
     * and cooling totals are the positive and negative duty sums.
     *
     * @param heatingWatts    sum of positive device duties, W
     * @param coolingWatts    sum of negative device duties, W (negative)
     * @param residualMaxWatts largest published energy residual, NaN when none
     * @param residualDevices devices publishing an energy balance metric
     * @param dutyDevices     devices publishing any duty
     */
    public record EnergySummary(double heatingWatts, double coolingWatts,
                                double residualMaxWatts, int residualDevices, int dutyDevices)
    {
        public static final EnergySummary EMPTY = new EnergySummary(
                0.0, 0.0, Double.NaN, 0, 0);
    }

    /** One live metric row of a device (key and already-formatted value). */
    public record MetricRow(String key, String value)
    {
        public MetricRow
        {
            if (key == null) key = "";
            if (value == null) value = "";
        }
    }

    /**
     * One device row.
     *
     * <p>{@code massBalanceGramsPerSecond} / {@code energyBalanceWatts} are the
     * unit's own published closure numbers (NaN when the unit does not publish
     * them); {@code massIn/out} and {@code enthalpyIn/out} are aggregated from
     * the solved edges by the snapshot builder.</p>
     */
    public record DeviceRow(String id, String kind, int x, int y, int z, String status,
                            double temperatureK, double pressurePa,
                            double holdupMol, double holdupGrams, String topComponent, int pumpRpm,
                            double massInGramsPerSecond, double massOutGramsPerSecond,
                            double enthalpyInWatts, double enthalpyOutWatts,
                            double massBalanceGramsPerSecond, double energyBalanceWatts,
                            double dutyWatts, List<MetricRow> metrics)
    {
        public DeviceRow
        {
            if (id == null) id = "";
            if (kind == null) kind = "";
            if (status == null) status = "";
            if (topComponent == null) topComponent = "";
            metrics = List.copyOf(metrics == null ? List.of() : metrics);
        }
    }

    /** One component of one solved stream (mol/s and g/s). */
    public record ComponentRow(String speciesId, double molPerSecond, double gramsPerSecond)
    {
        public ComponentRow
        {
            if (speciesId == null) speciesId = "";
        }
    }

    /**
     * One solved edge. {@code present} is false when the flowsheet has the edge
     * but the last solve produced no stream for it yet.
     */
    public record StreamRow(String edgeId, String fromDevice, String fromPort,
                            String toDevice, String toPort, boolean present,
                            double totalMolPerSecond, double gramsPerSecond,
                            double temperatureK, double pressurePa, String phase,
                            List<ComponentRow> components, int hiddenComponents)
    {
        public StreamRow
        {
            if (edgeId == null) edgeId = "";
            if (fromDevice == null) fromDevice = "";
            if (fromPort == null) fromPort = "";
            if (toDevice == null) toDevice = "";
            if (toPort == null) toPort = "";
            if (phase == null) phase = "";
            components = List.copyOf(components == null ? List.of() : components);
            hiddenComponents = Math.max(0, hiddenComponents);
        }
    }

    /** One solve/compile diagnostic of the network. */
    public record DiagnosticRow(String code, String message, String deviceId)
    {
        public DiagnosticRow
        {
            if (code == null) code = "";
            if (message == null) message = "";
            if (deviceId == null) deviceId = "";
            if (message.length() > MAX_TEXT_CHARS)
                message = message.substring(0, MAX_TEXT_CHARS) + "...";
        }
    }
}
