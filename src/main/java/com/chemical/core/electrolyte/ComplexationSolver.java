package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;

/**
 * Aqueous complexation speciation for one mononuclear complex {@code M + n L <=> MLn}.
 *
 * <p>The formation constant is a concentration constant:
 * {@code beta = [MLn] / ([M] * [L]^n)}. Totals are moles and {@code volumeL}
 * converts them to concentrations, so the same data works for any vessel size.
 * The free ligand amount is found by a bounded bisection on the ligand mass
 * balance: the bracket is {@code [0, totalLigand]} and the residual is
 * monotonic, so the iteration cannot leave the physical range. The result
 * always reports the material-balance residual so a caller can reject an
 * unconverged solve instead of trusting a silently clamped value.</p>
 *
 * <p>The class is plain Java (no Minecraft imports) so the headless tests can
 * exercise it before the mod bootstrap exists.</p>
 */
public final class ComplexationSolver
{
    private static final int MAX_ITERATIONS = 200;
    private static final double RELATIVE_TOLERANCE = 1.0e-13;

    private ComplexationSolver()
    {
    }

    /**
     * One mononuclear complex: {@code count} ligands bound to one metal ion.
     *
     * <p>The formation constant is validated by {@link #solve}; the record only
     * describes the stoichiometry and provenance, so an invalid constant can be
     * reported as a {@link Status#INVALID_DATA} result instead of throwing at
     * construction time.</p>
     */
    public record Ligand(SpeciesId ligand, int count, double beta, String source)
    {
        public Ligand
        {
            if (ligand == null) throw new IllegalArgumentException("ligand species is required");
            if (count < 1) throw new IllegalArgumentException("ligand count must be at least 1");
            source = source == null ? "" : source;
        }
    }

    /** Outcome of one speciation solve. */
    public enum Status
    {
        /** The bisection converged and the mass balance was met. */
        CONVERGED,
        /** Invalid totals/volume or a non-positive/non-finite formation constant. */
        INVALID_DATA,
        /** The bounded iteration did not reach the tolerance. */
        NO_CONVERGENCE
    }

    /**
     * Speciation result in moles.
     *
     * <p>For {@link Status#INVALID_DATA} every numeric field is {@code NaN};
     * for {@link Status#NO_CONVERGENCE} the fields hold the best estimate so the
     * caller can inspect the residual.</p>
     */
    public record Result(double freeMetal, double freeLigand, double complexMol,
                         double massBalanceError, Status status)
    {
        public Result
        {
            if (status == null) throw new IllegalArgumentException("status is required");
        }
    }

    /**
     * Solves one complexation equilibrium.
     *
     * @param totalMetal  total metal amount in moles, {@code >= 0}
     * @param totalLigand total ligand amount in moles, {@code >= 0}
     * @param ligand      stoichiometry and formation constant
     * @param volumeL     solution volume in litres, {@code > 0}
     * @return the speciation and its mass-balance residual; never {@code null}
     */
    public static Result solve(double totalMetal, double totalLigand, Ligand ligand, double volumeL)
    {
        if (ligand == null) throw new IllegalArgumentException("ligand is required");
        if (!Double.isFinite(totalMetal) || !Double.isFinite(totalLigand) || !Double.isFinite(volumeL)
                || totalMetal < 0.0 || totalLigand < 0.0 || volumeL <= 0.0)
            return invalid();
        if (!Double.isFinite(ligand.beta()) || ligand.beta() <= 0.0)
            return invalid();
        if (totalMetal == 0.0 || totalLigand == 0.0)
            return new Result(totalMetal, totalLigand, 0.0, 0.0, Status.CONVERGED);

        int count = ligand.count();
        double concentrationBeta = ligand.beta() / Math.pow(volumeL, count);
        double tolerance = RELATIVE_TOLERANCE * Math.max(1.0, totalLigand);

        double low = 0.0;
        double high = totalLigand;
        double freeLigand = 0.0;
        boolean converged = false;
        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++)
        {
            freeLigand = 0.5 * (low + high);
            double residual = ligandBalance(freeLigand, totalMetal, totalLigand, count,
                    concentrationBeta);
            if (Math.abs(residual) <= tolerance || high - low <= tolerance)
            {
                converged = true;
                break;
            }
            if (residual > 0.0)
                high = freeLigand;
            else
                low = freeLigand;
        }
        return buildResult(totalMetal, totalLigand, freeLigand, count, concentrationBeta,
                converged ? Status.CONVERGED : Status.NO_CONVERGENCE);
    }

    private static Result buildResult(double totalMetal, double totalLigand, double freeLigand,
                                      int count, double concentrationBeta, Status status)
    {
        double ratio = complexRatio(freeLigand, count, concentrationBeta);
        double freeMetal = totalMetal / (1.0 + ratio);
        double complexMol = totalMetal - freeMetal;
        double massBalanceError = Math.max(
                Math.abs(totalMetal - freeMetal - complexMol),
                Math.abs(totalLigand - freeLigand - count * complexMol));
        return new Result(freeMetal, freeLigand, complexMol, massBalanceError, status);
    }

    private static double ligandBalance(double freeLigand, double totalMetal, double totalLigand,
                                        int count, double concentrationBeta)
    {
        double ratio = complexRatio(freeLigand, count, concentrationBeta);
        double complexMol = totalMetal * ratio / (1.0 + ratio);
        return freeLigand + count * complexMol - totalLigand;
    }

    private static double complexRatio(double freeLigand, int count, double concentrationBeta)
    {
        double ratio = concentrationBeta * Math.pow(freeLigand, count);
        // An overflowing ratio means the complex is effectively fully formed;
        // capping instead of propagating infinity keeps the balance finite.
        return Double.isInfinite(ratio) ? Double.MAX_VALUE : ratio;
    }

    private static Result invalid()
    {
        return new Result(Double.NaN, Double.NaN, Double.NaN, Double.NaN, Status.INVALID_DATA);
    }
}
