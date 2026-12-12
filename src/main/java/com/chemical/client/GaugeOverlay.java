package com.chemical.client;

import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.PressureModel;
import com.chemical.container.IChemicalContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.common.MinecraftForge;

import java.util.List;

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
    private static final int PANEL_WIDTH = 84;
    private static final int LINE_HEIGHT = 10;
    private static final int PADDING = 4;
    /** Height of the HUD panel in pixels (also used by the placement test). */
    static final int PANEL_HEIGHT = PADDING + 3 * LINE_HEIGHT + PADDING - 2;
    /** Distance kept from the top edge when the window is too short. */
    private static final int MARGIN = 6;
    /** Clearance below the panel, so it never touches the hotbar. */
    private static final int BOTTOM_MARGIN = 40;

    private static final int COLOR_BACKGROUND = 0xB010151D;
    private static final int COLOR_BORDER = 0xFF5577AA;
    private static final int COLOR_TEMPERATURE = 0xFFFFD080;
    private static final int COLOR_PRESSURE = 0xFF80D0FF;
    private static final int COLOR_PURITY = 0xFFA0E0A0;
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
        if (vessel == null || !GaugeFormat.hasTemperatureGauge(vessel.getAttachments())) return;
        IChemicalContainer container = vessel.getContainer();
        if (container == null) return;
        render(graphics, minecraft, GaugeFormat.lines(container, PressureModel.pressureKpa(container)));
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

    private static void render(GuiGraphics graphics, Minecraft minecraft, List<String> lines)
    {
        int top = panelY(minecraft.getWindow().getGuiScaledHeight());
        graphics.fill(PANEL_X, top, PANEL_X + PANEL_WIDTH, top + PANEL_HEIGHT, COLOR_BACKGROUND);
        graphics.fill(PANEL_X, top, PANEL_X + 1, top + PANEL_HEIGHT, COLOR_BORDER);
        int y = top + PADDING;
        for (int index = 0; index < lines.size(); index++)
        {
            graphics.drawString(minecraft.font, lines.get(index), PANEL_X + PADDING, y,
                    LINE_COLORS[index % LINE_COLORS.length], false);
            y += LINE_HEIGHT;
        }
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
        return Math.max(MARGIN, screenHeight - BOTTOM_MARGIN - PANEL_HEIGHT);
    }
}
