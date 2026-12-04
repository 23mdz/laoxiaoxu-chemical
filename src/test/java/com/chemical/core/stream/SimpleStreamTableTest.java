package com.chemical.core.stream;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.stream.impl.SimpleStreamTable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimpleStreamTableTest
{
    private static ArrayMaterialStream stream(double flow)
    {
        ArrayMaterialStream stream = new ArrayMaterialStream();
        stream.setMolarFlow(new SpeciesId("water"), flow);
        return stream;
    }

    @Test
    void putStreamAndNamesKeepInsertionOrder()
    {
        SimpleStreamTable table = new SimpleStreamTable();
        MaterialStream first = stream(1.0);
        MaterialStream second = stream(2.0);

        table.put("feed", first).put("product", second);

        assertEquals(List.of("feed", "product"), new ArrayList<>(table.names()));
        assertEquals(2, table.size());
        assertTrue(table.stream("feed").isPresent());
        assertEquals(1.0, table.stream("feed").orElseThrow().totalMolarFlow(), 0.0);
        assertTrue(table.stream("missing").isEmpty());
    }

    @Test
    void replacingRemovingAndClearingWorks()
    {
        SimpleStreamTable table = new SimpleStreamTable("feed", stream(1.0));
        MaterialStream replacement = stream(5.0);
        table.put("feed", replacement);
        assertEquals(5.0, table.stream("feed").orElseThrow().totalMolarFlow(), 0.0);
        assertEquals(1, table.size());

        assertTrue(table.remove("feed").isPresent());
        assertTrue(table.isEmpty());
        assertFalse(table.remove("feed").isPresent());

        table.put("a", stream(1.0));
        table.clear();
        assertTrue(table.names().isEmpty());
    }

    @Test
    void namesAreAnUnmodifiableLiveView()
    {
        SimpleStreamTable table = new SimpleStreamTable();
        table.put("a", stream(1.0));
        assertThrows(UnsupportedOperationException.class, () -> table.names().clear());
        table.put("b", stream(2.0));
        assertEquals(2, table.names().size());
    }

    @Test
    void blankNamesAndNullStreamsAreRejected()
    {
        SimpleStreamTable table = new SimpleStreamTable();
        assertThrows(IllegalArgumentException.class, () -> table.put(" ", stream(1.0)));
        assertThrows(NullPointerException.class, () -> table.put("feed", null));
    }
}
