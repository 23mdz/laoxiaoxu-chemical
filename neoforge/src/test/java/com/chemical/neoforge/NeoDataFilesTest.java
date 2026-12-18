package com.chemical.neoforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V20 P2a: the migrated data files must keep the full 1.20.1 counts. */
class NeoDataFilesTest
{
    private static JsonObject read(String name)
    {
        var stream = NeoDataFilesTest.class.getResourceAsStream("/data/chemical/neo/" + name);
        assertNotNull(stream, "resource " + name);
        return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test
    void substancesKeep208()
    {
        JsonArray rows = read("substances.json").getAsJsonArray("substances");
        assertEquals(208, rows.size());
        Set<String> ids = new HashSet<>();
        for (var row : rows) ids.add(row.getAsJsonObject().get("id").getAsString());
        assertEquals(208, ids.size(), "substance ids must be unique");
    }

    @Test
    void reactionsKeep147()
    {
        JsonArray rows = read("reactions.json").getAsJsonArray("reactions");
        assertEquals(147, rows.size());
        Set<String> ids = new HashSet<>();
        for (var row : rows) ids.add(row.getAsJsonObject().get("id").getAsString());
        assertEquals(147, ids.size(), "reaction ids must be unique");
    }

    @Test
    void elementsAndMineralsMigrated()
    {
        assertEquals(60, read("elements.json").getAsJsonArray("elements").size());
        assertEquals(8, read("minerals.json").getAsJsonArray("minerals").size());
    }

    @Test
    void reactorCanFindUsableFirstOrderReaction()
    {
        JsonArray rows = read("reactions.json").getAsJsonArray("reactions");
        boolean found = false;
        for (var row : rows)
        {
            JsonObject o = row.getAsJsonObject();
            if (o.has("kinetics") && o.getAsJsonObject("kinetics").has("rate_constant_per_s")
                    && o.getAsJsonArray("inputs").size() > 0 && o.getAsJsonArray("outputs").size() > 0)
            {
                found = true;
                break;
            }
        }
        assertTrue(found, "at least one ODE reaction must be usable by the P1 reactor");
    }
}
