package com.chemical.core.save;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.9: schema builder validation, the ordered migration chain, defaults and
 * the failure policy of {@link MigrationRegistry} on the pure
 * {@link MapSaveData} tree.
 */
class SaveSchemaTest
{
    private static final SaveCategory TEST = new SaveCategory("test_schema");

    private static MigrationRegistry registry(SaveSchema schema)
    {
        return new MigrationRegistry().register(schema);
    }

    private static SaveSchema twoStepSchema()
    {
        return SaveSchema.builder(TEST, 3)
                .migration(1, "v1 -> v2", data -> data.putInt("a", data.getInt("a", 0) + 1))
                .migration(2, "v2 -> v3", data -> data.putInt("b", data.getInt("a", 0) * 10))
                .defaultInt("missing", 7)
                .defaultDouble("nan", 1.5)
                .defaultString("blank", "filled", 16)
                .defaultBoolean("flag", true)
                .build();
    }

    @Test
    void legacyTagRunsEveryStepInOrderAndStampsVersion()
    {
        MapSaveData data = new MapSaveData();
        data.putDouble("nan", Double.NaN);
        data.putString("blank", "   ");
        MigrationReport report = registry(twoStepSchema()).migrate(TEST, data);

        assertTrue(report.ok(), report.toString());
        assertTrue(report.legacyTag());
        assertTrue(report.migrated());
        assertEquals(1, report.fromVersion());
        assertEquals(3, report.toVersion());
        assertEquals(List.of("v1 -> v2", "v2 -> v3"), report.applied());
        assertEquals(3, data.getInt(SaveSchema.VERSION_KEY, -1));
        assertEquals(1, data.getInt("a", -1));
        assertEquals(10, data.getInt("b", -1));
        assertEquals(7, data.getInt("missing", -1));
        assertEquals(1.5, data.getDouble("nan", -1.0));
        assertEquals("filled", data.getString("blank", ""));
        assertTrue(data.getBoolean("flag", false));
    }

    @Test
    void defaultsNeverOverwriteAFiniteExistingValue()
    {
        MapSaveData data = new MapSaveData();
        data.putInt("missing", 42);
        data.putDouble("nan", 9.25);
        data.putString("blank", "keep");
        data.putBoolean("flag", false);
        data.putInt(SaveSchema.VERSION_KEY, 3);

        MigrationReport report = registry(twoStepSchema()).migrate(TEST, data);

        assertTrue(report.ok());
        assertFalse(report.migrated());
        assertFalse(report.legacyTag());
        assertEquals(42, data.getInt("missing", -1));
        assertEquals(9.25, data.getDouble("nan", -1.0));
        assertEquals("keep", data.getString("blank", ""));
        assertFalse(data.getBoolean("flag", true));
        assertEquals(3, data.getInt(SaveSchema.VERSION_KEY, -1));
    }

    @Test
    void currentVersionTagIsIdempotent()
    {
        MigrationRegistry registry = registry(twoStepSchema());
        MapSaveData data = new MapSaveData();
        MigrationReport first = registry.migrate(TEST, data);
        assertTrue(first.ok());
        MapSaveData snapshot = data.copy();

        MigrationReport second = registry.migrate(TEST, data);
        assertTrue(second.ok());
        assertFalse(second.migrated());
        assertEquals(0, second.applied().size());
        assertEquals(snapshot, data);
    }

    @Test
    void explicitOlderVersionOnlyRunsTheRemainingSteps()
    {
        MapSaveData data = new MapSaveData();
        data.putInt(SaveSchema.VERSION_KEY, 2);
        MigrationReport report = registry(twoStepSchema()).migrate(TEST, data);

        assertTrue(report.ok());
        assertFalse(report.legacyTag());
        assertEquals(2, report.fromVersion());
        assertEquals(List.of("v2 -> v3"), report.applied());
        assertFalse(data.has("a"), "the v1 step must not run again");
        assertEquals(0, data.getInt("b", -1));
    }

    @Test
    void futureVersionIsReportedAndNeverDowngraded()
    {
        MapSaveData data = new MapSaveData();
        data.putInt(SaveSchema.VERSION_KEY, 99);
        data.putInt("a", 5);
        MapSaveData before = data.copy();

        MigrationReport report = registry(twoStepSchema()).migrate(TEST, data);

        assertFalse(report.ok());
        assertFalse(report.supported());
        assertTrue(report.migrated() == false);
        assertEquals(99, data.getInt(SaveSchema.VERSION_KEY, -1));
        assertEquals(before, data, "a future tag must be left untouched");
        assertEquals(1, report.errors().size());
        assertEquals("FUTURE_VERSION", report.errors().get(0).code());
    }

    @Test
    void negativeVersionIsClampedToLegacyWithAWarning()
    {
        MapSaveData data = new MapSaveData();
        data.putInt(SaveSchema.VERSION_KEY, -3);

        MigrationReport report = registry(twoStepSchema()).migrate(TEST, data);

        assertTrue(report.ok(), report.toString());
        assertEquals(1, report.fromVersion());
        assertEquals(1, report.warnings().size());
        assertEquals("VERSION_CLAMPED", report.warnings().get(0).code());
        assertEquals(3, data.getInt(SaveSchema.VERSION_KEY, -1));
    }

    @Test
    void failingStepStopsTheChainAndDoesNotStampTheVersion()
    {
        SaveCategory failing = new SaveCategory("test_failure");
        SaveSchema schema = SaveSchema.builder(failing, 2)
                .migration(1, "boom", data ->
                {
                    data.putInt("partial", 1);
                    throw new SaveMigrationException("synthetic step failure");
                })
                .build();
        MapSaveData data = new MapSaveData();
        data.putString("content", "keep me");
        MapSaveData scratch = data.copy();

        MigrationReport report = registry(schema).migrate(failing, scratch);

        assertFalse(report.ok());
        assertTrue(report.applied().isEmpty());
        assertFalse(scratch.has(SaveSchema.VERSION_KEY));
        assertEquals(1, report.errors().size());
        assertEquals("STEP_FAILED", report.errors().get(0).code());
        assertTrue(report.errors().get(0).detail().contains("synthetic step failure"));
        assertEquals(1, scratch.getInt("partial", 0), "the caller discards the scratch copy on failure");
        assertEquals("keep me", data.getString("content", ""), "the original tree was never migrated");
    }

    @Test
    void unknownCategoryProducesAnErrorReportInsteadOfThrowing()
    {
        MigrationReport report = new MigrationRegistry().migrate(TEST, new MapSaveData());

        assertFalse(report.ok());
        assertFalse(report.supported());
        assertEquals("UNKNOWN_CATEGORY", report.errors().get(0).code());
    }

    @Test
    void builderRejectsGapsDuplicatesAndBadVersions()
    {
        assertThrows(IllegalArgumentException.class,
                () -> SaveSchema.builder(TEST, 0));
        assertThrows(IllegalStateException.class, () -> SaveSchema.builder(TEST, 3)
                .migration(1, "only v1", data ->
                {
                })
                .build());
        assertThrows(IllegalStateException.class, () -> SaveSchema.builder(TEST, 2)
                .migration(1, "a", data ->
                {
                })
                .migration(1, "b", data ->
                {
                })
                .build());
        // the lambda factory supplies a default label for a blank description
        assertEquals("v1 -> v2", SaveMigration.of(1, "", data ->
        {
        }).description());
        assertThrows(IllegalStateException.class, () -> SaveSchema.builder(TEST, 2)
                .migration(new SaveMigration()
                {
                    @Override
                    public int fromVersion()
                    {
                        return 1;
                    }

                    @Override
                    public String description()
                    {
                        return " ";
                    }

                    @Override
                    public void apply(SaveData data)
                    {
                    }
                })
                .build());
        assertThrows(IllegalArgumentException.class,
                () -> SaveSchema.builder(TEST, 2).defaultDouble("bad", Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> SaveSchema.builder(TEST, 2).defaultString("bad", null, 8));
    }

    @Test
    void registrationIsUniqueAndRemovable()
    {
        MigrationRegistry registry = new MigrationRegistry();
        SaveSchema schema = SaveSchema.builder(TEST, 1).build();
        registry.register(schema);
        assertEquals(1, registry.size());
        assertEquals(schema, registry.schema(TEST).orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> registry.register(schema));
        assertEquals(schema, registry.unregister(TEST).orElseThrow());
        assertEquals(0, registry.size());
    }

    @Test
    void stepOrderIsIndependentOfRegistrationOrder()
    {
        SaveCategory category = new SaveCategory("test_order");
        List<String> applied = new ArrayList<>();
        SaveSchema schema = SaveSchema.builder(category, 3)
                .migration(2, "second", data -> applied.add("second"))
                .migration(1, "first", data -> applied.add("first"))
                .build();
        MapSaveData data = new MapSaveData();
        assertTrue(new MigrationRegistry().register(schema).migrate(category, data).ok());
        assertEquals(List.of("first", "second"), applied);
    }

    @Test
    void reportKeepsIssueDetailsBounded()
    {
        SaveCategory category = new SaveCategory("test_bounded_issue");
        SaveSchema schema = SaveSchema.builder(category, 2)
                .migration(1, "long failure", data ->
                {
                    throw new SaveMigrationException("x".repeat(5000));
                })
                .build();
        MigrationReport report = new MigrationRegistry().register(schema)
                .migrate(category, new MapSaveData());

        assertFalse(report.ok());
        assertTrue(report.errors().get(0).detail().length() <= MigrationIssue.MAX_DETAIL_LENGTH);
        assertNotEquals("", report.errors().get(0).step());
    }
}
