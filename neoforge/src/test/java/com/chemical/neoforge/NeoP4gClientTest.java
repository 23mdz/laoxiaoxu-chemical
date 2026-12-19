package com.chemical.neoforge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P4g client tests. The JUnit runtime contains no Minecraft classes, so
 * these tests cover the pure-Java client contract ({@link NeoClientGui}: data
 * slots, label model, layout), the registration/wiring as source text, and the
 * client resources (language keys, apparatus models and tooltip keys).
 */
class NeoP4gClientTest
{
    private static final Path SOURCE = Path.of("src/main/java/com/chemical/neoforge");
    private static final Path ASSETS = Path.of("src/main/resources/assets/chemical");

    private static String source(String name)
    {
        Path file = SOURCE.resolve(name);
        try
        {
            return Files.readString(file, StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + file.toAbsolutePath(), e);
        }
    }

    private static JsonObject json(Path file)
    {
        try
        {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + file.toAbsolutePath(), e);
        }
    }

    private static int placeholders(String text)
    {
        int count = 0;
        for (int i = 0; i + 1 < text.length(); i++)
        {
            if (text.charAt(i) == '%' && text.charAt(i + 1) == 's') count++;
        }
        return count;
    }

    @Test
    void reactorDataSlotsEncodeAndDecodeRoundTrip()
    {
        int[] slots = {
                NeoClientGui.milli(0.869), NeoClientGui.milli(0.765),
                NeoClientGui.centi(325.96), NeoClientGui.ticks(1733),
                NeoClientGui.milli(0.435), NeoClientGui.milli(0.434),
                NeoClientGui.milli(0.765), NeoClientGui.milli(0.766)};
        NeoClientGui.ReactorValues values = NeoClientGui.decodeReactor(slots);
        assertEquals(0.869, values.inputMoles(), 1e-9);
        assertEquals(0.765, values.outputMoles(), 1e-9);
        assertEquals(325.96, values.temperatureK(), 1e-9);
        assertEquals(1733, values.ticks());
        assertEquals(0.435, values.ethanolMoles(), 1e-9);
        assertEquals(0.434, values.aceticAcidMoles(), 1e-9);
        assertEquals(0.765, values.ethylAcetateMoles(), 1e-9);
        assertEquals(0.766, values.waterMoles(), 1e-9);
    }

    @Test
    void reactorDataSlotEncodingClampsInvalidAndOverflowingValues()
    {
        assertEquals(0, NeoClientGui.milli(Double.NaN));
        assertEquals(0, NeoClientGui.milli(-5.0));
        assertEquals(0, NeoClientGui.milli(Double.POSITIVE_INFINITY));
        assertEquals(Integer.MAX_VALUE, NeoClientGui.milli(1.0e9));
        assertEquals(Integer.MAX_VALUE, NeoClientGui.centi(1.0e9));
        assertEquals(Integer.MAX_VALUE, NeoClientGui.ticks(Long.MAX_VALUE));
        assertEquals(0, NeoClientGui.ticks(-1L));
        assertEquals(0.0, NeoClientGui.moles(0), 0.0);
        assertEquals(42.5, NeoClientGui.moles(42500), 0.0);
        assertEquals(298.15, NeoClientGui.kelvin(29815), 1e-9);
    }

    @Test
    void tankDataSlotsRoundTripAndRejectShortArrays()
    {
        NeoClientGui.TankValues values = NeoClientGui.decodeTank(new int[]{
                NeoClientGui.milli(42.5), NeoClientGui.milli(1000.0)});
        assertEquals(42.5, values.waterMoles(), 1e-9);
        assertEquals(1000.0, values.capacityMoles(), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> NeoClientGui.decodeTank(new int[1]));
        assertThrows(IllegalArgumentException.class, () -> NeoClientGui.decodeTank(null));
        assertThrows(IllegalArgumentException.class, () -> NeoClientGui.decodeReactor(new int[7]));
        assertThrows(IllegalArgumentException.class, () -> NeoClientGui.decodeReactor(null));
    }

    @Test
    void reactorLabelModelUsesTranslatableKeysAndRootLocaleNumbers()
    {
        NeoClientGui.ReactorValues values = new NeoClientGui.ReactorValues(
                1.0, 0.765, 325.96, 1733, 0.435, 0.434, 0.765, 0.766);
        List<NeoClientGui.Label> labels = NeoClientGui.reactorLabels(values);
        assertEquals(8, labels.size());
        assertEquals(List.of(
                        "gui.chemical.reactor.input",
                        "gui.chemical.reactor.output",
                        "gui.chemical.reactor.temperature",
                        "gui.chemical.reactor.ticks",
                        "gui.chemical.reactor.ethanol",
                        "gui.chemical.reactor.acetic_acid",
                        "gui.chemical.reactor.ethyl_acetate",
                        "gui.chemical.reactor.water"),
                labels.stream().map(NeoClientGui.Label::key).toList());
        assertEquals(List.of("1.000"), labels.get(0).args());
        assertEquals(List.of("0.765"), labels.get(1).args());
        assertEquals(List.of("325.96"), labels.get(2).args());
        assertEquals(List.of("1733"), labels.get(3).args());
        assertEquals(List.of("0.435"), labels.get(4).args());
        assertEquals(List.of("0.434"), labels.get(5).args());
        assertEquals(List.of("0.765"), labels.get(6).args());
        assertEquals(List.of("0.766"), labels.get(7).args());
    }

    @Test
    void tankLabelModelUsesTranslatableKeyAndBothArguments()
    {
        List<NeoClientGui.Label> labels = NeoClientGui.tankLabels(
                new NeoClientGui.TankValues(42.5, 1000.0));
        assertEquals(1, labels.size());
        assertEquals("gui.chemical.tank.water", labels.get(0).key());
        assertEquals(List.of("42.500", "1000.0"), labels.get(0).args());
    }

    @Test
    void screenLayoutKeepsEveryLabelInsideItsPanel()
    {
        assertTrue(NeoClientGui.labelsFit(NeoClientGui.REACTOR_DATA_COUNT,
                NeoClientGui.REACTOR_FIRST_LABEL_Y, NeoClientGui.REACTOR_LABEL_SPACING,
                NeoClientGui.REACTOR_PANEL_HEIGHT));
        assertTrue(NeoClientGui.labelsFit(NeoClientGui.TANK_DATA_COUNT,
                NeoClientGui.TANK_LABEL_Y, NeoClientGui.TANK_LABEL_SPACING,
                NeoClientGui.TANK_PANEL_HEIGHT));
        assertFalse(NeoClientGui.labelsFit(NeoClientGui.REACTOR_DATA_COUNT + 1,
                NeoClientGui.REACTOR_FIRST_LABEL_Y, NeoClientGui.REACTOR_LABEL_SPACING,
                NeoClientGui.REACTOR_PANEL_HEIGHT));
        assertEquals(26, NeoClientGui.reactorLabelY(0));
        assertEquals(110, NeoClientGui.reactorLabelY(7));
        assertEquals(28, NeoClientGui.tankLabelY(0));
        assertThrows(IndexOutOfBoundsException.class, () -> NeoClientGui.reactorLabelY(8));
        assertThrows(IndexOutOfBoundsException.class, () -> NeoClientGui.tankLabelY(2));
        assertEquals(176, NeoClientGui.PANEL_WIDTH);
        assertEquals(124, NeoClientGui.REACTOR_PANEL_HEIGHT);
        assertEquals(68, NeoClientGui.TANK_PANEL_HEIGHT);
    }

    @Test
    void menusAndBlockEntitiesShareTheDataSlotContract()
    {
        String reactorMenu = source("NeoReactorMenu.java");
        String tankMenu = source("NeoStorageTankMenu.java");
        String reactorBe = source("NeoReactorBlockEntity.java");
        String tankBe = source("NeoStorageTankBlockEntity.java");

        assertTrue(reactorMenu.contains("DATA_COUNT = NeoClientGui.REACTOR_DATA_COUNT"));
        assertTrue(reactorMenu.contains("NeoClientGui.REACTOR_TEMPERATURE"));
        assertTrue(reactorMenu.contains("NeoClientGui.kelvin("));
        assertTrue(reactorMenu.contains("NeoClientGui.decodeReactor("));
        assertTrue(tankMenu.contains("DATA_COUNT = NeoClientGui.TANK_DATA_COUNT"));
        assertTrue(tankMenu.contains("NeoClientGui.decodeTank("));

        assertTrue(reactorBe.contains("case NeoClientGui.REACTOR_INPUT -> NeoClientGui.milli("));
        assertTrue(reactorBe.contains("case NeoClientGui.REACTOR_TEMPERATURE -> NeoClientGui.centi("));
        assertTrue(reactorBe.contains("case NeoClientGui.REACTOR_TICKS -> NeoClientGui.ticks("));
        assertTrue(tankBe.contains("case NeoClientGui.TANK_WATER -> NeoClientGui.milli("));
        assertTrue(tankBe.contains("case NeoClientGui.TANK_CAPACITY -> NeoClientGui.milli("));
        assertFalse(reactorBe.contains("private static int milli("), "old duplicate encoder removed");
        assertFalse(tankBe.contains("private static int scaled("), "old duplicate encoder removed");
    }

    @Test
    void screenSourcesRenderLabelsThroughTheTranslatableModel()
    {
        String reactor = source("NeoReactorScreen.java");
        String tank = source("NeoStorageTankScreen.java");
        assertTrue(reactor.contains("NeoClientGui.reactorLabels(this.menu.values())"));
        assertTrue(reactor.contains("Component.translatable(label.key(), label.args().toArray())"));
        assertTrue(reactor.contains("NeoClientGui.reactorLabelY(i)"));
        assertFalse(reactor.contains("\"Input:"), "reactor label must not be hard-coded English");
        assertFalse(reactor.contains("\"Temperature:"), "reactor label must not be hard-coded English");
        assertTrue(tank.contains("NeoClientGui.tankLabels(this.menu.values())"));
        assertTrue(tank.contains("Component.translatable(label.key(), label.args().toArray())"));
        assertTrue(tank.contains("NeoClientGui.tankLabelY(i)"));
        assertFalse(tank.contains("\"Water:"), "tank label must not be hard-coded English");
        for (String screen : List.of(reactor, tank))
        {
            assertTrue(screen.contains("NeoClientGui.PANEL_WIDTH"));
            assertFalse(screen.contains("imageWidth = 176"), "width must come from the layout contract");
        }
    }

    @Test
    void screenRegistrationCoversEveryMenuOnTheClientOnly()
    {
        String screens = source("NeoClientScreens.java");
        assertTrue(screens.contains("value = Dist.CLIENT"), "screens must be client-only");
        assertTrue(screens.contains("event.register(NeoContent.REACTOR_MENU.get(), NeoReactorScreen::new)"));
        assertTrue(screens.contains("event.register(NeoContent.STORAGE_TANK_MENU.get(), NeoStorageTankScreen::new)"));
        assertEquals(List.of("reactor", "storage_tank", "pump", "heating_mantle", "process_heater"),
                NeoClientGui.SCREENS.stream().map(NeoClientGui.ScreenBinding::menuPath).toList());
        for (NeoClientGui.ScreenBinding binding : NeoClientGui.SCREENS)
        {
            assertTrue(Files.isRegularFile(SOURCE.resolve(binding.screenClass() + ".java")),
                    "missing screen class " + binding.screenClass());
            assertTrue(screens.contains(binding.screenClass() + "::new"),
                    "screen " + binding.screenClass() + " is not registered");
        }
    }

    @Test
    void screenAndTooltipLanguageKeysExistInBothLanguages()
    {
        JsonObject en = json(ASSETS.resolve("lang/en_us.json"));
        JsonObject zh = json(ASSETS.resolve("lang/zh_cn.json"));
        assertEquals(en.keySet(), zh.keySet(), "en_us and zh_cn key sets must match");
        for (String key : NeoClientGui.ALL_LANG_KEYS)
        {
            assertTrue(en.has(key) && !en.get(key).getAsString().isBlank(), "en_us missing " + key);
            assertTrue(zh.has(key) && !zh.get(key).getAsString().isBlank(), "zh_cn missing " + key);
            assertEquals(placeholders(en.get(key).getAsString()), placeholders(zh.get(key).getAsString()),
                    "placeholder count differs for " + key);
        }
        for (NeoClientGui.Label label : NeoClientGui.reactorLabels(
                new NeoClientGui.ReactorValues(0, 0, 0, 0, 0, 0, 0, 0)))
        {
            assertTrue(en.has(label.key()) && zh.has(label.key()), "untranslated label " + label.key());
            assertTrue(placeholders(en.get(label.key()).getAsString()) >= label.args().size(),
                    "too few placeholders for " + label.key());
        }
        for (NeoClientGui.Label label : NeoClientGui.tankLabels(new NeoClientGui.TankValues(0, 0)))
        {
            assertTrue(en.has(label.key()) && zh.has(label.key()), "untranslated label " + label.key());
            assertTrue(placeholders(en.get(label.key()).getAsString()) >= label.args().size(),
                    "too few placeholders for " + label.key());
        }
    }

    @Test
    void apparatusTooltipsUseTheLanguageKeyedContract()
    {
        String item = source("NeoApparatusItem.java");
        assertTrue(item.contains("NeoClientGui.KEY_TOOLTIP_APPARATUS_ID"));
        assertTrue(item.contains("NeoClientGui.KEY_TOOLTIP_APPARATUS_FAMILY"));
        assertTrue(item.contains("NeoClientGui.KEY_TOOLTIP_APPARATUS_CAPACITY"));
        assertTrue(item.contains("NeoClientGui.KEY_TOOLTIP_APPARATUS_FLAGS"));
        assertTrue(item.contains("Component.translatable(NeoClientGui.KEY_TOOLTIP_APPARATUS_ID"));
        assertFalse(item.contains("\"apparatus: "), "tooltip must not be hard-coded English");
        assertFalse(item.contains("\"capacity: "), "tooltip must not be hard-coded English");
        assertFalse(item.contains("\"flags: "), "tooltip must not be hard-coded English");
    }

    @Test
    void apparatusModelsDeclareCutoutRenderTypeAndMapAllFiveSizes()
    {
        for (String name : List.of("beaker", "round_flask"))
        {
            JsonObject blockstate = json(ASSETS.resolve("blockstates/" + name + ".json"));
            JsonObject variants = blockstate.getAsJsonObject("variants");
            for (int size = 1; size <= 5; size++)
            {
                String variant = "size=" + size;
                assertTrue(variants.has(variant), name + " blockstate missing " + variant);
                String modelId = "chemical:block/" + name + "_s" + size;
                assertEquals(modelId, variants.getAsJsonObject(variant).get("model").getAsString());
                JsonObject model = json(ASSETS.resolve("models/block/" + name + "_s" + size + ".json"));
                assertEquals("minecraft:cutout", model.get("render_type").getAsString(),
                        name + "_s" + size + " must render glass with the cutout render type");
                JsonObject textures = model.getAsJsonObject("textures");
                for (String ref : List.of("chemical:block/andesite_casing", "chemical:block/brass",
                        "chemical:block/glass"))
                {
                    boolean present = textures.entrySet().stream()
                            .anyMatch(e -> e.getValue().getAsString().equals(ref));
                    assertTrue(present, name + "_s" + size + " is missing texture reference " + ref);
                }
                for (String texture : List.of("andesite_casing", "brass", "glass"))
                {
                    Path png = ASSETS.resolve("textures/block/" + texture + ".png");
                    assertTrue(Files.isRegularFile(png), "missing texture " + png.toAbsolutePath());
                }
            }
            JsonObject itemModel = json(ASSETS.resolve("models/item/" + name + ".json"));
            assertEquals("chemical:block/" + name + "_s3", itemModel.get("parent").getAsString(),
                    name + " item model should reuse the size-3 block model");
        }
    }
}
