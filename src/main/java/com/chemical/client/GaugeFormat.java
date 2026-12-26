package com.chemical.client;

import com.chemical.chemistry.diagnostics.DeviceStatus;
import com.chemical.container.IChemicalContainer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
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
 * <p>V3.2: the temperature and pressure suffixes and values follow
 * {@link UnitPreferences} (K/°C/°F, kPa/bar/atm); the purity line is
 * dimensionless and unchanged.</p>
 * <p>V10.2: two additions. {@link DisplayMode#HUMAN} keeps the V3.2 format;
 * {@link DisplayMode#NERD} renders the same canonical reading as Kelvin and
 * kPa with two decimals. The optional safety lines are built from
 * {@link DeviceStatus} rows, filtered to
 * {@link DeviceStatus#alwaysVisible()} (pressure/poisoning/any critical) and
 * always rendered before the three readings, so a hazard can never be pushed
 * off the first disclosure layer. UX-017 adds a message/action overload so an
 * always-visible row can show "what happened" followed by "what to do".</p>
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

    /** The three display lines with a caller-localized purity label. */
    public static List<String> lines(IChemicalContainer container, double pressureKpa,
                                     String purityLabel)
    {
        return List.of(temperatureLine(container.getTemperature()),
                pressureLine(pressureKpa),
                purityLine(container, purityLabel));
    }

    /**
     * V10.2: always-visible safety lines (top) followed by the three readings.
     * Safety lines are deduplicated by their formatted text so a refresh can
     * never stack the same hazard twice.
     */
    public static List<String> lines(IChemicalContainer container, double pressureKpa,
                                     List<DeviceStatus> statuses)
    {
        List<String> lines = new ArrayList<>(safetyLines(statuses));
        lines.addAll(lines(container, pressureKpa));
        return List.copyOf(lines);
    }

    /**
     * V10.2: compact, language-independent text for the always-visible status
     * rows. Call {@link #safetyLines(List, Function)} to translate the
     * {@link DeviceStatus#messageKey()} for the player.
     */
    public static List<String> safetyLines(List<DeviceStatus> statuses)
    {
        return safetyLines(statuses, GaugeFormat::safetyLine);
    }

    /**
     * V10.2: always-visible status rows in input order (the input is already
     * safety-first, see {@code DeviceDiagnostics.ORDER}), each formatted by
     * {@code text}. Non-visible rows (blocked/starved warnings) stay out of the
     * gauge panel; blank results are dropped, and the result is deduplicated.
     */
    public static List<String> safetyLines(List<DeviceStatus> statuses,
                                           Function<DeviceStatus, String> text)
    {
        if (statuses == null || statuses.isEmpty() || text == null) return List.of();
        List<String> lines = new ArrayList<>(statuses.size());
        for (DeviceStatus status : statuses)
        {
            if (status == null || !status.alwaysVisible()) continue;
            String line = text.apply(status);
            if (line == null || line.isBlank() || lines.contains(line)) continue;
            lines.add(line);
        }
        return List.copyOf(lines);
    }

    /**
     * UX-017: always-visible status rows as message/action pairs. Each kept
     * status contributes its {@code messageKey} text ("what happened") and then
     * its {@code actionKey} text ("what to do"); hidden rows stay out of the
     * gauge panel. Lines are still filtered for blanks and deduplicated, so an
     * action can never repeat either a message or another action. The
     * two-argument overload above keeps its message-only behaviour.
     */
    public static List<String> safetyLines(List<DeviceStatus> statuses,
                                           Function<DeviceStatus, String> message,
                                           Function<DeviceStatus, String> action)
    {
        if (statuses == null || statuses.isEmpty() || message == null) return List.of();
        List<String> lines = new ArrayList<>(statuses.size() * 2);
        for (DeviceStatus status : statuses)
        {
            if (status == null || !status.alwaysVisible()) continue;
            addLine(lines, message.apply(status));
            if (action != null) addLine(lines, action.apply(status));
        }
        return List.copyOf(lines);
    }

    /** Appends one safety line unless it is blank or already shown. */
    private static void addLine(List<String> lines, String line)
    {
        if (line == null || line.isBlank() || lines.contains(line)) return;
        lines.add(line);
    }

    /** Pure fallback text of one safety row, e.g. {@code ! reactor OVERPRESSURE}. */
    public static String safetyLine(DeviceStatus status)
    {
        if (status == null) return "";
        return "! " + status.kind().id() + " " + status.fault().name();
    }

    /** {@code T  xx.x °C} (V3.2: value and suffix follow {@link UnitPreferences}). */
    public static String temperatureLine(double celsius)
    {
        return temperatureLine(celsius, UnitPreferences.displayMode());
    }

    /**
     * V10.2: {@code T  xx.x °C} in {@link DisplayMode#HUMAN}, or the same
     * canonical reading as {@code 358.15 K} in {@link DisplayMode#NERD}.
     */
    public static String temperatureLine(double celsius, DisplayMode mode)
    {
        double kelvin = UnitPreferences.kelvinFromCelsius(celsius);
        if (mode == DisplayMode.NERD) return "T  " + siTemperature(kelvin);
        return "T  " + UnitPreferences.formatTemperature(kelvin);
    }

    /** {@code P  xxx kPa} (V3.2: value and suffix follow {@link UnitPreferences}). */
    public static String pressureLine(double kpa)
    {
        return pressureLine(kpa, UnitPreferences.displayMode());
    }

    /**
     * V10.2: {@code P  xxx kPa} in {@link DisplayMode#HUMAN}, or the canonical
     * kPa reading with two decimals in {@link DisplayMode#NERD}.
     */
    public static String pressureLine(double kpa, DisplayMode mode)
    {
        if (mode == DisplayMode.NERD) return "P  " + siPressure(kpa);
        return "P  " + UnitPreferences.formatPressure(kpa);
    }

    /** {@code 358.15 K} (SI layer), or {@code -- K} for a non-finite reading. */
    public static String siTemperature(double kelvin)
    {
        if (!Double.isFinite(kelvin)) return NONE + " K";
        return String.format(Locale.ROOT, "%.2f K", kelvin);
    }

    /** {@code 101.33 kPa} (SI layer), or {@code -- kPa} for a non-finite reading. */
    public static String siPressure(double kpa)
    {
        if (!Double.isFinite(kpa)) return NONE + " kPa";
        return String.format(Locale.ROOT, "%.2f kPa", Math.max(0.0, kpa));
    }

    /** {@code <label> xx%} using the default purity label, or {@code <label> --} when empty. */
    public static String purityLine(IChemicalContainer container)
    {
        return purityLine(averagePurity(container));
    }

    /** {@code <label> xx%} using a caller-localized label. */
    public static String purityLine(IChemicalContainer container, String purityLabel)
    {
        return purityLine(averagePurity(container), purityLabel);
    }

    /** {@code <label> xx%}, or {@code <label> --} when the average is NaN. */
    public static String purityLine(double averagePurity)
    {
        return PURITY_LABEL + " " + purity(averagePurity);
    }

    /** {@code <label> xx%}, or {@code <label> --} when the average is NaN. */
    public static String purityLine(double averagePurity, String purityLabel)
    {
        String label = purityLabel == null || purityLabel.isBlank() ? PURITY_LABEL : purityLabel;
        return label + " " + purity(averagePurity);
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

    /** Integer percentage (0..100), or {@link #NONE}. */
    static String purity(double fraction)
    {
        if (!Double.isFinite(fraction)) return NONE;
        long percent = Math.round(Math.max(0.0, Math.min(1.0, fraction)) * 100.0);
        return percent + "%";
    }
}
