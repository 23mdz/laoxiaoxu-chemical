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
 * <p>Colours follow {@code ART-STYLE-GUIDE.md} §2.3 world palette:
 * {@code #46D06A} run, {@code #FFD23F} alarm, {@code #FF4B4B} fault; the dark
 * off state is {@code #2A2F36}. Each lit state also owns a {@link LampShape}
 * so the state does not depend on colour alone.</p>
 *
 * <p>V21.1: the guide's status-lamp table asks for a 0.5 s square wave on
 * ALARM only (RUN and FAULT are steady). {@link #litAt(long)} evaluates that
 * blink from the game time so the visibility rule stays pure Java and can be
 * pinned by JUnit; the renderer only consumes the result.</p>
 */
public enum DeviceLamp
{
    /** No power / no work and no fault: the lamp is dark. */
    OFF(0xFF2A2F36, null),
    /** Working normally (art guide §2.3 run green). */
    RUN(0xFF46D06A, LampShape.SQUARE),
    /** Working but something needs attention (art guide §2.3 alarm yellow). */
    ALARM(0xFFFFD23F, LampShape.TRIANGLE),
    /** Failed / unsafe (art guide §2.3 fault red). */
    FAULT(0xFFFF4B4B, LampShape.CROSS);

    /** ALARM blink period in game ticks: 10 ticks = 0.5 s at 20 TPS. */
    public static final int ALARM_BLINK_PERIOD_TICKS = 10;
    /** Ticks the ALARM lamp is lit at the start of each blink period. */
    public static final int ALARM_BLINK_ON_TICKS = 5;

    private final int argb;
    private final LampShape shape;

    DeviceLamp(int argb, LampShape shape)
    {
        this.argb = argb;
        this.shape = shape;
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

    /**
     * Shape outlining this state on the lamp, or {@code null} for
     * {@link #OFF} (a dark lamp shows no silhouette).
     */
    public LampShape shape()
    {
        return shape;
    }

    /** True when the lamp is expected to be visible (not {@link #OFF}). */
    public boolean lit()
    {
        return this != OFF;
    }

    /** True only for {@link #ALARM}: the blinking state (art guide §2.3). */
    public boolean blinking()
    {
        return this == ALARM;
    }

    /**
     * Whether the lamp is actually lit at the given game time. {@link #RUN}
     * and {@link #FAULT} are steady, {@link #OFF} is never lit and
     * {@link #ALARM} is lit for the first half of every 10-tick (0.5 s)
     * period and dark for the second half: the guide's 0.5 s square wave.
     * Negative times wrap like any other tick count.
     */
    public boolean litAt(long gameTime)
    {
        if (!lit()) return false;
        if (!blinking()) return true;
        return Math.floorMod(gameTime, (long) ALARM_BLINK_PERIOD_TICKS)
                < ALARM_BLINK_ON_TICKS;
    }

    /**
     * Null-safe state lookup: an unknown (missing) state reads as
     * {@link #OFF}, so callers can pass an unresolved lamp straight through.
     */
    public static DeviceLamp resolve(DeviceLamp lamp)
    {
        return lamp == null ? OFF : lamp;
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
