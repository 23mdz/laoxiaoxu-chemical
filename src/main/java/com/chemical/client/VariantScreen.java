package com.chemical.client;

import com.chemical.apparatus.ApparatusType;
import com.chemical.item.ApparatusVariants;
import com.chemical.menu.VariantMenu;
import com.chemical.network.ChemicalNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Locale;

/**
 * Variant chooser of a family apparatus item (P1.5).
 *
 * <p>Lists every legacy variant of the held stack's family as a button, marks
 * the currently applied one with a filled bullet and the family base fallback
 * with a ring. A click sends one {@code VariantSelectC2S} and closes the screen;
 * the server rewrites the NBT and re-syncs the slot.</p>
 */
public class VariantScreen extends AbstractContainerScreen<VariantMenu>
{
    private static final int WIDTH = 200;
    private static final int COLUMNS = 2;
    private static final int BUTTON_WIDTH = 88;
    private static final int BUTTON_HEIGHT = 20;
    private static final int ROW_HEIGHT = 24;
    /** Title line plus the family line above the variant grid. */
    private static final int HEADER = 30;
    /** Current-variant line plus the close button below the grid. */
    private static final int FOOTER = 40;

    private final List<ApparatusType> variantList;
    private final ApparatusType family;
    private final String currentVariant;
    private boolean chinese;

    public VariantScreen(VariantMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        ItemStack held = inventory.player.getItemInHand(menu.hand);
        variantList = ApparatusVariants.variantsOf(held);
        family = ApparatusVariants.familyType(held).orElse(null);
        currentVariant = ApparatusVariants.effectiveVariant(held);
        imageWidth = WIDTH;
        imageHeight = HEADER + Math.max(1, (variantList.size() + COLUMNS - 1) / COLUMNS) * ROW_HEIGHT + FOOTER;
        inventoryLabelY = 1000; // no inventory
    }

    @Override
    protected void init()
    {
        super.init();
        chinese = chinese();
        for (int index = 0; index < variantList.size(); index++)
        {
            ApparatusType variant = variantList.get(index);
            int column = index % COLUMNS;
            int row = index / COLUMNS;
            Button button = Button.builder(buttonLabel(variant), b -> select(variant))
                    .bounds(leftPos + 8 + column * (BUTTON_WIDTH + 4),
                            topPos + HEADER + row * ROW_HEIGHT,
                            BUTTON_WIDTH, BUTTON_HEIGHT)
                    .build();
            addRenderableWidget(button);
        }
        addRenderableWidget(Button.builder(Component.translatable("chemical.variant.close"), b -> onClose())
                .bounds(leftPos + 8, topPos + imageHeight - 24, imageWidth - 16, BUTTON_HEIGHT).build());
    }

    private void select(ApparatusType variant)
    {
        ChemicalNetwork.sendVariantSelect(menu.hand, variant.id());
        onClose();
    }

    private Component buttonLabel(ApparatusType variant)
    {
        String mark = variant.id().equals(currentVariant) ? "\u25CF " : "\u25CB ";
        return Component.literal(mark + variantName(variant));
    }

    private String variantName(ApparatusType variant)
    {
        return chinese ? variant.nameZh() : variant.nameEn();
    }

    private String currentName()
    {
        for (ApparatusType variant : variantList)
            if (variant.id().equals(currentVariant)) return variantName(variant);
        return "\u2014";
    }

    private boolean chinese()
    {
        if (minecraft == null || minecraft.getLanguageManager() == null) return false;
        String language = minecraft.getLanguageManager().getSelected();
        return language != null && language.toLowerCase(Locale.ROOT).startsWith("zh");
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawString(font, title, leftPos + 8, topPos + 8, 0xE8E8F8, false);
        if (family != null)
            graphics.drawString(font, Component.translatable("chemical.variant.family",
                    chinese ? family.nameZh() : family.nameEn(), variantList.size()).getString(),
                    leftPos + 8, topPos + 20, 0x9AA0B8, false);
        if (variantList.isEmpty())
            graphics.drawString(font, Component.translatable("chemical.variant.empty").getString(),
                    leftPos + 8, topPos + HEADER + 4, 0xB0B0C0, false);
        graphics.drawString(font, Component.translatable("chemical.variant.current", currentName()).getString(),
                leftPos + 8, topPos + imageHeight - 38, 0x9AA0B8, false);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xF0101820);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + 1, 0xFF3A4A60);
        graphics.fill(leftPos, topPos + imageHeight - 1, leftPos + imageWidth, topPos + imageHeight, 0xFF3A4A60);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
        // title, family and current variant are drawn in render() to keep the panel compact
    }
}
