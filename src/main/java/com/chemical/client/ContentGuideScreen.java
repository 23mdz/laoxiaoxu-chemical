package com.chemical.client;

import com.chemical.content.ContentPackGuide;
import com.chemical.core.guide.GuideClientSession;
import com.chemical.core.guide.GuideIntent;
import com.chemical.core.guide.GuideProgressEntry;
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
 * with previous/next/close. Previous/next also cross chapter boundaries.</p>
 *
 * <p>P2b (ADR-001 D6): progress comes from the server snapshot when the guide
 * channel is active; navigation/closing send actions and the mirror is updated
 * only by the server ack (a conflict follows the authoritative page). When the
 * peer has no guide channel — or the server explicitly reports the legacy
 * guide system — the client-local {@link GuideProgressStore} remains the
 * active store exactly as in P2a: opening restores the saved page, page turns
 * and closing save it, and reaching the last page marks the guide completed.
 * Pending/mismatched/unavailable server states are read-only; they never fall
 * back to the local file. Progress never locks content, never forces a tutorial
 * and never gates gameplay. A missing or damaged progress file is ignored so
 * the guide always opens. Closing is the vanilla "back to the game" behaviour
 * and the caller falls back to the legacy {@link GuideScreen} only when no
 * usable guide is installed.</p>
 *
 * <p>All labels come from the guide's translation keys plus the existing
 * {@code chemical.guide.page/prev/next/close} keys; this screen is headless
 * constructible for {@link #buildControlsForTest()}.</p>
 */
public final class ContentGuideScreen extends Screen
{
    private static final int PANEL_WIDTH = 408;
    private static final int PANEL_HEIGHT = 242;
    private static final int CONTENT_TOP = 28;
    private static final int CHAPTER_X = 8;
    private static final int CHAPTER_WIDTH = 168;
    private static final int CHAPTER_HEIGHT = 18;
    private static final int CHAPTER_STEP = 20;
    private static final int PAGE_X = 184;
    private static final int PAGE_WIDTH = 216;
    private static final int PAGE_HEIGHT = 178;
    private static final int FOOTER_TOP = 214;
    private static final int FOOTER_WIDTH = 56;
    private static final int FOOTER_HEIGHT = 18;
    private static final int LINE_HEIGHT = 10;

    private final GuideBookView view;
    private GuideProgressStore progressStore;
    /** Set when a reload/disable makes this open screen stale; suppress its final save. */
    private boolean progressWritesSuppressed;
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

    static int chapterXForTest()
    {
        return CHAPTER_X;
    }

    static int chapterWidthForTest()
    {
        return CHAPTER_WIDTH;
    }

    static int pageXForTest()
    {
        return PAGE_X;
    }

    static int pageWidthForTest()
    {
        return PAGE_WIDTH;
    }

    static int panelWidthForTest()
    {
        return PANEL_WIDTH;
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
        syncServerPage();
        view.selectChapter(index);
        saveCurrentProgress(false);
        updateControls();
    }

    void turnPage(int delta)
    {
        syncServerPage();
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
            GuideClientSession.Mode mode = GuideClientSync.progressMode();
            if (mode == GuideClientSession.Mode.SERVER)
            {
                if (GuideClientSync.isServerProgress(view.guide()))
                {
                    view.selectFlatPage(GuideClientSync.entry(
                            view.guideId(), view.guideVersion()).lastPage());
                    GuideClientSync.clearServerPageRefresh(view.guideId(), view.guideVersion());
                }
                return;
            }
            if (mode == GuideClientSession.Mode.PENDING
                    || mode == GuideClientSession.Mode.MISMATCH
                    || mode == GuideClientSession.Mode.UNAVAILABLE)
                return; // read-only defaults; local file is not the authority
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
        if (progressWritesSuppressed) return;
        if (GuideClientSync.progressMode() == GuideClientSession.Mode.SERVER)
        {
            sendServerProgress(closing);
            return;
        }
        if (GuideClientSync.progressMode() != GuideClientSession.Mode.LOCAL
                && GuideClientSync.progressMode() != GuideClientSession.Mode.LEGACY)
            return; // pending/mismatch/unavailable: never write the local file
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

    /**
     * P2b server mode: derive the player's intent from the current page and
     * send one action. The stored/mirrored progress changes only when the
     * server ack arrives. Page and flags follow the action contract, so the
     * server can validate them without trusting arbitrary client state.
     */
    private void sendServerProgress(boolean closing)
    {
        try
        {
            String guideId = view.guideId();
            int guideVersion = view.guideVersion();
            if (!GuideClientSync.isServerProgress(view.guide())) return;
            GuideProgressEntry current = GuideClientSync.entry(guideId, guideVersion);
            GuideIntent.Plan plan = GuideIntent.plan(
                    current, view.flatPageIndex(), view.totalPages(), closing);
            if (!plan.changed()) return;
            GuideClientSync.requestAction(guideId, guideVersion, plan.action(),
                    plan.lastPage(), plan.completed(), plan.skipped());
        }
        catch (RuntimeException e)
        {
            // server progress is an optional convenience; it must never block
            // navigation or closing the screen
        }
    }

    /**
     * Applies a server page refresh caused by a conflict or a login/reload
     * snapshot. The authoritative page wins; the player's next interaction
     * uses the fresh revision from the mirror.
     */
    private void syncServerPage()
    {
        if (!progressRestored
                || GuideClientSync.progressMode() != GuideClientSession.Mode.SERVER
                || !GuideClientSync.isServerProgress(view.guide()))
            return;
        int page = GuideClientSync.takeServerPageRefresh(view.guideId(), view.guideVersion());
        if (page < 0) return;
        view.selectFlatPage(page);
        updateControls();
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
    public void tick()
    {
        super.tick();
        // P3a: guide.enabled=false / disabled_guides / a reload can remove the
        // current guide while this screen is open. Leave the screen through the
        // same state chooser instead of keeping a stale guide interactive.
        boolean available;
        try
        {
            available = GuideLauncher.availableGuides().contains(view.guide());
        }
        catch (RuntimeException e)
        {
            available = false;
        }
        if (!available)
        {
            // The screen is being left because its guide is no longer enabled;
            // removed() must not save progress for stale content.
            progressWritesSuppressed = true;
            GuideLauncher.open();
            return;
        }
        syncServerPage();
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
        syncServerPage();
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
