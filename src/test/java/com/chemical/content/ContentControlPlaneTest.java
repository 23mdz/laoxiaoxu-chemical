package com.chemical.content;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3a: {@code config/chemical/content_packs.json} schema 1 is optional and
 * forgiving. A missing/broken/unknown file or field degrades safely and never
 * prevents startup; diagnostics are bounded and never contain unbounded file
 * content.
 */
class ContentControlPlaneTest
{
    @TempDir
    Path temp;

    private Path write(String name, String json) throws IOException
    {
        Path file = temp.resolve(name);
        Files.writeString(file, json, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void missingFileUsesDefaultsWithoutDiagnostics()
    {
        ContentControlPlane plane = ContentControlPlane.read(temp.resolve("missing.json"));
        assertEquals(ContentControlPlane.SCHEMA_VERSION, plane.schemaVersion());
        assertTrue(plane.disabledPacks().isEmpty());
        assertTrue(plane.disabledGuides().isEmpty());
        assertTrue(plane.guideEnabled());
        assertTrue(plane.diagnostics().isEmpty());
    }

    @Test
    void parsesSchemaOneFields() throws IOException
    {
        Path file = write("content_packs.json", """
                {
                  "schema_version": 1,
                  "disabled_packs": ["chemical_official", "dir_example", "chemical_official"],
                  "disabled_guides": ["chemical_lab_manual"],
                  "guide": {"enabled": false}
                }
                """);
        ContentControlPlane plane = ContentControlPlane.read(file);
        assertEquals(List.of("chemical_official", "dir_example"), plane.disabledPacks());
        assertEquals(List.of("chemical_lab_manual"), plane.disabledGuides());
        assertFalse(plane.guideEnabled());
        assertTrue(plane.diagnostics().isEmpty(), plane.diagnostics().toString());
        assertTrue(plane.isPackDisabled("chemical_official"));
        assertTrue(plane.isGuideDisabled("chemical_lab_manual"));
        assertFalse(plane.isPackDisabled("other_pack"));
        assertFalse(plane.isGuideDisabled("other_guide"));
    }

    @Test
    void malformedJsonDegradesToDefaultsWithDiagnostic()
    {
        ContentControlPlane plane = ContentControlPlane.parse("{\"schema_version\":1,");
        assertEquals(ContentControlPlane.SCHEMA_VERSION, plane.schemaVersion());
        assertTrue(plane.disabledPacks().isEmpty());
        assertTrue(plane.guideEnabled());
        assertFalse(plane.diagnostics().isEmpty());
        assertTrue(plane.diagnostics().get(0).contains("not valid JSON"));
    }

    @Test
    void unsupportedSchemaIgnoresTheWholeFile() throws IOException
    {
        Path file = write("future.json", """
                {"schema_version": 2, "disabled_packs": ["chemical_official"],
                 "guide": {"enabled": false}}
                """);
        ContentControlPlane plane = ContentControlPlane.read(file);
        assertTrue(plane.disabledPacks().isEmpty(),
                "a future schema must not accidentally disable content");
        assertTrue(plane.guideEnabled());
        assertFalse(plane.diagnostics().isEmpty());
        assertTrue(plane.diagnostics().get(0).contains("schema_version 2"));
    }

    @Test
    void unknownFieldsAndWrongTypesAreIgnoredWithoutDisablingAnything() throws IOException
    {
        Path file = write("bad_fields.json", """
                {
                  "schema_version": 1,
                  "future_flag": true,
                  "disabled_packs": "chemical_official",
                  "disabled_guides": [3, null, "", "ok_guide"],
                  "guide": {"enabled": "no", "color": "red"}
                }
                """);
        ContentControlPlane plane = ContentControlPlane.read(file);
        assertTrue(plane.disabledPacks().isEmpty());
        assertEquals(List.of("ok_guide"), plane.disabledGuides());
        assertTrue(plane.guideEnabled(), "a bad guide.enabled must not disable guides");
        String all = String.join("\n", plane.diagnostics());
        assertTrue(all.contains("future_flag"), all);
        assertTrue(all.contains("disabled_packs must be an array"), all);
        assertTrue(all.contains("disabled_guides entry is not a string"), all);
        assertTrue(all.contains("guide.enabled must be a boolean"), all);
        assertTrue(all.contains("guide.color"), all);
    }

    @Test
    void invalidIdsAndCoreGuideIdsAreIgnoredWithDiagnostics() throws IOException
    {
        Path file = write("invalid_ids.json", """
                {
                  "schema_version": 1,
                  "disabled_packs": ["Bad Id", "chemical_official"],
                  "disabled_guides": ["water", "ok_guide"]
                }
                """);
        ContentControlPlane plane = ContentControlPlane.read(file);
        assertEquals(List.of("chemical_official"), plane.disabledPacks());
        assertEquals(List.of("ok_guide"), plane.disabledGuides());
        String all = String.join("\n", plane.diagnostics());
        assertTrue(all.contains("Bad Id"), all);
        assertTrue(all.contains("water"), all);
        assertTrue(all.contains("core id"), all);
    }

    @Test
    void diagnosticsAreBounded() throws IOException
    {
        StringBuilder array = new StringBuilder("[");
        for (int i = 0; i < 100; i++)
        {
            if (i > 0) array.append(',');
            array.append("\"Bad Id\"");
        }
        array.append(']');
        ContentControlPlane plane = ContentControlPlane.parse(
                "{\"schema_version\":1,\"disabled_packs\":" + array + "}");
        assertEquals(ContentControlPlane.MAX_DIAGNOSTICS, plane.diagnostics().size());
        assertTrue(plane.diagnostics().get(plane.diagnostics().size() - 1)
                .contains("more diagnostic(s) omitted"));
    }

    @Test
    void oversizedFileIsIgnored() throws IOException
    {
        Path file = write("huge.json", "x".repeat(ContentControlPlane.MAX_FILE_BYTES + 1));
        ContentControlPlane plane = ContentControlPlane.read(file);
        assertTrue(plane.disabledPacks().isEmpty());
        assertTrue(plane.guideEnabled());
        assertFalse(plane.diagnostics().isEmpty());
        assertTrue(plane.diagnostics().get(0).contains("too large"));
    }

    @Test
    void officialAndConfigRootIdsRemainReservedForTheirSources()
    {
        assertTrue(ContentControlPlane.of(List.of("chemical_official"), List.of(), true)
                .isPackDisabled("chemical_official"));
        assertThrows(IllegalArgumentException.class,
                () -> PackIdentity.of("chemical_official", "1.0.0",
                        PackIdentity.Source.CONFIG_PACK));
        assertThrows(IllegalArgumentException.class,
                () -> PackIdentity.of("config_root", "1.0.0", PackIdentity.Source.MOD_JAR));
        assertEquals("chemical_official",
                PackIdentity.of("chemical_official", "1.0.0",
                        PackIdentity.Source.BASE_OFFICIAL).packId());
    }
}
