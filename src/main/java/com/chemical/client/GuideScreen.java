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
 */
public final class GuideScreen extends Screen
{
    private static final int PANEL_WIDTH = 320;
    private static final int PANEL_HEIGHT = 212;
    private static final int[] PAGES_PER_CHAPTER = {4, 3};

    /** 100 client ticks = 5 s. */
    private static final int HOLOGRAM_TICKS = 100;
    /** Spawn one particle burst every other client tick. */
    private static final int HOLOGRAM_PERIOD = 2;

    private static final int COLOR_MANTLE = 0xE0864A;
    private static final int COLOR_FLASK = 0x5BCFF0;
    private static final int COLOR_JACKET = 0x4A78E0;
    private static final int COLOR_THERMO = 0xF5D04E;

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
            }
    };

    // ------------------------------------------------------------------ state

    private int chapter;
    private int page;
    private int panelX;
    private int panelY;
    private int controlsBuilt;
    private boolean controlsInstalled;

    private Button chapterA;
    private Button chapterB;
    private Button previousButton;
    private Button nextButton;
    private Button previewButton;
    private Button closeButton;
    private Button routesButton;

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
     */
    public static void installHologramTicker()
    {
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

        chapterA = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.chapter.1"), b -> selectChapter(0))
                .bounds(panelX + 10, panelY + 30, 84, 18).build());
        controlsBuilt++;

        chapterB = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.chapter.2"), b -> selectChapter(1))
                .bounds(panelX + 10, panelY + 52, 84, 18).build());
        controlsBuilt++;

        int footerY = panelY + PANEL_HEIGHT - 26;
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
                .bounds(panelX + 128, footerY, 90, 18).build());
        controlsBuilt++;

        closeButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.close"), b -> onClose())
                .bounds(panelX + 222, footerY, 90, 18).build());
        controlsBuilt++;

        // P3.6-4: the route browser is reachable from the manual; chapters 1-2
        // stay unchanged, this is an additive entry point placed in the title row
        routesButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.routes"), b -> RouteScreen.open())
                .bounds(panelX + 222, panelY + 3, 90, 16).build());
        controlsBuilt++;

        updateControls();
    }

    /** Client render self-test hook: builds the controls without a world. */
    public int buildControlsForTest()
    {
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        controlsInstalled = false;
        installControls();
        return controlsBuilt;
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

    private int pagesInChapter()
    {
        return PAGES_PER_CHAPTER[chapter];
    }

    private void selectChapter(int index)
    {
        if (index < 0 || index >= PAGES_PER_CHAPTER.length) return;
        chapter = index;
        page = 0;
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
        drawPanel(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawPanel(GuiGraphics graphics)
    {
        int x = panelX;
        int y = panelY;
        graphics.fill(x, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xF0181E28);
        graphics.fill(x, y, x + PANEL_WIDTH, y + 1, 0xFF5577AA);
        graphics.fill(x, y + PANEL_HEIGHT - 1, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xFF5577AA);
        graphics.fill(x, y, x + 1, y + PANEL_HEIGHT, 0xFF5577AA);
        graphics.fill(x + PANEL_WIDTH - 1, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, 0xFF5577AA);
        graphics.drawString(font, Component.translatable("chemical.lab_manual.title"),
                x + 10, y + 8, 0xFFF0F4FF, false);
        graphics.fill(x + 8, y + 20, x + PANEL_WIDTH - 8, y + 21, 0xFF334155);

        drawChapterList(graphics, x + 8, y + 26);
        drawPage(graphics, x + 106, y + 26, PANEL_WIDTH - 114);
    }

    private void drawChapterList(GuiGraphics graphics, int x, int y)
    {
        int lw = 92;
        int lh = PANEL_HEIGHT - 56;
        graphics.fill(x, y, x + lw, y + lh, 0xFF10151D);
        graphics.fill(x, y, x + lw, y + 1, 0xFF2C3A4E);

        graphics.drawString(font, Component.translatable("chemical.guide.page",
                        page + 1, pagesInChapter()),
                x + 4, y + 48, 0xFFA0B0C8, false);

        int listY = y + 64;
        for (int i = 0; i < pagesInChapter(); i++)
        {
            String title = (i + 1) + ". "
                    + Component.translatable(PAGE_SHORT_KEYS[chapter][i]).getString();
            int color = i == page ? 0xFFF5D04E : 0xFF8899AA;
            graphics.drawString(font, font.plainSubstrByWidth(title, lw - 10),
                    x + 4, listY + i * 11, color, false);
        }

        List<FormattedCharSequence> hint =
                font.split(Component.translatable("chemical.guide.hint"), lw - 8);
        int hintLines = Math.min(3, hint.size());
        for (int i = 0; i < hintLines; i++)
        {
            graphics.drawString(font, hint.get(i),
                    x + 4, y + lh - 12 * (hintLines - i) - 1, 0xFF667788, false);
        }
    }

    private void drawPage(GuiGraphics graphics, int x, int y, int width)
    {
        int height = PANEL_HEIGHT - 56;
        graphics.fill(x, y, x + width, y + height, 0xFF10151D);
        graphics.fill(x, y, x + width, y + 1, 0xFF2C3A4E);

        graphics.drawString(font, Component.translatable(PAGE_TITLE_KEYS[chapter][page]),
                x + 4, y + 4, 0xFFF5D04E, false);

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
        else
            drawReactorMock(graphics, x + 2, diagramY, width - 4, diagramHeight, page);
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
                Component.translatable("chemical.reactor.temperature", "82.4"),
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

    /** Structure points (in blocks) for the current page; chapter 2 always shows the full rig. */
    private static List<HoloPiece> piecesForPage(int chapter, int page)
    {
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

    private static void spawnHologram(Level level, Hologram hologram)
    {
        for (HoloPiece piece : hologram.pieces)
        {
            if (piece.rod)
                spawnRodParticles(level, hologram, piece);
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

    /** One structure point: a full block outline or a thin thermometer rod. */
    private static final class HoloPiece
    {
        final double x;
        final double y;
        final double z;
        final int color;
        final boolean rod;
        final boolean emphasized;

        HoloPiece(double x, double y, double z, int color, boolean rod, boolean emphasized)
        {
            this.x = x;
            this.y = y;
            this.z = z;
            this.color = color;
            this.rod = rod;
            this.emphasized = emphasized;
        }
    }
}
