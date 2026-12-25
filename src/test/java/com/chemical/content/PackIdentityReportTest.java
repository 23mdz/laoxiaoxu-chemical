package com.chemical.content;

import com.chemical.api.ApiContractException;
import com.chemical.api.DeviceSpi;
import com.chemical.api.SolverSpi;
import com.chemical.api.SubstanceOwnership;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Identity in load reports, read-only registry queries, runtime queries and ExamplePack. */
class PackIdentityReportTest
{
    @TempDir
    Path temp;

    private Map<String, Boolean> ownedBuiltins;

    @BeforeEach
    void resetBefore()
    {
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ownedBuiltins = null;
    }

    @AfterEach
    void resetAfter()
    {
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackTestSupport.release(ownedBuiltins);
        ownedBuiltins = null;
    }

    private static Path writePack(Path dir, String manifest) throws IOException
    {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("content_pack.json"), manifest, StandardCharsets.UTF_8);
        return dir;
    }

    @Test
    void reportAndRegistryExposeExplicitIdentity() throws IOException
    {
        Path dir = writePack(temp.resolve("explicit_pack"),
                "{\"schema_version\":4,\"pack_id\":\"my_pack\",\"version\":\"2.3.4\"}");
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertTrue(report.success(), report.summary());
        assertEquals("my_pack", report.packId());
        assertEquals("2.3.4", report.version());
        assertFalse(report.legacyIdentity());
        assertEquals(PackIdentity.Source.CONFIG_PACK, report.source());
        PackIdentity expected = PackIdentity.of("my_pack", "2.3.4",
                PackIdentity.Source.CONFIG_PACK);
        assertEquals(expected, report.identity());
        assertEquals(expected, ContentPack.load(dir).identity());

        assertEquals("my_pack", ContentPackRegistry.packId());
        assertEquals("2.3.4", ContentPackRegistry.version());
        assertFalse(ContentPackRegistry.legacyIdentity());
        assertEquals(expected, ContentPackRegistry.identity());
        assertEquals(report, ContentPackLoader.lastReport());
    }

    @Test
    void reportAndRegistryExposeLegacyDerivedIdentity() throws IOException
    {
        Path dir = writePack(temp.resolve("legacy_report"), "{\"schema_version\":2}");
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertTrue(report.success(), report.summary());
        assertEquals("dir_legacy_report", report.packId());
        assertEquals("0.0.0", report.version());
        assertTrue(report.legacyIdentity());
        assertEquals(PackIdentity.Source.CONFIG_PACK, report.source());
        assertEquals(PackIdentity.derive(PackIdentity.Source.CONFIG_PACK, "legacy_report"),
                report.identity());

        assertEquals("dir_legacy_report", ContentPackRegistry.packId());
        assertEquals("0.0.0", ContentPackRegistry.version());
        assertTrue(ContentPackRegistry.legacyIdentity());
        assertEquals(report.identity(), ContentPackRegistry.identity());
    }

    @Test
    void oldSchema1To4ReportsKeepDerivedIdentity() throws IOException
    {
        for (int schema = 1; schema <= 4; schema++)
        {
            String name = "old_report_" + schema;
            Path dir = writePack(temp.resolve(name),
                    "{\"schema_version\":" + schema + ",\"removed\":[\"not_present\"]}");
            ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
            assertTrue(report.success(), "schema " + schema + ": " + report.summary());
            assertEquals("dir_" + name, report.packId(), "schema " + schema);
            assertEquals("0.0.0", report.version(), "schema " + schema);
            assertTrue(report.legacyIdentity(), "schema " + schema);
            assertEquals(schema, report.schemaVersion(), "schema " + schema);
        }
    }

    @Test
    void invalidIdentityFieldsAreRejectedWithFieldDiagnostics() throws IOException
    {
        Path dir = writePack(temp.resolve("bad_identity"),
                "{\"schema_version\":4,\"pack_id\":\"my_pack\"}");
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertFalse(report.success());
        assertTrue(report.errors().stream().anyMatch(line -> line.contains("pack_id")
                && line.contains("version")), report.errors().toString());
        assertEquals("dir_bad_identity", report.packId());
        assertEquals("", report.version());
        assertFalse(report.legacyIdentity());
        assertNull(report.identity());
        assertNull(ContentPackRegistry.identity());
    }

    @Test
    void futureSchemaIsStillRejected() throws IOException
    {
        Path dir = writePack(temp.resolve("future"),
                "{\"schema_version\":5,\"pack_id\":\"future_pack\",\"version\":\"1.0.0\"}");
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertFalse(report.success());
        assertTrue(report.errors().stream().anyMatch(line -> line.contains("newer than supported")),
                report.errors().toString());
        assertEquals("", report.version());
        assertNull(report.identity());
        assertEquals("dir_future", report.packId());
    }

    @Test
    void runtimeTracksTheResolvedIdentityOfAnAppliedPack() throws IOException
    {
        ownedBuiltins = ContentPackTestSupport.ensureSubstances("water", "hydrogen");
        Path dir = temp.resolve("runtime_pack");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("content_pack.json"),
                "{\"schema_version\":4,\"pack_id\":\"runtime_pack\",\"version\":\"1.2.0\","
                        + "\"content\":{\"sandbox_templates\":[\"templates.json\"]}}",
                StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("templates.json"),
                "{\"schema\":1,\"templates\":[{\"id\":\"identity_runtime_step\","
                        + "\"family\":\"HYDROLYSIS\","
                        + "\"slots\":[{\"key\":\"feed\",\"role\":\"REACTANT\","
                        + "\"capabilities\":[\"SILVER\"],\"stoichiometry\":1}],"
                        + "\"products\":[{\"species\":\"water\",\"stoichiometry\":1}]}]}",
                StandardCharsets.UTF_8);
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(dir);
        assertTrue(report.success(), report.summary());
        assertTrue(ContentPackRuntime.isApplied(dir));
        assertEquals(report.identity(), ContentPackRuntime.identityOf(dir).orElseThrow());
        assertEquals("runtime_pack", ContentPackRuntime.identityOf(dir).orElseThrow().packId());
        assertTrue(ContentPackRuntime.sandboxTemplates().containsKey("identity_runtime_step"));
    }

    @Test
    void examplePackRequiresConsistentPackIdInTheContentManifest() throws IOException
    {
        Path dir = temp.resolve("example");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("pack.json"),
                "{\"pack_id\":\"demo_pack\",\"owner\":\"demo\",\"api_version\":\"1.0.0\","
                        + "\"schema_version\":4,\"content_pack\":\"content_pack.json\","
                        + "\"solver\":\"chemical:sequential\"}",
                StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("content_pack.json"),
                "{\"schema_version\":4,\"pack_id\":\"demo_pack\"}", StandardCharsets.UTF_8);
        SubstanceOwnership.Registry substances = new SubstanceOwnership.Registry();
        DeviceSpi.Registry devices = new DeviceSpi.Registry();
        SolverSpi.Registry solvers = new SolverSpi.Registry();
        solvers.register(new SolverSpi.BuiltinSequential());
        ExamplePack.LoadedPack loaded = ExamplePack.load(dir, substances, devices, solvers);
        assertEquals("demo_pack", loaded.packId());

        Files.writeString(dir.resolve("content_pack.json"),
                "{\"schema_version\":4,\"pack_id\":\"other_pack\"}", StandardCharsets.UTF_8);
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ExamplePack.load(dir, substances, devices, solvers));
        assertEquals(ApiContractException.Code.INVALID_PACK, error.code());
        assertTrue(error.field().contains("pack_id"), error.field());
        assertTrue(error.reason().contains("does not match"), error.reason());
    }

    @Test
    void examplePackWithoutContentIdentityStillLoads() throws IOException
    {
        Path dir = temp.resolve("legacy_example");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("pack.json"),
                "{\"pack_id\":\"legacy_example\",\"owner\":\"legacy\",\"api_version\":\"1.0.0\","
                        + "\"schema_version\":3,\"content_pack\":\"content_pack.json\","
                        + "\"solver\":\"chemical:sequential\"}",
                StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("content_pack.json"),
                "{\"schema_version\":3}", StandardCharsets.UTF_8);
        SubstanceOwnership.Registry substances = new SubstanceOwnership.Registry();
        DeviceSpi.Registry devices = new DeviceSpi.Registry();
        SolverSpi.Registry solvers = new SolverSpi.Registry();
        solvers.register(new SolverSpi.BuiltinSequential());
        ExamplePack.LoadedPack loaded = ExamplePack.load(dir, substances, devices, solvers);
        assertEquals("legacy_example", loaded.packId());
    }
}
