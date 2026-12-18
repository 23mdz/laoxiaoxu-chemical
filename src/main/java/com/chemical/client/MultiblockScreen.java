package com.chemical.client;

import com.chemical.core.multiblock.MultiblockUiModel;
import com.chemical.menu.MultiblockMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * V9-a.1 multiblock controller screen.
 *
 * <p>Every value comes from the controller's transient update-tag payload
 * ({@link MultiblockMenu#currentView()}); the screen only translates and draws
 * the pure {@link MultiblockUiModel} rows. The buttons use the vanilla menu
 * button channel, and their enabled state mirrors the server-side gate.</p>
 */
public class MultiblockScreen extends AbstractContainerScreen<MultiblockMenu>
{
    private static final int PANEL_WIDTH = 340;
    private static final int PANEL_HEIGHT = 238;
    private static final int LINE_HEIGHT = 9;
    private static final int TEXT_X = 8;
    private static final int INFO_TOP = 24;
    private static final int DIAG_TOP = 148;
    private static final int DIAG_LINES = 7;
    private static final int BUTTON_TOP = 218;
    private static final int BUTTON_WIDTH = 62;
    private static final int COLOR_TEXT = 0xFFD0D8E8;
    private static final int COLOR_DIM = 0xFFA0B0C8;
    private static final int COLOR_ERROR = 0xFFE88080;
    private static final int COLOR_WARNING = 0xFFF5D04E;

    private static final MultiblockUiModel.Action[] ACTIONS = {
            MultiblockUiModel.Action.ASSEMBLE,
            MultiblockUiModel.Action.DISASSEMBLE,
            MultiblockUiModel.Action.SELECT_NEXT,
            MultiblockUiModel.Action.VALIDATE
    };

    private final List<Button> actionButtons = new ArrayList<>();
    private int scroll;

    public MultiblockScreen(MultiblockMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        imageWidth = PANEL_WIDTH;
        imageHeight = PANEL_HEIGHT;
        inventoryLabelY = 1000;
    }

    @Override
    protected void init()
    {
        super.init();
        actionButtons.clear();
        scroll = 0;
        for (int i = 0; i < ACTIONS.length; i++)
        {
            MultiblockUiModel.Action action = ACTIONS[i];
            Button button = addRenderableWidget(Button.builder(
                            Component.translatable(action.labelKey()),
                            b -> click(action.buttonId()))
                    .bounds(leftPos + 8 + i * (BUTTON_WIDTH + 4), topPos + BUTTON_TOP,
                            BUTTON_WIDTH, 18)
                    .build());
            actionButtons.add(button);
        }
        addRenderableWidget(Button.builder(
                        Component.translatable("chemical.multiblock.button.close"),
                        b -> onClose())
                .bounds(leftPos + 8 + ACTIONS.length * (BUTTON_WIDTH + 4), topPos + BUTTON_TOP,
                        BUTTON_WIDTH, 18)
                .build());
        refreshButtons();
    }

    private void click(int buttonId)
    {
        if (minecraft != null && minecraft.gameMode != null)
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
    }

    @Override
    protected void containerTick()
    {
        super.containerTick();
        refreshButtons();
    }

    private void refreshButtons()
    {
        MultiblockUiModel.ViewModel view = menu.currentView();
        for (int i = 0; i < actionButtons.size(); i++)
        {
            Button button = actionButtons.get(i);
            button.active = view != null
                    && MultiblockUiModel.isEnabled(ACTIONS[i].buttonId(), view.state(), view.patternCount());
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xFF101018);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + 1, 0xFF30303C);
        graphics.fill(leftPos, topPos + imageHeight - 1, leftPos + imageWidth, topPos + imageHeight, 0xFF30303C);
        graphics.drawString(font, title, leftPos + 8, topPos + 6, 0xFFF0F4FF, false);
        graphics.fill(leftPos + 8, topPos + 17, leftPos + imageWidth - 8, topPos + 18, 0xFF334155);

        MultiblockUiModel.ViewModel view = menu.currentView();
        if (view == null)
        {
            graphics.drawString(font, Component.translatable("chemical.multiblock.ui.waiting"),
                    leftPos + TEXT_X, topPos + INFO_TOP, COLOR_DIM, false);
            return;
        }
        int width = imageWidth - 16;
        int y = topPos + INFO_TOP;
        for (MultiblockUiModel.Line line : MultiblockUiModel.infoLines(view))
        {
            drawLine(graphics, line, leftPos + TEXT_X, y, width, COLOR_TEXT);
            y += LINE_HEIGHT;
        }
        drawDiagnostics(graphics, view, width);
    }

    private void drawDiagnostics(GuiGraphics graphics, MultiblockUiModel.ViewModel view, int width)
    {
        List<MultiblockUiModel.Line> lines = MultiblockUiModel.diagnosticLines(view);
        int maxScroll = Math.max(0, lines.size() - DIAG_LINES);
        if (scroll > maxScroll) scroll = maxScroll;
        if (scroll < 0) scroll = 0;
        int y = topPos + DIAG_TOP;
        for (int i = scroll; i < lines.size() && i < scroll + DIAG_LINES; i++)
        {
            MultiblockUiModel.Line line = lines.get(i);
            drawLine(graphics, line, leftPos + TEXT_X, y, width - 30, colorFor(line));
            y += LINE_HEIGHT;
        }
        if (lines.size() > DIAG_LINES)
        {
            String indicator = (scroll + 1) + "-" + Math.min(lines.size(), scroll + DIAG_LINES)
                    + "/" + lines.size();
            graphics.drawString(font, indicator, leftPos + imageWidth - 8 - font.width(indicator),
                    topPos + DIAG_TOP + (DIAG_LINES - 1) * LINE_HEIGHT, COLOR_DIM, false);
        }
    }

    private void drawLine(GuiGraphics graphics, MultiblockUiModel.Line line, int x, int y,
                          int maxWidth, int color)
    {
        Object[] args = new Object[line.args().size()];
        for (int i = 0; i < args.length; i++)
        {
            MultiblockUiModel.Arg arg = line.args().get(i);
            args[i] = arg.translatable() ? Component.translatable(arg.value()) : arg.value();
        }
        String text = Component.translatable(line.key(), args).getString();
        graphics.drawString(font, font.plainSubstrByWidth(text, maxWidth), x, y, color, false);
    }

    private static int colorFor(MultiblockUiModel.Line line)
    {
        if (!"chemical.multiblock.ui.diag".equals(line.key())
                && !"chemical.multiblock.ui.diag_at".equals(line.key())
                && !"chemical.multiblock.ui.report_line".equals(line.key()))
            return COLOR_DIM;
        if (!line.args().isEmpty())
        {
            String severity = line.args().get(0).value().toLowerCase(Locale.ROOT);
            if (severity.endsWith(".error")) return COLOR_ERROR;
            if (severity.endsWith(".warning")) return COLOR_WARNING;
        }
        return COLOR_DIM;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta)
    {
        if (delta != 0 && mouseX >= leftPos && mouseX <= leftPos + imageWidth
                && mouseY >= topPos + DIAG_TOP && mouseY <= topPos + DIAG_TOP + DIAG_LINES * LINE_HEIGHT)
        {
            scroll -= (int) Math.signum(delta);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
    }
}
