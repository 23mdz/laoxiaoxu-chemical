package com.chemical.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiVersionTest
{
    @Test
    void currentVersionIsSemanticAndMatchesConstants()
    {
        assertEquals("1.1.0", ApiVersion.VERSION);
        assertEquals(new ApiVersion.SemVer(1, 1, 0), ApiVersion.current());
        assertEquals("1.1.0", ApiVersion.current().toString());
        assertEquals(1, ApiVersion.DEPRECATION_GRACE_MINOR_RELEASES);
        assertEquals("1.0.0", ApiVersion.parse("1.0.0").toString());
    }

    @Test
    void parsesStrictSemanticVersionsAndRejectsMalformedText()
    {
        assertEquals(new ApiVersion.SemVer(1, 2, 3), ApiVersion.parse("1.2.3"));
        assertEquals(new ApiVersion.SemVer(10, 20, 30), ApiVersion.parse("10.20.30"));
        for (String bad : new String[]{"1.2", "1.2.3.4", "v1.0.0", "01.2.3", "1.2.-1",
                " 1.0.0", "1.0.0 ", "1..0", "", "not-a-version", "1.0.0-alpha"})
        {
            ApiContractException error = assertThrows(ApiContractException.class,
                    () -> ApiVersion.parse(bad), bad);
            assertEquals(ApiContractException.Code.INVALID_VERSION, error.code(), bad);
            assertEquals("api_version", error.field(), bad);
            assertTrue(error.getMessage().contains("fix:"), error.getMessage());
        }
        assertThrows(ApiContractException.class, () -> ApiVersion.parse(null));
    }

    @Test
    void compatibilityRequiresSameMajorAndAtLeastTheRequiredVersion()
    {
        ApiVersion.SemVer running = new ApiVersion.SemVer(1, 2, 0);
        assertTrue(running.isCompatibleWith(new ApiVersion.SemVer(1, 2, 0)));
        assertTrue(running.isCompatibleWith(new ApiVersion.SemVer(1, 1, 9)));
        assertTrue(running.isCompatibleWith(new ApiVersion.SemVer(1, 0, 0)));
        assertFalse(running.isCompatibleWith(new ApiVersion.SemVer(1, 3, 0)));
        assertFalse(running.isCompatibleWith(new ApiVersion.SemVer(2, 0, 0)));
        assertFalse(new ApiVersion.SemVer(1, 0, 0).isCompatibleWith(new ApiVersion.SemVer(2, 0, 0)));
        assertTrue(new ApiVersion.SemVer(2, 5, 0).isCompatibleWith(new ApiVersion.SemVer(2, 1, 0)));
    }

    @Test
    void requireCompatibleAcceptsCurrentAndRejectsMissingMinorOrNewMajor()
    {
        // 1.0.0 remains a compatible requirement after the additive 1.1.0 bump.
        assertEquals(ApiVersion.current(), ApiVersion.requireCompatible("1.0.0"));
        assertEquals(ApiVersion.current(), ApiVersion.requireCompatible("1.1.0"));
        ApiContractException missingMinor = assertThrows(ApiContractException.class,
                () -> ApiVersion.requireCompatible("1.2.0"));
        assertEquals(ApiContractException.Code.UNSUPPORTED_API_VERSION, missingMinor.code());
        assertEquals("api_version", missingMinor.field());
        assertEquals("1.2.0", missingMinor.identifier());
        assertTrue(missingMinor.getMessage().contains("fix:"), missingMinor.getMessage());

        ApiContractException newMajor = assertThrows(ApiContractException.class,
                () -> ApiVersion.requireCompatible("2.0.0"));
        assertEquals(ApiContractException.Code.UNSUPPORTED_API_VERSION, newMajor.code());
        assertTrue(newMajor.remedy().contains("same major version"), newMajor.remedy());
    }

    @Test
    void isCompatibleDelegatesAndRejectsInvalidRequirement()
    {
        assertTrue(ApiVersion.isCompatible("1.0.0"));
        assertTrue(ApiVersion.isCompatible("1.0.1"));
        assertFalse(ApiVersion.isCompatible("2.0.0"));
        assertFalse(ApiVersion.isCompatible("1.1.1"));
        assertFalse(ApiVersion.isCompatible("1.2.0"));
        ApiContractException invalid = assertThrows(ApiContractException.class,
                () -> ApiVersion.isCompatible("one"));
        assertEquals(ApiContractException.Code.INVALID_VERSION, invalid.code());
    }

    @Test
    void compareToOrdersByMajorThenMinorThenPatch()
    {
        assertTrue(new ApiVersion.SemVer(1, 2, 3).compareTo(new ApiVersion.SemVer(1, 2, 2)) > 0);
        assertTrue(new ApiVersion.SemVer(1, 3, 0).compareTo(new ApiVersion.SemVer(1, 2, 99)) > 0);
        assertTrue(new ApiVersion.SemVer(2, 0, 0).compareTo(new ApiVersion.SemVer(1, 99, 99)) > 0);
        assertEquals(0, new ApiVersion.SemVer(1, 2, 3).compareTo(new ApiVersion.SemVer(1, 2, 3)));
        ApiContractException negative = assertThrows(ApiContractException.class,
                () -> new ApiVersion.SemVer(-1, 0, 0));
        assertEquals(ApiContractException.Code.INVALID_VERSION, negative.code());
    }
}
