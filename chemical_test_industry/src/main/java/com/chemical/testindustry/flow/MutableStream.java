package com.chemical.testindustry.flow;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal pure-Java {@code MutableMaterialStream} used by the addon's own
 * solver. The Chemical contract exposes only stream interfaces; the shipped
 * implementations are internal, so a third-party solver implements the
 * public interface itself (recorded as a developer-experience gap in
 * an internal acceptance sample).
 */
public final class MutableStream implements MutableMaterialStream
{
    /** Default temperature, K. */
    public static final double DEFAULT_TEMPERATURE_K = 298.15;
    /** Default pressure, Pa. */
    public static final double DEFAULT_PRESSURE_PA = 101_325.0;
    private static final double ZERO = 1.0e-15;

    private final LinkedHashMap<SpeciesId, Double> flows = new LinkedHashMap<>();
    private double temperatureK = DEFAULT_TEMPERATURE_K;
    private double pressurePa = DEFAULT_PRESSURE_PA;
    private Phase phase = Phase.LIQUID;

    @Override
    public SpeciesId speciesAt(int index)
    {
        return new ArrayList<>(flows.keySet()).get(index);
    }

    @Override
    public int componentCount()
    {
        return flows.size();
    }

    @Override
    public double molarFlow(SpeciesId species)
    {
        if (species == null) throw new IllegalArgumentException("species");
        return flows.getOrDefault(species, 0.0);
    }

    @Override
    public double totalMolarFlow()
    {
        double total = 0.0;
        for (double flow : flows.values()) total += flow;
        return total;
    }

    @Override
    public Collection<SpeciesId> components()
    {
        return List.copyOf(flows.keySet());
    }

    @Override
    public double temperatureK()
    {
        return temperatureK;
    }

    @Override
    public double pressurePa()
    {
        return pressurePa;
    }

    @Override
    public Phase phase()
    {
        return phase;
    }

    @Override
    public void setMolarFlow(SpeciesId species, double molPerSecond)
    {
        requireSpecies(species);
        if (!Double.isFinite(molPerSecond) || molPerSecond < 0.0)
            throw new IllegalArgumentException("molar flow must be finite and >= 0, got " + molPerSecond);
        if (molPerSecond <= ZERO) flows.remove(species);
        else flows.put(species, molPerSecond);
    }

    @Override
    public void addMolarFlow(SpeciesId species, double molPerSecond)
    {
        requireSpecies(species);
        if (!Double.isFinite(molPerSecond))
            throw new IllegalArgumentException("molar flow must be finite, got " + molPerSecond);
        double next = flows.getOrDefault(species, 0.0) + molPerSecond;
        if (next < -1.0e-12)
            throw new IllegalArgumentException("molar flow must not become negative: " + next);
        if (next <= ZERO) flows.remove(species);
        else flows.put(species, next);
    }

    @Override
    public void setTemperatureK(double kelvin)
    {
        if (!Double.isFinite(kelvin) || !(kelvin > 0.0))
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + kelvin);
        temperatureK = kelvin;
    }

    @Override
    public void setPressurePa(double pascals)
    {
        if (!Double.isFinite(pascals) || pascals < 0.0)
            throw new IllegalArgumentException("pressure must be finite and >= 0 Pa, got " + pascals);
        pressurePa = pascals;
    }

    @Override
    public void setPhase(Phase newPhase)
    {
        if (newPhase == null) throw new IllegalArgumentException("phase");
        phase = newPhase;
    }

    @Override
    public void clear()
    {
        flows.clear();
    }

    private static void requireSpecies(SpeciesId species)
    {
        if (species == null) throw new IllegalArgumentException("species");
    }

}
