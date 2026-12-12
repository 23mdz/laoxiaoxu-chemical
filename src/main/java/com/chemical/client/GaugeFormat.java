package com.chemical.client;

import com.chemical.container.IChemicalContainer;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * P2.9: formatting core of the world gauge overlay.
 *
 * <p>Pure Java on purpose: the overlay renderer, the JUnit test and any future
 * HUD code share exactly one text layout, and the layout can be verified
 * without booting Minecraft.</p>
 *
 * <p>Display contract (first version):</p>
 * <pre>
 * T  xx.x °C
 * P  xxx kPa
 * 纯度 xx%
 * </pre>
 * <p>Unavailable readings fall back to {@code --}: an empty container has no
 * purity, and a non-finite temperature/pressure is treated as unavailable
 * instead of rendering {@code NaN}.</p>
 */
public final class GaugeFormat
{
    /** Attachment id of the thermometer variant. */
    public static final String THERMOMETER = "thermometer";
    /** Family id saved for a gauge stack without an explicit variant. */
    public static final String GAUGE = "gauge";
    /** Placeholder for a reading that cannot be shown. */
    public static final String NONE = "--";
    /** Purity label (zh_cn wording is the in-world wording of P2.9 v1). */
    public static final String PURITY_LABEL = "\u7eaf\u5ea6";

    private GaugeFormat()
    {
    }

    /**
     * True when a mounted attachment list contains the thermometer variant or
     * the bare {@link #GAUGE} family id. Other gauge variants (hydrometer,
     * saccharimeter) measure something else and do not show this readout.
     */
    public static boolean hasTemperatureGauge(List<String> attachments)
    {
        if (attachments == null) return false;
        for (String id : attachments)
        {
            if (id == null) continue;
            if (THERMOMETER.equals(id) || GAUGE.equals(id)) return true;
        }
        return false;
    }

    /** The three display lines, in render order. */
    public static List<String> lines(IChemicalContainer container, double pressureKpa)
    {
        return List.of(temperatureLine(container.getTemperature()),
                pressureLine(pressureKpa),
                purityLine(container));
    }

    /** {@code T  xx.x °C}. */
    public static String temperatureLine(double celsius)
    {
        return "T  " + temperature(celsius) + " \u00b0C";
    }

    /** {@code P  xxx kPa}. */
    public static String pressureLine(double kpa)
    {
        return "P  " + pressure(kpa) + " kPa";
    }

    /** {@code 纯度 xx%}, or {@code 纯度 --} when the container is empty. */
    public static String purityLine(IChemicalContainer container)
    {
        return purityLine(averagePurity(container));
    }

    /** {@code 纯度 xx%}, or {@code 纯度 --} when the average is NaN. */
    public static String purityLine(double averagePurity)
    {
        return PURITY_LABEL + " " + purity(averagePurity);
    }

    /**
     * Mass-weighted mean purity of every substance in the container, 0..1.
     * Returns NaN when the container is null or holds nothing, so callers can
     * render {@code --} instead of inventing a value.
     */
    public static double averagePurity(IChemicalContainer container)
    {
        if (container == null) return Double.NaN;
        return averagePurity(container.getContents(), container::getPurity);
    }

    /**
     * Testable core of {@link #averagePurity(IChemicalContainer)}: masses in
     * grams per substance id, purities resolved through {@code purityOf}.
     * Non-positive or non-finite masses are ignored; purities are clamped to
     * 0..1 so a malformed container cannot render over 100 %.
     */
    public static double averagePurity(Map<String, Double> contents, ToDoubleFunction<String> purityOf)
    {
        if (contents == null || purityOf == null) return Double.NaN;
        double weighted = 0.0;
        double total = 0.0;
        for (Map.Entry<String, Double> entry : contents.entrySet())
        {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            double grams = entry.getValue();
            if (!Double.isFinite(grams) || grams <= 0.0) continue;
            double assay = purityOf.applyAsDouble(entry.getKey());
            if (!Double.isFinite(assay)) continue;
            weighted += grams * Math.max(0.0, Math.min(1.0, assay));
            total += grams;
        }
        return total > 0.0 ? weighted / total : Double.NaN;
    }

    /** One-decimal temperature value, or {@link #NONE}. */
    static String temperature(double celsius)
    {
        return Double.isFinite(celsius) ? String.format(Locale.ROOT, "%.1f", celsius) : NONE;
    }

    /** Integer kPa value (negative pressures clamp to 0), or {@link #NONE}. */
    static String pressure(double kpa)
    {
        if (!Double.isFinite(kpa)) return NONE;
        return Long.toString(Math.round(Math.max(0.0, kpa)));
    }

    /** Integer percentage (0..100), or {@link #NONE}. */
    static String purity(double fraction)
    {
        if (!Double.isFinite(fraction)) return NONE;
        long percent = Math.round(Math.max(0.0, Math.min(1.0, fraction)) * 100.0);
        return percent + "%";
    }
}
