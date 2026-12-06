package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComplexationSolverTest
{
    private static final SpeciesId AMMONIA = new SpeciesId("ammonia");
    private static final String SOURCE = "CRC Handbook/NIST (initial game data)";

    private static ComplexationSolver.Ligand ammoniaLigand(double beta)
    {
        return new ComplexationSolver.Ligand(AMMONIA, 1, beta, SOURCE);
    }

    @Test
    void copperAmmoniaComplexFormsAndConservesMass()
    {
        ComplexationSolver.Result result =
                ComplexationSolver.solve(0.01, 0.1, ammoniaLigand(1.0e4), 1.0);

        assertEquals(ComplexationSolver.Status.CONVERGED, result.status(), result.toString());
        assertTrue(result.complexMol() > 0.0, "complex must form: " + result);
        assertTrue(result.complexMol() < 0.01, "complex cannot exceed total metal: " + result);
        assertTrue(result.freeMetal() > 0.0, "some free metal must remain: " + result);
        assertTrue(result.freeLigand() > 0.0, "some free ligand must remain: " + result);
        assertTrue(result.massBalanceError() < 1.0e-9,
                "mass balance error " + result.massBalanceError());
        assertEquals(0.1, result.freeLigand() + result.complexMol(), 1.0e-9,
                "one ligand is bound per complex");
        assertEquals(0.01, result.freeMetal() + result.complexMol(), 1.0e-9,
                "every metal is free or complexed");
    }

    @Test
    void ligandExcessIncreasesComplexAmount()
    {
        ComplexationSolver.Ligand ligand = ammoniaLigand(1.0e4);
        ComplexationSolver.Result ligandLean = ComplexationSolver.solve(0.01, 0.02, ligand, 1.0);
        ComplexationSolver.Result ligandRich = ComplexationSolver.solve(0.01, 0.2, ligand, 1.0);

        assertEquals(ComplexationSolver.Status.CONVERGED, ligandLean.status(), ligandLean.toString());
        assertEquals(ComplexationSolver.Status.CONVERGED, ligandRich.status(), ligandRich.toString());
        assertTrue(ligandRich.complexMol() > ligandLean.complexMol(),
                "more ligand must shift the equilibrium towards the complex: "
                        + ligandLean.complexMol() + " vs " + ligandRich.complexMol());
        assertTrue(ligandRich.freeLigand() > ligandLean.freeLigand(),
                "extra ligand must stay mostly free: " + ligandRich.freeLigand());
    }

    @Test
    void invalidFormationConstantOrNegativeAmountsAreRejected()
    {
        ComplexationSolver.Result zeroBeta =
                ComplexationSolver.solve(0.01, 0.1, ammoniaLigand(0.0), 1.0);
        assertEquals(ComplexationSolver.Status.INVALID_DATA, zeroBeta.status(), zeroBeta.toString());
        assertTrue(Double.isNaN(zeroBeta.complexMol()), "invalid result must not invent a complex");

        ComplexationSolver.Result negativeBeta =
                ComplexationSolver.solve(0.01, 0.1, ammoniaLigand(-1.0e4), 1.0);
        assertEquals(ComplexationSolver.Status.INVALID_DATA, negativeBeta.status(),
                negativeBeta.toString());

        ComplexationSolver.Result negativeMetal =
                ComplexationSolver.solve(-0.01, 0.1, ammoniaLigand(1.0e4), 1.0);
        assertEquals(ComplexationSolver.Status.INVALID_DATA, negativeMetal.status(),
                negativeMetal.toString());

        ComplexationSolver.Result zeroVolume =
                ComplexationSolver.solve(0.01, 0.1, ammoniaLigand(1.0e4), 0.0);
        assertEquals(ComplexationSolver.Status.INVALID_DATA, zeroVolume.status(),
                zeroVolume.toString());
    }
}
