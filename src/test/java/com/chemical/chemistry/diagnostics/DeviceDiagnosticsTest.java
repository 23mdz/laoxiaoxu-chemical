package com.chemical.chemistry.diagnostics;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V10.1: the shared diagnostic rules of the eight core devices.
 *
 * <p>The matrix test walks all 8 {@link DeviceKind} values x 4 {@link FaultKind}
 * values and checks that a single trigger hits exactly the target row (kind,
 * fault, severity, default keys, always-visible flag). The remaining tests pin
 * the thresholds, the sorting contract and the two safety helpers.</p>
 */
class DeviceDiagnosticsTest
{
    private static DeviceObservation observation(DeviceKind kind, double pressureKpa, boolean sealed,
                                                 double fill, boolean flowBlocked, boolean powered,
                                                 boolean toxic, boolean catalystDepleted, boolean alarm)
    {
        return new DeviceObservation(kind, pressureKpa, 20.0, sealed, fill, flowBlocked,
                powered, toxic, catalystDepleted, alarm);
    }

    /** One observation that triggers exactly the requested fault family. */
    private static DeviceObservation faultObservation(DeviceKind kind, FaultKind fault)
    {
        return switch (fault)
        {
            case OVERPRESSURE -> observation(kind, 400.0, false, 0.5, false, true, false, false, false);
            case BLOCKED -> observation(kind, 101.325, false, 0.5, true, true, false, false, false);
            case STARVED -> observation(kind, 101.325, false, 0.01, false, true, false, false, false);
            case POISONED -> observation(kind, 101.325, false, 0.5, false, true, true, false, false);
        };
    }

    private static Severity expectedSeverity(FaultKind fault)
    {
        return fault == FaultKind.OVERPRESSURE || fault == FaultKind.POISONED
                ? Severity.CRITICAL : Severity.WARNING;
    }

    private static List<FaultKind> faults(List<DeviceStatus> statuses)
    {
        return statuses.stream().map(DeviceStatus::fault).toList();
    }

    @Test
    void matrixHitsExactlyTheTargetFaultForEveryDeviceAndFault()
    {
        for (DeviceKind kind : DeviceKind.values())
        {
            for (FaultKind fault : FaultKind.values())
            {
                List<DeviceStatus> statuses = DeviceDiagnostics.inspect(faultObservation(kind, fault));
                assertEquals(1, statuses.size(), kind.id() + "/" + fault + " must hit one row");
                DeviceStatus status = statuses.get(0);
                assertEquals(kind, status.kind(), kind.id() + "/" + fault);
                assertEquals(fault, status.fault(), kind.id() + "/" + fault);
                assertEquals(expectedSeverity(fault), status.severity(), kind.id() + "/" + fault);
                String messageKey = "chemical.diagnostic." + kind.id() + "."
                        + fault.name().toLowerCase(Locale.ROOT);
                assertEquals(messageKey, status.messageKey(), kind.id() + "/" + fault);
                assertEquals(messageKey + ".action", status.actionKey(), kind.id() + "/" + fault);
                assertFalse(status.actionKey().isBlank(), kind.id() + "/" + fault);
            }
        }
    }

    @Test
    void healthyObservationReportsNothingForEveryDevice()
    {
        for (DeviceKind kind : DeviceKind.values())
            assertTrue(DeviceDiagnostics.inspect(DeviceObservation.healthy(kind)).isEmpty(), kind.id());
    }

    @Test
    void nullObservationIsEmpty()
    {
        assertTrue(DeviceDiagnostics.inspect(null).isEmpty());
        assertFalse(DeviceDiagnostics.hasSafetyReading(null));
    }

    @Test
    void emptyContainerReportsOnlyStarved()
    {
        List<DeviceStatus> statuses = DeviceDiagnostics.inspect(
                observation(DeviceKind.REACTOR, 0.0, false, 0.0, false, true, false, false, false));
        assertEquals(List.of(FaultKind.STARVED), faults(statuses));
        assertEquals(Severity.WARNING, statuses.get(0).severity());
    }

    @Test
    void nanPressureNeverReportsOverpressure()
    {
        List<DeviceStatus> statuses = DeviceDiagnostics.inspect(
                observation(DeviceKind.REACTOR, Double.NaN, true, 0.5, false, true, false, false, false));
        assertTrue(statuses.isEmpty());
        assertFalse(DeviceDiagnostics.hasSafetyReading(
                observation(DeviceKind.REACTOR, Double.NaN, true, 0.5, false, true, false, false, false)));
    }

    @Test
    void nanFillNeverStarvesByItself()
    {
        assertTrue(DeviceDiagnostics.inspect(
                observation(DeviceKind.PUMP, 101.325, false, Double.NaN, false, true,
                        false, false, false)).isEmpty());
    }

    @Test
    void unsealedVesselOnlyFailsAboveThreeHundredKpa()
    {
        assertTrue(DeviceDiagnostics.inspect(pressure(300.0, false)).isEmpty());
        List<DeviceStatus> critical = DeviceDiagnostics.inspect(pressure(300.1, false));
        assertEquals(List.of(FaultKind.OVERPRESSURE), faults(critical));
        assertEquals(Severity.CRITICAL, critical.get(0).severity());
    }

    @Test
    void sealedVesselHasLowerOverpressureThresholds()
    {
        assertTrue(DeviceDiagnostics.inspect(pressure(150.0, true)).isEmpty());
        List<DeviceStatus> warning = DeviceDiagnostics.inspect(pressure(150.1, true));
        assertEquals(List.of(FaultKind.OVERPRESSURE), faults(warning));
        assertEquals(Severity.WARNING, warning.get(0).severity());

        assertEquals(Severity.WARNING, DeviceDiagnostics.inspect(pressure(200.0, true)).get(0).severity());
        assertEquals(Severity.CRITICAL, DeviceDiagnostics.inspect(pressure(200.1, true)).get(0).severity());
        assertEquals(Severity.CRITICAL, DeviceDiagnostics.inspect(pressure(400.0, true)).get(0).severity());
    }

    @Test
    void unsealedVesselBetweenTheThresholdsDoesNotReportOverpressure()
    {
        assertTrue(DeviceDiagnostics.inspect(pressure(150.1, false)).isEmpty());
        assertTrue(DeviceDiagnostics.inspect(pressure(250.0, false)).isEmpty());
    }

    private static DeviceObservation pressure(double kpa, boolean sealed)
    {
        return observation(DeviceKind.REACTOR, kpa, sealed, 0.5, false, true, false, false, false);
    }

    @Test
    void alarmAndBlockedBothReportBlocked()
    {
        List<DeviceStatus> byAlarm = DeviceDiagnostics.inspect(
                observation(DeviceKind.COMPRESSOR, 101.325, false, 0.5, false, true, false, false, true));
        assertEquals(List.of(FaultKind.BLOCKED), faults(byAlarm));
        List<DeviceStatus> byFlow = DeviceDiagnostics.inspect(
                observation(DeviceKind.COMPRESSOR, 101.325, false, 0.5, true, true, false, false, false));
        assertEquals(List.of(FaultKind.BLOCKED), faults(byFlow));
        assertEquals(Severity.WARNING, byFlow.get(0).severity());
    }

    @Test
    void starvedComesFromLowFillOrLostPowerButOnlyOnce()
    {
        List<DeviceStatus> byFill = DeviceDiagnostics.inspect(
                observation(DeviceKind.ABSORBER, 101.325, false, 0.019, false, true, false, false, false));
        assertEquals(List.of(FaultKind.STARVED), faults(byFill));
        List<DeviceStatus> byPower = DeviceDiagnostics.inspect(
                observation(DeviceKind.ABSORBER, 101.325, false, 0.5, false, false, false, false, false));
        assertEquals(List.of(FaultKind.STARVED), faults(byPower));
        List<DeviceStatus> both = DeviceDiagnostics.inspect(
                observation(DeviceKind.ABSORBER, 101.325, false, 0.0, false, false, false, false, false));
        assertEquals(List.of(FaultKind.STARVED), faults(both));
    }

    @Test
    void poisonedComesFromToxicContentsOrSpentCatalyst()
    {
        List<DeviceStatus> toxic = DeviceDiagnostics.inspect(
                observation(DeviceKind.ELECTROLYZER, 101.325, false, 0.5, false, true, true, false, false));
        assertEquals(List.of(FaultKind.POISONED), faults(toxic));
        assertEquals(Severity.CRITICAL, toxic.get(0).severity());
        List<DeviceStatus> catalyst = DeviceDiagnostics.inspect(
                observation(DeviceKind.ELECTROLYZER, 101.325, false, 0.5, false, true, false, true, false));
        assertEquals(List.of(FaultKind.POISONED), faults(catalyst));
    }

    @Test
    void rowsAreSortedSafetyFirstThenFaultOrder()
    {
        DeviceObservation all = observation(DeviceKind.REACTOR, 400.0, true, 0.01,
                true, false, true, true, true);
        assertEquals(List.of(FaultKind.OVERPRESSURE, FaultKind.POISONED,
                        FaultKind.BLOCKED, FaultKind.STARVED),
                faults(DeviceDiagnostics.inspect(all)));

        DeviceObservation warningAndFlow = observation(DeviceKind.REACTOR, 160.0, true, 0.5,
                true, true, false, false, false);
        assertEquals(List.of(FaultKind.OVERPRESSURE, FaultKind.BLOCKED),
                faults(DeviceDiagnostics.inspect(warningAndFlow)));
    }

    @Test
    void defaultKeysFollowTheKindAndFaultContract()
    {
        for (DeviceKind kind : DeviceKind.values())
        {
            for (FaultKind fault : FaultKind.values())
            {
                DeviceStatus status = DeviceStatus.of(kind, fault, Severity.WARNING);
                String expected = "chemical.diagnostic." + kind.id() + "."
                        + fault.name().toLowerCase(Locale.ROOT);
                assertEquals(expected, status.messageKey());
                assertEquals(expected + ".action", status.actionKey());
                assertEquals(fault.name().toLowerCase(Locale.ROOT), status.faultId());
            }
        }
    }

    @Test
    void customKeysArePreserved()
    {
        DeviceStatus custom = new DeviceStatus(DeviceKind.PUMP, FaultKind.BLOCKED,
                Severity.WARNING, "custom.message", "custom.action");
        assertEquals("custom.message", custom.messageKey());
        assertEquals("custom.action", custom.actionKey());
        assertNotEquals(DeviceStatus.defaultMessageKey(DeviceKind.PUMP, FaultKind.BLOCKED),
                custom.messageKey());
    }

    @Test
    void alwaysVisibleCoversCriticalPressureAndPoisoning()
    {
        assertTrue(DeviceStatus.of(DeviceKind.REACTOR, FaultKind.BLOCKED, Severity.CRITICAL)
                .alwaysVisible());
        assertTrue(DeviceStatus.of(DeviceKind.REACTOR, FaultKind.OVERPRESSURE, Severity.WARNING)
                .alwaysVisible());
        assertTrue(DeviceStatus.of(DeviceKind.REACTOR, FaultKind.POISONED, Severity.WARNING)
                .alwaysVisible());
        assertFalse(DeviceStatus.of(DeviceKind.REACTOR, FaultKind.BLOCKED, Severity.WARNING)
                .alwaysVisible());
        assertFalse(DeviceStatus.of(DeviceKind.REACTOR, FaultKind.STARVED, Severity.WARNING)
                .alwaysVisible());
        assertTrue(DeviceStatus.of(DeviceKind.REACTOR, FaultKind.STARVED, Severity.CRITICAL)
                .alwaysVisible());
    }

    @Test
    void hasSafetyReadingReportsOnlyAlwaysVisibleRows()
    {
        assertFalse(DeviceDiagnostics.hasSafetyReading(DeviceObservation.healthy(DeviceKind.REACTOR)));
        assertFalse(DeviceDiagnostics.hasSafetyReading(
                observation(DeviceKind.PUMP, 101.325, false, 0.5, true, true, false, false, false)));
        assertFalse(DeviceDiagnostics.hasSafetyReading(
                observation(DeviceKind.PUMP, 101.325, false, 0.01, false, false, false, false, false)));
        assertTrue(DeviceDiagnostics.hasSafetyReading(pressure(400.0, false)));
        assertTrue(DeviceDiagnostics.hasSafetyReading(pressure(160.0, true)));
        assertTrue(DeviceDiagnostics.hasSafetyReading(
                observation(DeviceKind.ABSORBER, 101.325, false, 0.5, false, true, true, false, false)));
        assertTrue(DeviceDiagnostics.hasSafetyReading(
                observation(DeviceKind.ABSORBER, 101.325, false, 0.5, false, true, false, true, false)));
    }
}
