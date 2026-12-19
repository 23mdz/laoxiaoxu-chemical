package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;

import java.util.OptionalDouble;

/**
 * Table-backed heat capacity model. Tier-1 provides liquid/AQUEOUS data only;
 * other phases and out-of-range temperatures return empty so callers can decide
 * how to fail. No value is ever clamped to the edge of a table.
 */
public final class TableHeatCapacityModel implements ThermoApi.HeatCapacityModel
{
    private final ThermoProperties properties;

    public TableHeatCapacityModel(ThermoProperties properties)
    {
        if (properties == null) throw new IllegalArgumentException("thermo properties are required");
        this.properties = properties;
    }

    @Override
    public OptionalDouble cpJPerMolK(SpeciesId species, Phase phase, double temperatureK)
    {
        if (species == null || phase == null) return OptionalDouble.empty();
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0) return OptionalDouble.empty();
        Phase normalized = ThermoPhaseUtil.normalize(phase);
        if (normalized != Phase.LIQUID) return OptionalDouble.empty();
        return properties.find(species)
                .map(ThermoPropertyData::liquidHeatCapacity)
                .filter(cp -> cp.covers(temperatureK))
                .map(cp -> OptionalDouble.of(cp.cpJPerMolK(temperatureK)))
                .orElseGet(OptionalDouble::empty);
    }

    /** Exposed for the enthalpy/energy services that need the provenance record. */
    public OptionalDouble cpJPerMolK(ThermoPropertyData data, Phase phase, double temperatureK)
    {
        if (data == null) return OptionalDouble.empty();
        if (ThermoPhaseUtil.normalize(phase) != Phase.LIQUID) return OptionalDouble.empty();
        ThermoPropertyData.HeatCapacity cp = data.liquidHeatCapacity();
        return cp.covers(temperatureK) ? OptionalDouble.of(cp.cpJPerMolK(temperatureK)) : OptionalDouble.empty();
    }
}
