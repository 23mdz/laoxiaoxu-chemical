package com.chemical.client;

import com.chemical.blockentity.ControllerBlockEntity;
import com.chemical.core.telemetry.PidController;
import com.chemical.core.telemetry.TrendRecorder;
import com.chemical.menu.ControllerMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Controller screen: parameter rows with -/+ buttons on the left, the live
 * PV/SP/output trend on the right, and the PID status (mode, output signal,
 * integral term, sensor fault) underneath.
 *
 * <p>Values are re-read every screen tick from the client block entity (synced
 * through the block entity update tag), so a parameter changed from the server
 * side or by another GUI is reflected without a custom packet. The trend graph
 * draws the batches pushed by the server trend service and stored in
 * {@link TrendClientCache}.</p>
 */
public class ControllerScreen extends AbstractContainerScreen<ControllerMenu>
{
    private static final int GRAPH_WIDTH = 152;
    private static final int GRAPH_HEIGHT = 112;
    private static final int COLOUR_PV = 0xFFFF6A5A;
    private static final int COLOUR_SP = 0xFFE8C860;
    private static final int COLOUR_OUT = 0xFF5AC882;
    private static final int COLOUR_TEXT = 0xFFC8C8D8;
    private static final int COLOUR_DIM = 0xFF8890A0;
    private static final int COLOUR_BAD = 0xFFE88080;

    private final Map<Integer, Button> parameterButtons = new LinkedHashMap<>();
    private Button modeButton;
    private Button faultButton;
    private Button sourceButton;

    public ControllerScreen(ControllerMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        imageWidth = 340;
        imageHeight = 240;
        inventoryLabelY = 248;
    }

    @Override
    protected void init()
    {
        super.init();
        parameterButtons.clear();
        int x = leftPos + 8;
        int y = topPos + 18;
        y = row(y, ControllerMenu.BUTTON_SETPOINT_MINUS, ControllerMenu.BUTTON_SETPOINT_PLUS,
                "chemical.controller.setpoint", formatSetpoint());
        y = row(y, ControllerMenu.BUTTON_KP_MINUS, ControllerMenu.BUTTON_KP_PLUS,
                "chemical.controller.kp", formatGain());
        y = row(y, ControllerMenu.BUTTON_KI_MINUS, ControllerMenu.BUTTON_KI_PLUS,
                "chemical.controller.ki", formatKi());
        y = row(y, ControllerMenu.BUTTON_KD_MINUS, ControllerMenu.BUTTON_KD_PLUS,
                "chemical.controller.kd", formatKd());
        y = row(y, ControllerMenu.BUTTON_MANUAL_MINUS, ControllerMenu.BUTTON_MANUAL_PLUS,
                "chemical.controller.manual", formatManual());
        modeButton = Button.builder(modeLabel(), b -> click(ControllerMenu.BUTTON_TOGGLE_MODE))
                .bounds(x, y, 148, 18).build();
        addRenderableWidget(modeButton);
        y += 22;
        faultButton = Button.builder(Component.translatable("chemical.controller.ack_fault"),
                b -> click(ControllerMenu.BUTTON_ACK_FAULT)).bounds(x, y, 148, 18).build();
        addRenderableWidget(faultButton);
        y += 22;
        sourceButton = Button.builder(sourceLabel(), b -> click(ControllerMenu.BUTTON_CYCLE_SOURCE))
                .bounds(x, y, 148, 18).build();
        addRenderableWidget(sourceButton);
    }

    /** One labelled parameter row with a -/+ pair. */
    private int row(int y, int minusId, int plusId, String labelKey, String valueText)
    {
        Button label = Button.builder(Component.translatable(labelKey).append(": " + valueText), b -> { })
                .bounds(leftPos + 8, y, 108, 18).build();
        parameterButtons.put(minusId, label);
        addRenderableWidget(label);
        addRenderableWidget(Button.builder(Component.literal("-"), b -> click(minusId))
                .bounds(leftPos + 120, y, 16, 18).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> click(plusId))
                .bounds(leftPos + 140, y, 16, 18).build());
        return y + 20;
    }

    private void click(int buttonId)
    {
        if (minecraft != null && minecraft.gameMode != null)
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
    }

    @Override
    protected void containerTick()
    {
        super.containerTick();
        ControllerBlockEntity be = blockEntity();
        if (be == null) return;
        refreshLabel(ControllerMenu.BUTTON_SETPOINT_MINUS, "chemical.controller.setpoint",
                formatSetpoint());
        refreshLabel(ControllerMenu.BUTTON_KP_MINUS, "chemical.controller.kp", formatGain());
        refreshLabel(ControllerMenu.BUTTON_KI_MINUS, "chemical.controller.ki", formatKi());
        refreshLabel(ControllerMenu.BUTTON_KD_MINUS, "chemical.controller.kd", formatKd());
        refreshLabel(ControllerMenu.BUTTON_MANUAL_MINUS, "chemical.controller.manual",
                formatManual());
        if (modeButton != null) modeButton.setMessage(modeLabel());
        if (sourceButton != null) sourceButton.setMessage(sourceLabel());
        if (faultButton != null)
            faultButton.active = be.isFaulted();
    }

    private void refreshLabel(int buttonId, String labelKey, String valueText)
    {
        Button button = parameterButtons.get(buttonId);
        if (button != null)
            button.setMessage(Component.translatable(labelKey).append(": " + valueText));
    }

    private Component modeLabel()
    {
        ControllerBlockEntity be = blockEntity();
        boolean auto = be != null && be.mode() == PidController.Mode.AUTO;
        return Component.translatable("chemical.controller.mode").append(": ")
                .append(Component.translatable(auto
                        ? "chemical.controller.mode.auto" : "chemical.controller.mode.manual"));
    }

    private Component sourceLabel()
    {
        ControllerBlockEntity be = blockEntity();
        return Component.translatable("chemical.controller.source").append(": ")
                .append(Component.translatable(be == null
                        ? ControllerBlockEntity.PvSource.VESSEL_TEMPERATURE.labelKey()
                        : be.pvSource().labelKey()));
    }

    private String formatSetpoint()
    {
        ControllerBlockEntity be = blockEntity();
        return String.format(Locale.ROOT, "%.1f", be == null
                ? ControllerBlockEntity.DEFAULT_SETPOINT_C : be.setpointC());
    }

    private String formatGain()
    {
        ControllerBlockEntity be = blockEntity();
        return String.format(Locale.ROOT, "%.2f", be == null ? PidController.DEFAULT_KP : be.kp());
    }

    private String formatKi()
    {
        ControllerBlockEntity be = blockEntity();
        return String.format(Locale.ROOT, "%.3f", be == null ? PidController.DEFAULT_KI : be.ki());
    }

    private String formatKd()
    {
        ControllerBlockEntity be = blockEntity();
        return String.format(Locale.ROOT, "%.2f", be == null ? PidController.DEFAULT_KD : be.kd());
    }

    private String formatManual()
    {
        ControllerBlockEntity be = blockEntity();
        return String.format(Locale.ROOT, "%.0f%%", be == null ? 0.0 : be.manualOutputPercent());
    }

    private ControllerBlockEntity blockEntity()
    {
        if (minecraft == null || minecraft.level == null) return null;
        return minecraft.level.getBlockEntity(menu.blockPos) instanceof ControllerBlockEntity be
                ? be : null;
    }

    // ---------------------------------------------------------------- render ----

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        // V12: same 340x240 window, background now composed from the atlas
        // 9-slice panel (border #2F4157, body #10151D) instead of two fills.
        GuiAtlas.blitPanel(graphics, leftPos, topPos, imageWidth, imageHeight);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
        // custom labels are drawn in render()
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        ControllerBlockEntity be = blockEntity();
        int graphX = leftPos + 178;
        int graphY = topPos + 18;
        drawStatus(graphics, be);
        drawTrend(graphics, graphX, graphY, GRAPH_WIDTH, GRAPH_HEIGHT);
        drawLegend(graphics, graphX, graphY + GRAPH_HEIGHT + 4);
        renderTooltip(graphics, mouseX, mouseY);
    }

    private void drawStatus(GuiGraphics graphics, ControllerBlockEntity be)
    {
        int x = leftPos + 8;
        int y = topPos + 188;
        if (be == null)
        {
            graphics.drawString(font, Component.translatable("chemical.controller.no_data"), x, y,
                    COLOUR_BAD, false);
            return;
        }
        // P4.4: the measured value and the setpoint are always built and shown
        // as one pair (measured first, setpoint second), one line each.
        SetpointReadout readout = SetpointReadout.of(be.setpointC(), be.pvValue());
        graphics.drawString(font, Component.translatable("chemical.controller.pv").getString()
                + ": " + readout.measuredText(), x, y, COLOUR_PV, false);
        graphics.drawString(font, Component.translatable("chemical.controller.sp").getString()
                + ": " + readout.setpointText(), x, y + 11, COLOUR_SP, false);
        graphics.drawString(font, Component.translatable("chemical.controller.out").getString()
                + ": " + String.format(Locale.ROOT, "%.1f%%", be.outputPercent()),
                x, y + 22, COLOUR_OUT, false);
        graphics.drawString(font, Component.translatable("chemical.controller.signal").getString()
                + ": " + be.analogSignal() + "/15", x + 150, y, COLOUR_TEXT, false);
        graphics.drawString(font, Component.translatable("chemical.controller.integral").getString()
                + ": " + String.format(Locale.ROOT, "%.2f", be.integralTerm()),
                x + 150, y + 11, COLOUR_DIM, false);
        graphics.drawString(font, Component.translatable("chemical.controller.error").getString()
                + ": " + String.format(Locale.ROOT, "%.2f", be.errorValue()),
                x + 150, y + 22, COLOUR_DIM, false);

        // analogue output bar, 0..15
        int barX = x;
        int barY = topPos + 226;
        graphics.fill(barX, barY, barX + 148, barY + 5, 0xFF1A1A20);
        int fill = (int) Math.round(148.0 * be.analogSignal() / 15.0);
        if (fill > 0) graphics.fill(barX, barY, barX + fill, barY + 5,
                be.isFaulted() ? COLOUR_BAD : 0xFFD08040);
        String faultText;
        if (be.isFaulted())
        {
            faultText = Component.translatable("chemical.controller.fault").getString() + ": "
                    + faultText(be);
            graphics.drawString(font, faultText, x, barY + 8, COLOUR_BAD, false);
        }
        else
        {
            faultText = Component.translatable("chemical.controller.sensor").getString() + ": "
                    + Component.translatable(be.sensorFound()
                            ? "chemical.controller.sensor.found" : "chemical.controller.sensor.missing")
                            .getString();
            graphics.drawString(font, faultText, x, barY + 8, be.sensorFound() ? COLOUR_DIM
                    : COLOUR_BAD, false);
        }
        graphics.drawString(font, String.format(Locale.ROOT, "steps=%d trend=%d",
                        be.controlSteps(), be.trendSamples()),
                x + 150, barY + 8, COLOUR_DIM, false);
    }

    /** Localized sensor fault reason; the raw code is shown when unknown. */
    private String faultText(ControllerBlockEntity be)
    {
        String reason = be.sensorFound() ? be.faultReason() : "sensor_missing";
        String key = switch (reason)
        {
            case "sensor_missing" -> "chemical.controller.fault.sensor_missing";
            case "sensor_non_finite" -> "chemical.controller.fault.sensor_non_finite";
            case "sensor_out_of_range" -> "chemical.controller.fault.sensor_out_of_range";
            default -> null;
        };
        return key == null ? reason : Component.translatable(key).getString();
    }

    /** PV/SP (left axis) and output (0..100 %) plot of the client cache. */
    private void drawTrend(GuiGraphics graphics, int x, int y, int width, int height)
    {
        graphics.fill(x, y, x + width, y + height, 0xFF14141A);
        graphics.fill(x, y, x + width, y + 1, 0xFF3A3A48);
        graphics.fill(x, y + height - 1, x + width, y + height, 0xFF3A3A48);
        graphics.fill(x, y, x + 1, y + height, 0xFF3A3A48);
        graphics.fill(x + width - 1, y, x + width, y + height, 0xFF3A3A48);
        for (int line = 1; line < 4; line++)
            graphics.fill(x + 1, y + line * height / 4, x + width - 1, y + line * height / 4,
                    0xFF24242E);

        TrendClientCache.Series series = TrendClientCache.series(menu.blockPos);
        if (series == null || series.isEmpty())
        {
            graphics.drawString(font, Component.translatable("chemical.controller.trend.empty"),
                    x + 6, y + height / 2 - 4, COLOUR_DIM, false);
            return;
        }
        TrendRecorder recorder = series.recorder();
        int channels = recorder.channelCount();
        int samples = recorder.size();
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (int age = 0; age < samples; age++)
        {
            double pv = recorder.valueAt(0, age);
            min = Math.min(min, pv);
            max = Math.max(max, pv);
            if (channels > 1)
            {
                double sp = recorder.valueAt(1, age);
                min = Math.min(min, sp);
                max = Math.max(max, sp);
            }
        }
        if (!Double.isFinite(min) || !Double.isFinite(max)) return;
        double padding = Math.max(0.5, (max - min) * 0.12);
        double low = min - padding;
        double high = max + padding;
        if (high - low < 1e-6) high = low + 1.0;
        int plotWidth = width - 2;
        int plotHeight = height - 2;
        int count = Math.min(samples, plotWidth);
        for (int index = 0; index < count; index++)
        {
            int age = count - 1 - index; // newest sample at the right edge
            int px = x + 1 + (plotWidth - count) + index;
            int pvY = y + 1 + (int) Math.round((high - recorder.valueAt(0, age))
                    / (high - low) * (plotHeight - 1));
            graphics.fill(px, pvY, px + 1, pvY + 1, COLOUR_PV);
            if (channels > 1 && (index & 1) == 0)
            {
                int spY = y + 1 + (int) Math.round((high - recorder.valueAt(1, age))
                        / (high - low) * (plotHeight - 1));
                graphics.fill(px, spY, px + 1, spY + 1, COLOUR_SP);
            }
            if (channels > 2)
            {
                double output = Math.max(0.0, Math.min(100.0, recorder.valueAt(2, age)));
                int outY = y + 1 + (int) Math.round((1.0 - output / 100.0)
                        * (plotHeight - 1));
                graphics.fill(px, outY, px + 1, outY + 1, COLOUR_OUT);
            }
        }
        String range = String.format(Locale.ROOT, "%.1f..%.1f", min, max);
        graphics.drawString(font, range, x + width - font.width(range) - 3, y + 2, COLOUR_DIM,
                false);
    }

    private void drawLegend(GuiGraphics graphics, int x, int y)
    {
        graphics.fill(x, y, x + 6, y + 6, COLOUR_PV);
        graphics.drawString(font, "PV", x + 9, y, COLOUR_TEXT, false);
        graphics.fill(x + 32, y, x + 38, y + 6, COLOUR_SP);
        graphics.drawString(font, "SP", x + 41, y, COLOUR_TEXT, false);
        graphics.fill(x + 64, y, x + 70, y + 6, COLOUR_OUT);
        graphics.drawString(font, Component.translatable("chemical.controller.out").getString()
                + " %", x + 73, y, COLOUR_TEXT, false);
    }
}
