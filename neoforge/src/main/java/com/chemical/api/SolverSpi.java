package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.FlowSolver;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Service provider interface for a flowsheet solver (task 17-02): owned id,
 * declared capabilities, implementation version and the default flag, plus
 * the {@link FlowSolver#solve(Flowsheet, double)} operation.
 *
 * <p>{@code SolverSpi} extends the existing stable
 * {@link com.chemical.core.flowsheet.FlowsheetApi.FlowSolver} contract, so a
 * registered solver can be handed directly to a flowsheet. All failures must
 * come back as a {@link SolveReport} (the flow solver contract); the API never
 * throws raw exceptions for device/topology/numerical problems.</p>
 *
 * <h2>Ownership and defaults</h2>
 * <ul>
 *   <li>{@link #id()} is a {@link NamespacedId} and {@link #owner()} must equal
 *       its namespace; duplicate ids fail with {@code DUPLICATE_ID} and never
 *       overwrite. Only the owner may unregister through
 *       {@link Registry#unregister}.</li>
 *   <li>{@link #version()} is the solver implementation's own semantic
 *       version, independent of {@link ApiVersion}; it must parse as
 *       {@code MAJOR.MINOR.PATCH} (default {@code 1.0.0}).</li>
 *   <li>{@link #capabilities()} is a set of lower-case labels such as
 *       {@code sequential}, {@code modular} or {@code stiff}; default empty.
 *       They describe supported problem classes and are not a guarantee that
 *       every flowsheet converges.</li>
 *   <li>{@link #isDefault()} marks the solver chosen when no capability is
 *       requested. A registry allows at most one default; registering a
 *       second fails with {@code DUPLICATE_DEFAULT}.</li>
 * </ul>
 *
 * <p>{@link BuiltinSequential} is the shipped default implementation: it
 * adapts the existing sequential-modular solver and is pre-registered as
 * {@code chemical:sequential} by {@link ChemicalApi}. A third-party solver
 * registers under its own namespace and may be selected explicitly by id or
 * by its capabilities.</p>
 *
 * <h2>Scope of API v1: the default solver is not replaceable</h2>
 * <p>{@code chemical:sequential} remains the default for v1. Add-ons may
 * register additional solvers and select them explicitly by id or
 * capabilities, but they cannot unregister it (only owner {@code chemical}
 * may) and cannot make a third-party solver the default in v1. {@link
 * ChemicalApi#reset()} always restores the built-in default. Research and
 * progression are likewise not a v1 extension point; an add-on owns its
 * research data. See {@link ChemicalApi} for the complete V17/V17.1 scope
 * statement.</p>
 *
 * @see ChemicalApi
 */
public interface SolverSpi extends FlowSolver
{
    /** Id of the shipped default sequential solver. */
    String BUILTIN_SEQUENTIAL_ID = "chemical:sequential";
    /** Capability label of a sequential-modular solver. */
    String CAPABILITY_SEQUENTIAL = "sequential";
    /** Capability label of a modular flowsheet solver. */
    String CAPABILITY_MODULAR = "modular";
    /** Capability label of the default selection. */
    String CAPABILITY_DEFAULT = "default";

    /**
     * Stable solver id in {@code namespace:path} form.
     *
     * @return the id, never {@code null}
     */
    String id();

    /**
     * Mod id that owns the id's namespace.
     *
     * @return owner mod id, never {@code null}
     */
    String owner();

    /**
     * Solver implementation version.
     *
     * @return semantic version, never {@code null}; defaults to {@code 1.0.0}
     */
    default String version()
    {
        return "1.0.0";
    }

    /**
     * Declared capability labels.
     *
     * @return immutable set; defaults to empty
     */
    default Set<String> capabilities()
    {
        return Set.of();
    }

    /**
     * True for the solver chosen when no capability is requested.
     *
     * @return default flag; defaults to {@code false}
     */
    default boolean isDefault()
    {
        return false;
    }

    /**
     * Shipped default solver: adapts the sequential-modular flowsheet solver.
     *
     * <p>It is registered by {@link ChemicalApi} as
     * {@link #BUILTIN_SEQUENTIAL_ID} with capabilities
     * {@code sequential}, {@code modular} and {@code default}. The instance is
     * stateless from the API's point of view; the wrapped
     * {@code SequentialSolver} keeps warm-start state per flowsheet, as
     * documented by that class.</p>
     *
     * <p>The bundled implementation is located at runtime by class name so the
     * public API package keeps its compile-time rule of importing only the JDK
     * and core {@code *Api} contracts. A missing implementation class fails
     * with an {@link IllegalStateException} when this solver is constructed,
     * not silently with a fake report.</p>
     */
    final class BuiltinSequential implements SolverSpi
    {
        private static final String SOLVER_CLASS =
                "com.chemical.core.flowsheet.impl.SequentialSolver";
        private final FlowSolver delegate;

        public BuiltinSequential()
        {
            this.delegate = loadDelegate();
        }

        @Override
        public String id()
        {
            return BUILTIN_SEQUENTIAL_ID;
        }

        @Override
        public String owner()
        {
            return "chemical";
        }

        @Override
        public Set<String> capabilities()
        {
            return Set.of(CAPABILITY_SEQUENTIAL, CAPABILITY_MODULAR, CAPABILITY_DEFAULT);
        }

        @Override
        public boolean isDefault()
        {
            return true;
        }

        @Override
        public SolveReport solve(Flowsheet flowsheet, double dtSeconds)
        {
            return delegate.solve(flowsheet, dtSeconds);
        }

        private static FlowSolver loadDelegate()
        {
            try
            {
                Class<?> type = Class.forName(SOLVER_CLASS);
                Object instance = type.getConstructor().newInstance();
                if (instance instanceof FlowSolver solver) return solver;
                throw new IllegalStateException(SOLVER_CLASS + " does not implement FlowSolver");
            }
            catch (ReflectiveOperationException error)
            {
                throw new IllegalStateException("default flowsheet solver " + SOLVER_CLASS
                        + " is not available on the classpath", error);
            }
        }
    }

    /**
     * Registration table for solvers.
     *
     * <p>Registrations are owned, duplicate-checked and validated. At most one
     * default exists. All methods are safe for concurrent use and return
     * immutable snapshots.</p>
     */
    final class Registry
    {
        private final Map<NamespacedId, SolverSpi> solvers = new LinkedHashMap<>();

        /**
         * Registers one solver.
         *
         * @return the same instance
         * @throws ApiContractException {@code INVALID_OWNER} for a mismatched
         *                              owner, {@code DUPLICATE_ID} for an
         *                              existing id, {@code DUPLICATE_DEFAULT}
         *                              for a second default, and
         *                              {@code INVALID_VERSION} /
         *                              {@code INVALID_DEFINITION} for an
         *                              invalid version/capability
         */
        public synchronized SolverSpi register(SolverSpi solver)
        {
            if (solver == null)
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        "<null>", "solver", "solver must not be null",
                        "pass a SolverSpi implementation");
            NamespacedId id = ApiChecks.requireOwnedId(solver.id(), solver.owner(), "solver");
            try
            {
                ApiVersion.SemVer.parse(solver.version());
            }
            catch (ApiContractException error)
            {
                throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                        id.toString(), "solver.version",
                        "version must be MAJOR.MINOR.PATCH: " + error.reason(),
                        "return a semantic version such as '1.0.0'");
            }
            ApiChecks.copyCapabilities(solver.capabilities(), "solver.capabilities");
            SolverSpi existing = solvers.get(id);
            if (existing != null)
                throw new ApiContractException(ApiContractException.Code.DUPLICATE_ID,
                        id.toString(), "solver.id",
                        "already registered by owner '" + existing.owner()
                                + "'; registrations never overwrite",
                        "choose a new id or reuse the registered solver");
            if (solver.isDefault())
                for (SolverSpi registered : solvers.values())
                    if (registered.isDefault())
                        throw new ApiContractException(ApiContractException.Code.DUPLICATE_DEFAULT,
                                id.toString(), "solver.default",
                                "a default solver is already registered ('" + registered.id() + "')",
                                "register as a non-default solver, or unregister the current default first");
            solvers.put(id, solver);
            return solver;
        }

        /**
         * Removes one solver. Only the owning namespace may unregister.
         *
         * @throws ApiContractException {@code UNKNOWN_ID} when absent,
         *                              {@code NOT_OWNED} for another requester
         */
        public synchronized SolverSpi unregister(NamespacedId id, String requester)
        {
            SolverSpi existing = require(id);
            if (requester == null || !existing.owner().equals(requester))
                throw new ApiContractException(ApiContractException.Code.NOT_OWNED,
                        id.toString(), "requester",
                        "solver is owned by '" + existing.owner() + "' and '" + requester
                                + "' may not remove it",
                        "only '" + existing.owner() + "' may unregister it");
            solvers.remove(id);
            return existing;
        }

        /** Registered solver by id, or empty when unknown. */
        public synchronized Optional<SolverSpi> find(NamespacedId id)
        {
            return Optional.ofNullable(id == null ? null : solvers.get(id));
        }

        /**
         * Registered solver by id.
         *
         * @throws ApiContractException {@code UNKNOWN_ID} when absent
         */
        public synchronized SolverSpi require(NamespacedId id)
        {
            SolverSpi existing = id == null ? null : solvers.get(id);
            if (existing == null)
                throw new ApiContractException(ApiContractException.Code.UNKNOWN_ID,
                        String.valueOf(id), "solver.id", "no solver is registered",
                        "register the solver before selecting it");
            return existing;
        }

        /** The registered default solver, or empty when none is default. */
        public synchronized Optional<SolverSpi> defaultSolver()
        {
            for (SolverSpi solver : solvers.values())
                if (solver.isDefault()) return Optional.of(solver);
            return Optional.empty();
        }

        /**
         * Registered solvers declaring every requested capability, in
         * registration order. An empty request matches every solver.
         */
        public synchronized List<SolverSpi> withCapabilities(Set<String> required)
        {
            Set<String> wanted = required == null ? Set.of() : Set.copyOf(required);
            List<SolverSpi> result = new ArrayList<>();
            for (SolverSpi solver : solvers.values())
                if (solver.capabilities().containsAll(wanted)) result.add(solver);
            return List.copyOf(result);
        }

        /** Registered solvers in registration order; immutable. */
        public synchronized List<SolverSpi> all()
        {
            return List.copyOf(new ArrayList<>(solvers.values()));
        }

        /** Registered ids in registration order; immutable. */
        public synchronized List<NamespacedId> ids()
        {
            return List.copyOf(new LinkedHashSet<>(solvers.keySet()));
        }

        /** Number of registered solvers. */
        public synchronized int size()
        {
            return solvers.size();
        }

        /** Clears every solver; intended for tests/reload. */
        public synchronized void clear()
        {
            solvers.clear();
        }
    }
}
