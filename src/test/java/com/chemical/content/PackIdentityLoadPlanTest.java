package com.chemical.content;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Deterministic pack identity selection: priority, version, duplicates and conflicts. */
class PackIdentityLoadPlanTest
{
    @TempDir
    Path temp;

    private static ContentPackLoadPlan.Candidate candidate(Path directory,
                                                          PackIdentity.Source source,
                                                          String packId, String version,
                                                          String digest)
    {
        return new ContentPackLoadPlan.Candidate(directory,
                PackIdentity.of(packId, version, source), digest);
    }

    private Path dir(String name)
    {
        return temp.resolve(name);
    }

    @Test
    void emptyInputProducesEmptyPlan()
    {
        ContentPackLoadPlan.Result result = ContentPackLoadPlan.plan(List.of());
        assertTrue(result.resolutions().isEmpty());
        assertTrue(result.active().isEmpty());
        assertTrue(result.warnings().isEmpty());
        assertTrue(result.errors().isEmpty());
        assertFalse(result.hasErrors());
    }

    @Test
    void controlPlaneDisabledPackIdIsNotActivated()
    {
        List<ContentPackLoadPlan.Candidate> candidates = List.of(
                candidate(dir("config"), PackIdentity.Source.CONFIG_PACK,
                        "disabled_pack", "1.0.0", "config"),
                candidate(dir("mod"), PackIdentity.Source.MOD_JAR,
                        "disabled_pack", "2.0.0", "mod"));

        ContentPackLoadPlan.Result result =
                ContentPackLoadPlan.plan(candidates, Set.of("disabled_pack"));

        assertTrue(result.active().isEmpty());
        assertFalse(result.hasErrors(), "a disabled pack must not block startup");
        assertEquals(1, result.warnings().size(), "one bounded warning per disabled pack id");
        for (ContentPackLoadPlan.Resolution resolution : result.resolutions())
            assertEquals(ContentPackLoadPlan.Outcome.DISABLED, resolution.outcome());
        assertTrue(ContentPackLoadPlan.plan(candidates, Set.of()).active().stream()
                .allMatch(item -> item.identity().packId().equals("disabled_pack")));
    }

    @Test
    void higherSourcePriorityWinsEvenWithALowerVersion()
    {
        Path root = dir("root");
        Path config = dir("config");
        Path mod = dir("mod");
        Path base = dir("base");
        List<ContentPackLoadPlan.Candidate> candidates = List.of(
                candidate(root, PackIdentity.Source.CONFIG_ROOT, "shared", "1.0.0", "root"),
                candidate(config, PackIdentity.Source.CONFIG_PACK, "shared", "9.9.9", "config"),
                candidate(mod, PackIdentity.Source.MOD_JAR, "shared", "9.9.9", "mod"),
                candidate(base, PackIdentity.Source.BASE_OFFICIAL, "shared", "9.9.9", "base"));
        ContentPackLoadPlan.Result result = ContentPackLoadPlan.plan(candidates);
        assertEquals(1, result.active().size());
        assertEquals(root, result.active().get(0).directory());
        assertEquals(ContentPackLoadPlan.Outcome.ACTIVE,
                result.resolution(root).orElseThrow().outcome());
        for (Path path : List.of(config, mod, base))
        {
            ContentPackLoadPlan.Resolution resolution = result.resolution(path).orElseThrow();
            assertEquals(ContentPackLoadPlan.Outcome.SHADOWED, resolution.outcome(), path.toString());
            assertTrue(resolution.reason().contains("higher source priority"), resolution.reason());
        }
        assertEquals(3, result.warnings().size());
        assertFalse(result.hasErrors());
    }

    @Test
    void higherVersionWinsAtTheSameSourcePriority()
    {
        Path older = dir("older");
        Path newer = dir("newer");
        ContentPackLoadPlan.Result result = ContentPackLoadPlan.plan(List.of(
                candidate(older, PackIdentity.Source.CONFIG_PACK, "shared", "1.2.3", "d1"),
                candidate(newer, PackIdentity.Source.CONFIG_PACK, "shared", "1.2.4", "d2")));
        assertEquals(1, result.active().size());
        assertEquals(newer, result.active().get(0).directory());
        ContentPackLoadPlan.Resolution shadowed = result.resolution(older).orElseThrow();
        assertEquals(ContentPackLoadPlan.Outcome.SHADOWED, shadowed.outcome());
        assertTrue(shadowed.reason().contains("higher version"), shadowed.reason());
        assertFalse(result.hasErrors());
    }

    @Test
    void sameVersionAndDigestAreDeduplicated()
    {
        Path a = dir("a");
        Path b = dir("b");
        ContentPackLoadPlan.Result result = ContentPackLoadPlan.plan(List.of(
                candidate(b, PackIdentity.Source.CONFIG_PACK, "shared", "1.0.0", "same"),
                candidate(a, PackIdentity.Source.CONFIG_PACK, "shared", "1.0.0", "same")));
        assertEquals(1, result.active().size());
        assertEquals(a, result.active().get(0).directory());
        assertEquals(ContentPackLoadPlan.Outcome.ACTIVE,
                result.resolution(a).orElseThrow().outcome());
        assertEquals(ContentPackLoadPlan.Outcome.DUPLICATE,
                result.resolution(b).orElseThrow().outcome());
        assertEquals(1, result.warnings().size());
        assertTrue(result.warnings().get(0).contains("duplicate"), result.warnings().get(0));
        assertFalse(result.hasErrors());
    }

    @Test
    void sameVersionWithDifferentDigestsConflictsAndActivatesNothing()
    {
        Path a = dir("a");
        Path b = dir("b");
        ContentPackLoadPlan.Result result = ContentPackLoadPlan.plan(List.of(
                candidate(a, PackIdentity.Source.CONFIG_PACK, "shared", "1.0.0", "d1"),
                candidate(b, PackIdentity.Source.CONFIG_PACK, "shared", "1.0.0", "d2")));
        assertTrue(result.active().isEmpty());
        assertEquals(ContentPackLoadPlan.Outcome.CONFLICT,
                result.resolution(a).orElseThrow().outcome());
        assertEquals(ContentPackLoadPlan.Outcome.CONFLICT,
                result.resolution(b).orElseThrow().outcome());
        assertEquals(1, result.errors().size());
        assertTrue(result.errors().get(0).contains("shared"), result.errors().get(0));
        assertTrue(result.errors().get(0).contains("different content digests"),
                result.errors().get(0));
        assertTrue(result.hasErrors());
    }

    @Test
    void aConflictDoesNotFallBackToALowerVersion()
    {
        Path v2a = dir("v2a");
        Path v2b = dir("v2b");
        Path v1 = dir("v1");
        ContentPackLoadPlan.Result result = ContentPackLoadPlan.plan(List.of(
                candidate(v1, PackIdentity.Source.CONFIG_PACK, "shared", "1.0.0", "old"),
                candidate(v2a, PackIdentity.Source.CONFIG_PACK, "shared", "2.0.0", "d1"),
                candidate(v2b, PackIdentity.Source.CONFIG_PACK, "shared", "2.0.0", "d2")));
        assertTrue(result.active().isEmpty());
        assertEquals(ContentPackLoadPlan.Outcome.CONFLICT,
                result.resolution(v2a).orElseThrow().outcome());
        assertEquals(ContentPackLoadPlan.Outcome.CONFLICT,
                result.resolution(v2b).orElseThrow().outcome());
        assertEquals(ContentPackLoadPlan.Outcome.SHADOWED,
                result.resolution(v1).orElseThrow().outcome());
        assertTrue(result.resolution(v1).orElseThrow().reason().contains("conflicting"),
                result.resolution(v1).orElseThrow().reason());
        assertEquals(1, result.errors().size());
    }

    @Test
    void planIsDeterministicRegardlessOfInputOrder()
    {
        Path a = dir("a");
        Path b = dir("b");
        Path c = dir("c");
        List<ContentPackLoadPlan.Candidate> candidates = List.of(
                candidate(a, PackIdentity.Source.CONFIG_PACK, "zeta", "1.0.0", "same"),
                candidate(b, PackIdentity.Source.CONFIG_PACK, "alpha", "1.0.0", "same"),
                candidate(c, PackIdentity.Source.MOD_JAR, "alpha", "2.0.0", "mod"));
        ContentPackLoadPlan.Result forward = ContentPackLoadPlan.plan(candidates);
        List<ContentPackLoadPlan.Candidate> reversed = new ArrayList<>(candidates);
        java.util.Collections.reverse(reversed);
        ContentPackLoadPlan.Result backward = ContentPackLoadPlan.plan(reversed);
        assertEquals(forward, backward);
        assertEquals(forward.active().stream().map(item -> item.directory()).toList(),
                backward.active().stream().map(item -> item.directory()).toList());
    }

    @Test
    void probeUsesManifestIdentityAndContentDigest() throws IOException
    {
        Path one = writePack(temp.resolve("one").resolve("pack"), "same_pack", "1.0.0", "[]");
        Path two = writePack(temp.resolve("two").resolve("pack"), "same_pack", "1.0.0", "[]");
        ContentPackLoadPlan.Candidate first = ContentPackLoadPlan.probe(one,
                PackIdentity.Source.CONFIG_PACK, null);
        ContentPackLoadPlan.Candidate second = ContentPackLoadPlan.probe(two,
                PackIdentity.Source.CONFIG_PACK, null);
        assertEquals("same_pack", first.identity().packId());
        assertEquals("1.0.0", first.identity().versionText());
        assertFalse(first.identity().legacyIdentity());
        assertEquals(first.identity(), second.identity());
        assertEquals(first.digest(), second.digest());
        assertEquals(first.digest(), ContentPackLoadPlan.contentDigest(one));

        ContentPackLoadPlan.Result deduped = ContentPackLoadPlan.plan(List.of(first, second));
        assertEquals(1, deduped.active().size());
        assertEquals(ContentPackLoadPlan.Outcome.DUPLICATE,
                deduped.resolution(two).orElseThrow().outcome());

        Files.writeString(two.resolve("substances.json"), "[{\"id\":\"changed\"}]",
                StandardCharsets.UTF_8);
        ContentPackLoadPlan.Candidate changed = ContentPackLoadPlan.probe(two,
                PackIdentity.Source.CONFIG_PACK, null);
        assertNotEquals(first.digest(), changed.digest());
        ContentPackLoadPlan.Result conflicted = ContentPackLoadPlan.plan(List.of(first, changed));
        assertTrue(conflicted.active().isEmpty());
        assertTrue(conflicted.hasErrors());
    }

    @Test
    void probeDerivesLegacyIdentityAndRejectsBadInput() throws IOException
    {
        Path legacy = temp.resolve("legacy");
        Files.createDirectories(legacy);
        Files.writeString(legacy.resolve("content_pack.json"),
                "{\"schema_version\":1,\"removed\":[\"x\"]}", StandardCharsets.UTF_8);
        ContentPackLoadPlan.Candidate candidate = ContentPackLoadPlan.probe(legacy,
                PackIdentity.Source.CONFIG_PACK, null);
        assertEquals("dir_legacy", candidate.identity().packId());
        assertEquals("0.0.0", candidate.identity().versionText());
        assertTrue(candidate.identity().legacyIdentity());

        Path missing = temp.resolve("missing");
        Files.createDirectories(missing);
        assertThrows(ContentPackException.class,
                () -> ContentPackLoadPlan.probe(missing, PackIdentity.Source.CONFIG_PACK, null));
        assertThrows(ContentPackException.class,
                () -> ContentPackLoadPlan.contentDigest(missing));
    }

    private static Path writePack(Path dir, String packId, String version, String substances)
            throws IOException
    {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("content_pack.json"),
                "{\"schema_version\":4,\"pack_id\":\"" + packId + "\",\"version\":\"" + version
                        + "\",\"content\":{\"substances\":[\"substances.json\"]}}",
                StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("substances.json"), substances, StandardCharsets.UTF_8);
        return dir;
    }
}
