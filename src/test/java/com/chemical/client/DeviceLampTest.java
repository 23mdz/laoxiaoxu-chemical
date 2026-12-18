package com.chemical.client;

import com.chemical.chemistry.diagnostics.DeviceKind;
import com.chemical.chemistry.diagnostics.DeviceStatus;
import com.chemical.chemistry.diagnostics.FaultKind;
import com.chemical.chemistry.diagnostics.Severity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V11-02: pure JUnit coverage of the three-colour status lamp derivation.
 */
class DeviceLampTest
{
    @Test
    void idleDeviceIsOff()
    {
        assertEquals(DeviceLamp.OFF, DeviceLamp.forDevice(false, false, false));
        assertFalse(DeviceLamp.OFF.lit());
    }

    @Test
    void runningDeviceIsTheSpecGreen()
    {
        DeviceLamp lamp = DeviceLamp.forDevice(true, false, false);
        assertEquals(DeviceLamp.RUN, lamp);
        assertEquals(0xFF4CAF50, lamp.argb());
        assertEquals(0x4CAF50, lamp.rgb());
        assertTrue(lamp.lit());
    }

    @Test
    void alarmIsTheSpecYellowAndBeatsRunning()
    {
        DeviceLamp lamp = DeviceLamp.forDevice(true, true, false);
        assertEquals(DeviceLamp.ALARM, lamp);
        assertEquals(0xFFE8A62F, lamp.argb());
    }

    @Test
    void faultIsTheSpecRedAndBeatsAlarm()
    {
        DeviceLamp lamp = DeviceLamp.forDevice(true, true, true);
        assertEquals(DeviceLamp.FAULT, lamp);
        assertEquals(0xFFD32F2F, lamp.argb());
    }

    @Test
    void criticalStatusDrivesTheFaultLampEvenWithoutAFlag()
    {
        List<DeviceStatus> rows = List.of(DeviceStatus.of(
                DeviceKind.REACTOR, FaultKind.OVERPRESSURE, Severity.CRITICAL));
        assertEquals(DeviceLamp.FAULT,
                DeviceLamp.forDevice(true, false, false, rows));
    }

    @Test
    void warningStatusDrivesTheAlarmLampEvenWithoutAFlag()
    {
        List<DeviceStatus> rows = List.of(DeviceStatus.of(
                DeviceKind.REACTOR, FaultKind.BLOCKED, Severity.WARNING));
        assertEquals(DeviceLamp.ALARM,
                DeviceLamp.forDevice(true, false, false, rows));
    }

    @Test
    void healthyStatusRowsLeaveTheRunningLampGreen()
    {
        DeviceStatus healthy = DeviceStatus.of(
                DeviceKind.PUMP, FaultKind.STARVED, Severity.OK);
        assertEquals(DeviceLamp.RUN,
                DeviceLamp.forDevice(true, false, false, List.of(healthy)));
        assertEquals(DeviceLamp.OFF,
                DeviceLamp.forDevice(false, false, false, List.of(healthy)));
    }

    @Test
    void criticalRowBeatsWarningRowAndNullInputIsSafe()
    {
        List<DeviceStatus> rows = List.of(
                DeviceStatus.of(DeviceKind.REACTOR, FaultKind.BLOCKED, Severity.WARNING),
                DeviceStatus.of(DeviceKind.REACTOR, FaultKind.POISONED, Severity.CRITICAL));
        assertEquals(DeviceLamp.FAULT, DeviceLamp.forDevice(true, false, false, rows));
        assertEquals(DeviceLamp.RUN, DeviceLamp.forDevice(true, false, false, null));
    }

    @Test
    void theFourLampColoursAreDistinctAndOpaque()
    {
        assertEquals(4, DeviceLamp.values().length);
        java.util.Set<Integer> colours = new java.util.HashSet<>();
        for (DeviceLamp lamp : DeviceLamp.values())
        {
            assertEquals(0xFF, (lamp.argb() >>> 24) & 0xFF, lamp + " must be opaque");
            assertTrue(colours.add(lamp.argb()), lamp + " must have a unique colour");
        }
    }
}
