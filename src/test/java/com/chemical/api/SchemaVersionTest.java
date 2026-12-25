package com.chemical.api;

import com.chemical.content.ContentPackManifest;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchemaVersionTest
{
    @Test
    void legacyContentPackSchemasMapOntoTheV1Line()
    {
        assertEquals(new SchemaVersion.Version(SchemaVersion.Kind.CONTENT_PACK, 1, 0, 0),
                SchemaVersion.contentPack(1));
        assertEquals(new SchemaVersion.Version(SchemaVersion.Kind.CONTENT_PACK, 1, 1, 0),
                SchemaVersion.contentPack(2));
        assertEquals(new SchemaVersion.Version(SchemaVersion.Kind.CONTENT_PACK, 1, 2, 0),
                SchemaVersion.contentPack(3));
        assertEquals("1.0.0", SchemaVersion.contentPack(1).semver());
        assertEquals("1.2.0", SchemaVersion.contentPack(3).semver());
        assertEquals("content_pack 1.2.0", SchemaVersion.contentPack(3).toString());
        assertEquals(ContentPackManifest.CURRENT_SCHEMA, SchemaVersion.CONTENT_PACK_MAX);
        assertEquals(SchemaVersion.contentPack(ContentPackManifest.CURRENT_SCHEMA),
                SchemaVersion.contentPackCurrent());
        for (int schema = SchemaVersion.CONTENT_PACK_MIN;
             schema <= SchemaVersion.CONTENT_PACK_MAX; schema++)
        {
            assertTrue(SchemaVersion.isKnownContentPackSchema(schema));
            assertEquals(1, SchemaVersion.contentPack(schema).major(), "schema " + schema);
        }
    }

    @Test
    void apiTrackIsSeparateFromContentPackTrack()
    {
        SchemaVersion.Version api = SchemaVersion.api();
        assertEquals(SchemaVersion.Kind.API, api.kind());
        assertEquals(ApiVersion.MAJOR, api.major());
        assertEquals(ApiVersion.MINOR, api.minor());
        assertEquals(ApiVersion.PATCH, api.patch());
        assertEquals("api 1.1.0", api.toString());
        assertTrue(api.isCompatibleWith(api));
        assertFalse(api.isCompatibleWith(SchemaVersion.contentPack(3)),
                "different tracks must not be compatible");
        assertFalse(SchemaVersion.contentPack(3).isCompatibleWith(api));
    }

    @Test
    void unknownContentPackSchemaIsRejected()
    {
        for (int bad : new int[]{0, -1, 5, 99})
        {
            ApiContractException error = assertThrows(ApiContractException.class,
                    () -> SchemaVersion.contentPack(bad), "schema " + bad);
            assertEquals(ApiContractException.Code.UNSUPPORTED_SCHEMA, error.code(), "schema " + bad);
            assertEquals("schema_version", error.field(), "schema " + bad);
            assertTrue(error.getMessage().contains("fix:"), error.getMessage());
            assertFalse(SchemaVersion.isKnownContentPackSchema(bad));
        }
        ApiContractException future = assertThrows(ApiContractException.class,
                () -> SchemaVersion.migrationPlan(5));
        assertEquals(ApiContractException.Code.UNSUPPORTED_SCHEMA, future.code());
    }

    @Test
    void migrationPlanListsSemanticStepsForOldSchemas()
    {
        SchemaVersion.Migration fromOne = SchemaVersion.migrationPlan(1);
        assertEquals(SchemaVersion.contentPack(1), fromOne.from());
        assertEquals(SchemaVersion.contentPackCurrent(), fromOne.to());
        assertTrue(fromOne.changesVersion());
        assertEquals(4, fromOne.steps().size());
        assertTrue(fromOne.steps().get(0).contains("schema 1"), fromOne.steps().toString());
        assertTrue(fromOne.steps().get(1).contains("schema 2"), fromOne.steps().toString());
        assertTrue(fromOne.steps().get(2).contains("schema 3"), fromOne.steps().toString());
        assertTrue(fromOne.steps().get(3).contains("schema 4"), fromOne.steps().toString());

        SchemaVersion.Migration fromTwo = SchemaVersion.migrationPlan(2);
        assertTrue(fromTwo.changesVersion());
        assertEquals(3, fromTwo.steps().size());

        SchemaVersion.Migration fromThree = SchemaVersion.migrationPlan(3);
        assertTrue(fromThree.changesVersion());
        assertEquals(2, fromThree.steps().size());
        assertTrue(fromThree.steps().get(1).contains("schema 4"), fromThree.steps().toString());

        SchemaVersion.Migration current = SchemaVersion.migrationPlan(4);
        assertFalse(current.changesVersion());
        assertTrue(current.steps().isEmpty());
    }

    @Test
    void futureManifestSchemaIsNotSilentlyClamped()
    {
        int future = ContentPackManifest.CURRENT_SCHEMA + 1;
        ContentPackManifest parsed = ContentPackManifest.parse(
                JsonParser.parseString("{\"schema_version\":" + future + "}").getAsJsonObject());
        assertEquals(future, parsed.schemaVersion());
        assertFalse(parsed.isSupported());
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> SchemaVersion.contentPack(parsed.schemaVersion()));
        assertEquals(ApiContractException.Code.UNSUPPORTED_SCHEMA, error.code());
        for (int schema = 1; schema <= ContentPackManifest.CURRENT_SCHEMA; schema++)
        {
            ContentPackManifest shipped = ContentPackManifest.parse(
                    JsonParser.parseString("{\"schema_version\":" + schema + "}").getAsJsonObject());
            assertTrue(shipped.isSupported(), "schema " + schema);
            assertEquals(SchemaVersion.contentPack(schema), SchemaVersion.contentPack(shipped.schemaVersion()));
        }
    }

    @Test
    void schemaCompatibilityUsesSameMajorAndAtLeastRequired()
    {
        assertTrue(SchemaVersion.contentPackCurrent().isCompatibleWith(SchemaVersion.contentPack(1)));
        assertTrue(SchemaVersion.contentPack(2).isCompatibleWith(SchemaVersion.contentPack(2)));
        assertFalse(SchemaVersion.contentPack(1).isCompatibleWith(SchemaVersion.contentPackCurrent()));
        assertThrows(ApiContractException.class,
                () -> SchemaVersion.contentPackCurrent().isCompatibleWith(null));
        assertThrows(ApiContractException.class,
                () -> new SchemaVersion.Version(null, 1, 0, 0));
    }
}
