package com.chemical.client;

import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.PressureModel;
import com.chemical.chemistry.diagnostics.DeviceDiagnostics;
import com.chemical.chemistry.diagnostics.DeviceKind;
import com.chemical.chemistry.diagnostics.DeviceObservation;
import com.chemical.chemistry.diagnostics.DeviceStatus;
import com.chemical.container.IChemicalContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.common.MinecraftForge;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * P2.9 (first version): the world-in gauge readout.
 *
 * <p>When the player's crosshair hits a {@link VesselBlockEntity} within
 * {@value #REACH} blocks and that vessel carries a thermometer / gauge
 * attachment, a small client-side HUD panel shows the three readings built by
 * {@link GaugeFormat}: temperature, pressure and the mass-weighted purity of
 * the contents. P2.9b anchors the panel to the bottom-left corner (see
 * {@link #panelY(int)}), clear of the top-left {@link TopologyOverlay}.</p>
 *
 * <p>V10.2/UX-017: the same snapshot is also run through
 * {@link DeviceDiagnostics}. Always-visible safety rows (overpressure, poisoning,
 * any critical status) are rendered above the three readings as a message row
 * ("what happened", {@link DeviceStatus#messageKey()}) immediately followed by
 * its action row ("what to do", {@link DeviceStatus#actionKey()}), both clipped
 * to the panel, and grow the panel upwards so the reading block stays anchored
 * above the hotbar.</p>
 *
 * <p>Client-only and strictly read-only: it reads the block entity snapshot the
 * server already syncs (attachments and container NBT) plus
 * {@link PressureModel#pressureKpa(IChemicalContainer)}; it never mutates the
 * vessel, never sends a packet and never touches server state. The hook is
 * installed from the existing {@code FMLClientSetupEvent} client setup (see
 * {@code ChemicalMod#clientSetup}) and mirrors the {@code RenderGuiEvent.Post}
 * pattern of {@link TopologyOverlay}.</p>
 */
public final class GaugeOverlay
{
    /** How far (blocks) the crosshair may reach to select a vessel. */
    public static final double REACH = 8.0;

    private static final int PANEL_X = 6;
    private static final int PANEL_WIDTH = 96;
    /** Upper bound for a grown panel; longer text wraps instead of widening further. */
    private static final int MAX_PANEL_WIDTH = 320;
    private static final int LINE_HEIGHT = 10;
    private static final int PADDING = 4;
    /** Height of the base (three reading) HUD panel in pixels (also used by the placement test). */
    static final int PANEL_HEIGHT = PADDING + 3 * LINE_HEIGHT + PADDING - 2;
    /** Distance kept from the top edge when the window is too short. */
    private static final int MARGIN = 6;
    /** Clearance below the panel, so it never touches the hotbar. */
    private static final int BOTTOM_MARGIN = 40;

    private static final int COLOR_BACKGROUND = 0xB010151D;
    private static final int COLOR_BORDER = 0xFF2F4157;
    private static final int COLOR_TEMPERATURE = 0xFFFFD080;
    private static final int COLOR_PRESSURE = 0xFF80D0FF;
    private static final int COLOR_PURITY = 0xFFA0E0A0;
    private static final int COLOR_SAFETY = 0xFFFF7070;
    private static final int[] LINE_COLORS = {COLOR_TEMPERATURE, COLOR_PRESSURE, COLOR_PURITY};

    private static boolean installed;

    private GaugeOverlay()
    {
    }

    /** Installs the HUD hook once; safe to call repeatedly. */
    public static void install()
    {
        if (installed) return;
        installed = true;
        // V3.2: the gauge is the first reader of the client unit preference, so
        // the existing client setup entry point also installs the persisted
        // preference and the /chemical units client command (idempotent).
        UnitPreferences.install();
        MinecraftForge.EVENT_BUS.addListener(GaugeOverlay::onRenderGui);
    }

    private static void onRenderGui(RenderGuiEvent.Post event)
    {
        GuiGraphics graphics = event.getGuiGraphics();
        if (graphics == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || minecraft.level == null) return;
        if (minecraft.screen != null || minecraft.options.hideGui) return;
        VesselBlockEntity vessel = lookedAtVessel(minecraft, event.getPartialTick());
        // P3b-2: use the active-definition-aware attachment check so a saved
        // thermometer whose definition is gone hides the HUD readout instead of
        // leaking the inactive official apparatus on the client.
        if (vessel == null || !(vessel.hasAttachment("thermometer") || vessel.hasAttachment("gauge")))
            return;
        IChemicalContainer container = vessel.getContainer();
        if (container == null) return;
        double pressure = PressureModel.pressureKpa(container);
        List<DeviceStatus> statuses = DeviceDiagnostics.inspect(observation(container));
        List<String> lines = new ArrayList<>(GaugeFormat.safetyLines(statuses,
                status -> Component.translatable(status.messageKey()).getString(),
                status -> Component.translatable(status.actionKey()).getString()));
        int safetyCount = lines.size();
        lines.addAll(GaugeFormat.lines(container, pressure,
                Component.translatable("chemical.hud.purity").getString()));
        render(graphics, minecraft, lines, safetyCount);
    }

    /**
     * V10.2: the pure observation of a looked-at vessel. Temperature, pressure,
     * sealed state and the mass/capacity fill come from the synced container
     * snapshot; flow/power/toxicity are not inferred here yet and stay at their
     * safe defaults (the client never guesses server faults it cannot see).
     */
    static DeviceObservation observation(IChemicalContainer container)
    {
        double capacity = container.getCapacity();
        double mass = container.getTotalMass();
        double fill = capacity > 0.0 && Double.isFinite(mass)
                ? Math.max(0.0, Math.min(1.0, mass / capacity)) : Double.NaN;
        return new DeviceObservation(DeviceKind.REACTOR,
                PressureModel.pressureKpa(container),
                container.getTemperature(),
                container.isSealed(),
                fill,
                false,
                true,
                false,
                false,
                false);
    }

    /**
     * The vessel under the crosshair within {@link #REACH} blocks, or null.
     * The raycast only reads the client level; it has no side effects.
     */
    public static VesselBlockEntity lookedAtVessel(Minecraft minecraft, float partialTick)
    {
        if (minecraft == null || minecraft.player == null || minecraft.level == null) return null;
        HitResult hit = minecraft.player.pick(REACH, partialTick, false);
        if (hit instanceof BlockHitResult blockHit
                && minecraft.level.getBlockEntity(blockHit.getBlockPos()) instanceof VesselBlockEntity vessel)
            return vessel;
        return null;
    }

    private static void render(GuiGraphics graphics, Minecraft minecraft, List<String> lines,
                               int safetyCount)
    {
        int screenWidth = minecraft.getWindow().getGuiScaledWidth();
        int screenHeight = minecraft.getWindow().getGuiScaledHeight();
        ToIntFunction<String> width = text -> minecraft.font.width(text);
        int panelWidth = panelWidth(lines, width, screenWidth);
        int contentWidth = Math.max(1, panelWidth - 2 * PADDING);
        List<WrappedLine> wrapped = wrapLines(lines, safetyCount, width, contentWidth);
        int top = panelY(screenHeight, wrapped.size());
        graphics.fill(PANEL_X, top, PANEL_X + panelWidth, top + panelHeight(wrapped.size()),
                COLOR_BACKGROUND);
        graphics.fill(PANEL_X, top, PANEL_X + 1, top + panelHeight(wrapped.size()), COLOR_BORDER);
        int y = top + PADDING;
        for (WrappedLine line : wrapped)
        {
            graphics.drawString(minecraft.font, line.text(), PANEL_X + PADDING, y,
                    line.color(), false);
            y += LINE_HEIGHT;
        }
    }

    private record WrappedLine(String text, int color)
    {
    }

    /**
     * Chooses a panel width that shows the formatter's text without clipping.
     * The panel grows for long safety rows up to {@link #MAX_PANEL_WIDTH}, then
     * wraps; it never grows past the current screen. Pure so the width choice
     * can be covered without a client.
     */
    static int panelWidth(List<String> lines, ToIntFunction<String> width, int screenWidth)
    {
        int naturalContent = 0;
        if (lines != null && width != null)
        {
            for (String line : lines)
                if (line != null) naturalContent = Math.max(naturalContent, width.applyAsInt(line));
        }
        int desired = Math.max(PANEL_WIDTH, naturalContent + 2 * PADDING);
        int available = Math.max(32, screenWidth - 2 * PANEL_X);
        return Math.min(Math.min(desired, MAX_PANEL_WIDTH), available);
    }

    /**
     * Wraps one line on whitespace (or, for an oversized token, between code
     * points) so the full text is rendered at the chosen content width.
     * Spaces at the wrap point are not repeated, and no other character is
     * dropped.
     */
    static List<String> wrapLine(String text, ToIntFunction<String> width, int maxWidth)
    {
        List<String> result = new ArrayList<>();
        if (text == null || text.isEmpty())
        {
            result.add("");
            return result;
        }
        int limit = Math.max(1, maxWidth);
        int start = 0;
        while (start < text.length())
        {
            int end = start;
            int lastGood = start;
            int lastSpace = -1;
            while (end < text.length())
            {
                int codePoint = text.codePointAt(end);
                int next = end + Character.charCount(codePoint);
                if (width.applyAsInt(text.substring(start, next)) > limit) break;
                end = next;
                lastGood = end;
                if (Character.isWhitespace(codePoint)) lastSpace = next;
            }
            if (lastGood == start)
            {
                // A single code point wider than the limit: emit it rather
                // than looping forever; normal text never reaches this path.
                int next = start + Character.charCount(text.codePointAt(start));
                result.add(text.substring(start, next));
                start = next;
                continue;
            }
            int cut = lastGood;
            if (end < text.length() && lastSpace > start) cut = lastSpace;
            result.add(text.substring(start, cut).stripTrailing());
            start = cut;
            while (start < text.length() && Character.isWhitespace(text.codePointAt(start)))
                start += Character.charCount(text.codePointAt(start));
        }
        return result;
    }

    private static List<WrappedLine> wrapLines(List<String> lines, int safetyCount,
                                               ToIntFunction<String> width, int contentWidth)
    {
        List<WrappedLine> wrapped = new ArrayList<>();
        for (int index = 0; index < lines.size(); index++)
        {
            int color = index < safetyCount
                    ? COLOR_SAFETY
                    : LINE_COLORS[Math.max(0, index - safetyCount) % LINE_COLORS.length];
            for (String part : wrapLine(lines.get(index), width, contentWidth))
                wrapped.add(new WrappedLine(part, color));
        }
        return wrapped;
    }

    /** Panel height for a line count, growing upwards for safety rows. */
    static int panelHeight(int lineCount)
    {
        return PADDING + Math.max(0, lineCount) * LINE_HEIGHT + PADDING - 2;
    }

    /**
     * Top edge of the panel for a GUI-scaled screen height. P2.9b moves the
     * readout from the top-left corner (where {@link TopologyOverlay} lives at
     * 6,6) to the bottom-left, just above the hotbar: {@code height - 76} for
     * the normal 36 px panel. Pure so JUnit can cover the placement without a
     * client.
     */
    static int panelY(int screenHeight)
    {
        return panelY(screenHeight, 3);
    }

    /** V10.2: bottom-anchored top edge for {@code lineCount} rendered lines. */
    static int panelY(int screenHeight, int lineCount)
    {
        return Math.max(MARGIN, screenHeight - BOTTOM_MARGIN - panelHeight(lineCount));
    }
}
