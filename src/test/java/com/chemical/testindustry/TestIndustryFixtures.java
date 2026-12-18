package com.chemical.testindustry;

import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.NamespacedId;
import com.chemical.api.SubstanceOwnership;

import java.util.Map;

/**
 * Shared fixtures for the addon suite.
 *
 * <p>{@link #registerChemicalWaterBase()} simulates the Chemical-owned
 * ownership base that API v1 does not publish. It exists only in the test
 * source set and is never shipped in the addon jar; the production addon only
 * performs the explicit {@code extend} call when a real base is registered.</p>
 */
final class TestIndustryFixtures
{
    private TestIndustryFixtures()
    {
    }

    static void reset()
    {
        ChemicalApi.reset();
        ApiExtensions.reset();
    }

    static TestIndustryContent.Registration resetAndRegister()
    {
        reset();
        return TestIndustryContent.ensureRegistered();
    }

    /** Registers the ownership-layer projection of Chemical's built-in water. */
    static void registerChemicalWaterBase()
    {
        NamespacedId id = NamespacedId.parse(TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID);
        if (ChemicalApi.substances().find(id).isEmpty())
            ChemicalApi.substances().register(SubstanceOwnership.Definition.of(
                    TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID, "chemical",
                    Map.of("formula", "H2O", "name_en", "Water", "state", "liquid")));
    }
}
