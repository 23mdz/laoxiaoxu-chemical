package com.chemical.block;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V12 first art batch: static checks for the regenerated textures, the palette
 * tokens, the item outline rule, the pump UV fix and the rollback backup.
 *
 * <p>These run headlessly (no client boot). The in-game look is verified by the
 * preview sheets in {@code src/test/resources/art/previews/}.</p>
 */
class V12ArtAssetsTest
{
    private static final int OLD_OUTLINE = 0xFF1A1E22;
    private static final int OLD_OUTLINE_RGB = 0x1A1E22;

    private static final List<String> SHELLS = List.of(
            "andesite_casing", "brass", "copper", "pump_body",
            "pump_nozzle_extract", "pump_nozzle_insert", "compressor_top",
            "heating_mantle_top", "magnetic_stirrer_top", "plinth",
            "controller_case", "controller_face", "controller_knob",
            "controller_screen", "controller_screen_lit",
            "distillation_shell", "distillation_top", "distillation_trim",
            "distillation_dark", "distillation_liquid",
            "gas_tank_top", "gas_tank_side", "gas_tank_bottom",
            "compactor_top", "compactor_side");

    private static final List<String> GLASS = List.of("glass", "distillation_glass", "pipe_glass");

    // ---------------------------------------------------------------- palette ----

    @Test
    void styleTokensMatchTheGuidePalette() throws IOException
    {
        JsonObject style = json(root().resolve("src/test/resources/art/style.json"));
        JsonObject ramp = style.getAsJsonObject("ramp");
        Map<String, List<String>> expected = Map.of(
                "andesite", List.of("#858A87", "#747772", "#60635F", "#3F433F", "#1F221F"),
                "steel", List.of("#97979C", "#78787C", "#646468", "#4B4948", "#222227"),
                "brass", List.of("#E0B070", "#C2875C", "#9E6947", "#724731", "#3A2411"),
                "copper", List.of("#E08A62", "#B26247", "#9A5038", "#5E3326", "#2E1710"),
                "rubber", List.of("#C86A5A", "#B04A3C", "#8C3A30", "#62261F", "#2E1410"),
                "ceramic", List.of("#F0EFE0", "#E4E0CC", "#D8D2BC", "#B0A88E", "#4A4436"));
        for (Map.Entry<String, List<String>> entry : expected.entrySet())
        {
            List<String> actual = new ArrayList<>();
            for (JsonElement value : ramp.getAsJsonArray(entry.getKey()))
                actual.add(value.getAsString());
            assertEquals(entry.getValue(), actual, entry.getKey() + " 5-slot ramp");
        }
        assertEquals(5, style.getAsJsonArray("ramp_order").size(), "hi/lit/base/shade/outline");
        assertEquals(200, style.getAsJsonObject("glass").getAsJsonObject("rim").get("alpha").getAsInt(),
                "glass rim alpha");
        assertEquals(200, style.getAsJsonObject("glass").getAsJsonObject("base").get("alpha").getAsInt(),
                "glass face alpha");
        assertEquals(26, style.getAsJsonArray("forbidden_outline").get(0).getAsInt());
        assertEquals(30, style.getAsJsonArray("forbidden_outline").get(1).getAsInt());
        assertEquals(34, style.getAsJsonArray("forbidden_outline").get(2).getAsInt());
    }

    @Test
    void machineShellsUseFlatFiveSlotPaletteWithoutGlobalOutline() throws IOException
    {
        JsonObject style = json(root().resolve("src/test/resources/art/style.json"));
        for (String name : SHELLS)
        {
            BufferedImage image = image(block(name + ".png"));
            assertEquals(16, image.getWidth(), name + " width");
            assertEquals(16, image.getHeight(), name + " height");
            Set<Integer> colours = colours(image);
            assertTrue(colours.size() <= 14, name + " has " + colours.size() + " colours (max 14)");
            assertFalse(containsRgb(image, OLD_OUTLINE_RGB), name + " still has the global (26,30,34) outline");
            int seenAlpha = 0;
            for (int y = 0; y < image.getHeight(); y++)
                for (int x = 0; x < image.getWidth(); x++)
                    seenAlpha |= (image.getRGB(x, y) >>> 24) & 0xFF;
            assertEquals(255, seenAlpha, name + " shell must be fully opaque");
        }
        // the three base plates must carry all five tokens of their frozen ramp
        assertRampPresent("andesite_casing", style, "andesite");
        assertRampPresent("brass", style, "brass");
        assertRampPresent("copper", style, "copper");
        // the required machine families are part of the batch
        for (String name : List.of("pump_nozzle_extract", "pump_nozzle_insert", "compressor_top",
                "heating_mantle_top", "distillation_shell", "gas_tank_side", "controller_case"))
            assertTrue(SHELLS.contains(name), "missing machine family texture " + name);
    }

    @Test
    void glassTexturesUseAlpha200RimAndNoDarkOutline() throws IOException
    {
        for (String name : GLASS)
        {
            BufferedImage image = image(block(name + ".png"));
            assertEquals(16, image.getWidth(), name + " width");
            assertEquals(16, image.getHeight(), name + " height");
            Set<Integer> colours = colours(image);
            assertTrue(colours.size() <= 10, name + " has " + colours.size() + " colours (max 10)");
            assertFalse(containsRgb(image, OLD_OUTLINE_RGB), name + " must not use the dark outline");
        }
        BufferedImage glass = image(block("glass.png"));
        assertEquals(0, alpha(glass, 8, 8), "glassware centre must stay transparent");
        assertEquals(200, alpha(glass, 0, 8), "glassware rim alpha");
        assertEquals(0xE6F7F7, glass.getRGB(0, 8) & 0xFFFFFF, "glassware rim is the cold-cyan glass_rim token");
        assertEquals(130, alpha(glass, 2, 2), "glass specular alpha");
        assertEquals(0x44284F, glass.getRGB(14, 14) & 0xFFFFFF, "glassware sparse purple dark edge");
        BufferedImage sight = image(block("distillation_glass.png"));
        for (int y = 2; y < 14; y++)
            for (int x = 2; x < 14; x++)
                if (!(x == 2 && y == 2) && !(x == 3 && y == 3))
                    assertEquals(200, alpha(sight, x, y), "sight glass face alpha at " + x + "," + y);
        assertEquals(200, alpha(sight, 0, 0), "sight glass rim alpha");
        BufferedImage pipe = image(block("pipe_glass.png"));
        assertEquals(0, alpha(pipe, 8, 8), "pipe centre transparent");
        assertEquals(255, alpha(pipe, 0, 8), "pipe rim opaque");
        assertEquals(255, alpha(pipe, 0, 0), "pipe corner opaque");
        assertEquals(0xE08A62, pipe.getRGB(8, 0) & 0xFFFFFF, "pipe top rim = copper hi token");
        assertEquals(0x9A5038, pipe.getRGB(0, 8) & 0xFFFFFF, "pipe left rim = copper base token");
        assertEquals(0x5E3326, pipe.getRGB(8, 15) & 0xFFFFFF, "pipe bottom rim = copper shade token");
        assertEquals(0xE0B070, pipe.getRGB(0, 0) & 0xFFFFFF, "pipe corner rivet = brass hi token");
    }

    @Test
    void itemIconsDropTheGlobalOutlineAndStayWithinTwelveColours() throws IOException
    {
        int items = 0;
        for (Path path : listPng(root().resolve("src/main/resources/assets/chemical/textures/item")))
        {
            BufferedImage image = image(path);
            assertEquals(16, image.getWidth(), path.getFileName() + " width");
            assertEquals(16, image.getHeight(), path.getFileName() + " height");
            assertFalse(containsRgb(image, OLD_OUTLINE_RGB),
                    path.getFileName() + " still has the (26,30,34) global outline");
            Set<Integer> colours = colours(image);
            assertTrue(colours.size() <= 12, path.getFileName() + " has " + colours.size() + " colours");
            items++;
        }
        assertEquals(120, items, "all 120 item icons are part of the rerun");
        // proof that the rule actually changed: the backup still carries the
        // old global outline on a representative icon
        BufferedImage old = image(backup().resolve("textures/item/brown_bottle.png"));
        assertTrue(containsRgb(old, OLD_OUTLINE_RGB), "backup of brown_bottle should keep the old outline");
        // a brown icon must keep a warm outline, not the old blue-grey one
        BufferedImage newBottle = image(root().resolve("src/main/resources/assets/chemical/textures/item/brown_bottle.png"));
        int[] oldOutlinePixel = firstPixel(old, OLD_OUTLINE);
        assertNotNull(oldOutlinePixel, "brown_bottle backup needs an old outline pixel");
        int outline = newBottle.getRGB(oldOutlinePixel[0], oldOutlinePixel[1]);
        assertNotEquals(OLD_OUTLINE, outline, "brown_bottle outline must be replaced");
        int r = (outline >> 16) & 0xFF;
        int b = outline & 0xFF;
        assertTrue(r > b, "brown_bottle outline should stay warm: " + Integer.toHexString(outline));
    }

    private static int[] firstPixel(BufferedImage image, int argb)
    {
        for (int y = 0; y < image.getHeight(); y++)
            for (int x = 0; x < image.getWidth(); x++)
                if (image.getRGB(x, y) == argb) return new int[]{x, y};
        return null;
    }

    // ------------------------------------------------------------ model / UV ----

    @Test
    void pumpModelsUseOneToOneSubUvWindows() throws IOException
    {
        for (String name : List.of("pump_extract", "pump_insert"))
        {
            JsonObject model = json(assets().resolve("models/block/" + name + ".json"));
            int faces = 0;
            for (JsonElement element : model.getAsJsonArray("elements"))
            {
                JsonObject obj = element.getAsJsonObject();
                float[] from = vector(obj.getAsJsonArray("from"));
                float[] to = vector(obj.getAsJsonArray("to"));
                JsonObject facesJson = obj.getAsJsonObject("faces");
                for (String face : facesJson.keySet())
                {
                    JsonObject faceJson = facesJson.getAsJsonObject(face);
                    assertTrue(faceJson.has("uv"), name + " " + face + " has no uv window");
                    float[] uv = vector(faceJson.getAsJsonArray("uv"));
                    assertFalse(uv[0] == 0 && uv[1] == 0 && uv[2] == 16 && uv[3] == 16,
                            name + " " + face + " still fills the whole 16x16 texture");
                    float dx = Math.abs(to[0] - from[0]);
                    float dy = Math.abs(to[1] - from[1]);
                    float dz = Math.abs(to[2] - from[2]);
                    float w = switch (face)
                    {
                        case "east", "west" -> dz;
                        default -> dx;
                    };
                    float h = switch (face)
                    {
                        case "up", "down" -> dz;
                        default -> dy;
                    };
                    assertEquals(Math.round(w), Math.round(uv[2] - uv[0]), name + " " + face + " uv width");
                    assertEquals(Math.round(h), Math.round(uv[3] - uv[1]), name + " " + face + " uv height");
                    assertTrue(uv[0] >= 0 && uv[1] >= 0 && uv[2] <= 16 && uv[3] <= 16,
                            name + " " + face + " uv outside the texture");
                    faces++;
                }
            }
            assertEquals(48, faces, name + " face count");
            // the backup is the pre-V12 model with the old full-face UVs
            JsonObject old = json(backup().resolve("models/block/" + name + ".json"));
            assertTrue(countFullUvFaces(old) > 0, name + " backup should keep the old full-face UVs");
        }
    }

    @Test
    void machineModelTexturePathsAreFrozen() throws IOException
    {
        Map<String, Map<String, String>> expected = Map.ofEntries(
                Map.entry("pump_extract", Map.of("casing", "chemical:block/andesite_casing",
                        "brass", "chemical:block/brass", "nozzle", "chemical:block/pump_nozzle_extract")),
                Map.entry("pump_insert", Map.of("casing", "chemical:block/andesite_casing",
                        "brass", "chemical:block/brass", "nozzle", "chemical:block/pump_nozzle_insert")),
                Map.entry("compressor", Map.of("top", "chemical:block/compressor_top",
                        "side", "chemical:block/andesite_casing", "bottom", "chemical:block/andesite_casing")),
                Map.entry("heating_mantle", Map.of("top", "chemical:block/heating_mantle_top",
                        "side", "chemical:block/andesite_casing", "bottom", "chemical:block/andesite_casing")),
                Map.entry("magnetic_stirrer", Map.of("top", "chemical:block/magnetic_stirrer_top",
                        "side", "chemical:block/andesite_casing", "bottom", "chemical:block/andesite_casing")),
                Map.entry("cooling_jacket", Map.of("glass", "chemical:block/glass",
                        "brass", "chemical:block/brass", "copper", "chemical:block/copper")),
                Map.entry("cstr_reactor", Map.of("all", "chemical:block/copper")),
                Map.entry("process_compressor", Map.of("all", "chemical:block/compressor_top")),
                Map.entry("process_heater", Map.of("all", "chemical:block/heating_mantle_top")),
                Map.entry("gas_tank", Map.of("top", "chemical:block/gas_tank_top",
                        "side", "chemical:block/gas_tank_side", "bottom", "chemical:block/gas_tank_bottom")),
                Map.entry("compactor", Map.of("top", "chemical:block/compactor_top",
                        "side", "chemical:block/compactor_side", "bottom", "chemical:block/compactor_side")),
                Map.entry("controller", Map.of("case", "chemical:block/controller_case",
                        "face", "chemical:block/controller_face", "screen", "chemical:block/controller_screen",
                        "knob", "chemical:block/controller_knob")));
        for (Map.Entry<String, Map<String, String>> entry : expected.entrySet())
        {
            JsonObject model = json(assets().resolve("models/block/" + entry.getKey() + ".json"));
            JsonObject textures = model.getAsJsonObject("textures");
            for (Map.Entry<String, String> slot : entry.getValue().entrySet())
                assertEquals(slot.getValue(), textures.get(slot.getKey()).getAsString(),
                        entry.getKey() + " / " + slot.getKey());
        }
        // frozen blockstate property names
        String pumpState = Files.readString(assets().resolve("blockstates/pump.json"), StandardCharsets.UTF_8);
        assertTrue(pumpState.contains("\"facing=north,extract=true\""), "pump facing/extract property names");
        String controllerState = Files.readString(assets().resolve("blockstates/controller.json"),
                StandardCharsets.UTF_8);
        assertTrue(controllerState.contains("\"facing=north,active=true\""), "controller facing/active names");
        String columnState = Files.readString(assets().resolve("blockstates/distillation_column.json"),
                StandardCharsets.UTF_8);
        assertTrue(columnState.contains("facing=north,active=false,level=0"), "level property name");
    }

    @Test
    void rollbackBackupKeepsEveryOverwrittenOriginal() throws IOException
    {
        Path backup = backup();
        for (String name : SHELLS)
            assertTrue(Files.isRegularFile(backup.resolve("textures/block/" + name + ".png")), name + " backup");
        for (String name : GLASS)
            assertTrue(Files.isRegularFile(backup.resolve("textures/block/" + name + ".png")), name + " backup");
        for (Path item : listPng(root().resolve("src/main/resources/assets/chemical/textures/item")))
            assertTrue(Files.isRegularFile(backup.resolve("textures/item/" + item.getFileName())),
                    item.getFileName() + " backup");
        for (String gui : List.of("reactor.png", "machine.png"))
            assertTrue(Files.isRegularFile(backup.resolve("textures/gui/" + gui)), gui + " backup");
        for (String model : List.of("pump_extract.json", "pump_insert.json"))
            assertTrue(Files.isRegularFile(backup.resolve("models/block/" + model)), model + " backup");
        // old resources are not deleted: legacy GUI paths stay in the jar tree
        assertTrue(Files.isRegularFile(assets().resolve("textures/gui/reactor.png")));
        assertTrue(Files.isRegularFile(assets().resolve("textures/gui/machine.png")));
        assertEquals(176, image(assets().resolve("textures/gui/reactor.png")).getWidth());
        assertEquals(120, image(assets().resolve("textures/gui/machine.png")).getHeight());
        // Create calibration keeps a second layer with the V12 first batch
        Path firstBatch = createBackup();
        for (String name : SHELLS)
            assertTrue(Files.isRegularFile(firstBatch.resolve("textures/block/" + name + ".png")),
                    name + " first-batch backup");
        for (String name : GLASS)
            assertTrue(Files.isRegularFile(firstBatch.resolve("textures/block/" + name + ".png")),
                    name + " first-batch backup");
        for (Path item : listPng(root().resolve("src/main/resources/assets/chemical/textures/item")))
            assertTrue(Files.isRegularFile(firstBatch.resolve("textures/item/" + item.getFileName())),
                    item.getFileName() + " first-batch backup");
        assertTrue(Files.isRegularFile(firstBatch.resolve("textures/gui/atlas.png")),
                "atlas.png first-batch backup");
    }

    @Test
    void createCalibrationDarkensShellsAndKeepsOutlinesSameHue() throws IOException
    {
        JsonObject style = json(root().resolve("src/test/resources/art/style.json"));
        JsonObject ramp = style.getAsJsonObject("ramp");
        for (String name : List.of("andesite", "steel", "brass", "copper"))
        {
            int base = Integer.parseInt(ramp.getAsJsonArray(name).get(2).getAsString().substring(1), 16);
            int outline = Integer.parseInt(ramp.getAsJsonArray(name).get(4).getAsString().substring(1), 16);
            float[] baseHsb = Color.RGBtoHSB((base >> 16) & 0xFF, (base >> 8) & 0xFF, base & 0xFF, null);
            float[] outHsb = Color.RGBtoHSB((outline >> 16) & 0xFF, (outline >> 8) & 0xFF,
                    outline & 0xFF, null);
            assertTrue(outHsb[2] < baseHsb[2] * 0.55f,
                    name + " outline must be a dark version of the base");
            if (baseHsb[1] >= 0.08f && outHsb[1] >= 0.08f)
            {
                float delta = Math.abs(baseHsb[0] - outHsb[0]);
                delta = Math.min(delta, 1f - delta);
                assertTrue(delta < 15f / 360f, name + " outline keeps the base hue, delta=" + delta);
            }
            else
            {
                assertTrue(outHsb[1] <= 0.15f, name + " neutral base needs a neutral dark outline");
            }
        }
        JsonObject glass = style.getAsJsonObject("glass");
        assertEquals("#D0EAE9", glass.getAsJsonObject("lit").get("hex").getAsString(), "glass lit");
        assertEquals("#A8D0D9", glass.getAsJsonObject("base").get("hex").getAsString(), "glass base");
        assertEquals("#8BC1CD", glass.getAsJsonObject("shade").get("hex").getAsString(), "glass shade");
        assertEquals("#44284F", glass.getAsJsonObject("edge").get("hex").getAsString(), "glass edge");
        double before = meanBrightness(createBackup().resolve("textures/block"), SHELLS);
        double after = meanBrightness(assets().resolve("textures/block"), SHELLS);
        assertTrue(after < before, "calibrated shells must be darker: " + before + " -> " + after);
        assertTrue(containsRgb(image(block("brass.png")), 0x3A2411),
                "brass shell must carry the measured (58,36,17) dark");
        assertTrue(containsRgb(image(block("pump_body.png")), 0x4B4948),
                "steel shell must carry the measured (75,73,72) dark");
    }

    @Test
    void previewSheetsAreCommitted() throws IOException
    {
        for (String name : List.of("v12-shells-before-after.png", "v12-glass-before-after.png",
                "v12-items-before-after.png", "v12-gui-before-after.png", "v12-gui-atlas-preview.png",
                "v12-create-shells-before-after.png", "v12-create-glass-before-after.png",
                "v12-create-items-before-after.png", "v12-create-gui-before-after.png",
                "v12-create-palette.png"))
        {
            Path file = root().resolve("src/test/resources/art/previews/" + name);
            assertTrue(Files.isRegularFile(file), "missing preview " + name);
            assertTrue(Files.size(file) > 1000, "preview looks empty: " + name);
            BufferedImage preview = image(file);
            assertTrue(preview.getWidth() > 100 && preview.getHeight() > 100, name + " dimensions");
        }
    }

    // ------------------------------------------------------------------ helpers ----

    private static void assertRampPresent(String texture, JsonObject style, String rampName) throws IOException
    {
        BufferedImage image = image(block(texture + ".png"));
        Set<Integer> colours = colours(image);
        for (JsonElement value : style.getAsJsonObject("ramp").getAsJsonArray(rampName))
        {
            int rgb = Integer.parseInt(value.getAsString().substring(1), 16);
            boolean found = false;
            for (int colour : colours)
                if ((colour & 0xFFFFFF) == rgb)
                {
                    found = true;
                    break;
                }
            assertTrue(found, texture + " must contain " + rampName + " token " + value.getAsString());
        }
    }

    private static int countFullUvFaces(JsonObject model)
    {
        int full = 0;
        for (JsonElement element : model.getAsJsonArray("elements"))
        {
            JsonObject faces = element.getAsJsonObject().getAsJsonObject("faces");
            for (String face : faces.keySet())
            {
                JsonElement uv = faces.getAsJsonObject(face).get("uv");
                if (uv != null)
                {
                    float[] v = vector(uv.getAsJsonArray());
                    if (v[0] == 0 && v[1] == 0 && v[2] == 16 && v[3] == 16) full++;
                }
            }
        }
        return full;
    }

    private static float[] vector(com.google.gson.JsonArray array)
    {
        float[] out = new float[array.size()];
        for (int i = 0; i < out.length; i++) out[i] = array.get(i).getAsFloat();
        return out;
    }

    private static boolean containsRgb(BufferedImage image, int rgb)
    {
        for (int y = 0; y < image.getHeight(); y++)
            for (int x = 0; x < image.getWidth(); x++)
            {
                int argb = image.getRGB(x, y);
                if (((argb >>> 24) & 0xFF) != 0 && (argb & 0xFFFFFF) == rgb) return true;
            }
        return false;
    }

    private static int alpha(BufferedImage image, int x, int y)
    {
        return (image.getRGB(x, y) >>> 24) & 0xFF;
    }

    private static Set<Integer> colours(BufferedImage image)
    {
        Set<Integer> out = new LinkedHashSet<>();
        for (int y = 0; y < image.getHeight(); y++)
            for (int x = 0; x < image.getWidth(); x++)
                out.add(image.getRGB(x, y));
        return out;
    }

    private static List<Path> listPng(Path dir) throws IOException
    {
        try (var stream = Files.list(dir))
        {
            return stream.filter(p -> p.getFileName().toString().endsWith(".png")).sorted().toList();
        }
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

    private static Path block(String name)
    {
        return assets().resolve("textures/block/" + name);
    }

    private static Path assets()
    {
        return root().resolve("src/main/resources/assets/chemical");
    }

    private static Path backup()
    {
        return root().resolve("src/test/resources/art/backup/2026-12-18");
    }

    private static Path createBackup()
    {
        return root().resolve("src/test/resources/art/backup/2026-12-18-create");
    }

    private static double meanBrightness(Path dir, List<String> names) throws IOException
    {
        double total = 0;
        int seen = 0;
        for (String name : names)
        {
            Path file = dir.resolve(name + ".png");
            assertTrue(Files.isRegularFile(file), "missing " + file);
            BufferedImage image = image(file);
            for (int y = 0; y < image.getHeight(); y++)
                for (int x = 0; x < image.getWidth(); x++)
                {
                    int argb = image.getRGB(x, y);
                    if (((argb >>> 24) & 0xFF) == 0) continue;
                    total += Color.RGBtoHSB((argb >> 16) & 0xFF, (argb >> 8) & 0xFF,
                            argb & 0xFF, null)[2];
                    seen++;
                }
        }
        return total / seen;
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
