package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.LinkedHashMap;
import java.util.Map;

/** Immutable reactor state for sandbox rate calculations. */
public record SandboxState(Map<SpeciesId, Double> moles, double volumeL, double temperatureK)
{
    public SandboxState
    {
        if (moles == null) throw new IllegalArgumentException("moles are required");
        if (!(volumeL > 0.0) || !Double.isFinite(volumeL))
            throw new IllegalArgumentException("volumeL must be finite and > 0");
        if (!(temperatureK > 0.0) || !Double.isFinite(temperatureK))
            throw new IllegalArgumentException("temperatureK must be finite and > 0");
        Map<SpeciesId, Double> copy = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : moles.entrySet())
        {
            if (entry.getKey() == null) throw new IllegalArgumentException("null species");
            double value = entry.getValue() == null ? 0.0 : entry.getValue();
            if (!Double.isFinite(value) || value < 0.0)
                throw new IllegalArgumentException("negative amount for " + entry.getKey());
            if (value > 0.0) copy.put(entry.getKey(), value);
        }
        moles = Map.copyOf(copy);
    }

    public double concentration(SpeciesId species)
    {
        return moles.getOrDefault(species, 0.0) / volumeL;
    }
}
