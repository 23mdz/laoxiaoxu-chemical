package com.chemical.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-0 adds provider/availability metadata outside {@code com.chemical.api}.
 * The stable 1.1.0 surface, its version gate and the 208-entry ownership
 * catalogue must stay exactly as they were.
 */
class ApiP3b0CompatibilityTest
{
    @Test
    void apiVersionAndOldCallersStayCompatible()
    {
        ChemicalApi.reset();
        assertEquals("1.1.0", ApiVersion.VERSION);
        assertEquals("1.1.0", ChemicalApi.versionString());
        assertEquals(ApiVersion.current(), ChemicalApi.requireVersion("1.0.0"));
        assertEquals(ApiVersion.current(), ChemicalApi.requireVersion("1.1.0"));

        ApiContractException newer = assertThrows(ApiContractException.class,
                () -> ApiVersion.requireCompatible("1.2.0"));
        assertEquals(ApiContractException.Code.UNSUPPORTED_API_VERSION, newer.code());

        assertEquals(208, ChemicalApi.BUILTIN_SUBSTANCE_COUNT);
        assertEquals(208, ChemicalApi.substances().size());
        assertTrue(ChemicalApi.substances().find(NamespacedId.parse("chemical:water")).isPresent());
        assertTrue(ChemicalApi.substances().find(NamespacedId.parse("chemical:ethanol")).isPresent());
        assertEquals(1, ChemicalApi.solvers().size(),
                "the built-in default solver is still the only pre-registered solver");
    }
}
