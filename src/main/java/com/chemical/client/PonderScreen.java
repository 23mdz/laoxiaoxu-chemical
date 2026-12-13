package com.chemical.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * P7-ANIM: minimal Ponder-style animation, three chapters of 4-6 timed steps.
 *
 * <p>This is a plain {@link Screen} with 2D {@link GuiGraphics} art only: no
 * Create/Ponder dependency, no scene world, no block placement and no server
 * packet. {@link PonderScript} holds the storyboard and playback clock;
 * {@link #tick()} advances it once per client tick. The current step is marked
 * with a pulsing box plus an arrow, its caption is shown below the scene, and
 * the chapter timeline is seekable with the mouse.</p>
 *
 * <p>Controls: three chapter tabs, previous step, play/pause, next step, replay
 * and close. Keyboard: Space, Left/Right and R. Closing returns to the lab
 * manual.</p>
 */
public final class PonderScreen extends Screen
{
    private static final int PANEL_WIDTH = 340;
    private static final int PANEL_HEIGHT = 244;
    private static final int SCENE_LEFT = 8;
    private static final int SCENE_TOP = 50;
    private static final int SCENE_WIDTH = PANEL_WIDTH - 16;
    private static final int SCENE_HEIGHT = 120;
    private static final int SUBTITLE_TOP = 172;
    private static final int TIMELINE_TOP = 206;
    private static final int TIMELINE_HEIGHT = 8;
    private static final int FOOTER_TOP = 220;

    private static final String[] TAB_KEYS = {
            "chemical.guide.ponder.tab.1",
            "chemical.guide.ponder.tab.2",
            "chemical.guide.ponder.tab.3"
    };

    /** Short labels for the six hazard cards of chapter 3. */
    private static final String[] CLASS_KEYS = {
            "chemical.guide.ponder.class.corrosive_gas",
            "chemical.guide.ponder.class.asphyxiant",
            "chemical.guide.ponder.class.nerve_agent",
            "chemical.guide.ponder.class.fluoride",
            "chemical.guide.ponder.class.pulmonary_irritant",
            "chemical.guide.ponder.class.systemic_poison"
    };

    private static final int COLOR_PANEL = 0xF0181E28;
    private static final int COLOR_BORDER = 0xFF5577AA;
    private static final int COLOR_GOLD = 0xFFF5D04E;
    private static final int COLOR_TEXT = 0xFFD4DAE4;
    private static final int COLOR_DIM = 0xFFA0B0C8;
    private static final int COLOR_BLUE = 0xFF5BCFF0;
    private static final int COLOR_ORANGE = 0xFFE0864A;
    private static final int COLOR_GREEN = 0xFF60E080;
    private static final int COLOR_RED = 0xFFE88080;

    private final PonderScript script = new PonderScript();

    private int panelX;
    private int panelY;
    private int controlsBuilt;
    private boolean controlsInstalled;

    private Button tabA;
    private Button tabB;
    private Button tabC;
    private Button previousButton;
    private Button playPauseButton;
    private Button nextButton;
    private Button replayButton;
    private Button closeButton;

    public PonderScreen()
    {
        super(Component.translatable("chemical.guide.ponder.title"));
    }

    /** Opens the animation from the lab manual. */
    public static void open()
    {
        Minecraft.getInstance().setScreen(new PonderScreen());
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

    public PonderScript scriptForTest()
    {
        return script;
    }

    public int totalStepsForTest()
    {
        return script.totalSteps();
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

        int tabY = panelY + 26;
        tabA = addRenderableWidget(Button.builder(
                        Component.translatable(TAB_KEYS[0]), b -> selectChapter(0))
                .bounds(panelX + 8, tabY, 104, 18).build());
        controlsBuilt++;

        tabB = addRenderableWidget(Button.builder(
                        Component.translatable(TAB_KEYS[1]), b -> selectChapter(1))
                .bounds(panelX + 116, tabY, 104, 18).build());
        controlsBuilt++;

        tabC = addRenderableWidget(Button.builder(
                        Component.translatable(TAB_KEYS[2]), b -> selectChapter(2))
                .bounds(panelX + 224, tabY, 104, 18).build());
        controlsBuilt++;

        int footerY = panelY + FOOTER_TOP;
        previousButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.ponder.prev"), b -> previousStep())
                .bounds(panelX + 8, footerY, 56, 18).build());
        controlsBuilt++;

        playPauseButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.ponder.pause"), b -> togglePause())
                .bounds(panelX + 68, footerY, 64, 18).build());
        controlsBuilt++;

        nextButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.ponder.next"), b -> nextStep())
                .bounds(panelX + 136, footerY, 56, 18).build());
        controlsBuilt++;

        replayButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.ponder.replay"), b -> replay())
                .bounds(panelX + 196, footerY, 72, 18).build());
        controlsBuilt++;

        closeButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.close"), b -> onClose())
                .bounds(panelX + 272, footerY, 60, 18).build());
        controlsBuilt++;

        updateControls();
    }

    private void updateControls()
    {
        if (tabA != null) tabA.active = script.chapterIndex() != 0;
        if (tabB != null) tabB.active = script.chapterIndex() != 1;
        if (tabC != null) tabC.active = script.chapterIndex() != 2;
        if (playPauseButton != null)
        {
            playPauseButton.active = !script.finished();
            playPauseButton.setMessage(Component.translatable(script.playing()
                    ? "chemical.guide.ponder.pause" : "chemical.guide.ponder.play"));
        }
        if (previousButton != null) previousButton.active = !script.atStart();
        if (nextButton != null) nextButton.active = !script.finished();
        if (replayButton != null) replayButton.active = true;
    }

    private void selectChapter(int index)
    {
        script.selectChapter(index);
        updateControls();
    }

    private void previousStep()
    {
        script.previousStep();
        updateControls();
    }

    private void nextStep()
    {
        script.nextStep();
        updateControls();
    }

    private void togglePause()
    {
        script.togglePause();
        updateControls();
    }

    private void replay()
    {
        script.replay();
        updateControls();
    }

    @Override
    public void tick()
    {
        super.tick();
        if (script.tick()) updateControls();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers)
    {
        if (keyCode == GLFW.GLFW_KEY_SPACE)
        {
            togglePause();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_LEFT)
        {
            previousStep();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_RIGHT)
        {
            nextStep();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_R)
        {
            replay();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button)
    {
        if (button == 0 && isTimeline(mouseX, mouseY))
        {
            int steps = script.stepCount();
            int width = timelineWidth();
            if (steps > 0 && width > 0)
            {
                int index = (int) ((mouseX - timelineX()) * steps / width);
                script.seekStep(Math.max(0, Math.min(steps - 1, index)));
                updateControls();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void onClose()
    {
        Minecraft.getInstance().setScreen(new GuideScreen());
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
        graphics.fill(x, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, COLOR_PANEL);
        graphics.fill(x, y, x + PANEL_WIDTH, y + 1, COLOR_BORDER);
        graphics.fill(x, y + PANEL_HEIGHT - 1, x + PANEL_WIDTH, y + PANEL_HEIGHT, COLOR_BORDER);
        graphics.fill(x, y, x + 1, y + PANEL_HEIGHT, COLOR_BORDER);
        graphics.fill(x + PANEL_WIDTH - 1, y, x + PANEL_WIDTH, y + PANEL_HEIGHT, COLOR_BORDER);
        graphics.drawString(font, Component.translatable("chemical.guide.ponder.title"),
                x + 8, y + 8, 0xFFF0F4FF, false);
        graphics.fill(x + 8, y + 22, x + PANEL_WIDTH - 8, y + 23, 0xFF334155);

        drawScene(graphics, x + SCENE_LEFT, y + SCENE_TOP);
        drawStoryText(graphics, x, y);
        drawTimeline(graphics, x, y);
    }

    private void drawStoryText(GuiGraphics graphics, int x, int y)
    {
        graphics.drawString(font, Component.translatable(script.chapterTitleKey()),
                x + 10, y + SUBTITLE_TOP, COLOR_GOLD, false);
        List<FormattedCharSequence> lines =
                font.split(Component.translatable(script.captionKey()), PANEL_WIDTH - 20);
        int lineY = y + SUBTITLE_TOP + 10;
        for (int i = 0; i < Math.min(2, lines.size()); i++)
        {
            graphics.drawString(font, lines.get(i), x + 10, lineY, COLOR_TEXT, false);
            lineY += 10;
        }
    }

    private void drawTimeline(GuiGraphics graphics, int x, int y)
    {
        Component stepLabel = Component.translatable("chemical.guide.ponder.step",
                script.stepIndex() + 1, script.stepCount());
        graphics.drawString(font, stepLabel, x + 10, y + TIMELINE_TOP, COLOR_DIM, false);

        int tx = timelineX();
        int ty = y + TIMELINE_TOP;
        int tw = timelineWidth();
        graphics.fill(tx - 1, ty - 1, tx + tw + 1, ty + TIMELINE_HEIGHT + 1, 0xFF2C3A4E);
        graphics.fill(tx, ty, tx + tw, ty + TIMELINE_HEIGHT, 0xFF10151D);

        int steps = script.stepCount();
        int segment = Math.max(1, tw / steps);
        for (int i = 0; i < steps; i++)
        {
            int x0 = tx + i * segment;
            int x1 = i == steps - 1 ? tx + tw : x0 + segment;
            int fillTo = x0;
            if (i < script.stepIndex()) fillTo = x1;
            else if (i == script.stepIndex())
                fillTo = x0 + (int) ((long) (x1 - x0) * script.elapsedTicks()
                        / Math.max(1, script.stepTicks()));
            if (fillTo > x0)
                graphics.fill(x0, ty, fillTo, ty + TIMELINE_HEIGHT,
                        i < script.stepIndex() ? COLOR_GREEN : COLOR_GOLD);
            if (i > 0) graphics.fill(x0, ty, x0 + 1, ty + TIMELINE_HEIGHT, 0xFF0C1118);
        }
    }

    private int timelineX()
    {
        Component stepLabel = Component.translatable("chemical.guide.ponder.step",
                script.stepIndex() + 1, script.stepCount());
        return panelX + 10 + font.width(stepLabel) + 8;
    }

    private int timelineWidth()
    {
        return panelX + PANEL_WIDTH - 10 - timelineX();
    }

    private boolean isTimeline(double mouseX, double mouseY)
    {
        int tx = timelineX();
        int tw = timelineWidth();
        int ty = panelY + TIMELINE_TOP;
        return mouseX >= tx && mouseX < tx + tw && mouseY >= ty - 2 && mouseY < ty + TIMELINE_HEIGHT + 2;
    }

    // ------------------------------------------------------------ 2D scenes

    private void drawScene(GuiGraphics graphics, int x, int y)
    {
        graphics.fill(x, y, x + SCENE_WIDTH, y + SCENE_HEIGHT, 0xFF0C1118);
        graphics.fill(x, y, x + SCENE_WIDTH, y + 1, 0xFF2C3A4E);
        switch (script.chapterIndex())
        {
            case 0 -> drawReactorScene(graphics, x, y);
            case 1 -> drawDistillationScene(graphics, x, y);
            default -> drawHazardScene(graphics, x, y);
        }
        drawFocus(graphics, x, y);
        drawStateBadge(graphics, x, y);
    }

    private void drawStateBadge(GuiGraphics graphics, int x, int y)
    {
        String stateKey = script.finished() ? "chemical.guide.ponder.finished"
                : script.playing() ? null : "chemical.guide.ponder.paused";
        if (stateKey == null) return;
        Component state = Component.translatable(stateKey);
        int badgeWidth = font.width(state) + 8;
        int bx = x + SCENE_WIDTH - badgeWidth - 4;
        int by = y + 4;
        int color = script.finished() ? COLOR_GREEN : COLOR_GOLD;
        graphics.fill(bx, by, bx + badgeWidth, by + 12, 0xC010151D);
        graphics.fill(bx, by, bx + badgeWidth, by + 1, color);
        graphics.drawString(font, state, bx + 4, by + 2, color, false);
    }

    private void drawReactorScene(GuiGraphics graphics, int x, int y)
    {
        int ground = y + 106;
        graphics.fill(x + 20, ground, x + 304, ground + 2, 0xFF2C3A4E);
        if (script.step().focus() != PonderScript.Focus.HEAT_LIMIT)
            drawHeatWaves(graphics, x, y);

        // Heating mantle with its coils.
        graphics.fill(x + 140, y + 86, x + 204, y + 104, 0xFFB06A34);
        graphics.fill(x + 142, y + 88, x + 202, y + 102, COLOR_ORANGE);
        for (int i = 0; i < 3; i++)
            graphics.fill(x + 148, y + 91 + i * 4, x + 196, y + 92 + i * 4, 0xFF7A4420);
        graphics.fill(x + 144, y + 104, x + 152, y + 108, 0xFF7A4420);
        graphics.fill(x + 192, y + 104, x + 200, y + 108, 0xFF7A4420);

        // Reactor vessel with a 60% liquid level.
        graphics.fill(x + 146, y + 44, x + 198, y + 88, 0xFF16202C);
        graphics.fill(x + 148, y + 46, x + 196, y + 86, 0xFF0C1118);
        graphics.fill(x + 150, y + 66, x + 194, y + 84, 0xC04A78E0);
        graphics.fill(x + 150, y + 66, x + 194, y + 68, COLOR_BLUE);
        graphics.fill(x + 146, y + 44, x + 198, y + 46, COLOR_BLUE);
        graphics.fill(x + 146, y + 86, x + 198, y + 88, COLOR_BLUE);
        graphics.fill(x + 146, y + 44, x + 148, y + 88, COLOR_BLUE);
        graphics.fill(x + 196, y + 44, x + 198, y + 88, COLOR_BLUE);
        graphics.fill(x + 166, y + 36, x + 178, y + 46, COLOR_BLUE);
        graphics.fill(x + 168, y + 38, x + 176, y + 46, 0xFF0C1118);

        // Thermometer rod and bulb.
        graphics.fill(x + 169, y + 12, x + 175, y + 38, 0xFF16202C);
        graphics.fill(x + 171, y + 14, x + 173, y + 36, COLOR_RED);
        graphics.fill(x + 166, y + 36, x + 178, y + 46, COLOR_GOLD);
        graphics.fill(x + 168, y + 38, x + 176, y + 44, COLOR_RED);

        // Temperature gauge.
        graphics.fill(x + 184, y + 14, x + 214, y + 30, 0xFF16202C);
        graphics.fill(x + 184, y + 14, x + 214, y + 15, COLOR_GOLD);
        graphics.fill(x + 184, y + 29, x + 214, y + 30, COLOR_GOLD);
        graphics.fill(x + 188, y + 19, x + 210, y + 21, 0xFF334155);
        graphics.fill(x + 188, y + 19, x + 198, y + 21, COLOR_RED);

        // Redstone wire from the thermometer to the mantle.
        graphics.fill(x + 214, y + 68, x + 232, y + 70, 0xFF8A1A1A);
        graphics.fill(x + 230, y + 70, x + 232, y + 86, 0xFF8A1A1A);
        graphics.fill(x + 204, y + 84, x + 232, y + 86, 0xFF8A1A1A);
        graphics.fill(x + 232, y + 62, x + 242, y + 72, 0xFFE88080);
        graphics.fill(x + 234, y + 64, x + 240, y + 70, 0xFFFFC0C0);

        if (script.step().focus() == PonderScript.Focus.TEMPERATURE)
            drawUpArrow(graphics, x + 252, y + 78, y + 42, COLOR_RED);
        if (script.step().focus() == PonderScript.Focus.HEAT_LIMIT)
        {
            // Over-temperature warning plus a cut redstone line.
            graphics.fill(x + 250, y + 38, x + 274, y + 62, 0xFF16202C);
            graphics.fill(x + 250, y + 38, x + 274, y + 40, COLOR_RED);
            graphics.fill(x + 250, y + 60, x + 274, y + 62, COLOR_RED);
            graphics.fill(x + 250, y + 38, x + 252, y + 62, COLOR_RED);
            graphics.fill(x + 272, y + 38, x + 274, y + 62, COLOR_RED);
            graphics.fill(x + 256, y + 44, x + 258, y + 52, COLOR_RED);
            graphics.fill(x + 256, y + 56, x + 258, y + 58, COLOR_RED);
            graphics.fill(x + 216, y + 64, x + 218, y + 74, 0xFF10151D);
            graphics.fill(x + 219, y + 64, x + 221, y + 74, 0xFF10151D);
        }
    }

    private void drawHeatWaves(GuiGraphics graphics, int x, int y)
    {
        for (int i = 0; i < 3; i++)
        {
            int rise = (script.elapsedTicks() * 2 + i * 9) % 18;
            int waveY = y + 100 - rise;
            graphics.fill(x + 152 + i * 18, waveY, x + 164 + i * 18, waveY + 2, COLOR_ORANGE);
        }
    }

    private void drawDistillationScene(GuiGraphics graphics, int x, int y)
    {
        int ground = y + 106;
        graphics.fill(x + 16, ground, x + 308, ground + 2, 0xFF2C3A4E);
        if (script.step().focus() == PonderScript.Focus.BOILING_FLASK)
            drawHeatWaves(graphics, x, y);

        // Mantle.
        graphics.fill(x + 44, y + 94, x + 92, y + 106, 0xFFB06A34);
        graphics.fill(x + 46, y + 96, x + 90, y + 104, COLOR_ORANGE);

        // Distillation flask.
        graphics.fill(x + 50, y + 68, x + 82, y + 96, 0xFF16202C);
        graphics.fill(x + 52, y + 70, x + 80, y + 94, 0xFF0C1118);
        graphics.fill(x + 54, y + 80, x + 78, y + 94, 0xC04A78E0);
        graphics.fill(x + 54, y + 80, x + 78, y + 82, COLOR_BLUE);
        graphics.fill(x + 50, y + 68, x + 82, y + 70, COLOR_BLUE);
        graphics.fill(x + 50, y + 94, x + 82, y + 96, COLOR_BLUE);
        graphics.fill(x + 50, y + 68, x + 52, y + 96, COLOR_BLUE);
        graphics.fill(x + 80, y + 68, x + 82, y + 96, COLOR_BLUE);
        graphics.fill(x + 62, y + 56, x + 70, y + 68, COLOR_BLUE);
        graphics.fill(x + 64, y + 58, x + 68, y + 68, 0xFF0C1118);

        // Five column stages.
        graphics.fill(x + 61, y + 12, x + 71, y + 58, 0xFF16202C);
        graphics.fill(x + 63, y + 14, x + 69, y + 56, 0xFF0C1118);
        for (int i = 0; i < 5; i++)
        {
            int stageY = y + 18 + i * 8;
            graphics.fill(x + 61, stageY, x + 71, stageY + 2, COLOR_BLUE);
        }

        // Still head and overhead thermometer.
        graphics.fill(x + 59, y + 6, x + 101, y + 18, 0xFF16202C);
        graphics.fill(x + 59, y + 6, x + 101, y + 8, COLOR_BLUE);
        graphics.fill(x + 59, y + 16, x + 101, y + 18, COLOR_BLUE);
        graphics.fill(x + 94, y + 0, x + 98, y + 14, COLOR_GOLD);
        graphics.fill(x + 91, y + 12, x + 101, y + 20, COLOR_GOLD);
        graphics.fill(x + 93, y + 14, x + 99, y + 18, COLOR_RED);

        // Vapour line into the side-mounted condenser.
        graphics.fill(x + 99, y + 16, x + 101, y + 32, COLOR_BLUE);
        graphics.fill(x + 101, y + 30, x + 150, y + 32, COLOR_BLUE);
        graphics.fill(x + 150, y + 28, x + 212, y + 48, 0xFF16202C);
        graphics.fill(x + 152, y + 30, x + 210, y + 46, 0xFF1A3040);
        for (int i = 0; i < 4; i++)
            graphics.fill(x + 154, y + 33 + i * 4, x + 208, y + 34 + i * 4, 0x805BCFF0);
        graphics.fill(x + 150, y + 28, x + 212, y + 30, COLOR_BLUE);
        graphics.fill(x + 150, y + 46, x + 212, y + 48, COLOR_BLUE);
        graphics.fill(x + 146, y + 34, x + 148, y + 46, COLOR_BLUE);
        graphics.fill(x + 143, y + 34, x + 148, y + 36, COLOR_BLUE);
        graphics.fill(x + 204, y + 34, x + 206, y + 46, COLOR_BLUE);
        graphics.fill(x + 206, y + 44, x + 211, y + 46, COLOR_BLUE);

        // Receiver line and flask.
        graphics.fill(x + 210, y + 46, x + 212, y + 70, COLOR_BLUE);
        graphics.fill(x + 212, y + 68, x + 234, y + 70, COLOR_BLUE);
        graphics.fill(x + 226, y + 70, x + 228, y + 84, COLOR_BLUE);
        graphics.fill(x + 218, y + 84, x + 250, y + 106, 0xFF16202C);
        graphics.fill(x + 220, y + 86, x + 248, y + 104, 0xFF0C1118);
        graphics.fill(x + 222, y + 94, x + 246, y + 104, 0xC060E080);
        graphics.fill(x + 222, y + 94, x + 246, y + 96, COLOR_GREEN);
        graphics.fill(x + 218, y + 84, x + 250, y + 86, COLOR_GREEN);
        graphics.fill(x + 218, y + 104, x + 250, y + 106, COLOR_GREEN);
        graphics.fill(x + 218, y + 84, x + 220, y + 106, COLOR_GREEN);
        graphics.fill(x + 248, y + 84, x + 250, y + 106, COLOR_GREEN);

        // Falling distillate.
        for (int i = 0; i < 3; i++)
        {
            int dropY = y + 46 + (script.elapsedTicks() * 2 + i * 12) % 36;
            graphics.fill(x + 226, dropY, x + 228, dropY + 3, COLOR_BLUE);
        }

        drawBalanceBars(graphics, x + 266, y + 14);
    }

    private void drawBalanceBars(GuiGraphics graphics, int x, int y)
    {
        int[] colors = {COLOR_GOLD, COLOR_GREEN, COLOR_BLUE, COLOR_RED};
        int[] fills = {22, 30, 18, 26};
        for (int i = 0; i < colors.length; i++)
        {
            int barY = y + i * 14;
            graphics.fill(x, barY, x + 48, barY + 8, 0xFF16202C);
            graphics.fill(x + 1, barY + 1, x + 1 + fills[i], barY + 7, colors[i]);
            graphics.fill(x, barY, x + 48, barY + 1, 0xFF2C3A4E);
        }
    }

    private void drawHazardScene(GuiGraphics graphics, int x, int y)
    {
        for (int i = 0; i < CLASS_KEYS.length; i++) drawClassCard(graphics, x, y, i);

        PonderScript.Focus focus = script.step().focus();

        // Source vessel.
        graphics.fill(x + 258, y + 28, x + 266, y + 36, COLOR_BLUE);
        graphics.fill(x + 240, y + 36, x + 284, y + 70, 0xFF16202C);
        graphics.fill(x + 242, y + 38, x + 282, y + 68, 0xFF0C1118);
        graphics.fill(x + 244, y + 54, x + 280, y + 66, 0xC04A78E0);
        graphics.fill(x + 244, y + 54, x + 280, y + 56, COLOR_BLUE);
        graphics.fill(x + 240, y + 36, x + 284, y + 38, COLOR_BLUE);
        graphics.fill(x + 240, y + 68, x + 284, y + 70, COLOR_BLUE);

        if (focus == PonderScript.Focus.CORROSIVE_GAS
                || focus == PonderScript.Focus.ASPHYXIANT)
            drawGasCloud(graphics, x, y, focus == PonderScript.Focus.CORROSIVE_GAS);

        drawProtectionRow(graphics, x, y);
    }

    private void drawClassCard(GuiGraphics graphics, int x, int y, int index)
    {
        int cardX = x + 10 + (index % 2) * 104;
        int cardY = y + 8 + (index / 2) * 34;
        graphics.fill(cardX, cardY, cardX + 96, cardY + 28, 0xFF10151D);
        graphics.fill(cardX, cardY, cardX + 96, cardY + 1, 0xFF334155);
        graphics.fill(cardX, cardY + 27, cardX + 96, cardY + 28, 0xFF334155);
        graphics.fill(cardX, cardY, cardX + 2, cardY + 28, COLOR_RED);
        String label = font.plainSubstrByWidth(
                Component.translatable(CLASS_KEYS[index]).getString(), 88);
        graphics.drawString(font, label, cardX + 5, cardY + 4, COLOR_TEXT, false);
    }

    private void drawGasCloud(GuiGraphics graphics, int x, int y, boolean corrosive)
    {
        int color = corrosive ? 0x5060E080 : 0x50C0C8D0;
        int drift = script.elapsedTicks() % 20 < 10 ? 0 : 2;
        graphics.fill(x + 236 + drift, y + 14, x + 264 + drift, y + 30, color);
        graphics.fill(x + 250, y + 10, x + 292, y + 24, color);
        graphics.fill(x + 276 - drift, y + 18, x + 310 - drift, y + 34, color);
        graphics.fill(x + 246, y + 26, x + 288, y + 38, color);
        graphics.fill(x + 264, y + 6, x + 300, y + 20, color);
    }

    private void drawProtectionRow(GuiGraphics graphics, int x, int y)
    {
        int top = y + 82;

        // Armor with a partly drained durability bar.
        graphics.fill(x + 226, top, x + 250, top + 20, 0xFF16202C);
        graphics.fill(x + 230, top + 3, x + 246, top + 17, 0xFF4A78E0);
        graphics.fill(x + 226, top + 3, x + 230, top + 10, 0xFF4A78E0);
        graphics.fill(x + 246, top + 3, x + 250, top + 10, 0xFF4A78E0);
        graphics.fill(x + 226, top + 21, x + 250, top + 23, 0xFF334155);
        graphics.fill(x + 226, top + 21, x + 236, top + 23, COLOR_GREEN);

        // Gas mask that the mod does not have: crossed out.
        graphics.fill(x + 258, top + 2, x + 280, top + 18, 0xFFC0C8D0);
        graphics.fill(x + 262, top + 6, x + 266, top + 10, 0xFF16202C);
        graphics.fill(x + 272, top + 6, x + 276, top + 10, 0xFF16202C);
        graphics.fill(x + 258, top + 9, x + 280, top + 11, COLOR_RED);
        graphics.fill(x + 258, top + 14, x + 280, top + 16, COLOR_RED);

        // Alkali bottle for neutralizing acid spills.
        graphics.fill(x + 284, top + 2, x + 300, top + 22, 0xFF16202C);
        graphics.fill(x + 286, top + 6, x + 298, top + 20, COLOR_GREEN);
        graphics.fill(x + 290, top + 0, x + 294, top + 4, 0xFFC0C8D0);

        // Server config panel for per-class limits.
        graphics.fill(x + 303, top + 2, x + 319, top + 20, 0xFF16202C);
        graphics.fill(x + 305, top + 5, x + 317, top + 7, COLOR_BLUE);
        graphics.fill(x + 305, top + 9, x + 317, top + 11, 0xFF334155);
        graphics.fill(x + 305, top + 13, x + 310, top + 15, COLOR_BLUE);
        graphics.fill(x + 305, top + 17, x + 317, top + 19, 0xFF334155);
    }

    // ------------------------------------------------------------ highlight

    private record Hotspot(int x, int y, int width, int height)
    {
    }

    private void drawFocus(GuiGraphics graphics, int x, int y)
    {
        List<Hotspot> boxes = hotspots(script.step().focus(), x, y);
        int phase = script.elapsedTicks() % 20;
        int alpha = phase < 10 ? 0xC0 : 0x80;
        int color = (alpha << 24) | 0xF5D04E;
        for (int i = 0; i < boxes.size(); i++)
        {
            Hotspot box = boxes.get(i);
            drawHighlightBox(graphics, box, color);
            if (i == 0) drawPointer(graphics, box, color, x, y);
        }
    }

    private static void drawHighlightBox(GuiGraphics graphics, Hotspot box, int color)
    {
        graphics.fill(box.x, box.y, box.x + box.width, box.y + box.height, 0x18F5D04E);
        graphics.fill(box.x, box.y, box.x + box.width, box.y + 1, color);
        graphics.fill(box.x, box.y + box.height - 1, box.x + box.width, box.y + box.height, color);
        graphics.fill(box.x, box.y, box.x + 1, box.y + box.height, color);
        graphics.fill(box.x + box.width - 1, box.y, box.x + box.width, box.y + box.height, color);
    }

    private static void drawPointer(GuiGraphics graphics, Hotspot box, int color, int sceneX, int sceneY)
    {
        int centerX = box.x + box.width / 2;
        if (box.y - 12 > sceneY + 2)
        {
            graphics.fill(centerX - 1, box.y - 12, centerX + 1, box.y - 4, color);
            graphics.fill(centerX - 5, box.y - 7, centerX + 6, box.y - 4, color);
            graphics.fill(centerX - 2, box.y - 4, centerX + 3, box.y - 1, color);
        }
        else
        {
            int bottom = box.y + box.height;
            graphics.fill(centerX - 1, bottom + 4, centerX + 1, bottom + 12, color);
            graphics.fill(centerX - 5, bottom + 4, centerX + 6, bottom + 7, color);
            graphics.fill(centerX - 2, bottom + 1, centerX + 3, bottom + 4, color);
        }
    }

    private static void drawUpArrow(GuiGraphics graphics, int x, int fromY, int toY, int color)
    {
        graphics.fill(x - 1, toY + 6, x + 1, fromY, color);
        graphics.fill(x - 6, toY + 3, x + 7, toY + 6, color);
        graphics.fill(x - 3, toY, x + 4, toY + 3, color);
    }

    private List<Hotspot> hotspots(PonderScript.Focus focus, int x, int y)
    {
        return switch (focus)
        {
            case MANTLE -> List.of(new Hotspot(x + 136, y + 82, 72, 28));
            case VESSEL -> List.of(new Hotspot(x + 142, y + 40, 60, 52));
            case THERMOMETER -> List.of(new Hotspot(x + 160, y + 8, 60, 44));
            case TEMPERATURE -> List.of(new Hotspot(x + 160, y + 8, 72, 102));
            case HEAT_LIMIT -> List.of(new Hotspot(x + 210, y + 32, 68, 80));
            case BOILING_FLASK -> List.of(new Hotspot(x + 44, y + 54, 50, 56));
            case COLUMN -> List.of(new Hotspot(x + 56, y + 8, 24, 54));
            case STILL_HEAD -> List.of(new Hotspot(x + 54, y + 0, 52, 36));
            case CONDENSER -> List.of(new Hotspot(x + 144, y + 24, 74, 28));
            case RECEIVER -> List.of(new Hotspot(x + 212, y + 66, 44, 44));
            case BALANCE -> List.of(new Hotspot(x + 262, y + 10, 56, 62));
            case TOXIC_CLASSES -> List.of(
                    cardHotspot(x, y, 0), cardHotspot(x, y, 1),
                    cardHotspot(x, y, 2), cardHotspot(x, y, 3),
                    cardHotspot(x, y, 4), cardHotspot(x, y, 5));
            case CORROSIVE_GAS -> List.of(
                    cardHotspot(x, y, 0), new Hotspot(x + 232, y + 4, 84, 66));
            case ASPHYXIANT -> List.of(
                    cardHotspot(x, y, 1), new Hotspot(x + 232, y + 4, 84, 66));
            case NERVE_FLUORIDE -> List.of(cardHotspot(x, y, 2), cardHotspot(x, y, 3));
            case LUNG_SYSTEMIC -> List.of(cardHotspot(x, y, 4), cardHotspot(x, y, 5));
            case PROTECTION -> List.of(new Hotspot(x + 220, y + 76, 102, 30));
        };
    }

    private static Hotspot cardHotspot(int x, int y, int index)
    {
        return new Hotspot(x + 10 + (index % 2) * 104, y + 8 + (index / 2) * 34, 96, 28);
    }
}
