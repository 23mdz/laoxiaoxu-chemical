package com.chemical.client;

import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.menu.ProcessMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Screen of the continuous process devices: parameters on the left, live unit
 * metrics and the last SolveReport diagnostics on the right.
 *
 * <p>Two information tiers keep the panel readable and extensible:</p>
 * <ul>
 *   <li><b>basic</b> (default): status, the first few live metrics and the last
 *       diagnostics;</li>
 *   <li><b>advanced</b> (toggle button): every metric row, the holdup level bar
 *       with its colour feedback, the temperature colour chip and the port
 *       convention of the device.</li>
 * </ul>
 *
 * <p>The parameter buttons send vanilla menu-button clicks, so no custom packet
 * is involved; each label carries the current value and is refreshed every
 * screen tick from the block entity (the update tag syncs settings and the
 * transient metrics/diagnostics panel to the client).</p>
 */
public class ProcessScreen extends AbstractContainerScreen<ProcessMenu>
{
    /** Parameter id -> its label button, so the values can be refreshed. */
    private final Map<Integer, Button> parameterLabels = new LinkedHashMap<>();
    /** Advanced tier toggle (client-side only, no server state). */
    private Button advancedToggle;
    private boolean showAdvanced;

    public ProcessScreen(ProcessMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        imageWidth = 300;
        imageHeight = 176;
        inventoryLabelY = 220;
    }

    @Override
    protected void init()
    {
        super.init();
        parameterLabels.clear();
        ContinuousProcessBlockEntity be = blockEntity();
        advancedToggle = Button.builder(toggleLabel(), b ->
        {
            showAdvanced = !showAdvanced;
            if (advancedToggle != null) advancedToggle.setMessage(toggleLabel());
        }).bounds(leftPos + imageWidth - 78, topPos + 6, 70, 16).build();
        addRenderableWidget(advancedToggle);
        if (be == null) return;
        int y = topPos + 26;
        switch (be.deviceKind())
        {
            case CSTR -> row(y, ProcessMenu.PARAMETER_TEMPERATURE, "chemical.process.temperature");
            case FLASH ->
            {
                y = row(y, ProcessMenu.PARAMETER_TEMPERATURE, "chemical.process.temperature");
                y = row(y, ProcessMenu.PARAMETER_PRESSURE, "chemical.process.pressure");
            }
            case HEATER -> row(y, ProcessMenu.PARAMETER_DUTY, "chemical.process.duty");
            case HEAT_EXCHANGER ->
            {
                y = row(y, ProcessMenu.PARAMETER_COOLANT, "chemical.process.coolant");
                y = row(y, ProcessMenu.PARAMETER_COOLANT_FLOW, "chemical.process.coolant_flow");
                y = row(y, ProcessMenu.PARAMETER_UA, "chemical.process.ua");
            }
            case TANK ->
            {
                // storage tank has no tunable parameter
            }
            case PFR ->
            {
                y = row(y, ProcessMenu.PARAMETER_TEMPERATURE, "chemical.process.temperature");
                y = row(y, ProcessMenu.PARAMETER_SEGMENTS, "chemical.process.segments");
                y = row(y, ProcessMenu.PARAMETER_PRESSURE, "chemical.process.pressure");
            }
            case EXTRACTOR ->
            {
                y = row(y, ProcessMenu.PARAMETER_TEMPERATURE, "chemical.process.temperature");
                y = row(y, ProcessMenu.PARAMETER_STAGES, "chemical.process.stages");
                y = row(y, ProcessMenu.PARAMETER_EXTRACT_K, "chemical.process.extract_k");
            }
            case CRYSTALLIZER ->
            {
                y = row(y, ProcessMenu.PARAMETER_TEMPERATURE, "chemical.process.temperature");
                y = row(y, ProcessMenu.PARAMETER_EVAPORATION, "chemical.process.evaporation");
            }
            case DRYER ->
            {
                y = row(y, ProcessMenu.PARAMETER_DRYER_DUTY, "chemical.process.duty");
                y = row(y, ProcessMenu.PARAMETER_PRESSURE, "chemical.process.pressure");
            }
        }
        refreshParameterLabels();
    }

    private Component toggleLabel()
    {
        return Component.translatable(showAdvanced
                ? "chemical.process.basic" : "chemical.process.advanced");
    }

    /** One labelled parameter row (current value in the label) with a -/+ pair. */
    private int row(int y, int parameter, String labelKey)
    {
        ContinuousProcessBlockEntity be = blockEntity();
        double value = be == null ? 0.0 : ProcessMenu.parameterValue(be, parameter);
        Button label = Button.builder(ProcessMenu.parameterLabel(parameter, labelKey, value), b -> { })
                .bounds(leftPos + 8, y, 100, 18).build();
        parameterLabels.put(parameter, label);
        addRenderableWidget(label);
        addRenderableWidget(Button.builder(Component.literal("-"), b -> click(parameter * 2))
                .bounds(leftPos + 112, y, 18, 18).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> click(parameter * 2 + 1))
                .bounds(leftPos + 134, y, 18, 18).build());
        return y + 22;
    }

    @Override
    protected void containerTick()
    {
        super.containerTick();
        refreshParameterLabels();
        if (advancedToggle != null) advancedToggle.setMessage(toggleLabel());
    }

    /** Re-reads every parameter from the block entity (synced via update tag). */
    private void refreshParameterLabels()
    {
        ContinuousProcessBlockEntity be = blockEntity();
        if (be == null) return;
        for (Map.Entry<Integer, Button> entry : parameterLabels.entrySet())
        {
            int parameter = entry.getKey();
            String labelKey = labelKeyFor(parameter);
            entry.getValue().setMessage(ProcessMenu.parameterLabel(parameter, labelKey,
                    ProcessMenu.parameterValue(be, parameter)));
        }
    }

    private static String labelKeyFor(int parameter)
    {
        return switch (parameter)
        {
            case ProcessMenu.PARAMETER_TEMPERATURE -> "chemical.process.temperature";
            case ProcessMenu.PARAMETER_PRESSURE -> "chemical.process.pressure";
            case ProcessMenu.PARAMETER_DUTY -> "chemical.process.duty";
            case ProcessMenu.PARAMETER_COOLANT -> "chemical.process.coolant";
            case ProcessMenu.PARAMETER_COOLANT_FLOW -> "chemical.process.coolant_flow";
            case ProcessMenu.PARAMETER_UA -> "chemical.process.ua";
            case ProcessMenu.PARAMETER_SEGMENTS -> "chemical.process.segments";
            case ProcessMenu.PARAMETER_STAGES -> "chemical.process.stages";
            case ProcessMenu.PARAMETER_EXTRACT_K -> "chemical.process.extract_k";
            case ProcessMenu.PARAMETER_EVAPORATION -> "chemical.process.evaporation";
            case ProcessMenu.PARAMETER_DRYER_DUTY -> "chemical.process.duty";
            default -> "chemical.process.value";
        };
    }

    private void click(int buttonId)
    {
        if (minecraft != null && minecraft.gameMode != null)
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
    }

    private ContinuousProcessBlockEntity blockEntity()
    {
        if (minecraft == null || minecraft.level == null) return null;
        return minecraft.level.getBlockEntity(menu.blockPos) instanceof ContinuousProcessBlockEntity be
                ? be : null;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        super.render(graphics, mouseX, mouseY, partialTick);
        ContinuousProcessBlockEntity be = blockEntity();
        graphics.drawString(font, title, leftPos + 8, topPos + 8, 0xE8E8F8, false);
        if (be == null) return;
        int metricsX = leftPos + 166;
        int y = topPos + 26;
        int statusColor = "error".equals(be.status()) ? 0xE88080 : 0x9CE89C;
        graphics.drawString(font, Component.translatable("chemical.process.status", be.status()),
                metricsX, y, statusColor, false);
        drawTemperatureChip(graphics, be, metricsX + 118, y - 1);
        y += 12;
        int limit = showAdvanced ? 12 : 5;
        int shown = 0;
        for (Map.Entry<String, String> entry : be.metrics().entrySet())
        {
            // target rows are localized from the metric id values, everything
            // else is shown by its key/value pair
            Component row = Component.empty()
                    .append(ProcessMenu.metricTitle(entry.getKey()))
                    .append(Component.literal(": "))
                    .append(ProcessMenu.metricValue(entry.getKey(), entry.getValue()));
            graphics.drawString(font, row, metricsX, y, 0xC8C8D8, false);
            y += 10;
            if (++shown >= limit || y > topPos + imageHeight - 38) break;
        }
        drawLevelBar(graphics, be);
        if (showAdvanced) drawConventions(graphics, be);
        y = topPos + imageHeight - 30;
        List<String> diagnostics = be.diagnostics();
        if (diagnostics.isEmpty())
        {
            graphics.drawString(font, Component.translatable("chemical.process.no_diagnostics"),
                    leftPos + 8, y, 0x808090, false);
        }
        else
        {
            for (int index = 0; index < diagnostics.size() && index < 2; index++)
            {
                graphics.drawString(font, Component.literal(diagnostics.get(index)),
                        leftPos + 8, y + index * 10, 0xE89090, false);
            }
        }
    }

    /** Level bar with a colour that shifts from cool blue to warm amber. */
    private void drawLevelBar(GuiGraphics graphics, ContinuousProcessBlockEntity be)
    {
        int x = leftPos + 8;
        int barY = topPos + 118;
        String percent = be.metrics().get("level_pct");
        double level = 0.0;
        if (percent != null)
        {
            try
            {
                level = Double.parseDouble(percent);
            }
            catch (NumberFormatException ignored)
            {
                level = 0.0;
            }
        }
        level = Math.max(0.0, Math.min(100.0, level));
        graphics.drawString(font, Component.translatable("chemical.process.level",
                String.format(java.util.Locale.ROOT, "%.0f", level)), x, barY - 10, 0xA0A8B8, false);
        graphics.fill(x, barY, x + 124, barY + 6, 0xFF1A1A20);
        int fill = (int) Math.round(124.0 * level / 100.0);
        if (fill > 0)
        {
            int colour = level > 66.0 ? 0xFFD08A40 : level > 33.0 ? 0xFF50A0C0 : 0xFF406080;
            graphics.fill(x, barY, x + fill, barY + 6, colour);
        }
    }

    /** Temperature colour chip: blue cold, red hot (0..250 C scale). */
    private void drawTemperatureChip(GuiGraphics graphics, ContinuousProcessBlockEntity be, int x, int y)
    {
        double celsius = be.getContainer().getTemperature();
        double ratio = Math.max(0.0, Math.min(1.0, celsius / 250.0));
        int red = (int) Math.round(80 + 175 * ratio);
        int blue = (int) Math.round(200 - 150 * ratio);
        int colour = 0xFF000000 | (red << 16) | (60 << 8) | blue;
        graphics.fill(x, y, x + 7, y + 7, colour);
    }

    /** Port conventions of the P3.5 devices (advanced tier only). */
    private void drawConventions(GuiGraphics graphics, ContinuousProcessBlockEntity be)
    {
        String key = switch (be.deviceKind())
        {
            case PFR -> "chemical.process.ports.pfr";
            case EXTRACTOR -> "chemical.process.ports.extractor";
            case CRYSTALLIZER -> "chemical.process.ports.crystallizer";
            case DRYER -> "chemical.process.ports.dryer";
            default -> null;
        };
        if (key == null) return;
        graphics.drawString(font, Component.translatable(key), leftPos + 8, topPos + 130,
                0x8898A8, false);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        if (minecraft == null) return;
        // a plain dark panel: the machine texture is only 176x120
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xC0101014);
        graphics.fill(leftPos + 1, topPos + 1, leftPos + imageWidth - 1, topPos + imageHeight - 1, 0xC0202028);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
        // custom labels are drawn in render()
    }
}
