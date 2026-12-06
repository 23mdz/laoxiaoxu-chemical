package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Map;

/** Result of one generic mass-action integration step. */
public record SandboxReactionResult(
        SandboxState nextState,
        Map<SpeciesId, Double> consumedMol,
        Map<SpeciesId, Double> producedMol,
        double extentMol,
        double heatPowerW,
        Status status,
        String note)
{
    public enum Status
    {
        CONVERGED,
        BOUNDARY,
        INVALID_DATA
    }

    public SandboxReactionResult
    {
        if (nextState == null) throw new IllegalArgumentException("next state is required");
        consumedMol = consumedMol == null ? Map.of() : Map.copyOf(consumedMol);
        producedMol = producedMol == null ? Map.of() : Map.copyOf(producedMol);
        if (status == null) throw new IllegalArgumentException("status is required");
        note = note == null ? "" : note;
    }
}
