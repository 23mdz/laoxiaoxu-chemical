package com.chemical.core.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.flowsheet.FlowsheetApi.RateBasis;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlowsheetApiTest
{
    @Test
    void portSpecValidatesCapacityAndDirection()
    {
        PortSpec port = new PortSpec("feed", PortType.LIQUID, PortDirection.IN, 1.0, true);
        assertEquals("feed", port.name());
        assertThrows(IllegalArgumentException.class,
                () -> new PortSpec("feed", PortType.LIQUID, PortDirection.IN, -1.0, false));
        assertThrows(IllegalArgumentException.class,
                () -> new PortSpec("", PortType.LIQUID, PortDirection.IN, 1.0, false));
        assertThrows(IllegalArgumentException.class,
                () -> new PortSpec("feed", PortType.LIQUID, PortDirection.IN, Double.NaN, false));
    }

    @Test
    void portEdgeRequiresEndpoints()
    {
        PortEdge edge = new PortEdge("e1", "reactor", "out", "flash", "in");
        assertEquals("flash", edge.toDevice());
        assertThrows(IllegalArgumentException.class,
                () -> new PortEdge("", "a", "out", "b", "in"));
    }

    @Test
    void solveReportIsExplicitAndConvergedFlagWorks()
    {
        SolveReport ok = new SolveReport(SolveStatus.CONVERGED, 3, 1e-8, 10_000,
                List.of(), List.of(new Diagnostic("no_flow", "pump is off", "pump-1")));
        assertTrue(ok.converged());
        assertFalse(new SolveReport(SolveStatus.MAX_ITERATIONS, 50, 0.5, 2_000,
                List.of("reactor"), List.of()).converged());
        assertThrows(IllegalArgumentException.class,
                () -> new SolveReport(SolveStatus.CONVERGED, -1, 0.0, 1.0, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new SolveReport(SolveStatus.CONVERGED, 1, Double.NaN, 1.0, List.of(), List.of()));
    }

    @Test
    void rateBasesCoverTheSupportedCases()
    {
        assertEquals(4, RateBasis.values().length);
        assertEquals(RateBasis.REACTOR_LIQUID_VOLUME, RateBasis.valueOf("REACTOR_LIQUID_VOLUME"));
        assertEquals(RateBasis.CATALYST_MASS, RateBasis.valueOf("CATALYST_MASS"));
    }
}
