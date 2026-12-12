package com.chemical.apparatus;

import com.chemical.util.ContainerItemBehavior;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P1.4 variant plumbing, driven with the real bundled JSON and no Minecraft
 * bootstrap (no {@code ModList}, no {@code FMLPaths}, no {@code ItemStack}).
 *
 * <p>{@link ApparatusRegistry#resolve(String, String)} is the exact lookup
 * {@code GenericApparatusItem.typeOf(ItemStack)} and
 * {@code VesselBlockEntity} use: an exact legacy variant wins (shape / flags /
 * behaviours), the family or legacy id is the fallback when the stack carries no
 * {@code apparatus_variant} tag. The NBT half is covered by
 * {@link ContainerItemBehavior#variantOf(CompoundTag)}, the helper
 * {@code GenericApparatusItem.variantOf} delegates to (the item class itself
 * cannot be loaded without a Minecraft bootstrap because it extends
 * {@code Item}, which implements {@code FeatureElement}).</p>
 *
 * <p>The test clears the static tables before and after itself, so it neither
 * depends on nor leaks registry state into other test classes.</p>
 */
class ApparatusVariantTest
{
    private static final String RESOURCE_DIR = "/assets/chemical/apparatus/";

    private static JsonElement document(String name) throws IOException
    {
        try (InputStream in = ApparatusVariantTest.class.getResourceAsStream(RESOURCE_DIR + name))
        {
            assertNotNull(in, "missing bundled resource " + RESOURCE_DIR + name);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static JsonObject aliases() throws IOException
    {
        return document("aliases.json").getAsJsonObject().getAsJsonObject("aliases");
    }

    @BeforeAll
    static void loadBundledDataWithoutMinecraft() throws IOException
    {
        ApparatusRegistry.clearTables();

        for (JsonElement el : document("builtin.json").getAsJsonArray())
            ApparatusRegistry.register(ApparatusRegistry.parseApparatus(el.getAsJsonObject()));

        ApparatusRegistry.loadFamilies(
                document("families.json").getAsJsonObject().getAsJsonArray("families"));
        ApparatusRegistry.loadAliases(aliases());
    }

    @AfterAll
    static void clearRegistry()
    {
        ApparatusRegistry.clearTables();
    }

    @Test
    void exactVariantWinsOverItsFamilyForShapeAndFlags()
    {
        ApparatusType family = ApparatusRegistry.get("flask").orElseThrow();
        assertEquals("round_flask", family.shape(), "family copies its first variant");

        ApparatusType variant = ApparatusRegistry.resolve("flask", "multi_neck_flask");
        assertEquals("multi_neck_flask", variant.id());
        assertEquals("multi_flask", variant.shape(), "the variant shape, not the family's");
        assertTrue(variant.hasFlag("REACTOR"));
        assertFalse(variant.hasFlag("SEALED"));

        // flags may differ inside one family: a stoppered tube is sealed, the family is not
        assertFalse(ApparatusRegistry.resolve("test_tube", "").hasFlag("SEALED"));
        assertTrue(ApparatusRegistry.resolve("test_tube", "stoppered_tube").hasFlag("SEALED"));
    }

    @Test
    void familyWithoutAVariantKeepsTheFamilyAttributes()
    {
        ApparatusType family = ApparatusRegistry.resolve("flask", "");
        assertEquals("flask", family.id());
        assertEquals(ApparatusRegistry.get("flask").orElseThrow().shape(), family.shape());
        assertEquals("flask", ApparatusRegistry.resolve("flask", null).id(),
                "a null variant means no variant");
        // a variant removed by a content pack must not break the item
        assertEquals("flask", ApparatusRegistry.resolve("flask", "no_such_variant").id());
    }

    @Test
    void legacyIdWithoutAVariantKeepsItsExactBehaviour() throws IOException
    {
        ApparatusType exact = ApparatusRegistry.resolve("retort", "");
        assertEquals("retort", exact.id(), "no alias resolution for a legacy stack");
        assertEquals("retort", exact.shape());
        assertTrue(exact.hasFlag("DISTILLS"));
        assertFalse(ApparatusRegistry.resolve("flask", "").hasFlag("DISTILLS"),
                "the family must not absorb the legacy retort capability");

        // every legacy id (old item NBT) still resolves to itself when no variant is set
        for (Map.Entry<String, JsonElement> entry : aliases().entrySet())
            assertEquals(entry.getKey(), ApparatusRegistry.resolve(entry.getKey(), "").id(),
                    "legacy id " + entry.getKey());
    }

    @Test
    void everyFamilyVariantResolvesThroughTheVariantLayer() throws IOException
    {
        for (JsonElement el : document("families.json").getAsJsonObject().getAsJsonArray("families"))
        {
            JsonObject family = el.getAsJsonObject();
            String familyId = family.get("id").getAsString();
            for (JsonElement variant : family.getAsJsonArray("variants"))
            {
                String variantId = variant.getAsString();
                assertEquals(variantId, ApparatusRegistry.resolve(familyId, variantId).id(),
                        familyId + " / " + variantId);
                assertEquals(ApparatusRegistry.get(variantId).orElseThrow().shape(),
                        ApparatusRegistry.resolve(familyId, variantId).shape(),
                        familyId + " / " + variantId + " shape");
            }
        }
    }

    @Test
    void familyIdResolvesToItsBaseVariantForAttachmentChecks()
    {
        // P1.5d: an attachment saved as a family id behaves as the family base
        // variant; the variant id itself and a different variant keep their id.
        assertEquals("thermometer", ApparatusRegistry.baseVariantOf("gauge"));
        assertEquals("thermometer", ApparatusRegistry.baseVariantOf("thermometer"));
        assertEquals("hydrometer", ApparatusRegistry.baseVariantOf("hydrometer"));
        assertEquals("litmus_paper", ApparatusRegistry.baseVariantOf("indicator"));
        assertEquals("test_tube", ApparatusRegistry.baseVariantOf("test_tube"),
                "a family whose base variant is the family id stays unchanged");
        assertEquals("", ApparatusRegistry.baseVariantOf(""));
        assertEquals("", ApparatusRegistry.baseVariantOf(null));

        assertTrue(ApparatusRegistry.sameVariant("gauge", "thermometer"),
                "a family id attachment must satisfy the legacy thermometer check");
        assertTrue(ApparatusRegistry.sameVariant("thermometer", "gauge"));
        assertFalse(ApparatusRegistry.sameVariant("hydrometer", "thermometer"),
                "another gauge variant is not a thermometer");
        assertFalse(ApparatusRegistry.sameVariant("", "thermometer"));
        assertFalse(ApparatusRegistry.sameVariant("gauge", ""));
    }

    @Test
    void unknownIdsFallBackLikeTheyDidBefore()
    {
        assertEquals("beaker", ApparatusRegistry.resolve("no_such_apparatus", "").id());
        assertEquals("beaker", ApparatusRegistry.resolve("no_such_apparatus", "no_such_variant").id());
    }

    @Test
    void itemNbtHelperReadsTheVariantTag()
    {
        assertEquals("apparatus_variant", ContainerItemBehavior.TAG_APPARATUS_VARIANT);

        CompoundTag empty = new CompoundTag();
        assertEquals("", ContainerItemBehavior.variantOf(empty));
        assertEquals("", ContainerItemBehavior.variantOf(null));

        CompoundTag legacy = new CompoundTag();
        legacy.putString(ContainerItemBehavior.TAG_APPARATUS, "retort");
        assertEquals("", ContainerItemBehavior.variantOf(legacy));
        assertEquals("retort", ApparatusRegistry.resolve(
                legacy.getString(ContainerItemBehavior.TAG_APPARATUS),
                ContainerItemBehavior.variantOf(legacy)).id());

        CompoundTag family = new CompoundTag();
        family.putString(ContainerItemBehavior.TAG_APPARATUS, "flask");
        family.putString(ContainerItemBehavior.TAG_APPARATUS_VARIANT, "multi_neck_flask");
        // the exact NBT -> type rule typeOf(ItemStack) runs, without an ItemStack
        ApparatusType type = ApparatusRegistry.resolve(
                family.getString(ContainerItemBehavior.TAG_APPARATUS),
                ContainerItemBehavior.variantOf(family));
        assertEquals("multi_neck_flask", type.id());
        assertEquals("multi_flask", type.shape());
    }
}
