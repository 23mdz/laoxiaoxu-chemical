package com.chemical.api;

/**
 * Version of the public extension API.
 *
 * <h2>Stable surface</h2>
 * The stable API surface is:
 * <ul>
 *   <li>every public type in {@code com.chemical.api};</li>
 *   <li>the nested public types of the pure-Java core contracts whose name ends
 *       in {@code Api}: {@code com.chemical.core.species.SpeciesApi},
 *       {@code com.chemical.core.stream.StreamApi},
 *       {@code com.chemical.core.flowsheet.FlowsheetApi} (and future
 *       {@code com.chemical.core.*.*Api} types).</li>
 * </ul>
 * Everything else in {@code com.chemical.core} is an implementation detail:
 * the {@code impl} packages, unit operations, thermo implementations and data
 * adapters may change in any release without notice.
 *
 * <h2>Compatibility policy</h2>
 * <ul>
 *   <li><b>MAJOR</b> - a breaking change: a public type or member is removed,
 *       renamed, its signature changes, or its documented behaviour changes
 *       incompatibly. Only a MAJOR bump permits such a change.</li>
 *   <li><b>MINOR</b> - additive change: new public types, methods, fields or
 *       default methods. Existing public members are only added to, never
 *       changed or removed. Deprecated members stay at least one MINOR release
 *       before they may be removed in the next MAJOR release.</li>
 *   <li><b>PATCH</b> - documentation, diagnostics and bug fixes without a
 *       public signature or intentional behaviour change.</li>
 * </ul>
 * Implementations of the SPI types must not assume the three numbers are
 * monotonic between nightlies; version gating belongs to
 * {@link #requireCompatible(String)} and
 * {@link SemVer#isCompatibleWith(SemVer)}, which compare the full version
 * inside one MAJOR line.
 *
 * <h2>Deprecation policy</h2>
 * <ul>
 *   <li>A deprecated public member carries {@code @Deprecated(since = "1.x",
 *       forRemoval = true)} and a Javadoc {@code @deprecated} tag that names
 *       the replacement.</li>
 *   <li>It stays functional for at least
 *       {@link #DEPRECATION_GRACE_MINOR_RELEASES} MINOR release before removal,
 *       and can only be removed in the next MAJOR release.</li>
 *   <li>A warning-only deprecation ({@code forRemoval = false}) is not a
 *       removal promise; the member stays supported.</li>
 *   <li>Deprecation never changes the documented behaviour of an existing
 *       member. Behaviour changes require the new member plus a MAJOR bump.</li>
 * </ul>
 *
 * <h2>Runtime checks</h2>
 * A mod compiled against a required API version calls
 * {@link #requireCompatible(String)} once during initialization; the check
 * accepts the same MAJOR line at or above the required version and rejects a
 * newer MAJOR or a missing MINOR with {@link ApiContractException} code
 * {@code UNSUPPORTED_API_VERSION}. The comparison rule lives in
 * {@link SemVer#isCompatibleWith(SemVer)}: {@code running >= required} inside
 * one MAJOR line. Schema versions are a separate track, see
 * {@link SchemaVersion}.</p>
 *
 * <h2>Independent content-pack and save schemas</h2>
 * Content-pack manifests and saved block-entity data evolve on their own
 * tracks and are deliberately <em>not</em> derived from this version:
 * the manifest format version is
 * {@code com.chemical.content.ContentPackManifest#CURRENT_SCHEMA}, while
 * per-block-entity {@code data_version} values and their forward-only
 * migrations are owned by {@code com.chemical.core.save} (see
 * {@code com.chemical.core.save.SaveMigration} and
 * {@code com.chemical.core.save.SaveData}). Read those constants from their
 * owning classes; never duplicate their numbers here, so bumping a schema or
 * bumping this API version cannot silently invalidate the other.
 *
 * @see ApiExtensions
 * @see DeviceModelProvider
 */
public final class ApiVersion
{
    /** Major version: incompatible API changes only. */
    public static final int MAJOR = 1;

    /** Minor version: backward-compatible additions only. */
    public static final int MINOR = 1;

    /** Patch version: documentation/diagnostic fixes only. */
    public static final int PATCH = 0;

    /** Human-readable version, always {@code MAJOR.MINOR.PATCH}. */
    public static final String VERSION = MAJOR + "." + MINOR + "." + PATCH;

    /**
     * Minimum number of MINOR releases a deprecated public member stays
     * supported before it may be removed in the next MAJOR release.
     */
    public static final int DEPRECATION_GRACE_MINOR_RELEASES = 1;

    private ApiVersion()
    {
    }

    /**
     * Semantic version value used for required-version checks.
     *
     * <p>Comparison is numeric per component. Compatibility is deliberately
     * stricter than "newer is fine": the running and required versions must
     * share the MAJOR line and the running version must be at least the
     * required one, because a required MINOR means the caller uses a member
     * added in that MINOR.</p>
     *
     * @param major incompatible-change number
     * @param minor backward-compatible addition number
     * @param patch documentation/diagnostic fix number
     */
    public record SemVer(int major, int minor, int patch) implements Comparable<SemVer>
    {
        public SemVer
        {
            if (major < 0 || minor < 0 || patch < 0)
                throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                        major + "." + minor + "." + patch, "api_version",
                        "version components must be non-negative",
                        "use MAJOR.MINOR.PATCH such as '1.0.0'");
        }

        /**
         * Parses a strict {@code MAJOR.MINOR.PATCH} string.
         *
         * @throws ApiContractException code {@code INVALID_VERSION} for
         *                              non-numeric, missing, extra or
         *                              zero-prefixed components
         */
        public static SemVer parse(String text)
        {
            if (text == null || !text.matches("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)"))
                throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                        text, "api_version",
                        "version must be MAJOR.MINOR.PATCH with non-negative integers",
                        "use a version such as '1.0.0'");
            String[] parts = text.split("\\.");
            try
            {
                return new SemVer(Integer.parseInt(parts[0]),
                        Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            }
            catch (NumberFormatException error)
            {
                throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                        text, "api_version", "version component is out of range",
                        "use a version such as '1.0.0'");
            }
        }

        /** The version of the API running in this JVM. */
        public static SemVer current()
        {
            return new SemVer(MAJOR, MINOR, PATCH);
        }

        /**
         * True when this running version can satisfy {@code required}:
         * same MAJOR and {@code this >= required}.
         */
        public boolean isCompatibleWith(SemVer required)
        {
            if (required == null)
                throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                        "<null>", "api_version", "required version must not be null",
                        "use a version such as '1.0.0'");
            return major == required.major && compareTo(required) >= 0;
        }

        @Override
        public int compareTo(SemVer other)
        {
            int result = Integer.compare(major, other.major);
            if (result != 0) return result;
            result = Integer.compare(minor, other.minor);
            return result != 0 ? result : Integer.compare(patch, other.patch);
        }

        @Override
        public String toString()
        {
            return major + "." + minor + "." + patch;
        }
    }

    /** The version of the API running in this JVM. */
    public static SemVer current()
    {
        return SemVer.current();
    }

    /** Parses a required {@code MAJOR.MINOR.PATCH} version. */
    public static SemVer parse(String requiredVersion)
    {
        return SemVer.parse(requiredVersion);
    }

    /**
     * True when this build can satisfy {@code requiredVersion}.
     *
     * @throws ApiContractException code {@code INVALID_VERSION} when the text
     *                              is not a semantic version
     */
    public static boolean isCompatible(String requiredVersion)
    {
        return current().isCompatibleWith(SemVer.parse(requiredVersion));
    }

    /**
     * Verifies that this build can satisfy {@code requiredVersion}.
     *
     * @return the running version
     * @throws ApiContractException code {@code UNSUPPORTED_API_VERSION} when
     *                              the MAJOR differs or this build is older
     *                              than the required version
     */
    public static SemVer requireCompatible(String requiredVersion)
    {
        SemVer required = SemVer.parse(requiredVersion);
        SemVer running = current();
        if (!running.isCompatibleWith(required))
            throw new ApiContractException(ApiContractException.Code.UNSUPPORTED_API_VERSION,
                    requiredVersion, "api_version",
                    "this build provides API " + VERSION + " and cannot satisfy required " + required,
                    "require the same major version at or below " + VERSION + ", or upgrade Chemical");
        return running;
    }
}
