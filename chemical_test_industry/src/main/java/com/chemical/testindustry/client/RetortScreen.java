package com.chemical.testindustry.client;

import com.chemical.testindustry.menu.RetortMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * Custom screen of the retort menu. It is deliberately tiny: a bordered panel,
 * four labelled data values and one mode button. The screen is client-only and
 * was never launched in-game in V17 (recorded as unverified).
 */
public class RetortScreen extends AbstractContainerScreen<RetortMenu>
{
    public RetortScreen(RetortMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        this.imageWidth = 176;
        this.imageHeight = 166;
    }

    @Override
    protected void init()
    {
        super.init();
        this.addRenderableWidget(Button.builder(
                Component.translatable("gui.chemical_test_industry.retort.cycle_mode"), button ->
                {
                    if (this.minecraft != null && this.minecraft.gameMode != null)
                        this.minecraft.gameMode.handleInventoryButtonClick(this.menu.containerId,
                                RetortMenu.BUTTON_CYCLE_MODE);
                }).bounds(this.leftPos + 8, this.topPos + 136, this.imageWidth - 16, 20).build());
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        graphics.fill(this.leftPos, this.topPos, this.leftPos + this.imageWidth,
                this.topPos + this.imageHeight, 0xFFC6C6C6);
        graphics.fill(this.leftPos + 4, this.topPos + 4, this.leftPos + this.imageWidth - 4,
                this.topPos + this.imageHeight - 4, 0xFF8B8B8B);
        graphics.fill(this.leftPos + 8, this.topPos + 20, this.leftPos + this.imageWidth - 8,
                this.topPos + 128, 0xFF1E1E1E);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
        graphics.drawString(this.font, this.title, 8, 6, 0x404040, false);
        graphics.drawString(this.font, Component.translatable("gui.chemical_test_industry.retort.mode")
                .append(": " + this.menu.mode()), 12, 28, 0xE0E0E0, false);
        graphics.drawString(this.font, Component.translatable("gui.chemical_test_industry.retort.charge")
                .append(": " + this.menu.chargePermille() + " / 1000"), 12, 46, 0xE0E0E0, false);
        graphics.drawString(this.font, Component.translatable("gui.chemical_test_industry.retort.batches")
                .append(": " + this.menu.completedBatches()), 12, 64, 0xE0E0E0, false);
        graphics.drawString(this.font, Component.translatable("gui.chemical_test_industry.retort.temperature")
                .append(String.format(java.util.Locale.ROOT, ": %.1f C", this.menu.temperatureC())),
                12, 82, 0xE0E0E0, false);
        graphics.drawString(this.font, Component.translatable("gui.chemical_test_industry.retort.research")
                .append(": " + this.menu.researchCount()), 12, 100, 0xE0E0E0, false);
    }
}
