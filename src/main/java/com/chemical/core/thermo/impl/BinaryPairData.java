package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Locale;

/**
 * One binary pair's tier-1.5 liquid-activity data: NRTL (or explicitly ideal)
 * parameters for both directions, the non-randomness factor, the validity
 * window and the provenance of the fitted set. All numbers are documented in
 * {@code data/chemical/properties/binary/*.json}.
 */
public record BinaryPairData(SpeciesId first,
                             SpeciesId second,
                             Model model,
                             double alpha,
                             double validMinK,
                             double validMaxK,
                             NrtlDirection firstToSecond,
                             NrtlDirection secondToFirst,
                             FitProvenance fit,
                             String source,
                             String uncertainty,
                             double confidence,
                             boolean estimate)
{
    public enum Model
    {
        NRTL,
        IDEAL
    }

    public BinaryPairData
    {
        if (first == null || second == null) throw new IllegalArgumentException("binary pair species are required");
        if (first.equals(second))
            throw new IllegalArgumentException("binary pair needs two different species, got " + first);
        if (model == null) throw new IllegalArgumentException("binary pair model is required");
        if (!Double.isFinite(alpha) || alpha <= 0.0 || alpha > 1.0)
            throw new IllegalArgumentException("NRTL alpha must be within (0, 1], got " + alpha);
        if (!Double.isFinite(validMinK) || !Double.isFinite(validMaxK)
                || validMinK <= 0.0 || validMaxK <= validMinK)
            throw new IllegalArgumentException("binary pair validity range must be finite and ascending");
        if (firstToSecond == null || secondToFirst == null)
            throw new IllegalArgumentException("binary pair must carry both directions");
        if (fit == null) throw new IllegalArgumentException("binary pair fit provenance is required");
        if (source == null || source.isBlank()) throw new IllegalArgumentException("binary pair source is required");
        if (uncertainty == null || uncertainty.isBlank())
            throw new IllegalArgumentException("binary pair uncertainty is required");
        if (!Double.isFinite(confidence) || confidence < 0.0 || confidence > 1.0)
            throw new IllegalArgumentException("binary pair confidence must be within 0..1, got " + confidence);
        if (model == Model.IDEAL
                && (firstToSecond.a() != 0.0 || firstToSecond.b() != 0.0
                || secondToFirst.a() != 0.0 || secondToFirst.b() != 0.0))
            throw new IllegalArgumentException("ideal pair must carry tau = 0 in both directions");
    }

    public boolean covers(double temperatureK)
    {
        return Double.isFinite(temperatureK) && temperatureK >= validMinK && temperatureK <= validMaxK;
    }

    /** tau_ij for direction first -> second. */
    public double tauFirstToSecond(double temperatureK)
    {
        return firstToSecond.tau(temperatureK);
    }

    /** tau_ij for direction second -> first. */
    public double tauSecondToFirst(double temperatureK)
    {
        return secondToFirst.tau(temperatureK);
    }

    public String pairLabel()
    {
        return first.value() + "/" + second.value();
    }

    public String validityRange()
    {
        return String.format(Locale.ROOT, "[%.4f, %.4f] K", validMinK, validMaxK);
    }

    /** How the parameters were obtained: fitted set, ideal baseline or provisional estimate. */
    public record FitProvenance(String kind,
                                String source,
                                int pointCount,
                                String method,
                                String residual,
                                String uncertainty,
                                double confidence,
                                boolean estimate)
    {
        public FitProvenance
        {
            if (kind == null || kind.isBlank()) throw new IllegalArgumentException("fit kind is required");
            if (source == null || source.isBlank()) throw new IllegalArgumentException("fit source is required");
            if (pointCount < 0) throw new IllegalArgumentException("fit point count must be >= 0, got " + pointCount);
            if (method == null || method.isBlank()) throw new IllegalArgumentException("fit method is required");
            if (residual == null || residual.isBlank()) throw new IllegalArgumentException("fit residual is required");
            if (uncertainty == null || uncertainty.isBlank())
                throw new IllegalArgumentException("fit uncertainty is required");
            if (!Double.isFinite(confidence) || confidence < 0.0 || confidence > 1.0)
                throw new IllegalArgumentException("fit confidence must be within 0..1, got " + confidence);
        }
    }
}
