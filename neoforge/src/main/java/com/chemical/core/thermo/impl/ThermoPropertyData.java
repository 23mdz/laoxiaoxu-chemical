package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Locale;

/**
 * Immutable tier-1 property set for one species, with provenance attached to
 * every number. Loaders build these records; thermo models consume them.
 *
 * <p>Units are fixed by the core contract: J/mol, J/(mol K), K, Pa. Antoine
 * coefficients in the dataset use bar and kelvin:
 * {@code log10(P / bar) = A - B / (C + T / K)}; the model converts bar to Pa
 * exactly once (1 bar = 100000 Pa).</p>
 */
public record ThermoPropertyData(SpeciesId species,
                                 HeatCapacity liquidHeatCapacity,
                                 Antoine antoine,
                                 Vaporization vaporization,
                                 Formation formation)
{
    /** Reference temperature of every enthalpy integration in this package, K. */
    public static final double REFERENCE_TEMPERATURE_K = 298.15;

    public static final String CP_UNIT = "J/(mol*K)";
    public static final String ANTOINE_FORM = "log10(P_bar) = A - B/(C + T_K)";
    public static final String ANTOINE_UNIT = "log10(P/bar), T/K";
    public static final String VAPORIZATION_FORM = "linear_between_anchors";
    public static final String VAPORIZATION_UNIT = "J/mol";
    public static final String FORMATION_UNIT = "J/mol";

    public ThermoPropertyData
    {
        if (species == null) throw new IllegalArgumentException("species is required");
        if (liquidHeatCapacity == null) throw new IllegalArgumentException("liquidHeatCapacity is required");
        if (antoine == null) throw new IllegalArgumentException("antoine is required");
        if (vaporization == null) throw new IllegalArgumentException("vaporization is required");
        if (formation == null) throw new IllegalArgumentException("formation is required");
    }

    /** Constant or straight-line heat capacity: Cp = a + b*T (J/(mol K)). */
    public enum CpForm
    {
        CONSTANT,
        A_PLUS_BT
    }

    /** Liquid-phase heat capacity with a strict validity range. */
    public record HeatCapacity(CpForm form,
                               double a,
                               double b,
                               double validMinK,
                               double validMaxK,
                               String unit,
                               String source,
                               String uncertainty,
                               double confidence,
                               boolean estimate)
    {
        public HeatCapacity
        {
            if (form == null) throw new IllegalArgumentException("heat capacity form is required");
            requireFinite(a, "heat capacity a");
            requireFinite(b, "heat capacity b");
            requireRange(validMinK, validMaxK, "liquid heat capacity");
            requireUnit(unit, CP_UNIT, "liquid heat capacity");
            requireProvenance(source, uncertainty, confidence, "liquid heat capacity");
            if (form == CpForm.CONSTANT && b != 0.0)
                throw new IllegalArgumentException("constant heat capacity must have b = 0, got " + b);
        }

        public double cpJPerMolK(double temperatureK)
        {
            return form == CpForm.CONSTANT ? a : a + b * temperatureK;
        }

        public boolean covers(double temperatureK)
        {
            return Double.isFinite(temperatureK)
                    && temperatureK >= validMinK && temperatureK <= validMaxK;
        }

        public String validityRange()
        {
            return String.format(Locale.ROOT, "[%.3f, %.3f] K", validMinK, validMaxK);
        }
    }

    /**
     * Antoine vapour pressure fit. {@code T} is in kelvin and {@code P} in bar
     * inside the equation; the accessor returns pascals.
     */
    public record Antoine(double a,
                          double b,
                          double c,
                          double validMinK,
                          double validMaxK,
                          String unit,
                          String source,
                          String uncertainty,
                          double confidence,
                          boolean estimate)
    {
        public Antoine
        {
            requireFinite(a, "Antoine A");
            requireFinite(b, "Antoine B");
            requireFinite(c, "Antoine C");
            requireRange(validMinK, validMaxK, "Antoine");
            requireUnit(unit, ANTOINE_UNIT, "Antoine");
            requireProvenance(source, uncertainty, confidence, "Antoine");
            if (validMinK + c <= 0.0)
                throw new IllegalArgumentException("Antoine denominator C + T must stay positive over the validity range");
        }

        /** Saturation pressure in Pa, evaluated without range checking. */
        public double saturationPressurePa(double temperatureK)
        {
            double pBar = Math.pow(10.0, a - b / (c + temperatureK));
            return pBar * 1.0e5;
        }

        public boolean covers(double temperatureK)
        {
            return Double.isFinite(temperatureK)
                    && temperatureK >= validMinK && temperatureK <= validMaxK;
        }

        public String validityRange()
        {
            return String.format(Locale.ROOT, "[%.3f, %.3f] K", validMinK, validMaxK);
        }
    }

    /**
     * Vaporisation enthalpy as a piecewise-linear table between measured anchor
     * points. No extrapolation outside {@code [validMinK, validMaxK]}.
     */
    public record Vaporization(double[] anchorTemperaturesK,
                               double[] anchorLatentHeatJPerMol,
                               double validMinK,
                               double validMaxK,
                               String unit,
                               String source,
                               String uncertainty,
                               double confidence,
                               boolean estimate)
    {
        public Vaporization
        {
            if (anchorTemperaturesK == null || anchorLatentHeatJPerMol == null)
                throw new IllegalArgumentException("vaporisation anchors are required");
            if (anchorTemperaturesK.length != anchorLatentHeatJPerMol.length)
                throw new IllegalArgumentException("vaporisation anchor arrays have different lengths");
            if (anchorTemperaturesK.length < 2)
                throw new IllegalArgumentException("vaporisation needs at least two anchors");
            anchorTemperaturesK = anchorTemperaturesK.clone();
            anchorLatentHeatJPerMol = anchorLatentHeatJPerMol.clone();
            for (int i = 0; i < anchorTemperaturesK.length; i++)
            {
                requireFinite(anchorTemperaturesK[i], "vaporisation anchor temperature");
                requireFinite(anchorLatentHeatJPerMol[i], "vaporisation anchor enthalpy");
                if (anchorTemperaturesK[i] <= 0.0)
                    throw new IllegalArgumentException("vaporisation anchor temperature must be > 0 K");
                if (anchorLatentHeatJPerMol[i] <= 0.0)
                    throw new IllegalArgumentException("vaporisation anchor enthalpy must be > 0 J/mol");
                if (i > 0 && anchorTemperaturesK[i] <= anchorTemperaturesK[i - 1])
                    throw new IllegalArgumentException("vaporisation anchors must be strictly ascending");
            }
            requireRange(validMinK, validMaxK, "vaporisation");
            if (Math.abs(validMinK - anchorTemperaturesK[0]) > 1.0e-6
                    || Math.abs(validMaxK - anchorTemperaturesK[anchorTemperaturesK.length - 1]) > 1.0e-6)
                throw new IllegalArgumentException("vaporisation validity range must equal the anchor endpoints");
            requireUnit(unit, VAPORIZATION_UNIT, "vaporisation");
            requireProvenance(source, uncertainty, confidence, "vaporisation");
        }

        @Override
        public double[] anchorTemperaturesK()
        {
            return anchorTemperaturesK.clone();
        }

        @Override
        public double[] anchorLatentHeatJPerMol()
        {
            return anchorLatentHeatJPerMol.clone();
        }

        public int anchorCount()
        {
            return anchorTemperaturesK.length;
        }

        public boolean covers(double temperatureK)
        {
            return Double.isFinite(temperatureK)
                    && temperatureK >= validMinK && temperatureK <= validMaxK;
        }

        /** Latent heat at T by linear interpolation; caller must check {@link #covers(double)}. */
        public double latentHeatJPerMol(double temperatureK)
        {
            int upper = 1;
            while (upper < anchorTemperaturesK.length - 1 && temperatureK > anchorTemperaturesK[upper])
                upper++;
            int lower = upper - 1;
            double t0 = anchorTemperaturesK[lower];
            double t1 = anchorTemperaturesK[upper];
            double h0 = anchorLatentHeatJPerMol[lower];
            double h1 = anchorLatentHeatJPerMol[upper];
            return h0 + (h1 - h0) * (temperatureK - t0) / (t1 - t0);
        }

        /** Local d(latent heat)/dT, J/(mol K); caller must check {@link #covers(double)}. */
        public double slopeJPerMolK(double temperatureK)
        {
            int upper = 1;
            while (upper < anchorTemperaturesK.length - 1 && temperatureK > anchorTemperaturesK[upper])
                upper++;
            int lower = upper - 1;
            return (anchorLatentHeatJPerMol[upper] - anchorLatentHeatJPerMol[lower])
                    / (anchorTemperaturesK[upper] - anchorTemperaturesK[lower]);
        }

        public String validityRange()
        {
            return String.format(Locale.ROOT, "[%.3f, %.3f] K", validMinK, validMaxK);
        }
    }

    /** Liquid-phase standard enthalpy of formation (already part of H_ref). */
    public record Formation(double deltaHJPerMol,
                            Phase phase,
                            double referenceTemperatureK,
                            String unit,
                            String source,
                            String uncertainty,
                            double confidence,
                            boolean estimate)
    {
        public Formation
        {
            requireFinite(deltaHJPerMol, "formation enthalpy");
            if (phase != Phase.LIQUID)
                throw new IllegalArgumentException("tier-1 formation enthalpy is liquid-phase only, got " + phase);
            requireFinite(referenceTemperatureK, "formation reference temperature");
            if (Math.abs(referenceTemperatureK - REFERENCE_TEMPERATURE_K) > 1.0e-6)
                throw new IllegalArgumentException("formation reference temperature must be "
                        + REFERENCE_TEMPERATURE_K + " K");
            requireUnit(unit, FORMATION_UNIT, "formation enthalpy");
            requireProvenance(source, uncertainty, confidence, "formation enthalpy");
        }
    }

    private static void requireFinite(double value, String what)
    {
        if (!Double.isFinite(value))
            throw new IllegalArgumentException(what + " must be finite, got " + value);
    }

    private static void requireRange(double min, double max, String what)
    {
        requireFinite(min, what + " valid_min_k");
        requireFinite(max, what + " valid_max_k");
        if (min <= 0.0) throw new IllegalArgumentException(what + " valid_min_k must be > 0 K");
        if (max <= min) throw new IllegalArgumentException(what + " validity range must be ascending");
    }

    private static void requireUnit(String unit, String expected, String what)
    {
        if (unit == null || !unit.equals(expected))
            throw new IllegalArgumentException(what + " unit must be '" + expected + "', got '" + unit + "'");
    }

    private static void requireProvenance(String source, String uncertainty, double confidence, String what)
    {
        if (source == null || source.isBlank())
            throw new IllegalArgumentException(what + " source is required");
        if (uncertainty == null || uncertainty.isBlank())
            throw new IllegalArgumentException(what + " uncertainty is required");
        requireFinite(confidence, what + " confidence");
        if (confidence < 0.0 || confidence > 1.0)
            throw new IllegalArgumentException(what + " confidence must be within 0..1, got " + confidence);
    }
}
