package com.chemical.testindustry;

import com.chemical.api.ApiContractException;
import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.NamespacedId;
import com.chemical.api.SubstanceOwnership;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03 cross-mod substance evidence: the addon extends a Chemical-owned
 * definition through the explicit extension path, cannot mutate the base, and
 * adds a property to Chemical's built-in water through the property provider.
 */
class TestIndustryCrossModTest
{
    private static final NamespacedId WATER =
            NamespacedId.parse(TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID);

    @AfterEach
    void cleanUp()
    {
        TestIndustryFixtures.reset();
    }

    @Test
    void explicitExtensionAddsAddonGradeAndTagToChemicalWater()
    {
        TestIndustryFixtures.reset();
        TestIndustryFixtures.registerChemicalWaterBase();
        TestIndustryContent.Registration registration = TestIndustryContent.ensureRegistered();

        assertTrue(registration.chemicalBaseExtended(), registration.warnings().toString());
        Map<String, String> effective = ChemicalApi.substances().effectiveAttributes(WATER);
        assertEquals("H2O", effective.get("formula"), "base attributes stay first");
        assertEquals("retort_feed", effective.get("testindustry_grade"));
        assertEquals("true", effective.get("testindustry_distillable"));
        SubstanceOwnership.Extension extension = ChemicalApi.substances().extension(WATER, TestIndustryIds.OWNER)
                .orElseThrow();
        assertEquals("chemical_test_industry", extension.owner());
        assertEquals(Map.of("testindustry_grade", "retort_feed",
                "testindustry_distillable", "true"), extension.attributes());
        assertTrue(ChemicalApi.substances().extension(WATER, "chemical").isEmpty());
        assertEquals(ChemicalApi.BUILTIN_SUBSTANCE_COUNT + 1,
                ChemicalApi.substances().size(), "built-in catalog + addon substance");
    }

    @Test
    void addonCannotUpdateRemoveOrOverwriteTheChemicalBase()
    {
        TestIndustryFixtures.reset();
        TestIndustryFixtures.registerChemicalWaterBase();

        ApiContractException update = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().update(WATER, TestIndustryIds.OWNER,
                        Map.of("formula", "H2O2")));
        assertEquals(ApiContractException.Code.NOT_OWNED, update.code());
        assertEquals(TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID, update.identifier());
        assertEquals("requester", update.field());

        ApiContractException remove = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().remove(WATER, TestIndustryIds.OWNER));
        assertEquals(ApiContractException.Code.NOT_OWNED, remove.code());

        ApiContractException overwrite = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().extend(WATER, TestIndustryIds.OWNER,
                        Map.of("formula", "H2O2")));
        assertEquals(ApiContractException.Code.IMMUTABLE_BASE, overwrite.code());
        assertTrue(overwrite.field().contains("formula"), overwrite.field());

        assertEquals("H2O", ChemicalApi.substances().require(WATER).attribute("formula"));
        assertTrue(ChemicalApi.substances().extensions(WATER).isEmpty(),
                "a rejected extension must not be stored silently");
    }

    @Test
    void propertyProviderExtendsChemicalWaterAtRuntime()
    {
        TestIndustryFixtures.resetAndRegister();
        SpeciesId builtinWater = new SpeciesId(TestIndustryIds.BUILTIN_WATER_SPECIES);
        SpeciesId ownershipWater = new SpeciesId(TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID);

        OptionalDouble inWindow = ApiExtensions.property(builtinWater,
                TestIndustryIds.PROPERTY_DISTILLABILITY, 300.0, 101_325.0);
        assertTrue(inWindow.isPresent());
        assertEquals(1.0, inWindow.getAsDouble(), 0.0);
        assertEquals(1.0, ApiExtensions.property(ownershipWater,
                TestIndustryIds.PROPERTY_DISTILLABILITY, 300.0, 101_325.0).orElseThrow(), 0.0);
        assertEquals(0.25, ApiExtensions.property(builtinWater,
                TestIndustryIds.PROPERTY_DISTILLABILITY, 420.0, 101_325.0).orElseThrow(), 0.0);

        assertTrue(ApiExtensions.property(builtinWater, "not_our_property", 300.0, 101_325.0).isEmpty());
        assertTrue(ApiExtensions.property(new SpeciesId("ethanol"),
                TestIndustryIds.PROPERTY_DISTILLABILITY, 300.0, 101_325.0).isEmpty());
        assertFalse(ApiExtensions.report().hasFailures(), ApiExtensions.report().failures().toString());
    }

    @Test
    void extendingAnAbsentChemicalBaseFailsWithUnknownId()
    {
        TestIndustryFixtures.reset();
        NamespacedId absent = NamespacedId.parse("chemical:not_a_shipped_substance");
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ChemicalApi.substances().extend(absent, TestIndustryIds.OWNER,
                        Map.of("testindustry_grade", "retort_feed")));
        assertEquals(ApiContractException.Code.UNKNOWN_ID, error.code());
        assertEquals(absent.toString(), error.identifier());
        assertTrue(error.getMessage().startsWith("[UNKNOWN_ID]"), error.getMessage());
        assertTrue(error.getMessage().contains("fix:"), error.getMessage());
        assertEquals(ChemicalApi.BUILTIN_SUBSTANCE_COUNT, ChemicalApi.substances().size(),
                "a failed extension must not fabricate a placeholder definition");
    }
}
