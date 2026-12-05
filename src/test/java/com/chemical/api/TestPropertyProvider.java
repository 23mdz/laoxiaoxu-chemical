package com.chemical.api;

import com.chemical.core.species.SpeciesApi;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.OptionalDouble;

/**
 * Test extension: a finite property value registered through
 * {@code META-INF/services/com.chemical.core.species.SpeciesApi$PropertyProvider}.
 *
 * <p>Knows exactly one value: {@value #PROPERTY} of species
 * {@value #SPECIES_ID} between {@value #MIN_TEMPERATURE_K} and
 * {@value #MAX_TEMPERATURE_K} K. Everything else is absent, which the engine
 * treats as "unknown" rather than as a fabricated number.</p>
 */
public final class TestPropertyProvider implements SpeciesApi.PropertyProvider
{
    /** Species id this provider knows. */
    public static final String SPECIES_ID = "test.alpha";

    /** Property name this provider knows. */
    public static final String PROPERTY = "test.heat_capacity";

    /** Value returned for {@link #SPECIES_ID}/{@link #PROPERTY}. */
    public static final double VALUE = 75.3;

    /** Lower bound of the declared validity range. */
    public static final double MIN_TEMPERATURE_K = 250.0;

    /** Upper bound of the declared validity range. */
    public static final double MAX_TEMPERATURE_K = 400.0;

    /** Required by ServiceLoader. */
    public TestPropertyProvider()
    {
    }

    @Override
    public OptionalDouble property(SpeciesId species, String property,
                                   double temperatureK, double pressurePa)
    {
        if (species == null || !SPECIES_ID.equals(species.value())) return OptionalDouble.empty();
        if (!PROPERTY.equals(property)) return OptionalDouble.empty();
        if (!Double.isFinite(temperatureK)
                || temperatureK < MIN_TEMPERATURE_K || temperatureK > MAX_TEMPERATURE_K)
        {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(VALUE);
    }
}
