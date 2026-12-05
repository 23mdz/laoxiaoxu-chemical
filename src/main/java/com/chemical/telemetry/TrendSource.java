package com.chemical.telemetry;

import com.chemical.core.telemetry.TrendRecorder;

/**
 * One device that can publish numeric trend channels to a GUI or a command.
 *
 * <p>Sources are resolved per block position by {@link TrendSources}; the
 * service samples a source at the recorder interval (1 Hz by default) only
 * while at least one client subscribes to it. A source that already owns its
 * history recorder (the process controller, which needs the data for its own
 * diagnostics) returns it from {@link #history()}; the service then never
 * duplicates the sampling work.</p>
 */
public interface TrendSource
{
    /** Stable id of the source kind, e.g. {@code "vessel"} or {@code "controller"}. */
    String sourceId();

    /** Number of scalar channels, 1..{@link TrendRecorder#MAX_CHANNELS}. */
    int channelCount();

    /** Stable technical channel key (diagnostics, commands, docs). */
    String channelKey(int channel);

    /** Translation key of the channel title shown in a GUI. */
    String channelLabelKey(int channel);

    /**
     * Reads the current channel values into {@code out} (exactly
     * {@link #channelCount()} entries).
     *
     * @return false when the device cannot provide a measurement right now
     *         (e.g. broken/removed); the sample is then skipped
     */
    boolean sample(double[] out);

    /**
     * Optional device-owned history. Returning {@code null} lets the service
     * create and feed a private recorder while the device is subscribed.
     */
    default TrendRecorder history()
    {
        return null;
    }
}
