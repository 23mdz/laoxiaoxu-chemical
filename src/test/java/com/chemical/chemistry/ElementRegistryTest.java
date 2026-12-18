package com.chemical.chemistry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V14-02 element table data: the shipped table, lookups, missing-field
 * tolerance and symbol/atomic-number uniqueness. The registry is plain Java,
 * so the complete feature runs in a headless JUnit JVM.
 */
class ElementRegistryTest
{
    @TempDir
    Path directory;

    @AfterEach
    void restoreBundledTable()
    {
        ElementRegistry.reload();
    }

    @Test
    void bundledTableLoadsSixtyElements()
    {
        ElementRegistry.LoadReport report = ElementRegistry.reload();
        assertTrue(report.ok(), () -> "bundled element data has errors: " + report.errors());
        assertEquals(60, report.elements());
        assertEquals(60, ElementRegistry.size());
        assertEquals(60, ElementRegistry.all().size());
        assertEquals(60, ElementRegistry.bySymbol().size());
        assertEquals(60, ElementRegistry.byAtomicNumber().size());
    }

    @Test
    void elementFieldsMatchKnownValues()
    {
        ElementRegistry.reload();

        ElementRegistry.Element hydrogen = ElementRegistry.require("H");
        assertEquals(1, hydrogen.atomicNumber());
        assertEquals("Hydrogen", hydrogen.name());
        assertEquals("氢", hydrogen.nameZh());
        assertEquals(ElementRegistry.Category.NONMETAL, hydrogen.category());
        assertEquals(1, hydrogen.period());
        assertEquals(1, hydrogen.group());

        ElementRegistry.Element carbon = ElementRegistry.require("C");
        assertEquals(6, carbon.atomicNumber());
        assertEquals("Carbon", carbon.name());
        assertEquals("碳", carbon.nameZh());
        assertEquals(ElementRegistry.Category.NONMETAL, carbon.category());
        assertEquals(2, carbon.period());
        assertEquals(14, carbon.group());

        ElementRegistry.Element oxygen = ElementRegistry.require("O");
        assertEquals(8, oxygen.atomicNumber());
        assertEquals("氧", oxygen.nameZh());
        assertEquals(16, oxygen.group());

        ElementRegistry.Element iron = ElementRegistry.require("Fe");
        assertEquals(ElementRegistry.Category.TRANSITION_METAL, iron.category());
        assertEquals(4, iron.period());
        assertEquals(8, iron.group());

        ElementRegistry.Element lanthanum = ElementRegistry.require("La");
        assertEquals(ElementRegistry.Category.LANTHANIDE, lanthanum.category());
        assertEquals(6, lanthanum.period());
        assertEquals(3, lanthanum.group());

        ElementRegistry.Element uranium = ElementRegistry.require("U");
        assertEquals(92, uranium.atomicNumber());
        assertEquals(ElementRegistry.Category.ACTINIDE, uranium.category());
        assertEquals(7, uranium.period());
        assertEquals(3, uranium.group());
    }

    @Test
    void symbolsAndAtomicNumbersAreUnique()
    {
        ElementRegistry.reload();
        Set<String> symbols = new HashSet<>();
        Set<Integer> atomicNumbers = new HashSet<>();
        for (ElementRegistry.Element element : ElementRegistry.all())
        {
            assertTrue(symbols.add(element.symbol()), "duplicate symbol " + element.symbol());
            assertTrue(atomicNumbers.add(element.atomicNumber()),
                    "duplicate atomic number " + element.atomicNumber());
            assertFalse(element.name().isBlank());
            assertFalse(element.nameZh().isBlank());
            assertNotNull(element.category());
            assertTrue(element.period() >= 1 && element.period() <= 7);
            assertTrue(element.group() >= 1 && element.group() <= 18);
        }
        assertEquals(60, symbols.size());
        assertEquals(60, atomicNumbers.size());
    }

    @Test
    void lookupsAreCaseInsensitiveAndOrderedByAtomicNumber()
    {
        ElementRegistry.reload();
        assertEquals("C", ElementRegistry.find("c").orElseThrow().symbol());
        assertEquals("Cl", ElementRegistry.find("CL").orElseThrow().symbol());
        assertEquals("O", ElementRegistry.find(8).orElseThrow().symbol());
        assertTrue(ElementRegistry.find("Zz").isEmpty());
        assertTrue(ElementRegistry.find(999).isEmpty());
        assertTrue(ElementRegistry.isKnown("Fe"));
        assertFalse(ElementRegistry.isKnown(null));
        assertThrows(IllegalArgumentException.class, () -> ElementRegistry.require("Zz"));

        int previous = 0;
        for (ElementRegistry.Element element : ElementRegistry.all())
        {
            assertTrue(element.atomicNumber() > previous, "elements are not ordered by atomic number");
            previous = element.atomicNumber();
        }
    }

    @Test
    void missingFieldsAreReportedWithoutCrashingOrDroppingValidFiles() throws IOException
    {
        Files.writeString(directory.resolve("H.json"),
                elementJson(1, "H", "Hydrogen", "氢", "nonmetal", 1, 1));
        Files.writeString(directory.resolve("Bad.json"), """
                {"atomic_number": 2, "symbol": "He", "name": "Helium", "category": "noble_gas",
                 "period": 1, "group": 18}
                """);

        ElementRegistry.LoadReport report = ElementRegistry.loadDirectory(directory);
        assertEquals(1, report.elements());
        assertEquals(1, report.errors().size(), () -> "expected one error, got " + report.errors());
        assertTrue(report.errors().get(0).contains("Bad.json"));
        assertTrue(report.errors().get(0).contains("name_zh"));
        assertFalse(report.ok());
        assertTrue(ElementRegistry.find("H").isPresent());
        assertTrue(ElementRegistry.find("He").isEmpty());
    }

    @Test
    void malformedJsonIsReportedWithoutCrashing() throws IOException
    {
        Files.writeString(directory.resolve("H.json"),
                elementJson(1, "H", "Hydrogen", "氢", "nonmetal", 1, 1));
        Files.writeString(directory.resolve("Broken.json"), "{");

        ElementRegistry.LoadReport report = ElementRegistry.loadDirectory(directory);
        assertEquals(1, report.elements());
        assertEquals(1, report.errors().size(), () -> "expected one error, got " + report.errors());
        assertTrue(report.errors().get(0).contains("Broken.json"));
        assertTrue(ElementRegistry.find("H").isPresent());
    }

    @Test
    void duplicateSymbolsAreRejectedAndTheFirstFileWins() throws IOException
    {
        Files.writeString(directory.resolve("a.json"),
                elementJson(1, "H", "Hydrogen", "氢", "nonmetal", 1, 1));
        Files.writeString(directory.resolve("b.json"),
                elementJson(2, "H", "Helium", "氦", "noble_gas", 1, 18));

        ElementRegistry.LoadReport report = ElementRegistry.loadDirectory(directory);
        assertEquals(1, report.elements());
        assertTrue(report.errors().stream().anyMatch(error -> error.contains("duplicate symbol 'H'")),
                () -> "errors: " + report.errors());
        assertEquals(1, ElementRegistry.find("H").orElseThrow().atomicNumber());
    }

    @Test
    void duplicateAtomicNumbersAreRejected() throws IOException
    {
        Files.writeString(directory.resolve("a.json"),
                elementJson(1, "H", "Hydrogen", "氢", "nonmetal", 1, 1));
        Files.writeString(directory.resolve("b.json"),
                elementJson(1, "Xx", "Unknown", "未知", "nonmetal", 1, 1));

        ElementRegistry.LoadReport report = ElementRegistry.loadDirectory(directory);
        assertEquals(1, report.elements());
        assertTrue(report.errors().stream().anyMatch(error -> error.contains("duplicate atomic_number 1")),
                () -> "errors: " + report.errors());
        assertTrue(ElementRegistry.find("Xx").isEmpty());
        assertTrue(ElementRegistry.find("H").isPresent());
    }

    @Test
    void anUnknownCategoryAndOutOfRangeFieldsAreReported() throws IOException
    {
        Files.writeString(directory.resolve("A.json"),
                elementJson(1, "H", "Hydrogen", "氢", "not_a_category", 1, 1));
        Files.writeString(directory.resolve("B.json"),
                elementJson(2, "He", "Helium", "氦", "noble_gas", 9, 18));

        ElementRegistry.LoadReport report = ElementRegistry.loadDirectory(directory);
        assertEquals(0, report.elements());
        assertEquals(2, report.errors().size(), () -> "errors: " + report.errors());
        assertTrue(report.errors().stream().anyMatch(error -> error.contains("not_a_category")));
        assertTrue(report.errors().stream().anyMatch(error -> error.contains("period")));
    }

    private static String elementJson(int atomicNumber, String symbol, String name, String nameZh,
                                      String category, int period, int group)
    {
        return "{\"atomic_number\":" + atomicNumber
                + ",\"symbol\":\"" + symbol + "\""
                + ",\"name\":\"" + name + "\""
                + ",\"name_zh\":\"" + nameZh + "\""
                + ",\"category\":\"" + category + "\""
                + ",\"period\":" + period
                + ",\"group\":" + group + "}";
    }
}
