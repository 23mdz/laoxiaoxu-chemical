package com.chemical.content;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Manifest schema v1/v2 parsing, merging and path validation. */
class ContentPackManifestTest
{
    private static ContentPackManifest parse(String json)
    {
        return ContentPackManifest.parse(JsonParser.parseString(json).getAsJsonObject());
    }

    @Test
    void schemaOneManifestKeepsItsOriginalMeaning()
    {
        ContentPackManifest manifest = parse(
                "{\"schema_version\":1,\"disabled\":[\"water\"],\"removed\":[\"some_reaction\"]}");
        assertEquals(1, manifest.schemaVersion());
        assertTrue(manifest.isSupported());
        assertEquals(List.of("water"), manifest.disabled());
        assertEquals(List.of("some_reaction"), manifest.removed());
        assertEquals(List.of("water", "some_reaction"), manifest.allIds());
        assertFalse(manifest.hasContent());
        assertTrue(manifest.contentPaths(ContentPackManifest.SUBSTANCES).isEmpty());
    }

    @Test
    void missingSchemaVersionDefaultsToCurrentSchema()
    {
        ContentPackManifest manifest = parse("{\"removed\":[\"a\"]}");
        assertEquals(ContentPackManifest.CURRENT_SCHEMA, manifest.schemaVersion());
        assertTrue(manifest.isSupported());
        assertEquals(4, ContentPackManifest.CURRENT_SCHEMA);
    }

    @Test
    void schemaTwoManifestParsesEveryContentKindInDeclarationOrder()
    {
        ContentPackManifest manifest = parse("""
                {
                  "schema_version": 2,
                  "disabled": ["x"],
                  "removed": ["y"],
                  "content": {
                    "substances": ["s.json", "s2.json"],
                    "functional_groups": ["p.json"],
                    "reaction_templates": ["t.json"],
                    "reactions": ["r.json"],
                    "routes": ["route.json"]
                  }
                }
                """);
        assertTrue(manifest.isSupported());
        assertTrue(manifest.hasContent());
        assertEquals(List.of("s.json", "s2.json"), manifest.contentPaths(ContentPackManifest.SUBSTANCES));
        assertEquals(List.of("p.json"), manifest.contentPaths(ContentPackManifest.FUNCTIONAL_GROUPS));
        assertEquals(List.of("t.json"), manifest.contentPaths(ContentPackManifest.REACTION_TEMPLATES));
        assertEquals(List.of("r.json"), manifest.contentPaths(ContentPackManifest.REACTIONS));
        assertEquals(List.of("route.json"), manifest.contentPaths(ContentPackManifest.ROUTES));
    }

    @Test
    void duplicateContentPathsAreCollapsed()
    {
        ContentPackManifest manifest = parse(
                "{\"schema_version\":2,\"content\":{\"substances\":[\"a.json\",\"a.json\"]}}");
        assertEquals(List.of("a.json"), manifest.contentPaths(ContentPackManifest.SUBSTANCES));
    }

    @Test
    void contentSectionOnSchemaOneIsRejected()
    {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":1,\"content\":{\"substances\":[\"a.json\"]}}"));
        assertTrue(error.getMessage().contains("schema_version"), error.getMessage());
    }

    @Test
    void unknownContentKindIsRejected()
    {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":2,\"content\":{\"blocks\":[\"a.json\"]}}"));
        assertTrue(error.getMessage().contains("blocks"), error.getMessage());
    }

    @Test
    void contentSectionMustBeAnObjectAndPathsMustBeStrings()
    {
        assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":2,\"content\":[]}"));
        assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":2,\"content\":{\"substances\":[1]}}"));
        assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":2,\"content\":{\"substances\":\"a.json\"}}"));
    }

    @Test
    void traversalPathsAreRejected()
    {
        for (String path : List.of("../evil.json", "sub/../../evil.json", "sub/../evil.json"))
        {
            String json = "{\"schema_version\":2,\"content\":{\"substances\":[\"" + path + "\"]}}";
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> parse(json), path);
            assertTrue(error.getMessage().contains(".."), error.getMessage());
        }
    }

    @Test
    void absolutePathsAreRejected()
    {
        String absolute = Path.of("").toAbsolutePath().resolve("evil.json").toString()
                .replace("\\", "\\\\");
        String json = "{\"schema_version\":2,\"content\":{\"substances\":[\"" + absolute + "\"]}}";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> parse(json));
        assertTrue(error.getMessage().contains("relative"), error.getMessage());
    }

    @Test
    void blankAndControlCharacterPathsAreRejected()
    {
        assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":2,\"content\":{\"substances\":[\"  \"]}}"));
        assertThrows(IllegalArgumentException.class,
                () -> parse("{\"schema_version\":2,\"content\":{\"substances\":[\"a\\u0000b.json\"]}}"));
    }

    @Test
    void futureSchemaIsParsedButReportedAsUnsupported()
    {
        ContentPackManifest manifest = parse("{\"schema_version\":99,\"disabled\":[\"a\"]}");
        assertEquals(99, manifest.schemaVersion());
        assertFalse(manifest.isSupported());
    }

    @Test
    void nonPositiveSchemaIsRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> parse("{\"schema_version\":0}"));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"schema_version\":-1}"));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"schema_version\":\"two\"}"));
    }

    @Test
    void mergeUnionsDeletionListsKeepingOrder()
    {
        ContentPackManifest first = parse("{\"schema_version\":1,\"disabled\":[\"a\",\"b\"],\"removed\":[\"r1\"]}");
        ContentPackManifest second = parse("{\"removed\":[\"r2\",\"r1\"]}");
        ContentPackManifest merged = ContentPackManifest.merge(first, second);
        assertEquals(List.of("a", "b"), merged.disabled());
        assertEquals(List.of("r1", "r2"), merged.removed());
        assertEquals(List.of("a", "b", "r1", "r2"), merged.allIds());
        assertEquals(1, merged.schemaVersion());
    }

    @Test
    void mergeKeepsV2ContentWhenCombiningWithAV1Manifest()
    {
        ContentPackManifest v1 = parse("{\"schema_version\":1,\"removed\":[\"old\"]}");
        ContentPackManifest v2 = parse("""
                {"schema_version":2,"content":{
                  "substances":["substances.json"],
                  "routes":["routes.json","routes2.json"]}}
                """);
        ContentPackManifest merged = ContentPackManifest.merge(v1, v2);
        assertEquals(List.of("substances.json"), merged.contentPaths(ContentPackManifest.SUBSTANCES));
        assertEquals(List.of("routes.json", "routes2.json"), merged.contentPaths(ContentPackManifest.ROUTES));
        assertEquals(List.of("old"), merged.removed());
        assertEquals(1, merged.schemaVersion());
    }

    @Test
    void mergeUnionOfContentPathsDoesNotDuplicate()
    {
        ContentPackManifest first = parse("{\"schema_version\":2,\"content\":{\"reactions\":[\"r.json\"]}}");
        ContentPackManifest second = parse("{\"schema_version\":2,\"content\":{\"reactions\":[\"r.json\",\"s.json\"]}}");
        ContentPackManifest merged = ContentPackManifest.merge(first, second);
        assertEquals(List.of("r.json", "s.json"), merged.contentPaths(ContentPackManifest.REACTIONS));
    }

    @Test
    void mergeHandlesNullInputs()
    {
        ContentPackManifest manifest = parse("{\"schema_version\":2,\"removed\":[\"a\"]}");
        assertEquals(manifest, ContentPackManifest.merge(manifest, null));
        assertEquals(manifest, ContentPackManifest.merge(null, manifest));
        assertEquals(ContentPackManifest.empty(), ContentPackManifest.merge(null, null));
    }

    @Test
    void emptyManifestUsesCurrentSchemaAndNoIds()
    {
        ContentPackManifest empty = ContentPackManifest.empty();
        assertEquals(ContentPackManifest.CURRENT_SCHEMA, empty.schemaVersion());
        assertTrue(empty.isSupported());
        assertTrue(empty.allIds().isEmpty());
        assertFalse(empty.hasContent());
    }

    @Test
    void recordConstructorRejectsBlankContentKind()
    {
        assertThrows(IllegalArgumentException.class,
                () -> new ContentPackManifest(2, List.of(), List.of(), Map.of(" ", List.of())));
    }
}
