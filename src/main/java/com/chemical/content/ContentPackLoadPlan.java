package com.chemical.content;

import com.chemical.api.ApiVersion;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Pure selection plan for pack identities (ADR-001 D5, P1a).
 *
 * <p>Given the candidates that were discovered for one load, this decides
 * which candidate of each {@code pack_id} is activated, without touching any
 * registry or global table:</p>
 * <ol>
 *   <li>higher source priority wins
 *       ({@code CONFIG_ROOT > CONFIG_PACK > MOD_JAR > BASE_OFFICIAL});</li>
 *   <li>at the same priority the higher SemVer wins;</li>
 *   <li>at the same priority and version, identical content digests are
 *       deduplicated to one active candidate;</li>
 *   <li>at the same priority and version, different content digests conflict:
 *       no candidate of that pack id is activated and every candidate is
 *       reported.</li>
 * </ol>
 *
 * <p>Shadowed, duplicate and conflicting candidates are never loaded; they are
 * returned as {@link Outcome} diagnostics. Content id conflicts between
 * <em>different</em> pack ids and rollback on failure belong to the loader
 * transaction (P1b) and are not decided here.</p>
 *
 * <p>P3a: {@link #plan(List, Collection)} first excludes pack ids disabled by the
 * control plane ({@link Outcome#DISABLED}) before any priority/version decision;
 * a disabled pack never blocks startup.</p>
 */
public final class ContentPackLoadPlan
{
    /** Resulting disposition of one candidate. */
    public enum Outcome
    {
        /** Selected for loading. */
        ACTIVE,
        /** A higher source priority or higher version of the same pack id wins. */
        SHADOWED,
        /** Same pack id, source priority, version and content digest as the active candidate. */
        DUPLICATE,
        /** Same pack id, source priority and version but a different content digest. */
        CONFLICT,
        /** The pack id is disabled by the control plane; no candidate is loaded. */
        DISABLED
    }

    /** One discovered pack candidate. */
    public record Candidate(Path directory, PackIdentity identity, String digest,
                            boolean guideDeclared)
    {
        /** Backward-compatible constructor for candidates without manifest metadata. */
        public Candidate(Path directory, PackIdentity identity, String digest)
        {
            this(directory, identity, digest, false);
        }

        public Candidate
        {
            if (directory == null)
                throw new IllegalArgumentException("candidate directory must not be null");
            if (identity == null)
                throw new IllegalArgumentException("candidate identity must not be null");
            if (digest == null || digest.isBlank())
                throw new IllegalArgumentException("candidate content digest must not be blank");
            directory = directory.toAbsolutePath().normalize();
        }
    }

    /** One candidate's disposition and the human-readable reason. */
    public record Resolution(Candidate candidate, Outcome outcome, String reason)
    {
        public Resolution
        {
            if (candidate == null) throw new IllegalArgumentException("candidate must not be null");
            if (outcome == null) throw new IllegalArgumentException("outcome must not be null");
            if (reason == null) reason = "";
        }
    }

    /** Immutable plan result; lists follow deterministic pack-id/priority order. */
    public record Result(List<Resolution> resolutions,
                         List<String> warnings,
                         List<String> errors)
    {
        public Result
        {
            resolutions = resolutions == null ? List.of() : List.copyOf(resolutions);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
            errors = errors == null ? List.of() : List.copyOf(errors);
        }

        /** Selected candidates, in plan order. */
        public List<Candidate> active()
        {
            return resolutions.stream().filter(r -> r.outcome() == Outcome.ACTIVE)
                    .map(Resolution::candidate).toList();
        }

        /** Selected resolutions, in plan order. */
        public List<Resolution> activeResolutions()
        {
            return resolutions.stream().filter(r -> r.outcome() == Outcome.ACTIVE).toList();
        }

        /** Disposition of the candidate at this directory, when present. */
        public Optional<Resolution> resolution(Path directory)
        {
            if (directory == null) return Optional.empty();
            Path normalized = directory.toAbsolutePath().normalize();
            return resolutions.stream()
                    .filter(r -> r.candidate().directory().equals(normalized)).findFirst();
        }

        public boolean hasErrors()
        {
            return !errors.isEmpty();
        }
    }

    private ContentPackLoadPlan()
    {
    }

    /**
     * Selects active candidates for the given candidates. The input is not
     * mutated; the result is deterministic for the same candidate set.
     */
    public static Result plan(List<Candidate> candidates)
    {
        return plan(candidates, Set.of());
    }

    /**
     * Selects active candidates while filtering pack ids disabled by the control
     * plane. A disabled pack id is decided before source priority/version
     * selection: every candidate of that id receives the {@link Outcome#DISABLED}
     * disposition, no candidate is activated, and one bounded warning is
     * reported. No error is raised, so a conflicting/disabled pack cannot block
     * startup.
     */
    public static Result plan(List<Candidate> candidates, Collection<String> disabledPackIds)
    {
        if (candidates == null || candidates.isEmpty())
            return new Result(List.of(), List.of(), List.of());
        Set<String> disabled = new LinkedHashSet<>();
        if (disabledPackIds != null)
            for (String id : disabledPackIds)
                if (id != null && !id.isBlank()) disabled.add(id.trim());
        Map<String, List<Candidate>> groups = new TreeMap<>();
        for (Candidate candidate : candidates)
        {
            if (candidate == null)
                throw new IllegalArgumentException("candidate must not be null");
            groups.computeIfAbsent(candidate.identity().packId(), key -> new ArrayList<>())
                    .add(candidate);
        }
        List<Resolution> resolutions = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (Map.Entry<String, List<Candidate>> group : groups.entrySet())
        {
            List<Candidate> sorted = new ArrayList<>(group.getValue());
            sorted.sort(ORDER);
            if (disabled.contains(group.getKey()))
            {
                for (Candidate candidate : sorted)
                    resolutions.add(new Resolution(candidate, Outcome.DISABLED,
                            "disabled by config/chemical/content_packs.json control plane"));
                warnings.add("pack_id '" + group.getKey()
                        + "' is disabled by config/chemical/content_packs.json; "
                        + sorted.size() + " candidate(s) not loaded");
                continue;
            }
            int topPriority = sorted.get(0).identity().source().priority();
            List<Candidate> priorityGroup = new ArrayList<>();
            for (Candidate candidate : sorted)
                if (candidate.identity().source().priority() == topPriority)
                    priorityGroup.add(candidate);
            ApiVersion.SemVer topVersion = priorityGroup.get(0).identity().version();
            List<Candidate> top = new ArrayList<>();
            for (Candidate candidate : priorityGroup)
                if (candidate.identity().version().compareTo(topVersion) == 0)
                    top.add(candidate);
            Set<String> digests = new LinkedHashSet<>();
            for (Candidate candidate : top) digests.add(candidate.digest());
            Candidate active = null;
            if (top.size() == 1)
            {
                active = top.get(0);
                resolutions.add(new Resolution(active, Outcome.ACTIVE,
                        "selected: highest source priority and version"));
            }
            else if (digests.size() == 1)
            {
                active = top.get(0);
                resolutions.add(new Resolution(active, Outcome.ACTIVE,
                        "selected: duplicate candidates have identical content digests"));
                for (int i = 1; i < top.size(); i++)
                {
                    Candidate duplicate = top.get(i);
                    resolutions.add(new Resolution(duplicate, Outcome.DUPLICATE,
                            "duplicate of " + label(active)
                                    + ": same pack_id, source priority, version and content digest"));
                    warnings.add("pack_id '" + group.getKey() + "': ignoring duplicate candidate "
                            + label(duplicate) + " (identical content to " + label(active) + ")");
                }
            }
            else
            {
                StringBuilder labels = new StringBuilder();
                for (Candidate candidate : top)
                {
                    if (labels.length() > 0) labels.append(", ");
                    labels.append(label(candidate)).append(" digest=").append(candidate.digest());
                    resolutions.add(new Resolution(candidate, Outcome.CONFLICT,
                            "conflict: same pack_id, source priority and version but a different"
                                    + " content digest; no candidate is activated"));
                }
                errors.add("pack_id '" + group.getKey() + "' version '" + topVersion
                        + "': conflicting candidates from the same source priority have different"
                        + " content digests: " + labels + "; no candidate is activated");
            }
            for (Candidate candidate : sorted)
            {
                if (top.contains(candidate)) continue;
                String reason;
                if (active == null)
                {
                    reason = "not activated: the higher-priority candidate group has conflicting"
                            + " content digests";
                }
                else if (candidate.identity().source().priority() < topPriority)
                {
                    reason = "shadowed by " + label(active) + " (higher source priority)";
                }
                else
                {
                    reason = "shadowed by " + label(active)
                            + " (higher version at the same source priority)";
                }
                resolutions.add(new Resolution(candidate, Outcome.SHADOWED, reason));
                warnings.add("pack_id '" + group.getKey() + "': candidate " + label(candidate)
                        + " is not activated: " + reason);
            }
        }
        return new Result(resolutions, warnings, errors);
    }

    /**
     * Reads one pack directory and builds its candidate: resolved identity plus
     * the deterministic content digest over the raw manifest bytes and every
     * declared payload file.
     *
     * @throws ContentPackException when the manifest is missing/invalid, the
     *         schema is newer than supported, or a declared payload file is
     *         missing/unreadable/too large
     */
    public static Candidate probe(Path directory, PackIdentity.Source source, String sourceName)
    {
        if (directory == null)
            throw new ContentPackException(List.of("content pack directory is required"));
        Path base = realDirectory(directory);
        ManifestData data = readManifest(base);
        if (!data.manifest().isSupported())
            throw new ContentPackException(List.of("content pack schema "
                    + data.manifest().schemaVersion() + " is newer than supported schema "
                    + ContentPackManifest.CURRENT_SCHEMA));
        String name = sourceName == null || sourceName.isBlank()
                ? basename(base) : sourceName;
        PackIdentity.Source resolvedSource =
                source == null ? PackIdentity.Source.CONFIG_PACK : source;
        PackIdentity identity;
        try
        {
            identity = PackIdentity.resolve(data.manifest(), resolvedSource, name);
        }
        catch (IllegalArgumentException e)
        {
            throw new ContentPackException(List.of("content_pack.json: " + message(e)));
        }
        return new Candidate(base, identity, digest(base, data),
                data.manifest().content().containsKey(ContentPackManifest.GUIDES));
    }

    /**
     * Deterministic content digest of one pack directory: SHA-256 over the raw
     * manifest bytes followed by each declared payload path and its bytes, in
     * declaration order.
     *
     * @throws ContentPackException when the manifest/payload cannot be read
     */
    public static String contentDigest(Path directory)
    {
        if (directory == null)
            throw new ContentPackException(List.of("content pack directory is required"));
        Path base = realDirectory(directory);
        return digest(base, readManifest(base));
    }

    private static String digest(Path base, ManifestData data)
    {
        try
        {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            update(hash, data.bytes());
            for (String kind : ContentPackManifest.CONTENT_KINDS)
            {
                for (String declared : data.manifest().contentPaths(kind))
                {
                    Path file = base.resolve(declared).normalize();
                    if (!file.startsWith(base))
                        throw new ContentPackException(List.of("content path escapes the pack"
                                + " directory: " + declared));
                    Path real;
                    try
                    {
                        real = file.toRealPath();
                    }
                    catch (IOException e)
                    {
                        throw new ContentPackException(List.of("declared content file not found: "
                                + declared));
                    }
                    if (!real.startsWith(base))
                        throw new ContentPackException(List.of("content path escapes the pack"
                                + " directory: " + declared));
                    update(hash, declared.getBytes(StandardCharsets.UTF_8));
                    update(hash, readBounded(real, declared));
                }
            }
            StringBuilder hex = new StringBuilder(64);
            for (byte value : hash.digest())
            {
                hex.append(Character.forDigit((value >> 4) & 0xF, 16));
                hex.append(Character.forDigit(value & 0xF, 16));
            }
            return hex.toString();
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static ManifestData readManifest(Path base)
    {
        Path manifestFile = base.resolve("content_pack.json");
        if (!Files.isRegularFile(manifestFile))
            throw new ContentPackException(List.of("missing content_pack.json in " + base));
        byte[] bytes = readBounded(manifestFile, "content_pack.json");
        ContentPackManifest manifest;
        try
        {
            JsonElement root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            if (root == null || !root.isJsonObject())
                throw new IllegalArgumentException("manifest must be a JSON object");
            manifest = ContentPackManifest.parse(root.getAsJsonObject());
        }
        catch (RuntimeException e)
        {
            throw new ContentPackException(List.of("content_pack.json: " + message(e)));
        }
        return new ManifestData(manifest, bytes);
    }

    private static byte[] readBounded(Path file, String label)
    {
        try
        {
            if (Files.size(file) > ContentPack.MAX_FILE_BYTES)
                throw new ContentPackException(List.of(label + " is larger than "
                        + ContentPack.MAX_FILE_BYTES + " bytes"));
            return Files.readAllBytes(file);
        }
        catch (IOException e)
        {
            throw new ContentPackException(List.of("cannot read " + label + ": " + message(e)));
        }
    }

    private static Path realDirectory(Path directory)
    {
        try
        {
            Path base = directory.toRealPath();
            if (!Files.isDirectory(base))
                throw new ContentPackException(List.of("content pack path is not a directory: " + base));
            return base;
        }
        catch (IOException e)
        {
            throw new ContentPackException(List.of("content pack directory not found: " + directory));
        }
    }

    private static void update(MessageDigest hash, byte[] bytes)
    {
        hash.update((byte) (bytes.length >>> 24));
        hash.update((byte) (bytes.length >>> 16));
        hash.update((byte) (bytes.length >>> 8));
        hash.update((byte) bytes.length);
        hash.update(bytes);
    }

    private static String label(Candidate candidate)
    {
        return candidate.identity().packId() + "@" + candidate.identity().versionText()
                + " [" + candidate.identity().source() + " " + candidate.directory() + "]";
    }

    private static String basename(Path path)
    {
        Path name = path.getFileName();
        return name == null ? path.toString() : name.toString();
    }

    private static String message(Throwable throwable)
    {
        String message = throwable == null ? null : throwable.getMessage();
        return message == null || message.isBlank()
                ? (throwable == null ? "unknown error" : throwable.getClass().getSimpleName())
                : message;
    }

    private static final Comparator<Candidate> ORDER = Comparator
            .comparingInt((Candidate candidate) -> candidate.identity().source().priority())
            .reversed()
            .thenComparing(candidate -> candidate.identity().version(),
                    Comparator.<ApiVersion.SemVer>reverseOrder())
            .thenComparing(candidate -> candidate.directory().toString())
            .thenComparing(Candidate::digest);

    private record ManifestData(ContentPackManifest manifest, byte[] bytes)
    {
    }
}
