package com.chemical.core.telemetry;

/**
 * Discrete PID controller for a simulated process (plain Java, no Minecraft
 * types). The caller supplies the simulation-time step; wall-clock time is
 * never consulted, so a paused or laggy server cannot change the control law.
 *
 * <p>Features required by the process controller block:</p>
 * <ul>
 *   <li><b>output limits</b> - the returned value is always clamped to
 *       {@code [outputMin, outputMax]};</li>
 *   <li><b>anti-windup</b> - the integral term is frozen while the output
 *       saturates and the error still pushes further into the limit
 *       (conditional integration), and the raw integral is clamped to the
 *       output span;</li>
 *   <li><b>derivative on measurement</b> - changing the setpoint does not kick
 *       the derivative term;</li>
 *   <li><b>manual/auto bumpless transfer</b> - {@link #enterAuto(double)}
 *       preloads the integral so the first automatic output equals the last
 *       manual output;</li>
 *   <li><b>sensor fault fail-safe</b> - a non-finite or out-of-range measurement
 *       trips a latched fault, forces the configured safe output and resets the
 *       integral; it stays safe until {@link #acknowledgeFault()} and a valid
 *       measurement arrive.</li>
 * </ul>
 *
 * <p>Units are intentionally unspecified: the process controller uses percent
 * output and degrees Celsius PV, but any consistent unit works. A negative
 * {@code kp} implements reverse action (e.g. cooling).</p>
 */
public final class PidController
{
    /** Default proportional gain used by the process controller (percent per K). */
    public static final double DEFAULT_KP = 8.0;
    /** Default integral gain (percent per K per second). */
    public static final double DEFAULT_KI = 0.25;
    /** Default derivative gain (percent per K per second). */
    public static final double DEFAULT_KD = 0.0;
    public static final double DEFAULT_OUTPUT_MIN = 0.0;
    public static final double DEFAULT_OUTPUT_MAX = 100.0;
    public static final double DEFAULT_SENSOR_MIN = -1.0e6;
    public static final double DEFAULT_SENSOR_MAX = 1.0e6;

    /** Manual or automatic output selection. */
    public enum Mode
    {
        MANUAL,
        AUTO;

        /** Clamping lookup for NBT / network values. */
        public static Mode byId(int id)
        {
            Mode[] values = values();
            if (id <= 0) return MANUAL;
            if (id >= values.length) return values[values.length - 1];
            return values[id];
        }

        public byte id()
        {
            return (byte) ordinal();
        }
    }

    private double kp = DEFAULT_KP;
    private double ki = DEFAULT_KI;
    private double kd = DEFAULT_KD;
    private double setpoint;
    private double outputMin = DEFAULT_OUTPUT_MIN;
    private double outputMax = DEFAULT_OUTPUT_MAX;
    private double sensorMin = DEFAULT_SENSOR_MIN;
    private double sensorMax = DEFAULT_SENSOR_MAX;
    private double manualOutput;
    private double safeOutput;
    private double integral;
    private double lastMeasurement = Double.NaN;
    private boolean hasLastMeasurement;
    private double output;
    private double lastSimulationTime = Double.NaN;
    private Mode mode = Mode.MANUAL;
    private boolean faulted;
    private String faultReason = "";
    private long updateCount;
    /** True for the first automatic step after {@link #enterAuto}: no integral kick. */
    private boolean bumplessPending;

    public PidController()
    {
        this(DEFAULT_KP, DEFAULT_KI, DEFAULT_KD);
    }

    public PidController(double kp, double ki, double kd)
    {
        setGains(kp, ki, kd);
    }

    // ------------------------------------------------------------- settings ----

    public double kp()
    {
        return kp;
    }

    public double ki()
    {
        return ki;
    }

    public double kd()
    {
        return kd;
    }

    /** Sets all three gains at once; every value must be finite. */
    public void setGains(double kp, double ki, double kd)
    {
        requireFinite("kp", kp);
        requireFinite("ki", ki);
        requireFinite("kd", kd);
        this.kp = kp;
        this.ki = ki;
        this.kd = kd;
    }

    public double setpoint()
    {
        return setpoint;
    }

    public void setSetpoint(double setpoint)
    {
        requireFinite("setpoint", setpoint);
        this.setpoint = setpoint;
    }

    public double outputMin()
    {
        return outputMin;
    }

    public double outputMax()
    {
        return outputMax;
    }

    /** Clamps the returned output; requires finite {@code min < max}. */
    public void setOutputLimits(double min, double max)
    {
        requireFinite("outputMin", min);
        requireFinite("outputMax", max);
        if (!(min < max))
            throw new IllegalArgumentException("outputMin must be < outputMax (" + min + ", "
                    + max + ")");
        this.outputMin = min;
        this.outputMax = max;
        this.safeOutput = clampOutput(safeOutput);
        this.integral = clampIntegral(integral);
        this.output = clampOutput(output);
    }

    public double sensorMin()
    {
        return sensorMin;
    }

    public double sensorMax()
    {
        return sensorMax;
    }

    /** Plausibility window of the measurement; outside it the controller faults. */
    public void setSensorRange(double min, double max)
    {
        requireFinite("sensorMin", min);
        requireFinite("sensorMax", max);
        if (!(min < max))
            throw new IllegalArgumentException("sensorMin must be < sensorMax (" + min + ", "
                    + max + ")");
        this.sensorMin = min;
        this.sensorMax = max;
    }

    public double manualOutput()
    {
        return manualOutput;
    }

    /** Operator output used in {@link Mode#MANUAL}; clamped only when applied. */
    public void setManualOutput(double output)
    {
        requireFinite("manualOutput", output);
        this.manualOutput = output;
    }

    public double safeOutput()
    {
        return safeOutput;
    }

    /** Fail-safe output applied while a sensor fault is latched. */
    public void setSafeOutput(double output)
    {
        requireFinite("safeOutput", output);
        this.safeOutput = clampOutput(output);
    }

    public Mode mode()
    {
        return mode;
    }

    public void setMode(Mode mode)
    {
        this.mode = mode == null ? Mode.MANUAL : mode;
    }

    // --------------------------------------------------------------- state ----

    public double output()
    {
        return output;
    }

    public double integralTerm()
    {
        return integral;
    }

    /** Restores a persisted integral term (save/reload continuity). */
    public void setIntegralTerm(double integral)
    {
        requireFinite("integral", integral);
        this.integral = clampIntegral(integral);
    }

    public double lastMeasurement()
    {
        return lastMeasurement;
    }

    public boolean hasLastMeasurement()
    {
        return hasLastMeasurement;
    }

    public boolean isFaulted()
    {
        return faulted;
    }

    public String faultReason()
    {
        return faultReason;
    }

    public long updateCount()
    {
        return updateCount;
    }

    public double lastSimulationTime()
    {
        return lastSimulationTime;
    }

    /** Clears the latched sensor fault; the next valid update resumes control. */
    public void acknowledgeFault()
    {
        faulted = false;
        faultReason = "";
        integral = 0.0;
        hasLastMeasurement = false;
        output = clampOutput(safeOutput);
    }

    /** Resets the dynamic state but keeps the configuration. */
    public void reset()
    {
        integral = 0.0;
        lastMeasurement = Double.NaN;
        hasLastMeasurement = false;
        output = clampOutput(mode == Mode.MANUAL ? manualOutput : safeOutput);
        lastSimulationTime = Double.NaN;
        updateCount = 0L;
        faulted = false;
        faultReason = "";
        bumplessPending = false;
    }

    // -------------------------------------------------------------- control ----

    /**
     * One automatic/manual step.
     *
     * @param measurement  process value (PV)
     * @param dtSeconds    simulation-time step, finite and &gt; 0
     * @return clamped output
     * @throws IllegalArgumentException when {@code dtSeconds} is not a finite
     *                                  positive number
     */
    public double update(double measurement, double dtSeconds)
    {
        if (!Double.isFinite(dtSeconds) || dtSeconds <= 0.0)
            throw new IllegalArgumentException("dtSeconds must be finite and > 0 (got "
                    + dtSeconds + ")");
        if (!Double.isFinite(measurement) || measurement < sensorMin || measurement > sensorMax)
        {
            tripFault(!Double.isFinite(measurement) ? "sensor_non_finite" : "sensor_out_of_range");
            output = clampOutput(safeOutput);
            lastMeasurement = Double.NaN;
            hasLastMeasurement = false;
            return output;
        }
        if (faulted)
        {
            // latched: a plausible value alone must not silently re-enable control
            output = clampOutput(safeOutput);
            return output;
        }
        if (mode == Mode.MANUAL)
        {
            output = clampOutput(manualOutput);
            lastMeasurement = measurement;
            hasLastMeasurement = true;
            updateCount++;
            return output;
        }

        double error = setpoint - measurement;
        double proportional = kp * error;
        double derivative = 0.0;
        if (kd != 0.0 && hasLastMeasurement)
            derivative = -kd * (measurement - lastMeasurement) / dtSeconds;

        double candidate = integral + (bumplessPending ? 0.0 : ki * error * dtSeconds);
        bumplessPending = false;
        double raw = proportional + candidate + derivative;
        boolean pushingIntoHighLimit = raw > outputMax && error > 0.0;
        boolean pushingIntoLowLimit = raw < outputMin && error < 0.0;
        if (pushingIntoHighLimit || pushingIntoLowLimit)
            candidate = integral; // conditional integration: no windup while saturated
        integral = clampIntegral(candidate);

        output = clampOutput(proportional + integral + derivative);
        lastMeasurement = measurement;
        hasLastMeasurement = true;
        updateCount++;
        return output;
    }

    /**
     * Simulation-time step: derives {@code dt} from the monotonic simulation
     * clock. The first call has no previous time and is ignored (returns the
     * current output); repeated or backwards times are ignored as well.
     */
    public double updateAt(double measurement, double simulationSeconds)
    {
        requireTimestamp(simulationSeconds);
        if (!Double.isFinite(lastSimulationTime))
        {
            lastSimulationTime = simulationSeconds;
            if (mode == Mode.MANUAL) output = clampOutput(manualOutput);
            return output;
        }
        double dt = simulationSeconds - lastSimulationTime;
        if (!(dt > 0.0)) return output;
        lastSimulationTime = simulationSeconds;
        return update(measurement, dt);
    }

    /**
     * Bumpless manual -> auto transfer: preloads the integral so the next
     * automatic output equals the last manual output at the current PV.
     */
    public void enterAuto(double measurement)
    {
        requireFinite("measurement", measurement);
        mode = Mode.AUTO;
        if (!faulted)
        {
            double desired = clampOutput(manualOutput);
            integral = clampIntegral(desired - kp * (setpoint - measurement));
            bumplessPending = true;
        }
        lastMeasurement = measurement;
        hasLastMeasurement = true;
        output = faulted ? clampOutput(safeOutput) : bumplessOutput(measurement);
    }

    /** The first output after {@link #enterAuto} (before any integral movement). */
    private double bumplessOutput(double measurement)
    {
        return clampOutput(kp * (setpoint - measurement) + integral);
    }

    // -------------------------------------------------------------- helpers ----

    private void tripFault(String reason)
    {
        faulted = true;
        faultReason = reason;
        integral = 0.0;
        hasLastMeasurement = false;
        lastMeasurement = Double.NaN;
    }

    private double clampOutput(double value)
    {
        if (!Double.isFinite(value)) return clampOutput(safeOutput);
        return Math.max(outputMin, Math.min(outputMax, value));
    }

    private double clampIntegral(double value)
    {
        if (!Double.isFinite(value)) return 0.0;
        double span = outputMax - outputMin;
        return Math.max(-span, Math.min(span, value));
    }

    private static void requireFinite(String name, double value)
    {
        if (!Double.isFinite(value))
            throw new IllegalArgumentException(name + " must be finite (got " + value + ")");
    }

    private static void requireTimestamp(double simulationSeconds)
    {
        if (!Double.isFinite(simulationSeconds))
            throw new IllegalArgumentException("simulationSeconds must be finite (got "
                    + simulationSeconds + ")");
    }
}
