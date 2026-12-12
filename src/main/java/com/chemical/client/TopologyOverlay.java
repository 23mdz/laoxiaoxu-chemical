package com.chemical.client;

import com.chemical.network.BalanceSnapshot;
import com.chemical.network.BalanceSnapshot.DeviceRow;
import com.chemical.network.BalanceSnapshot.StreamRow;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * P3.8-2 flow-topology overlay: a toggleable HUD panel that shows the state of
 * the flowsheet network around the player - device kind, status, temperature,
 * pump/flow faults, convergence and the key stream summaries.
 *
 * <p>It is a screen-space panel instead of per-block labels: the render budget
 * is explicit and the world geometry is untouched. Budget:</p>
 * <ul>
 *   <li>at most {@link #MAX_DEVICE_ROWS} device rows and
 *       {@link #MAX_STREAM_ROWS} stream rows are drawn;</li>
 *   <li>the panel is hidden while a screen is open or the HUD is hidden;</li>
 *   <li>one compact snapshot is requested every
 *       {@value StreamClientCache#OVERLAY_REFRESH_TICKS} client ticks (1 s);
 *       nothing is requested while the overlay is off or a screen is open;</li>
 *   <li>a snapshot older than {@value StreamClientCache#STALE_TICKS} ticks is
 *       marked stale instead of being silently shown as live.</li>
 * </ul>
 *
 * <p>Toggle with the {@code B} key (only in-game, never while a screen is open)
 * or with the overlay button of {@link StreamTableScreen}. The hooks are
 * installed together with the existing client setup hook of
 * {@link GuideScreen#installHologramTicker()}.</p>
 */
public final class TopologyOverlay
{
    /** Device rows drawn at most. */
    public static final int MAX_DEVICE_ROWS = 12;
    /** Stream rows drawn at most. */
    public static final int MAX_STREAM_ROWS = 6;
    /** Absolute cap of rendered rows (title, status, rows, help). */
    public static final int MAX_RENDER_ROWS = 22;
    /** Default key that toggles the overlay. */
    public static final int TOGGLE_KEY = GLFW.GLFW_KEY_B;

    private static final int PANEL_X = 6;
    private static final int PANEL_Y = 6;
    private static final int PANEL_WIDTH = 280;
    private static final int LINE_HEIGHT = 10;

    private static final int COLOR_TITLE = 0xFFF5D04E;
    private static final int COLOR_TEXT = 0xFFC8D0DC;
    private static final int COLOR_DIM = 0xFF8890A0;
    private static final int COLOR_GOOD = 0xFF9CE89C;
    private static final int COLOR_BAD = 0xFFE88080;
    private static final int COLOR_WARN = 0xFFE8C860;

    private static volatile boolean enabled;
    private static boolean installed;
    private static int tickCounter;

    private TopologyOverlay()
    {
    }

    /** Installs the client tick, key and HUD hooks once. */
    public static void install()
    {
        if (installed) return;
        installed = true;
        MinecraftForge.EVENT_BUS.addListener(TopologyOverlay::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(TopologyOverlay::onKey);
        MinecraftForge.EVENT_BUS.addListener(TopologyOverlay::onRenderGui);
    }

    public static boolean enabled()
    {
        return enabled;
    }

    /** Turns the overlay on/off; enabling requests one snapshot immediately. */
    public static void toggle()
    {
        enabled = !enabled;
        tickCounter = 0;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.player != null)
            minecraft.player.displayClientMessage(
                    Component.translatable(enabled
                            ? "chemical.overlay.on" : "chemical.overlay.off"), true);
        if (enabled) requestSnapshot();
    }

    /** Overlay hook for the client self-test: forces the state without a player. */
    public static void setEnabledForTest(boolean value)
    {
        enabled = value;
        tickCounter = 0;
    }

    // ---------------------------------------------------------------- hooks

    private static void onClientTick(TickEvent.ClientTickEvent event)
    {
        if (event.phase != TickEvent.Phase.END) return;
        if (!enabled) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || minecraft.level == null) return;
        if (minecraft.screen != null) return;
        tickCounter++;
        if (tickCounter % StreamClientCache.OVERLAY_REFRESH_TICKS != 0) return;
        requestSnapshot();
    }

    private static void onKey(InputEvent.Key event)
    {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        if (event.getKey() != TOGGLE_KEY) return;
        Minecraft minecraft = Minecraft.getInstance();
        // never steal a key while a screen (chat, GUI) is focused
        if (minecraft == null || minecraft.screen != null) return;
        toggle();
    }

    private static void onRenderGui(RenderGuiEvent.Post event)
    {
        if (!enabled) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || minecraft.level == null) return;
        if (minecraft.screen != null || minecraft.options.hideGui) return;
        GuiGraphics graphics = event.getGuiGraphics();
        if (graphics == null) return;
        render(minecraft, graphics, StreamClientCache.overlay());
    }

    private static void requestSnapshot()
    {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null) return;
        StreamClientCache.request(minecraft.player.blockPosition(), false);
    }

    // --------------------------------------------------------------- render

    private static void render(Minecraft minecraft, GuiGraphics graphics, BalanceSnapshot snapshot)
    {
        List<Row> rows = rows(snapshot);
        int height = 14 + rows.size() * LINE_HEIGHT;
        graphics.fill(PANEL_X, PANEL_Y, PANEL_X + PANEL_WIDTH, PANEL_Y + height, 0xC010151D);
        graphics.fill(PANEL_X, PANEL_Y, PANEL_X + PANEL_WIDTH, PANEL_Y + 1, 0xFF5577AA);
        int y = PANEL_Y + 4;
        for (Row row : rows)
        {
            String text = row.text().getString();
            graphics.drawString(minecraft.font,
                    minecraft.font.plainSubstrByWidth(text, PANEL_WIDTH - 10),
                    PANEL_X + 5, y, row.color(), false);
            y += LINE_HEIGHT;
        }
    }

    /**
     * Rows the overlay would draw for a snapshot. Pure: the renderer and the
     * client self-test share it, so the budget and the fault markers are
     * verified without a real HUD.
     */
    public static List<Row> rows(BalanceSnapshot snapshot)
    {
        return rows(snapshot, StreamClientCache.nowTicks());
    }

    /** Testable core of {@link #rows(BalanceSnapshot)} with an explicit clock. */
    static List<Row> rows(BalanceSnapshot snapshot, long nowTicks)
    {
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(Component.translatable("chemical.overlay.title"), COLOR_TITLE));
        if (snapshot == null)
        {
            rows.add(new Row(Component.translatable("chemical.streams.waiting"), COLOR_DIM));
            rows.add(new Row(Component.translatable("chemical.overlay.help"), COLOR_DIM));
            return rows;
        }
        if (!snapshot.present())
        {
            rows.add(new Row(Component.translatable("chemical.overlay.none"), COLOR_DIM));
            rows.add(new Row(Component.translatable("chemical.overlay.help"), COLOR_DIM));
            return rows;
        }
        boolean stale = StreamClientCache.stale(StreamClientCache.overlayReceivedTick(), nowTicks);
        int statusColor = !snapshot.converged() || snapshot.paused() ? COLOR_BAD : COLOR_GOOD;
        Component status = Component.translatable("chemical.overlay.status",
                snapshot.status(),
                snapshot.devices().size() + snapshot.hiddenDevices(),
                snapshot.streams().size() + snapshot.hiddenStreams());
        rows.add(new Row(stale ? status.copy().append("  ")
                .append(Component.translatable("chemical.overlay.stale")) : status,
                stale ? COLOR_WARN : statusColor));
        int devices = Math.min(snapshot.devices().size(), MAX_DEVICE_ROWS);
        for (int index = 0; index < devices; index++)
        {
            DeviceRow device = snapshot.devices().get(index);
            boolean fault = fault(device.status());
            rows.add(new Row(Component.translatable("chemical.overlay.device",
                    device.kind(), device.status().isBlank() ? "-" : device.status(),
                    UnitPreferences.formatTemperature(device.temperatureK(), 1)),
                    fault ? COLOR_BAD : COLOR_TEXT));
        }
        if (snapshot.devices().size() > devices)
            rows.add(new Row(Component.translatable("chemical.overlay.more",
                    snapshot.devices().size() - devices), COLOR_DIM));
        int streams = Math.min(snapshot.streams().size(), MAX_STREAM_ROWS);
        for (int index = 0; index < streams; index++)
        {
            StreamRow stream = snapshot.streams().get(index);
            if (!stream.present()) continue;
            rows.add(new Row(Component.translatable("chemical.overlay.stream",
                    stream.fromDevice(), stream.toDevice(),
                    BalanceSnapshot.fmt(stream.totalMolPerSecond(), 4)), COLOR_DIM));
        }
        if (!snapshot.diagnostics().isEmpty())
            rows.add(new Row(Component.translatable("chemical.streams.diagnostics",
                    snapshot.diagnostics().size()), COLOR_WARN));
        rows.add(new Row(Component.translatable("chemical.overlay.help"), COLOR_DIM));
        if (rows.size() > MAX_RENDER_ROWS)
            return new ArrayList<>(rows.subList(0, MAX_RENDER_ROWS));
        return rows;
    }

    private static boolean fault(String status)
    {
        if (status == null) return false;
        String value = status.toLowerCase(Locale.ROOT);
        return value.contains("error") || value.contains("failed")
                || value.contains("not_converged") || value.contains("paused");
    }

    /** One HUD row: text and colour. */
    public record Row(Component text, int color)
    {
        public Row
        {
            if (text == null) text = Component.empty();
        }
    }
}
