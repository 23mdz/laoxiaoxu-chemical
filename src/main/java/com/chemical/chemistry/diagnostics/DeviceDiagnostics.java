package com.chemical.chemistry.diagnostics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * V10.1: the one rule set every core device shares.
 *
 * <p>The input is a pure {@link DeviceObservation}; the output is the ordered
 * list of {@link DeviceStatus} rows a player can act on. The rules are
 * deliberately conservative:</p>
 *
 * <ul>
 *   <li><b>OVERPRESSURE</b> - CRITICAL when the head-space pressure is above
 *       {@value #CRITICAL_PRESSURE_KPA} kPa on any vessel, or above
 *       {@value #SEALED_CRITICAL_PRESSURE_KPA} kPa on a sealed vessel; a sealed
 *       vessel above {@value #SEALED_WARNING_PRESSURE_KPA} kPa is a WARNING.
 *       An unsealed vessel between the warning and critical thresholds does not
 *       report overpressure because its pressure cannot build further.</li>
 *   <li><b>BLOCKED</b> - WARNING when the network already raised an alarm or a
 *       pipe/valve/outlet is known to be blocked.</li>
 *   <li><b>STARVED</b> - WARNING when the fill fraction fell below
 *       {@value #STARVED_FILL_FRACTION} or the device lost its heat / redstone /
 *       rotation. An unknown (NaN) fill never starves the device by itself.</li>
 *   <li><b>POISONED</b> - CRITICAL when the contents are toxic or the catalyst
 *       charge is exhausted/poisoned.</li>
 * </ul>
 *
 * <p>Rows are sorted safety first ({@link DeviceStatus#alwaysVisible()}) and then
 * by the {@link FaultKind} display order, so a critical hazard can never be
 * pushed below a flow warning. The class has no Minecraft types: the same rules
 * run on the server, on the client HUD and in JUnit.</p>
 */
public final class DeviceDiagnostics
{
    /** Pressure (kPa) that is critical even in an open vessel. */
    public static final double CRITICAL_PRESSURE_KPA = 300.0;
    /** Pressure (kPa) that is critical once the vessel is sealed. */
    public static final double SEALED_CRITICAL_PRESSURE_KPA = 200.0;
    /** Pressure (kPa) that warns on a sealed vessel. */
    public static final double SEALED_WARNING_PRESSURE_KPA = 150.0;
    /** Fill fraction below which the device reports STARVED. */
    public static final double STARVED_FILL_FRACTION = 0.02;

    /**
     * Display order: safety rows first, then the fixed {@link FaultKind} order.
     * Stable, so two rows of the same fault never swap between refreshes.
     */
    public static final Comparator<DeviceStatus> ORDER = Comparator
            .comparing((DeviceStatus status) -> !status.alwaysVisible())
            .thenComparing(status -> status.fault().ordinal());

    private DeviceDiagnostics()
    {
    }

    /**
     * The ordered status rows of one observation. An empty list means "nothing
     * wrong" (an empty/unknown device observation is healthy, not an error).
     */
    public static List<DeviceStatus> inspect(DeviceObservation observation)
    {
        if (observation == null) return List.of();
        List<DeviceStatus> statuses = new ArrayList<>(FaultKind.values().length);

        Severity overpressure = overpressureSeverity(observation);
        if (overpressure != null)
            statuses.add(DeviceStatus.of(observation.kind(), FaultKind.OVERPRESSURE, overpressure));

        if (observation.alarm() || observation.flowBlocked())
            statuses.add(DeviceStatus.of(observation.kind(), FaultKind.BLOCKED, Severity.WARNING));

        double fill = observation.fillFraction();
        boolean empty = Double.isFinite(fill) && fill < STARVED_FILL_FRACTION;
        if (empty || !observation.powered())
            statuses.add(DeviceStatus.of(observation.kind(), FaultKind.STARVED, Severity.WARNING));

        if (observation.toxic() || observation.catalystDepleted())
            statuses.add(DeviceStatus.of(observation.kind(), FaultKind.POISONED, Severity.CRITICAL));

        statuses.sort(ORDER);
        return List.copyOf(statuses);
    }

    /** True when the observation produces at least one always-visible safety row. */
    public static boolean hasSafetyReading(DeviceObservation observation)
    {
        for (DeviceStatus status : inspect(observation))
            if (status.alwaysVisible()) return true;
        return false;
    }

    /**
     * Overpressure classification: CRITICAL above 300 kPa, or above 200 kPa on a
     * sealed vessel; WARNING above 150 kPa on a sealed vessel; {@code null}
     * otherwise (including an unknown/NaN or negative pressure).
     */
    private static Severity overpressureSeverity(DeviceObservation observation)
    {
        if (!observation.hasPressure()) return null;
        double pressure = observation.pressureKpa();
        if (pressure > CRITICAL_PRESSURE_KPA) return Severity.CRITICAL;
        if (observation.sealed() && pressure > SEALED_CRITICAL_PRESSURE_KPA) return Severity.CRITICAL;
        if (observation.sealed() && pressure > SEALED_WARNING_PRESSURE_KPA) return Severity.WARNING;
        return null;
    }
}
