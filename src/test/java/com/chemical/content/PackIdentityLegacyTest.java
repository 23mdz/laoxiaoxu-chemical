package com.chemical.content;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Legacy identity derivation and old-schema loading (ADR-001 D5 §7.2). */
class PackIdentityLegacyTest
{
    @TempDir
    Path temp;

    @AfterEach
    void resetRegistries()
    {
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
    }

    private static Path writePack(Path dir, String manifest) throws IOException
    {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("content_pack.json"), manifest, StandardCharsets.UTF_8);
        return dir;
    }

    private static String shaSuffix(String id)
    {
        int separator = id.lastIndexOf('_');
        assertTrue(separator >= 0, id);
        return id.substring(separator + 1);
    }

    @Test
    void sourcePrioritiesFollowTheAdr()
    {
        assertTrue(PackIdentity.Source.CONFIG_ROOT.priority() > PackIdentity.Source.CONFIG_PACK.priority());
        assertTrue(PackIdentity.Source.CONFIG_PACK.priority() > PackIdentity.Source.MOD_JAR.priority());
        assertTrue(PackIdentity.Source.MOD_JAR.priority() > PackIdentity.Source.BASE_OFFICIAL.priority());
    }

    @Test
    void legacyDerivationUsesTheSourceTable()
    {
        PackIdentity base = PackIdentity.derive(PackIdentity.Source.BASE_OFFICIAL, "any-name");
        assertEquals("chemical_official", base.packId());
        assertEquals("0.0.0", base.versionText());
        assertTrue(base.legacyIdentity());
        assertEquals(PackIdentity.Source.BASE_OFFICIAL, base.source());

        PackIdentity root = PackIdentity.derive(PackIdentity.Source.CONFIG_ROOT, "chemical");
        assertEquals("config_root", root.packId());
        assertEquals(PackIdentity.Source.CONFIG_ROOT, root.source());
        assertTrue(root.legacyIdentity());

        PackIdentity mod = PackIdentity.derive(PackIdentity.Source.MOD_JAR, "test_mod");
        assertEquals("mod_test_mod", mod.packId());
        assertEquals(PackIdentity.Source.MOD_JAR, mod.source());

        PackIdentity baseMod = PackIdentity.derive(PackIdentity.Source.MOD_JAR, PackIdentity.BASE_MOD_ID);
        assertEquals("chemical_official", baseMod.packId());
        assertEquals(PackIdentity.Source.BASE_OFFICIAL, baseMod.source());

        PackIdentity dir = PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, "p39");
        assertEquals("dir_p39", dir.packId());
        assertEquals(PackIdentity.Source.CONFIG_PACK, dir.source());
    }

    @Test
    void validNamesAreNotHashedAndAreDeterministic()
    {
        PackIdentity first = PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, "p39");
        PackIdentity second = PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, "p39");
        assertEquals(first, second);
        assertEquals("dir_p39", first.packId());

        PackIdentity mod = PackIdentity.derive(PackIdentity.Source.MOD_JAR, "test_industry");
        assertEquals(mod, PackIdentity.derive(PackIdentity.Source.MOD_JAR, "test_industry"));
        assertEquals("mod_test_industry", mod.packId());
    }

    @Test
    void sanitizedNamesGetADeterministicHashSuffix()
    {
        PackIdentity dirty = PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, "My Pack!");
        assertEquals(dirty, PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, "My Pack!"));
        assertTrue(PackIdentity.isValidPackId(dirty.packId()), dirty.packId());
        assertTrue(dirty.packId().startsWith("dir_my_pack_"), dirty.packId());
        assertEquals(8, shaSuffix(dirty.packId()).length());
        assertTrue(shaSuffix(dirty.packId()).matches("[0-9a-f]{8}"),
                "hash suffix must be lowercase hex: " + dirty.packId());

        PackIdentity other = PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, "My@Pack");
        assertNotEquals(dirty.packId(), other.packId());
        assertTrue(PackIdentity.isValidPackId(other.packId()), other.packId());

        PackIdentity upper = PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, "P39");
        assertNotEquals("dir_p39", upper.packId());
        assertTrue(upper.packId().startsWith("dir_p39_"), upper.packId());
        assertTrue(PackIdentity.isValidPackId(upper.packId()), upper.packId());
    }

    @Test
    void emptyAndOverlongNamesStillProduceValidIds()
    {
        PackIdentity empty = PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, "");
        assertTrue(empty.packId().startsWith("dir_pack_"), empty.packId());
        assertTrue(PackIdentity.isValidPackId(empty.packId()), empty.packId());

        PackIdentity missing = PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, null);
        assertEquals(empty, missing);

        PackIdentity longName = PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, "x".repeat(200));
        assertTrue(PackIdentity.isValidPackId(longName.packId()), longName.packId());
        assertEquals(PackIdentity.MAX_PACK_ID_LENGTH, longName.packId().length());
        assertEquals(8, shaSuffix(longName.packId()).length());

        PackIdentity longMod = PackIdentity.derive(PackIdentity.Source.MOD_JAR, "M".repeat(200));
        assertTrue(PackIdentity.isValidPackId(longMod.packId()), longMod.packId());
        assertEquals(PackIdentity.MAX_PACK_ID_LENGTH, longMod.packId().length());
    }

    @Test
    void explicitIdentityIsNotLegacyAndKeepsItsVersion()
    {
        PackIdentity identity = PackIdentity.of("third_party_pack", "2.1.0",
                PackIdentity.Source.MOD_JAR);
        assertFalse(identity.legacyIdentity());
        assertEquals("2.1.0", identity.versionText());
        assertEquals("third_party_pack", identity.packId());
        assertEquals(PackIdentity.Source.MOD_JAR, identity.source());
    }

    @Test
    void oldSchemaPacksLoadWithDerivedIdentityAndAreNotRewritten() throws IOException
    {
        for (int schema = 1; schema <= 4; schema++)
        {
            String name = "old_schema_" + schema;
            Path dir = writePack(temp.resolve(name),
                    "{\"schema_version\":" + schema + ",\"removed\":[\"not_present\"]}");
            byte[] before = Files.readAllBytes(dir.resolve("content_pack.json"));
            ContentPack pack = ContentPack.load(dir);
            assertEquals("dir_" + name, pack.packId(), "schema " + schema);
            assertEquals("dir_" + name, pack.identity().packId());
            assertEquals("0.0.0", pack.identity().versionText());
            assertTrue(pack.identity().legacyIdentity());
            assertEquals(schema, pack.manifest().schemaVersion());
            assertFalse(pack.manifest().hasIdentity());
            assertTrue(java.util.Arrays.equals(before,
                    Files.readAllBytes(dir.resolve("content_pack.json"))), "manifest rewritten");
        }
    }

    @Test
    void directoryNamesAreSanitizedForLoadedPacks() throws IOException
    {
        Path dir = writePack(temp.resolve("My Pack!"), "{\"schema_version\":1,\"removed\":[\"x\"]}");
        ContentPack first = ContentPack.load(dir);
        ContentPack second = ContentPack.load(dir);
        assertEquals(first.identity(), second.identity());
        assertTrue(first.packId().startsWith("dir_my_pack_"), first.packId());
        assertTrue(PackIdentity.isValidPackId(first.packId()), first.packId());
        assertEquals(8, shaSuffix(first.packId()).length());
    }

    @Test
    void loaderMapsTheSourceToTheDerivedIdentity() throws IOException
    {
        Path dir = writePack(temp.resolve("legacy_pack"),
                "{\"schema_version\":3,\"removed\":[\"not_present\"]}");

        ContentPackLoadReport base = ContentPackLoader.loadDirectory(dir,
                PackIdentity.Source.BASE_OFFICIAL, "chemical");
        assertTrue(base.success(), base.summary());
        assertEquals("chemical_official", base.packId());
        assertEquals("0.0.0", base.version());
        assertTrue(base.legacyIdentity());
        assertEquals(PackIdentity.Source.BASE_OFFICIAL, base.source());

        ContentPackLoadReport root = ContentPackLoader.loadDirectory(dir,
                PackIdentity.Source.CONFIG_ROOT, null);
        assertTrue(root.success(), root.summary());
        assertEquals("config_root", root.packId());
        assertEquals(PackIdentity.Source.CONFIG_ROOT, root.source());

        ContentPackLoadReport mod = ContentPackLoader.loadDirectory(dir,
                PackIdentity.Source.MOD_JAR, "some_mod");
        assertTrue(mod.success(), mod.summary());
        assertEquals("mod_some_mod", mod.packId());
        assertEquals(PackIdentity.Source.MOD_JAR, mod.source());

        ContentPackLoadReport baseMod = ContentPackLoader.loadDirectory(dir,
                PackIdentity.Source.MOD_JAR, PackIdentity.BASE_MOD_ID);
        assertTrue(baseMod.success(), baseMod.summary());
        assertEquals("chemical_official", baseMod.packId());
        assertEquals(PackIdentity.Source.BASE_OFFICIAL, baseMod.source());

        ContentPackLoadReport config = ContentPackLoader.loadDirectory(dir);
        assertTrue(config.success(), config.summary());
        assertEquals("dir_legacy_pack", config.packId());
        assertEquals(PackIdentity.Source.CONFIG_PACK, config.source());
    }

    @Test
    void explicitReservedIdIsRejectedByTheLoaderAndThePackLoader() throws IOException
    {
        Path dir = writePack(temp.resolve("impostor"),
                "{\"schema_version\":4,\"pack_id\":\"chemical_official\",\"version\":\"9.9.9\"}");
        ContentPackException direct = assertThrows(ContentPackException.class,
                () -> ContentPack.load(dir));
        assertTrue(direct.getMessage().contains("chemical_official"), direct.getMessage());

        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertFalse(report.success());
        assertTrue(report.hasErrors());
        assertTrue(report.errors().stream().anyMatch(line -> line.contains("chemical_official")
                && line.contains("reserved")), report.errors().toString());
        assertEquals("", report.version());
        assertFalse(report.legacyIdentity());
        assertTrue(ContentPackRegistry.identity() == null);
    }

    @Test
    void explicitConfigRootIdIsRejectedOutsideTheConfigRoot() throws IOException
    {
        Path dir = writePack(temp.resolve("fake_root"),
                "{\"schema_version\":4,\"pack_id\":\"config_root\",\"version\":\"1.0.0\"}");
        ContentPackException direct = assertThrows(ContentPackException.class,
                () -> ContentPack.load(dir));
        assertTrue(direct.getMessage().contains("config_root"), direct.getMessage());
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir,
                PackIdentity.Source.MOD_JAR, "some_mod");
        assertFalse(report.success());
        assertTrue(report.errors().stream().anyMatch(line -> line.contains("config_root")),
                report.errors().toString());
    }
}
