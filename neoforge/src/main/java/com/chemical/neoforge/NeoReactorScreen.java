package com.chemical.neoforge;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.List;

/**
 * V20 P3 minimal read-only reactor screen. It draws a plain filled panel (no
 * texture asset) and the values carried by the menu data slots: input/output,
 * temperature, ticks and the four real-ODE species inventories.
 *
 * <p>V20 P4g: the labels are language keys plus arguments from the pure-Java
 * {@link NeoClientGui} contract, so the same values are localized without
 * changing the data-slot mapping.</p>
 */
public class NeoReactorScreen extends AbstractContainerScreen<NeoReactorMenu>
{
    private static final int TITLE_COLOR = 0x404040;
    private static final int TEXT_COLOR = 0x202020;

    public NeoReactorScreen(NeoReactorMenu menu, Inventory playerInventory, Component title)
    {
        super(menu, playerInventory, title);
        this.imageWidth = NeoClientGui.PANEL_WIDTH;
        this.imageHeight = NeoClientGui.REACTOR_PANEL_HEIGHT;
    }

    @Override
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY)
    {
        guiGraphics.fill(this.leftPos - 1, this.topPos - 1, this.leftPos + this.imageWidth + 1,
                this.topPos + this.imageHeight + 1, 0xFF373737);
        guiGraphics.fill(this.leftPos, this.topPos, this.leftPos + this.imageWidth,
                this.topPos + this.imageHeight, 0xFFC6C6C6);
        guiGraphics.fill(this.leftPos + 6, this.topPos + 18, this.leftPos + this.imageWidth - 6,
                this.topPos + 19, 0xFF8B8B8B);
    }

    @Override
    protected void renderLabels(GuiGraphics guiGraphics, int mouseX, int mouseY)
    {
        guiGraphics.drawString(this.font, this.title, this.titleLabelX, this.titleLabelY, TITLE_COLOR, false);
        List<NeoClientGui.Label> labels = NeoClientGui.reactorLabels(this.menu.values());
        for (int i = 0; i < labels.size(); i++)
        {
            NeoClientGui.Label label = labels.get(i);
            guiGraphics.drawString(this.font,
                    Component.translatable(label.key(), label.args().toArray()),
                    this.titleLabelX, NeoClientGui.reactorLabelY(i), TEXT_COLOR, false);
        }
    }
}
