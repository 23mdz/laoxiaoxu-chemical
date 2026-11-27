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
 * Client screen for the formula dispenser: a formula field (H2O, C2H5OH,
 * NaCl...) plus a purity field (0-100 %). Enter sends both to the server.
 */
public class FormulaScreen extends AbstractContainerScreen<FormulaMenu>
{
    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath("chemical", "textures/gui/formula.png");

    private EditBox formulaInput;
    private EditBox purityInput;

    public FormulaScreen(FormulaMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        imageWidth = 176;
        imageHeight = 100;
    }

    @Override
    protected void init()
    {
        super.init();

        formulaInput = new EditBox(font, leftPos + 20, topPos + 30, 136, 16,
                Component.translatable("chemical.formula.hint"));
        formulaInput.setMaxLength(64);
        formulaInput.setHint(Component.translatable("chemical.formula.hint"));
        addRenderableWidget(formulaInput);

        purityInput = new EditBox(font, leftPos + 20, topPos + 60, 46, 16,
                Component.translatable("chemical.formula.purity_hint"));
        purityInput.setMaxLength(3);
        purityInput.setValue("100");
        purityInput.setHint(Component.translatable("chemical.formula.purity_hint"));
        addRenderableWidget(purityInput);

        // concentration presets: fuming / azeotrope / concentrated acid / 95 % ethanol
        int bx = leftPos + 72;
        for (String preset : new String[]{"98", "68", "36", "95"})
        {
            addRenderableWidget(net.minecraft.client.gui.components.Button
                    .builder(Component.literal(preset + "%"), b -> purityInput.setValue(preset))
                    .bounds(bx, topPos + 60, 22, 16).build());
            bx += 24;
        }

        setInitialFocus(formulaInput);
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
        String formula = formulaInput.getValue().trim();
        if (formula.isEmpty()) return;
        double purity = 100.0;
        try
        {
            purity = Double.parseDouble(purityInput.getValue().trim());
        }
        catch (NumberFormatException ignored)
        {
        }
        purity = Math.max(0.0, Math.min(100.0, purity));
        ChemicalNetwork.sendFormula(menu.blockPos, formula, purity);
        formulaInput.setValue("");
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
        graphics.drawString(font, Component.translatable("chemical.formula.formula_label"),
                20, 22, 0x707070, false);
        graphics.drawString(font, Component.translatable("chemical.formula.purity_label"),
                20 - 0, 52, 0x707070, false);
    }
}
