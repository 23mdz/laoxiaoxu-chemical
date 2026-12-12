package com.chemical.compat.jei;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.core.effect.EffectRegistry;
import com.chemical.core.effect.SarEngine;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V1.6 identity display: {@code common_name} parsing/defaults, the four
 * identity elements shown for a known substance, the "未命名/UNKNOWN" label for
 * unknown data, and the guarantee that the UI data source carries no
 * production/acquisition fields.
 */
class IdentityDisplayTest
{
    private static final Set<String> FORBIDDEN_UI_FIELDS = Set.of(
            "recipe", "recipes", "synthesis", "synthesize", "craft", "crafting",
            "obtain", "acquisition", "produce", "production", "ingredient", "assemble");

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static SpeciesExtras parseExtras(String json)
    {
        JsonObject object = JsonParser.parseString(json).getAsJsonObject();
        return DataSpeciesCatalog.parseExtras(object, "C2H6O");
    }

    private static Substance substance(String id, String nameEn, String nameZh, String formula)
    {
        return new Substance(id, formula, nameEn, nameZh, SubstanceState.SOLID,
                0xFFFFFFFF, 1.4, 180.16, 135, 140, Set.of());
    }

    private static Path dataDir()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate data/chemical from " + Path.of("").toAbsolutePath());
    }

    private static JsonArray builtinSubstances()
    {
        try
        {
            String text = Files.readString(dataDir().resolve("substances/builtin.json"),
                    StandardCharsets.UTF_8);
            return JsonParser.parseString(text).getAsJsonArray();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read builtin.json", e);
        }
    }

    private static boolean containsForbidden(String name)
    {
        String lower = name.toLowerCase(Locale.ROOT);
        for (String token : FORBIDDEN_UI_FIELDS)
            if (lower.contains(token)) return true;
        return false;
    }

    // ------------------------------------------------------------------
    // common_name parsing
    // ------------------------------------------------------------------

    @Test
    void commonNameParsesFromTopLevel()
    {
        SpeciesExtras extras = parseExtras("""
                {"id": "ethanol", "formula": "C2H6O", "common_name": " 酒精 (alcohol) "}
                """);
        assertEquals("酒精 (alcohol)", extras.commonName());
        assertTrue(extras.hasCommonName());
    }

    @Test
    void commonNameDefaultsToEmpty()
    {
        List<String> legacy = List.of(
                """
                {"id": "ethanol", "formula": "C2H6O"}
                """,
                """
                {"id": "ethanol", "formula": "C2H6O", "common_name": null}
                """,
                """
                {"id": "ethanol", "formula": "C2H6O", "common_name": "   "}
                """);
        for (String json : legacy)
        {
            SpeciesExtras extras = parseExtras(json);
            assertEquals("", extras.commonName(), json);
            assertFalse(extras.hasCommonName(), json);
            assertEquals(SpeciesExtras.EMPTY, extras, json);
        }
    }

    @Test
    void fourElementStringsAreNonEmptyForAKnownSubstance()
    {
        SpeciesExtras extras = new SpeciesExtras("阿司匹林 (aspirin)",
                List.of("aromatic", "ester", "carboxyl"), List.of(), List.of(), List.of());
        Substance aspirin = substance("acetylsalicylic_acid", "Acetylsalicylic Acid",
                "乙酰水杨酸", "C9H8O4");

        SubstanceIdentity identity = SubstanceIdentity.of(aspirin, extras);
        assertFalse(identity.chemicalName().isBlank());
        assertFalse(identity.commonName().isBlank());
        assertFalse(identity.category().isBlank());
        assertFalse(identity.effects().isBlank());

        assertEquals("阿司匹林 (aspirin)", identity.commonName());
        assertTrue(identity.chemicalName().contains("Acetylsalicylic Acid"));
        assertTrue(identity.chemicalName().contains("乙酰水杨酸"));
        // acetylsalicylic acid is a hand-written drug alias in sar_rules.json
        assertTrue(EffectRegistry.drug("aspirin").isPresent());
        assertTrue(identity.effects().toLowerCase(Locale.ROOT).contains("aspirin"),
                identity.effects());
    }

    @Test
    void inferredRuleSummaryIsNonEmpty()
    {
        SpeciesExtras tagged = new SpeciesExtras("",
                List.of("aromatic", "ester", "carboxyl"), List.of(), List.of(), List.of());
        Substance probe = substance("v16_rule_probe", "Rule Probe", "规则探针", "C9H8O4");

        SarEngine.Assessment assessment = SarEngine.infer("v16_rule_probe", tagged);
        assertFalse(assessment.isUnknown());
        assertFalse(assessment.handwritten());

        SubstanceIdentity identity = SubstanceIdentity.of(probe, tagged);
        assertFalse(identity.effects().isBlank());
        assertFalse(identity.effects().equals(SubstanceIdentity.UNKNOWN));
        assertTrue(identity.effects().toLowerCase(Locale.ROOT).contains("analgesic"),
                identity.effects());
    }

    // ------------------------------------------------------------------
    // unknown data labels
    // ------------------------------------------------------------------

    @Test
    void unknownSubstanceShowsUnnamedAndUnknown()
    {
        SubstanceIdentity unknown = SubstanceIdentity.of(null, null);
        assertEquals(SubstanceIdentity.UNNAMED, unknown.chemicalName());
        assertEquals(SubstanceIdentity.UNNAMED, unknown.commonName());
        assertEquals(SubstanceIdentity.UNKNOWN, unknown.category());
        assertEquals(SubstanceIdentity.UNKNOWN, unknown.effects());
        assertTrue(unknown.chemicalName().contains("未命名"));
        assertTrue(unknown.chemicalName().contains("UNKNOWN"));

        // a registered substance with no authored common_name is named, not invented
        Substance water = new Substance("water", "H2O", "Water", "水", SubstanceState.LIQUID,
                0xFF3F76E4, 1.0, 18.02, 0, 100, Set.of("solvent"));
        SubstanceIdentity known = SubstanceIdentity.of(water, SpeciesExtras.EMPTY);
        assertEquals("Water (水)", known.chemicalName());
        assertEquals(SubstanceIdentity.UNKNOWN, known.commonName());
        assertFalse(known.category().isBlank());
        assertFalse(known.effects().isBlank());
    }

    // ------------------------------------------------------------------
    // UI data source contains no production information
    // ------------------------------------------------------------------

    @Test
    void uiDataSourceHasNoProductionFields()
    {
        for (RecordComponent component : SubstanceIdentity.class.getRecordComponents())
            assertFalse(containsForbidden(component.getName()),
                    "record component exposes production data: " + component.getName());
        for (Method method : SubstanceIdentity.class.getDeclaredMethods())
        {
            assertFalse(containsForbidden(method.getName()),
                    "method exposes production data: " + method.getName());
            assertFalse(method.getReturnType().getName().startsWith("com.chemical.reaction."),
                    "method returns reaction data: " + method.getName());
            for (Class<?> parameter : method.getParameterTypes())
                assertFalse(parameter.getName().startsWith("com.chemical.reaction."),
                        "method takes reaction data: " + method.getName());
        }

        SpeciesExtras extras = new SpeciesExtras("酒精 (alcohol)",
                List.of("hydroxyl"), List.of(), List.of(), List.of());
        Substance ethanol = new Substance("ethanol", "C2H6O", "Ethanol", "乙醇",
                SubstanceState.LIQUID, 0xFFE8E8F0, 0.789, 46.07, -114, 78, Set.of("solvent"));
        SubstanceIdentity identity = SubstanceIdentity.of(ethanol, extras);
        for (String value : List.of(identity.chemicalName(), identity.commonName(),
                identity.category(), identity.effects()))
        {
            assertFalse(containsForbidden(value), "identity text exposes production data: " + value);
        }
    }

    // ------------------------------------------------------------------
    // shipped data
    // ------------------------------------------------------------------

    @Test
    void shippedSubstancesAuthorCommonNames()
    {
        JsonArray entries = builtinSubstances();
        Set<String> authored = new TreeSet<>();
        for (JsonElement element : entries)
        {
            JsonObject object = element.getAsJsonObject();
            String common = object.has("common_name") && object.get("common_name").isJsonPrimitive()
                    ? object.get("common_name").getAsString() : "";
            if (!common.isBlank()) authored.add(object.get("id").getAsString());
        }
        assertTrue(authored.size() >= 25,
                "expected at least 25 authored common names, got " + authored.size());

        Set<String> required = Set.of("water", "ethanol", "acetic_acid", "acetylsalicylic_acid",
                "sodium_chloride", "sodium_hypochlorite", "hydrochloric_acid", "sulfuric_acid",
                "nitric_acid", "ammonia", "chlorine", "carbon_monoxide", "hydrogen_cyanide",
                "sulfur_dioxide", "benzene", "toluene", "methanol", "acetone", "glycerin",
                "glucose", "sucrose", "urea");
        assertTrue(authored.containsAll(required), "missing common names: " + required);

        JsonObject water = null;
        for (JsonElement element : entries)
            if ("water".equals(element.getAsJsonObject().get("id").getAsString()))
                water = element.getAsJsonObject();
        assertNotNull(water);
        SpeciesExtras extras = DataSpeciesCatalog.parseExtras(water, "H2O");
        assertTrue(extras.hasCommonName());
        assertEquals(water.get("common_name").getAsString(), extras.commonName());
    }
}
