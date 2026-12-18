package com.chemical.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NamespacedIdTest
{
    @Test
    void parsesCanonicalNamespacePathIds()
    {
        NamespacedId id = NamespacedId.parse("examplepack:demo_coolant");
        assertEquals("examplepack", id.namespace());
        assertEquals("demo_coolant", id.path());
        assertEquals("examplepack:demo_coolant", id.toString());
        assertEquals(id, NamespacedId.parse("examplepack:demo_coolant"));
        assertEquals(id.hashCode(), NamespacedId.parse("examplepack:demo_coolant").hashCode());
        new NamespacedId("a1", "a.b-c_d");
        new NamespacedId("chemical", "sub/dir/item");
        assertEquals(0, id.compareTo(NamespacedId.parse("examplepack:demo_coolant")));
        assertTrue(NamespacedId.parse("aa:x").compareTo(NamespacedId.parse("bb:x")) < 0);
        assertTrue(NamespacedId.parse("aa:x").compareTo(NamespacedId.parse("aa:y")) < 0);
    }

    @Test
    void ownershipIsTheNamespace()
    {
        NamespacedId id = NamespacedId.parse("examplepack:demo_coolant");
        assertTrue(id.ownedBy("examplepack"));
        assertFalse(id.ownedBy("chemical"));
        assertFalse(id.ownedBy(null));
    }

    @Test
    void malformedIdsAreRejectedWithCodeFieldAndFix()
    {
        for (String bad : new String[]{"water", ":water", "chemical:", "chemical:a:b",
                "Chemical:water", "chemical:Water", "chemical:has space", "1chemical:x",
                "chemical:x!", "", " chemical:x"})
        {
            ApiContractException error = assertThrows(ApiContractException.class,
                    () -> NamespacedId.parse(bad), bad);
            assertEquals(ApiContractException.Code.INVALID_ID, error.code(), bad);
            assertTrue(error.field().equals("id") || error.field().equals("namespace")
                    || error.field().equals("path"), bad + " -> " + error.field());
            assertTrue(error.getMessage().contains("fix:"), error.getMessage());
        }
        ApiContractException nullError = assertThrows(ApiContractException.class,
                () -> NamespacedId.parse(null));
        assertEquals(ApiContractException.Code.INVALID_ID, nullError.code());
    }

    @Test
    void recordConstructorValidatesBothSegments()
    {
        ApiContractException namespace = assertThrows(ApiContractException.class,
                () -> new NamespacedId("Bad", "path"));
        assertEquals("namespace", namespace.field());
        ApiContractException path = assertThrows(ApiContractException.class,
                () -> new NamespacedId("chemical", "Bad path"));
        assertEquals("path", path.field());
        ApiContractException empty = assertThrows(ApiContractException.class,
                () -> new NamespacedId("chemical", ""));
        assertEquals("path", empty.field());
    }
}
