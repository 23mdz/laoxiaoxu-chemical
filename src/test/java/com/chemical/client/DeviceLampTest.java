package com.chemical.client;

import com.chemical.chemistry.diagnostics.DeviceKind;
import com.chemical.chemistry.diagnostics.DeviceStatus;
import com.chemical.chemistry.diagnostics.FaultKind;
import com.chemical.chemistry.diagnostics.Severity;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V11-02: pure JUnit coverage of the three-colour status lamp derivation,
 * colour palette and shape redundancy.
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
    void runningDeviceIsTheGuideGreen()
    {
        DeviceLamp lamp = DeviceLamp.forDevice(true, false, false);
        assertEquals(DeviceLamp.RUN, lamp);
        assertEquals(0xFF46D06A, lamp.argb());
        assertEquals(0x46D06A, lamp.rgb());
        assertTrue(lamp.lit());
    }

    @Test
    void alarmIsTheGuideYellowAndBeatsRunning()
    {
        DeviceLamp lamp = DeviceLamp.forDevice(true, true, false);
        assertEquals(DeviceLamp.ALARM, lamp);
        assertEquals(0xFFFFD23F, lamp.argb());
    }

    @Test
    void faultIsTheGuideRedAndBeatsAlarm()
    {
        DeviceLamp lamp = DeviceLamp.forDevice(true, true, true);
        assertEquals(DeviceLamp.FAULT, lamp);
        assertEquals(0xFFFF4B4B, lamp.argb());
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

    @Test
    void lampColoursMatchTheArtStyleGuideSection23()
    {
        assertEquals(0xFF2A2F36, DeviceLamp.OFF.argb());
        assertEquals(0xFF46D06A, DeviceLamp.RUN.argb());
        assertEquals(0xFFFFD23F, DeviceLamp.ALARM.argb());
        assertEquals(0xFFFF4B4B, DeviceLamp.FAULT.argb());
        assertEquals(0x2A2F36, DeviceLamp.OFF.rgb());
        assertEquals(0x46D06A, DeviceLamp.RUN.rgb());
        assertEquals(0xFFD23F, DeviceLamp.ALARM.rgb());
        assertEquals(0xFF4B4B, DeviceLamp.FAULT.rgb());
    }

    @Test
    void theShapeEnumHasExactlyThreeSilhouettes()
    {
        assertEquals(3, LampShape.values().length);
        assertEquals(EnumSet.allOf(LampShape.class),
                EnumSet.of(LampShape.SQUARE, LampShape.TRIANGLE, LampShape.CROSS));
    }

    @Test
    void everyLampStateMapsToItsShapeAndOffHasNone()
    {
        assertEquals(LampShape.SQUARE, DeviceLamp.RUN.shape());
        assertEquals(LampShape.TRIANGLE, DeviceLamp.ALARM.shape());
        assertEquals(LampShape.CROSS, DeviceLamp.FAULT.shape());
        assertNull(DeviceLamp.OFF.shape());
        assertNull(LampShape.of(DeviceLamp.OFF));
        assertNull(LampShape.of(null));
    }

    @Test
    void unknownOrMissingStateFallsBackToOff()
    {
        assertEquals(DeviceLamp.OFF, DeviceLamp.resolve(null));
        assertFalse(DeviceLamp.resolve(null).lit());
        assertNull(LampShape.of(null));
        assertNull(LampShape.of(DeviceLamp.resolve(null)));
        assertEquals(DeviceLamp.OFF, DeviceLamp.resolve(DeviceLamp.OFF));
        assertEquals(DeviceLamp.RUN, DeviceLamp.resolve(DeviceLamp.RUN));
        assertEquals(DeviceLamp.ALARM, DeviceLamp.resolve(DeviceLamp.ALARM));
        assertEquals(DeviceLamp.FAULT, DeviceLamp.resolve(DeviceLamp.FAULT));
    }

    @Test
    void eachLitStateOwnsADistinctShape()
    {
        EnumSet<LampShape> shapes = EnumSet.noneOf(LampShape.class);
        for (DeviceLamp lamp : DeviceLamp.values())
        {
            if (!lamp.lit()) continue;
            assertTrue(shapes.add(lamp.shape()), lamp + " must own a distinct shape");
        }
        assertEquals(3, shapes.size());
    }
}
