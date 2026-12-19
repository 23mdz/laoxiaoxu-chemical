package com.chemical.neoforge;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * V20 P4b: immutable {@link NeoVesselView} snapshot used by tests, the
 * compiler's compile-time screen and the {@code all} network design point.
 */
public record NeoVessel(Map<String, Double> contentsGrams,
                        double temperatureC,
                        boolean heated,
                        boolean stirred,
                        boolean sealed,
                        Set<String> vesselFlags,
                        double volumeLitres,
                        double pressureKpa,
                        Map<String, Double> purities) implements NeoVesselView
{
    public static final double STANDARD_PRESSURE_KPA = 101.325;
    public static final String FLAG_REACTOR = "REACTOR";
    public static final String FLAG_MIXES = "MIXES";
    public static final String FLAG_EVAPORATES = "EVAPORATES";
    public static final String FLAG_DRIES = "DRIES";
    public static final String FLAG_ELECTROLYSES = "ELECTROLYSES";
    /** Design temperature of the {@code all} network: a heated, stirred reactor at 100 C. */
    public static final double DESIGN_TEMPERATURE_C = 100.0;

    public NeoVessel
    {
        Map<String, Double> contents = new LinkedHashMap<>();
        if (contentsGrams != null)
            for (Map.Entry<String, Double> entry : contentsGrams.entrySet())
            {
                if (entry.getKey() == null || entry.getKey().isBlank()) continue;
                Double value = entry.getValue();
                if (value == null || !Double.isFinite(value) || value < 0.0) continue;
                if (value > 0.0) contents.put(entry.getKey(), value);
            }
        contentsGrams = Collections.unmodifiableMap(contents);
        vesselFlags = vesselFlags == null
                ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(vesselFlags));
        if (!Double.isFinite(temperatureC)) temperatureC = 25.0;
        if (!Double.isFinite(volumeLitres) || volumeLitres <= 0.0) volumeLitres = 1.0;
        if (!Double.isFinite(pressureKpa) || pressureKpa < 0.0) pressureKpa = STANDARD_PRESSURE_KPA;
        Map<String, Double> assays = new LinkedHashMap<>();
        if (purities != null)
            for (Map.Entry<String, Double> entry : purities.entrySet())
            {
                if (entry.getKey() == null || entry.getKey().isBlank()) continue;
                Double value = entry.getValue();
                if (value != null && Double.isFinite(value))
                    assays.put(entry.getKey(), Math.max(0.0, Math.min(1.0, value)));
            }
        purities = Collections.unmodifiableMap(assays);
    }

    public static NeoVessel of(Map<String, Double> contentsGrams, double temperatureC,
                               Set<String> vesselFlags, boolean heated, boolean stirred, boolean sealed)
    {
        return new NeoVessel(contentsGrams, temperatureC, heated, stirred, sealed, vesselFlags,
                1.0, STANDARD_PRESSURE_KPA, Map.of());
    }

    /** Ambient glassware at 25 C, not heated/stirred/sealed. */
    public static NeoVessel ambient()
    {
        return new NeoVessel(Map.of(), 25.0, false, false, false, Set.of(), 1.0,
                STANDARD_PRESSURE_KPA, Map.of());
    }

    /** The P4b {@code all} network design point: heated, stirred, sealed reactor at 100 C. */
    public static NeoVessel reactorDesign()
    {
        return new NeoVessel(Map.of(), DESIGN_TEMPERATURE_C, true, true, true,
                Set.of(FLAG_REACTOR, FLAG_MIXES), 1.0, STANDARD_PRESSURE_KPA, Map.of());
    }

    public NeoVessel withContents(Map<String, Double> contents)
    {
        return new NeoVessel(contents, temperatureC, heated, stirred, sealed, vesselFlags,
                volumeLitres, pressureKpa, purities);
    }

    public NeoVessel withTemperatureC(double celsius)
    {
        return new NeoVessel(contentsGrams, celsius, heated, stirred, sealed, vesselFlags,
                volumeLitres, pressureKpa, purities);
    }

    public NeoVessel withPurities(Map<String, Double> assays)
    {
        return new NeoVessel(contentsGrams, temperatureC, heated, stirred, sealed, vesselFlags,
                volumeLitres, pressureKpa, assays);
    }

    public NeoVessel withPurity(String speciesId, double purity)
    {
        Map<String, Double> assays = new LinkedHashMap<>(purities);
        assays.put(speciesId, purity);
        return withPurities(assays);
    }

    public NeoVessel withFlags(Set<String> flags)
    {
        return new NeoVessel(contentsGrams, temperatureC, heated, stirred, sealed, flags,
                volumeLitres, pressureKpa, purities);
    }

    public NeoVessel withCapabilities(boolean heatedValue, boolean stirredValue, boolean sealedValue)
    {
        return new NeoVessel(contentsGrams, temperatureC, heatedValue, stirredValue, sealedValue,
                vesselFlags, volumeLitres, pressureKpa, purities);
    }
}
