package com.chemical.core.species;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.PropertyValue;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpeciesApiTest
{
    @Test
    void speciesIdsAreStableAndValidated()
    {
        assertEquals("ethanol", new SpeciesId("ethanol").value());
        assertThrows(IllegalArgumentException.class, () -> new SpeciesId(" "));
        assertThrows(IllegalArgumentException.class, () -> new SpeciesId(null));
    }

    @Test
    void propertyValueKeepsProvenanceAndRange()
    {
        PropertyValue boiling = new PropertyValue("boiling_point", 351.5, "K", "NIST", 1.0, 200.0, 400.0, false);
        assertTrue(boiling.validAt(300.0));
        assertFalse(boiling.validAt(500.0));
        assertThrows(IllegalArgumentException.class,
                () -> new PropertyValue("x", 1.0, "K", "src", 2.0, 0.0, 1.0, false));
        assertThrows(IllegalArgumentException.class,
                () -> new PropertyValue("x", 1.0, "K", "src", 0.5, 400.0, 200.0, false));
    }

    @Test
    void descriptorDefaultsAreEmptyCollections()
    {
        SpeciesApi.SpeciesDescriptor descriptor = new SpeciesApi.SpeciesDescriptor(
                new SpeciesId("ethanol"), "C2H5OH", Phase.LIQUID, null, null, null);
        assertTrue(descriptor.functionalGroups().isEmpty());
        assertTrue(descriptor.graph().isEmpty());
        assertTrue(descriptor.properties().isEmpty());
        assertTrue(descriptor.property("missing").isEmpty());
    }

    @Test
    void propertyMapIsImmutable()
    {
        PropertyValue value = new PropertyValue("density", 789.0, "kg/m3", "NIST", 1.0, 250.0, 350.0, false);
        SpeciesApi.SpeciesDescriptor descriptor = new SpeciesApi.SpeciesDescriptor(
                new SpeciesId("ethanol"), "C2H5OH", Phase.LIQUID, null,
                Optional.empty(), Map.of("density", value));
        assertThrows(UnsupportedOperationException.class,
                () -> descriptor.properties().put("x", value));
    }
}
