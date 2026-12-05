package com.chemical.core.sandbox;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Applicability metadata of a reaction template.
 *
 * <p>Conditions are metadata, not an automatic predictor: the sandbox does not
 * decide whether a reaction "would happen". A caller (later the reaction
 * engine) can query {@link #permits(double, double)} before applying a template.
 * Unbounded limits are represented by {@link Double#NaN}.</p>
 */
public record ReactionConditions(double minTemperatureK,
                                 double maxTemperatureK,
                                 double minPressurePa,
                                 double maxPressurePa,
                                 String catalyst,
                                 String note)
{
    public ReactionConditions
    {
        if (Double.isFinite(minTemperatureK) && Double.isFinite(maxTemperatureK)
                && maxTemperatureK < minTemperatureK)
            throw new SandboxException("temperature window is inverted: " + minTemperatureK + ".." + maxTemperatureK);
        if (Double.isFinite(minPressurePa) && minPressurePa < 0)
            throw new SandboxException("minimum pressure must be >= 0, got " + minPressurePa);
        if (Double.isFinite(maxPressurePa) && maxPressurePa < 0)
            throw new SandboxException("maximum pressure must be >= 0, got " + maxPressurePa);
        if (Double.isFinite(minPressurePa) && Double.isFinite(maxPressurePa) && maxPressurePa < minPressurePa)
            throw new SandboxException("pressure window is inverted: " + minPressurePa + ".." + maxPressurePa);
        catalyst = catalyst == null ? "" : catalyst.trim();
        note = note == null ? "" : note.trim();
    }

    public static ReactionConditions unbounded()
    {
        return new ReactionConditions(Double.NaN, Double.NaN, Double.NaN, Double.NaN, "", "");
    }

    public static ReactionConditions temperature(double minTemperatureK, double maxTemperatureK)
    {
        return new ReactionConditions(minTemperatureK, maxTemperatureK, Double.NaN, Double.NaN, "", "");
    }

    public ReactionConditions withCatalyst(String value)
    {
        return new ReactionConditions(minTemperatureK, maxTemperatureK, minPressurePa, maxPressurePa, value, note);
    }

    public ReactionConditions withPressure(double min, double max)
    {
        return new ReactionConditions(minTemperatureK, maxTemperatureK, min, max, catalyst, note);
    }

    public ReactionConditions withNote(String value)
    {
        return new ReactionConditions(minTemperatureK, maxTemperatureK, minPressurePa, maxPressurePa, catalyst, value);
    }

    public boolean permits(double temperatureK, double pressurePa)
    {
        if (!Double.isFinite(temperatureK)) return false;
        if (Double.isFinite(minTemperatureK) && temperatureK < minTemperatureK) return false;
        if (Double.isFinite(maxTemperatureK) && temperatureK > maxTemperatureK) return false;
        boolean pressureConstrained = Double.isFinite(minPressurePa) || Double.isFinite(maxPressurePa);
        if (pressureConstrained)
        {
            if (!Double.isFinite(pressurePa)) return false;
            if (Double.isFinite(minPressurePa) && pressurePa < minPressurePa) return false;
            if (Double.isFinite(maxPressurePa) && pressurePa > maxPressurePa) return false;
        }
        return true;
    }

    public String describe()
    {
        List<String> parts = new ArrayList<>();
        if (Double.isFinite(minTemperatureK) && Double.isFinite(maxTemperatureK))
            parts.add(String.format(Locale.ROOT, "T %.1f..%.1f K", minTemperatureK, maxTemperatureK));
        else if (Double.isFinite(minTemperatureK))
            parts.add(String.format(Locale.ROOT, "T >= %.1f K", minTemperatureK));
        else if (Double.isFinite(maxTemperatureK))
            parts.add(String.format(Locale.ROOT, "T <= %.1f K", maxTemperatureK));
        else
            parts.add("T unbounded");
        if (Double.isFinite(minPressurePa) && Double.isFinite(maxPressurePa))
            parts.add(String.format(Locale.ROOT, "P %.0f..%.0f Pa", minPressurePa, maxPressurePa));
        else if (Double.isFinite(minPressurePa))
            parts.add(String.format(Locale.ROOT, "P >= %.0f Pa", minPressurePa));
        else if (Double.isFinite(maxPressurePa))
            parts.add(String.format(Locale.ROOT, "P <= %.0f Pa", maxPressurePa));
        if (!catalyst.isEmpty()) parts.add("catalyst " + catalyst);
        if (!note.isEmpty()) parts.add(note);
        return String.join("; ", parts);
    }

    @Override
    public String toString()
    {
        return describe();
    }
}
