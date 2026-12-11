package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Generic reversible mass-action integrator. It knows nothing about specific
 * species: stoichiometry comes from the {@link ReactionInstance}, orders and
 * constants from {@link Parameters}. This is the smallest executable model
 * that lets an arbitrary matched reaction actually consume/produce material.
 */
public final class MassActionKinetics
{
    private MassActionKinetics()
    {
    }

    public record Parameters(
            double preExponentialPerSecond,
            double activationEnergyJPerMol,
            double equilibriumConstant,
            Map<SpeciesId, Integer> forwardOrders,
            Map<SpeciesId, Integer> reverseOrders,
            double enthalpyKjPerMol)
    {
        public Parameters
        {
            if (!(preExponentialPerSecond > 0.0) || !Double.isFinite(preExponentialPerSecond))
                throw new IllegalArgumentException("pre-exponential must be finite and > 0");
            if (!(activationEnergyJPerMol >= 0.0) || !Double.isFinite(activationEnergyJPerMol))
                throw new IllegalArgumentException("activation energy must be finite and >= 0");
            if (!(equilibriumConstant > 0.0) || !Double.isFinite(equilibriumConstant))
                throw new IllegalArgumentException("equilibrium constant must be finite and > 0");
            forwardOrders = orders(forwardOrders);
            reverseOrders = orders(reverseOrders);
            if (!Double.isFinite(enthalpyKjPerMol))
                throw new IllegalArgumentException("enthalpy must be finite");
        }

        private static Map<SpeciesId, Integer> orders(Map<SpeciesId, Integer> input)
        {
            Map<SpeciesId, Integer> copy = new LinkedHashMap<>();
            if (input != null)
            {
                for (Map.Entry<SpeciesId, Integer> entry : input.entrySet())
                {
                    if (entry.getKey() == null || entry.getValue() == null || entry.getValue() < 0)
                        throw new IllegalArgumentException("invalid reaction order");
                    if (entry.getValue() > 0) copy.put(entry.getKey(), entry.getValue());
                }
            }
            return Map.copyOf(copy);
        }
    }

    public static SandboxReactionResult step(ReactionInstance reaction, SandboxState state,
                                             Parameters parameters, double dtSeconds)
    {
        if (reaction == null) throw new IllegalArgumentException("reaction is required");
        if (state == null) throw new IllegalArgumentException("state is required");
        if (parameters == null) throw new IllegalArgumentException("parameters are required");
        if (!(dtSeconds > 0.0) || !Double.isFinite(dtSeconds))
            throw new IllegalArgumentException("dtSeconds must be finite and > 0");

        double temperature = state.temperatureK();
        double kf = parameters.preExponentialPerSecond()
                * Math.exp(-parameters.activationEnergyJPerMol()
                / (8.31446261815324 * temperature));
        double kr = kf / parameters.equilibriumConstant();

        double forward = rate(state, parameters.forwardOrders());
        double reverse = rate(state, parameters.reverseOrders());
        double extentRate = kf * forward - kr * reverse; // mol/(L*s)
        double extentMol = extentRate * state.volumeL() * dtSeconds;
        double heatPowerW = -extentRate * state.volumeL()
                * parameters.enthalpyKjPerMol() * 1000.0;

        Map<SpeciesId, Double> next = new LinkedHashMap<>(state.moles());
        Map<SpeciesId, Double> consumed = new LinkedHashMap<>();
        Map<SpeciesId, Double> produced = new LinkedHashMap<>();
        if (extentMol > 0.0)
        {
            double limit = extentMol;
            for (Map.Entry<SpeciesId, Double> entry : reaction.reactants().entrySet())
            {
                double available = next.getOrDefault(entry.getKey(), 0.0);
                limit = Math.min(limit, available / entry.getValue());
            }
            if (limit <= 0.0)
                return new SandboxReactionResult(state, Map.of(), Map.of(), 0.0, 0.0,
                        SandboxReactionResult.Status.BOUNDARY, "no reactant left");
            boolean limited = limit < extentMol - 1e-12;
            extentMol = limit;
            for (Map.Entry<SpeciesId, Double> entry : reaction.reactants().entrySet())
            {
                double amount = entry.getValue() * extentMol;
                consumed.merge(entry.getKey(), amount, Double::sum);
                next.merge(entry.getKey(), -amount, Double::sum);
            }
            for (Map.Entry<SpeciesId, Double> entry : reaction.products().entrySet())
            {
                double amount = entry.getValue() * extentMol;
                produced.merge(entry.getKey(), amount, Double::sum);
                next.merge(entry.getKey(), amount, Double::sum);
            }
            return new SandboxReactionResult(new SandboxState(clean(next), state.volumeL(), state.temperatureK()), consumed, produced, extentMol,
                    heatPowerW, limited ? SandboxReactionResult.Status.BOUNDARY
                    : SandboxReactionResult.Status.CONVERGED,
                    limited ? "reactant limited" : "");
        }
        else if (extentMol < 0.0)
        {
            double requested = -extentMol;
            double limit = requested;
            for (Map.Entry<SpeciesId, Double> entry : reaction.products().entrySet())
            {
                double available = next.getOrDefault(entry.getKey(), 0.0);
                limit = Math.min(limit, available / entry.getValue());
            }
            boolean limited = limit < requested - 1e-12;
            if (limit <= 0.0)
                return new SandboxReactionResult(state, Map.of(), Map.of(), 0.0, 0.0,
                        SandboxReactionResult.Status.BOUNDARY, "no product left for reverse reaction");
            extentMol = -limit;
            for (Map.Entry<SpeciesId, Double> entry : reaction.products().entrySet())
            {
                double amount = entry.getValue() * limit;
                consumed.merge(entry.getKey(), amount, Double::sum);
                next.merge(entry.getKey(), -amount, Double::sum);
            }
            for (Map.Entry<SpeciesId, Double> entry : reaction.reactants().entrySet())
            {
                double amount = entry.getValue() * limit;
                produced.merge(entry.getKey(), amount, Double::sum);
                next.merge(entry.getKey(), amount, Double::sum);
            }
            return new SandboxReactionResult(new SandboxState(clean(next), state.volumeL(), state.temperatureK()), consumed, produced, extentMol,
                    heatPowerW,
                    limited ? SandboxReactionResult.Status.BOUNDARY
                            : SandboxReactionResult.Status.CONVERGED,
                    limited ? "product limited" : "");
        }
        return new SandboxReactionResult(state, Map.of(), Map.of(), 0.0, 0.0,
                SandboxReactionResult.Status.CONVERGED, "at equilibrium");
    }

    private static double rate(SandboxState state, Map<SpeciesId, Integer> orders)
    {
        double product = 1.0;
        for (Map.Entry<SpeciesId, Integer> entry : orders.entrySet())
        {
            double concentration = state.concentration(entry.getKey());
            product *= Math.pow(Math.max(concentration, 0.0), entry.getValue());
        }
        return product;
    }

    private static Map<SpeciesId, Double> clean(Map<SpeciesId, Double> values)
    {
        Map<SpeciesId, Double> result = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : values.entrySet())
            if (entry.getValue() > 1e-15) result.put(entry.getKey(), entry.getValue());
        return Map.copyOf(result);
    }
}
