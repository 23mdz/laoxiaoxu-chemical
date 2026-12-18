package com.chemical.neoforge;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.Locale;

/**
 * V20 P3 minimal read-only reactor screen. It draws a plain filled panel (no
 * texture asset) and the values carried by the menu data slots: input/output,
 * temperature, ticks and the four real-ODE species inventories.
 */
public class NeoReactorScreen extends AbstractContainerScreen<NeoReactorMenu>
{
    private static final int TITLE_COLOR = 0x404040;
    private static final int TEXT_COLOR = 0x202020;

    public NeoReactorScreen(NeoReactorMenu menu, Inventory playerInventory, Component title)
    {
        super(menu, playerInventory, title);
        this.imageWidth = 176;
        this.imageHeight = 124;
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
        int x = this.titleLabelX;
        int y = 26;
        guiGraphics.drawString(this.font, line("Input: %.3f mol", this.menu.getInputMoles()),
                x, y, TEXT_COLOR, false);
        guiGraphics.drawString(this.font, line("Output: %.3f mol", this.menu.getOutputMoles()),
                x, y + 12, TEXT_COLOR, false);
        guiGraphics.drawString(this.font, line("Temperature: %.2f K", this.menu.getTemperatureK()),
                x, y + 24, TEXT_COLOR, false);
        guiGraphics.drawString(this.font, Component.literal("Ticks: " + this.menu.getTicks()),
                x, y + 36, TEXT_COLOR, false);
        guiGraphics.drawString(this.font, line("Ethanol: %.3f mol", this.menu.getEthanolMoles()),
                x, y + 48, TEXT_COLOR, false);
        guiGraphics.drawString(this.font, line("Acetic acid: %.3f mol", this.menu.getAceticAcidMoles()),
                x, y + 60, TEXT_COLOR, false);
        guiGraphics.drawString(this.font, line("Ethyl acetate: %.3f mol", this.menu.getEthylAcetateMoles()),
                x, y + 72, TEXT_COLOR, false);
        guiGraphics.drawString(this.font, line("Water: %.3f mol", this.menu.getWaterMoles()),
                x, y + 84, TEXT_COLOR, false);
    }

    private static Component line(String format, double value)
    {
        return Component.literal(String.format(Locale.ROOT, format, value));
    }
}
