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
 * metrics and the last SolveReport diagnostics on the right. The parameter
 * buttons send vanilla menu-button clicks, so no custom packet is involved;
 * each label carries the current value and is refreshed every screen tick from
 * the block entity (the update tag now syncs settings and the transient
 * metrics/diagnostics panel to the client).
 */
public class ProcessScreen extends AbstractContainerScreen<ProcessMenu>
{
    /** Parameter id -> its label button, so the values can be refreshed. */
    private final Map<Integer, Button> parameterLabels = new LinkedHashMap<>();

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
        }
        refreshParameterLabels();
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
        graphics.drawString(font, Component.translatable("chemical.process.status", be.status()),
                metricsX, y, 0x9CE89C, false);
        y += 12;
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
            if (y > topPos + imageHeight - 38) break;
        }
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
