package com.chemical.block.compactor;

import com.chemical.block.CompactorBlock;
import com.chemical.block.CompressedBlock;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V7.5 registration/assets/data audit test.
 *
 * <p>A plain JUnit JVM cannot boot Forge, so this test covers the parts that
 * are testable headlessly: the registry handles exist with the expected types
 * (reflection, no class initialisation), the blockstate/model/item-model graph
 * and textures resolve in the source tree, both lang files carry the new keys,
 * the shipped rules reference real solid substances, and the compressed-block
 * NBT payload round-trips. The actual in-game registration is exercised by the
 * headless server self-test.</p>
 */
class CompactorAssetsTest
{
    private static final double EPS = 1.0e-9;

    // ------------------------------------------------------------ registration ----

    @Test
    void registrationHandlesExistWithTheExpectedTypes() throws Exception
    {
        Class<?> registries = Class.forName("com.chemical.ChemicalRegistries", false,
                CompactorAssetsTest.class.getClassLoader());
        assertNotNull(field(registries, "COMPACTOR_BLOCK"));
        assertNotNull(field(registries, "COMPACTOR_ITEM"));
        assertNotNull(field(registries, "COMPACTOR_BLOCK_ENTITY"));
        assertNotNull(field(registries, "COMPRESSED_BLOCK"));
        assertNotNull(field(registries, "COMPRESSED_BLOCK_ITEM"));
        assertNotNull(field(registries, "COMPRESSED_BLOCK_ENTITY"));
        assertTrue(field(registries, "COMPACTOR_BLOCK_ENTITY").getGenericType()
                .getTypeName().contains("CompactorBlockEntity"));
        assertTrue(field(registries, "COMPRESSED_BLOCK_ENTITY").getGenericType()
                .getTypeName().contains("CompressedBlockEntity"));
    }

    @Test
    void registryIdsMatchTheBlockClasses()
    {
        assertEquals("compactor", CompactorBlock.ID);
        assertEquals("compressed_block", CompressedBlock.ID);
        assertEquals("substance", CompressedBlock.TAG_SUBSTANCE);
        assertEquals("mass_g", CompressedBlock.TAG_MASS);
        assertEquals("density", CompressedBlock.TAG_DENSITY);
    }

    // -------------------------------------------------------------- assets/data ----

    @Test
    void blockstatesAndModelsResolve() throws IOException
    {
        Path resources = resources();
        Path assets = resources.resolve("assets/chemical");
        for (String id : List.of("compactor", "compressed_block"))
        {
            JsonObject state = json(assets.resolve("blockstates/" + id + ".json"));
            JsonObject variant = state.getAsJsonObject("variants").getAsJsonObject("");
            String model = variant.get("model").getAsString();
            assertTrue(model.startsWith("chemical:"), id + " model must be a mod model");
            Path modelPath = assets.resolve("models/" + model.substring("chemical:".length())
                    + ".json");
            assertTrue(Files.isRegularFile(modelPath), "missing block model " + modelPath);
            assertTrue(Files.isRegularFile(assets.resolve("models/item/" + id + ".json")),
                    "missing item model for " + id);
        }

        // every chemical texture referenced by the two block models must exist
        for (String modelName : List.of("compactor", "compressed_block"))
        {
            JsonObject model = json(assets.resolve("models/block/" + modelName + ".json"));
            JsonObject textures = model.getAsJsonObject("textures");
            for (String key : textures.keySet())
            {
                String texture = textures.get(key).getAsString();
                assertTrue(texture.startsWith("chemical:"), key + " must be a mod texture");
                Path png = assets.resolve("textures/"
                        + texture.substring("chemical:".length()) + ".png");
                assertTrue(Files.isRegularFile(png), "missing texture " + png);
            }
        }
    }

    @Test
    void langFilesCarryEveryCompactorKey() throws IOException
    {
        Path lang = resources().resolve("assets/chemical/lang");
        List<String> required = new ArrayList<>(List.of(
                "block.chemical.compactor", "item.chemical.compactor",
                "block.chemical.compressed_block", "item.chemical.compressed_block",
                "chemical.tooltip.compressed_block",
                "chemical.tooltip.compressed_block_fuel",
                "chemical.tooltip.compressed_block_precursor"));
        for (CompactorRules.Reason reason : CompactorRules.Reason.values())
            required.add(reason.messageKey());
        for (String file : List.of("en_us.json", "zh_cn.json"))
        {
            JsonObject data = json(lang.resolve(file));
            for (String key : required)
                assertTrue(data.has(key), file + " is missing " + key);
        }
    }

    @Test
    void shippedRulesReferenceOnlyExistingSolidSubstances() throws IOException
    {
        CompactorRules.reload();
        Set<String> solidIds = new HashSet<>();
        Set<String> allIds = new HashSet<>();
        try (var files = Files.list(resources().resolve("data/chemical/substances")))
        {
            for (Path file : files.filter(p -> p.toString().endsWith(".json")).toList())
            {
                JsonElement root = JsonParser.parseString(Files.readString(file,
                        StandardCharsets.UTF_8));
                JsonArray substances = root.isJsonArray() ? root.getAsJsonArray()
                        : root.getAsJsonObject().getAsJsonArray("substances");
                if (substances == null) continue;
                for (JsonElement element : substances)
                {
                    JsonObject substance = element.getAsJsonObject();
                    String id = substance.get("id").getAsString();
                    allIds.add(id);
                    if ("solid".equalsIgnoreCase(substance.get("state").getAsString()))
                        solidIds.add(id);
                }
            }
        }
        assertTrue(CompactorRules.ruleCount() >= 30);
        for (String id : CompactorRules.explicitSubstanceIds())
        {
            assertTrue(allIds.contains(id), "compactor rule references unknown substance " + id);
            if (CompactorRules.ruleFor(id).allowed())
                assertTrue(solidIds.contains(id),
                        "allowed compactor rule " + id + " is not a solid substance");
        }
        assertFalse(CompactorRules.ruleFor("silver_nitrate").allowed());
        assertTrue(solidIds.contains("silver_nitrate"));
    }

    // ---------------------------------------------------------------- compressed NBT ----

    @Test
    void compressedBlockPayloadRoundTripsTheThreeKeys()
    {
        CompressedBlock.Data data = new CompressedBlock.Data("sulfur", 200.0, 2.07);
        CompoundTag tag = data.toTag();
        assertEquals(3, tag.size(), "the payload is exactly substance/mass_g/density");
        assertEquals("sulfur", tag.getString(CompressedBlock.TAG_SUBSTANCE));
        assertEquals(200.0, tag.getDouble(CompressedBlock.TAG_MASS), EPS);
        assertEquals(2.07, tag.getDouble(CompressedBlock.TAG_DENSITY), EPS);

        CompressedBlock.Data loaded = CompressedBlock.Data.fromTag(tag);
        assertFalse(loaded.isEmpty());
        assertEquals("sulfur", loaded.substanceId());
        assertEquals(200.0, loaded.massG(), EPS);
        assertEquals(2.07, loaded.density(), EPS);
        assertEquals(200.0 / 2.07 * CompactorRules.press().compactionRatio(),
                loaded.blockVolumeMl(), 1.0e-6);
        assertEquals(CompactorRules.fuelTicks("sulfur", 200.0), loaded.fuelTicks(), EPS);
        assertTrue(loaded.explosivePrecursor());
    }

    @Test
    void malformedCompressedBlockPayloadIsEmptyInsteadOfGuessed()
    {
        assertTrue(CompressedBlock.Data.fromTag(null).isEmpty());
        assertTrue(CompressedBlock.Data.fromTag(new CompoundTag()).isEmpty());

        CompoundTag zeroMass = new CompressedBlock.Data("sulfur", 0.0, 2.07).toTag();
        assertTrue(CompressedBlock.Data.fromTag(zeroMass).isEmpty());
        CompoundTag nanMass = new CompoundTag();
        nanMass.putString(CompressedBlock.TAG_SUBSTANCE, "sulfur");
        nanMass.putDouble(CompressedBlock.TAG_MASS, Double.NaN);
        nanMass.putDouble(CompressedBlock.TAG_DENSITY, 2.07);
        assertTrue(CompressedBlock.Data.fromTag(nanMass).isEmpty());
        CompoundTag zeroDensity = new CompoundTag();
        zeroDensity.putString(CompressedBlock.TAG_SUBSTANCE, "sulfur");
        zeroDensity.putDouble(CompressedBlock.TAG_MASS, 100.0);
        zeroDensity.putDouble(CompressedBlock.TAG_DENSITY, 0.0);
        assertTrue(CompressedBlock.Data.fromTag(zeroDensity).isEmpty());
        CompoundTag blankId = new CompressedBlock.Data("", 100.0, 2.07).toTag();
        assertTrue(CompressedBlock.Data.fromTag(blankId).isEmpty());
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
