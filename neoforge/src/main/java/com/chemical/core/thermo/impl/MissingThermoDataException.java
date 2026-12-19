package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.SpeciesId;

/**
 * The requested species/property/temperature combination is not covered by the
 * tier-1 dataset. Callers must treat this as a hard failure: no default value,
 * no clamp to the edge of the validity range and no extrapolation.
 */
public final class MissingThermoDataException extends ThermoException
{
    private static final long serialVersionUID = 1L;

    private final SpeciesId species;
    private final String property;

    public MissingThermoDataException(String message)
    {
        super(message);
        this.species = null;
        this.property = null;
    }

    private MissingThermoDataException(SpeciesId species, String property, String message)
    {
        super(message);
        this.species = species;
        this.property = property;
    }

    public static MissingThermoDataException of(SpeciesId species, String property, String detail)
    {
        String message = species == null
                ? "missing " + property + ": " + detail
                : "missing " + property + " for species '" + species.value() + "': " + detail;
        return new MissingThermoDataException(species, property, message);
    }

    /** Species that triggered the failure, or {@code null} when not species-specific. */
    public SpeciesId species()
    {
        return species;
    }

    /** Property name that triggered the failure, or {@code null}. */
    public String property()
    {
        return property;
    }
}
