package com.chemical.client;

import com.chemical.chemistry.diagnostics.DeviceStatus;
import com.chemical.chemistry.diagnostics.Severity;

import java.util.Collection;

/**
 * V11-02: the three-colour device status lamp (plus "off").
 *
 * <p>Pure Java on purpose so the derivation rules can be pinned by plain
 * JUnit. A lamp is derived from the V10 {@link DeviceStatus} rows (CRITICAL ->
 * {@link #FAULT}, WARNING -> {@link #ALARM}) and from the device's own running
 * / alarm / fault flags. Precedence is fault, then alarm, then run, then
 * off: a hazard can never be hidden behind a green "working" light.</p>
 *
 * <p>Colours follow the V11-02 task spec ({@code #4CAF50} run,
 * {@code #E8A62F} alarm, {@code #D32F2F} fault). The art guide's §2.3 prints
 * a different world palette ({@code #46D06A / #FFD23F / #FF4B4B}); keep that
 * discrepancy in mind when the two are unified.</p>
 */
public enum DeviceLamp
{
    /** No power / no work and no fault: the lamp is dark. */
    OFF(0xFF2A2F36),
    /** Working normally (V11-02 spec green). */
    RUN(0xFF4CAF50),
    /** Working but something needs attention (V11-02 spec yellow). */
    ALARM(0xFFE8A62F),
    /** Failed / unsafe (V11-02 spec red). */
    FAULT(0xFFD32F2F);

    private final int argb;

    DeviceLamp(int argb)
    {
        this.argb = argb;
    }

    /** Full ARGB colour, alpha 255. */
    public int argb()
    {
        return argb;
    }

    /** 24-bit RGB for the vertex-colour geometry helpers. */
    public int rgb()
    {
        return argb & 0xFFFFFF;
    }

    /** True when the lamp is expected to be visible (not {@link #OFF}). */
    public boolean lit()
    {
        return this != OFF;
    }

    /** Derives a lamp from the device flags only. */
    public static DeviceLamp forDevice(boolean running, boolean alarm, boolean fault)
    {
        if (fault) return FAULT;
        if (alarm) return ALARM;
        return running ? RUN : OFF;
    }

    /**
     * Derives a lamp from the V10 diagnostic rows plus the device flags. A
     * CRITICAL row forces {@link #FAULT}, a WARNING row forces {@link #ALARM};
     * an explicit fault/alarm flag still wins when the rows are empty.
     */
    public static DeviceLamp forDevice(boolean running, boolean alarm, boolean fault,
                                       Collection<DeviceStatus> statuses)
    {
        boolean critical = false;
        boolean warning = false;
        if (statuses != null)
        {
            for (DeviceStatus status : statuses)
            {
                if (status == null) continue;
                if (status.severity() == Severity.CRITICAL) critical = true;
                else if (status.severity() == Severity.WARNING) warning = true;
            }
        }
        if (fault || critical) return FAULT;
        if (alarm || warning) return ALARM;
        return running ? RUN : OFF;
    }
}
