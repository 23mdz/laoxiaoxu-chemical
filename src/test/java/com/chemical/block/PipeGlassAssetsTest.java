package com.chemical.block;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V11.1: static checks for the transparent pipe assets (no client boot).
 *
 * <p>The texture must be a real 16 x 16 RGBA image with a transparent centre
 * and an opaque metal rim, all seven pipe models must route the tube faces to
 * {@code chemical:block/pipe_glass}, and the legacy copper/brass textures stay
 * available for compatibility.</p>
 */
class PipeGlassAssetsTest
{
    private static final Path RESOURCES = resources();
    private static final Path BLOCK_TEXTURES = RESOURCES.resolve("assets/chemical/textures/block");
    private static final Path BLOCK_MODELS = RESOURCES.resolve("assets/chemical/models/block");
    private static final Path BLOCKSTATES = RESOURCES.resolve("assets/chemical/blockstates");

    private static final String[] MODELS = {
            "pipe_core",
            "pipe_stub_down", "pipe_stub_up",
            "pipe_stub_north", "pipe_stub_south",
            "pipe_stub_east", "pipe_stub_west"
    };

    private static Path resources()
    {
        Path current = Path.of("").toAbsolutePath();
        for (Path parent = current; parent != null; parent = parent.getParent())
        {
            Path candidate = parent.resolve("src/main/resources");
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new IllegalStateException("cannot locate src/main/resources from " + current);
    }

    @Test
    void pipeGlassTextureIsRgbaWithTransparentCentreAndMetalRim() throws IOException
    {
        Path file = BLOCK_TEXTURES.resolve("pipe_glass.png");
        assertTrue(Files.isRegularFile(file), "missing texture " + file);
        BufferedImage image = ImageIO.read(file.toFile());
        assertNotNull(image, "pipe_glass.png is not a readable image");
        assertEquals(16, image.getWidth(), "texture width");
        assertEquals(16, image.getHeight(), "texture height");

        // centre fully transparent so the block entity liquid column shows through
        assertEquals(0, alpha(image, 8, 8), "texture centre must be transparent");
        // 1 px rim is opaque copper/brass
        assertEquals(255, alpha(image, 0, 8), "left rim must be opaque");
        assertEquals(255, alpha(image, 15, 8), "right rim must be opaque");
        assertEquals(255, alpha(image, 8, 0), "top rim must be opaque");
        assertEquals(255, alpha(image, 0, 0), "corner rivet must be opaque");

        // a semi-transparent highlight must exist, and most of the interior is clear
        boolean highlight = false;
        int clearInterior = 0;
        for (int x = 1; x < 15; x++)
        {
            for (int y = 1; y < 15; y++)
            {
                int a = alpha(image, x, y);
                if (a > 0 && a < 255) highlight = true;
                if (a == 0) clearInterior++;
            }
        }
        assertTrue(highlight, "texture needs a semi-transparent glass highlight");
        assertTrue(clearInterior >= 180, "interior must stay mostly transparent, clear=" + clearInterior);
    }

    @Test
    void legacyCopperAndBrassTexturesAreKept() throws IOException
    {
        for (String name : new String[]{"copper.png", "brass.png"})
        {
            Path file = BLOCK_TEXTURES.resolve(name);
            assertTrue(Files.isRegularFile(file), "missing compatibility texture " + file);
            BufferedImage image = ImageIO.read(file.toFile());
            assertNotNull(image, name + " is not a readable image");
            assertEquals(16, image.getWidth(), name + " width");
            assertEquals(16, image.getHeight(), name + " height");
        }
    }

    @Test
    void allPipeModelsRouteTheTubeFacesToPipeGlass() throws IOException
    {
        for (String name : MODELS)
        {
            Path file = BLOCK_MODELS.resolve(name + ".json");
            assertTrue(Files.isRegularFile(file), "missing model " + file);
            JsonObject model = JsonParser.parseString(Files.readString(file)).getAsJsonObject();

            JsonObject textures = model.getAsJsonObject("textures");
            assertEquals("chemical:block/pipe_glass",
                    textures.get("pipe_glass").getAsString(), name + " texture mapping");
            // the old metal entries stay so the model keeps its compatibility mappings
            assertEquals("chemical:block/copper", textures.get("copper").getAsString());
            assertEquals("chemical:block/brass", textures.get("brass").getAsString());

            JsonArray elements = model.getAsJsonArray("elements");
            boolean glassTube = false;
            for (JsonElement element : elements)
            {
                JsonObject faces = element.getAsJsonObject().getAsJsonObject("faces");
                boolean allGlass = true;
                for (var face : faces.entrySet())
                {
                    allGlass &= "#pipe_glass".equals(
                            face.getValue().getAsJsonObject().get("texture").getAsString());
                }
                if (allGlass) glassTube = true;
            }
            assertTrue(glassTube, name + " needs an element whose faces use #pipe_glass");
        }
    }

    @Test
    void flangeCubesKeepAMetalTexture() throws IOException
    {
        // the stub models have a second, small flange cube: it may stay copper or
        // brass, but it must not become glass (the flange is the metal collar)
        Set<String> metal = Set.of("#copper", "#brass");
        for (String name : MODELS)
        {
            if (name.equals("pipe_core")) continue;
            Path file = BLOCK_MODELS.resolve(name + ".json");
            JsonObject model = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            boolean metalFlange = false;
            for (JsonElement element : model.getAsJsonArray("elements"))
            {
                JsonObject faces = element.getAsJsonObject().getAsJsonObject("faces");
                for (var face : faces.entrySet())
                {
                    if (metal.contains(face.getValue().getAsJsonObject().get("texture").getAsString()))
                        metalFlange = true;
                }
            }
            assertTrue(metalFlange, name + " must keep a metal flange texture");
        }
    }

    @Test
    void bothPipeBlockstatesStillReferenceTheModels() throws IOException
    {
        for (String blockstate : new String[]{"connecting_tube", "connector"})
        {
            Path file = BLOCKSTATES.resolve(blockstate + ".json");
            assertTrue(Files.isRegularFile(file), "missing blockstate " + file);
            String text = Files.readString(file);
            assertTrue(text.contains("chemical:block/pipe_core"), blockstate + " core model");
            for (String stub : new String[]{"north", "south", "east", "west", "up", "down"})
                assertTrue(text.contains("chemical:block/pipe_stub_" + stub),
                        blockstate + " stub " + stub);
        }
    }

    private static int alpha(BufferedImage image, int x, int y)
    {
        return (image.getRGB(x, y) >>> 24) & 0xFF;
    }
}
