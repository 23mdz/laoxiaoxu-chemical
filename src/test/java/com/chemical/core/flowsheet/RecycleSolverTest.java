package com.chemical.core.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.impl.RecycleSolver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecycleSolverTest
{
    @Test
    void wegsteinConvergesAScalarLinearRecycle() throws Exception
    {
        RecycleSolver solver = new RecycleSolver();
        RecycleSolver.RecycleResult result = solver.solve(
                guess -> new double[]{0.5 * guess[0] + 1.0},
                new double[]{0.0});

        assertTrue(result.converged());
        assertEquals(2.0, result.values()[0], 1e-8);
        assertTrue(result.residual() <= 1e-10, "residual " + result.residual());
        assertTrue(result.iterations() >= 2 && result.iterations() <= 20,
                "unexpected iteration count " + result.iterations());
    }

    @Test
    void wegsteinConvergesACoupledTwoVariableRecycle() throws Exception
    {
        RecycleSolver solver = new RecycleSolver();
        RecycleSolver.RecycleResult result = solver.solve(guess ->
        {
            double x = guess[0];
            double y = guess[1];
            return new double[]{
                    0.2 * x + 0.1 * y + 1.0,
                    0.1 * x + 0.3 * y + 2.0
            };
        }, new double[]{0.0, 0.0});

        // (I - A)^-1 b = (0.9/0.55, 1.7/0.55)
        assertTrue(result.converged());
        double[] values = result.values();
        assertEquals(0.9 / 0.55, values[0], 1e-8);
        assertEquals(1.7 / 0.55, values[1], 1e-8);
    }

    @Test
    void dimensionChangeIsTreatedAsNewZeroGuess() throws Exception
    {
        RecycleSolver solver = new RecycleSolver();
        RecycleSolver.RecycleResult result = solver.solve(
                guess -> guess.length == 0
                        ? new double[]{1.0}
                        : new double[]{0.5 * guess[0] + 1.0},
                new double[0]);

        assertTrue(result.converged());
        assertEquals(2.0, result.values()[0], 1e-8);
    }

    @Test
    void divergentRecycleReportsFailureWithoutThrowing() throws Exception
    {
        RecycleSolver solver = new RecycleSolver().maxIterations(20).tolerance(1e-12);
        RecycleSolver.RecycleResult result = solver.solve(
                guess -> new double[]{2.0 * guess[0] + 1.0},
                new double[]{0.0});

        assertFalse(result.converged());
        assertEquals(20, result.iterations());
        assertTrue(Double.isFinite(result.residual()));
        assertTrue(result.residual() > 1e-12);
        assertTrue(Double.isFinite(result.values()[0]));
    }

    @Test
    void deviceExceptionPropagatesToTheCaller() 
    {
        RecycleSolver solver = new RecycleSolver();
        assertThrows(DeviceException.class, () -> solver.solve(
                guess ->
                {
                    throw new DeviceException("reactor", "OVERHEAT", "too hot");
                },
                new double[]{0.0}));
    }

    @Test
    void invalidConfigurationIsRejected()
    {
        RecycleSolver solver = new RecycleSolver();
        assertThrows(IllegalArgumentException.class, () -> solver.maxIterations(0));
        assertThrows(IllegalArgumentException.class, () -> solver.tolerance(0.0));
        assertThrows(IllegalArgumentException.class, () -> solver.tolerance(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> solver.damping(0.0));
        assertThrows(IllegalArgumentException.class, () -> solver.damping(1.5));
        assertThrows(IllegalArgumentException.class, () -> solver.wegsteinBounds(1.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> solver.wegsteinBounds(-5.0, 1.0));
    }
}
