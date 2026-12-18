package com.chemical.testindustry;

import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.NamespacedId;

/**
 * Shared fixtures for the addon suite.
 *
 * <p>{@link #registerChemicalWaterBase()} used to simulate the Chemical-owned
 * ownership base before V17.1. Since V17.1 the base mod pre-registers its 208
 * shipped substances (including {@code chemical:water}); the helper now just
 * asserts that the real base is present. It exists only in the test source
 * set and is never shipped in the addon jar.</p>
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

    /** Asserts that the pre-registered ownership base of Chemical's built-in water exists. */
    static void registerChemicalWaterBase()
    {
        NamespacedId id = NamespacedId.parse(TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID);
        if (ChemicalApi.substances().find(id).isEmpty())
            throw new IllegalStateException("V17.1 must pre-register " + id);
    }
}
