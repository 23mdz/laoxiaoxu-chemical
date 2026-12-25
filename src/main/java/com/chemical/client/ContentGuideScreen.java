package com.chemical.client;

import com.chemical.content.ContentPackGuide;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimal client-only, read-only guide screen backed by one schema 4
 * {@link ContentPackGuide}.
 *
 * <p>Layout: chapter buttons in the left column, one page panel showing the
 * chapter title, page title, page number and wrapped text lines, and a footer
 * with previous/next/close. Previous/next also cross chapter boundaries. The
 * screen keeps a client-local progress entry per guide id/version in
 * {@link GuideProgressStore} (last flat page, whether the last page was
 * reached, whether the guide was closed before that): opening restores the
 * saved page, page turns and closing save it, and reaching the last page marks
 * the guide completed. Progress never locks content, never forces a tutorial
 * and sends no packet; a missing or damaged progress file is ignored so the
 * guide always opens. Closing is the vanilla "back to the game" behaviour and
 * the caller falls back to the legacy {@link GuideScreen} when no usable guide
 * is installed.</p>
 *
 * <p>All labels come from the guide's translation keys plus the existing
 * {@code chemical.guide.page/prev/next/close} keys; this screen is headless
 * constructible for {@link #buildControlsForTest()}.</p>
 */
public final class ContentGuideScreen extends Screen
{
    private static final int PANEL_WIDTH = 360;
    private static final int PANEL_HEIGHT = 242;
    private static final int CONTENT_TOP = 28;
    private static final int CHAPTER_X = 8;
    private static final int CHAPTER_WIDTH = 120;
    private static final int CHAPTER_HEIGHT = 18;
    private static final int CHAPTER_STEP = 20;
    private static final int PAGE_X = 136;
    private static final int PAGE_WIDTH = 216;
    private static final int PAGE_HEIGHT = 178;
    private static final int FOOTER_TOP = 214;
    private static final int FOOTER_WIDTH = 56;
    private static final int FOOTER_HEIGHT = 18;
    private static final int LINE_HEIGHT = 10;

    private final GuideBookView view;
    private GuideProgressStore progressStore;
    private boolean progressRestored;
    private boolean closeProgressSaved;
    private int panelX;
    private int panelY;
    private int controlsBuilt;
    private boolean controlsInstalled;
    private final List<Button> chapterButtons = new ArrayList<>();
    private Button previousButton;
    private Button nextButton;

    public ContentGuideScreen(ContentPackGuide guide)
    {
        this(guide, null);
    }

    ContentGuideScreen(ContentPackGuide guide, GuideProgressStore progressStore)
    {
        super(title(guide));
        this.view = new GuideBookView(guide);
        this.progressStore = progressStore;
    }

    private static Component title(ContentPackGuide guide)
    {
        if (guide == null) throw new IllegalArgumentException("guide is required");
        return Component.translatable(guide.titleKey());
    }

    // ------------------------------------------------------------- test hooks

    /** Client render self-test: builds the widgets without a running level. */
    public int buildControlsForTest()
    {
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        controlsInstalled = false;
        chapterButtons.clear();
        installControls();
        return controlsBuilt;
    }

    int chapterCountForTest()
    {
        return view.chapterCount();
    }

    int pageCountForTest(int chapter)
    {
        return view.pageCount(chapter);
    }

    String currentPageTitleKeyForTest()
    {
        return view.currentPageTitleKey();
    }

    List<String> currentLineKeysForTest()
    {
        return view.currentLineKeys();
    }

    // ------------------------------------------------------------- layout

    @Override
    protected void init()
    {
        super.init();
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        controlsInstalled = false;
        chapterButtons.clear();
        restoreProgress();
        installControls();
    }

    private void installControls()
    {
        if (controlsInstalled) return;
        controlsInstalled = true;
        controlsBuilt = 0;
        int chapterY = panelY + CONTENT_TOP;
        for (int i = 0; i < view.chapterCount(); i++)
        {
            int index = i;
            Button button = addRenderableWidget(Button.builder(
                            Component.translatable(view.chapterTitleKey(i)),
                            b -> selectChapter(index))
                    .bounds(panelX + CHAPTER_X, chapterY + i * CHAPTER_STEP,
                            CHAPTER_WIDTH, CHAPTER_HEIGHT).build());
            chapterButtons.add(button);
            controlsBuilt++;
        }

        int footerY = panelY + FOOTER_TOP;
        previousButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.prev"), b -> turnPage(-1))
                .bounds(panelX + 8, footerY, FOOTER_WIDTH, FOOTER_HEIGHT).build());
        controlsBuilt++;
        nextButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.next"), b -> turnPage(1))
                .bounds(panelX + 68, footerY, FOOTER_WIDTH, FOOTER_HEIGHT).build());
        controlsBuilt++;
        addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.close"), b -> onClose())
                .bounds(panelX + PANEL_WIDTH - 68, footerY, 60, FOOTER_HEIGHT).build());
        controlsBuilt++;
        updateControls();
    }

    void selectChapter(int index)
    {
        view.selectChapter(index);
        saveCurrentProgress(false);
        updateControls();
    }

    void turnPage(int delta)
    {
        if (delta < 0) view.previousPage();
        else view.nextPage();
        saveCurrentProgress(false);
        updateControls();
    }

    private void updateControls()
    {
        for (int i = 0; i < chapterButtons.size(); i++)
        {
            Button button = chapterButtons.get(i);
            button.active = view.chapterIndex() != i;
            Component label = Component.translatable(view.chapterTitleKey(i));
            button.setMessage(view.chapterIndex() == i ? Component.literal("> ").append(label) : label);
        }
        if (previousButton != null) previousButton.active = view.hasPreviousPage();
        if (nextButton != null) nextButton.active = view.hasNextPage();
    }

    // ------------------------------------------------------------- progress

    /**
     * Restores the saved page once per screen instance. A stale, missing or
     * damaged progress file only yields the default page; it never blocks
     * opening the guide.
     */
    void restoreProgress()
    {
        if (progressRestored) return;
        progressRestored = true;
        try
        {
            if (progressStore == null) progressStore = GuideProgressStore.loadDefault();
            GuideProgressStore.Entry saved =
                    progressStore.entry(view.guideId(), view.guideVersion());
            view.selectFlatPage(saved.lastPage());
            saveCurrentProgress(false);
        }
        catch (RuntimeException e)
        {
            // progress is an optional convenience; it must never block the guide
        }
    }

    /**
     * Saves the current page. Reaching the last page marks the guide completed
     * (a sticky flag that clears a previous skip); closing before that page
     * marks it skipped. That close/read-to-end signal is the skip state because
     * the screen deliberately adds no new button or translation key.
     */
    private void saveCurrentProgress(boolean closing)
    {
        if (progressStore == null) return;
        try
        {
            String guideId = view.guideId();
            int guideVersion = view.guideVersion();
            GuideProgressStore.Entry saved = progressStore.entry(guideId, guideVersion);
            boolean completed = saved.completed() || !view.hasNextPage();
            boolean skipped = !completed && (saved.skipped() || closing);
            GuideProgressStore.Entry next = new GuideProgressStore.Entry(
                    view.flatPageIndex(), completed, skipped);
            if (!next.equals(saved)) progressStore.put(guideId, guideVersion, next);
        }
        catch (RuntimeException e)
        {
            // progress is an optional convenience; it must never block navigation
        }
    }

    /** Saves the closing (skip) signal once, from both close paths. */
    void closeProgress()
    {
        if (closeProgressSaved) return;
        closeProgressSaved = true;
        saveCurrentProgress(true);
    }

    @Override
    public void onClose()
    {
        closeProgress();
        super.onClose();
    }

    @Override
    public void removed()
    {
        closeProgress();
        super.removed();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers)
    {
        if (keyCode == GLFW.GLFW_KEY_LEFT)
        {
            turnPage(-1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_RIGHT)
        {
            turnPage(1);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ------------------------------------------------------------- render

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        renderBackground(graphics);
        drawPanel(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawPanel(GuiGraphics graphics)
    {
        int x = panelX;
        int y = panelY;
        graphics.fill(x, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xF0181E28);
        graphics.fill(x, y, x + PANEL_WIDTH, y + 1, 0xFF2F4157);
        graphics.fill(x, y + PANEL_HEIGHT - 1, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.fill(x, y, x + 1, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.fill(x + PANEL_WIDTH - 1, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.drawString(font, Component.translatable(view.titleKey()),
                x + 10, y + 8, 0xFFF0F4FF, false);
        graphics.fill(x + 8, y + 20, x + PANEL_WIDTH - 8, y + 21, 0xFF334155);

        graphics.fill(x + CHAPTER_X, y + CONTENT_TOP, x + CHAPTER_X + CHAPTER_WIDTH,
                y + CONTENT_TOP + PAGE_HEIGHT, 0xFF10151D);
        graphics.fill(x + CHAPTER_X, y + CONTENT_TOP, x + CHAPTER_X + CHAPTER_WIDTH,
                y + CONTENT_TOP + 1, 0xFF2C3A4E);

        int pageX = x + PAGE_X;
        int pageY = y + CONTENT_TOP;
        graphics.fill(pageX, pageY, pageX + PAGE_WIDTH, pageY + PAGE_HEIGHT, 0xFF10151D);
        graphics.fill(pageX, pageY, pageX + PAGE_WIDTH, pageY + 1, 0xFF2C3A4E);
        graphics.drawString(font, Component.translatable(view.currentChapterTitleKey()),
                pageX + 4, pageY + 4, 0xFFF5D04E, false);
        graphics.drawString(font, Component.translatable(view.currentPageTitleKey()),
                pageX + 4, pageY + 16, 0xFFD4DAE4, false);
        graphics.drawString(font, Component.translatable("chemical.guide.page",
                        view.pageIndex() + 1, view.pageCount()),
                pageX + 4, pageY + 28, 0xFFA0B0C8, false);

        int textY = pageY + 42;
        int limitY = pageY + PAGE_HEIGHT - 10;
        int textWidth = PAGE_WIDTH - 8;
        for (String lineKey : view.currentLineKeys())
        {
            if (textY > limitY) break;
            List<FormattedCharSequence> wrapped = font.split(
                    Component.translatable(lineKey), textWidth);
            for (FormattedCharSequence part : wrapped)
            {
                if (textY > limitY) break;
                graphics.drawString(font, part, pageX + 4, textY, 0xFFD4DAE4, false);
                textY += LINE_HEIGHT;
            }
            textY += 2;
        }
    }
}
