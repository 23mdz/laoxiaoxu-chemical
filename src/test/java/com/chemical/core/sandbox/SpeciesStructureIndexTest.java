package com.chemical.core.sandbox;

import com.chemical.core.species.SpeciesApi.FunctionalGroup;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpeciesStructureIndexTest
{
    @Test
    void indexesRegisteredStructuresAndMatchesEquivalentAuthoring()
    {
        SpeciesStructureIndex index = SpeciesStructureIndex.of(SandboxTestData.catalogWithProducts());
        assertEquals(17, index.size());
        assertEquals(0, index.skipped());

        assertEquals("benzene", index.find(SandboxTestData.benzene()).orElseThrow().id().value());
        assertEquals("benzene", index.find(SandboxTestData.benzeneExplicitHydrogens()).orElseThrow().id().value());
        assertEquals("chlorotoluene_meta", index.find(SandboxTestData.chlorotoluene(2)).orElseThrow().id().value());
        assertEquals("chlorophenol_para", index.find(SandboxTestData.chlorophenol(3)).orElseThrow().id().value());
        assertEquals("hydrogen_chloride", index.find(SandboxTestData.hydrogenChloride()).orElseThrow().id().value());
        assertTrue(index.find(SandboxTestData.cyclohexane()).isEmpty());
    }

    @Test
    void descriptorsWithoutGraphsAreSkippedNotGuessed()
    {
        Map<String, SpeciesDescriptor> entries = new LinkedHashMap<>();
        SpeciesDescriptor graphless = new SpeciesDescriptor(new SpeciesId("graphess"), "CH4", Phase.GAS,
                Set.<FunctionalGroup>of(), Optional.empty(), Map.of());
        entries.put("graphess", graphless);
        entries.put("benzene", SandboxTestData.descriptor("benzene", "C6H6", SandboxTestData.benzene(), Phase.LIQUID));
        SpeciesStructureIndex index = SpeciesStructureIndex.of(new SandboxTestData.MapCatalog(entries));
        assertEquals(1, index.size());
        assertEquals(1, index.skipped());
        assertTrue(index.find(SandboxTestData.benzene()).isPresent());
    }

    @Test
    void duplicateStructureKeysResolveToSmallestSpeciesIdDeterministically()
    {
        Map<String, SpeciesDescriptor> entries = new LinkedHashMap<>();
        entries.put("zzz", SandboxTestData.descriptor("zzz_chlorobenzene", "C6H5Cl",
                SandboxTestData.chlorobenzene(), Phase.LIQUID));
        entries.put("aaa", SandboxTestData.descriptor("aaa_chlorobenzene", "C6H5Cl",
                SandboxTestData.chlorobenzene(), Phase.LIQUID));
        SpeciesStructureIndex index = SpeciesStructureIndex.of(new SandboxTestData.MapCatalog(entries));
        assertEquals(1, index.size());
        assertEquals("aaa_chlorobenzene",
                index.find(SandboxTestData.chlorobenzene()).orElseThrow().id().value());
    }

    @Test
    void emptyCatalogProducesEmptyIndex()
    {
        SpeciesStructureIndex index = SpeciesStructureIndex.of(
                new SandboxTestData.MapCatalog(Map.of()));
        assertEquals(0, index.size());
        assertTrue(index.canonicalKeys().isEmpty());
        assertTrue(index.find(SandboxTestData.benzene()).isEmpty());
    }
}
