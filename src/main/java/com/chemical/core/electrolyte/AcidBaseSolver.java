package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

/**
 * First-version aqueous acid/base speciation solver.
 *
 * <p>The solver is deliberately explicit: it solves electroneutrality by a
 * bracketed bisection, and repeats the whole calculation after updating the
 * ionic strength from the new speciation. This is the activity/ionic-strength
 * self-consistency loop required before the result can be called an
 * electrolyte equilibrium.</p>
 */
public final class AcidBaseSolver
{
    private static final SpeciesId H = new SpeciesId("hydrogen_ion");
    private static final SpeciesId OH = new SpeciesId("hydroxide");
    private static final double KW = 1.0e-14;

    private AcidBaseSolver()
    {
    }

    public record Step(SpeciesId baseSpecies, double pKa, double deltaHkJPerMol,
                       double referenceTemperatureK)
    {
        public Step
        {
            if (baseSpecies == null) throw new IllegalArgumentException("base species is required");
            if (!Double.isFinite(pKa)) throw new IllegalArgumentException("pKa must be finite");
            if (!(referenceTemperatureK > 0.0))
                throw new IllegalArgumentException("reference temperature must be > 0 K");
        }
    }

    public record Equilibrium(SpeciesId acidSpecies, List<Step> steps, boolean strong)
    {
        public Equilibrium
        {
            if (acidSpecies == null) throw new IllegalArgumentException("acid species is required");
            steps = steps == null ? List.of() : List.copyOf(steps);
            if (steps.isEmpty() && !strong)
                throw new IllegalArgumentException("non-strong equilibrium needs at least one step");
        }
    }

    public enum Status
    {
        CONVERGED,
        BOUNDARY,
        ZERO_ACTIVITY,
        NO_CONVERGENCE,
        MODEL_RANGE,
        INVALID_DATA
    }

    public record Result(double pH, Map<SpeciesId, Double> freeMolality,
                         double ionicStrengthMolPerKg,
                         double electroneutralityResidual,
                         int outerIterations, int innerIterations,
                         Status status, List<String> diagnostics)
    {
    }

    public static Result solve(ElectrolyteSolution solution, List<Equilibrium> equilibria)
    {
        if (solution == null) throw new IllegalArgumentException("solution is required");
        if (equilibria == null) throw new IllegalArgumentException("equilibria are required");

        List<String> diagnostics = new ArrayList<>();
        double ionicStrength = solution.ionicStrengthMolPerKg();
        Map<SpeciesId, Double> free = new LinkedHashMap<>();
        double residual = Double.NaN;
        int innerIterations = 0;

        for (int outer = 0; outer < 50; outer++)
        {
            double low = 0.0;
            double high = 14.0;
            double fLow = residual(solution, equilibria, low, ionicStrength, free);
            double fHigh = residual(solution, equilibria, high, ionicStrength, free);
            if (!Double.isFinite(fLow) || !Double.isFinite(fHigh))
                return failure(Status.INVALID_DATA, "non-finite charge residual", outer, 0, diagnostics);
            if (fLow == 0.0 || fHigh == 0.0)
            {
                double pH = fLow == 0.0 ? low : high;
                residual = 0.0;
                break;
            }
            if (fLow * fHigh > 0.0)
            {
                double pH = Math.abs(fLow) < Math.abs(fHigh) ? low : high;
                fill(solution, equilibria, pH, ionicStrength, free);
                return new Result(pH, Map.copyOf(free), ionicStrength, Math.abs(fLow),
                        outer + 1, 0, Status.BOUNDARY,
                        List.of("no charge-residual sign change inside pH 0..14"));
            }

            double mid = 0.5 * (low + high);
            for (int i = 0; i < 200; i++)
            {
                innerIterations++;
                mid = 0.5 * (low + high);
                double f = residual(solution, equilibria, mid, ionicStrength, free);
                if (!Double.isFinite(f))
                    return failure(Status.INVALID_DATA, "non-finite charge residual", outer, innerIterations, diagnostics);
                if (Math.abs(f) < 1.0e-9 || (high - low) < 1.0e-12) break;
                if (f * fLow <= 0.0)
                {
                    high = mid;
                    fHigh = f;
                }
                else
                {
                    low = mid;
                    fLow = f;
                }
            }
            residual = Math.abs(residual(solution, equilibria, mid, ionicStrength, free));
            fill(solution, equilibria, mid, ionicStrength, free);
            double newI = ionicStrength(free, solution.solventMassKg());
            if (!Double.isFinite(newI))
                return failure(Status.INVALID_DATA, "non-finite ionic strength", outer, innerIterations, diagnostics);
            double deltaI = Math.abs(newI - ionicStrength);
            ionicStrength = newI;
            if (deltaI <= 1.0e-9 && residual <= 1.0e-6)
                return new Result(mid, Map.copyOf(free), ionicStrength, residual,
                        outer + 1, innerIterations, Status.CONVERGED, diagnostics);
        }

        return new Result(0.5 * (0.0 + 14.0), Map.copyOf(free), ionicStrength, residual,
                50, innerIterations, Status.NO_CONVERGENCE,
                List.of("activity/ionic-strength outer loop did not converge"));
    }

    private static Result failure(Status status, String message, int outer, int inner,
                                  List<String> diagnostics)
    {
        List<String> all = new ArrayList<>(diagnostics);
        all.add(message);
        return new Result(Double.NaN, Map.of(), Double.NaN, Double.NaN,
                outer, inner, status, List.copyOf(all));
    }

    private static double residual(ElectrolyteSolution solution, List<Equilibrium> equilibria,
                                   double pH, double ionicStrength, Map<SpeciesId, Double> free)
    {
        fill(solution, equilibria, pH, ionicStrength, free);
        double charge = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : free.entrySet())
        {
            int z = solution.catalog().formalCharge(entry.getKey()).isPresent()
                    ? solution.catalog().formalCharge(entry.getKey()).getAsInt()
                    : 0;
            charge += z * entry.getValue();
        }
        return charge;
    }

    private static void fill(ElectrolyteSolution solution, List<Equilibrium> equilibria,
                             double pH, double ionicStrength, Map<SpeciesId, Double> free)
    {
        free.clear();
        double aH = Math.pow(10.0, -pH);
        double gammaH = gamma(solution, H, 1, ionicStrength);
        double mH = aH / gammaH;
        free.put(H, mH);
        double aOH = KW / aH;
        double gammaOH = gamma(solution, OH, -1, ionicStrength);
        free.put(OH, aOH / gammaOH);

        for (Map.Entry<SpeciesId, Double> entry : solution.moles().entrySet())
        {
            SpeciesId id = entry.getKey();
            if (id.equals(H) || id.equals(OH)) continue;
            if (isAcidOrBase(id, equilibria)) continue;
            free.put(id, entry.getValue());
        }

        for (Equilibrium equilibrium : equilibria)
        {
            double total = solution.moles().getOrDefault(equilibrium.acidSpecies(), 0.0);
            for (Step step : equilibrium.steps())
                total += solution.moles().getOrDefault(step.baseSpecies(), 0.0);

            if (equilibrium.strong())
            {
                free.put(equilibrium.acidSpecies(), 0.0);
                for (Step step : equilibrium.steps())
                    free.put(step.baseSpecies(), total);
                continue;
            }

            double acid = total;
            double base = 0.0;
            double aHActivity = aH;
            for (Step step : equilibrium.steps())
            {
                double ka = Math.pow(10.0, -step.pKa());
                double fraction = ka / (aHActivity + ka);
                double basePart = total * fraction;
                free.put(step.baseSpecies(), (free.getOrDefault(step.baseSpecies(), 0.0) + basePart));
                base += basePart;
                acid -= basePart;
            }
            free.put(equilibrium.acidSpecies(), acid);
        }
    }

    private static boolean isAcidOrBase(SpeciesId id, List<Equilibrium> equilibria)
    {
        for (Equilibrium equilibrium : equilibria)
        {
            if (id.equals(equilibrium.acidSpecies())) return true;
            for (Step step : equilibrium.steps())
                if (id.equals(step.baseSpecies())) return true;
        }
        return false;
    }

    private static double gamma(ElectrolyteSolution solution, SpeciesId id, int charge,
                                double ionicStrength)
    {
        ActivityModel.Result result = solution.activityModel().log10Gamma(
                id, charge, ionicStrength, solution.temperatureK());
        if (result.status() == ActivityModel.Status.MODEL_RANGE
                || result.status() == ActivityModel.Status.UNSUPPORTED)
            return 1.0;
        return Math.pow(10.0, result.log10Gamma());
    }

    private static double ionicStrength(Map<SpeciesId, Double> free, double solventKg)
    {
        double sum = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : free.entrySet())
        {
            int z = 0;
            if (entry.getKey().value().equals("hydrogen_ion")) z = 1;
            else if (entry.getKey().value().equals("hydroxide")) z = -1;
            else if (entry.getKey().value().equals("acetate")) z = -1;
            else if (entry.getKey().value().equals("chloride")) z = -1;
            else if (entry.getKey().value().equals("sulfate")) z = -2;
            else if (entry.getKey().value().equals("bisulfate")) z = -1;
            sum += (entry.getValue() / solventKg) * z * z;
        }
        return 0.5 * sum;
    }
}
