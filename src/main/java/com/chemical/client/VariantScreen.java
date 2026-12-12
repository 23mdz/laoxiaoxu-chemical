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
    private static final int MIN_WIDTH = 200;
    private static final int COLUMNS = 2;
    /** Variant buttons are never narrower than this, so long English names fit. */
    private static final int MIN_BUTTON_WIDTH = 150;
    private static final int BUTTON_HEIGHT = 20;
    private static final int ROW_HEIGHT = 24;
    private static final int PADDING = 8;
    /** Horizontal gap between two columns. */
    private static final int COLUMN_GAP = 4;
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
        imageWidth = MIN_WIDTH; // refined in init() once the font is available
        imageHeight = panelHeight(variantList.size());
        inventoryLabelY = 1000; // no inventory
    }

    private static int panelHeight(int variants)
    {
        int rows = Math.max(1, (variants + COLUMNS - 1) / COLUMNS);
        return HEADER + rows * ROW_HEIGHT + FOOTER;
    }

    @Override
    protected void init()
    {
        // the panel must be wide enough for the widest label, otherwise the
        // centred button text is clipped at both ends
        chinese = chinese();
        imageWidth = measuredWidth();
        imageHeight = panelHeight(variantList.size());
        super.init();
        int buttonWidth = buttonWidth();
        for (int index = 0; index < variantList.size(); index++)
        {
            ApparatusType variant = variantList.get(index);
            int column = index % COLUMNS;
            int row = index / COLUMNS;
            Button button = Button.builder(buttonLabel(variant), b -> select(variant))
                    .bounds(leftPos + PADDING + column * (buttonWidth + COLUMN_GAP),
                            topPos + HEADER + row * ROW_HEIGHT,
                            buttonWidth, BUTTON_HEIGHT)
                    .build();
            addRenderableWidget(button);
        }
        addRenderableWidget(Button.builder(Component.translatable("chemical.variant.close"), b -> onClose())
                .bounds(leftPos + PADDING, topPos + imageHeight - 24, imageWidth - PADDING * 2, BUTTON_HEIGHT).build());
    }

    /** Auto width of one variant button: the widest label plus a margin, ≥ 150. */
    private int buttonWidth()
    {
        int widest = 0;
        for (ApparatusType variant : variantList)
            widest = Math.max(widest, font.width(buttonLabel(variant)));
        return Math.max(MIN_BUTTON_WIDTH, widest + 16);
    }

    /**
     * Width that fits the title, family line, the two-column variant grid, the
     * current-variant line and the close button; at least {@link #MIN_WIDTH}.
     */
    private int measuredWidth()
    {
        int widest = font.width(title);
        if (family != null) widest = Math.max(widest, font.width(familyLine()));
        widest = Math.max(widest, font.width(currentLine()));
        if (variantList.isEmpty())
            widest = Math.max(widest, font.width(Component.translatable("chemical.variant.empty")));
        widest = Math.max(widest, font.width(Component.translatable("chemical.variant.close")));
        int grid = COLUMNS * buttonWidth() + (COLUMNS - 1) * COLUMN_GAP + PADDING * 2;
        return Math.max(Math.max(MIN_WIDTH, widest + PADDING * 2 + 8), grid);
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

    private Component familyLine()
    {
        return Component.translatable("chemical.variant.family",
                chinese ? family.nameZh() : family.nameEn(), variantList.size());
    }

    private Component currentLine()
    {
        return Component.translatable("chemical.variant.current", currentName());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawString(font, title, leftPos + PADDING, topPos + 8, 0xE8E8F8, false);
        if (family != null)
            graphics.drawString(font, familyLine().getString(),
                    leftPos + PADDING, topPos + 20, 0x9AA0B8, false);
        if (variantList.isEmpty())
            graphics.drawString(font, Component.translatable("chemical.variant.empty").getString(),
                    leftPos + PADDING, topPos + HEADER + 4, 0xB0B0C0, false);
        graphics.drawString(font, currentLine().getString(),
                leftPos + PADDING, topPos + imageHeight - 38, 0x9AA0B8, false);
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
