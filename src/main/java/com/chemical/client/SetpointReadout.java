package com.chemical.client;

import java.util.Locale;

/**
 * P4.4: pure formatting core of the "setpoint vs measured" readout.
 *
 * <p>The controller panel ({@link ControllerScreen}) and the reactor panel
 * ({@link ReactorScreen}) must show the setpoint and the measured value
 * together: a panel that renders one but not the other cannot be checked
 * against the instrument it controls. Both screens build one
 * {@code SetpointReadout} from the same two numbers, so the pair is always
 * complete and consistently formatted.</p>
 *
 * <p>Display contract:</p>
 * <pre>
 * setpoint  1 decimal  (the PID setpoint resolution, e.g. 120.0)
 * measured  2 decimals (the controller PV, e.g. 118.45)
 * missing   "--"       (non-finite values are unavailable, never NaN)
 * </pre>
 */
public record SetpointReadout(double setpointC, double measuredC)
{
    /** Placeholder for a reading that cannot be shown. */
    public static final String NONE = "--";
    /** Decimals used by the setpoint controls and the reactor summary. */
    public static final int SETPOINT_DECIMALS = 1;
    /** Decimals used by the controller's measured-value line. */
    public static final int MEASURED_DECIMALS = 2;
    /** The reactor panel historically shows its temperature with 1 decimal. */
    public static final int REACTOR_TEMPERATURE_DECIMALS = 1;

    public static SetpointReadout of(double setpointC, double measuredC)
    {
        return new SetpointReadout(setpointC, measuredC);
    }

    public boolean setpointAvailable()
    {
        return Double.isFinite(setpointC);
    }

    public boolean measuredAvailable()
    {
        return Double.isFinite(measuredC);
    }

    /** True when both halves of the pair can be shown. */
    public boolean complete()
    {
        return setpointAvailable() && measuredAvailable();
    }

    /** Setpoint text with 1 decimal, or {@link #NONE}. */
    public String setpointText()
    {
        return text(setpointC, SETPOINT_DECIMALS);
    }

    /** Measured text with 2 decimals, or {@link #NONE}. */
    public String measuredText()
    {
        return text(measuredC, MEASURED_DECIMALS);
    }

    /** Measured text with an explicit number of decimals (0..3). */
    public String measuredText(int decimals)
    {
        return text(measuredC, decimals);
    }

    /** Measured minus setpoint, degrees Celsius; NaN when either is unavailable. */
    public double deviationC()
    {
        if (!complete()) return Double.NaN;
        return measuredC - setpointC;
    }

    private static String text(double value, int decimals)
    {
        if (!Double.isFinite(value)) return NONE;
        int clamped = Math.max(0, Math.min(3, decimals));
        return String.format(Locale.ROOT, "%." + clamped + "f", value);
    }
}
