package com.chemical.api;

import java.util.List;
import java.util.Locale;

/**
 * Schema-version contract of the V17 API (task 17-05).
 *
 * <p>Chemical has two independent version tracks:</p>
 * <ul>
 *   <li>the public Java API, owned by {@link ApiVersion};</li>
 *   <li>the legacy content-pack manifest, whose integer
 *       {@code schema_version} is owned by
 *       {@code com.chemical.content.ContentPackManifest#CURRENT_SCHEMA}.</li>
 * </ul>
 *
 * <p>This class maps the existing integer content-pack schemas onto the V17
 * schema line without duplicating the current number: legacy schema
 * {@code n} (1..{@link #CONTENT_PACK_MAX}) becomes version
 * {@code 1.(n-1).0} of kind {@code CONTENT_PACK}. Every shipped schema
 * therefore shares major 1 ("schema v1") while history stays distinguishable:
 * schema 1 = 1.0.0, schema 2 = 1.1.0, schema 3 = 1.2.0, schema 4 = 1.3.0.
 * Unknown, zero, negative and future integers are rejected with code
 * {@code UNSUPPORTED_SCHEMA} instead of being reinterpreted.</p>
 *
 * <p>Migration is transparent at load time:
 * {@code com.chemical.content.ContentPackManifest} still
 * parses schema 1, 2, 3 and 4 with their original meaning, so no manifest rewrite
 * is required. {@link #migrationPlan(int)} returns the ordered semantic steps
 * between the schemas for diagnostics and developer documentation; it does not
 * mutate any file. Applying the legacy 2→3 additions is additive and optional
 * (a schema 3 manifest may still carry only schema 2 kinds). Future schema
 * versions are never silently clamped; loading them is rejected.</p>
 *
 * <h2>Compatibility rule</h2>
 * A version is compatible with a required version when both have the same
 * {@link Kind}, the same MAJOR and the running version is at least the required
 * one ({@link Version#isCompatibleWith(Version)}). This mirrors
 * {@link ApiVersion.SemVer#isCompatibleWith(ApiVersion.SemVer)} for the API
 * track.
 */
public final class SchemaVersion
{
    /** Which version track a {@link Version} belongs to. */
    public enum Kind
    {
        /** Public Java API and extension SPI. */
        API,
        /** Legacy integer content-pack manifest schema, normalized to major 1. */
        CONTENT_PACK
    }

    /** Lowest legacy content-pack schema accepted. */
    public static final int CONTENT_PACK_MIN = 1;

    /**
     * Highest legacy content-pack schema accepted. This mirrors
     * {@code com.chemical.content.ContentPackManifest#CURRENT_SCHEMA}; the
     * public API package deliberately imports only JDK and core {@code *Api}
     * types, and {@code SchemaVersionTest} asserts the two constants stay
     * equal (the content layer owns the number).
     */
    public static final int CONTENT_PACK_MAX = 4;

    private SchemaVersion()
    {
    }

    /**
     * One schema version on one track.
     *
     * @param kind  API or CONTENT_PACK
     * @param major incompatible-change number
     * @param minor additive-change number
     * @param patch fix number
     */
    public record Version(Kind kind, int major, int minor, int patch) implements Comparable<Version>
    {
        public Version
        {
            if (kind == null)
                throw new ApiContractException(ApiContractException.Code.UNSUPPORTED_SCHEMA,
                        "<null>", "schema.kind", "schema kind must not be null",
                        "use API or CONTENT_PACK");
            if (major < 0 || minor < 0 || patch < 0)
                throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                        major + "." + minor + "." + patch, "schema.version",
                        "version components must be non-negative",
                        "use MAJOR.MINOR.PATCH such as '1.2.0'");
        }

        /**
         * True when this running schema can read {@code required}: same kind,
         * same MAJOR and {@code this >= required}.
         */
        public boolean isCompatibleWith(Version required)
        {
            if (required == null)
                throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                        "<null>", "schema.version", "required schema must not be null",
                        "use a schema version such as 1.2.0");
            return kind == required.kind && major == required.major && compareTo(required) >= 0;
        }

        /** Semantic form without the kind, for example {@code 1.2.0}. */
        public String semver()
        {
            return major + "." + minor + "." + patch;
        }

        @Override
        public int compareTo(Version other)
        {
            int result = Integer.compare(major, other.major);
            if (result != 0) return result;
            result = Integer.compare(minor, other.minor);
            return result != 0 ? result : Integer.compare(patch, other.patch);
        }

        @Override
        public String toString()
        {
            return kind.name().toLowerCase(Locale.ROOT) + " " + semver();
        }
    }

    /**
     * Ordered semantic upgrade steps between two content-pack schemas.
     *
     * @param from  normalized source version
     * @param to    normalized target version (the current schema)
     * @param steps human-readable steps required to adopt the target features;
     *              empty when the source is already current
     */
    public record Migration(Version from, Version to, List<String> steps)
    {
        public Migration
        {
            if (from == null || to == null)
                throw new ApiContractException(ApiContractException.Code.UNSUPPORTED_SCHEMA,
                        "<null>", "migration", "from/to must not be null",
                        "use migrationPlan(legacySchema)");
            steps = List.copyOf(steps == null ? List.of() : steps);
        }

        /** True when the source is older than the target. */
        public boolean changesVersion()
        {
            return !from.equals(to);
        }
    }

    /**
     * Normalizes a legacy content-pack schema integer to the V17 schema line.
     *
     * @param legacySchema integer from {@code content_pack.json}
     * @return {@code CONTENT_PACK 1.(legacySchema-1).0}
     * @throws ApiContractException code {@code UNSUPPORTED_SCHEMA} for values
     *                              outside {@link #CONTENT_PACK_MIN}..
     *                              {@link #CONTENT_PACK_MAX}
     */
    public static Version contentPack(int legacySchema)
    {
        if (!isKnownContentPackSchema(legacySchema))
            throw new ApiContractException(ApiContractException.Code.UNSUPPORTED_SCHEMA,
                    "content-pack schema " + legacySchema, "schema_version",
                    "supported content-pack schemas are " + CONTENT_PACK_MIN + ".."
                            + CONTENT_PACK_MAX + " (current " + CONTENT_PACK_MAX + ")",
                    "use schema_version between " + CONTENT_PACK_MIN + " and " + CONTENT_PACK_MAX
                            + "; a pack with a newer schema needs a newer Chemical");
        return new Version(Kind.CONTENT_PACK, 1, legacySchema - 1, 0);
    }

    /** Normalized version of the newest content-pack schema. */
    public static Version contentPackCurrent()
    {
        return contentPack(CONTENT_PACK_MAX);
    }

    /** True when {@code legacySchema} is one of the shipped integer schemas. */
    public static boolean isKnownContentPackSchema(int legacySchema)
    {
        return legacySchema >= CONTENT_PACK_MIN && legacySchema <= CONTENT_PACK_MAX;
    }

    /** The current public API version on the schema track. */
    public static Version api()
    {
        return new Version(Kind.API, ApiVersion.MAJOR, ApiVersion.MINOR, ApiVersion.PATCH);
    }

    /**
     * Semantic upgrade steps from a legacy content-pack schema to the current
     * schema. Unknown/future schemas are rejected exactly like
     * {@link #contentPack(int)}.
     *
     * @param legacySchema integer from {@code content_pack.json}
     * @return from/to versions and the ordered steps; empty steps when current
     */
    public static Migration migrationPlan(int legacySchema)
    {
        Version from = contentPack(legacySchema);
        Version to = contentPackCurrent();
        List<String> steps = switch (legacySchema)
        {
            case 1 -> List.of(
                    "schema 1: deletion-only manifest ({disabled, removed}); no content section",
                    "schema 2: optional content section adds substances, functional_groups, reaction_templates, reactions, routes",
                    "schema 3: optional schema-3 kinds add ionic_reactions, electrolytes, equilibria, sandbox_templates, chains",
                    "schema 4: optional guides kind adds read-only player guides (translation keys only)");
            case 2 -> List.of(
                    "schema 2: those kinds are read as before",
                    "schema 3: optional schema-3 kinds add ionic_reactions, electrolytes, equilibria, sandbox_templates, chains",
                    "schema 4: optional guides kind adds read-only player guides (translation keys only)");
            case 3 -> List.of(
                    "schema 3: those kinds are read as before",
                    "schema 4: optional guides kind adds read-only player guides (translation keys only)");
            case 4 -> List.of();
            default -> List.of();
        };
        return new Migration(from, to, steps);
    }
}
