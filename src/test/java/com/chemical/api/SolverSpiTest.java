package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.flowsheet.impl.CompiledFlowsheet;
import com.chemical.core.flowsheet.impl.PortGraphBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SolverSpiTest
{
    private static final NamespacedId BUILTIN = NamespacedId.parse(SolverSpi.BUILTIN_SEQUENTIAL_ID);

    private static final class TestSolver implements SolverSpi
    {
        private final String id;
        private final String owner;
        private final String version;
        private final Set<String> capabilities;
        private final boolean isDefault;

        TestSolver(String id, String owner, String version, Set<String> capabilities,
                   boolean isDefault)
        {
            this.id = id;
            this.owner = owner;
            this.version = version;
            this.capabilities = capabilities;
            this.isDefault = isDefault;
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public String owner()
        {
            return owner;
        }

        @Override
        public String version()
        {
            return version;
        }

        @Override
        public Set<String> capabilities()
        {
            return capabilities;
        }

        @Override
        public boolean isDefault()
        {
            return isDefault;
        }

        @Override
        public SolveReport solve(Flowsheet flowsheet, double dtSeconds)
        {
            return new SolveReport(SolveStatus.CONVERGED, 2, 0.0, 1L, List.of(), List.of());
        }
    }

    @BeforeEach
    void resetApi()
    {
        ChemicalApi.reset();
    }

    @AfterEach
    void resetApiAfter()
    {
        ChemicalApi.reset();
    }

    private static CompiledFlowsheet feedToSink()
    {
        return new PortGraphBuilder()
                .addDevice(ApiTestFixtures.feed("feed"))
                .addDevice(ApiTestFixtures.sink("sink"))
                .connect("feed-sink", "feed", "out", "sink", "in")
                .build()
                .requireFlowsheet();
    }

    @Test
    void builtinDefaultSolverIsPreRegisteredByChemicalApi()
    {
        SolverSpi.Registry registry = ChemicalApi.solvers();
        assertEquals(1, registry.size());
        assertEquals(List.of(BUILTIN), registry.ids());
        SolverSpi defaultSolver = registry.defaultSolver().orElseThrow();
        assertEquals(SolverSpi.BUILTIN_SEQUENTIAL_ID, defaultSolver.id());
        assertEquals("chemical", defaultSolver.owner());
        assertEquals("1.0.0", defaultSolver.version());
        assertTrue(defaultSolver.isDefault());
        assertTrue(defaultSolver.capabilities().contains(SolverSpi.CAPABILITY_SEQUENTIAL));
        assertTrue(defaultSolver.capabilities().contains(SolverSpi.CAPABILITY_MODULAR));
        assertTrue(defaultSolver.capabilities().contains(SolverSpi.CAPABILITY_DEFAULT));
        assertInstanceOf(SolverSpi.BuiltinSequential.class, defaultSolver);
        assertSame(defaultSolver, registry.require(BUILTIN));
    }

    @Test
    void builtinSolverSatisfiesTheFlowSolverContract()
    {
        SolverSpi solver = ChemicalApi.solvers().defaultSolver().orElseThrow();
        SolveReport report = solver.solve(feedToSink(), ApiTestFixtures.DT);
        assertEquals(SolveStatus.CONVERGED, report.status(), report::toString);
        assertTrue(report.converged());
        assertTrue(report.iterations() >= 1, "sequential solver should report iterations");
        assertTrue(report.failedDevices().isEmpty(), report::toString);
    }

    @Test
    void customSolverStoresVersionCapabilitiesAndCapabilityFilters()
    {
        SolverSpi.Registry registry = new SolverSpi.Registry();
        TestSolver stiff = new TestSolver("beta:stiff", "beta", "2.3.4", Set.of("stiff"), false);
        TestSolver slow = new TestSolver("beta:slow", "beta", "0.1.0", Set.of("slow"), false);
        assertSame(stiff, registry.register(stiff));
        registry.register(slow);
        assertEquals(2, registry.size());
        assertEquals(List.of(stiff, slow), registry.all());
        assertEquals(Optional.of(stiff), registry.find(NamespacedId.parse("beta:stiff")));
        assertEquals("2.3.4", registry.require(NamespacedId.parse("beta:stiff")).version());
        assertEquals(Set.of("stiff"), registry.require(NamespacedId.parse("beta:stiff")).capabilities());
        assertEquals(List.of(stiff), registry.withCapabilities(Set.of("stiff")));
        assertTrue(registry.withCapabilities(Set.of("stiff", "slow")).isEmpty());
        assertEquals(List.of(stiff, slow), registry.withCapabilities(Set.of()));
        assertTrue(registry.defaultSolver().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> registry.all().clear());
    }

    @Test
    void duplicateIdIsRejectedWithoutOverwriting()
    {
        SolverSpi.Registry registry = new SolverSpi.Registry();
        TestSolver first = new TestSolver("beta:solver", "beta", "1.0.0", Set.of("stiff"), false);
        registry.register(first);
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> registry.register(new TestSolver("beta:solver", "beta", "9.9.9",
                        Set.of("other"), false)));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, error.code());
        assertEquals("solver.id", error.field());
        assertEquals("beta:solver", error.identifier());
        assertTrue(error.reason().contains("never overwrite"), error.reason());
        assertTrue(error.getMessage().contains("fix:"), error.getMessage());
        assertSame(first, registry.require(NamespacedId.parse("beta:solver")));
        assertEquals("1.0.0", registry.require(NamespacedId.parse("beta:solver")).version());
        assertEquals(1, registry.size());
    }

    @Test
    void ownerMustOwnNamespaceAndOnlyOwnerMayUnregister()
    {
        SolverSpi.Registry registry = new SolverSpi.Registry();
        ApiContractException mismatch = assertThrows(ApiContractException.class,
                () -> registry.register(new TestSolver("beta:solver", "alpha", "1.0.0",
                        Set.of(), false)));
        assertEquals(ApiContractException.Code.INVALID_OWNER, mismatch.code());
        assertEquals("solver.owner", mismatch.field());
        assertEquals(0, registry.size());

        TestSolver solver = new TestSolver("beta:solver", "beta", "1.0.0", Set.of(), false);
        registry.register(solver);
        ApiContractException denied = assertThrows(ApiContractException.class,
                () -> registry.unregister(NamespacedId.parse("beta:solver"), "alpha"));
        assertEquals(ApiContractException.Code.NOT_OWNED, denied.code());
        assertEquals("requester", denied.field());
        assertTrue(denied.reason().contains("beta"), denied.reason());
        assertTrue(registry.find(NamespacedId.parse("beta:solver")).isPresent());
        assertSame(solver, registry.unregister(NamespacedId.parse("beta:solver"), "beta"));
        assertTrue(registry.find(NamespacedId.parse("beta:solver")).isEmpty());
    }

    @Test
    void onlyOneDefaultSolverIsAllowed()
    {
        SolverSpi solver = ChemicalApi.solvers().defaultSolver().orElseThrow();
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ChemicalApi.solvers().register(new TestSolver("beta:alt", "beta", "1.0.0",
                        Set.of("stiff"), true)));
        assertEquals(ApiContractException.Code.DUPLICATE_DEFAULT, error.code());
        assertEquals("solver.default", error.field());
        assertTrue(error.reason().contains(SolverSpi.BUILTIN_SEQUENTIAL_ID), error.reason());
        assertSame(solver, ChemicalApi.solvers().defaultSolver().orElseThrow());
        assertEquals(1, ChemicalApi.solvers().size());

        TestSolver nonDefault = new TestSolver("beta:alt", "beta", "1.0.0",
                Set.of("stiff"), false);
        ChemicalApi.solvers().register(nonDefault);
        assertEquals(2, ChemicalApi.solvers().size());
        assertSame(solver, ChemicalApi.solvers().defaultSolver().orElseThrow());
    }

    @Test
    void versionAndCapabilitiesAreValidated()
    {
        SolverSpi.Registry registry = new SolverSpi.Registry();
        ApiContractException version = assertThrows(ApiContractException.class,
                () -> registry.register(new TestSolver("beta:bad", "beta", "v1",
                        Set.of(), false)));
        assertEquals(ApiContractException.Code.INVALID_VERSION, version.code());
        assertEquals("solver.version", version.field());
        assertTrue(version.getMessage().contains("fix:"), version.getMessage());

        ApiContractException capability = assertThrows(ApiContractException.class,
                () -> registry.register(new TestSolver("beta:badcap", "beta", "1.0.0",
                        Set.of("Bad Cap"), false)));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, capability.code());
        assertTrue(capability.field().startsWith("solver.capabilities"), capability.field());

        ApiContractException invalidId = assertThrows(ApiContractException.class,
                () -> registry.register(new TestSolver("solver", "beta", "1.0.0",
                        Set.of(), false)));
        assertEquals(ApiContractException.Code.INVALID_ID, invalidId.code());
        assertEquals(0, registry.size());
    }

    @Test
    void unregisteringTheDefaultLeavesNoDefaultUntilReset()
    {
        assertTrue(ChemicalApi.solvers().defaultSolver().isPresent());
        ChemicalApi.solvers().unregister(BUILTIN, "chemical");
        assertFalse(ChemicalApi.solvers().defaultSolver().isPresent());
        assertEquals(0, ChemicalApi.solvers().size());
        ChemicalApi.reset();
        assertTrue(ChemicalApi.solvers().defaultSolver().isPresent());
        assertEquals(1, ChemicalApi.solvers().size());
    }
}
