package com.chemical.client;

import com.chemical.menu.FormulaMenu;
import com.chemical.network.ChemicalNetwork;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

/**
 * Client screen for the formula dispenser: a text field for a chemical
 * formula (e.g. H2O, C2H5OH, NaCl); Enter sends it to the server.
 */
public class FormulaScreen extends AbstractContainerScreen<FormulaMenu>
{
    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath("chemical", "textures/gui/formula.png");
    private EditBox input;

    public FormulaScreen(FormulaMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        imageWidth = 176;
        imageHeight = 82;
    }

    @Override
    protected void init()
    {
        super.init();
        input = new EditBox(font, leftPos + 20, topPos + 30, 136, 16, Component.translatable("chemical.formula.hint"));
        input.setMaxLength(64);
        input.setHint(Component.translatable("chemical.formula.hint"));
        addRenderableWidget(input);
        setInitialFocus(input);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers)
    {
        if (keyCode == 257 || keyCode == 335)
        {
            send();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void send()
    {
        String text = input.getValue().trim();
        if (text.isEmpty()) return;
        ChemicalNetwork.sendFormula(menu.blockPos, text);
        input.setValue("");
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        RenderSystem.setShaderTexture(0, TEXTURE);
        graphics.blit(TEXTURE, leftPos, topPos, 0, 0, imageWidth, imageHeight);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
        graphics.drawString(font, title, titleLabelX, titleLabelY, 0x404040, false);
    }
}
