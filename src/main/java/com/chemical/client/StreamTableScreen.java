package com.chemical.client;

import com.chemical.menu.ProcessMenu;
import com.chemical.network.BalanceSnapshot;
import com.chemical.network.BalanceSnapshot.ComponentRow;
import com.chemical.network.BalanceSnapshot.DeviceRow;
import com.chemical.network.BalanceSnapshot.DiagnosticRow;
import com.chemical.network.BalanceSnapshot.MetricRow;
import com.chemical.network.BalanceSnapshot.StreamRow;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * P3.8-2 stream table and balance screen.
 *
 * <p>Three tabs over one server snapshot (never over client block entities):</p>
 * <ul>
 *   <li><b>streams</b>: every solved edge with mol/s, g/s, temperature, pressure
 *       and phase; advanced adds the per-component rows;</li>
 *   <li><b>devices</b>: kind, status, temperature/pressure and - advanced - the
 *       holdup, the inlet/outlet mass and enthalpy, the published balance
 *       metrics and pump speed;</li>
 *   <li><b>balance</b>: the material summary (inventory, circulation, closure
 *       residual), the energy summary (heating/cooling duty, closure residual)
 *       and the diagnostics of the network.</li>
 * </ul>
 *
 * <p>The screen can be opened from the CSTR/PFR/flash unit screen, from the
 * reactor screen and from {@code /chemical balance ui}; the data is requested
 * on demand and refreshed every {@value StreamClientCache#GUI_REFRESH_TICKS}
 * client ticks while it stays open. Keys: {@code R} refresh, {@code A} basic /
 * advanced, {@code B} world overlay, {@code Esc} closes.</p>
 */
public class StreamTableScreen extends Screen
{
    /** Tabs of the screen. */
    public enum Tab
    {
        STREAMS,
        DEVICES,
        BALANCE
    }

    private static final int PANEL_WIDTH = 380;
    private static final int PANEL_HEIGHT = 216;
    private static final int LINE_HEIGHT = 11;
    private static final int CONTENT_TOP = 56;
    private static final int CONTENT_BOTTOM = 30;
    private static final int PANEL_BOTTOM_ROW = 192;

    private static final int COLOR_TEXT = 0xFFE8E8F8;
    private static final int COLOR_DIM = 0xFF8890A0;
    private static final int COLOR_GOOD = 0xFF9CE89C;
    private static final int COLOR_BAD = 0xFFE88080;
    private static final int COLOR_WARN = 0xFFE8C860;
    private static final int COLOR_ACCENT = 0xFFF5D04E;

    private final BlockPos anchor;
    private Tab tab = Tab.STREAMS;
    private boolean showAdvanced;
    private int scroll;
    private int refreshTicks;
    private int controlsBuilt;
    private int panelX;
    private int panelY;
    private int lastLineCount;

    private Button tabStreams;
    private Button tabDevices;
    private Button tabBalance;
    private Button advancedButton;
    private Button overlayButton;
    private Button refreshButton;
    private Button closeButton;

    public StreamTableScreen(BlockPos anchor)
    {
        super(Component.translatable("chemical.streams.title"));
        this.anchor = anchor == null ? BlockPos.ZERO : anchor;
    }

    /** Opens the screen for one network anchor (device position or player position). */
    public static void open(BlockPos anchor)
    {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) return;
        minecraft.setScreen(new StreamTableScreen(anchor));
    }

    @Override
    protected void init()
    {
        super.init();
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        installControls();
        StreamClientCache.request(anchor, true);
        refreshTicks = 0;
    }

    private void installControls()
    {
        controlsBuilt = 0;
        int rowY = panelY + PANEL_BOTTOM_ROW;
        tabStreams = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.streams.tab.streams"),
                        b -> selectTab(Tab.STREAMS))
                .bounds(panelX + 8, rowY, 66, 16).build());
        controlsBuilt++;
        tabDevices = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.streams.tab.devices"),
                        b -> selectTab(Tab.DEVICES))
                .bounds(panelX + 78, rowY, 66, 16).build());
        controlsBuilt++;
        tabBalance = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.streams.tab.balance"),
                        b -> selectTab(Tab.BALANCE))
                .bounds(panelX + 148, rowY, 66, 16).build());
        controlsBuilt++;
        advancedButton = addRenderableWidget(Button.builder(advancedLabel(), b ->
                {
                    showAdvanced = !showAdvanced;
                    if (advancedButton != null) advancedButton.setMessage(advancedLabel());
                    scroll = 0;
                })
                .bounds(panelX + 218, rowY, 64, 16).build());
        controlsBuilt++;
        overlayButton = addRenderableWidget(Button.builder(overlayLabel(), b ->
                {
                    TopologyOverlay.toggle();
                    if (overlayButton != null) overlayButton.setMessage(overlayLabel());
                })
                .bounds(panelX + 286, rowY, 86, 16).build());
        controlsBuilt++;
        refreshButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.streams.refresh"), b -> refresh())
                .bounds(panelX + PANEL_WIDTH - 112, panelY + 4, 52, 16).build());
        controlsBuilt++;
        closeButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.streams.close"), b -> onClose())
                .bounds(panelX + PANEL_WIDTH - 56, panelY + 4, 48, 16).build());
        controlsBuilt++;
        updateTabButtons();
    }

    /** Client render self-test hook: builds the controls without a world. */
    public int buildControlsForTest()
    {
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        installControls();
        return controlsBuilt;
    }

    /** Number of control widgets this screen builds (self-test expectation). */
    public static int expectedControls()
    {
        return 7;
    }

    public int controlsBuilt()
    {
        return controlsBuilt;
    }

    private Component advancedLabel()
    {
        return Component.translatable(showAdvanced
                ? "chemical.streams.basic" : "chemical.streams.advanced");
    }

    private Component overlayLabel()
    {
        return Component.translatable(TopologyOverlay.enabled()
                ? "chemical.streams.overlay_on" : "chemical.streams.overlay_off");
    }

    private void selectTab(Tab next)
    {
        if (next == null || next == tab) return;
        tab = next;
        scroll = 0;
        updateTabButtons();
    }

    private void updateTabButtons()
    {
        if (tabStreams != null) tabStreams.active = tab != Tab.STREAMS;
        if (tabDevices != null) tabDevices.active = tab != Tab.DEVICES;
        if (tabBalance != null) tabBalance.active = tab != Tab.BALANCE;
    }

    /** Sends one explicit refresh request. */
    private void refresh()
    {
        StreamClientCache.request(anchor, true);
        refreshTicks = 0;
    }

    @Override
    public void tick()
    {
        super.tick();
        if (++refreshTicks >= StreamClientCache.GUI_REFRESH_TICKS)
        {
            refreshTicks = 0;
            StreamClientCache.request(anchor, true);
        }
        if (overlayButton != null) overlayButton.setMessage(overlayLabel());
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers)
    {
        if (keyCode == GLFW.GLFW_KEY_R)
        {
            refresh();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_A)
        {
            showAdvanced = !showAdvanced;
            if (advancedButton != null) advancedButton.setMessage(advancedLabel());
            scroll = 0;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_B)
        {
            TopologyOverlay.toggle();
            if (overlayButton != null) overlayButton.setMessage(overlayLabel());
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta)
    {
        int lines = lastLineCount;
        int visible = visibleRows();
        int maxScroll = Math.max(0, lines - visible);
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(delta)));
        return true;
    }

    /** Rows that fit into the content area. */
    public int visibleRows()
    {
        return Math.max(1, (PANEL_HEIGHT - CONTENT_TOP - CONTENT_BOTTOM) / LINE_HEIGHT);
    }

    /** Snapshot shown by this screen, or null while the first answer is missing. */
    private BalanceSnapshot snapshot()
    {
        BalanceSnapshot cached = StreamClientCache.gui();
        if (cached == null || !cached.anchor().equals(anchor)) return null;
        return cached;
    }

    // ---------------------------------------------------------------- render

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        renderBackground(graphics);
        drawPanel(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        drawHeader(graphics);
        BalanceSnapshot snapshot = snapshot();
        List<Line> lines = buildLines(snapshot, tab, showAdvanced);
        lastLineCount = lines.size();
        int visible = visibleRows();
        int maxScroll = Math.max(0, lines.size() - visible);
        scroll = Math.max(0, Math.min(maxScroll, scroll));
        int y = panelY + CONTENT_TOP;
        for (int index = scroll; index < lines.size() && index < scroll + visible; index++)
        {
            Line line = lines.get(index);
            Component text = line.text();
            String plain = text.getString();
            int x = panelX + 10 + line.indent() * 10;
            int width = PANEL_WIDTH - 20 - line.indent() * 10;
            graphics.drawString(font, font.plainSubstrByWidth(plain, width), x, y, line.color(), false);
            y += LINE_HEIGHT;
        }
        if (lines.size() > visible)
            graphics.drawString(font, (scroll + 1) + "/" + (maxScroll + 1),
                    panelX + PANEL_WIDTH - 62, panelY + 44, COLOR_DIM, false);
    }

    private void drawPanel(GuiGraphics graphics)
    {
        int x = panelX;
        int y = panelY;
        graphics.fill(x, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xF0181E28);
        graphics.fill(x, y, x + PANEL_WIDTH, y + 1, 0xFF2F4157);
        graphics.fill(x, y + PANEL_HEIGHT - 1, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.fill(x, y, x + 1, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.fill(x + PANEL_WIDTH - 1, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.drawString(font, title, x + 10, y + 7, 0xFFF0F4FF, false);
    }

    private void drawHeader(GuiGraphics graphics)
    {
        int x = panelX + 10;
        int y = panelY + 22;
        graphics.drawString(font,
                Component.translatable("chemical.streams.anchor", anchor.toShortString()).getString(),
                x, y, COLOR_DIM, false);
        BalanceSnapshot snapshot = snapshot();
        if (snapshot == null)
        {
            graphics.drawString(font, Component.translatable("chemical.streams.waiting").getString(),
                    x + 150, y, COLOR_WARN, false);
            return;
        }
        if (!snapshot.present())
        {
            graphics.drawString(font, Component.translatable("chemical.streams.none").getString(),
                    x + 150, y, COLOR_DIM, false);
            return;
        }
        int statusColor = snapshot.converged() && !snapshot.paused() ? COLOR_GOOD
                : snapshot.paused() ? COLOR_WARN : COLOR_BAD;
        graphics.drawString(font,
                Component.translatable("chemical.streams.status", snapshot.status()).getString(),
                x + 150, y, statusColor, false);
        String mode = Component.translatable("chemical.streams.mode", snapshot.mode()).getString();
        graphics.drawString(font, mode, x + 300, y, COLOR_DIM, false);
        String counts = Component.translatable("chemical.streams.counts",
                snapshot.devices().size() + snapshot.hiddenDevices(),
                snapshot.streams().size() + snapshot.hiddenStreams()).getString();
        graphics.drawString(font, counts, x, panelY + 36, COLOR_DIM, false);
        long now = StreamClientCache.nowTicks();
        if (StreamClientCache.stale(StreamClientCache.guiReceivedTick(), now))
        {
            long seconds = Math.max(0L,
                    (now - StreamClientCache.guiReceivedTick()) / 20L);
            graphics.drawString(font,
                    Component.translatable("chemical.streams.stale", seconds).getString(),
                    x + 240, panelY + 36, COLOR_BAD, false);
        }
        String hint = Component.translatable("chemical.streams.hint").getString();
        graphics.drawString(font, hint, x, panelY + 44, COLOR_DIM, false);
    }

    // ----------------------------------------------------------- line model

    /**
     * Content lines of one tab. Pure: no font, no graphics, no world. The
     * renderer only draws the visible slice; the client self-test uses this to
     * verify that every tab produces rows for a real snapshot.
     */
    public static List<Line> buildLines(BalanceSnapshot snapshot, Tab tab, boolean advanced)
    {
        List<Line> lines = new ArrayList<>();
        if (snapshot == null)
        {
            lines.add(new Line(Component.translatable("chemical.streams.waiting"), COLOR_DIM, 0));
            return lines;
        }
        if (!snapshot.present())
        {
            lines.add(new Line(Component.translatable("chemical.streams.none"), COLOR_DIM, 0));
            return lines;
        }
        Tab selected = tab == null ? Tab.STREAMS : tab;
        switch (selected)
        {
            case STREAMS -> streamLines(snapshot, advanced, lines);
            case DEVICES -> deviceLines(snapshot, advanced, lines);
            case BALANCE -> balanceLines(snapshot, advanced, lines);
        }
        return lines;
    }

    private static void streamLines(BalanceSnapshot snapshot, boolean advanced, List<Line> lines)
    {
        if (snapshot.streams().isEmpty())
        {
            lines.add(new Line(Component.translatable("chemical.streams.no_stream"), COLOR_DIM, 0));
            return;
        }
        for (StreamRow stream : snapshot.streams())
        {
            lines.add(new Line(Component.translatable("chemical.streams.stream_header",
                    stream.fromDevice() + "." + stream.fromPort(),
                    stream.toDevice() + "." + stream.toPort()), COLOR_ACCENT, 0));
            if (!stream.present())
            {
                lines.add(new Line(Component.translatable("chemical.streams.no_stream"), COLOR_DIM, 1));
                continue;
            }
            lines.add(new Line(Component.translatable("chemical.streams.stream_totals",
                    BalanceSnapshot.fmt(stream.totalMolPerSecond(), 4),
                    BalanceSnapshot.fmt(stream.gramsPerSecond(), 3),
                    phaseLabel(stream.phase())), COLOR_TEXT, 1));
            if (!advanced) continue;
            lines.add(new Line(Component.translatable("chemical.streams.temp_pressure",
                    UnitPreferences.formatTemperature(stream.temperatureK(), 1),
                    UnitPreferences.formatPressure(stream.pressurePa() / 1000.0, 1),
                    phaseLabel(stream.phase())), COLOR_DIM, 1));
            for (ComponentRow component : stream.components())
                lines.add(new Line(speciesName(component.speciesId()).copy().append("  ")
                        .append(BalanceSnapshot.fmt(component.molPerSecond(), 5) + " mol/s  "
                                + BalanceSnapshot.fmt(component.gramsPerSecond(), 3) + " g/s"),
                        COLOR_TEXT, 2));
            if (stream.hiddenComponents() > 0)
                lines.add(new Line(Component.translatable("chemical.streams.truncated",
                        stream.hiddenComponents()), COLOR_DIM, 2));
        }
        if (snapshot.hiddenStreams() > 0)
            lines.add(new Line(Component.translatable("chemical.streams.truncated",
                    snapshot.hiddenStreams()), COLOR_DIM, 0));
    }

    private static void deviceLines(BalanceSnapshot snapshot, boolean advanced, List<Line> lines)
    {
        if (snapshot.devices().isEmpty())
        {
            lines.add(new Line(Component.translatable("chemical.streams.none"), COLOR_DIM, 0));
            return;
        }
        for (DeviceRow device : snapshot.devices())
        {
            lines.add(new Line(Component.literal(device.kind() + "  " + device.id()),
                    statusColor(device.status()), 0));
            lines.add(new Line(Component.translatable("chemical.streams.device_state",
                    UnitPreferences.formatTemperature(device.temperatureK(), 1),
                    UnitPreferences.formatPressure(device.pressurePa() / 1000.0, 1)), COLOR_TEXT, 1));
            if (!advanced) continue;
            if (!device.topComponent().isBlank())
                lines.add(new Line(speciesName(device.topComponent()), COLOR_DIM, 1));
            lines.add(new Line(Component.translatable("chemical.streams.device_holdup",
                    BalanceSnapshot.fmt(device.holdupMol(), 4),
                    BalanceSnapshot.fmt(device.holdupGrams(), 3)), COLOR_TEXT, 1));
            lines.add(new Line(Component.translatable("chemical.streams.device_balance",
                    BalanceSnapshot.fmt(device.massBalanceGramsPerSecond(), 6),
                    BalanceSnapshot.fmt(device.energyBalanceWatts(), 3)), COLOR_DIM, 1));
            if (Double.isFinite(device.dutyWatts()))
                lines.add(new Line(Component.translatable("chemical.streams.device_duty",
                        BalanceSnapshot.fmt(device.dutyWatts(), 2)), COLOR_DIM, 1));
            if (device.pumpRpm() > 0)
                lines.add(new Line(Component.translatable("chemical.streams.device_pump",
                        device.pumpRpm()), COLOR_DIM, 1));
            for (MetricRow metric : device.metrics())
                lines.add(new Line(ProcessMenu.metricTitle(metric.key()).copy()
                        .append(": ")
                        .append(ProcessMenu.metricValue(metric.key(), metric.value())), COLOR_DIM, 2));
        }
        if (snapshot.hiddenDevices() > 0)
            lines.add(new Line(Component.translatable("chemical.streams.truncated",
                    snapshot.hiddenDevices()), COLOR_DIM, 0));
    }

    private static void balanceLines(BalanceSnapshot snapshot, boolean advanced, List<Line> lines)
    {
        BalanceSnapshot.MaterialSummary material = snapshot.material();
        BalanceSnapshot.EnergySummary energy = snapshot.energy();
        lines.add(new Line(Component.translatable("chemical.streams.inventory",
                BalanceSnapshot.fmt(material.inventoryMol(), 4),
                BalanceSnapshot.fmt(material.inventoryGrams(), 3)), COLOR_TEXT, 0));
        lines.add(new Line(Component.translatable("chemical.streams.circulation",
                BalanceSnapshot.fmt(material.circulationMolPerSecond(), 4),
                BalanceSnapshot.fmt(material.circulationGramsPerSecond(), 3)), COLOR_TEXT, 0));
        if (material.massResidualDevices() > 0)
            lines.add(new Line(Component.translatable("chemical.streams.mass_check",
                    BalanceSnapshot.fmt(material.massResidualMaxGramsPerSecond(), 6),
                    material.massResidualDevices()),
                    Math.abs(value(material.massResidualMaxGramsPerSecond())) < 1.0e-3
                            ? COLOR_GOOD : COLOR_WARN, 0));
        if (energy.dutyDevices() > 0)
            lines.add(new Line(Component.translatable("chemical.streams.duty",
                    BalanceSnapshot.fmt(energy.heatingWatts(), 2),
                    BalanceSnapshot.fmt(energy.coolingWatts(), 2)), COLOR_TEXT, 0));
        if (energy.residualDevices() > 0)
            lines.add(new Line(Component.translatable("chemical.streams.energy_check",
                    BalanceSnapshot.fmt(energy.residualMaxWatts(), 4),
                    energy.residualDevices()), COLOR_TEXT, 0));
        lines.add(new Line(Component.translatable("chemical.streams.counts",
                snapshot.devices().size() + snapshot.hiddenDevices(),
                snapshot.streams().size() + snapshot.hiddenStreams()), COLOR_DIM, 0));
        if (advanced)
        {
            // per-device closure rows: the same numbers the devices tab shows,
            // grouped here for a quick plant-wide check
            for (DeviceRow device : snapshot.devices())
                lines.add(new Line(Component.translatable("chemical.streams.device_balance",
                        BalanceSnapshot.fmt(device.massBalanceGramsPerSecond(), 6),
                        BalanceSnapshot.fmt(device.energyBalanceWatts(), 3)).copy()
                        .append("  ").append(device.id()), COLOR_DIM, 1));
        }
        if (snapshot.diagnostics().isEmpty())
        {
            lines.add(new Line(Component.translatable("chemical.streams.no_diagnostics"),
                    COLOR_GOOD, 0));
            return;
        }
        lines.add(new Line(Component.translatable("chemical.streams.diagnostics",
                snapshot.diagnostics().size()), COLOR_WARN, 0));
        int limit = advanced ? snapshot.diagnostics().size()
                : Math.min(snapshot.diagnostics().size(), 5);
        for (int index = 0; index < limit; index++)
        {
            DiagnosticRow diagnostic = snapshot.diagnostics().get(index);
            lines.add(new Line(Component.translatable("chemical.streams.diagnostic",
                    diagnostic.code(), diagnostic.message()
                            + (diagnostic.deviceId().isBlank()
                            ? "" : " [" + diagnostic.deviceId() + "]")), COLOR_BAD, 1));
        }
        if (limit < snapshot.diagnostics().size())
            lines.add(new Line(Component.translatable("chemical.streams.truncated",
                    snapshot.diagnostics().size() - limit), COLOR_DIM, 0));
    }

    private static int statusColor(String status)
    {
        String value = status == null ? "" : status.toLowerCase(Locale.ROOT);
        if (value.contains("error") || value.contains("failed") || value.contains("not_converged"))
            return COLOR_BAD;
        if (value.contains("idle") || value.contains("paused")) return COLOR_WARN;
        return COLOR_GOOD;
    }

    private static double value(double value)
    {
        return Double.isFinite(value) ? value : 0.0;
    }

    private static Component speciesName(String speciesId)
    {
        return Component.translatable("chemical.substance." + speciesId);
    }

    private static Component phaseLabel(String phase)
    {
        String key = phase == null || phase.isBlank()
                ? "liquid" : phase.toLowerCase(Locale.ROOT);
        return Component.translatable("chemical.streams.phase." + key);
    }

    /** One rendered content line: text, colour and indent level. */
    public record Line(Component text, int color, int indent)
    {
        public Line
        {
            if (text == null) text = Component.empty();
            indent = Math.max(0, indent);
        }
    }

    // ------------------------------------------------------------ test hooks

    /** Replaces the tab without a click (self-test). */
    public void setTabForTest(Tab next)
    {
        tab = next == null ? Tab.STREAMS : next;
        scroll = 0;
    }

    public Tab tabForTest()
    {
        return tab;
    }

    public void setAdvancedForTest(boolean advanced)
    {
        showAdvanced = advanced;
        scroll = 0;
    }

    public boolean advancedForTest()
    {
        return showAdvanced;
    }

    /** Line count the screen would render for this snapshot and tab. */
    public int lineCountForTest(BalanceSnapshot snapshot)
    {
        return buildLines(snapshot, tab, showAdvanced).size();
    }

    /** Last rendered line count (0 before the first render). */
    public int lastLineCount()
    {
        return lastLineCount;
    }
}
