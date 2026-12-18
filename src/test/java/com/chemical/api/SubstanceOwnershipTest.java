package com.chemical.api;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubstanceOwnershipTest
{
    private static final NamespacedId ALPHA = NamespacedId.parse("alpha:demo");

    private static Map<String, String> baseAttributes()
    {
        return Map.of("formula", "C3H8O2", "state", "liquid");
    }

    private static SubstanceOwnership.Definition base(String owner, Map<String, String> attributes)
    {
        return new SubstanceOwnership.Definition(ALPHA, owner, attributes);
    }

    @Test
    void registerStoresAnOwnedBaseDefinition()
    {
        SubstanceOwnership.Registry registry = new SubstanceOwnership.Registry();
        SubstanceOwnership.Definition definition = base("alpha", baseAttributes());
        assertEquals(definition, registry.register(definition));
        assertEquals(1, registry.size());
        assertTrue(registry.find(ALPHA).isPresent());
        assertEquals(definition, registry.require(ALPHA));
        assertEquals("C3H8O2", registry.require(ALPHA).attribute("formula"));
        assertEquals("liquid", registry.require(ALPHA).attribute("state"));
        assertEquals(List.of(definition), registry.definitions());
        assertTrue(registry.definitions().equals(List.of(definition)));
    }

    @Test
    void duplicateIdIsRejectedAndNeverOverwrites()
    {
        SubstanceOwnership.Registry registry = new SubstanceOwnership.Registry();
        registry.register(base("alpha", baseAttributes()));
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> registry.register(base("alpha", Map.of("formula", "H2O", "state", "gas"))));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, error.code());
        assertEquals("substance.id", error.field());
        assertEquals("alpha:demo", error.identifier());
        assertTrue(error.reason().contains("alpha"), error.reason());
        assertTrue(error.reason().contains("never overwrite"), error.reason());
        assertTrue(error.getMessage().contains("fix:"), error.getMessage());
        assertEquals("C3H8O2", registry.require(ALPHA).attribute("formula"));
        assertEquals(1, registry.size());
    }

    @Test
    void definitionMustUseTheOwnersOwnNamespace()
    {
        ApiContractException mismatch = assertThrows(ApiContractException.class,
                () -> base("beta", baseAttributes()));
        assertEquals(ApiContractException.Code.INVALID_OWNER, mismatch.code());
        assertEquals("substance.owner", mismatch.field());
        assertTrue(mismatch.reason().contains("alpha"), mismatch.reason());
        assertTrue(mismatch.getMessage().contains("fix:"), mismatch.getMessage());

        ApiContractException parsed = assertThrows(ApiContractException.class,
                () -> SubstanceOwnership.Definition.of("alpha:other", "beta", baseAttributes()));
        assertEquals(ApiContractException.Code.INVALID_OWNER, parsed.code());

        ApiContractException invalidId = assertThrows(ApiContractException.class,
                () -> SubstanceOwnership.Definition.of("not-namespaced", "alpha", baseAttributes()));
        assertEquals(ApiContractException.Code.INVALID_ID, invalidId.code());

        ApiContractException nullId = assertThrows(ApiContractException.class,
                () -> new SubstanceOwnership.Definition(null, "alpha", baseAttributes()));
        assertEquals(ApiContractException.Code.INVALID_ID, nullId.code());
    }

    @Test
    void onlyTheOwnerMayUpdateTheBase()
    {
        SubstanceOwnership.Registry registry = new SubstanceOwnership.Registry();
        registry.register(base("alpha", baseAttributes()));
        ApiContractException denied = assertThrows(ApiContractException.class,
                () -> registry.update(ALPHA, "beta", Map.of("formula", "H2O", "state", "gas")));
        assertEquals(ApiContractException.Code.NOT_OWNED, denied.code());
        assertEquals("requester", denied.field());
        assertTrue(denied.reason().contains("alpha"), denied.reason());
        assertTrue(denied.getMessage().contains("fix:"), denied.getMessage());
        assertEquals("liquid", registry.require(ALPHA).attribute("state"));

        SubstanceOwnership.Definition updated = registry.update(ALPHA, "alpha",
                Map.of("formula", "C3H8O2", "state", "gas"));
        assertEquals("gas", updated.attribute("state"));
        assertEquals("gas", registry.require(ALPHA).attribute("state"));
    }

    @Test
    void onlyTheOwnerMayRemoveTheBase()
    {
        SubstanceOwnership.Registry registry = new SubstanceOwnership.Registry();
        registry.register(base("alpha", baseAttributes()));
        ApiContractException denied = assertThrows(ApiContractException.class,
                () -> registry.remove(ALPHA, "beta"));
        assertEquals(ApiContractException.Code.NOT_OWNED, denied.code());
        assertTrue(registry.find(ALPHA).isPresent());

        SubstanceOwnership.Definition removed = registry.remove(ALPHA, "alpha");
        assertEquals(ALPHA, removed.id());
        assertFalse(registry.find(ALPHA).isPresent());
        assertEquals(0, registry.size());
        ApiContractException missing = assertThrows(ApiContractException.class,
                () -> registry.remove(ALPHA, "alpha"));
        assertEquals(ApiContractException.Code.UNKNOWN_ID, missing.code());
    }

    @Test
    void explicitExtensionAddsNewAttributesToTheEffectiveView()
    {
        SubstanceOwnership.Registry registry = new SubstanceOwnership.Registry();
        registry.register(base("alpha", baseAttributes()));
        SubstanceOwnership.Extension extension = registry.extend(ALPHA, "beta",
                Map.of("beta_tag", "coolant-demo", "note_en", "added by beta"));
        assertEquals("beta", extension.owner());
        assertEquals("coolant-demo", extension.attributes().get("beta_tag"));
        assertTrue(registry.extension(ALPHA, "beta").isPresent());
        assertFalse(registry.extension(ALPHA, "gamma").isPresent());
        assertEquals(1, registry.extensions(ALPHA).size());

        Map<String, String> effective = registry.effectiveAttributes(ALPHA);
        assertEquals("C3H8O2", effective.get("formula"));
        assertEquals("coolant-demo", effective.get("beta_tag"));
        assertEquals("added by beta", effective.get("note_en"));
        assertThrows(UnsupportedOperationException.class,
                () -> effective.put("formula", "H2O"));
        assertEquals("C3H8O2", registry.require(ALPHA).attribute("formula"),
                "the base definition itself is unchanged");
    }

    @Test
    void extensionCannotOverwriteBaseOrAnotherExtension()
    {
        SubstanceOwnership.Registry registry = new SubstanceOwnership.Registry();
        registry.register(base("alpha", baseAttributes()));

        ApiContractException baseKey = assertThrows(ApiContractException.class,
                () -> registry.extend(ALPHA, "beta", Map.of("formula", "H2O")));
        assertEquals(ApiContractException.Code.IMMUTABLE_BASE, baseKey.code());
        assertEquals("substance.extension.attributes.formula", baseKey.field());
        assertTrue(baseKey.remedy().contains("base attributes"), baseKey.remedy());
        assertTrue(registry.extensions(ALPHA).isEmpty());

        registry.extend(ALPHA, "beta", Map.of("shared_note", "one"));
        ApiContractException otherOwner = assertThrows(ApiContractException.class,
                () -> registry.extend(ALPHA, "gamma", Map.of("shared_note", "two")));
        assertEquals(ApiContractException.Code.EXTENSION_CONFLICT, otherOwner.code());
        assertTrue(otherOwner.reason().contains("beta"), otherOwner.reason());

        ApiContractException repeatOwn = assertThrows(ApiContractException.class,
                () -> registry.extend(ALPHA, "beta", Map.of("shared_note", "three")));
        assertEquals(ApiContractException.Code.EXTENSION_CONFLICT, repeatOwn.code());
        assertEquals("one", registry.effectiveAttributes(ALPHA).get("shared_note"));

        ApiContractException empty = assertThrows(ApiContractException.class,
                () -> registry.extend(ALPHA, "beta", Map.of()));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, empty.code());
        assertEquals("substance.extension.attributes", empty.field());
    }

    @Test
    void unknownBaseIdIsRejectedForEveryOperation()
    {
        SubstanceOwnership.Registry registry = new SubstanceOwnership.Registry();
        NamespacedId missing = NamespacedId.parse("alpha:missing");
        assertTrue(registry.find(missing).isEmpty());
        for (Runnable operation : List.<Runnable>of(
                () -> registry.require(missing),
                () -> registry.update(missing, "alpha", baseAttributes()),
                () -> registry.remove(missing, "alpha"),
                () -> registry.extend(missing, "beta", Map.of("note", "x")),
                () -> registry.extension(missing, "beta"),
                () -> registry.extensions(missing),
                () -> registry.effectiveAttributes(missing)))
        {
            ApiContractException error = assertThrows(ApiContractException.class, operation::run);
            assertEquals(ApiContractException.Code.UNKNOWN_ID, error.code());
            assertEquals("alpha:missing", error.identifier());
            assertTrue(error.getMessage().contains("fix:"), error.getMessage());
        }
        ApiContractException nullId = assertThrows(ApiContractException.class,
                () -> registry.require(null));
        assertEquals(ApiContractException.Code.UNKNOWN_ID, nullId.code());
    }

    @Test
    void baseUpdateCannotShadowAnExistingExplicitExtension()
    {
        SubstanceOwnership.Registry registry = new SubstanceOwnership.Registry();
        registry.register(base("alpha", baseAttributes()));
        registry.extend(ALPHA, "beta", Map.of("note_en", "beta note"));
        ApiContractException conflict = assertThrows(ApiContractException.class,
                () -> registry.update(ALPHA, "alpha",
                        Map.of("formula", "C3H8O2", "state", "liquid", "note_en", "base note")));
        assertEquals(ApiContractException.Code.EXTENSION_CONFLICT, conflict.code());
        assertEquals("substance.attributes.note_en", conflict.field());
        assertFalse(registry.require(ALPHA).attributes().containsKey("note_en"));
        assertEquals("beta note", registry.effectiveAttributes(ALPHA).get("note_en"));
    }

    @Test
    void malformedAttributesAndDefinitionsAreRejected()
    {
        ApiContractException key = assertThrows(ApiContractException.class,
                () -> base("alpha", Map.of("Formula", "H2O")));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, key.code());
        assertTrue(key.field().startsWith("substance.attributes"), key.field());

        Map<String, String> blankValue = new HashMap<>();
        blankValue.put("formula", " ");
        ApiContractException blank = assertThrows(ApiContractException.class,
                () -> base("alpha", blankValue));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, blank.code());
        assertTrue(blank.field().contains("value"), blank.field());

        Map<String, String> nullValue = new HashMap<>();
        nullValue.put("formula", null);
        ApiContractException nullAttr = assertThrows(ApiContractException.class,
                () -> base("alpha", nullValue));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, nullAttr.code());

        SubstanceOwnership.Registry registry = new SubstanceOwnership.Registry();
        ApiContractException nullDefinition = assertThrows(ApiContractException.class,
                () -> registry.register(null));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, nullDefinition.code());
        assertNotNull(nullDefinition.getMessage());
    }
}
