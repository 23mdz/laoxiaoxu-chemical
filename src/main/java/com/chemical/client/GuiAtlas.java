package com.chemical.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * V12: UV layout of the 256x256 GUI atlas ({@code textures/gui/atlas.png}).
 *
 * <p>The atlas is drawn from the test fixture
 * {@code src/test/resources/art/gui_spec.json}; the constants below mirror that spec and
 * {@code GuiAtlasTest} fails when the two drift apart. The legacy
 * {@code textures/gui/reactor.png} and {@code machine.png} paths stay in the
 * jar untouched for resource packs, but the screens draw from the atlas.</p>
 *
 * <p>All coordinates are texture pixels in the 256x256 atlas. The helper
 * methods only call {@link GuiGraphics#blit(ResourceLocation, int, int, int,
 * int, int, int, int, int)}, so no layout or interaction code changes.</p>
 */
public final class GuiAtlas
{
    public static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath("chemical", "textures/gui/atlas.png");
    public static final int TEXTURE_SIZE = 256;

    /** Full one-screen reactor background (176x166, same geometry as reactor.png). */
    public static final int REACTOR_X = 0;
    public static final int REACTOR_Y = 0;
    public static final int REACTOR_W = 176;
    public static final int REACTOR_H = 166;

    /** Generic 9-slice panel: 1 px #2F4157 dark border + #5C7797 inner highlight, 8 px corners. */
    public static final int PANEL_X = 176;
    public static final int PANEL_Y = 0;
    public static final int PANEL_W = 32;
    public static final int PANEL_H = 32;
    public static final int PANEL_MARGIN = 8;

    /** 18x18 inventory slot with a 16x16 inner area. */
    public static final int SLOT_X = 208;
    public static final int SLOT_Y = 0;
    public static final int SLOT_W = 18;
    public static final int SLOT_H = 18;

    /** 16x16 button, 9-slice with 4 px corners. */
    public static final int BUTTON_X = 176;
    public static final int BUTTON_Y = 32;
    public static final int BUTTON_W = 16;
    public static final int BUTTON_H = 16;
    public static final int BUTTON_MARGIN = 4;

    /** 163x24 slider well (machine.png rows at y=30 and y=60). */
    public static final int WELL_X = 0;
    public static final int WELL_Y = 166;
    public static final int WELL_W = 163;
    public static final int WELL_H = 24;

    /** 16x16 status icons with shape redundancy (square / triangle / cross). */
    public static final int ICON_RUN_X = 0;
    public static final int ICON_ALARM_X = 16;
    public static final int ICON_FAULT_X = 32;
    public static final int ICON_Y = 190;
    public static final int ICON_W = 16;
    public static final int ICON_H = 16;

    /** GUI colour tokens from ART-STYLE-GUIDE section 2.6 + appendix E (ARGB). */
    public static final int COLOR_BG = 0xFF10151D;
    public static final int COLOR_PANEL = 0xFF181E28;
    public static final int COLOR_ROW = 0xFF121821;
    public static final int COLOR_BORDER = 0xFF2F4157;
    public static final int COLOR_BORDER_HI = 0xFF5C7797;

    private GuiAtlas()
    {
    }

    /** Blit one region at its native size. */
    public static void blit(GuiGraphics graphics, int x, int y,
                            int regionX, int regionY, int width, int height)
    {
        graphics.blit(TEXTURE, x, y, regionX, regionY, width, height, TEXTURE_SIZE, TEXTURE_SIZE);
    }

    /** ReactorScreen background: one blit of the full 176x166 panel. */
    public static void blitReactorPanel(GuiGraphics graphics, int x, int y)
    {
        blit(graphics, x, y, REACTOR_X, REACTOR_Y, REACTOR_W, REACTOR_H);
    }

    /** MachineSettingsScreen panel + the two legacy slider wells. */
    public static void blitMachinePanel(GuiGraphics graphics, int x, int y, int width, int height)
    {
        blitNineSlice(graphics, PANEL_X, PANEL_Y, PANEL_W, PANEL_H, PANEL_MARGIN,
                x, y, width, height);
        blit(graphics, x + 7, y + 30, WELL_X, WELL_Y, WELL_W, WELL_H);
        blit(graphics, x + 7, y + 60, WELL_X, WELL_Y, WELL_W, WELL_H);
    }

    /** ControllerScreen background: 340x240 composed from the 32x32 9-slice. */
    public static void blitPanel(GuiGraphics graphics, int x, int y, int width, int height)
    {
        blitNineSlice(graphics, PANEL_X, PANEL_Y, PANEL_W, PANEL_H, PANEL_MARGIN,
                x, y, width, height);
    }

    /**
     * Draw a 9-slice region: four corners, tiled edges and tiled centre. The
     * region must be at least {@code margin * 2} in both directions.
     */
    public static void blitNineSlice(GuiGraphics graphics,
                                     int regionX, int regionY, int regionW, int regionH, int margin,
                                     int x, int y, int width, int height)
    {
        if (width < margin * 2 || height < margin * 2)
        {
            blit(graphics, x, y, regionX, regionY, width, height);
            return;
        }
        int innerW = regionW - margin * 2;
        int innerH = regionH - margin * 2;
        int innerTargetW = width - margin * 2;
        int innerTargetH = height - margin * 2;

        blit(graphics, x, y, regionX, regionY, margin, margin);
        blit(graphics, x + width - margin, y, regionX + regionW - margin, regionY, margin, margin);
        blit(graphics, x, y + height - margin, regionX, regionY + regionH - margin, margin, margin);
        blit(graphics, x + width - margin, y + height - margin,
                regionX + regionW - margin, regionY + regionH - margin, margin, margin);

        for (int ox = 0; ox < innerTargetW; ox += innerW)
        {
            int seg = Math.min(innerW, innerTargetW - ox);
            blit(graphics, x + margin + ox, y, regionX + margin, regionY, seg, margin);
            blit(graphics, x + margin + ox, y + height - margin,
                    regionX + margin, regionY + regionH - margin, seg, margin);
        }
        for (int oy = 0; oy < innerTargetH; oy += innerH)
        {
            int seg = Math.min(innerH, innerTargetH - oy);
            blit(graphics, x, y + margin + oy, regionX, regionY + margin, margin, seg);
            blit(graphics, x + width - margin, y + margin + oy,
                    regionX + regionW - margin, regionY + margin, margin, seg);
        }
        for (int oy = 0; oy < innerTargetH; oy += innerH)
        {
            int segH = Math.min(innerH, innerTargetH - oy);
            for (int ox = 0; ox < innerTargetW; ox += innerW)
            {
                int segW = Math.min(innerW, innerTargetW - ox);
                blit(graphics, x + margin + ox, y + margin + oy,
                        regionX + margin, regionY + margin, segW, segH);
            }
        }
    }
}
