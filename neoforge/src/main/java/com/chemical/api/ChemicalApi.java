package com.chemical.api;

/**
 * Entry point of the V17 public API (contract version {@link ApiVersion#VERSION}).
 *
 * <p>The facade is deliberately small and Minecraft-free so it can be used
 * from a mod initializer, a pure-Java unit test or a headless tool. It exposes
 * the three owned registries and the existing extension report:</p>
 * <ul>
 *   <li>{@link #substances()} - B-type ownership of substance ids
 *       ({@link SubstanceOwnership});</li>
 *   <li>{@link #devices()} - device types with ports, capabilities and tick
 *       callbacks ({@link DeviceSpi});</li>
 *   <li>{@link #solvers()} - flowsheet solvers with capabilities, versions and
 *       one default ({@link SolverSpi});</li>
 *   <li>{@link #extensions()} - the snapshot/failure report of
 *       {@link ApiExtensions} (device <em>models</em> and property
 *       providers, which keep their own registry).</li>
 * </ul>
 *
 * <h2>Lifecycle</h2>
 * The facade initializes its shared registries when the class is first used
 * and pre-registers the 208 shipped substances as {@code chemical}-owned
 * definitions plus the built-in default solver {@code chemical:sequential}.
 * {@link #reset()} clears the three registries and restores exactly that
 * built-in state; it is intended for tests, reloads and "disable add-ons"
 * mode. It does not touch {@link ApiExtensions}; call
 * {@link ApiExtensions#reset()} or {@link ApiExtensions#reload()} separately
 * when the classpath extension registry must be rescanned.
 *
 * <h2>Scope of API v1 (decided for V17/V17.1)</h2>
 * <ul>
 *   <li><b>Devices are not blocks.</b> {@link DeviceSpi} describes a device
 *       <em>type</em> and its flowsheet behaviour; it does not create blocks,
 *       block entities, menus, screens, NBT or world ticks, and Chemical does
 *       not bind those things for add-ons in v1. A third-party device that
 *       needs a block or a real world tick supplies its own Forge adapter and
 *       calls {@link DeviceSpi#tick} itself.</li>
 *   <li><b>No research API.</b> Research, progression and knowledge trees are
 *       not part of the v1 public API; an add-on defines and stores its own
 *       research data instead of extending a Chemical research registry.</li>
 *   <li><b>The default solver is not replaceable in v1.</b>
 *       {@code chemical:sequential} stays the pre-registered default; add-ons
 *       may register additional {@link SolverSpi} implementations and select
 *       them explicitly by id or capabilities, but they cannot replace or
 *       unregister the built-in default.</li>
 *   <li><b>Built-in ownership is reserved.</b> The {@code chemical} namespace
 *       is owned by the base mod; see {@link SubstanceOwnership}.</li>
 * </ul>
 * <p>These decisions are recorded here (and in the Javadoc of
 * {@link DeviceSpi}, {@link SolverSpi} and the package documentation) so
 * later documentation can cite the code-level statement.</p>
 *
 * <p>Version checks for a mod's {@code mods.toml} or initializer are done with
 * {@link #requireVersion(String)} (or
 * {@link ApiVersion#requireCompatible(String)}); schema checks use
 * {@link SchemaVersion}.</p>
 *
 * <h2>Example</h2>
 * <pre>{@code
 * ApiVersion.requireCompatible("1.0.0");
 * ChemicalApi.substances().register(SubstanceOwnership.Definition.of(
 *         "examplepack:demo_coolant", "examplepack",
 *         Map.of("formula", "C3H8O2", "state", "liquid")));
 * ChemicalApi.devices().register(new DeviceSpi.Descriptor(
 *         "examplepack:demo_heater", "examplepack",
 *         List.of(new PortSpec("in", PortType.LIQUID, PortDirection.IN, 100.0, false)),
 *         Set.of("tick", "heater")));
 * SolverSpi solver = ChemicalApi.solvers().defaultSolver().orElseThrow();
 * SolveReport report = solver.solve(compiledFlowsheet, 0.05);
 * }</pre>
 *
 * @see ApiVersion
 * @see SchemaVersion
 * @see SubstanceOwnership
 * @see DeviceSpi
 * @see SolverSpi
 * @see ApiExtensions
 */
public final class ChemicalApi
{
    /** Owner namespace of the base mod's built-in content and default solver. */
    public static final String OWNER = "chemical";
    /** Number of shipped built-in substances pre-registered as {@code chemical:<id>}. */
    public static final int BUILTIN_SUBSTANCE_COUNT = BuiltinSubstances.COUNT;

    private static final Object LOCK = new Object();
    private static final SubstanceOwnership.Registry SUBSTANCES = new SubstanceOwnership.Registry();
    private static final DeviceSpi.Registry DEVICES = new DeviceSpi.Registry();
    private static final SolverSpi.Registry SOLVERS = new SolverSpi.Registry();

    static
    {
        reset();
    }

    private ChemicalApi()
    {
    }

    /** Version of the API running in this JVM. */
    public static ApiVersion.SemVer version()
    {
        return ApiVersion.current();
    }

    /** Human-readable API version, always {@code MAJOR.MINOR.PATCH}. */
    public static String versionString()
    {
        return ApiVersion.VERSION;
    }

    /**
     * Verifies that this build satisfies {@code requiredVersion}; use it from
     * a mod initializer.
     *
     * @throws ApiContractException {@code UNSUPPORTED_API_VERSION} or
     *                              {@code INVALID_VERSION}
     */
    public static ApiVersion.SemVer requireVersion(String requiredVersion)
    {
        return ApiVersion.requireCompatible(requiredVersion);
    }

    /** Shared substance-ownership registry. */
    public static SubstanceOwnership.Registry substances()
    {
        return SUBSTANCES;
    }

    /** Shared device-type registry. */
    public static DeviceSpi.Registry devices()
    {
        return DEVICES;
    }

    /** Shared solver registry; starts with {@code chemical:sequential}. */
    public static SolverSpi.Registry solvers()
    {
        return SOLVERS;
    }

    /** Current extension report (device models and property providers). */
    public static ExtensionReport extensions()
    {
        return ApiExtensions.report();
    }

    /**
     * Clears substance, device and solver registrations and restores the
     * built-in state: the 208 {@code chemical}-owned substance definitions and
     * the built-in default solver. Does not change {@link ApiExtensions}.
     */
    public static void reset()
    {
        synchronized (LOCK)
        {
            SUBSTANCES.clear();
            for (SubstanceOwnership.Definition definition : BuiltinSubstances.definitions())
                SUBSTANCES.registerBuiltin(definition);
            DEVICES.clear();
            SOLVERS.clear();
            SOLVERS.register(new SolverSpi.BuiltinSequential());
        }
    }
}
