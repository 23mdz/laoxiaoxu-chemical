package com.chemical.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/**
 * P2a clear empty state for the guide entry point (ADR-001 D3).
 *
 * <p>Shown when the guide system is present but nothing can be opened
 * (no guides declared, every guide explicitly disabled, or the guides
 * partition was rejected). It replaces the legacy hard-coded manual only in
 * those states; an environment that never declared a guide system still opens
 * {@link GuideScreen} from {@link GuideLauncher}. The screen is informational:
 * it never blocks gameplay and adds no new progression or network state.</p>
 */
public final class GuideEmptyScreen extends Screen
{
    private static final int PANEL_WIDTH = 300;
    private static final int PANEL_HEIGHT = 120;
    private static final int LINE_HEIGHT = 10;

    private final GuideLauncher.State state;
    private final String messageKey;
    private int panelX;
    private int panelY;
    private int controlsBuilt;
    private boolean controlsInstalled;

    public GuideEmptyScreen(GuideLauncher.State state)
    {
        this(state, messageKey(state));
    }

    GuideEmptyScreen(GuideLauncher.State state, String messageKey)
    {
        super(Component.translatable("chemical.guide.select.title"));
        this.state = state == null ? GuideLauncher.State.EMPTY : state;
        this.messageKey = messageKey == null ? "chemical.guide.select.empty" : messageKey;
    }

    private static String messageKey(GuideLauncher.State state)
    {
        if (state == GuideLauncher.State.DISABLED) return "chemical.guide.select.disabled";
        if (state == GuideLauncher.State.ERROR) return "chemical.guide.select.error";
        return "chemical.guide.select.empty";
    }

    // ------------------------------------------------------------- test hooks

    /** Client render self-test: builds the close button without a running level. */
    public int buildControlsForTest()
    {
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        controlsInstalled = false;
        installControls();
        return controlsBuilt;
    }

    GuideLauncher.State stateForTest()
    {
        return state;
    }

    String messageKeyForTest()
    {
        return messageKey;
    }

    // ------------------------------------------------------------- layout

    @Override
    protected void init()
    {
        super.init();
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        controlsInstalled = false;
        installControls();
    }

    private void installControls()
    {
        if (controlsInstalled) return;
        controlsInstalled = true;
        controlsBuilt = 0;
        addRenderableWidget(Button.builder(Component.translatable("chemical.guide.close"), b -> onClose())
                .bounds(panelX + (PANEL_WIDTH - 80) / 2, panelY + PANEL_HEIGHT - 30, 80, 20).build());
        controlsBuilt++;
    }

    // ------------------------------------------------------------- render

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        renderBackground(graphics);
        int x = panelX;
        int y = panelY;
        graphics.fill(x, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xF0181E28);
        graphics.fill(x, y, x + PANEL_WIDTH, y + 1, 0xFF2F4157);
        graphics.fill(x, y + PANEL_HEIGHT - 1, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.fill(x, y, x + 1, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.fill(x + PANEL_WIDTH - 1, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.drawString(font, Component.translatable("chemical.guide.select.title"),
                x + 10, y + 10, 0xFFF0F4FF, false);
        graphics.fill(x + 8, y + 24, x + PANEL_WIDTH - 8, y + 25, 0xFF334155);

        int textY = y + 36;
        int limitY = y + PANEL_HEIGHT - 38;
        List<FormattedCharSequence> wrapped = font.split(
                Component.translatable(messageKey), PANEL_WIDTH - 24);
        for (FormattedCharSequence part : wrapped)
        {
            if (textY > limitY) break;
            graphics.drawString(font, part, x + 12, textY, 0xFFD4DAE4, false);
            textY += LINE_HEIGHT;
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
