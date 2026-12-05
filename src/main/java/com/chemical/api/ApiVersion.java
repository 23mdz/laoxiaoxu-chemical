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
 * monotonic between nightlies; compare {@link #MAJOR} for compatibility and
 * treat {@link #MINOR}/{@link #PATCH} as informational.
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
    public static final int MINOR = 0;

    /** Patch version: documentation/diagnostic fixes only. */
    public static final int PATCH = 0;

    /** Human-readable version, always {@code MAJOR.MINOR.PATCH}. */
    public static final String VERSION = MAJOR + "." + MINOR + "." + PATCH;

    private ApiVersion()
    {
    }
}
