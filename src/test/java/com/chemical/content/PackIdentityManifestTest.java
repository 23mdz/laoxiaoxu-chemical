package com.chemical.content;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Schema 4 pack identity field parsing and validation (ADR-001 D5). */
class PackIdentityManifestTest
{
    private static ContentPackManifest parse(String json)
    {
        return ContentPackManifest.parse(JsonParser.parseString(json).getAsJsonObject());
    }

    @Test
    void schema4AcceptsExplicitPackIdAndVersion()
    {
        ContentPackManifest manifest = parse("""
                {"schema_version":4,"pack_id":"my_pack","version":"1.2.3"}
                """);
        assertTrue(manifest.hasIdentity());
        assertEquals("my_pack", manifest.packId());
        assertEquals("1.2.3", manifest.version());
        PackIdentity identity = PackIdentity.resolve(manifest,
                PackIdentity.Source.CONFIG_PACK, "directory-name-is-ignored");
        assertEquals("my_pack", identity.packId());
        assertEquals("1.2.3", identity.versionText());
        assertFalse(identity.legacyIdentity());
        assertEquals(PackIdentity.Source.CONFIG_PACK, identity.source());
    }

    @Test
    void identityFieldsMustAppearTogether()
    {
        IllegalArgumentException onlyId = assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":4,\"pack_id\":\"my_pack\"}"));
        assertTrue(onlyId.getMessage().contains("pack_id"), onlyId.getMessage());
        assertTrue(onlyId.getMessage().contains("version"), onlyId.getMessage());

        IllegalArgumentException onlyVersion = assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":4,\"version\":\"1.0.0\"}"));
        assertTrue(onlyVersion.getMessage().contains("pack_id"), onlyVersion.getMessage());
        assertTrue(onlyVersion.getMessage().contains("version"), onlyVersion.getMessage());

        // JSON null is treated as absent, matching schema_version handling.
        ContentPackManifest bothNull = parse(
                "{\"schema_version\":4,\"pack_id\":null,\"version\":null}");
        assertFalse(bothNull.hasIdentity());
    }

    @Test
    void identityFieldsRequireSchema4()
    {
        for (int schema = 1; schema <= 3; schema++)
        {
            String json = "{\"schema_version\":" + schema
                    + ",\"pack_id\":\"my_pack\",\"version\":\"1.0.0\"}";
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> parse(json), "schema " + schema);
            assertTrue(error.getMessage().contains("schema_version"), error.getMessage());
            assertTrue(error.getMessage().contains("pack_id"), error.getMessage());
        }
    }

    @Test
    void futureSchemaStillParsesIdentityButIsUnsupported()
    {
        ContentPackManifest manifest = parse(
                "{\"schema_version\":5,\"pack_id\":\"my_pack\",\"version\":\"1.0.0\"}");
        assertTrue(manifest.hasIdentity());
        assertFalse(manifest.isSupported());
    }

    @Test
    void packIdFormatAndLengthAreStrict()
    {
        for (String valid : List.of("ab", "a1", "a_b", "a.b-c", "a" + "b".repeat(64)))
        {
            String json = "{\"schema_version\":4,\"pack_id\":\"" + valid
                    + "\",\"version\":\"1.0.0\"}";
            assertEquals(valid, parse(json).packId(), valid);
        }
        for (String invalid : List.of("a", "A", "My_pack", "1pack", "_pack", "a:b",
                "a b", "a" + "b".repeat(65)))
        {
            String json = "{\"schema_version\":4,\"pack_id\":\"" + invalid
                    + "\",\"version\":\"1.0.0\"}";
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> parse(json), invalid);
            assertTrue(error.getMessage().contains("pack_id"), error.getMessage());
        }
        assertTrue(PackIdentity.isValidPackId("p39"));
        assertFalse(PackIdentity.isValidPackId("p39:b"));
    }

    @Test
    void packIdAndVersionMustBeStrings()
    {
        IllegalArgumentException id = assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":4,\"pack_id\":5,\"version\":\"1.0.0\"}"));
        assertTrue(id.getMessage().contains("pack_id"), id.getMessage());
        IllegalArgumentException version = assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":4,\"pack_id\":\"my_pack\",\"version\":[1,0,0]}"));
        assertTrue(version.getMessage().contains("version"), version.getMessage());
    }

    @Test
    void versionIsStrictSemVer()
    {
        for (String invalid : List.of("", "1", "1.0", "v1.0.0", "1.0.0.0", "01.0.0",
                "1.0.0-alpha", "1.0.0+build", " 1.0.0"))
        {
            String json = "{\"schema_version\":4,\"pack_id\":\"my_pack\",\"version\":\""
                    + invalid + "\"}";
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> parse(json), invalid);
            assertTrue(error.getMessage().contains("version"), error.getMessage());
        }
        for (String valid : List.of("0.0.0", "1.0.0", "1.1.0", "12.34.56"))
        {
            String json = "{\"schema_version\":4,\"pack_id\":\"my_pack\",\"version\":\""
                    + valid + "\"}";
            assertEquals(valid, parse(json).version());
        }
    }

    @Test
    void reservedValuesAreCheckedAgainstTheSource()
    {
        ContentPackManifest official = parse(
                "{\"schema_version\":4,\"pack_id\":\"chemical_official\",\"version\":\"1.0.0\"}");
        IllegalArgumentException officialError = assertThrows(IllegalArgumentException.class,
                () -> PackIdentity.resolve(official, PackIdentity.Source.CONFIG_PACK, "config"));
        assertTrue(officialError.getMessage().contains("chemical_official"),
                officialError.getMessage());
        PackIdentity base = PackIdentity.resolve(official, PackIdentity.Source.BASE_OFFICIAL, "chemical");
        assertEquals("chemical_official", base.packId());
        assertFalse(base.legacyIdentity());

        ContentPackManifest root = parse(
                "{\"schema_version\":4,\"pack_id\":\"config_root\",\"version\":\"1.0.0\"}");
        IllegalArgumentException rootError = assertThrows(IllegalArgumentException.class,
                () -> PackIdentity.resolve(root, PackIdentity.Source.MOD_JAR, "mod"));
        assertTrue(rootError.getMessage().contains("config_root"), rootError.getMessage());
        assertEquals("config_root", PackIdentity.resolve(root,
                PackIdentity.Source.CONFIG_ROOT, null).packId());
    }

    @Test
    void derivedPrefixesCannotBeDeclaredExplicitly()
    {
        for (String id : List.of("mod_foo", "dir_foo"))
        {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> parse("{\"schema_version\":4,\"pack_id\":\"" + id
                            + "\",\"version\":\"1.0.0\"}"));
            assertTrue(error.getMessage().contains("reserved"), error.getMessage());
            IllegalArgumentException direct = assertThrows(IllegalArgumentException.class,
                    () -> PackIdentity.of(id, "1.0.0", PackIdentity.Source.MOD_JAR));
            assertTrue(direct.getMessage().contains("reserved"), direct.getMessage());
        }
    }

    @Test
    void mergeAggregatesDeletionsWithoutASinglePackIdentity()
    {
        ContentPackManifest a = parse(
                "{\"schema_version\":4,\"pack_id\":\"pack_a\",\"version\":\"1.0.0\",\"removed\":[\"a\"]}");
        ContentPackManifest b = parse(
                "{\"schema_version\":4,\"pack_id\":\"pack_b\",\"version\":\"1.0.0\",\"removed\":[\"b\"]}");
        ContentPackManifest merged = ContentPackManifest.merge(a, b);
        assertEquals(List.of("a", "b"), merged.removed());
        assertFalse(merged.hasIdentity());
        assertNull(merged.packId());
        assertNull(merged.version());

        // Merging with null returns the other manifest unchanged (identity kept).
        assertEquals(a, ContentPackManifest.merge(a, null));
        assertEquals(a, ContentPackManifest.merge(null, a));
    }

    @Test
    void oldConstructorsAndEmptyRemainSourceCompatible()
    {
        ContentPackManifest old3 = new ContentPackManifest(1, List.of("a"), List.of());
        ContentPackManifest old4 = new ContentPackManifest(2, List.of(), List.of(),
                Map.of(ContentPackManifest.SUBSTANCES, List.of("a.json")));
        assertFalse(old3.hasIdentity());
        assertFalse(old4.hasIdentity());
        assertEquals(1, old3.schemaVersion());
        assertEquals(2, old4.schemaVersion());
        assertFalse(ContentPackManifest.empty().hasIdentity());

        assertThrows(IllegalArgumentException.class,
                () -> new ContentPackManifest(4, List.of(), List.of(), Map.of(), "pack_a", null));
        assertThrows(IllegalArgumentException.class,
                () -> new ContentPackManifest(4, List.of(), List.of(), Map.of(), null, "1.0.0"));
        assertThrows(IllegalArgumentException.class,
                () -> new ContentPackManifest(3, List.of(), List.of(), Map.of(), "pack_a", "1.0.0"));
    }

    @Test
    void oldSchemaManifestsKeepTheirMeaningWithoutIdentity()
    {
        for (int schema = 1; schema <= 4; schema++)
        {
            ContentPackManifest manifest = parse("{\"schema_version\":" + schema
                    + ",\"removed\":[\"a\"]}");
            assertFalse(manifest.hasIdentity(), "schema " + schema);
            PackIdentity identity = PackIdentity.resolve(manifest,
                    PackIdentity.Source.CONFIG_PACK, "legacy");
            assertEquals("dir_legacy", identity.packId());
            assertEquals("0.0.0", identity.versionText());
            assertTrue(identity.legacyIdentity());
        }
    }
}
