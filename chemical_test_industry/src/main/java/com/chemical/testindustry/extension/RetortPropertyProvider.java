package com.chemical.testindustry.extension;

import com.chemical.core.species.SpeciesApi.PropertyProvider;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.testindustry.TestIndustryIds;

import java.util.OptionalDouble;

/**
 * Cross-mod property extension: adds the addon property
 * {@code testindustry_distillability} to Chemical's built-in water species and
 * to its namespaced ownership projection ({@code chemical:water}). This is a
 * genuine runtime extension of an existing Chemical substance using only the
 * public property-provider mechanism.
 */
public final class RetortPropertyProvider implements PropertyProvider
{
    @Override
    public OptionalDouble property(SpeciesId species, String property,
                                   double temperatureK, double pressurePa)
    {
        if (species == null || property == null) return OptionalDouble.empty();
        if (!TestIndustryIds.PROPERTY_DISTILLABILITY.equals(property)) return OptionalDouble.empty();
        String id = species.value();
        if (!TestIndustryIds.BUILTIN_WATER_SPECIES.equals(id)
                && !TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID.equals(id))
            return OptionalDouble.empty();
        // A simple, documented temperature response: full distillability in the
        // liquid water window, reduced outside it; no other property is claimed.
        boolean liquidWindow = temperatureK >= 273.15 && temperatureK <= 373.15;
        return OptionalDouble.of(liquidWindow ? 1.0 : 0.25);
    }
}
