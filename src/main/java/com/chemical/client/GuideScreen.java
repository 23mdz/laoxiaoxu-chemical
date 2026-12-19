package com.chemical.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Ponder-style lab manual (P2-F). Two chapters of short pages: assembling the
 * reactor (mantle + vessel + cooling jacket + thermometer) and reading the
 * reactor screen. Everything here is client-only: no menu, no server packet.
 *
 * <p>The "preview" button spawns a client-side particle hologram of the
 * structure in front of the player (block offsets rotated by the player's
 * facing) and closes the book for 5 seconds so the hologram is visible. The
 * guide is deliberately dependency-free: no Create/Ponder classes.</p>
 *
 * <p>P7-ANIM: a sixth left-column button under chapter 5 opens
 * {@link PonderScreen}, the client-only 2D step animation. That entry adds one
 * control (11 -> 12) without changing the five chapters or 18 text pages.</p>
 */
public final class GuideScreen extends Screen
{
    /** Top of the two content panels, relative to the panel. */
    private static final int CONTENT_TOP = 26;
    /** Height of the two content panels (kept at the old 156 px). */
    private static final int CONTENT_HEIGHT = 156;
    /**
     * P7-ANIM: the Ponder animation entry is the sixth row of the left column,
     * directly under the chapter 5 button (182..200), so the footer moves one
     * row down. Controls grow 11 -> 12; chapters/pages stay 5/18.
     */
    private static final int PONDER_TOP = CONTENT_TOP + CONTENT_HEIGHT + 18; // 200
    /** Top of the footer button row, relative to the panel. */
    private static final int FOOTER_TOP = PONDER_TOP + 22; // 222
    private static final int GLOSSARY_HINT_HEIGHT = 14;
    /**
     * V5.2c: the glossary strip starts under the footer row (2 px gap). V3.3
     * drew it at the bottom of the content panels (top 182), which is exactly
     * where V5.2b added the chapter 5 button (182..200), so 14 of the button's
     * 18 rows were covered by the strip.
     */
    private static final int GLOSSARY_HINT_TOP = FOOTER_TOP + 18 + 2; // 242
    /** 262 = strip bottom 256 + a 6 px bottom margin. */
    private static final int PANEL_HEIGHT = GLOSSARY_HINT_TOP + GLOSSARY_HINT_HEIGHT + 6;
    // V9-a.1: the reference chapter gains two multiblock pages (5.4, 5.5);
    // chapters and controls stay unchanged (5 chapters, 12 controls).
    private static final int[] PAGES_PER_CHAPTER = {4, 3, 3, 5, 5};
    /**
     * V1-V6 lesson 5 (drugs/infection, the six toxic classes, units/glossary/
     * search): three paragraph pages without a diagram, appended after the
     * apparatus appendix so lessons 1-4 keep their pages.
     */
    private static final int REFERENCE_CHAPTER = 4;

    /** 100 client ticks = 5 s. */
    private static final int HOLOGRAM_TICKS = 100;
    /** Spawn one particle burst every other client tick. */
    private static final int HOLOGRAM_PERIOD = 2;

    private static final int COLOR_MANTLE = 0xE0864A;
    private static final int COLOR_FLASK = 0x5BCFF0;
    private static final int COLOR_JACKET = 0x4A78E0;
    private static final int COLOR_THERMO = 0xF5D04E;
    private static final int COLOR_GREEN = 0x60E080;
    private static final int COLOR_FAULT = 0xE88080;

    private static final String[][] PAGE_TITLE_KEYS = {
            {
                    "chemical.guide.page.1.1.title",
                    "chemical.guide.page.1.2.title",
                    "chemical.guide.page.1.3.title",
                    "chemical.guide.page.1.4.title"
            },
            {
                    "chemical.guide.page.2.1.title",
                    "chemical.guide.page.2.2.title",
                    "chemical.guide.page.2.3.title"
            },
            {
                    "chemical.guide.page.3.1.title",
                    "chemical.guide.page.3.2.title",
                    "chemical.guide.page.3.3.title"
            },
            // P1.10: apparatus family appendix, see design-apparatus-simplification
            {
                    "chemical.guide.page.4.1.title",
                    "chemical.guide.page.4.2.title",
                    "chemical.guide.page.4.3.title",
                    "chemical.guide.page.4.4.title",
                    "chemical.guide.page.4.5.title"
            },
            // V1-V6 player reference: health, hazards, display units and lookup.
            {
                    "chemical.guide.page.5.1.title",
                    "chemical.guide.page.5.2.title",
                    "chemical.guide.page.5.3.title",
                    // V9-a.1: multiblock reactor guide.
                    "chemical.guide.page.5.4.title",
                    "chemical.guide.page.5.5.title"
            }
    };

    private static final String[][] PAGE_SHORT_KEYS = {
            {
                    "chemical.guide.short.1.1",
                    "chemical.guide.short.1.2",
                    "chemical.guide.short.1.3",
                    "chemical.guide.short.1.4"
            },
            {
                    "chemical.guide.short.2.1",
                    "chemical.guide.short.2.2",
                    "chemical.guide.short.2.3"
            },
            {
                    "chemical.guide.short.3.1",
                    "chemical.guide.short.3.2",
                    "chemical.guide.short.3.3"
            },
            {
                    "chemical.guide.short.4.1",
                    "chemical.guide.short.4.2",
                    "chemical.guide.short.4.3",
                    "chemical.guide.short.4.4",
                    "chemical.guide.short.4.5"
            },
            {
                    "chemical.guide.short.5.1",
                    "chemical.guide.short.5.2",
                    "chemical.guide.short.5.3",
                    "chemical.guide.short.5.4",
                    "chemical.guide.short.5.5"
            }
    };

    private static final String[][][] PAGE_LINE_KEYS = {
            {
                    {
                            "chemical.guide.page.1.1.line.1",
                            "chemical.guide.page.1.1.line.2",
                            "chemical.guide.page.1.1.line.3",
                            "chemical.guide.page.1.1.line.4"
                    },
                    {
                            "chemical.guide.page.1.2.line.1",
                            "chemical.guide.page.1.2.line.2",
                            "chemical.guide.page.1.2.line.3",
                            "chemical.guide.page.1.2.line.4"
                    },
                    {
                            "chemical.guide.page.1.3.line.1",
                            "chemical.guide.page.1.3.line.2",
                            "chemical.guide.page.1.3.line.3",
                            "chemical.guide.page.1.3.line.4"
                    },
                    {
                            "chemical.guide.page.1.4.line.1",
                            "chemical.guide.page.1.4.line.2",
                            "chemical.guide.page.1.4.line.3",
                            "chemical.guide.page.1.4.line.4"
                    }
            },
            {
                    {
                            "chemical.guide.page.2.1.line.1",
                            "chemical.guide.page.2.1.line.2",
                            "chemical.guide.page.2.1.line.3",
                            "chemical.guide.page.2.1.line.4"
                    },
                    {
                            "chemical.guide.page.2.2.line.1",
                            "chemical.guide.page.2.2.line.2",
                            "chemical.guide.page.2.2.line.3",
                            "chemical.guide.page.2.2.line.4"
                    },
                    {
                            "chemical.guide.page.2.3.line.1",
                            "chemical.guide.page.2.3.line.2",
                            "chemical.guide.page.2.3.line.3",
                            "chemical.guide.page.2.3.line.4"
                    }
            },
            {
                    {
                            "chemical.guide.page.3.1.line.1",
                            "chemical.guide.page.3.1.line.2",
                            "chemical.guide.page.3.1.line.3",
                            "chemical.guide.page.3.1.line.4"
                    },
                    {
                            "chemical.guide.page.3.2.line.1",
                            "chemical.guide.page.3.2.line.2",
                            "chemical.guide.page.3.2.line.3",
                            "chemical.guide.page.3.2.line.4"
                    },
                    {
                            "chemical.guide.page.3.3.line.1",
                            "chemical.guide.page.3.3.line.2",
                            "chemical.guide.page.3.3.line.3",
                            "chemical.guide.page.3.3.line.4"
                    }
            },
            // P1.10: the 36 apparatus families (29 glassware + 7 machines), two
            // names per line so all of them fit without scrolling.
            {
                    {
                            "chemical.guide.page.4.1.line.1",
                            "chemical.guide.page.4.1.line.2",
                            "chemical.guide.page.4.1.line.3",
                            "chemical.guide.page.4.1.line.4"
                    },
                    {
                            "chemical.guide.page.4.2.line.1",
                            "chemical.guide.page.4.2.line.2",
                            "chemical.guide.page.4.2.line.3",
                            "chemical.guide.page.4.2.line.4"
                    },
                    {
                            "chemical.guide.page.4.3.line.1",
                            "chemical.guide.page.4.3.line.2",
                            "chemical.guide.page.4.3.line.3",
                            "chemical.guide.page.4.3.line.4"
                    },
                    {
                            "chemical.guide.page.4.4.line.1",
                            "chemical.guide.page.4.4.line.2",
                            "chemical.guide.page.4.4.line.3",
                            "chemical.guide.page.4.4.line.4"
                    },
                    {
                            "chemical.guide.page.4.5.line.1",
                            "chemical.guide.page.4.5.line.2",
                            "chemical.guide.page.4.5.line.3",
                            "chemical.guide.page.4.5.line.4"
                    }
            },
            // V1-V6 lesson 5: one sentence per key; drawPage wraps these over
            // the full content panel instead of drawing a diagram.
            {
                    {
                            "chemical.guide.page.5.1.line.1",
                            "chemical.guide.page.5.1.line.2"
                    },
                    {
                            "chemical.guide.page.5.2.line.1",
                            "chemical.guide.page.5.2.line.2"
                    },
                    {
                            "chemical.guide.page.5.3.line.1",
                            "chemical.guide.page.5.3.line.2"
                    },
                    {
                            "chemical.guide.page.5.4.line.1",
                            "chemical.guide.page.5.4.line.2"
                    },
                    {
                            "chemical.guide.page.5.5.line.1",
                            "chemical.guide.page.5.5.line.2"
                    }
            }
    };

    /**
     * Optional "Details" lines shown by the advanced toggle. Only lesson 3 fills
     * its row; lessons 1-2 keep {@code null} and never read this array.
     */
    private static final String[][][] PAGE_ADVANCED_KEYS = new String[3][3][4];

    static
    {
        PAGE_ADVANCED_KEYS[2][0] = new String[]{
                "chemical.guide.page.3.1.adv.1",
                "chemical.guide.page.3.1.adv.2",
                "chemical.guide.page.3.1.adv.3",
                "chemical.guide.page.3.1.adv.4"
        };
        PAGE_ADVANCED_KEYS[2][1] = new String[]{
                "chemical.guide.page.3.2.adv.1",
                "chemical.guide.page.3.2.adv.2",
                "chemical.guide.page.3.2.adv.3",
                "chemical.guide.page.3.2.adv.4"
        };
        PAGE_ADVANCED_KEYS[2][2] = new String[]{
                "chemical.guide.page.3.3.adv.1",
                "chemical.guide.page.3.3.adv.2",
                "chemical.guide.page.3.3.adv.3",
                "chemical.guide.page.3.3.adv.4"
        };
    }

    // ------------------------------------------------------------------ state

    private int chapter;
    private int page;
    private int panelX;
    private int panelY;
    private int controlsBuilt;
    private boolean controlsInstalled;
    private boolean showAdvanced;
    /**
     * V21.1: resolved chapter/page geometry. Defaults to the pre-V21.1 fixed
     * layout (320 px panel, 92 px column) for headless construction; {@link #init()}
     * widens the column to the longest translated label once the font exists.
     */
    private int panelWidth = GuideChapterLayout.legacyLayout().panelWidth();
    private int leftColumnWidth = GuideChapterLayout.legacyLayout().columnWidth();
    private int pagePanelX = GuideChapterLayout.legacyLayout().pagePanelX();

    private Button chapterA;
    private Button chapterB;
    private Button chapterC;
    private Button chapterD;
    private Button chapterE;
    private Button advancedToggle;
    private Button previousButton;
    private Button nextButton;
    private Button previewButton;
    private Button closeButton;
    private Button routesButton;
    private Button ponderButton;

    private static Hologram activeHologram;
    private static boolean tickerInstalled;

    public GuideScreen()
    {
        super(Component.translatable("chemical.lab_manual.title"));
    }

    // ------------------------------------------------------------- open/hooks

    /** Opens the guide from the client branch of {@code LabManualItem.use}. */
    public static void open()
    {
        Minecraft.getInstance().setScreen(new GuideScreen());
    }

    /**
     * Installs the client tick hook that keeps the preview hologram emitting
     * particles. Called once from {@code ChemicalMod.clientSetup}.
     *
     * <p>P3.8-2: this is the single client-setup call the mod already has, so the
     * toggleable flow-topology overlay ({@link TopologyOverlay}) installs its
     * tick/key/HUD hooks here as well; both installs are idempotent.</p>
     */
    public static void installHologramTicker()
    {
        TopologyOverlay.install();
        // V3.3: the client command dispatcher needs a setup-time listener; the
        // guide setup is already the single client-setup call for this screen.
        GlossaryClient.install();
        if (tickerInstalled) return;
        tickerInstalled = true;
        MinecraftForge.EVENT_BUS.addListener(GuideScreen::onClientTick);
    }

    private static void onClientTick(TickEvent.ClientTickEvent event)
    {
        if (event.phase != TickEvent.Phase.END) return;
        Hologram hologram = activeHologram;
        if (hologram == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null || minecraft.level != hologram.level)
        {
            activeHologram = null;
            return;
        }
        long now = minecraft.level.getGameTime();
        if (now >= hologram.endTick)
        {
            activeHologram = null;
            return;
        }
        // Pausing a single-player world freezes gameTime; do not spam particles.
        if (now == hologram.lastSpawnTick) return;
        hologram.lastSpawnTick = now;
        if (now % HOLOGRAM_PERIOD != 0) return;
        spawnHologram(minecraft.level, hologram);
    }

    // ------------------------------------------------------------- layout/init

    @Override
    protected void init()
    {
        super.init();
        applyLanguageLayout();
        panelX = (width - panelWidth) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        controlsInstalled = false;
        installControls();
    }

    /**
     * V21.1: size the chapter column from the longest translated chapter/Ponder
     * label (including the active {@code "> "} prefix), so English and the other
     * nine languages no longer scroll/clip inside the legacy 84 px buttons. The
     * page panel keeps its 206 px width; the whole panel widens instead.
     */
    private void applyLanguageLayout()
    {
        GuideChapterLayout.Layout layout = GuideChapterLayout.legacyLayout();
        if (font != null)
        {
            List<String> labels = new ArrayList<>();
            for (int i = 0; i < PAGES_PER_CHAPTER.length; i++)
                labels.add("> " + Component.translatable(
                        "chemical.guide.chapter." + (i + 1)).getString());
            labels.add(Component.translatable("chemical.guide.ponder").getString());
            layout = GuideChapterLayout.layout(labels, s -> font.width(s));
        }
        leftColumnWidth = layout.columnWidth();
        pagePanelX = layout.pagePanelX();
        panelWidth = layout.panelWidth();
    }

    private void installControls()
    {
        if (controlsInstalled) return;
        controlsInstalled = true;
        controlsBuilt = 0;
        int chapterWidth = leftColumnWidth - GuideChapterLayout.BUTTON_WIDTH_INSET;
        // V21.1: title-row and footer buttons are anchored to the panel's right
        // edge, so a wider chapter column moves them instead of leaving them at
        // the legacy 320 px coordinates.
        int rightX = panelX + panelWidth - 98;
        int rightPrevX = panelX + panelWidth - 192;

        chapterA = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.chapter.1"), b -> selectChapter(0))
                .bounds(panelX + 10, panelY + 30, chapterWidth, 18).build());
        controlsBuilt++;

        chapterB = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.chapter.2"), b -> selectChapter(1))
                .bounds(panelX + 10, panelY + 52, chapterWidth, 18).build());
        controlsBuilt++;

        // P1.10: the apparatus chapter button sits below the page list, so the
        // page list keeps its 11 px rows and the hint is dropped in a four-chapter
        // guide (there is no room left in the 92 px wide left panel).
        chapterC = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.chapter.3"), b -> selectChapter(2))
                .bounds(panelX + 10, panelY + 146, chapterWidth, 18).build());
        controlsBuilt++;

        // P1.10: lesson 4 (the 36 apparatus families) keeps its slot; the V1-V6
        // reference lesson 5 button fills the gap between the page list panel
        // and the footer row, so lessons 1-4 keep their positions.
        chapterD = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.chapter.4"), b -> selectChapter(3))
                .bounds(panelX + 10, panelY + 164, chapterWidth, 18).build());
        controlsBuilt++;

        chapterE = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.chapter.5"), b -> selectChapter(4))
                .bounds(panelX + 10, panelY + CONTENT_TOP + CONTENT_HEIGHT, chapterWidth, 18).build());
        controlsBuilt++;

        // P7-ANIM: the animated three-chapter tour is an additive entry after
        // the five text lessons; it opens a separate client-only screen.
        ponderButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.ponder"), b -> PonderScreen.open())
                .bounds(panelX + 10, panelY + PONDER_TOP, chapterWidth, 18).build());
        controlsBuilt++;

        int footerY = panelY + FOOTER_TOP;
        previousButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.prev"), b -> turnPage(-1))
                .bounds(panelX + 8, footerY, 56, 18).build());
        controlsBuilt++;

        nextButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.next"), b -> turnPage(1))
                .bounds(panelX + 68, footerY, 56, 18).build());
        controlsBuilt++;

        previewButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.preview"), b -> previewHologram())
                .bounds(rightPrevX, footerY, 90, 18).build());
        controlsBuilt++;

        closeButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.close"), b -> onClose())
                .bounds(rightX, footerY, 90, 18).build());
        controlsBuilt++;

        // P3.6-4: the route browser is reachable from the manual; chapters 1-2
        // stay unchanged, this is an additive entry point placed in the title row
        routesButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.routes"), b -> RouteScreen.open())
                .bounds(rightX, panelY + 3, 90, 16).build());
        controlsBuilt++;

        // P3.8: "Details" toggle for the advanced lines of lesson 3 only
        advancedToggle = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.advanced"), b -> toggleAdvanced())
                .bounds(rightPrevX, panelY + 3, 90, 16).build());
        controlsBuilt++;

        updateControls();
    }

    /** Client render self-test hook: builds the controls without a world. */
    public int buildControlsForTest()
    {
        return buildControlsForTest(null);
    }

    /**
     * V21.1 test hook: applies an explicit chapter layout (computed by
     * {@link GuideChapterLayout}) before building the controls, so headless tests
     * can assert the English/language geometry without a font.
     */
    int buildControlsForTest(GuideChapterLayout.Layout layout)
    {
        if (layout != null)
        {
            leftColumnWidth = layout.columnWidth();
            pagePanelX = layout.pagePanelX();
            panelWidth = layout.panelWidth();
        }
        panelX = (width - panelWidth) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        controlsInstalled = false;
        installControls();
        return controlsBuilt;
    }

    // ------------------------------------------- headless layout probes (V5.2c)

    /** Axis-aligned rectangle in screen coordinates, used by {@code GuideScreenTest}. */
    record Rect(int x, int y, int width, int height)
    {
        int right()
        {
            return x + width;
        }

        int bottom()
        {
            return y + height;
        }
    }

    Rect panelRectForTest()
    {
        return new Rect(panelX, panelY, panelWidth, PANEL_HEIGHT);
    }

    Rect glossaryHintRectForTest()
    {
        return new Rect(panelX + 8, panelY + GLOSSARY_HINT_TOP,
                panelWidth - 16, GLOSSARY_HINT_HEIGHT);
    }

    Rect chapterButtonRectForTest(int index)
    {
        return rectForTest(chapterButton(index));
    }

    Rect footerButtonRectForTest()
    {
        return rectForTest(nextButton);
    }

    Rect ponderButtonRectForTest()
    {
        return rectForTest(ponderButton);
    }

    /** V21.1: left chapter column background rectangle. */
    Rect chapterColumnRectForTest()
    {
        return new Rect(panelX + GuideChapterLayout.COLUMN_LEFT, panelY + CONTENT_TOP,
                leftColumnWidth, CONTENT_HEIGHT);
    }

    /** V21.1: page panel rectangle (width stays 206 px). */
    Rect pagePanelRectForTest()
    {
        return new Rect(panelX + pagePanelX, panelY + CONTENT_TOP,
                GuideChapterLayout.PAGE_WIDTH, CONTENT_HEIGHT);
    }

    Rect routesButtonRectForTest()
    {
        return rectForTest(routesButton);
    }

    Rect advancedButtonRectForTest()
    {
        return rectForTest(advancedToggle);
    }

    Rect previewButtonRectForTest()
    {
        return rectForTest(previewButton);
    }

    Rect closeButtonRectForTest()
    {
        return rectForTest(closeButton);
    }

    boolean isGlossaryHintForTest(double mouseX, double mouseY)
    {
        return isGlossaryHint(mouseX, mouseY);
    }

    Button chapterButtonForTest(int index)
    {
        return chapterButton(index);
    }

    private Button chapterButton(int index)
    {
        return switch (index)
        {
            case 0 -> chapterA;
            case 1 -> chapterB;
            case 2 -> chapterC;
            case 3 -> chapterD;
            case 4 -> chapterE;
            default -> throw new IllegalArgumentException("no chapter button " + index);
        };
    }

    private static Rect rectForTest(Button button)
    {
        return new Rect(button.getX(), button.getY(), button.getWidth(), button.getHeight());
    }

    public int chapterCount()
    {
        return PAGES_PER_CHAPTER.length;
    }

    public int totalPages()
    {
        int total = 0;
        for (int pages : PAGES_PER_CHAPTER) total += pages;
        return total;
    }

    /** Headless probe: page count of one chapter (V9-a.1). */
    int pagesInChapterForTest(int chapterIndex)
    {
        return chapterIndex < 0 || chapterIndex >= PAGES_PER_CHAPTER.length
                ? 0 : PAGES_PER_CHAPTER[chapterIndex];
    }

    private int pagesInChapter()
    {
        return PAGES_PER_CHAPTER[chapter];
    }

    private void selectChapter(int index)
    {
        if (index < 0 || index >= PAGES_PER_CHAPTER.length) return;
        chapter = index;
        page = 0;
        // an open "Details" page is page-local, do not carry it across lessons
        showAdvanced = false;
        updateControls();
    }

    private void toggleAdvanced()
    {
        if (chapter != 2) return;
        showAdvanced = !showAdvanced;
        updateControls();
    }

    private void turnPage(int delta)
    {
        int next = Math.max(0, Math.min(pagesInChapter() - 1, page + delta));
        if (next == page) return;
        page = next;
        updateControls();
    }

    private void updateControls()
    {
        if (chapterA != null)
        {
            chapterA.active = chapter != 0;
            chapterA.setMessage(chapterLabel(0));
        }
        if (chapterB != null)
        {
            chapterB.active = chapter != 1;
            chapterB.setMessage(chapterLabel(1));
        }
        if (chapterC != null)
        {
            chapterC.active = chapter != 2;
            chapterC.setMessage(chapterLabel(2));
        }
        if (chapterD != null)
        {
            chapterD.active = chapter != 3;
            chapterD.setMessage(chapterLabel(3));
        }
        if (chapterE != null)
        {
            chapterE.active = chapter != REFERENCE_CHAPTER;
            chapterE.setMessage(chapterLabel(REFERENCE_CHAPTER));
        }
        if (advancedToggle != null)
        {
            // only lesson 3 has advanced lines, lessons 1-2 keep it greyed out
            advancedToggle.active = chapter == 2;
            advancedToggle.setMessage(Component.translatable(
                    showAdvanced ? "chemical.guide.basic" : "chemical.guide.advanced"));
        }
        if (previousButton != null) previousButton.active = page > 0;
        if (nextButton != null) nextButton.active = page < pagesInChapter() - 1;
    }

    private Component chapterLabel(int index)
    {
        Component label = Component.translatable("chemical.guide.chapter." + (index + 1));
        return chapter == index ? Component.literal("> ").append(label) : label;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers)
    {
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT)
        {
            turnPage(-1);
            return true;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT)
        {
            turnPage(1);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ---------------------------------------------------------------- render

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        renderBackground(graphics);
        drawPanel(graphics, mouseX, mouseY);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawPanel(GuiGraphics graphics, int mouseX, int mouseY)
    {
        int x = panelX;
        int y = panelY;
        graphics.fill(x, y, x + panelWidth, y + PANEL_HEIGHT, 0xF0181E28);
        graphics.fill(x, y, x + panelWidth, y + 1, 0xFF2F4157);
        graphics.fill(x, y + PANEL_HEIGHT - 1, x + panelWidth, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.fill(x, y, x + 1, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.fill(x + panelWidth - 1, y, x + panelWidth, y + PANEL_HEIGHT, 0xFF2F4157);
        graphics.drawString(font, Component.translatable("chemical.lab_manual.title"),
                x + 10, y + 8, 0xFFF0F4FF, false);
        graphics.fill(x + 8, y + 20, x + panelWidth - 8, y + 21, 0xFF334155);

        drawChapterList(graphics, x + 8, y + CONTENT_TOP);
        drawPage(graphics, x + pagePanelX, y + CONTENT_TOP, GuideChapterLayout.PAGE_WIDTH);
        drawGlossaryHint(graphics, mouseX, mouseY);
    }

    /**
     * V3.3 entry point: one clickable strip under the footer buttons that runs
     * the client-local {@code /chemical glossary} command. No widget is added,
     * so the manual keeps its existing controls, chapters and pages.
     */
    private void drawGlossaryHint(GuiGraphics graphics, int mouseX, int mouseY)
    {
        int x = panelX + 8;
        int y = panelY + GLOSSARY_HINT_TOP;
        int width = panelWidth - 16;
        boolean hover = isGlossaryHint(mouseX, mouseY);
        graphics.fill(x, y, x + width, y + GLOSSARY_HINT_HEIGHT, hover ? 0xFF1B2738 : 0xFF121821);
        graphics.fill(x, y, x + width, y + 1, hover ? 0xFF6FA8DC : 0xFF2C3A4E);
        String text = font.plainSubstrByWidth(
                Component.translatable("chemical.guide.glossary.hint").getString(), width - 8);
        graphics.drawString(font, text, x + 4, y + 3, hover ? 0xFFF5D04E : 0xFFA0B0C8, false);
    }

    private boolean isGlossaryHint(double mouseX, double mouseY)
    {
        int x = panelX + 8;
        int y = panelY + GLOSSARY_HINT_TOP;
        return mouseX >= x && mouseX < x + panelWidth - 16
                && mouseY >= y && mouseY < y + GLOSSARY_HINT_HEIGHT;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button)
    {
        if (button == 0 && isGlossaryHint(mouseX, mouseY))
        {
            // Close first: the command prints into chat, which the screen masks.
            onClose();
            GlossaryClient.openGlossary();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void drawChapterList(GuiGraphics graphics, int x, int y)
    {
        int lw = leftColumnWidth;
        int lh = CONTENT_HEIGHT;
        graphics.fill(x, y, x + lw, y + lh, 0xFF10151D);
        graphics.fill(x, y, x + lw, y + 1, 0xFF2C3A4E);

        graphics.drawString(font, Component.translatable("chemical.guide.page",
                        page + 1, pagesInChapter()),
                x + 4, y + 48, 0xFFA0B0C8, false);

        int listY = y + 64;
        int step = 11;
        for (int i = 0; i < pagesInChapter(); i++)
        {
            String title = (i + 1) + ". "
                    + Component.translatable(PAGE_SHORT_KEYS[chapter][i]).getString();
            int color = i == page ? 0xFFF5D04E : 0xFF8899AA;
            graphics.drawString(font, font.plainSubstrByWidth(title, lw - 10),
                    x + 4, listY + i * step, color, false);
        }

        List<FormattedCharSequence> hint =
                font.split(Component.translatable("chemical.guide.hint"), lw - 8);
        // P1.10: the chapter 3/4 buttons occupy the bottom of this panel, so a
        // four-chapter guide has no room for the hint lines.
        int maxHintLines = chapterCount() > 3 ? 0 : 3;
        int hintLines = Math.min(maxHintLines, hint.size());
        for (int i = 0; i < hintLines; i++)
        {
            graphics.drawString(font, hint.get(i),
                    x + 4, y + lh - 12 * (hintLines - i) - 1, 0xFF667788, false);
        }
    }

    private void drawPage(GuiGraphics graphics, int x, int y, int width)
    {
        int height = CONTENT_HEIGHT;
        graphics.fill(x, y, x + width, y + height, 0xFF10151D);
        graphics.fill(x, y, x + width, y + 1, 0xFF2C3A4E);

        graphics.drawString(font, Component.translatable(PAGE_TITLE_KEYS[chapter][page]),
                x + 4, y + 4, 0xFFF5D04E, false);

        // V1-V6 lesson 5: two wrapped sentences fill the page panel and there is
        // no diagram row; lessons 1-4 keep the four-line caption plus art.
        if (chapter == REFERENCE_CHAPTER)
        {
            drawReferenceText(graphics, x, y, width);
            return;
        }

        int lineY = y + 20;
        for (String key : PAGE_LINE_KEYS[chapter][page])
        {
            String text = Component.translatable(key).getString();
            graphics.drawString(font, font.plainSubstrByWidth(text, width - 8),
                    x + 4, lineY, 0xFFD4DAE4, false);
            lineY += 11;
        }

        graphics.fill(x + 2, y + 68, x + width - 2, y + 69, 0xFF2C3A4E);
        int diagramY = y + 72;
        int diagramHeight = height - 76;
        if (chapter == 0)
            drawAssembly(graphics, x + 2, diagramY, width - 4, diagramHeight, page);
        else if (chapter == 1)
            drawReactorMock(graphics, x + 2, diagramY, width - 4, diagramHeight, page);
        else if (chapter == 2)
            drawPonderDiagram(graphics, x + 2, diagramY, width - 4, diagramHeight, page);
        else
            drawApparatusSummary(graphics, x + 2, diagramY, width - 4, diagramHeight);

        if (showAdvanced && chapter == 2)
            drawAdvanced(graphics, x + 2, diagramY, width - 4, diagramHeight);
    }

    /**
     * V1-V6 lesson 5 body: one sentence per lang key, wrapped at the panel width
     * so the reference pages can carry a paragraph instead of short captions.
     */
    private void drawReferenceText(GuiGraphics graphics, int x, int y, int width)
    {
        int textY = y + 20;
        for (String key : PAGE_LINE_KEYS[chapter][page])
        {
            for (FormattedCharSequence part : font.split(
                    Component.translatable(key), width - 8))
            {
                graphics.drawString(font, part, x + 4, textY, 0xFFD4DAE4, false);
                textY += 10;
            }
            textY += 3;
        }
    }

    /**
     * P1.10: lesson 4 summary. The five pages list the 36 family names by
     * category; this panel states the totals and that the old variant names are
     * still the player-facing names of the variants.
     */
    private void drawApparatusSummary(GuiGraphics graphics, int x, int y, int width, int height)
    {
        String count = Component.translatable("chemical.guide.apparatus.count").getString();
        String variants = Component.translatable("chemical.guide.apparatus.variants").getString();
        graphics.drawString(font, font.plainSubstrByWidth(count, width - 8),
                x + 4, y + 10, 0xFFF5D04E, false);
        graphics.drawString(font, font.plainSubstrByWidth(variants, width - 8),
                x + 4, y + 26, 0xFFA0B0C8, false);
    }

    /** Lesson 3 "Details": hides the diagram behind the four advanced lines. */
    private void drawAdvanced(GuiGraphics graphics, int x, int y, int width, int height)
    {
        graphics.fill(x, y, x + width, y + height, 0xF010151D);
        String[] keys = PAGE_ADVANCED_KEYS[chapter][page];
        graphics.drawString(font, Component.translatable("chemical.guide.advanced"),
                x + 4, y + 3, 0xFFF5D04E, false);
        int lineY = y + 16;
        for (String key : keys)
        {
            if (key == null) continue;
            String text = Component.translatable(key).getString();
            graphics.drawString(font, font.plainSubstrByWidth(text, width - 8),
                    x + 4, lineY, 0xFFD4DAE4, false);
            lineY += 11;
        }
    }

    // --------------------------------------------------------- isometric art

    /** Lesson 1: the structure grows one block per page. */
    private void drawAssembly(GuiGraphics graphics, int x, int y, int width, int height, int step)
    {
        int a = 15;
        int blockHeight = 17;
        int cx = x + width / 2 - 8;
        int cy = y + height - 28;

        if (step >= 0)
            drawIsoCube(graphics, cx, cy, a, blockHeight, COLOR_MANTLE, step == 0);
        if (step >= 1)
            drawIsoCube(graphics, cx, cy - blockHeight, a, blockHeight, COLOR_FLASK, step == 1);
        if (step >= 2)
            drawIsoCube(graphics, cx + a, cy - blockHeight + a / 2, a, blockHeight,
                    COLOR_JACKET, step == 2);
        if (step >= 3)
            drawThermometer(graphics, cx, cy - blockHeight - a / 2,
                    COLOR_THERMO, 15, true);

        // assembly progress dots
        for (int i = 0; i < 4; i++)
        {
            int bx = x + width - 48 + i * 11;
            int by = y + 3;
            if (i <= step)
                graphics.fill(bx, by, bx + 7, by + 7, i == step ? 0xFFF5D04E : 0xFF4A90E0);
            else
                graphics.fill(bx, by, bx + 7, by + 1, 0xFF556677);
        }
    }

    /** Draws one isometric cube: light top, dark left, mid right face. */
    private static void drawIsoCube(GuiGraphics graphics, int cx, int cy, int a, int h,
                                    int color, boolean emphasized)
    {
        int top = shade(color, emphasized ? 1.55f : 1.22f);
        int left = shade(color, emphasized ? 1.05f : 0.68f);
        int right = shade(color, emphasized ? 1.30f : 0.92f);
        int edge = emphasized ? 0x60FFFFFF : 0x30FFFFFF;

        // top face: rhombus between L(cx-a,cy), T(cx,cy-a/2), R(cx+a,cy), B(cx,cy+a/2)
        for (int i = 0; i < 2 * a; i++)
        {
            int px = cx - a + i;
            int d = i < a ? i : 2 * a - i;
            int yUpper = cy - d / 2;
            int yLower = cy + d / 2;
            graphics.fill(px, yUpper, px + 1, yLower + 1, top);
            graphics.fill(px, yUpper, px + 1, yUpper + 1, edge);
        }

        // left face: L -> B, extruded down by h
        for (int i = 0; i < a; i++)
        {
            int px = cx - a + i;
            int yTop = cy + i / 2;
            graphics.fill(px, yTop, px + 1, yTop + h, left);
        }

        // right face: B -> R, extruded down by h
        for (int i = 0; i < a; i++)
        {
            int px = cx + i;
            int yTop = cy + (a - i) / 2;
            graphics.fill(px, yTop, px + 1, yTop + h, right);
        }

        // vertical silhouette edges
        graphics.fill(cx - a, cy, cx - a + 1, cy + h, edge);
        graphics.fill(cx + a, cy, cx + a + 1, cy + h, edge);
        graphics.fill(cx, cy + a / 2, cx + 1, cy + a / 2 + h, edge);
    }

    /** Thermometer stem standing on {@code bottomY}, bulb slightly sunk into the vessel neck. */
    private static void drawThermometer(GuiGraphics graphics, int cx, int bottomY,
                                        int color, int height, boolean emphasized)
    {
        int stem = shade(color, emphasized ? 1.7f : 1.25f);
        int topY = bottomY - height;
        graphics.fill(cx - 1, topY, cx + 2, bottomY, 0xFF2A2410);
        graphics.fill(cx, topY, cx + 1, bottomY, stem);
        // bulb at the bottom, sitting in the flask neck
        graphics.fill(cx - 3, bottomY - 2, cx + 4, bottomY + 3, stem);
        graphics.fill(cx - 2, bottomY - 1, cx + 3, bottomY + 2, shade(color, 1.4f));
    }

    /** Lesson 2: a small mock of the reactor read-out with one highlighted row. */
    private void drawReactorMock(GuiGraphics graphics, int x, int y, int width, int height, int focus)
    {
        graphics.fill(x, y, x + width, y + height, 0xFF0B0F16);
        graphics.fill(x, y, x + width, y + 1, 0xFF3A4A60);
        graphics.fill(x, y + height - 1, x + width, y + height, 0xFF3A4A60);

        int px = x + 4;
        int rowWidth = width - 8;
        int row = y + 3;

        mockRow(graphics, px, rowWidth, row,
                Component.translatable("chemical.reactor.temperature",
                        UnitPreferences.formatTemperature(
                                UnitPreferences.kelvinFromCelsius(82.4), 1)),
                focus == 0, 0xFFE8E8F8);
        row += 10;
        mockRow(graphics, px, rowWidth, row,
                Component.translatable("chemical.reactor.dtdt", "+0.021"),
                focus == 0, 0xFFB0D0E0);
        row += 12;

        graphics.drawString(font, Component.translatable("chemical.reactor.rates"),
                px + 1, row, focus == 1 ? 0xFFF5D04E : 0xFFE8E8F8, false);
        row += 10;
        mockRow(graphics, px, rowWidth, row,
                Component.translatable("chemical.guide.mock.main", "0.0031"),
                focus == 1, 0xFFB0B0B8);
        row += 10;
        mockRow(graphics, px, rowWidth, row,
                Component.translatable("chemical.guide.mock.side", "0.0002"),
                focus == 1, 0xFFB0B0B8);
        row += 10;

        graphics.drawString(font, Component.translatable("chemical.guide.progress", "45"),
                px + 1, row, focus == 2 ? 0xFFA0F0B0 : 0xFFC8D0DC, false);
        int barY = row + 7;
        graphics.fill(px + 1, barY, px + rowWidth - 1, barY + 5, 0xFF1A2028);
        graphics.fill(px + 1, barY, px + 1 + (int) ((rowWidth - 2) * 0.45), barY + 5,
                focus == 2 ? 0xFF60E080 : 0xFF40A050);
        row = barY + 7;

        graphics.drawString(font,
                Component.translatable("chemical.reactor.coolant", "20.0", "1.60"),
                px + 1, row, focus == 2 ? 0xFF90C8F0 : 0xFFB0C0D0, false);
    }

    // --------------------------------------------------- lesson 3 diagrams

    /** Lesson 3: one schematic per page (column, PID loop, diagnostics). */
    private void drawPonderDiagram(GuiGraphics graphics, int x, int y, int width, int height, int step)
    {
        switch (step)
        {
            case 0:
                drawDistillationDiagram(graphics, x, y, width, height);
                break;
            case 1:
                drawPidDiagram(graphics, x, y, width, height);
                break;
            default:
                drawDiagnosticDiagram(graphics, x, y, width, height);
                break;
        }
    }

    /** 3.1: five stacked stages, side feed, top condenser and bottom reboiler. */
    private void drawDistillationDiagram(GuiGraphics graphics, int x, int y, int width, int height)
    {
        int a = 8;
        int blockHeight = 6;
        int stride = 8;
        int columnX = x + 34;
        int bottomY = y + 58;

        // five theoretical stages, drawn bottom-up so upper cubes overlap lower ones
        for (int stage = 0; stage < 5; stage++)
        {
            int color = (stage % 2 == 0) ? COLOR_FLASK : shade(COLOR_FLASK, 0.72f);
            drawIsoCube(graphics, columnX, bottomY - stage * stride, a, blockHeight, color, false);
        }

        // condenser on top, reboiler underneath, both smaller than a stage
        int condenserY = y + 16;
        drawIsoCube(graphics, columnX + 16, condenserY, 6, 5, COLOR_JACKET, true);
        graphics.fill(columnX + 6, condenserY + 7, columnX + 18, condenserY + 8,
                opaque(COLOR_JACKET));
        int reboilerY = bottomY + 12;
        drawIsoCube(graphics, columnX + 12, reboilerY, 5, 4, COLOR_THERMO, false);
        graphics.fill(columnX + 2, bottomY + 10, columnX + 13, bottomY + 11,
                opaque(COLOR_THERMO));

        // side feed enters the middle stage
        int feedY = bottomY - 2 * stride;
        drawIsoCube(graphics, x + 7, feedY, 5, 4, COLOR_MANTLE, true);
        drawArrowRight(graphics, x + 13, columnX - a - 1, feedY + 3, opaque(COLOR_MANTLE));

        int textX = x + 62;
        int textWidth = width - 66;
        mockRow(graphics, textX, textWidth, y + 4,
                Component.translatable("chemical.guide.diagram.3.1.line.1"), true, 0xFFD4DAE4);
        mockRow(graphics, textX, textWidth, y + 20,
                Component.translatable("chemical.guide.diagram.3.1.line.2"), false, 0xFFB0C0D0);
        mockRow(graphics, textX, textWidth, y + 36,
                Component.translatable("chemical.guide.diagram.3.1.line.3"), false, 0xFFD4DAE4);
    }

    /** 3.2: sensor, controller and actuator wired as a closed loop. */
    private void drawPidDiagram(GuiGraphics graphics, int x, int y, int width, int height)
    {
        int blockWidth = 44;
        int blockHeight = 16;
        int rowY = y + 10;
        int sensorX = x + 2;
        int controllerX = x + 66;
        int actuatorX = x + 130;

        drawDeviceBlock(graphics, sensorX, rowY, blockWidth, blockHeight, COLOR_JACKET, false);
        graphics.drawString(font, "PV", sensorX + 16, rowY + 4, 0xFFE8F0FF, false);

        drawDeviceBlock(graphics, controllerX, rowY, blockWidth, blockHeight, COLOR_FLASK, true);
        graphics.drawString(font, "PID", controllerX + 14, rowY + 4, 0xFF10202A, false);

        drawDeviceBlock(graphics, actuatorX, rowY, blockWidth, blockHeight, COLOR_THERMO, false);
        graphics.drawString(font, "OUT", actuatorX + 13, rowY + 4, 0xFF20180A, false);

        // PV -> controller -> actuator -> process
        drawArrowRight(graphics, sensorX + blockWidth + 1, controllerX - 1, rowY + 8,
                opaque(COLOR_FLASK));
        drawArrowRight(graphics, controllerX + blockWidth + 1, actuatorX - 1, rowY + 8,
                opaque(COLOR_THERMO));
        drawArrowRight(graphics, actuatorX + blockWidth + 1, x + 184, rowY + 8,
                opaque(COLOR_GREEN));
        graphics.fill(x + 186, rowY + 3, x + 196, rowY + 13, opaque(COLOR_GREEN));

        // SP enters the controller from above
        graphics.drawString(font, "SP", controllerX + 4, y, 0xFFF5D04E, false);
        drawArrowDown(graphics, controllerX + 22, y + 1, rowY - 1, opaque(COLOR_THERMO));

        int textX = x + 4;
        int textWidth = width - 8;
        mockRow(graphics, textX, textWidth, y + 36,
                Component.translatable("chemical.guide.diagram.3.2.line.1"), true, 0xFFD4DAE4);
        mockRow(graphics, textX, textWidth, y + 47,
                Component.translatable("chemical.guide.diagram.3.2.line.2"), false, 0xFFB0C0D0);
        mockRow(graphics, textX, textWidth, y + 58,
                Component.translatable("chemical.guide.diagram.3.2.line.3"), false, 0xFFD4DAE4);
    }

    /** 3.3: two devices on one pipe with an amber fault marker and diagnostics. */
    private void drawDiagnosticDiagram(GuiGraphics graphics, int x, int y, int width, int height)
    {
        int blockWidth = 30;
        int blockHeight = 24;
        int rowY = y + 8;

        drawDeviceBlock(graphics, x + 4, rowY, blockWidth, blockHeight, COLOR_FLASK, false);
        drawDeviceBlock(graphics, x + 58, rowY, blockWidth, blockHeight, COLOR_JACKET, false);
        graphics.fill(x + 4 + blockWidth, rowY + 11, x + 58, rowY + 13, 0xFF8090A8);

        // amber fault marker sitting on the pipe
        graphics.fill(x + 41, rowY + 4, x + 51, rowY + 16, opaque(COLOR_FAULT));
        graphics.drawString(font, "!", x + 44, rowY + 5, 0xFF201014, false);

        int textX = x + 4;
        int textWidth = width - 8;
        mockRow(graphics, textX, textWidth, y + 42,
                Component.translatable("chemical.guide.page.3.3.line.1"), true, 0xFFD4DAE4);
        mockRow(graphics, textX, textWidth, y + 53,
                Component.translatable("chemical.guide.page.3.3.line.2"), false, 0xFFB0C0D0);
        mockRow(graphics, textX, textWidth, y + 64,
                Component.translatable("chemical.guide.page.3.3.line.3"), false, 0xFFD4DAE4);
    }

    /** Flat device block with a one pixel frame; {@code emphasized} adds a bright glow. */
    private static void drawDeviceBlock(GuiGraphics graphics, int x, int y, int width, int height,
                                        int color, boolean emphasized)
    {
        if (emphasized)
            graphics.fill(x - 1, y - 1, x + width + 1, y + height + 1, 0x5020B0FF);
        graphics.fill(x, y, x + width, y + height, shade(color, 0.72f));
        graphics.fill(x, y, x + width, y + 2, shade(color, 1.35f));
        graphics.fill(x, y + height - 2, x + width, y + height, shade(color, 0.5f));

        int frame = emphasized ? 0xFF9CD8FF : 0xFF334155;
        graphics.fill(x, y, x + 1, y + height, frame);
        graphics.fill(x + width - 1, y, x + width, y + height, frame);
        graphics.fill(x, y, x + width, y + 1, frame);
        graphics.fill(x, y + height - 1, x + width, y + height, frame);
    }

    /** Horizontal connector ending in a three pixel arrow head. */
    private static void drawArrowRight(GuiGraphics graphics, int fromX, int toX, int y, int color)
    {
        if (toX <= fromX + 4) return;
        graphics.fill(fromX, y, toX - 2, y + 1, color);
        graphics.fill(toX - 4, y - 2, toX - 3, y + 3, color);
        graphics.fill(toX - 3, y - 1, toX - 2, y + 2, color);
        graphics.fill(toX - 2, y, toX, y + 1, color);
    }

    /** Vertical connector ending in a three pixel arrow head. */
    private static void drawArrowDown(GuiGraphics graphics, int x, int fromY, int toY, int color)
    {
        if (toY <= fromY + 4) return;
        graphics.fill(x, fromY, x + 1, toY - 2, color);
        graphics.fill(x - 2, toY - 4, x + 3, toY - 3, color);
        graphics.fill(x - 1, toY - 3, x + 2, toY - 2, color);
        graphics.fill(x, toY - 2, x + 1, toY, color);
    }

    private void mockRow(GuiGraphics graphics, int x, int width, int y,
                         Component text, boolean highlight, int color)
    {
        if (highlight)
            graphics.fill(x, y - 1, x + width, y + 9, 0x3330A0FF);
        graphics.drawString(font, font.plainSubstrByWidth(text.getString(), width - 2),
                x + 1, y, color, false);
    }

    private static int shade(int rgb, float factor)
    {
        int r = Math.min(255, Math.max(0, Math.round(((rgb >> 16) & 0xFF) * factor)));
        int g = Math.min(255, Math.max(0, Math.round(((rgb >> 8) & 0xFF) * factor)));
        int b = Math.min(255, Math.max(0, Math.round((rgb & 0xFF) * factor)));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Adds full alpha to a COLOR_* constant so it can be passed straight to {@code fill}. */
    private static int opaque(int rgb)
    {
        return 0xFF000000 | rgb;
    }

    // ------------------------------------------------------- particle preview

    private void previewHologram()
    {
        Minecraft minecraft = this.minecraft;
        if (minecraft == null || minecraft.level == null || minecraft.player == null) return;

        double yaw = Math.toRadians(minecraft.player.getYRot());
        Vec3 forward = new Vec3(-Math.sin(yaw), 0.0, Math.cos(yaw));
        Vec3 right = new Vec3(-Math.cos(yaw), 0.0, -Math.sin(yaw));
        Vec3 base = minecraft.player.position()
                .add(forward.scale(2.8))
                .add(right.scale(-0.6));

        activeHologram = new Hologram(minecraft.level,
                minecraft.level.getGameTime() + HOLOGRAM_TICKS,
                piecesForPage(chapter, page), base, right, forward);
        // Hide the book so the hologram is visible; it expires on its own.
        minecraft.setScreen(null);
    }

    /**
     * Structure points (in blocks) for the current page; lesson 2 always shows the
     * full rig, lesson 3 has one dedicated structure per page.
     */
    private static List<HoloPiece> piecesForPage(int chapter, int page)
    {
        if (chapter == 2)
            return piecesForPonder(page);

        int assembled = chapter == 0 ? page : 3;
        int focus = chapter == 0 ? page : (page == 0 ? 3 : page - 1);

        List<HoloPiece> pieces = new ArrayList<>(4);
        pieces.add(new HoloPiece(0, 0, 0, COLOR_MANTLE, false, focus == 0));
        if (assembled >= 1)
            pieces.add(new HoloPiece(0, 1, 0, COLOR_FLASK, false, focus == 1));
        if (assembled >= 2)
            pieces.add(new HoloPiece(1, 1, 0, COLOR_JACKET, false, focus == 2));
        if (assembled >= 3)
            pieces.add(new HoloPiece(0.5, 2.0, 0.5, COLOR_THERMO, true, focus == 3));
        return pieces;
    }

    /** Lesson 3 holograms: column with side feed, PID triangle, pipe with fault. */
    private static List<HoloPiece> piecesForPonder(int page)
    {
        List<HoloPiece> pieces = new ArrayList<>(10);
        if (page == 0)
        {
            for (int stage = 0; stage < 5; stage++)
                pieces.add(new HoloPiece(0, stage, 0, COLOR_FLASK, false, false));
            pieces.add(new HoloPiece(-1, 2, 0, COLOR_MANTLE, false, false));
            pieces.add(new HoloPiece(-1, 2, 0, 1, 0, 0, COLOR_MANTLE));
            pieces.add(new HoloPiece(0, 5, 0, COLOR_JACKET, false, true));
            pieces.add(new HoloPiece(-1, 0, 0, COLOR_THERMO, false, false));
            pieces.add(new HoloPiece(-1, 0, 0, 1, 0, 0, COLOR_THERMO));
            return pieces;
        }
        if (page == 1)
        {
            pieces.add(new HoloPiece(0, 0, 0, COLOR_FLASK, false, true));
            pieces.add(new HoloPiece(1.5, 0, -1, COLOR_JACKET, false, false));
            pieces.add(new HoloPiece(-1.5, 0, -1, COLOR_THERMO, false, false));
            pieces.add(new HoloPiece(1.5, 0, -1, -1.5, 0, 1, COLOR_FLASK));
            pieces.add(new HoloPiece(0, 0, 0, -1.5, 0, -1, COLOR_THERMO));
            pieces.add(new HoloPiece(-1.5, 0, -1, 1.5, 0, 2.5, COLOR_GREEN));
            return pieces;
        }
        pieces.add(new HoloPiece(0, 0, 0, COLOR_FLASK, false, false));
        pieces.add(new HoloPiece(1, 0, 0, COLOR_FLASK, false, false));
        pieces.add(new HoloPiece(2, 0, 0, COLOR_FLASK, false, false));
        pieces.add(new HoloPiece(0, 0, 0, 1, 0, 0, COLOR_FLASK));
        pieces.add(new HoloPiece(1, 0, 0, 1, 0, 0, COLOR_FLASK));
        pieces.add(new HoloPiece(1, 1.5, 0, COLOR_FAULT, false, true));
        pieces.add(new HoloPiece(1, 1.5, 0, 0, -1, 0, COLOR_FAULT));
        return pieces;
    }

    private static void spawnHologram(Level level, Hologram hologram)
    {
        for (HoloPiece piece : hologram.pieces)
        {
            if (piece.kind == HoloPiece.Kind.ROD)
                spawnRodParticles(level, hologram, piece);
            else if (piece.kind == HoloPiece.Kind.LINK)
                spawnLinkParticles(level, hologram, piece);
            else
                spawnCubeParticles(level, hologram, piece);
        }
    }

    private static final double[][] CUBE_CORNERS = {
            {0, 0, 0}, {1, 0, 0}, {0, 1, 0}, {1, 1, 0},
            {0, 0, 1}, {1, 0, 1}, {0, 1, 1}, {1, 1, 1}
    };

    private static final int[][] CUBE_EDGES = {
            {0, 1}, {2, 3}, {4, 5}, {6, 7},
            {0, 2}, {1, 3}, {4, 6}, {5, 7},
            {0, 4}, {1, 5}, {2, 6}, {3, 7}
    };

    private static void spawnCubeParticles(Level level, Hologram hologram, HoloPiece piece)
    {
        DustParticleOptions dust = dust(piece.color, piece.emphasized ? 1.1f : 0.7f);
        for (int[] edge : CUBE_EDGES)
        {
            double[] from = CUBE_CORNERS[edge[0]];
            double[] to = CUBE_CORNERS[edge[1]];
            for (int i = 0; i <= 2; i++)
            {
                double t = i / 2.0;
                double lx = from[0] + (to[0] - from[0]) * t;
                double ly = from[1] + (to[1] - from[1]) * t;
                double lz = from[2] + (to[2] - from[2]) * t;
                Vec3 p = point(hologram, piece.x + lx, piece.y + ly, piece.z + lz);
                level.addParticle(dust, p.x, p.y, p.z, 0, 0, 0);
                if (piece.emphasized && i != 1 && level.getRandom().nextFloat() < 0.4f)
                    level.addParticle(ParticleTypes.END_ROD, p.x, p.y, p.z, 0, 0, 0);
            }
        }
    }

    private static void spawnRodParticles(Level level, Hologram hologram, HoloPiece piece)
    {
        DustParticleOptions dust = dust(piece.color, piece.emphasized ? 1.2f : 0.85f);
        double half = 0.06;
        for (int corner = 0; corner < 4; corner++)
        {
            double ox = (corner == 0 || corner == 3) ? -half : half;
            double oz = (corner < 2) ? -half : half;
            for (int step = 0; step < 7; step++)
            {
                Vec3 p = point(hologram, piece.x + ox, piece.y + step * 0.1, piece.z + oz);
                level.addParticle(dust, p.x, p.y, p.z, 0, 0, 0);
            }
        }
        Vec3 bulb = point(hologram, piece.x, piece.y + 0.72, piece.z);
        level.addParticle(ParticleTypes.END_ROD, bulb.x, bulb.y, bulb.z, 0, 0, 0);
    }

    /** A link: five dust points spaced evenly between both ends, plus an END_ROD tip. */
    private static void spawnLinkParticles(Level level, Hologram hologram, HoloPiece piece)
    {
        DustParticleOptions dust = dust(piece.color, piece.emphasized ? 1.05f : 0.8f);
        for (int i = 0; i <= 4; i++)
        {
            double t = i / 4.0;
            Vec3 p = point(hologram,
                    piece.x + piece.dx * t,
                    piece.y + piece.dy * t,
                    piece.z + piece.dz * t);
            level.addParticle(dust, p.x, p.y, p.z, 0, 0, 0);
        }
        Vec3 end = point(hologram, piece.x + piece.dx, piece.y + piece.dy, piece.z + piece.dz);
        level.addParticle(ParticleTypes.END_ROD, end.x, end.y, end.z, 0, 0, 0);
    }

    private static Vec3 point(Hologram hologram, double x, double y, double z)
    {
        return new Vec3(
                hologram.base.x + hologram.right.x * x + hologram.forward.x * z,
                hologram.base.y + y,
                hologram.base.z + hologram.right.z * x + hologram.forward.z * z);
    }

    private static DustParticleOptions dust(int rgb, float scale)
    {
        return new DustParticleOptions(new Vector3f(
                ((rgb >> 16) & 0xFF) / 255f,
                ((rgb >> 8) & 0xFF) / 255f,
                (rgb & 0xFF) / 255f), scale);
    }

    // ------------------------------------------------------------- data types

    /** One animated hologram: points were rotated when the preview was pressed. */
    private static final class Hologram
    {
        final Level level;
        final long endTick;
        final List<HoloPiece> pieces;
        final Vec3 base;
        final Vec3 right;
        final Vec3 forward;
        long lastSpawnTick = Long.MIN_VALUE;

        Hologram(Level level, long endTick, List<HoloPiece> pieces,
                 Vec3 base, Vec3 right, Vec3 forward)
        {
            this.level = level;
            this.endTick = endTick;
            this.pieces = pieces;
            this.base = base;
            this.right = right;
            this.forward = forward;
        }
    }

    /**
     * One structure point: a full block outline, a thin thermometer rod, or a link
     * between two grid points (used by the lesson 3 flow diagrams).
     */
    private static final class HoloPiece
    {
        enum Kind
        {
            CUBE,
            ROD,
            LINK
        }

        final Kind kind;
        final double x;
        final double y;
        final double z;
        /** Link endpoint offset in blocks; zero for cubes and rods. */
        final double dx;
        final double dy;
        final double dz;
        final int color;
        final boolean emphasized;

        HoloPiece(double x, double y, double z, int color, boolean rod, boolean emphasized)
        {
            this(rod ? Kind.ROD : Kind.CUBE, x, y, z, 0.0, 0.0, 0.0, color, emphasized);
        }

        /** Flat link from {@code x,y,z} to {@code x+dx, y+dy, z+dz}. */
        HoloPiece(double x, double y, double z, double dx, double dy, double dz, int color)
        {
            this(Kind.LINK, x, y, z, dx, dy, dz, color, false);
        }

        private HoloPiece(Kind kind, double x, double y, double z,
                          double dx, double dy, double dz, int color, boolean emphasized)
        {
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.z = z;
            this.dx = dx;
            this.dy = dy;
            this.dz = dz;
            this.color = color;
            this.emphasized = emphasized;
        }
    }
}
