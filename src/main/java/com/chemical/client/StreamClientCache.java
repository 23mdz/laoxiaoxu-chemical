package com.chemical.client;

import com.chemical.network.BalanceSnapshot;
import com.chemical.network.ChemicalNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * Client-side mirror of the newest balance snapshot.
 *
 * <p>Two slots, one per detail level: the {@code StreamTableScreen} GUI slot and
 * the compact world-overlay slot. The server never pushes; a screen or the
 * overlay asks for one snapshot ({@code StreamSnapshotRequestC2S}) and the answer
 * lands here. That keeps the bandwidth budget explicit: the GUI refreshes on a
 * fixed client interval while it is open, the overlay only while it is enabled.</p>
 */
public final class StreamClientCache
{
    /** Client ticks between two overlay refresh requests (1 s). */
    public static final int OVERLAY_REFRESH_TICKS = 20;
    /** Client ticks between two GUI refresh requests (2 s). */
    public static final int GUI_REFRESH_TICKS = 40;
    /** A snapshot older than this is shown with the "stale" marker (5 s). */
    public static final int STALE_TICKS = 100;

    private static volatile BalanceSnapshot gui;
    private static volatile BalanceSnapshot overlay;
    private static volatile long guiReceivedTick;
    private static volatile long overlayReceivedTick;

    private StreamClientCache()
    {
    }

    /** Handles one S2C answer on the client thread. */
    public static void accept(ChemicalNetwork.StreamSnapshotS2C message)
    {
        if (message == null) return;
        boolean overlayDetail = message.detail() == ChemicalNetwork.SNAPSHOT_OVERLAY;
        boolean openScreen = message.detail() == ChemicalNetwork.SNAPSHOT_OPEN_GUI;
        accept(message.snapshot(), overlayDetail, nowTicks());
        if (openScreen && message.snapshot() != null)
        {
            BlockPos anchor = message.snapshot().anchor();
            Minecraft minecraft = Minecraft.getInstance();
            // screens may only be opened from the client render thread
            if (minecraft != null) minecraft.execute(() -> StreamTableScreen.open(anchor));
        }
    }

    /** Testable core of {@link #accept(ChemicalNetwork.StreamSnapshotS2C)}. */
    static void accept(BalanceSnapshot snapshot, boolean overlayDetail, long nowTicks)
    {
        if (snapshot == null) return;
        if (overlayDetail)
        {
            overlay = snapshot;
            overlayReceivedTick = nowTicks;
        }
        else
        {
            gui = snapshot;
            guiReceivedTick = nowTicks;
        }
    }

    /** Newest full-detail snapshot of the GUI, or {@code null} before the first answer. */
    public static BalanceSnapshot gui()
    {
        return gui;
    }

    /** Newest compact snapshot of the world overlay, or {@code null}. */
    public static BalanceSnapshot overlay()
    {
        return overlay;
    }

    /** True when the GUI slot holds a snapshot of {@code anchor}. */
    public static boolean guiIsFor(BlockPos anchor)
    {
        BalanceSnapshot snapshot = gui;
        return snapshot != null && anchor != null && snapshot.anchor().equals(anchor);
    }

    public static long guiReceivedTick()
    {
        return guiReceivedTick;
    }

    public static long overlayReceivedTick()
    {
        return overlayReceivedTick;
    }

    /** True when the newest snapshot is older than {@link #STALE_TICKS}. */
    public static boolean stale(long receivedTick, long nowTicks)
    {
        return nowTicks - receivedTick > STALE_TICKS;
    }

    /** Forgets both slots (disconnect / level change). */
    public static void clear()
    {
        gui = null;
        overlay = null;
        guiReceivedTick = 0L;
        overlayReceivedTick = 0L;
    }

    /** Sends one request: full detail for the GUI, compact for the overlay. */
    public static void request(BlockPos anchor, boolean full)
    {
        if (anchor == null) return;
        ChemicalNetwork.requestStreamSnapshot(anchor,
                full ? ChemicalNetwork.SNAPSHOT_GUI : ChemicalNetwork.SNAPSHOT_OVERLAY);
    }

    /** Current client game time, 0 without a level (the GUI/overlay never show without one). */
    static long nowTicks()
    {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft != null && minecraft.level != null ? minecraft.level.getGameTime() : 0L;
    }
}
