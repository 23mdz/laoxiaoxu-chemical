package com.chemical.client;

import com.chemical.api.Substance;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.route.Route;
import com.chemical.reaction.route.RouteBrowser;
import com.chemical.reaction.route.RouteConditions;
import com.chemical.reaction.route.RouteResult;
import com.chemical.reaction.route.RouteStep;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Route browser screen (P3.6-4).
 *
 * <p>Shows the routes the reaction network computes for a target: one target at
 * a time, one route at a time, the ordered steps as a tree and the raw
 * materials/intermediates of that route. <b>Basic</b> mode keeps the chemistry
 * ("substance + substance -> step -> substance"); <b>Advanced</b> adds the
 * condition window, catalyst charge, channel id and enthalpy of every step for
 * players who want the process detail.</p>
 *
 * <p>Everything is read from {@link RouteBrowser} on the client, so the screen
 * follows data packs exactly like the rest of the mod. The screen is opened from
 * the lab manual. It is deliberately constructed so
 * {@link #buildControlsForTest()} works without a running level (used by
 * {@link ClientRenderSelfTest}).</p>
 */
public final class RouteScreen extends Screen
{
    private static final int PANEL_WIDTH = 460;
    private static final int PANEL_HEIGHT = 272;
    private static final int LINE_HEIGHT = 10;
    private static final int BODY_MAX_LINES = 18;
    private static final int UI_TARGETS = 4;
    private static final int UI_ROUTES = 4;
    private static final int UI_TARGET_LIMIT = 30;

    private int panelX;
    private int panelY;
    private int controlsBuilt;
    private boolean controlsInstalled;
    private boolean advanced;

    private Button previousTarget;
    private Button nextTarget;
    private Button previousRoute;
    private Button nextRoute;
    private Button modeButton;
    private Button closeButton;

    private RouteBrowser browser;
    private List<RouteResult> targets;
    private int targetIndex;
    private int routeIndex;

    public RouteScreen()
    {
        super(Component.translatable("chemical.route.title"));
    }

    /** Opens the browser; called from the lab manual. */
    public static void open()
    {
        Minecraft.getInstance().setScreen(new RouteScreen());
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

    /**
     * Client render self-test: computes the route targets from the loaded data
     * and returns how many are shown. Exercises the real route browser on the
     * client thread (no render/font needed).
     */
    public int prepareForTest()
    {
        ensureData();
        return targets == null ? 0 : targets.size();
    }

    /** Number of routes computed for the first UI target, for the render smoke test. */
    public int routeCountForTest()
    {
        ensureData();
        if (targets == null || targets.isEmpty()) return 0;
        return targets.get(0).routes().size();
    }

    /** Step count of the first route of the first target, for the render smoke test. */
    public int stepCountForTest()
    {
        ensureData();
        Route route = currentRoute();
        return route == null ? 0 : route.stepCount();
    }

    // ------------------------------------------------------------------ init

    @Override
    protected void init()
    {
        super.init();
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - PANEL_HEIGHT) / 2;
        ensureData();
        controlsInstalled = false;
        installControls();
        updateControls();
    }

    private void ensureData()
    {
        if (targets != null) return;
        try
        {
            browser = RouteBrowser.fromRegistry();
            targets = browser.interestingTargets(UI_TARGETS, UI_ROUTES, UI_TARGET_LIMIT);
        }
        catch (RuntimeException e)
        {
            browser = null;
            targets = List.of();
        }
        targetIndex = 0;
        routeIndex = 0;
    }

    private void installControls()
    {
        if (controlsInstalled) return;
        controlsInstalled = true;
        controlsBuilt = 0;
        int y = panelY + PANEL_HEIGHT - 26;
        int x = panelX + 8;

        previousTarget = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.route.prev_target"), b -> stepTarget(-1))
                .bounds(x, y, 64, 18).build());
        controlsBuilt++;
        nextTarget = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.route.next_target"), b -> stepTarget(1))
                .bounds(x + 68, y, 64, 18).build());
        controlsBuilt++;
        previousRoute = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.route.prev_route"), b -> stepRoute(-1))
                .bounds(x + 140, y, 64, 18).build());
        controlsBuilt++;
        nextRoute = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.route.next_route"), b -> stepRoute(1))
                .bounds(x + 208, y, 64, 18).build());
        controlsBuilt++;
        modeButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.route.advanced"), b -> toggleMode())
                .bounds(x + 280, y, 78, 18).build());
        controlsBuilt++;
        closeButton = addRenderableWidget(Button.builder(
                        Component.translatable("chemical.guide.close"), b -> onClose())
                .bounds(x + 366, y, 78, 18).build());
        controlsBuilt++;
        updateControls();
    }

    private void updateControls()
    {
        int targetCount = targets == null ? 0 : targets.size();
        int routeCount = currentRoutes().size();
        if (previousTarget != null) previousTarget.active = targetIndex > 0;
        if (nextTarget != null) nextTarget.active = targetIndex + 1 < targetCount;
        if (previousRoute != null) previousRoute.active = routeIndex > 0;
        if (nextRoute != null) nextRoute.active = routeIndex + 1 < routeCount;
        if (modeButton != null)
            modeButton.setMessage(Component.translatable(advanced
                    ? "chemical.route.basic" : "chemical.route.advanced"));
    }

    private void stepTarget(int delta)
    {
        if (targets == null || targets.isEmpty()) return;
        int next = Math.max(0, Math.min(targets.size() - 1, targetIndex + delta));
        if (next == targetIndex) return;
        targetIndex = next;
        routeIndex = 0;
        updateControls();
    }

    private void stepRoute(int delta)
    {
        int count = currentRoutes().size();
        if (count == 0) return;
        int next = Math.max(0, Math.min(count - 1, routeIndex + delta));
        if (next == routeIndex) return;
        routeIndex = next;
        updateControls();
    }

    private void toggleMode()
    {
        advanced = !advanced;
        updateControls();
    }

    private List<Route> currentRoutes()
    {
        if (targets == null || targets.isEmpty()) return List.of();
        return targets.get(Math.min(targetIndex, targets.size() - 1)).routes();
    }

    private Route currentRoute()
    {
        List<Route> routes = currentRoutes();
        if (routes.isEmpty()) return null;
        return routes.get(Math.min(routeIndex, routes.size() - 1));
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
        graphics.drawString(font, title, x + 10, y + 8, 0xFFF0F4FF, false);
        graphics.fill(x + 8, y + 20, x + PANEL_WIDTH - 8, y + 21, 0xFF334155);

        boolean chinese = chinese();
        int headerY = y + 26;
        if (targets == null || targets.isEmpty())
        {
            graphics.drawString(font,
                    Component.translatable("chemical.route.no_routes"), x + 10, headerY + 24,
                    0xFFF0C060, false);
            return;
        }
        RouteResult target = targets.get(Math.min(targetIndex, targets.size() - 1));
        Route route = currentRoute();
        graphics.drawString(font, Component.translatable("chemical.route.target",
                speciesName(target.target(), chinese), targetIndex + 1, targets.size()),
                x + 10, headerY, 0xFFF5D04E, false);
        if (route != null)
        {
            graphics.drawString(font, Component.translatable("chemical.route.route",
                    routeIndex + 1, currentRoutes().size(), route.stepCount()),
                    x + 10, headerY + 11, 0xFFA0C8F0, false);
        }

        List<String> lines = bodyLines(route, chinese);
        int lineY = headerY + 26;
        int shown = Math.min(lines.size(), BODY_MAX_LINES);
        for (int i = 0; i < shown; i++)
        {
            graphics.drawString(font, font.plainSubstrByWidth(lines.get(i), PANEL_WIDTH - 20),
                    x + 10, lineY + i * LINE_HEIGHT, i == 0 ? 0xFFD4DAE4 : 0xFFB8C4D4, false);
        }
    }

    private List<String> bodyLines(Route route, boolean chinese)
    {
        List<String> lines = new ArrayList<>();
        if (route == null)
        {
            lines.add(Component.translatable("chemical.route.no_routes").getString());
            return lines;
        }
        lines.add(Component.translatable("chemical.route.raw_materials",
                speciesList(route.rawMaterials(), chinese)).getString());
        if (!route.intermediates().isEmpty())
            lines.add(Component.translatable("chemical.route.intermediates",
                    speciesList(route.intermediates(), chinese)).getString());
        if (!route.catalysts().isEmpty())
            lines.add(Component.translatable("chemical.route.catalysts",
                    speciesList(route.catalysts(), chinese)).getString());
        lines.add("");

        int index = 1;
        String unbounded = Component.translatable("chemical.route.unbounded").getString();
        for (RouteStep step : route.steps())
        {
            String stepName = chinese ? step.nameZh() : step.nameEn();
            String flow = speciesList(step.inputIds(), chinese) + " -> " + stepName
                    + " -> " + speciesList(step.outputIds(), chinese);
            lines.add(Component.translatable("chemical.route.step", index).getString() + " " + flow);
            if (advanced)
            {
                String conditions = conditionText(step.conditions(), unbounded);
                if (!conditions.isEmpty())
                    lines.add("   " + Component.translatable("chemical.route.conditions", conditions).getString());
                if (!step.catalysts().isEmpty())
                    lines.add("   " + Component.translatable("chemical.route.catalysts",
                            step.describeCatalysts()).getString());
                if (step.channelId() != null)
                    lines.add("   " + Component.translatable("chemical.route.channel",
                            step.displayId()).getString());
                String enthalpy = String.format(Locale.ROOT, "%.1f", step.enthalpyKj());
                lines.add("   " + Component.translatable("chemical.route.enthalpy", enthalpy).getString());
                if (step.reversible())
                    lines.add("   " + Component.translatable("chemical.route.reversible").getString());
            }
            index++;
            if (lines.size() >= BODY_MAX_LINES) break;
        }
        return lines;
    }

    private boolean chinese()
    {
        Minecraft minecraft = this.minecraft;
        return minecraft != null && minecraft.options != null
                && minecraft.options.languageCode != null
                && minecraft.options.languageCode.toLowerCase(Locale.ROOT).startsWith("zh");
    }

    /** Display name of a substance in the current client language; ids when unknown. */
    private static String speciesName(String id, boolean chinese)
    {
        return SubstanceManager.get(id)
                .map(substance -> chinese ? nameZh(substance) : substance.nameEn())
                .orElse(id);
    }

    /**
     * P3.6-7: renders a step's condition window for the screen (and the client
     * render smoke). The marker for an unbounded side is supplied by the caller
     * from lang, so the UI never prints the {@code Double.MAX_VALUE} sentinel.
     */
    public static String conditionText(RouteConditions conditions, String unboundedMarker)
    {
        return conditions == null ? "" : conditions.summary(unboundedMarker);
    }

    private static String nameZh(Substance substance)
    {
        String name = substance.nameZh();
        return name == null || name.isBlank() ? substance.nameEn() : name;
    }

    private static String speciesList(List<String> ids, boolean chinese)
    {
        List<String> names = new ArrayList<>(ids.size());
        for (String id : ids) names.add(speciesName(id, chinese));
        return String.join(" + ", names);
    }

    @Override
    public boolean isPauseScreen()
    {
        return false;
    }
}
