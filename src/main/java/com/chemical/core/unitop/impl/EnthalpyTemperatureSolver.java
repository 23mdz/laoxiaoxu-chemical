package com.chemical.core.unitop.impl;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.ThermoException;

import java.util.Map;

/**
 * Solves the outlet temperature of a steady stream whose molar composition and
 * flow are fixed, given a target total enthalpy flow.
 *
 * <p>The tier-1 enthalpy basis is shared with the rest of the core through
 * {@link ThermoApi.EnthalpyService}: the device never adds reaction heat twice
 * and never extrapolates outside the declared property range. The solver is a
 * bracket search plus bisection; when the requested duty needs a temperature
 * outside the dataset the helper fails with
 * {@link UnitOpDiagnostics#TEMPERATURE_NOT_BRACKETED} instead of clamping.</p>
 */
final class EnthalpyTemperatureSolver
{
    private static final int MAX_ITERATIONS = 200;
    private static final int MAX_BRACKET_PROBES = 64;
    private static final double RELATIVE_TEMPERATURE_TOLERANCE = 1.0e-12;
    private static final double RELATIVE_ENTHALPY_TOLERANCE = 1.0e-9;
    private static final double ABSOLUTE_ENTHALPY_TOLERANCE_W = 1.0e-6;

    private EnthalpyTemperatureSolver()
    {
    }

    /**
     * @param molarFlows        fixed component flows, mol/s
     * @param phase             phase used for every component
     * @param pressurePa        pressure used for the enthalpy evaluation
     * @param targetEnthalpyW   target sum(n_dot * h), W
     * @param guessTemperatureK first estimate, K
     * @return outlet temperature in K
     */
    static double solveTemperature(ThermoApi.EnthalpyService enthalpyService,
                                   Map<SpeciesId, Double> molarFlows,
                                   Phase phase,
                                   double pressurePa,
                                   double targetEnthalpyW,
                                   double guessTemperatureK)
    {
        if (enthalpyService == null) throw new IllegalArgumentException("enthalpy service is required");
        if (molarFlows == null || molarFlows.isEmpty())
            throw new UnitOpException(UnitOpDiagnostics.NO_FLOW,
                    "cannot solve an outlet temperature without molar flow");
        double totalFlow = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : molarFlows.entrySet())
        {
            SpeciesId species = entry.getKey();
            Double flow = entry.getValue();
            if (species == null) throw new IllegalArgumentException("molar flow map contains a null species");
            if (flow == null || !Double.isFinite(flow) || flow < 0.0)
                throw new UnitOpException(UnitOpDiagnostics.INVALID_PARAMETER,
                        "molar flow of " + species + " must be finite and >= 0, got " + flow);
            totalFlow += flow;
        }
        if (!(totalFlow > 0.0))
            throw new UnitOpException(UnitOpDiagnostics.NO_FLOW,
                    "cannot solve an outlet temperature from zero total molar flow");
        if (!Double.isFinite(targetEnthalpyW))
            throw new UnitOpException(UnitOpDiagnostics.INVALID_PARAMETER,
                    "target enthalpy flow must be finite, got " + targetEnthalpyW);
        requireTemperature(guessTemperatureK, "temperature guess");

        Double guessEnthalpy = enthalpyAt(enthalpyService, molarFlows, phase, pressurePa, guessTemperatureK);
        if (guessEnthalpy == null)
            throw new UnitOpException(UnitOpDiagnostics.THERMO_UNAVAILABLE,
                    "tier-1 enthalpy data are not available at " + guessTemperatureK + " K for phase " + phase);
        double tolerance = enthalpyTolerance(targetEnthalpyW, guessEnthalpy);
        if (Math.abs(guessEnthalpy - targetEnthalpyW) <= tolerance) return guessTemperatureK;

        boolean heatUp = targetEnthalpyW > guessEnthalpy;
        double validTemperature = guessTemperatureK;
        double step = Math.max(0.5, 0.01 * guessTemperatureK);
        double invalidTemperature = Double.NaN;

        for (int probe = 0; probe < MAX_BRACKET_PROBES; probe++)
        {
            double candidate = heatUp ? validTemperature + step : validTemperature - step;
            if (!Double.isFinite(candidate) || candidate <= 0.0)
            {
                throw new UnitOpException(UnitOpDiagnostics.TEMPERATURE_NOT_BRACKETED,
                        "requested enthalpy target " + targetEnthalpyW + " W needs a temperature below 0 K");
            }
            Double candidateEnthalpy = enthalpyAt(enthalpyService, molarFlows, phase, pressurePa, candidate);
            if (candidateEnthalpy == null)
            {
                invalidTemperature = candidate;
                break;
            }
            boolean reached = heatUp ? candidateEnthalpy >= targetEnthalpyW
                    : candidateEnthalpy <= targetEnthalpyW;
            if (reached)
            {
                double low = heatUp ? validTemperature : candidate;
                double high = heatUp ? candidate : validTemperature;
                return bisect(enthalpyService, molarFlows, phase, pressurePa, targetEnthalpyW,
                        tolerance, low, high);
            }
            validTemperature = candidate;
            step *= 2.0;
        }

        if (!Double.isFinite(invalidTemperature))
        {
            throw new UnitOpException(UnitOpDiagnostics.TEMPERATURE_NOT_BRACKETED,
                    "could not bracket the enthalpy target " + targetEnthalpyW + " W starting at "
                            + guessTemperatureK + " K");
        }
        return bisectAtValidityBoundary(enthalpyService, molarFlows, phase, pressurePa, targetEnthalpyW,
                tolerance, validTemperature, invalidTemperature, heatUp);
    }

    // ------------------------------------------------------------------
    // solving
    // ------------------------------------------------------------------

    private static double bisect(ThermoApi.EnthalpyService enthalpyService,
                                 Map<SpeciesId, Double> molarFlows,
                                 Phase phase,
                                 double pressurePa,
                                 double targetEnthalpyW,
                                 double tolerance,
                                 double lowTemperature,
                                 double highTemperature)
    {
        double low = lowTemperature;
        double high = highTemperature;
        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++)
        {
            if (high - low <= temperatureTolerance(0.5 * (low + high))) break;
            double middle = 0.5 * (low + high);
            Double middleEnthalpy = enthalpyAt(enthalpyService, molarFlows, phase, pressurePa, middle);
            if (middleEnthalpy == null)
            {
                throw new UnitOpException(UnitOpDiagnostics.THERMO_UNAVAILABLE,
                        "tier-1 enthalpy data vanished inside the bracket at " + middle + " K");
            }
            if (middleEnthalpy < targetEnthalpyW) low = middle;
            else high = middle;
        }
        double result = 0.5 * (low + high);
        Double resultEnthalpy = enthalpyAt(enthalpyService, molarFlows, phase, pressurePa, result);
        requireConverged(resultEnthalpy, targetEnthalpyW, tolerance, result,
                "enthalpy target is not representable with the tier-1 data");
        return result;
    }

    /**
     * Bisection where one side of the bracket is known to be outside the
     * declared property validity range. Only the valid side is examined; if the
     * target is not reached before the data boundary the solve fails explicitly.
     */
    private static double bisectAtValidityBoundary(ThermoApi.EnthalpyService enthalpyService,
                                                   Map<SpeciesId, Double> molarFlows,
                                                   Phase phase,
                                                   double pressurePa,
                                                   double targetEnthalpyW,
                                                   double tolerance,
                                                   double validTemperature,
                                                   double invalidTemperature,
                                                   boolean heatUp)
    {
        double low = heatUp ? validTemperature : invalidTemperature;
        double high = heatUp ? invalidTemperature : validTemperature;
        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++)
        {
            if (high - low <= temperatureTolerance(0.5 * (low + high))) break;
            double middle = 0.5 * (low + high);
            Double middleEnthalpy = enthalpyAt(enthalpyService, molarFlows, phase, pressurePa, middle);
            if (middleEnthalpy == null)
            {
                if (heatUp) high = middle;
                else low = middle;
            }
            else if (heatUp)
            {
                if (middleEnthalpy < targetEnthalpyW) low = middle;
                else high = middle;
            }
            else
            {
                if (middleEnthalpy > targetEnthalpyW) high = middle;
                else low = middle;
            }
        }
        double result = heatUp ? low : high;
        Double resultEnthalpy = enthalpyAt(enthalpyService, molarFlows, phase, pressurePa, result);
        if (resultEnthalpy == null || Math.abs(resultEnthalpy - targetEnthalpyW) > tolerance)
        {
            throw new UnitOpException(UnitOpDiagnostics.TEMPERATURE_NOT_BRACKETED,
                    "requested enthalpy target " + targetEnthalpyW + " W needs a temperature outside the "
                            + "tier-1 property validity range; last evaluable temperature is " + result
                            + " K (enthalpy " + resultEnthalpy + " W)");
        }
        return result;
    }

    private static void requireConverged(Double enthalpy, double target, double tolerance,
                                         double temperature, String detail)
    {
        if (enthalpy == null || Math.abs(enthalpy - target) > tolerance)
        {
            throw new UnitOpException(UnitOpDiagnostics.TEMPERATURE_NOT_BRACKETED,
                    detail + ": target " + target + " W, reached " + enthalpy + " W at " + temperature + " K");
        }
    }

    // ------------------------------------------------------------------
    // enthalpy evaluation
    // ------------------------------------------------------------------

    /** @return total enthalpy flow in W, or {@code null} when the data do not cover the state */
    private static Double enthalpyAt(ThermoApi.EnthalpyService enthalpyService,
                                     Map<SpeciesId, Double> molarFlows,
                                     Phase phase,
                                     double pressurePa,
                                     double temperatureK)
    {
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0) return null;
        double total = 0.0;
        try
        {
            for (Map.Entry<SpeciesId, Double> entry : molarFlows.entrySet())
            {
                double flow = entry.getValue();
                if (flow == 0.0) continue;
                total += flow * enthalpyService.molarEnthalpyJPerMol(
                        entry.getKey(), phase, temperatureK, pressurePa);
            }
        }
        catch (ThermoException exception)
        {
            return null;
        }
        return Double.isFinite(total) ? total : null;
    }

    private static double enthalpyTolerance(double target, double guess)
    {
        double scale = Math.max(Math.abs(target), Math.abs(guess));
        return Math.max(ABSOLUTE_ENTHALPY_TOLERANCE_W, RELATIVE_ENTHALPY_TOLERANCE * scale);
    }

    private static double temperatureTolerance(double temperatureK)
    {
        return Math.max(1.0e-12, RELATIVE_TEMPERATURE_TOLERANCE * Math.max(1.0, Math.abs(temperatureK)));
    }

    private static void requireTemperature(double temperatureK, String what)
    {
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new UnitOpException(UnitOpDiagnostics.INVALID_PARAMETER,
                    what + " must be finite and > 0 K, got " + temperatureK);
    }
}
