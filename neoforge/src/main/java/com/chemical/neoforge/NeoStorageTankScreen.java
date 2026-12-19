package com.chemical.neoforge;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.List;

/**
 * V20 P2c minimal read-only storage tank screen. Plain filled panel, values
 * come from the menu data slots. V20 P4g renders the line through the
 * language-keyed {@link NeoClientGui} label model.
 */
public class NeoStorageTankScreen extends AbstractContainerScreen<NeoStorageTankMenu>
{
    private static final int TITLE_COLOR = 0x404040;
    private static final int TEXT_COLOR = 0x202020;

    public NeoStorageTankScreen(NeoStorageTankMenu menu, Inventory playerInventory, Component title)
    {
        super(menu, playerInventory, title);
        this.imageWidth = NeoClientGui.PANEL_WIDTH;
        this.imageHeight = NeoClientGui.TANK_PANEL_HEIGHT;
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
        List<NeoClientGui.Label> labels = NeoClientGui.tankLabels(this.menu.values());
        for (int i = 0; i < labels.size(); i++)
        {
            NeoClientGui.Label label = labels.get(i);
            guiGraphics.drawString(this.font,
                    Component.translatable(label.key(), label.args().toArray()),
                    this.titleLabelX, NeoClientGui.tankLabelY(i),
                    TEXT_COLOR, false);
        }
    }
}
