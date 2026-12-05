package com.chemical.reaction.route;

import java.util.Set;

/**
 * Optional condition constraints applied to every step of a route query.
 *
 * <p>The route graph is a stoichiometric graph: it says "these steps can make
 * the target". A filter narrows it to steps the caller could actually run, for
 * example "at 80 C", "in water" or "using a reactor vessel". A step with no
 * declared constraint always passes; a step that declares a window must be
 * compatible with the requested environment.</p>
 *
 * @param temperatureC        vessel temperature, degrees Celsius (null = don't filter)
 * @param ph                  aqueous pH (null = don't filter)
 * @param solvent             solvent medium the caller wants to use (null = don't filter)
 * @param availableVesselFlags flags the caller's apparatus offers (empty = don't filter)
 */
public record RouteFilter(Double temperatureC, Double ph, String solvent, Set<String> availableVesselFlags)
{
    /** No constraint at all. */
    public static final RouteFilter ANY = new RouteFilter(null, null, null, Set.of());

    public RouteFilter
    {
        availableVesselFlags = availableVesselFlags == null
                ? Set.of() : Set.copyOf(availableVesselFlags);
        solvent = solvent == null || solvent.isBlank() ? null : solvent.trim();
    }

    public boolean hasConstraints()
    {
        return temperatureC != null || ph != null || solvent != null || !availableVesselFlags.isEmpty();
    }

    /** True when the step's declared window can run under this filter. */
    public boolean accepts(RouteStep step)
    {
        if (step == null) return false;
        RouteConditions conditions = step.conditions();
        if (temperatureC != null && !conditions.allowsTemperature(temperatureC)) return false;
        if (ph != null && !conditions.allowsPh(ph)) return false;
        if (solvent != null && !conditions.solventIds().isEmpty()
                && conditions.solventIds().stream().noneMatch(id -> id.equalsIgnoreCase(solvent)))
            return false;
        if (!availableVesselFlags.isEmpty())
        {
            for (String flag : conditions.vesselFlags())
                if (!availableVesselFlags.contains(flag)) return false;
        }
        return true;
    }

    /** English description, e.g. {@code "at 80 C in water"}; empty for {@link #ANY}. */
    public String describe()
    {
        StringBuilder sb = new StringBuilder();
        if (temperatureC != null) sb.append("at ").append(number(temperatureC)).append(" C");
        if (ph != null)
        {
            if (sb.length() > 0) sb.append(", ");
            sb.append("pH ").append(number(ph));
        }
        if (solvent != null)
        {
            if (sb.length() > 0) sb.append(", ");
            sb.append("solvent ").append(solvent);
        }
        if (!availableVesselFlags.isEmpty())
        {
            if (sb.length() > 0) sb.append(", ");
            sb.append("flags ").append(String.join("/", new java.util.TreeSet<>(availableVesselFlags)));
        }
        return sb.toString();
    }

    private static String number(double value)
    {
        if (value == Math.rint(value) && Math.abs(value) < 1.0e9)
            return Long.toString((long) value);
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }
}
