package com.chemical.chemistry.sandbox;

import com.chemical.core.reaction.sandbox.CapabilityCatalog;
import com.chemical.core.reaction.sandbox.SpeciesCapability;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CapabilityJsonLoaderTest
{
    /** The 24 P4 ionic species, in the authored data order. */
    private static final List<String> ION_IDS = List.of(
            "acetate", "aluminium3", "ammonium", "barium_ion", "bicarbonate", "bromide",
            "calcium_ion", "carbonate", "chloride", "copper2", "hydrogen_ion", "hydroxide",
            "hypochlorite", "iodide", "iron2", "iron3", "magnesium_ion", "nitrate",
            "phosphate", "potassium_ion", "silver_ion", "sodium_ion", "sulfate", "zinc2");

    private static Set<SpeciesCapability> capabilities(CapabilityCatalog catalog, String id)
    {
        return catalog.capabilities(new SpeciesId(id));
    }

    @Test
    void loadsAllTwentyFourIonCapabilities()
    {
        CapabilityCatalog catalog = CapabilityJsonLoader.loadBuiltin();

        for (String id : ION_IDS)
        {
            Set<SpeciesCapability> capabilities = capabilities(catalog, id);
            assertFalse(capabilities.isEmpty(), id + " has no declared capabilities");
            assertTrue(capabilities.contains(SpeciesCapability.ELECTROLYTE),
                    id + " must be tagged ELECTROLYTE, got " + capabilities);
        }
        assertTrue(capabilities(catalog, "hydrogen_ion").contains(SpeciesCapability.ACID));
        assertTrue(capabilities(catalog, "hydroxide").contains(SpeciesCapability.BASE));
        assertTrue(capabilities(catalog, "chloride").contains(SpeciesCapability.HALIDE));
        assertTrue(capabilities(catalog, "copper2").contains(SpeciesCapability.OXIDIZER));
        assertTrue(capabilities(catalog, "iron2").contains(SpeciesCapability.REDUCER));
        assertEquals(Set.of(SpeciesCapability.ELECTROLYTE), capabilities(catalog, "sulfate"));
        assertTrue(capabilities(catalog, "unobtainium").isEmpty());
    }

    @Test
    void rejectsUnknownCapability()
    {
        String json = """
                {
                  "schema": 1,
                  "species": [
                    {"id": "hydrogen_ion", "capabilities": ["ACID", "UNOBTAINIUM"]}
                  ]
                }
                """;

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> CapabilityJsonLoader.parse(json));
        assertTrue(error.getMessage().contains("UNOBTAINIUM"), error.getMessage());
    }

    @Test
    void rejectsDuplicateSpeciesId()
    {
        String json = """
                {
                  "schema": 1,
                  "species": [
                    {"id": "chloride", "capabilities": ["HALIDE"]},
                    {"id": "chloride", "capabilities": ["ELECTROLYTE"]}
                  ]
                }
                """;

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> CapabilityJsonLoader.parse(json));
        assertTrue(error.getMessage().contains("duplicate"), error.getMessage());
    }
}
