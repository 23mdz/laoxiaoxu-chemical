package com.chemical.block;

import com.chemical.blockentity.GasTankBlockEntity;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V7.6b registration + asset audit for the placeable gas tank.
 *
 * <p>A plain JUnit JVM cannot boot Forge, so this test covers what is testable
 * headlessly: the registry handles exist with the expected types (reflection,
 * no class initialisation), the blockstate/model/item-model graph and textures
 * resolve in the source tree, both lang files carry the new keys, and the
 * bundled rating file is the one the block entity reads. The in-world
 * registration/lifecycle is exercised by {@code GasTankSelfTest} on the
 * headless server.</p>
 */
class GasTankAssetsTest
{
    // ------------------------------------------------------------ registration ----

    @Test
    void registrationHandlesExistWithTheExpectedTypes() throws Exception
    {
        Class<?> registries = Class.forName("com.chemical.ChemicalRegistries", false,
                GasTankAssetsTest.class.getClassLoader());
        Field block = field(registries, "GAS_TANK_BLOCK");
        Field item = field(registries, "GAS_TANK_ITEM");
        Field blockEntity = field(registries, "GAS_TANK_BLOCK_ENTITY");
        assertNotNull(block);
        assertNotNull(item);
        assertNotNull(blockEntity);
        assertTrue(blockEntity.getGenericType().getTypeName().contains("GasTankBlockEntity"),
                "the block entity handle must be typed for GasTankBlockEntity: "
                        + blockEntity.getGenericType().getTypeName());
        assertEquals("gas_tank", GasTankBlock.ID);
    }

    // -------------------------------------------------------------- assets/data ----

    @Test
    void blockstatesAndModelsResolve() throws IOException
    {
        Path assets = resources().resolve("assets/chemical");
        JsonObject state = json(assets.resolve("blockstates/gas_tank.json"));
        JsonObject variant = state.getAsJsonObject("variants").getAsJsonObject("");
        String model = variant.get("model").getAsString();
        assertEquals("chemical:block/gas_tank", model);

        Path modelPath = assets.resolve("models/block/gas_tank.json");
        JsonObject blockModel = json(modelPath);
        assertEquals("block/cube_bottom_top", blockModel.get("parent").getAsString());
        JsonObject textures = blockModel.getAsJsonObject("textures");
        for (String key : List.of("top", "side", "bottom"))
            assertTrue(textures.has(key), "block model is missing the " + key + " texture slot");
        for (String key : textures.keySet())
        {
            String texture = textures.get(key).getAsString();
            assertTrue(texture.startsWith("chemical:"), key + " must be a mod texture");
            Path png = assets.resolve("textures/"
                    + texture.substring("chemical:".length()) + ".png");
            assertTrue(Files.isRegularFile(png), "missing texture " + png);
        }

        JsonObject itemModel = json(assets.resolve("models/item/gas_tank.json"));
        assertEquals("chemical:block/gas_tank", itemModel.get("parent").getAsString());
    }

    @Test
    void langFilesCarryEveryGasTankKey() throws IOException
    {
        Path lang = resources().resolve("assets/chemical/lang");
        List<String> required = List.of(
                "block.chemical.gas_tank", "item.chemical.gas_tank",
                "chemical.gas_tank.status", "chemical.gas_tank.filled",
                "chemical.gas_tank.discharged", "chemical.gas_tank.full",
                "chemical.gas_tank.overpressure", "chemical.gas_tank.gas_only",
                "chemical.gas_tank.open", "chemical.gas_tank.empty",
                "chemical.gas_tank.target_full");
        for (String file : List.of("en_us.json", "zh_cn.json"))
        {
            JsonObject data = json(lang.resolve(file));
            for (String key : required)
                assertTrue(data.has(key), file + " is missing " + key);
        }
    }

    @Test
    void bundledRatingFileIsTheOneTheBlockEntityReads() throws IOException
    {
        Path rating = resources().resolve(GasTankBlockEntity.CONFIG_RESOURCE);
        assertTrue(Files.isRegularFile(rating), "missing bundled rating " + rating);
        JsonObject data = json(rating);
        assertEquals(GasTankBlockEntity.DEFAULT_CAPACITY_ML, data.get("capacity_ml").getAsInt(),
                "the shipped file must agree with the default capacity");
        assertEquals(GasTankBlockEntity.DEFAULT_MAX_PRESSURE_KPA,
                data.get("max_pressure_kpa").getAsDouble(), 1.0e-9,
                "the shipped file must agree with the default rating");
        assertTrue(GasTankBlockEntity.MIN_CAPACITY_ML < GasTankBlockEntity.MAX_CAPACITY_ML);
        assertTrue(GasTankBlockEntity.MIN_MAX_PRESSURE_KPA
                < GasTankBlockEntity.MAX_MAX_PRESSURE_KPA);
    }

    // -------------------------------------------------------------------- helpers ----

    private static Field field(Class<?> type, String name) throws NoSuchFieldException
    {
        Field field = type.getDeclaredField(name);
        assertTrue(java.lang.reflect.Modifier.isStatic(field.getModifiers()),
                name + " must be a static registry handle");
        return field;
    }

    private static JsonObject json(Path file) throws IOException
    {
        assertTrue(Files.isRegularFile(file), "missing " + file);
        return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                .getAsJsonObject();
    }

    private static Path resources() throws IOException
    {
        Path direct = Path.of("src", "main", "resources");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null && Files.isDirectory(parent.resolve("src/main/resources")))
            return parent.resolve("src/main/resources");
        throw new IOException("cannot locate src/main/resources from "
                + Path.of("").toAbsolutePath());
    }
}
