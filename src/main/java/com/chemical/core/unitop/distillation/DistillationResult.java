package com.chemical.core.unitop.distillation;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable evidence snapshot of one distillation solve.
 *
 * <p>All values are core units (mol/s, K, Pa, W, J/mol). NaN is used only for
 * quantities that could not be computed (energy data unavailable, or a failed
 * solve); it is never silently replaced by a plausible-looking number.</p>
 *
 * <p>Model statement (P3.5-3a): simplified equilibrium stages with constant
 * molar overflow (CMO), stage-wise bubble point, a total condenser that is
 * <b>not</b> one of the N stages, and an independent partial-vapourisation
 * reboiler boundary that is also not one of the N stages. Total VLE boundaries
 * are therefore {@code N + 1}. This is <b>not</b> a rigorous MESH model: Qc/Qr
 * are post-solve energy boundaries and the overall energy residual is a
 * consistency diagnostic, not a constraint.</p>
 */
public final class DistillationResult
{
    private final String code;
    private final String message;
    private final boolean converged;
    private final List<String> warnings;
    private final int stageCount;
    private final int feedStage;
    private final int balanceBoundaryCount;
    private final double feedMolarFlow;
    private final double distillateFlow;
    private final double bottomsFlow;
    private final double refluxLiquidFlow;
    private final double rectifyingVapourFlow;
    private final double strippingLiquidFlow;
    private final double strippingVapourFlow;
    private final double q;
    private final List<Stage> stages;
    private final Map<SpeciesId, Double> distillateComposition;
    private final Map<SpeciesId, Double> bottomsComposition;
    private final Map<SpeciesId, Double> reboilerVapourComposition;
    private final double distillateTemperatureK;
    private final double bottomsTemperatureK;
    private final double condenserDutyW;
    private final double reboilerDutyW;
    private final double energyResidualW;
    private final double relativeEnergyResidual;
    private final boolean energyAvailable;
    private final double temperatureResidual;
    private final double compositionResidual;
    private final double materialResidual;
    private final double overallMaterialResidual;
    private final double normalisationResidual;
    private final double bubbleResidual;
    private final double maxAbsSumXMinusOne;
    private final double maxAbsSumYMinusOne;
    private final int iterations;
    private final int fallbackCount;
    private final double minimumDamping;
    private final boolean monotoneProfile;
    private final boolean compositionExtrapolation;
    private final int traceZeroed;
    private final List<SpeciesId> nonVolatileSpecies;
    private final Double azeotropeLightMoleFraction;
    private final Double azeotropeTemperatureK;
    private final boolean feedPressureMismatch;

    DistillationResult(String code,
                       String message,
                       boolean converged,
                       List<String> warnings,
                       int stageCount,
                       int feedStage,
                       int balanceBoundaryCount,
                       double feedMolarFlow,
                       double distillateFlow,
                       double bottomsFlow,
                       double refluxLiquidFlow,
                       double rectifyingVapourFlow,
                       double strippingLiquidFlow,
                       double strippingVapourFlow,
                       double q,
                       List<Stage> stages,
                       Map<SpeciesId, Double> distillateComposition,
                       Map<SpeciesId, Double> bottomsComposition,
                       Map<SpeciesId, Double> reboilerVapourComposition,
                       double distillateTemperatureK,
                       double bottomsTemperatureK,
                       double condenserDutyW,
                       double reboilerDutyW,
                       double energyResidualW,
                       double relativeEnergyResidual,
                       boolean energyAvailable,
                       double temperatureResidual,
                       double compositionResidual,
                       double materialResidual,
                       double overallMaterialResidual,
                       double normalisationResidual,
                       double bubbleResidual,
                       double maxAbsSumXMinusOne,
                       double maxAbsSumYMinusOne,
                       int iterations,
                       int fallbackCount,
                       double minimumDamping,
                       boolean monotoneProfile,
                       boolean compositionExtrapolation,
                       int traceZeroed,
                       List<SpeciesId> nonVolatileSpecies,
                       Double azeotropeLightMoleFraction,
                       Double azeotropeTemperatureK,
                       boolean feedPressureMismatch)
    {
        this.code = code;
        this.message = message == null ? "" : message;
        this.converged = converged;
        this.warnings = List.copyOf(warnings);
        this.stageCount = stageCount;
        this.feedStage = feedStage;
        this.balanceBoundaryCount = balanceBoundaryCount;
        this.feedMolarFlow = feedMolarFlow;
        this.distillateFlow = distillateFlow;
        this.bottomsFlow = bottomsFlow;
        this.refluxLiquidFlow = refluxLiquidFlow;
        this.rectifyingVapourFlow = rectifyingVapourFlow;
        this.strippingLiquidFlow = strippingLiquidFlow;
        this.strippingVapourFlow = strippingVapourFlow;
        this.q = q;
        this.stages = List.copyOf(stages);
        this.distillateComposition = Map.copyOf(distillateComposition);
        this.bottomsComposition = Map.copyOf(bottomsComposition);
        this.reboilerVapourComposition = Map.copyOf(reboilerVapourComposition);
        this.distillateTemperatureK = distillateTemperatureK;
        this.bottomsTemperatureK = bottomsTemperatureK;
        this.condenserDutyW = condenserDutyW;
        this.reboilerDutyW = reboilerDutyW;
        this.energyResidualW = energyResidualW;
        this.relativeEnergyResidual = relativeEnergyResidual;
        this.energyAvailable = energyAvailable;
        this.temperatureResidual = temperatureResidual;
        this.compositionResidual = compositionResidual;
        this.materialResidual = materialResidual;
        this.overallMaterialResidual = overallMaterialResidual;
        this.normalisationResidual = normalisationResidual;
        this.bubbleResidual = bubbleResidual;
        this.maxAbsSumXMinusOne = maxAbsSumXMinusOne;
        this.maxAbsSumYMinusOne = maxAbsSumYMinusOne;
        this.iterations = iterations;
        this.fallbackCount = fallbackCount;
        this.minimumDamping = minimumDamping;
        this.monotoneProfile = monotoneProfile;
        this.compositionExtrapolation = compositionExtrapolation;
        this.traceZeroed = traceZeroed;
        this.nonVolatileSpecies = List.copyOf(nonVolatileSpecies);
        this.azeotropeLightMoleFraction = azeotropeLightMoleFraction;
        this.azeotropeTemperatureK = azeotropeTemperatureK;
        this.feedPressureMismatch = feedPressureMismatch;
    }

    /** Structured failure with no product values; used by the solver and the device adapter. */
    static DistillationResult failure(String code, String message)
    {
        return new DistillationResult(code, message, false, List.of(), 0, 0, 0,
                Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                Double.NaN, List.of(), Map.of(), Map.of(), Map.of(), Double.NaN, Double.NaN,
                Double.NaN, Double.NaN, Double.NaN, Double.NaN, false,
                Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                0, 0, Double.NaN, false, false, 0, List.of(), null, null, false);
    }

    /** One equilibrium boundary inside the column (index 1 = top stage, N = bottom stage). */
    public record Stage(int index,
                        Map<SpeciesId, Double> liquidMoleFractions,
                        Map<SpeciesId, Double> vapourMoleFractions,
                        double temperatureK,
                        double liquidFlowMolPerSecond,
                        double vapourFlowMolPerSecond)
    {
        public Stage
        {
            if (index < 1) throw new IllegalArgumentException("stage index must be >= 1, got " + index);
            liquidMoleFractions = Map.copyOf(liquidMoleFractions);
            vapourMoleFractions = Map.copyOf(vapourMoleFractions);
            if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
                throw new IllegalArgumentException("stage temperature must be finite and > 0 K");
        }
    }

    public String code()
    {
        return code;
    }

    public String message()
    {
        return message;
    }

    public boolean converged()
    {
        return converged;
    }

    public List<String> warnings()
    {
        return warnings;
    }

    public int stageCount()
    {
        return stageCount;
    }

    public int feedStage()
    {
        return feedStage;
    }

    /** Number of VLE boundaries = N equilibrium stages + the independent reboiler. */
    public int balanceBoundaryCount()
    {
        return balanceBoundaryCount;
    }

    public double feedMolarFlow()
    {
        return feedMolarFlow;
    }

    public double distillateFlow()
    {
        return distillateFlow;
    }

    public double bottomsFlow()
    {
        return bottomsFlow;
    }

    public double refluxLiquidFlow()
    {
        return refluxLiquidFlow;
    }

    public double rectifyingVapourFlow()
    {
        return rectifyingVapourFlow;
    }

    public double strippingLiquidFlow()
    {
        return strippingLiquidFlow;
    }

    public double strippingVapourFlow()
    {
        return strippingVapourFlow;
    }

    public double q()
    {
        return q;
    }

    public List<Stage> stages()
    {
        return stages;
    }

    public Map<SpeciesId, Double> distillateComposition()
    {
        return distillateComposition;
    }

    public Map<SpeciesId, Double> bottomsComposition()
    {
        return bottomsComposition;
    }

    public Map<SpeciesId, Double> reboilerVapourComposition()
    {
        return reboilerVapourComposition;
    }

    public double distillateTemperatureK()
    {
        return distillateTemperatureK;
    }

    public double bottomsTemperatureK()
    {
        return bottomsTemperatureK;
    }

    /** Condenser heat flow, W; negative = heat removed from the column. */
    public double condenserDutyW()
    {
        return condenserDutyW;
    }

    /** Reboiler heat flow, W; positive = heat added to the column. */
    public double reboilerDutyW()
    {
        return reboilerDutyW;
    }

    public double energyResidualW()
    {
        return energyResidualW;
    }

    public double relativeEnergyResidual()
    {
        return relativeEnergyResidual;
    }

    public boolean energyAvailable()
    {
        return energyAvailable;
    }

    public double temperatureResidual()
    {
        return temperatureResidual;
    }

    public double compositionResidual()
    {
        return compositionResidual;
    }

    /** Maximum per-stage component material residual over the whole column, mol/s. */
    public double materialResidual()
    {
        return materialResidual;
    }

    /** Maximum overall component balance residual, mol/s. */
    public double overallMaterialResidual()
    {
        return overallMaterialResidual;
    }

    /** Maximum per-stage normalisation deviation |sum(x) - 1| before the final normalisation. */
    public double normalisationResidual()
    {
        return normalisationResidual;
    }

    /** Maximum bubble-point residual |sum(K_i x_i) - 1| at the final composition. */
    public double bubbleResidual()
    {
        return bubbleResidual;
    }

    public double maxAbsSumXMinusOne()
    {
        return maxAbsSumXMinusOne;
    }

    public double maxAbsSumYMinusOne()
    {
        return maxAbsSumYMinusOne;
    }

    public int iterations()
    {
        return iterations;
    }

    public int fallbackCount()
    {
        return fallbackCount;
    }

    public double minimumDamping()
    {
        return minimumDamping;
    }

    /** True when x_1 > x_2 > ... > x_N > x_B for the light key (below the azeotrope). */
    public boolean monotoneProfile()
    {
        return monotoneProfile;
    }

    /** Warning flag: a stage/product lies outside the declared activity-model fit range. */
    public boolean compositionExtrapolation()
    {
        return compositionExtrapolation;
    }

    public int traceZeroed()
    {
        return traceZeroed;
    }

    public List<SpeciesId> nonVolatileSpecies()
    {
        return nonVolatileSpecies;
    }

    /** Binary azeotrope light-component mole fraction at the column pressure, or null. */
    public Double azeotropeLightMoleFraction()
    {
        return azeotropeLightMoleFraction;
    }

    public Double azeotropeTemperatureK()
    {
        return azeotropeTemperatureK;
    }

    public boolean feedPressureMismatch()
    {
        return feedPressureMismatch;
    }

    /** Light component of a binary feed (largest distillate enrichment), or null for C != 2. */
    public SpeciesId lightComponent()
    {
        SpeciesId best = null;
        double bestValue = Double.NEGATIVE_INFINITY;
        for (Map.Entry<SpeciesId, Double> entry : distillateComposition.entrySet())
        {
            if (entry.getValue() > bestValue)
            {
                bestValue = entry.getValue();
                best = entry.getKey();
            }
        }
        return best;
    }

    /** Mole-fraction summary in the species order of the given composition map. */
    public String compositionSummary()
    {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<SpeciesId, Double> entry : new LinkedHashMap<>(distillateComposition).entrySet())
        {
            if (builder.length() > 0) builder.append(", ");
            builder.append(entry.getKey().value()).append("=")
                    .append(String.format(Locale.ROOT, "%.6f", entry.getValue()));
        }
        return builder.toString();
    }

    /** One-line diagnostic with the key numbers; used by device messages and debug output. */
    public String summary()
    {
        if (!converged)
            return code + ": " + message;
        return String.format(Locale.ROOT,
                "converged in %d iterations (fallbacks %d): D=%.6f B=%.6f mol/s, distillate %s, bottoms %s, "
                        + "T_D=%.3f K T_B=%.3f K, Qc=%.3f kW Qr=%.3f kW, eps_E=%.3f, "
                        + "residuals rT=%.2e rx=%.2e rM=%.2e rAll=%.2e rN=%.2e",
                iterations, fallbackCount, distillateFlow, bottomsFlow, compositionSummary(),
                summaryOf(bottomsComposition), distillateTemperatureK, bottomsTemperatureK,
                condenserDutyW / 1000.0, reboilerDutyW / 1000.0, relativeEnergyResidual,
                temperatureResidual, compositionResidual, materialResidual, overallMaterialResidual,
                normalisationResidual);
    }

    private static String summaryOf(Map<SpeciesId, Double> composition)
    {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
        {
            if (builder.length() > 0) builder.append(", ");
            builder.append(entry.getKey().value()).append("=")
                    .append(String.format(Locale.ROOT, "%.6f", entry.getValue()));
        }
        return builder.toString();
    }
}
