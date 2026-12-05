package com.chemical.core.telemetry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.8: PID control law tests - simulation-time steps, output clamping,
 * conditional-integration anti-windup, derivative on measurement, bumpless
 * manual/auto transfer and the latched sensor fault fail-safe.
 */
class PidControllerTest
{
    private static PidController controller(double kp, double ki, double kd)
    {
        PidController pid = new PidController(kp, ki, kd);
        pid.setSensorRange(-1000.0, 1000.0);
        pid.setOutputLimits(0.0, 100.0);
        pid.setMode(PidController.Mode.AUTO);
        return pid;
    }

    @Test
    void outputIsClampedToTheConfiguredLimits()
    {
        PidController pid = controller(1.0, 0.0, 0.0);
        pid.setSetpoint(100.0);
        assertEquals(100.0, pid.update(0.0, 1.0), 1e-9);
        pid.setOutputLimits(0.0, 40.0);
        assertEquals(40.0, pid.update(0.0, 1.0), 1e-9);

        PidController negative = controller(-1.0, 0.0, 0.0);
        negative.setSetpoint(100.0);
        assertEquals(0.0, negative.update(0.0, 1.0), 1e-9);
        assertEquals(50.0, negative.update(150.0, 1.0), 1e-9);
    }

    @Test
    void manualModeReturnsTheManualOutput()
    {
        PidController pid = new PidController(1.0, 1.0, 0.0);
        pid.setOutputLimits(0.0, 100.0);
        pid.setManualOutput(30.0);
        pid.setMode(PidController.Mode.MANUAL);
        assertEquals(30.0, pid.update(0.0, 1.0), 1e-9);
        pid.setManualOutput(140.0);
        assertEquals(100.0, pid.update(0.0, 1.0), 1e-9);
    }

    @Test
    void antiWindupFreezesTheIntegralAtTheOutputLimit()
    {
        PidController pid = controller(1.0, 1.0, 0.0);
        pid.setSetpoint(10.0);
        for (int step = 0; step < 100; step++)
            pid.update(0.0, 1.0);
        assertEquals(100.0, pid.output(), 1e-9);
        // without anti-windup the integral would be ~1000; conditional
        // integration keeps it at the point where the output saturates
        assertTrue(pid.integralTerm() < 91.0,
                "integral must not wind up past the saturation point (got "
                        + pid.integralTerm() + ")");
        double afterReverse = pid.update(20.0, 1.0);
        assertTrue(afterReverse <= 70.0 + 1e-9,
                "a reversed error must leave the limit immediately (got " + afterReverse + ")");
    }

    @Test
    void derivativeActsOnMeasurementNotSetpoint()
    {
        PidController pid = controller(0.0, 0.0, 2.0);
        pid.setSetpoint(10.0);
        pid.enterAuto(5.0);
        assertEquals(0.0, pid.update(5.0, 1.0), 1e-9);
        // a setpoint step alone produces no derivative kick
        pid.setSetpoint(30.0);
        assertEquals(0.0, pid.update(5.0, 1.0), 1e-9);
        // a measurement step down produces a positive derivative term
        assertEquals(0.0, pid.update(6.0, 1.0), 1e-9);
        assertEquals(2.0, pid.update(5.0, 1.0), 1e-9);
    }

    @Test
    void bumplessTransferKeepsTheManualOutput()
    {
        PidController pid = new PidController(1.0, 1.0, 0.0);
        pid.setSetpoint(30.0);
        pid.setSensorRange(-1000.0, 1000.0);
        pid.setOutputLimits(0.0, 100.0);
        pid.setManualOutput(37.0);
        pid.setMode(PidController.Mode.MANUAL);
        assertEquals(37.0, pid.update(20.0, 1.0), 1e-9);
        pid.enterAuto(20.0);
        // the first automatic step must not jump away from 37 %
        assertEquals(37.0, pid.update(20.0, 1.0), 1e-9);
    }

    @Test
    void sensorFaultForcesTheSafeOutputAndLatches()
    {
        PidController pid = new PidController(1.0, 0.0, 0.0);
        pid.setSetpoint(50.0);
        pid.setSensorRange(0.0, 100.0);
        pid.setOutputLimits(0.0, 100.0);
        pid.setSafeOutput(5.0);
        pid.setMode(PidController.Mode.AUTO);

        assertEquals(5.0, pid.update(150.0, 1.0), 1e-9);
        assertTrue(pid.isFaulted());
        assertEquals("sensor_out_of_range", pid.faultReason());
        assertEquals(5.0, pid.update(20.0, 1.0), 1e-9);
        assertTrue(pid.isFaulted(), "the fault stays latched until acknowledged");

        pid.acknowledgeFault();
        assertFalse(pid.isFaulted());
        assertEquals(30.0, pid.update(20.0, 1.0), 1e-9);
    }

    @Test
    void nonFiniteMeasurementIsAFault()
    {
        PidController pid = new PidController(1.0, 0.0, 0.0);
        pid.setSafeOutput(0.0);
        pid.setMode(PidController.Mode.AUTO);
        assertEquals(0.0, pid.update(Double.NaN, 1.0), 1e-9);
        assertTrue(pid.isFaulted());
        assertEquals("sensor_non_finite", pid.faultReason());

        PidController other = new PidController(1.0, 0.0, 0.0);
        other.setSafeOutput(3.0);
        other.setMode(PidController.Mode.AUTO);
        assertEquals(3.0, other.update(Double.POSITIVE_INFINITY, 1.0), 1e-9);
        assertTrue(other.isFaulted());
    }

    @Test
    void invalidStepsAndConfigurationAreRejected()
    {
        PidController pid = new PidController();
        assertThrows(IllegalArgumentException.class, () -> pid.update(20.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> pid.update(20.0, -1.0));
        assertThrows(IllegalArgumentException.class, () -> pid.update(20.0, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> pid.setGains(Double.NaN, 0.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> pid.setOutputLimits(5.0, 5.0));
        assertThrows(IllegalArgumentException.class, () -> pid.setSensorRange(5.0, 1.0));
        assertThrows(IllegalArgumentException.class, () -> pid.setSetpoint(Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> pid.updateAt(20.0, Double.POSITIVE_INFINITY));
    }

    @Test
    void updateAtUsesSimulationTime()
    {
        PidController pid = controller(1.0, 0.0, 0.0);
        pid.setSetpoint(10.0);
        // the first call only establishes the simulation clock
        assertEquals(0.0, pid.updateAt(0.0, 0.0), 1e-9);
        assertEquals(10.0, pid.updateAt(0.0, 0.5), 1e-9);
        // a repeated timestamp is not integrated twice
        assertEquals(10.0, pid.updateAt(0.0, 0.5), 1e-9);
        assertEquals(1L, pid.updateCount());
    }

    @Test
    void integralTermCanBeRestoredForSaveReload()
    {
        PidController pid = controller(0.0, 0.0, 0.0);
        pid.setSetpoint(0.0);
        pid.setIntegralTerm(12.5);
        assertEquals(12.5, pid.update(0.0, 1.0), 1e-9);
        pid.setIntegralTerm(1.0e9);
        assertEquals(100.0, pid.update(0.0, 1.0), 1e-9);
    }
}
