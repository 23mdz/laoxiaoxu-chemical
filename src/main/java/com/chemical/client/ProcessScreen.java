package com.chemical.client;

import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.menu.ProcessMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.List;
import java.util.Map;

/**
 * Screen of the continuous process devices: parameters on the left, live unit
 * metrics and the last SolveReport diagnostics on the right. The parameter
 * buttons send vanilla menu-button clicks, so no custom packet is involved.
 */
public class ProcessScreen extends AbstractContainerScreen<ProcessMenu>
{
    public ProcessScreen(ProcessMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        imageWidth = 220;
        imageHeight = 166;
        inventoryLabelY = 200;
    }

    @Override
    protected void init()
    {
        super.init();
        ContinuousProcessBlockEntity be = blockEntity();
        if (be == null) return;
        int y = topPos + 26;
        switch (be.deviceKind())
        {
            case CSTR -> y = row(y, 0, "chemical.process.temperature");
            case FLASH ->
            {
                y = row(y, 0, "chemical.process.temperature");
                y = row(y, 1, "chemical.process.pressure");
            }
            case HEATER -> y = row(y, 2, "chemical.process.duty");
            case HEAT_EXCHANGER ->
            {
                y = row(y, 3, "chemical.process.coolant");
                y = row(y, 4, "chemical.process.coolant_flow");
                y = row(y, 5, "chemical.process.ua");
            }
            case TANK ->
            {
                // storage tank has no tunable parameter
            }
        }
    }

    /** One labelled parameter row with a -/+ pair; returns the next y. */
    private int row(int y, int parameter, String labelKey)
    {
        addRenderableWidget(Button.builder(Component.translatable(labelKey), b -> { })
                .bounds(leftPos + 8, y, 100, 18).build());
        addRenderableWidget(Button.builder(Component.literal("-"), b -> click(parameter * 2))
                .bounds(leftPos + 112, y, 18, 18).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> click(parameter * 2 + 1))
                .bounds(leftPos + 134, y, 18, 18).build());
        return y + 22;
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
        int y = topPos + 26;
        int metricsX = leftPos + 160;
        graphics.drawString(font, Component.translatable("chemical.process.status", be.status()),
                metricsX, y, 0x9CE89C, false);
        y += 12;
        for (Map.Entry<String, String> entry : be.metrics().entrySet())
        {
            graphics.drawString(font, entry.getKey() + ": " + entry.getValue(),
                    metricsX, y, 0xC8C8D8, false);
            y += 10;
            if (y > topPos + imageHeight - 28) break;
        }
        y = topPos + imageHeight - 22;
        List<String> diagnostics = be.diagnostics();
        if (diagnostics.isEmpty())
            graphics.drawString(font, Component.translatable("chemical.process.no_diagnostics"),
                    leftPos + 8, y, 0x808090, false);
        else
            graphics.drawString(font, Component.literal(diagnostics.get(0)),
                    leftPos + 8, y, 0xE89090, false);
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
