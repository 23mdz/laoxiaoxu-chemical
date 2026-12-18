package com.chemical.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V17.1 acceptance evidence for the built-in substance ownership fix (R-I1,
 * R-I2): the 208 shipped substances are pre-registered as {@code chemical:*},
 * the public register path rejects the reserved namespace, the shipped data
 * stays the source of truth, and third parties extend built-ins explicitly.
 */
class BuiltinOwnershipTest
{
    private static final NamespacedId WATER = NamespacedId.parse("chemical:water");
    private static final List<String> SHIPPED_FILES =
            List.of("builtin.json", "p4_ions.json", "p4_soap.json", "urotropine.json");

    @BeforeEach
    void resetBefore()
    {
        ChemicalApi.reset();
    }

    @AfterEach
    void resetAfter()
    {
        ChemicalApi.reset();
    }

    @Test
    void builtinsArePreregisteredWithTheChemicalOwner()
    {
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.BUILTIN_SUBSTANCE_COUNT);
        assertEquals(208, ChemicalApi.BUILTIN_SUBSTANCE_COUNT);
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size());
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().definitions().size());

        SubstanceOwnership.Definition water = ChemicalApi.substances().require(WATER);
        assertEquals("chemical", water.owner());
        assertEquals("H2O", water.attribute("formula"));
        assertEquals("liquid", water.attribute("state"));
        assertEquals("Water", water.attribute("name_en"));
        for (SubstanceOwnership.Definition definition : ChemicalApi.substances().definitions())
        {
            assertEquals("chemical", definition.owner(), definition.id().toString());
            assertEquals("chemical", definition.id().namespace(), definition.id().toString());
            assertFalse(definition.attribute("formula").isBlank(), definition.id().toString());
        }
        assertTrue(ChemicalApi.substances().find(NamespacedId.parse("chemical:urotropine")).isPresent());
    }

    @Test
    void builtinTableMatchesTheShippedJsonCatalog()
    {
        List<String> ids = new ArrayList<>();
        List<String> formulas = new ArrayList<>();
        List<String> states = new ArrayList<>();
        List<String> namesEn = new ArrayList<>();
        List<String> namesZh = new ArrayList<>();
        for (String file : SHIPPED_FILES)
        {
            String resource = "/data/chemical/substances/" + file;
            try (InputStream in = BuiltinOwnershipTest.class.getResourceAsStream(resource))
            {
                assertTrue(in != null, resource + " must be on the test classpath");
                JsonElement root = JsonParser.parseString(
                        new String(in.readAllBytes(), StandardCharsets.UTF_8));
                JsonArray entries = root.isJsonArray()
                        ? root.getAsJsonArray()
                        : root.getAsJsonObject().getAsJsonArray("substances");
                for (JsonElement element : entries)
                {
                    JsonObject object = element.getAsJsonObject();
                    ids.add(object.get("id").getAsString());
                    formulas.add(object.get("formula").getAsString());
                    states.add(object.get("state").getAsString());
                    namesEn.add(object.get("name_en").getAsString());
                    namesZh.add(object.get("name_zh").getAsString());
                }
            }
            catch (IOException error)
            {
                throw new IllegalStateException("cannot read " + resource, error);
            }
        }
        assertEquals(BuiltinSubstances.COUNT, ids.size());
        List<SubstanceOwnership.Definition> definitions = ChemicalApi.substances().definitions();
        assertEquals(ids.size(), definitions.size());
        for (int i = 0; i < ids.size(); i++)
        {
            SubstanceOwnership.Definition definition = definitions.get(i);
            assertEquals("chemical:" + ids.get(i), definition.id().toString());
            assertEquals(formulas.get(i), definition.attribute("formula"));
            assertEquals(states.get(i), definition.attribute("state"));
            assertEquals(namesEn.get(i), definition.attribute("name_en"));
            assertEquals(namesZh.get(i), definition.attribute("name_zh"));
        }
    }

    @Test
    void publicRegistrationOfTheReservedNamespaceIsRejected()
    {
        SubstanceOwnership.Definition injected = SubstanceOwnership.Definition.of(
                "chemical:injected", "chemical", Map.of("formula", "X"));
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().register(injected));
        assertEquals(ApiContractException.Code.NOT_OWNED, error.code());
        assertEquals("chemical:injected", error.identifier());
        assertEquals("substance.id", error.field());
        assertTrue(error.reason().contains("reserved"), error.reason());
        assertTrue(error.remedy().contains("extend"), error.remedy());
        assertTrue(error.getMessage().contains("fix:"), error.getMessage());
        assertFalse(ChemicalApi.substances().find(NamespacedId.parse("chemical:injected")).isPresent());
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size());

        // Even a duplicate of an existing built-in cannot be "registered again".
        ApiContractException duplicate = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().register(SubstanceOwnership.Definition.of(
                        "chemical:water", "chemical", Map.of("formula", "H2O2"))));
        assertEquals(ApiContractException.Code.NOT_OWNED, duplicate.code());
        assertEquals("H2O", ChemicalApi.substances().require(WATER).attribute("formula"));

        // An isolated registry enforces the same reservation.
        SubstanceOwnership.Registry isolated = new SubstanceOwnership.Registry();
        ApiContractException isolatedError = assertThrows(ApiContractException.class,
                () -> isolated.register(SubstanceOwnership.Definition.of(
                        "chemical:injected", "chemical", Map.of("formula", "X"))));
        assertEquals(ApiContractException.Code.NOT_OWNED, isolatedError.code());
        assertEquals(0, isolated.size());
    }

    @Test
    void thirdPartiesMayRegisterOnlyTheirOwnNamespace()
    {
        SubstanceOwnership.Definition own = ChemicalApi.substances().register(
                SubstanceOwnership.Definition.of("acceptance:own_substance", "acceptance",
                        Map.of("formula", "C2H6O", "state", "liquid")));
        assertEquals("acceptance", own.owner());
        assertEquals(BuiltinSubstances.COUNT + 1, ChemicalApi.substances().size());
        assertEquals("acceptance", ChemicalApi.substances()
                .require(NamespacedId.parse("acceptance:own_substance")).owner());

        ApiContractException wrongOwner = assertThrows(ApiContractException.class,
                () -> SubstanceOwnership.Definition.of("acceptance:other", "beta",
                        Map.of("formula", "H2")));
        assertEquals(ApiContractException.Code.INVALID_OWNER, wrongOwner.code());

        ApiContractException duplicate = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().register(SubstanceOwnership.Definition.of(
                        "acceptance:own_substance", "acceptance", Map.of("formula", "CH4"))));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, duplicate.code());
    }

    @Test
    void thirdPartiesExtendBuiltinsThroughThePublicEntryPoint()
    {
        SubstanceOwnership.Extension extension = SubstanceOwnership.extend(
                "chemical:water", "acceptance", Map.of("acceptance_grade", "reagent"));
        assertEquals("acceptance", extension.owner());
        assertEquals("reagent", extension.attributes().get("acceptance_grade"));

        Map<String, String> effective = ChemicalApi.substances().effectiveAttributes(WATER);
        assertEquals("H2O", effective.get("formula"), "the base stays untouched");
        assertEquals("liquid", effective.get("state"));
        assertEquals("reagent", effective.get("acceptance_grade"));
        assertTrue(ChemicalApi.substances().extension(WATER, "acceptance").isPresent());
        assertEquals("H2O", ChemicalApi.substances().require(WATER).attribute("formula"));

        // The Registry string overload reaches the same public path.
        ChemicalApi.substances().extend("chemical:water", "acceptance2",
                Map.of("acceptance_tag", "true"));
        assertEquals("true", ChemicalApi.substances()
                .effectiveAttributes(WATER).get("acceptance_tag"));

        ApiContractException overwrite = assertThrows(ApiContractException.class,
                () -> SubstanceOwnership.extend("chemical:water", "acceptance",
                        Map.of("formula", "H2O2")));
        assertEquals(ApiContractException.Code.IMMUTABLE_BASE, overwrite.code());
        assertEquals("H2O", ChemicalApi.substances().require(WATER).attribute("formula"));
    }

    @Test
    void resetRestoresTheBuiltinsAndDropsAddonOwnershipState()
    {
        ChemicalApi.substances().register(SubstanceOwnership.Definition.of(
                "acceptance:own_substance", "acceptance", Map.of("formula", "C2H6O")));
        SubstanceOwnership.extend("chemical:water", "acceptance", Map.of("acceptance_tag", "true"));
        assertEquals(BuiltinSubstances.COUNT + 1, ChemicalApi.substances().size());
        assertFalse(ChemicalApi.substances().extensions(WATER).isEmpty());

        ChemicalApi.reset();
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size());
        assertTrue(ChemicalApi.substances().find(
                NamespacedId.parse("acceptance:own_substance")).isEmpty());
        assertTrue(ChemicalApi.substances().extensions(WATER).isEmpty());
        assertEquals("H2O", ChemicalApi.substances().require(WATER).attribute("formula"));
    }
}
