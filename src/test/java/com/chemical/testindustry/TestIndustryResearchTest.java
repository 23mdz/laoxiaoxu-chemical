package com.chemical.testindustry;

import com.chemical.testindustry.research.ResearchBook;
import com.chemical.testindustry.research.ResearchRecord;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03 independent research evidence: the records live in the addon's own
 * JSON resource, are validated strictly, and have their own prerequisite graph
 * that is unrelated to Chemical's research system.
 */
class TestIndustryResearchTest
{
    private static final String BASICS = "chemical_test_industry:retort_basics";
    private static final String FEED = "chemical_test_industry:retort_feed";
    private static final String DISTILLATE = "chemical_test_industry:retort_distillate";

    @Test
    void bundledRecordsLoadAndFormAnIndependentChain()
    {
        ResearchBook book = ResearchBook.loadBundled();
        assertEquals(3, book.size(), "three bundled records");
        assertTrue(book.find(BASICS).isPresent());
        assertTrue(book.find(FEED).isPresent());
        assertTrue(book.find(DISTILLATE).isPresent());
        assertFalse(book.find("chemical:anything").isPresent());

        assertTrue(book.canStart(BASICS, Set.of()));
        assertFalse(book.canStart(FEED, Set.of()), "needs retort_basics first");
        assertTrue(book.canStart(FEED, Set.of(BASICS)));
        assertFalse(book.canStart(DISTILLATE, Set.of(BASICS)));
        assertTrue(book.canStart(DISTILLATE, Set.of(BASICS, FEED)));
        assertFalse(book.canStart(BASICS, Set.of(BASICS)), "already completed");

        List<String> firstAvailable = book.availableAfter(Set.of()).stream()
                .map(record -> record.id().toString()).toList();
        assertEquals(List.of(BASICS), firstAvailable);
        ResearchRecord feed = book.find(FEED).orElseThrow();
        assertEquals(List.of(BASICS), feed.requires());
        assertTrue(feed.unlocks().contains(TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID),
                "research may unlock a Chemical-owned content id");
        assertEquals(1, ResearchBook.SCHEMA_VERSION);
    }

    @Test
    void unknownPrerequisiteIsRejectedWithTheRecordName()
    {
        String json = "{\"schema_version\":1,\"owner\":\"chemical_test_industry\",\"records\":["
                + "{\"id\":\"chemical_test_industry:a\",\"title\":\"A\","
                + "\"requires\":[\"chemical_test_industry:missing\"],\"unlocks\":[]}]}";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ResearchBook.parse(json));
        assertTrue(error.getMessage().contains("unknown record"), error.getMessage());
        assertTrue(error.getMessage().contains("chemical_test_industry:missing"), error.getMessage());
    }

    @Test
    void prerequisiteCycleIsRejected()
    {
        String json = "{\"schema_version\":1,\"owner\":\"chemical_test_industry\",\"records\":["
                + "{\"id\":\"chemical_test_industry:a\",\"title\":\"A\","
                + "\"requires\":[\"chemical_test_industry:b\"],\"unlocks\":[]},"
                + "{\"id\":\"chemical_test_industry:b\",\"title\":\"B\","
                + "\"requires\":[\"chemical_test_industry:a\"],\"unlocks\":[]}]}";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ResearchBook.parse(json));
        assertTrue(error.getMessage().contains("cycle"), error.getMessage());
    }

    @Test
    void ownerSchemaAndRecordNamespaceAreValidated()
    {
        String wrongOwner = "{\"schema_version\":1,\"owner\":\"othermod\",\"records\":[]}";
        IllegalArgumentException ownerError = assertThrows(IllegalArgumentException.class,
                () -> ResearchBook.parse(wrongOwner));
        assertTrue(ownerError.getMessage().contains("owner"), ownerError.getMessage());

        String wrongSchema = "{\"schema_version\":2,\"owner\":\"chemical_test_industry\",\"records\":[]}";
        IllegalArgumentException schemaError = assertThrows(IllegalArgumentException.class,
                () -> ResearchBook.parse(wrongSchema));
        assertTrue(schemaError.getMessage().contains("schema_version"), schemaError.getMessage());

        String foreignRecord = "{\"schema_version\":1,\"owner\":\"chemical_test_industry\",\"records\":["
                + "{\"id\":\"chemical:stolen\",\"title\":\"Stolen\",\"unlocks\":[]}]}";
        IllegalArgumentException namespaceError = assertThrows(IllegalArgumentException.class,
                () -> ResearchBook.parse(foreignRecord));
        assertTrue(namespaceError.getMessage().contains("addon namespace"),
                namespaceError.getMessage());

        assertNotNull(ResearchBook.parse("{\"schema_version\":1,\"owner\":\"chemical_test_industry\","
                + "\"records\":[]}"));
    }
}
