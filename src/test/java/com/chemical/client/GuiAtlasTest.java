package com.chemical.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V12 GUI atlas: the 256x256 sheet, its JSON spec and the Java UV constants
 * must agree, and the three screens must draw from the atlas while the legacy
 * {@code reactor.png} / {@code machine.png} paths stay in the tree.
 */
class GuiAtlasTest
{
    private static final int BG = 0xFF10151D;
    private static final int PANEL = 0xFF181E28;
    private static final int ROW = 0xFF121821;
    private static final int BORDER = 0xFF2F4157;
    private static final int BORDER_HI = 0xFF5C7797;

    @Test
    void guiSpecMatchesJavaConstants() throws IOException
    {
        JsonObject spec = json(root().resolve("src/test/resources/art/gui_spec.json"));
        assertEquals("textures/gui/atlas.png", spec.get("texture").getAsString());
        JsonArray size = spec.getAsJsonArray("size");
        assertEquals(GuiAtlas.TEXTURE_SIZE, size.get(0).getAsInt(), "atlas width");
        assertEquals(GuiAtlas.TEXTURE_SIZE, size.get(1).getAsInt(), "atlas height");
        assertEquals("chemical:textures/gui/atlas.png", GuiAtlas.TEXTURE.toString());

        JsonObject regions = spec.getAsJsonObject("regions");
        assertRegion(regions, "reactor_panel", GuiAtlas.REACTOR_X, GuiAtlas.REACTOR_Y,
                GuiAtlas.REACTOR_W, GuiAtlas.REACTOR_H);
        assertRegion(regions, "panel", GuiAtlas.PANEL_X, GuiAtlas.PANEL_Y, GuiAtlas.PANEL_W, GuiAtlas.PANEL_H);
        assertRegion(regions, "slot", GuiAtlas.SLOT_X, GuiAtlas.SLOT_Y, GuiAtlas.SLOT_W, GuiAtlas.SLOT_H);
        assertRegion(regions, "button", GuiAtlas.BUTTON_X, GuiAtlas.BUTTON_Y, GuiAtlas.BUTTON_W, GuiAtlas.BUTTON_H);
        assertRegion(regions, "well", GuiAtlas.WELL_X, GuiAtlas.WELL_Y, GuiAtlas.WELL_W, GuiAtlas.WELL_H);
        assertRegion(regions, "icon_run", GuiAtlas.ICON_RUN_X, GuiAtlas.ICON_Y, GuiAtlas.ICON_W, GuiAtlas.ICON_H);
        assertRegion(regions, "icon_alarm", GuiAtlas.ICON_ALARM_X, GuiAtlas.ICON_Y, GuiAtlas.ICON_W, GuiAtlas.ICON_H);
        assertRegion(regions, "icon_fault", GuiAtlas.ICON_FAULT_X, GuiAtlas.ICON_Y, GuiAtlas.ICON_W, GuiAtlas.ICON_H);
        assertEquals(GuiAtlas.PANEL_MARGIN,
                regions.getAsJsonObject("panel").getAsJsonObject("nine_slice").get("margin").getAsInt());
        assertEquals(GuiAtlas.BUTTON_MARGIN,
                regions.getAsJsonObject("button").getAsJsonObject("nine_slice").get("margin").getAsInt());

        JsonObject colors = spec.getAsJsonObject("colors");
        assertEquals(GuiAtlas.COLOR_BG, argb(colors.get("bg").getAsString()), "bg token");
        assertEquals(GuiAtlas.COLOR_PANEL, argb(colors.get("panel").getAsString()), "panel token");
        assertEquals(GuiAtlas.COLOR_ROW, argb(colors.get("row").getAsString()), "row token");
        assertEquals(GuiAtlas.COLOR_BORDER, argb(colors.get("border").getAsString()), "border token");
        assertEquals(GuiAtlas.COLOR_BORDER_HI, argb(colors.get("border_hi").getAsString()),
                "border highlight token");
    }

    @Test
    void atlasIs256x256AndLegacyGuiFilesStay() throws IOException
    {
        BufferedImage atlas = image(gui("atlas.png"));
        assertEquals(256, atlas.getWidth(), "atlas width");
        assertEquals(256, atlas.getHeight(), "atlas height");
        // legacy paths are frozen: still present, still the old dimensions
        BufferedImage reactor = image(gui("reactor.png"));
        assertEquals(176, reactor.getWidth());
        assertEquals(166, reactor.getHeight());
        BufferedImage machine = image(gui("machine.png"));
        assertEquals(176, machine.getWidth());
        assertEquals(120, machine.getHeight());
        assertTrue(Files.isRegularFile(root().resolve("src/test/resources/art/previews/v12-gui-before-after.png")));
        assertTrue(Files.isRegularFile(root().resolve("src/test/resources/art/previews/v12-gui-atlas-preview.png")));
    }

    @Test
    void atlasRegionsCarryTheFrozenGuiTokens() throws IOException
    {
        BufferedImage atlas = image(gui("atlas.png"));
        // reactor panel: same 176x166 geometry as the old reactor.png
        assertEquals(BORDER, atlas.getRGB(0, 0), "reactor outer border");
        assertEquals(BORDER_HI, atlas.getRGB(1, 1), "reactor inner highlight");
        assertEquals(BG, atlas.getRGB(10, 10), "reactor body");
        assertEquals(PANEL, atlas.getRGB(3, 3), "reactor inner line");
        assertEquals(BORDER, atlas.getRGB(7, 70), "reactor well border");
        assertEquals(ROW, atlas.getRGB(8, 71), "reactor well fill");
        // 9-slice panel: border / inner line / flat centre
        assertEquals(BORDER, atlas.getRGB(GuiAtlas.PANEL_X, GuiAtlas.PANEL_Y), "panel border");
        assertEquals(BORDER_HI, atlas.getRGB(GuiAtlas.PANEL_X + 1, GuiAtlas.PANEL_Y + 1),
                "panel inner highlight");
        assertEquals(PANEL, atlas.getRGB(GuiAtlas.PANEL_X + 3, GuiAtlas.PANEL_Y + 3), "panel inner line");
        assertEquals(BG, atlas.getRGB(GuiAtlas.PANEL_X + 16, GuiAtlas.PANEL_Y + 16), "panel centre");
        // slot, well and button
        assertEquals(BORDER, atlas.getRGB(GuiAtlas.SLOT_X, GuiAtlas.SLOT_Y), "slot border");
        assertEquals(BORDER_HI, atlas.getRGB(GuiAtlas.SLOT_X + 1, GuiAtlas.SLOT_Y + 1),
                "slot inner highlight");
        assertEquals(ROW, atlas.getRGB(GuiAtlas.SLOT_X + 2, GuiAtlas.SLOT_Y + 2), "slot fill");
        assertEquals(BORDER, atlas.getRGB(GuiAtlas.WELL_X, GuiAtlas.WELL_Y), "well border");
        assertEquals(BORDER_HI, atlas.getRGB(GuiAtlas.WELL_X + 1, GuiAtlas.WELL_Y + 1),
                "well inner highlight");
        assertEquals(ROW, atlas.getRGB(GuiAtlas.WELL_X + 2, GuiAtlas.WELL_Y + 2), "well fill");
        assertEquals(BORDER, atlas.getRGB(GuiAtlas.BUTTON_X, GuiAtlas.BUTTON_Y), "button border");
        assertEquals(BORDER_HI, atlas.getRGB(GuiAtlas.BUTTON_X + 1, GuiAtlas.BUTTON_Y + 1),
                "button inner highlight");
        assertEquals(PANEL, atlas.getRGB(GuiAtlas.BUTTON_X + 8, GuiAtlas.BUTTON_Y + 8), "button centre");
    }

    @Test
    void nineSliceCentreIsTileableAndEdgesRepeat() throws IOException
    {
        BufferedImage atlas = image(gui("atlas.png"));
        int cx = GuiAtlas.PANEL_X + GuiAtlas.PANEL_MARGIN;
        int cy = GuiAtlas.PANEL_Y + GuiAtlas.PANEL_MARGIN;
        int inner = GuiAtlas.PANEL_W - 2 * GuiAtlas.PANEL_MARGIN;
        for (int y = 0; y < inner; y++)
            for (int x = 0; x < inner; x++)
                assertEquals(BG, atlas.getRGB(cx + x, cy + y), "panel centre must be flat at " + x + "," + y);
        for (int x = 0; x < inner; x++)
        {
            assertEquals(BORDER, atlas.getRGB(cx + x, GuiAtlas.PANEL_Y), "top border tile");
            assertEquals(BORDER_HI, atlas.getRGB(cx + x, GuiAtlas.PANEL_Y + 1),
                    "top highlight tile");
            assertEquals(BORDER, atlas.getRGB(cx + x, GuiAtlas.PANEL_Y + GuiAtlas.PANEL_H - 1),
                    "bottom border tile");
            assertEquals(PANEL, atlas.getRGB(cx + x, GuiAtlas.PANEL_Y + 3), "top inner line tile");
        }
        for (int y = 0; y < inner; y++)
        {
            assertEquals(BORDER, atlas.getRGB(GuiAtlas.PANEL_X, cy + y), "left border tile");
            assertEquals(BORDER, atlas.getRGB(GuiAtlas.PANEL_X + GuiAtlas.PANEL_W - 1, cy + y),
                    "right border tile");
        }
    }

    @Test
    void createCalibratedBorderIsDarkAndTheInnerHighlightIsLight() throws IOException
    {
        BufferedImage atlas = image(gui("atlas.png"));
        assertEquals(0xFF2F4157, GuiAtlas.COLOR_BORDER, "Create-calibrated dark border");
        assertEquals(0xFF5C7797, GuiAtlas.COLOR_BORDER_HI, "Create-calibrated inner highlight");
        assertEquals(0xFF2F4157, atlas.getRGB(0, 0), "reactor frame border");
        assertEquals(0xFF5C7797, atlas.getRGB(1, 1), "reactor frame inner highlight");
        assertTrue(brightness(GuiAtlas.COLOR_BORDER) < brightness(GuiAtlas.COLOR_BORDER_HI),
                "dark border must sit below the light inner highlight");
        assertTrue(((GuiAtlas.COLOR_BORDER >> 16) & 0xFF) > 0, "border is not pure black");
    }

    @Test
    void statusIconsAreShapeDistinctNotJustRecoloured() throws IOException
    {
        BufferedImage atlas = image(gui("atlas.png"));
        List<List<Boolean>> masks = new ArrayList<>();
        for (int x : new int[]{GuiAtlas.ICON_RUN_X, GuiAtlas.ICON_ALARM_X, GuiAtlas.ICON_FAULT_X})
        {
            List<Boolean> mask = new ArrayList<>();
            for (int y = 0; y < GuiAtlas.ICON_H; y++)
                for (int dx = 0; dx < GuiAtlas.ICON_W; dx++)
                    mask.add((atlas.getRGB(x + dx, GuiAtlas.ICON_Y + y) >>> 24) != 0);
            masks.add(mask);
        }
        assertFalse(masks.get(0).equals(masks.get(1)), "RUN and ALARM must differ in shape");
        assertFalse(masks.get(0).equals(masks.get(2)), "RUN and FAULT must differ in shape");
        assertFalse(masks.get(1).equals(masks.get(2)), "ALARM and FAULT must differ in shape");
        assertTrue(atlas.getRGB(GuiAtlas.ICON_RUN_X + 4, GuiAtlas.ICON_Y + 4) == 0xFF46D06A,
                "RUN icon uses the world status green");
        assertTrue(atlas.getRGB(GuiAtlas.ICON_ALARM_X + 8, GuiAtlas.ICON_Y + 12) == 0xFFFFD23F,
                "ALARM icon uses the world status yellow");
        assertTrue(atlas.getRGB(GuiAtlas.ICON_FAULT_X + 8, GuiAtlas.ICON_Y + 3) == 0xFFFF4B4B,
                "FAULT icon uses the world status red");
    }

    @Test
    void screensDrawFromTheAtlasAndLegacyPngsAreNoLongerReferenced() throws IOException
    {
        String reactor = Files.readString(root().resolve("src/main/java/com/chemical/client/ReactorScreen.java"));
        String machine = Files.readString(root().resolve("src/main/java/com/chemical/client/MachineSettingsScreen.java"));
        String controller = Files.readString(root().resolve("src/main/java/com/chemical/client/ControllerScreen.java"));
        assertTrue(reactor.contains("GuiAtlas.blitReactorPanel"), "ReactorScreen must use the atlas");
        assertTrue(machine.contains("GuiAtlas.blitMachinePanel"), "MachineSettingsScreen must use the atlas");
        assertTrue(controller.contains("GuiAtlas.blitPanel"), "ControllerScreen must use the atlas");
        assertFalse(reactor.contains("textures/gui/reactor.png"), "ReactorScreen still points at the legacy PNG");
        assertFalse(machine.contains("textures/gui/machine.png"), "MachineSettingsScreen still points at the legacy PNG");
        assertFalse(controller.contains("graphics.fill(leftPos, topPos, leftPos + imageWidth"),
                "ControllerScreen background should come from the atlas");
    }

    // ------------------------------------------------------------------ helpers ----

    private static void assertRegion(JsonObject regions, String name, int x, int y, int w, int h)
    {
        JsonObject region = regions.getAsJsonObject(name);
        assertNotNull(region, "missing region " + name);
        assertEquals(x, region.get("x").getAsInt(), name + ".x");
        assertEquals(y, region.get("y").getAsInt(), name + ".y");
        assertEquals(w, region.get("w").getAsInt(), name + ".w");
        assertEquals(h, region.get("h").getAsInt(), name + ".h");
    }

    private static int argb(String hex)
    {
        return 0xFF000000 | Integer.parseInt(hex.substring(1), 16);
    }

    private static int brightness(int argb)
    {
        return ((argb >> 16) & 0xFF) + ((argb >> 8) & 0xFF) + (argb & 0xFF);
    }

    private static BufferedImage image(Path file) throws IOException
    {
        assertTrue(Files.isRegularFile(file), "missing " + file);
        BufferedImage image = ImageIO.read(file.toFile());
        assertNotNull(image, "unreadable image " + file);
        return image;
    }

    private static JsonObject json(Path file) throws IOException
    {
        assertTrue(Files.isRegularFile(file), "missing " + file);
        return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static Path gui(String name)
    {
        return root().resolve("src/main/resources/assets/chemical/textures/gui/" + name);
    }

    private static Path root()
    {
        Path current = Path.of("").toAbsolutePath().normalize();
        for (Path parent = current; parent != null; parent = parent.getParent())
        {
            if (Files.isDirectory(parent.resolve("src/test/resources/art"))
                    && Files.isDirectory(parent.resolve("src/main/resources")))
                return parent;
        }
        throw new IllegalStateException("cannot locate the project root from " + current);
    }
}
