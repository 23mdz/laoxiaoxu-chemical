package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChemicalApiTest
{
    @BeforeEach
    void resetBefore()
    {
        ChemicalApi.reset();
    }

    @AfterEach
    void resetAfter()
    {
        ChemicalApi.reset();
    }

    @Test
    void entryPointExposesStableSharedRegistriesAndVersion()
    {
        assertSame(ChemicalApi.substances(), ChemicalApi.substances());
        assertSame(ChemicalApi.devices(), ChemicalApi.devices());
        assertSame(ChemicalApi.solvers(), ChemicalApi.solvers());
        assertEquals("1.1.0", ChemicalApi.versionString());
        assertEquals(ApiVersion.current(), ChemicalApi.version());
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size(),
                "the 208 built-in substances are pre-registered");
        assertTrue(ChemicalApi.substances()
                .find(NamespacedId.parse("chemical:water")).isPresent());
        assertEquals(0, ChemicalApi.devices().size());
        assertEquals(1, ChemicalApi.solvers().size());
        assertEquals(SolverSpi.BUILTIN_SEQUENTIAL_ID,
                ChemicalApi.solvers().defaultSolver().orElseThrow().id());
    }

    @Test
    void resetClearsCustomContentAndRestoresTheDefaultSolver()
    {
        ChemicalApi.substances().register(SubstanceOwnership.Definition.of(
                "alpha:demo", "alpha", Map.of("formula", "H2O")));
        ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                "alpha:heater", "alpha", List.of(), Set.of("tick")));
        ChemicalApi.solvers().register(new SolverSpi()
        {
            @Override
            public String id()
            {
                return "alpha:extra";
            }

            @Override
            public String owner()
            {
                return "alpha";
            }

            @Override
            public SolveReport solve(Flowsheet flowsheet, double dtSeconds)
            {
                return new SolveReport(SolveStatus.CONVERGED, 1, 0.0, 1L, List.of(), List.of());
            }
        });
        assertEquals(BuiltinSubstances.COUNT + 1, ChemicalApi.substances().size());
        assertEquals(1, ChemicalApi.devices().size());
        assertEquals(2, ChemicalApi.solvers().size());

        ChemicalApi.reset();
        assertEquals(BuiltinSubstances.COUNT, ChemicalApi.substances().size());
        assertEquals(0, ChemicalApi.devices().size());
        assertEquals(1, ChemicalApi.solvers().size());
        assertEquals(SolverSpi.BUILTIN_SEQUENTIAL_ID,
                ChemicalApi.solvers().defaultSolver().orElseThrow().id());
    }

    @Test
    void requireVersionDelegatesToTheApiCompatibilityRule()
    {
        assertEquals(ApiVersion.current(), ChemicalApi.requireVersion("1.1.0"));
        assertEquals(ApiVersion.current(), ChemicalApi.requireVersion("1.0.0"));
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ChemicalApi.requireVersion("2.0.0"));
        assertEquals(ApiContractException.Code.UNSUPPORTED_API_VERSION, error.code());
        assertTrue(error.getMessage().contains("fix:"), error.getMessage());
    }

    @Test
    void extensionsReturnsTheCurrentExtensionReport()
    {
        ApiExtensions.reload();
        ExtensionReport report = ChemicalApi.extensions();
        assertNotNull(report);
        assertEquals(ApiExtensions.report(), report);
        assertTrue(report.loadedExtensions() >= 0);
        assertTrue(report.failures().size() <= ExtensionReport.MAX_FAILURES);
    }
}
