package com.chemical.apparatus;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P1.3: the family / alias layer of {@link ApparatusRegistry}, driven with the
 * real bundled JSON and no Minecraft bootstrap (no {@code ModList}, no
 * {@code FMLPaths}). The legacy table is registered first, then the family and
 * alias tables, which mirrors the mod-assets pass of
 * {@link ApparatusRegistry#loadBuiltin()}.
 *
 * <p>P1.3 fix: {@link ApparatusRegistry#get(String)} is an exact lookup again so
 * game behaviour keyed by a legacy id (drop funnel, multi-neck flask, ...) keeps
 * working; {@link ApparatusRegistry#getOrAlias(String)} is the family-facing
 * lookup that resolves a legacy alias to the family absorbing it.</p>
 *
 * <p>The test clears the static tables before and after itself, so it neither
 * depends on nor leaks registry state into other test classes.</p>
 */
class ApparatusFamiliesTest
{
    private static final String RESOURCE_DIR = "/assets/chemical/apparatus/";
    private static final int LEGACY_COUNT = 99;
    private static final int FAMILY_COUNT = 36;
    private static final int ALIAS_COUNT = 99;

    private static JsonElement document(String name) throws IOException
    {
        try (InputStream in = ApparatusFamiliesTest.class.getResourceAsStream(RESOURCE_DIR + name))
        {
            assertNotNull(in, "missing bundled resource " + RESOURCE_DIR + name);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /** families.json as an ordered map: family id -> variant ids. */
    private static Map<String, List<String>> familyTable() throws IOException
    {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (JsonElement el : document("families.json").getAsJsonObject().getAsJsonArray("families"))
        {
            JsonObject family = el.getAsJsonObject();
            List<String> variants = new ArrayList<>();
            for (JsonElement variant : family.getAsJsonArray("variants"))
                variants.add(variant.getAsString());
            out.put(family.get("id").getAsString(), List.copyOf(variants));
        }
        return out;
    }

    private static JsonObject legacyEntry(String id) throws IOException
    {
        for (JsonElement el : document("builtin.json").getAsJsonArray())
        {
            JsonObject o = el.getAsJsonObject();
            if (o.get("id").getAsString().equals(id)) return o;
        }
        throw new AssertionError("missing legacy apparatus " + id);
    }

    private static List<String> ids(List<ApparatusType> types)
    {
        return types.stream().map(ApparatusType::id).toList();
    }

    @BeforeAll
    static void loadBundledDataWithoutMinecraft() throws IOException
    {
        ApparatusRegistry.clearTables();

        JsonArray builtin = document("builtin.json").getAsJsonArray();
        assertEquals(LEGACY_COUNT, builtin.size(), "legacy apparatus count");
        for (JsonElement el : builtin)
            ApparatusRegistry.register(ApparatusRegistry.parseApparatus(el.getAsJsonObject()));

        JsonArray families = document("families.json").getAsJsonObject().getAsJsonArray("families");
        JsonObject aliases = document("aliases.json").getAsJsonObject().getAsJsonObject("aliases");
        assertEquals(FAMILY_COUNT, families.size(), "family count");
        assertEquals(ALIAS_COUNT, aliases.size(), "alias count");

        ApparatusRegistry.loadFamilies(families);
        ApparatusRegistry.loadAliases(aliases);
    }

    @AfterAll
    static void clearRegistry()
    {
        ApparatusRegistry.clearTables();
    }

    @Test
    void registersOneTypePerFamilyInFamilyTableOrder() throws IOException
    {
        Map<String, List<String>> table = familyTable();
        assertEquals(FAMILY_COUNT, ApparatusRegistry.families().size());
        assertEquals(List.copyOf(table.keySet()), ids(ApparatusRegistry.families()));
        for (String family : table.keySet())
            assertTrue(ApparatusRegistry.get(family).isPresent(), "family not registered: " + family);
    }

    @Test
    void familyCopiesAttributesFromItsFirstVariant() throws IOException
    {
        JsonObject firstVariant = legacyEntry("round_flask");
        ApparatusType flask = ApparatusRegistry.get("flask").orElseThrow();
        assertEquals("flask", flask.id());
        assertEquals("Flask", flask.nameEn());
        assertEquals(firstVariant.get("shape").getAsString(), flask.shape());
        assertEquals(firstVariant.get("capacity").getAsInt(), flask.capacity());
    }

    @Test
    void everyLegacyIdResolvesThroughItsAlias() throws IOException
    {
        JsonObject aliases = document("aliases.json").getAsJsonObject().getAsJsonObject("aliases");
        assertEquals(ALIAS_COUNT, aliases.size());
        for (Map.Entry<String, JsonElement> entry : aliases.entrySet())
        {
            String legacyId = entry.getKey();
            String family = entry.getValue().getAsJsonObject().get("family").getAsString();
            assertEquals(family, ApparatusRegistry.familyOf(legacyId).orElse(null),
                    "familyOf(" + legacyId + ")");
            // Exact lookup keeps the legacy type during P1; only getOrAlias resolves the family.
            assertEquals(legacyId, ApparatusRegistry.get(legacyId).map(ApparatusType::id).orElse(null),
                    "get(" + legacyId + ")");
            assertEquals(family, ApparatusRegistry.getOrAlias(legacyId).map(ApparatusType::id).orElse(null),
                    "getOrAlias(" + legacyId + ")");
        }
    }

    @Test
    void exactLegacyStaysExactWhileAliasResolvesToItsFamily()
    {
        ApparatusType exact = ApparatusRegistry.get("round_flask").orElseThrow();
        assertEquals("round_flask", exact.id(), "get() must not alias-resolve");
        ApparatusType viaAlias = ApparatusRegistry.getOrAlias("round_flask").orElseThrow();
        assertEquals("flask", viaAlias.id());
        assertEquals("flask", ApparatusRegistry.familyOf("round_flask").orElseThrow());
        assertEquals("retort", ApparatusRegistry.getOrAlias("retort").orElseThrow().id());
    }

    @Test
    void flaskExposesItsElevenLegacyVariants() throws IOException
    {
        List<String> expected = familyTable().get("flask");
        assertEquals(11, expected.size(), "families.json must list 11 flask variants");
        List<ApparatusType> variants = ApparatusRegistry.variantsOf("flask");
        assertEquals(11, variants.size());
        assertEquals(expected, ids(variants));
        assertTrue(ids(variants).contains("distillation_flask"));
    }

    @Test
    void familiesExposeTheirVariantCounts() throws IOException
    {
        Map<String, List<String>> table = familyTable();
        for (Map.Entry<String, List<String>> entry : table.entrySet())
            assertEquals(entry.getValue().size(), ApparatusRegistry.variantsOf(entry.getKey()).size(),
                    "variantsOf(" + entry.getKey() + ")");
    }

    @Test
    void unknownIdFallsBackWithoutThrowing()
    {
        ApparatusType fallback = assertDoesNotThrow(() -> ApparatusRegistry.getOrFallback("not_a_real_apparatus"));
        assertEquals("beaker", fallback.id());
        assertFalse(ApparatusRegistry.get("not_a_real_apparatus").isPresent());
        assertFalse(ApparatusRegistry.familyOf("not_a_real_apparatus").isPresent());
        assertTrue(ApparatusRegistry.variantsOf("not_a_family").isEmpty());
        assertEquals("beaker", assertDoesNotThrow(() -> ApparatusRegistry.getOrFallback(null)).id());
        assertThrows(IllegalArgumentException.class, () -> ApparatusRegistry.getOrThrow("not_a_real_apparatus"));
    }

    /**
     * The config pass runs after the family pass, so a later registration of a
     * family id must win for the family id and for every alias pointing at it,
     * while the exact legacy type stays untouched (this toggles the tables and
     * restores the family afterwards).
     */
    @Test
    void aLaterRegistrationOverridesTheFamilyType() throws IOException
    {
        ApparatusType family = ApparatusRegistry.get("flask").orElseThrow();
        String exactRoundFlask = legacyEntry("round_flask").get("name_en").getAsString();
        try
        {
            JsonObject override = new JsonObject();
            override.addProperty("id", "flask");
            override.addProperty("name_en", "Flask Override");
            ApparatusRegistry.register(ApparatusRegistry.parseApparatus(override));
            assertEquals("Flask Override", ApparatusRegistry.get("flask").orElseThrow().nameEn());
            assertEquals("Flask Override", ApparatusRegistry.getOrAlias("round_flask").orElseThrow().nameEn());
            assertEquals(exactRoundFlask, ApparatusRegistry.get("round_flask").orElseThrow().nameEn(),
                    "exact legacy round_flask must not pick up the family override");
        }
        finally
        {
            ApparatusRegistry.register(family);
        }
        assertEquals("Flask", ApparatusRegistry.getOrAlias("round_flask").orElseThrow().nameEn());
        assertEquals(exactRoundFlask, ApparatusRegistry.get("round_flask").orElseThrow().nameEn());
    }
}
