package com.chemical.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless tests for the client-local guide progress file: roundtrip, the
 * versioned JSON layout, degradation for missing/damaged/unsupported files,
 * unknown guide/version lookups, additive compatibility and write-failure
 * safety. No client or FML bootstrap is started; every test injects a
 * temporary file.
 */
class GuideProgressStoreTest
{
    private static final String GUIDE = "chemical_lab_manual";

    private static Path file(Path directory)
    {
        return directory.resolve("chemical").resolve(GuideProgressStore.FILE_NAME);
    }

    @Test
    void roundTripsMultipleGuidesAndVersionsThroughDisk(@TempDir Path directory) throws Exception
    {
        Path path = file(directory);
        GuideProgressStore store = GuideProgressStore.load(path);
        assertFalse(store.isReadOnly());
        assertEquals(GuideProgressStore.DEFAULT, store.entry(GUIDE, 1));

        assertTrue(store.put(GUIDE, 1, new GuideProgressStore.Entry(3, true, false)));
        assertTrue(store.put("other_guide", 2, new GuideProgressStore.Entry(1, false, true)));
        assertTrue(Files.isRegularFile(path));

        GuideProgressStore reloaded = GuideProgressStore.load(path);
        assertFalse(reloaded.isReadOnly());
        assertEquals(new GuideProgressStore.Entry(3, true, false), reloaded.entry(GUIDE, 1));
        assertEquals(new GuideProgressStore.Entry(1, false, true), reloaded.entry("other_guide", 2));
        assertEquals(GuideProgressStore.DEFAULT, reloaded.entry(GUIDE, 2),
                "the guide version is part of the key");
        assertEquals(GuideProgressStore.DEFAULT, reloaded.entry("other_guide", 1));
    }

    @Test
    void writesVersionedJsonWithTheDocumentedFields(@TempDir Path directory) throws Exception
    {
        Path path = file(directory);
        GuideProgressStore store = GuideProgressStore.load(path);
        assertTrue(store.put(GUIDE, 1, new GuideProgressStore.Entry(2, false, true)));

        String text = Files.readString(path, StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(text).getAsJsonObject();
        assertEquals(GuideProgressStore.SCHEMA_VERSION, root.get("schema").getAsInt());
        JsonObject state = root.getAsJsonObject("guides")
                .getAsJsonObject(GUIDE)
                .getAsJsonObject("1");
        assertEquals(2, state.get("lastPage").getAsInt());
        assertFalse(state.get("completed").getAsBoolean());
        assertTrue(state.get("skipped").getAsBoolean());
        assertTrue(text.endsWith("\n"));
    }

    @Test
    void missingFileGivesDefaultsAndTheFirstSaveCreatesIt(@TempDir Path directory) throws Exception
    {
        Path path = file(directory);
        GuideProgressStore store = GuideProgressStore.load(path);
        assertFalse(store.isReadOnly());
        assertEquals(GuideProgressStore.DEFAULT, store.entry(GUIDE, 1));
        assertFalse(Files.exists(path));

        assertTrue(store.put(GUIDE, 1, new GuideProgressStore.Entry(1, false, false)));
        assertTrue(Files.isRegularFile(path));
    }

    @Test
    void malformedJsonDegradesToDefaultsAndLeavesTheFileUntouched(@TempDir Path directory) throws Exception
    {
        Path path = directory.resolve(GuideProgressStore.FILE_NAME);
        String broken = "{ this is not json";
        Files.writeString(path, broken, StandardCharsets.UTF_8);

        GuideProgressStore store = GuideProgressStore.load(path);
        assertTrue(store.isReadOnly());
        assertEquals(GuideProgressStore.DEFAULT, store.entry(GUIDE, 1));
        assertFalse(store.put(GUIDE, 1, new GuideProgressStore.Entry(1, true, false)));
        assertFalse(store.save());
        assertEquals(broken, Files.readString(path, StandardCharsets.UTF_8));
    }

    @Test
    void unsupportedSchemaIsIgnoredAndNotOverwritten(@TempDir Path directory) throws Exception
    {
        Path path = directory.resolve(GuideProgressStore.FILE_NAME);
        String future = "{\"schema\":2,\"guides\":{\"" + GUIDE
                + "\":{\"1\":{\"lastPage\":4,\"completed\":true,\"skipped\":false}}}}";
        Files.writeString(path, future, StandardCharsets.UTF_8);

        GuideProgressStore store = GuideProgressStore.load(path);
        assertTrue(store.isReadOnly());
        assertEquals(GuideProgressStore.DEFAULT, store.entry(GUIDE, 1));
        assertFalse(store.put(GUIDE, 1, new GuideProgressStore.Entry(0, false, true)));
        assertEquals(future, Files.readString(path, StandardCharsets.UTF_8));
    }

    @Test
    void malformedEntryContentDegradesSafely(@TempDir Path directory) throws Exception
    {
        Path path = directory.resolve("bad-field.json");
        String badField = "{\"schema\":1,\"guides\":{\"" + GUIDE
                + "\":{\"1\":{\"lastPage\":\"two\"}}}}";
        Files.writeString(path, badField, StandardCharsets.UTF_8);
        GuideProgressStore fieldStore = GuideProgressStore.load(path);
        assertTrue(fieldStore.isReadOnly());
        assertEquals(GuideProgressStore.DEFAULT, fieldStore.entry(GUIDE, 1));
        assertEquals(badField, Files.readString(path, StandardCharsets.UTF_8));

        Path negative = directory.resolve("negative-page.json");
        String badPage = "{\"schema\":1,\"guides\":{\"" + GUIDE
                + "\":{\"1\":{\"lastPage\":-1}}}}";
        Files.writeString(negative, badPage, StandardCharsets.UTF_8);
        GuideProgressStore pageStore = GuideProgressStore.load(negative);
        assertTrue(pageStore.isReadOnly());
        assertEquals(GuideProgressStore.DEFAULT, pageStore.entry(GUIDE, 1));
        assertEquals(badPage, Files.readString(negative, StandardCharsets.UTF_8));

        Path version = directory.resolve("bad-version.json");
        String badVersion = "{\"schema\":1,\"guides\":{\"" + GUIDE
                + "\":{\"v1\":{\"lastPage\":0}}}}";
        Files.writeString(version, badVersion, StandardCharsets.UTF_8);
        GuideProgressStore versionStore = GuideProgressStore.load(version);
        assertTrue(versionStore.isReadOnly());
        assertEquals(GuideProgressStore.DEFAULT, versionStore.entry(GUIDE, 1));
        assertEquals(badVersion, Files.readString(version, StandardCharsets.UTF_8));
    }

    @Test
    void unknownGuideOrVersionFallsBackToDefaults(@TempDir Path directory) throws Exception
    {
        Path path = directory.resolve(GuideProgressStore.FILE_NAME);
        Files.writeString(path, "{\"schema\":1,\"guides\":{\"" + GUIDE
                + "\":{\"1\":{\"lastPage\":2,\"completed\":true,\"skipped\":false}}}}",
                StandardCharsets.UTF_8);

        GuideProgressStore store = GuideProgressStore.load(path);
        assertFalse(store.isReadOnly());
        assertEquals(new GuideProgressStore.Entry(2, true, false), store.entry(GUIDE, 1));
        assertEquals(GuideProgressStore.DEFAULT, store.entry(GUIDE, 2));
        assertEquals(GuideProgressStore.DEFAULT, store.entry("unknown_guide", 1));
        assertEquals(GuideProgressStore.DEFAULT, store.entry(null, 1));
        assertEquals(GuideProgressStore.DEFAULT, store.entry(" ", 1));
        assertEquals(GuideProgressStore.DEFAULT, store.entry(GUIDE, 0));
        assertEquals(GuideProgressStore.DEFAULT, store.entry(GUIDE, -1));
    }

    @Test
    void additiveFieldsAndUnknownGuidesAreToleratedAndPreserved(@TempDir Path directory) throws Exception
    {
        Path path = directory.resolve(GuideProgressStore.FILE_NAME);
        Files.writeString(path,
                "{\"schema\":1,\"future\":true,\"guides\":{"
                        + "\"future_guide\":{\"7\":{\"lastPage\":5,\"completed\":true,"
                        + "\"skipped\":false,\"note\":\"kept out of the model\"}},"
                        + "\"" + GUIDE + "\":{\"1\":{\"lastPage\":1}}"
                        + "}}", StandardCharsets.UTF_8);

        GuideProgressStore store = GuideProgressStore.load(path);
        assertFalse(store.isReadOnly());
        assertEquals(new GuideProgressStore.Entry(1, false, false), store.entry(GUIDE, 1),
                "missing fields fall back to their defaults");
        assertEquals(new GuideProgressStore.Entry(5, true, false), store.entry("future_guide", 7));

        assertTrue(store.put(GUIDE, 1, new GuideProgressStore.Entry(2, false, false)));
        GuideProgressStore reloaded = GuideProgressStore.load(path);
        assertEquals(new GuideProgressStore.Entry(2, false, false), reloaded.entry(GUIDE, 1));
        assertEquals(new GuideProgressStore.Entry(5, true, false), reloaded.entry("future_guide", 7),
                "entries for guides unknown to the runtime survive a rewrite");
    }

    @Test
    void writeFailureKeepsTheInMemoryStateAndLeavesExistingFilesIntact(@TempDir Path directory) throws Exception
    {
        Path blocker = directory.resolve("not-a-directory");
        String content = "keep me";
        Files.writeString(blocker, content, StandardCharsets.UTF_8);
        Path path = blocker.resolve("chemical").resolve(GuideProgressStore.FILE_NAME);

        GuideProgressStore store = GuideProgressStore.load(path);
        assertFalse(store.isReadOnly());
        assertFalse(store.put(GUIDE, 1, new GuideProgressStore.Entry(1, false, true)),
                "a write below a regular file must fail without throwing");
        assertFalse(store.save());
        assertEquals(new GuideProgressStore.Entry(1, false, true), store.entry(GUIDE, 1),
                "the in-memory state survives the failed write");
        assertEquals(content, Files.readString(blocker, StandardCharsets.UTF_8));
    }

    @Test
    void negativeLastPageIsNormalized(@TempDir Path directory) throws Exception
    {
        Path path = file(directory);
        GuideProgressStore store = GuideProgressStore.load(path);
        assertTrue(store.put(GUIDE, 1, new GuideProgressStore.Entry(-4, false, false)));

        assertEquals(GuideProgressStore.DEFAULT, store.entry(GUIDE, 1));
        JsonObject state = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonObject("guides")
                .getAsJsonObject(GUIDE).getAsJsonObject("1");
        assertEquals(0, state.get("lastPage").getAsInt());
    }

    @Test
    void successfulSavesReplaceTheFileAndLeaveNoTempFiles(@TempDir Path directory) throws Exception
    {
        Path path = directory.resolve(GuideProgressStore.FILE_NAME);
        GuideProgressStore store = GuideProgressStore.load(path);
        assertTrue(store.put(GUIDE, 1, new GuideProgressStore.Entry(1, false, false)));
        assertTrue(store.put(GUIDE, 1, new GuideProgressStore.Entry(2, false, false)));

        try (Stream<Path> files = Files.list(directory))
        {
            assertEquals(List.of(path), files.toList(), "only the progress file remains");
        }
        assertEquals(new GuideProgressStore.Entry(2, false, false),
                GuideProgressStore.load(path).entry(GUIDE, 1));
    }

    @Test
    void nullPathDegradesToReadOnlyDefaults()
    {
        GuideProgressStore store = GuideProgressStore.load(null);
        assertTrue(store.isReadOnly());
        assertNull(store.file());
        assertEquals(GuideProgressStore.DEFAULT, store.entry(GUIDE, 1));
        assertFalse(store.put(GUIDE, 1, new GuideProgressStore.Entry(1, false, false)));
        assertFalse(store.save());
    }

    @Test
    void putRejectsInvalidKeysWithoutTouchingDisk(@TempDir Path directory)
    {
        Path path = file(directory);
        GuideProgressStore store = GuideProgressStore.load(path);
        assertFalse(store.put(null, 1, new GuideProgressStore.Entry(1, false, false)));
        assertFalse(store.put("  ", 1, new GuideProgressStore.Entry(1, false, false)));
        assertFalse(store.put(GUIDE, 0, new GuideProgressStore.Entry(1, false, false)));
        assertFalse(store.put(GUIDE, -1, new GuideProgressStore.Entry(1, false, false)));
        assertFalse(store.put(GUIDE, 1, null));
        assertFalse(Files.exists(path));
    }
}
