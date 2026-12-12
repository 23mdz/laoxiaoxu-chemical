package com.chemical.apparatus;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P1.4b asset test: every multi-variant family item model must switch to the
 * selected variant's existing {@code models/item/<variant>.json} through the
 * {@code chemical:variant} predicate, in families.json order. The predicate is
 * registered by {@code com.chemical.client.ApparatusVariantModels}; this test
 * runs without a Minecraft bootstrap, like {@link ApparatusVariantTest}.
 */
class ApparatusItemModelTest
{
    private static final String APPARATUS_DIR = "/assets/chemical/apparatus/";
    private static final String MODEL_DIR = "/assets/chemical/models/item/";

    private static byte[] resource(String path) throws IOException
    {
        try (InputStream in = ApparatusItemModelTest.class.getResourceAsStream(path))
        {
            assertNotNull(in, "missing bundled resource " + path);
            return in.readAllBytes();
        }
    }

    private static JsonObject model(String id) throws IOException
    {
        return JsonParser.parseString(new String(resource(MODEL_DIR + id + ".json"),
                StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static boolean modelExists(String id)
    {
        return ApparatusItemModelTest.class.getResource(MODEL_DIR + id + ".json") != null;
    }

    private static List<JsonObject> families() throws IOException
    {
        JsonArray array = JsonParser.parseString(new String(resource(APPARATUS_DIR + "families.json"),
                StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("families");
        List<JsonObject> out = new ArrayList<>(array.size());
        for (JsonElement element : array) out.add(element.getAsJsonObject());
        return out;
    }

    private static List<String> variants(JsonObject family)
    {
        List<String> out = new ArrayList<>();
        for (JsonElement element : family.getAsJsonArray("variants")) out.add(element.getAsString());
        return out;
    }

    private static Map<Integer, String> overrides(JsonObject document)
    {
        Map<Integer, String> out = new LinkedHashMap<>();
        if (!document.has("overrides")) return out;
        for (JsonElement element : document.getAsJsonArray("overrides"))
        {
            JsonObject override = element.getAsJsonObject();
            JsonObject predicate = override.getAsJsonObject("predicate");
            assertEquals(1, predicate.size(), "one predicate per override");
            assertTrue(predicate.has(ApparatusModelProperties.VARIANT.toString()),
                    "predicate must be " + ApparatusModelProperties.VARIANT);
            int index = predicate.get(ApparatusModelProperties.VARIANT.toString()).getAsInt();
            String target = override.get("model").getAsString();
            assertFalse(out.containsKey(index), "duplicate predicate index " + index);
            out.put(index, target);
        }
        return out;
    }

    /** The family item model lists exactly the variant models, at their family index. */
    @Test
    void familyModelsCoverEveryVariantAtItsFamilyIndex() throws IOException
    {
        for (JsonObject family : families())
        {
            String familyId = family.get("id").getAsString();
            assertTrue(modelExists(familyId), "missing family item model " + familyId);
            Map<Integer, String> actual = overrides(model(familyId));
            List<String> variants = variants(family);
            Map<Integer, String> expected = new LinkedHashMap<>();
            for (int index = 0; index < variants.size(); index++)
            {
                String variant = variants.get(index);
                assertTrue(modelExists(variant), "missing variant item model " + variant);
                // the family's own item model is the first variant's model for the
                // common case; an override for it would reference itself
                if (variant.equals(familyId)) continue;
                expected.put(index, "chemical:item/" + variant);
            }
            assertEquals(expected, actual, "overrides of " + familyId);
        }
    }

    /** Single-variant families need no predicate entry at all. */
    @Test
    void singleVariantFamiliesHaveNoOverrides() throws IOException
    {
        int checked = 0;
        for (JsonObject family : families())
        {
            if (variants(family).size() > 1) continue;
            checked++;
            assertFalse(model(family.get("id").getAsString()).has("overrides"),
                    family.get("id").getAsString() + " has a single variant and needs no overrides");
        }
        assertTrue(checked > 0, "expected single-variant families in families.json");
    }

    /** Acceptance families of P1.4b: test tube / flask / bottle / gauge / separating funnel. */
    @Test
    void acceptanceFamiliesSwitchToTheirVariantModels() throws IOException
    {
        Map<String, JsonObject> byId = new LinkedHashMap<>();
        for (JsonObject family : families()) byId.put(family.get("id").getAsString(), family);
        for (String familyId : List.of("test_tube", "flask", "bottle", "gauge", "separating_funnel"))
        {
            JsonObject family = byId.get(familyId);
            assertNotNull(family, "missing family " + familyId);
            List<String> variants = variants(family);
            assertTrue(variants.size() > 1, familyId + " must be multi-variant");
            Map<Integer, String> actual = overrides(model(familyId));
            for (int index = 0; index < variants.size(); index++)
            {
                if (variants.get(index).equals(familyId)) continue;
                assertEquals("chemical:item/" + variants.get(index), actual.get(index),
                        familyId + " variant " + index);
            }
        }
        assertEquals("chemical:item/graduated_tube",
                overrides(model("test_tube")).get(1), "test_tube -> graduated_tube");
        assertEquals("chemical:item/thermometer",
                overrides(model("gauge")).get(0), "gauge base is the thermometer");
        assertEquals("chemical:item/globe_sep_funnel",
                overrides(model("separating_funnel")).get(1), "separating funnel -> globe");
    }

    /** No override may point back at the family item model (self reference). */
    @Test
    void overridesNeverReferenceTheirOwnFamilyModel() throws IOException
    {
        for (JsonObject family : families())
        {
            String familyId = family.get("id").getAsString();
            for (String target : overrides(model(familyId)).values())
                assertFalse(target.equals("chemical:item/" + familyId),
                        familyId + " override references itself");
        }
    }
}
