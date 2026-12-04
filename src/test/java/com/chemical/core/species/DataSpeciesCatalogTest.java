package com.chemical.core.species;

import com.chemical.core.species.SpeciesApi.Atom;
import com.chemical.core.species.SpeciesApi.Bond;
import com.chemical.core.species.SpeciesApi.FunctionalGroup;
import com.chemical.core.species.SpeciesApi.MolecularGraph;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.PropertyValue;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.species.impl.DataSpeciesCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.1: read-only species catalog behaviour (lookup, unknown ids, isomers,
 * functional groups, property ranges, structurally broken graphs).
 */
class DataSpeciesCatalogTest
{
    private record Graph(List<Atom> atoms, List<Bond> bonds) implements MolecularGraph
    {
    }

    private static SpeciesDescriptor descriptor(String id, String formula, Phase phase)
    {
        return new SpeciesDescriptor(new SpeciesId(id), formula, phase, Set.of(), Optional.empty(), Map.of());
    }

    @Test
    void findsKnownIdsAndRejectsUnknownOnes()
    {
        DataSpeciesCatalog catalog = DataSpeciesCatalog.of(List.of(
                descriptor("water", "H2O", Phase.LIQUID),
                descriptor("ethanol", "C2H5OH", Phase.LIQUID)));

        assertTrue(catalog.find(new SpeciesId("water")).isPresent());
        assertEquals("H2O", catalog.require(new SpeciesId("water")).formula());
        assertEquals(2, catalog.size());
        assertEquals(List.of(new SpeciesId("water"), new SpeciesId("ethanol")), List.copyOf(catalog.ids()));
        assertEquals(Optional.empty(), catalog.find(new SpeciesId("unobtainium")));
        assertEquals(Optional.empty(), catalog.find((SpeciesId) null));
        assertTrue(catalog.find("ethanol").isPresent());
        assertFalse(catalog.contains("unobtainium"));

        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> catalog.require(new SpeciesId("unobtainium")));
        assertTrue(unknown.getMessage().contains("unknown species"));
    }

    @Test
    void duplicateSpeciesIdsAreRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> DataSpeciesCatalog.of(List.of(
                descriptor("water", "H2O", Phase.LIQUID),
                descriptor("water", "H2O", Phase.GAS))));
    }

    @Test
    void structurallyBrokenGraphsAreRejected()
    {
        SpeciesDescriptor broken = new SpeciesDescriptor(new SpeciesId("broken"), "H2O", Phase.LIQUID,
                Set.of(), Optional.of(new Graph(List.of(new Atom("H", 0), new Atom("H", 0)),
                List.of(new Bond(0, 2, 1)))), Map.of());
        assertThrows(IllegalArgumentException.class, () -> DataSpeciesCatalog.of(List.of(broken)));
    }

    @Test
    void isomersShareFormulaButRemainDistinctSpecies()
    {
        PropertyValue xyleneDensity = new PropertyValue("density", 864.0, "kg/m3", "CRC", 0.9, 250.0, 400.0, false);
        PropertyValue ethylbenzeneDensity = new PropertyValue("density", 867.0, "kg/m3", "CRC", 0.9, 250.0, 400.0, false);
        SpeciesDescriptor xylene = new SpeciesDescriptor(new SpeciesId("xylene"), "C8H10", Phase.LIQUID,
                Set.of(new FunctionalGroup("aromatic"), new FunctionalGroup("methyl")),
                Optional.empty(), Map.of("density", xyleneDensity));
        SpeciesDescriptor ethylbenzene = new SpeciesDescriptor(new SpeciesId("ethylbenzene"), "C8H10", Phase.LIQUID,
                Set.of(new FunctionalGroup("aromatic")), Optional.empty(),
                Map.of("density", ethylbenzeneDensity));

        DataSpeciesCatalog catalog = DataSpeciesCatalog.of(List.of(xylene, ethylbenzene));
        assertEquals(2, catalog.size());
        assertEquals(catalog.require(new SpeciesId("xylene")).formula(),
                catalog.require(new SpeciesId("ethylbenzene")).formula());
        assertEquals(864.0, catalog.require(new SpeciesId("xylene")).property("density").orElseThrow().value());
        assertEquals(867.0, catalog.require(new SpeciesId("ethylbenzene")).property("density").orElseThrow().value());
        assertTrue(catalog.require(new SpeciesId("xylene")).functionalGroups()
                .contains(new FunctionalGroup("methyl")));
        assertFalse(catalog.require(new SpeciesId("ethylbenzene")).functionalGroups()
                .contains(new FunctionalGroup("methyl")));
    }

    @Test
    void functionalGroupsAreNormalisedAndImmutable()
    {
        SpeciesDescriptor ethanol = new SpeciesDescriptor(new SpeciesId("ethanol"), "C2H5OH", Phase.LIQUID,
                Set.of(new FunctionalGroup("Hydroxyl"), new FunctionalGroup("  AROMATIC  ")),
                Optional.empty(), Map.of());
        DataSpeciesCatalog catalog = DataSpeciesCatalog.of(List.of(ethanol));
        Set<FunctionalGroup> groups = catalog.require(new SpeciesId("ethanol")).functionalGroups();
        assertTrue(groups.contains(new FunctionalGroup("hydroxyl")));
        assertTrue(groups.contains(new FunctionalGroup("aromatic")));
        assertThrows(UnsupportedOperationException.class, () -> groups.add(new FunctionalGroup("ester")));
    }

    @Test
    void propertiesKeepProvenanceRangeAndEstimateFlag()
    {
        PropertyValue density = new PropertyValue("density", 789.0, "kg/m3", "CRC", 0.9, 273.15, 351.5, true);
        SpeciesDescriptor ethanol = new SpeciesDescriptor(new SpeciesId("ethanol"), "C2H5OH", Phase.LIQUID,
                Set.of(), Optional.empty(), Map.of("density", density));
        DataSpeciesCatalog catalog = DataSpeciesCatalog.of(List.of(ethanol));
        PropertyValue stored = catalog.require(new SpeciesId("ethanol")).property("density").orElseThrow();

        assertEquals("CRC", stored.source());
        assertTrue(stored.estimate());
        assertEquals(0.9, stored.confidence());
        assertTrue(stored.validAt(300.0));
        assertFalse(stored.validAt(400.0));
        assertFalse(stored.validAt(Double.NaN));
        assertTrue(catalog.require(new SpeciesId("ethanol")).property("missing").isEmpty());
    }

    @Test
    void graphIsOptionalForLegacySpecies()
    {
        DataSpeciesCatalog catalog = DataSpeciesCatalog.of(List.of(descriptor("water", "H2O", Phase.LIQUID)));
        SpeciesDescriptor water = catalog.require(new SpeciesId("water"));
        assertTrue(water.graph().isEmpty());
        assertTrue(water.properties().isEmpty());
        assertTrue(water.functionalGroups().isEmpty());
        assertEquals(Phase.LIQUID, water.phase());
    }
}
