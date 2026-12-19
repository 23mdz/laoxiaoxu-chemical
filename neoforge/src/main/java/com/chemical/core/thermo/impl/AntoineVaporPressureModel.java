package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;

import java.util.Locale;
import java.util.OptionalDouble;

/**
 * Antoine saturation pressure model.
 *
 * <p>Data convention (documented in every dataset entry and in
 * {@link ThermoPropertyData#ANTOINE_UNIT}): {@code log10(P / bar) = A - B / (C + T / K)}.
 * This class converts the bar result to pascals (1 bar = 100000 Pa) exactly
 * once. The coefficients are correlations, not exact experimental points; the
 * dataset's uncertainty text states the deviation for each species.</p>
 */
public final class AntoineVaporPressureModel implements ThermoApi.VaporPressureModel
{
    private final ThermoProperties properties;

    public AntoineVaporPressureModel(ThermoProperties properties)
    {
        if (properties == null) throw new IllegalArgumentException("thermo properties are required");
        this.properties = properties;
    }

    @Override
    public OptionalDouble saturationPressurePa(SpeciesId species, double temperatureK)
    {
        if (species == null) return OptionalDouble.empty();
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0) return OptionalDouble.empty();
        return properties.find(species)
                .map(ThermoPropertyData::antoine)
                .filter(antoine -> antoine.covers(temperatureK))
                .map(antoine -> OptionalDouble.of(antoine.saturationPressurePa(temperatureK)))
                .orElseGet(OptionalDouble::empty);
    }

    /**
     * Range-checked lookup for VLE solvers: throws instead of returning empty so
     * the failure names the species, property and requested temperature.
     */
    public double requireSaturationPressurePa(SpeciesId species, double temperatureK)
    {
        if (species == null) throw new IllegalArgumentException("species is required");
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + temperatureK);
        ThermoPropertyData data = properties.require(species);
        ThermoPropertyData.Antoine antoine = data.antoine();
        if (!antoine.covers(temperatureK))
            throw MissingThermoDataException.of(species, "Antoine saturation pressure",
                    String.format(Locale.ROOT, "T = %.4f K is outside the declared validity range %s; "
                            + "refusing to extrapolate", temperatureK, antoine.validityRange()));
        return antoine.saturationPressurePa(temperatureK);
    }
}
