package com.chemical.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V11-01: pure JUnit coverage of the ten animation state machines.
 *
 * <p>Each animation is exercised while running, stopped and faulted, across
 * advancing game time and partial ticks, and its phase must stay in
 * {@code [0, 1)}.</p>
 */
class DeviceAnimationTest
{
    @Test
    void enumHasTheTenSpecifiedAnimations()
    {
        Set<DeviceAnimation> expected = EnumSet.of(
                DeviceAnimation.PUMP, DeviceAnimation.STIRRER,
                DeviceAnimation.HEATING_MANTLE, DeviceAnimation.COOLING_JACKET,
                DeviceAnimation.DISTILLATION, DeviceAnimation.COMPRESSOR,
                DeviceAnimation.ABSORBER, DeviceAnimation.GAS_SEPARATOR,
                DeviceAnimation.ELECTROLYZER, DeviceAnimation.ROASTER);
        assertEquals(10, DeviceAnimation.values().length);
        assertEquals(expected, EnumSet.allOf(DeviceAnimation.class));
    }

    @ParameterizedTest(name = "{0} running phase stays in [0, 1)")
    @EnumSource(DeviceAnimation.class)
    void runningPhaseStaysInTheUnitInterval(DeviceAnimation animation)
    {
        for (long time = 0; time < 400; time += 7)
        {
            float phase = animation.phase(true, false, time, 0.25f);
            assertTrue(phase >= 0f && phase < 1f,
                    animation + " phase out of range at t=" + time + ": " + phase);
        }
    }

    @ParameterizedTest(name = "{0} stopped is parked at zero")
    @EnumSource(DeviceAnimation.class)
    void stoppedPhaseIsZero(DeviceAnimation animation)
    {
        assertEquals(0f, animation.phase(false, false, 1234L, 0.5f));
    }

    @ParameterizedTest(name = "{0} fault is parked at zero")
    @EnumSource(DeviceAnimation.class)
    void faultPhaseIsZero(DeviceAnimation animation)
    {
        assertEquals(0f, animation.phase(true, true, 1234L, 0.5f));
        assertEquals(0f, animation.phase(true, true, 1234L, 0.5f, animation.rpm()));
    }

    @ParameterizedTest(name = "{0} advances with game time")
    @EnumSource(DeviceAnimation.class)
    void gameTimeAdvancesThePhase(DeviceAnimation animation)
    {
        float before = animation.phase(true, false, 1000L, 0f);
        float after = animation.phase(true, false, 1001L, 0f);
        assertNotEquals(before, after, animation + " must move when game time advances");
    }

    @ParameterizedTest(name = "{0} wraps after one cycle")
    @EnumSource(DeviceAnimation.class)
    void aFullCycleWrapsBackToTheStart(DeviceAnimation animation)
    {
        assertEquals(0f, animation.phase(true, false, animation.cycleTicks(), 0f), 1e-6f);
        assertEquals(0f, animation.phase(true, false, animation.cycleTicks() * 2L, 0f), 1e-6f);
    }

    @ParameterizedTest(name = "{0} advances with the partial tick")
    @EnumSource(DeviceAnimation.class)
    void partialTickAdvancesThePhase(DeviceAnimation animation)
    {
        float boundary = animation.phase(true, false, 0L, 0f);
        float midTick = animation.phase(true, false, 0L, 0.5f);
        assertNotEquals(boundary, midTick);
        assertTrue(midTick > 0f && midTick < 1f);
    }

    @ParameterizedTest(name = "{0} has a positive nominal speed and direction")
    @EnumSource(DeviceAnimation.class)
    void everyAnimationHasAPositiveSpeedAndDirection(DeviceAnimation animation)
    {
        assertTrue(animation.rpm() > 0);
        assertTrue(animation.direction() == 1 || animation.direction() == -1);
        assertTrue(animation.cycleTicks() > 0);
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "pump, PUMP",
            "round_flask, STIRRER",
            "reactor, STIRRER",
            "heating_mantle, HEATING_MANTLE",
            "cooling_jacket, COOLING_JACKET",
            "distillation_flask, DISTILLATION",
            "process_compressor, COMPRESSOR",
            "process_absorber, ABSORBER",
            "process_gas_separation, GAS_SEPARATOR",
            "process_electrolyzer, ELECTROLYZER",
            "process_roaster, ROASTER"
    })
    void apparatusIdsMapToTheirAnimation(String apparatusId, DeviceAnimation expected)
    {
        assertEquals(expected, DeviceAnimation.forApparatus(apparatusId));
        assertEquals(expected, DeviceAnimation.forApparatus(apparatusId.toUpperCase()));
    }

    @Test
    void unknownOrMissingApparatusHasNoAnimation()
    {
        assertNull(DeviceAnimation.forApparatus(null));
        assertNull(DeviceAnimation.forApparatus(""));
        assertNull(DeviceAnimation.forApparatus("definitely_not_a_device"));
    }

    @Test
    void explicitSpeedScalesThePhaseAndZeroSpeedStopsIt()
    {
        DeviceAnimation stirrer = DeviceAnimation.STIRRER;
        float slow = stirrer.phase(true, false, 10L, 0f, 300);
        float fast = stirrer.phase(true, false, 10L, 0f, 600);
        assertNotEquals(slow, fast);
        assertEquals(0f, stirrer.phase(true, false, 10L, 0f, 0));
        assertEquals(0f, stirrer.phase(true, false, 10L, 0f, -10));
    }

    @Test
    void negativeTimeAndNonFiniteValuesStayWellDefined()
    {
        for (DeviceAnimation animation : DeviceAnimation.values())
        {
            float negative = animation.phase(true, false, -10L, 0f);
            assertTrue(negative >= 0f && negative < 1f);
            assertEquals(0f, animation.phase(true, false, 5L, Float.NaN));
            assertEquals(0f, animation.phase(true, false, 5L, Float.POSITIVE_INFINITY));
            assertNotNull(animation.toString());
        }
    }
}
