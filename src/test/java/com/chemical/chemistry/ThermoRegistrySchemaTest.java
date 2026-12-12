package com.chemical.chemistry;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the thermo/gibbs split: loading {@code thermo/gibbs/builtin.json}
 * as a thermo table used to throw an NPE at every client start.
 */
class ThermoRegistrySchemaTest
{
    private static String resource(String path) throws Exception
    {
        try (InputStream in = ThermoRegistrySchemaTest.class.getClassLoader().getResourceAsStream(path))
        {
            assertTrue(in != null, "missing resource " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void gibbsTableIsNotAThermoTable() throws Exception
    {
        var root = JsonParser.parseString(resource("data/chemical/thermo/gibbs/builtin.json"));
        assertFalse(ThermoRegistry.isThermoTable(root));
    }

    @Test
    void builtinThermoTableIsRecognised() throws Exception
    {
        var root = JsonParser.parseString(resource("data/chemical/thermo/builtin.json"));
        assertTrue(ThermoRegistry.isThermoTable(root));
    }

    @Test
    void bareArrayAndForeignObjectsAreClassifiedSafely()
    {
        assertTrue(ThermoRegistry.isThermoTable(JsonParser.parseString("[{\"substance\":\"water\"}]")));
        assertFalse(ThermoRegistry.isThermoTable(JsonParser.parseString("{\"gibbs\":[]}")));
        assertFalse(ThermoRegistry.isThermoTable(JsonParser.parseString("{}")));
        assertFalse(ThermoRegistry.isThermoTable(JsonParser.parseString("42")));
    }
}
