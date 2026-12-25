package com.chemical.client;

import com.chemical.content.ContentPackGuide;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * P2a minimal guide picker: lists every usable guide so the built-in
 * {@code chemical_lab_manual} never permanently shadows third-party guides.
 *
 * <p>The list is paged when more than {@link #PAGE_SIZE} guides are installed;
 * selecting a row opens the existing data-driven {@link ContentGuideScreen}
 * with its client-local {@link GuideProgressStore}. The legacy
 * {@link GuideScreen} is not reachable from here.</p>
 */
public final class GuidePickerScreen extends Screen
{
    private static final int PANEL_WIDTH = 300;
    private static final int PANEL_HEIGHT = 230;
    private static final int CONTENT_TOP = 34;
    private static final int ROW_WIDTH = 240;
    private static final int ROW_HEIGHT = 20;
    private static final int ROW_STEP = 22;
    private static final int PAGE_SIZE = 7;

    private final List<ContentPackGuide> guides;
    private final Button[] slotButtons = new Button[PAGE_SIZE];
    private int page;
    private int panelX;
    private int panelY;
    private int controlsBuilt;
    private boolean controlsInstalled;
    private Button previousButton;
    private Button nextButton;

    public GuidePickerScreen(List<ContentPackGuide> guides)
    {
        super(Component.translatable("chemical.guide.select.title"));
        if (guides == null || guides.isEmpty())
            throw new IllegalArgumentException("at least one guide is required");
        this.guides = List.copyOf(guides);
    }

    // ------------------------------------------------------------- test hooks

    /** Client render self-test: builds the widgets without a running level. */
    public int buildControlsForTest()
    {
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        controlsInstalled = false;
        installControls();
        return controlsBuilt;
    }

    int guideCountForTest()
    {
        return guides.size();
    }

    String guideTitleKeyForTest(int index)
    {
        return guides.get(index).titleKey();
    }

    String guideIdForTest(int index)
    {
        return guides.get(index).id();
    }

    int pageCountForTest()
    {
        return pageCount();
    }

    int pageForTest()
    {
        return page;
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

    private int pageCount()
    {
        return (guides.size() + PAGE_SIZE - 1) / PAGE_SIZE;
    }

    private void installControls()
    {
        if (controlsInstalled) return;
        controlsInstalled = true;
        controlsBuilt = 0;
        int slots = Math.min(PAGE_SIZE, guides.size());
        for (int i = 0; i < slots; i++)
        {
            int slot = i;
            Button button = addRenderableWidget(Button.builder(Component.empty(),
                            b -> openSlot(slot))
                    .bounds(panelX + (PANEL_WIDTH - ROW_WIDTH) / 2,
                            panelY + CONTENT_TOP + i * ROW_STEP, ROW_WIDTH, ROW_HEIGHT).build());
            slotButtons[i] = button;
            controlsBuilt++;
        }
        int footerY = panelY + PANEL_HEIGHT - 30;
        if (pageCount() > 1)
        {
            previousButton = addRenderableWidget(Button.builder(
                            Component.translatable("chemical.guide.prev"), b -> changePage(-1))
                    .bounds(panelX + 12, footerY, 60, ROW_HEIGHT).build());
            controlsBuilt++;
            nextButton = addRenderableWidget(Button.builder(
                            Component.translatable("chemical.guide.next"), b -> changePage(1))
                    .bounds(panelX + PANEL_WIDTH - 72, footerY, 60, ROW_HEIGHT).build());
            controlsBuilt++;
        }
        addRenderableWidget(Button.builder(Component.translatable("chemical.guide.close"), b -> onClose())
                .bounds(panelX + (PANEL_WIDTH - 80) / 2, footerY, 80, ROW_HEIGHT).build());
        controlsBuilt++;
        updateSlots();
    }

    private void updateSlots()
    {
        int slots = Math.min(PAGE_SIZE, guides.size());
        for (int i = 0; i < slots; i++)
        {
            int index = page * PAGE_SIZE + i;
            Button button = slotButtons[i];
            if (button == null) continue;
            boolean present = index < guides.size();
            button.active = present;
            button.visible = present;
            button.setMessage(present ? Component.translatable(guides.get(index).titleKey())
                    : Component.empty());
        }
        if (previousButton != null) previousButton.active = page > 0;
        if (nextButton != null) nextButton.active = page + 1 < pageCount();
    }

    void changePage(int delta)
    {
        int next = Math.max(0, Math.min(pageCount() - 1, page + delta));
        if (next == page) return;
        page = next;
        updateSlots();
    }

    private void openSlot(int slot)
    {
        int index = page * PAGE_SIZE + slot;
        if (index < 0 || index >= guides.size()) return;
        ContentPackGuide guide = guides.get(index);
        if (!GuideLauncher.availableGuides().contains(guide))
        {
            // The guide was disabled/removed while the picker was open; choose
            // again from the current runtime instead of opening stale content.
            GuideLauncher.open();
            return;
        }
        Minecraft.getInstance().setScreen(new ContentGuideScreen(guide));
    }

    @Override
    public void tick()
    {
        super.tick();
        // P3a: keep the picker in sync with guide.enabled / disabled_guides /
        // content reloads; a changed list re-enters the state chooser.
        List<ContentPackGuide> current;
        try
        {
            current = GuideLauncher.availableGuides();
        }
        catch (RuntimeException e)
        {
            current = List.of();
        }
        if (!current.equals(guides)) GuideLauncher.open();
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
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
