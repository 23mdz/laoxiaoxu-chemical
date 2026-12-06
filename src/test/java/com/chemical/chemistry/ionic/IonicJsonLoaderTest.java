package com.chemical.chemistry.ionic;

import com.chemical.core.electrolyte.IonicCatalog;
import com.chemical.core.electrolyte.IonicDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IonicJsonLoaderTest
{
    private static final String SOURCE = "CRC Handbook/NIST (initial game data)";

    private static final String TWO_IONS = """
            {
              "schema": 1,
              "ions": [
                {
                  "id": "sodium_ion",
                  "formula": "Na",
                  "display_formula": "Na+",
                  "charge": 1,
                  "kind": "CATION",
                  "aqueous": true,
                  "elements": {"Na": 1},
                  "source": "CRC Handbook/NIST (initial game data)",
                  "valid_temperature_k": [273.15, 373.15],
                  "note": "alkali metal cation"
                },
                {
                  "id": "chloride",
                  "formula": "Cl",
                  "display_formula": "Cl-",
                  "charge": -1,
                  "kind": "ANION",
                  "aqueous": true,
                  "elements": {"Cl": 1},
                  "source": "CRC Handbook/NIST (initial game data)",
                  "valid_temperature_k": [273.15, 373.15],
                  "note": ""
                }
              ]
            }
            """;

    @TempDir
    Path dataDir;

    @AfterEach
    void clearRegistry()
    {
        IonicRegistry.clear();
    }

    @Test
    void parsesTwoValidIonsAndPublishesCatalog() throws IOException
    {
        List<IonicDescriptor> parsed = IonicJsonLoader.parse(TWO_IONS);

        assertEquals(2, parsed.size());
        IonicDescriptor sodium = parsed.get(0);
        assertEquals(new SpeciesId("sodium_ion"), sodium.id());
        assertEquals("Na", sodium.formula());
        assertEquals("Na+", sodium.displayFormula());
        assertEquals(1, sodium.formalCharge());
        assertEquals(IonicDescriptor.Kind.CATION, sodium.kind());
        assertTrue(sodium.aqueousSupported());
        assertEquals(Map.of("Na", 1), sodium.elements());
        assertEquals(SOURCE, sodium.source());
        assertEquals(273.15, sodium.minTemperatureK(), 0.0);
        assertEquals(373.15, sodium.maxTemperatureK(), 0.0);
        assertEquals("alkali metal cation", sodium.note());

        IonicDescriptor chloride = parsed.get(1);
        assertEquals(new SpeciesId("chloride"), chloride.id());
        assertEquals("Cl-", chloride.displayFormula());
        assertEquals(-1, chloride.formalCharge());
        assertEquals(IonicDescriptor.Kind.ANION, chloride.kind());
        assertEquals("", chloride.note());

        Path file = dataDir.resolve("ions.json");
        Files.writeString(file, TWO_IONS, StandardCharsets.UTF_8);
        IonicCatalog catalog = IonicRegistry.loadDirectory(dataDir);

        assertEquals(2, catalog.all().size());
        assertTrue(catalog.find(new SpeciesId("chloride")).isPresent());
        assertEquals(1, catalog.formalCharge(new SpeciesId("sodium_ion")).orElseThrow());
        assertEquals(2, IonicRegistry.catalog().all().size());
    }

    @Test
    void rejectsDuplicateIds()
    {
        String json = """
                {
                  "schema": 1,
                  "ions": [
                    {
                      "id": "chloride", "formula": "Cl", "display_formula": "Cl-",
                      "charge": -1, "kind": "ANION", "aqueous": true,
                      "elements": {"Cl": 1}, "source": "test",
                      "valid_temperature_k": [273.15, 373.15]
                    },
                    {
                      "id": "chloride", "formula": "Cl", "display_formula": "Cl-",
                      "charge": -1, "kind": "ANION", "aqueous": true,
                      "elements": {"Cl": 1}, "source": "test",
                      "valid_temperature_k": [273.15, 373.15]
                    }
                  ]
                }
                """;

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> IonicJsonLoader.parse(json));
        assertTrue(error.getMessage().contains("duplicate"), error.getMessage());
    }

    @Test
    void rejectsMissingCharge()
    {
        String json = """
                {
                  "schema": 1,
                  "ions": [
                    {
                      "id": "chloride", "formula": "Cl", "display_formula": "Cl-",
                      "kind": "ANION", "aqueous": true,
                      "elements": {"Cl": 1}, "source": "test",
                      "valid_temperature_k": [273.15, 373.15]
                    }
                  ]
                }
                """;

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> IonicJsonLoader.parse(json));
        assertTrue(error.getMessage().contains("charge"), error.getMessage());
    }

    @Test
    void rejectsBrokenJson()
    {
        String json = "{\"ions\": [ {\"id\": \"chloride\", ";

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> IonicJsonLoader.parse(json));
        assertTrue(error.getMessage().contains("invalid JSON"), error.getMessage());
    }
}
