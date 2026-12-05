package com.chemical.core.unitop.distillation;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable inputs for one distillation-column solve.
 *
 * <p>This is the pure-Java view used by {@link DistillationSolver}, the device
 * adapter and the offline D scan. The two degrees of freedom are the distillate
 * molar flow {@code D} and the reflux ratio {@code R = L_r / D}; the bottoms flow
 * is always derived as {@code B = F - D}. {@code D} has <b>no default</b>: the
 * standard-case D* is passed in by the case fixture and the runtime device
 * requires the {@code distillate_flow} parameter, so no hidden separation ratio
 * can leak into the model.</p>
 *
 * <p>Units are core SI: mol/s, K, Pa. Validation of physical feasibility is the
 * solver's job (it returns a structured diagnostic); this builder only rejects
 * nulls and obviously unusable objects.</p>
 */
public final class DistillationInput
{
    private final double feedMolarFlow;
    private final Map<SpeciesId, Double> feedMoleFractions;
    private final double feedTemperatureK;
    private final double feedPressurePa;
    private final double pressurePa;
    private final int stageCount;
    private final int feedStage;
    private final double refluxRatio;
    private final double distillateFlow;
    private final double temperatureToleranceK;
    private final double compositionTolerance;
    private final double materialTolerance;
    private final double energyTolerance;
    private final int maxOuterIterations;
    private final boolean requireEnergy;
    private final boolean allowIdealFallback;
    private final Double activityFitMinMoleFraction;
    private final Double activityFitMaxMoleFraction;

    private DistillationInput(Builder builder)
    {
        this.feedMolarFlow = builder.feedMolarFlow;
        this.feedMoleFractions = Map.copyOf(builder.feedMoleFractions);
        this.feedTemperatureK = builder.feedTemperatureK;
        this.feedPressurePa = builder.feedPressurePa;
        this.pressurePa = builder.pressurePa;
        this.stageCount = builder.stageCount;
        this.feedStage = builder.feedStage;
        this.refluxRatio = builder.refluxRatio;
        this.distillateFlow = builder.distillateFlow;
        this.temperatureToleranceK = builder.temperatureToleranceK;
        this.compositionTolerance = builder.compositionTolerance;
        this.materialTolerance = builder.materialTolerance;
        this.energyTolerance = builder.energyTolerance;
        this.maxOuterIterations = builder.maxOuterIterations;
        this.requireEnergy = builder.requireEnergy;
        this.allowIdealFallback = builder.allowIdealFallback;
        this.activityFitMinMoleFraction = builder.activityFitMinMoleFraction;
        this.activityFitMaxMoleFraction = builder.activityFitMaxMoleFraction;
    }

    public static Builder builder()
    {
        return new Builder();
    }

    public double feedMolarFlow()
    {
        return feedMolarFlow;
    }

    public Map<SpeciesId, Double> feedMoleFractions()
    {
        return feedMoleFractions;
    }

    /** Feed temperature, K (used to derive the thermal state q). */
    public double feedTemperatureK()
    {
        return feedTemperatureK;
    }

    /** Feed-stream pressure, Pa; recorded for the mismatch flag, never used for the VLE. */
    public double feedPressurePa()
    {
        return feedPressurePa;
    }

    /** Column pressure, Pa (one value for every stage). */
    public double pressurePa()
    {
        return pressurePa;
    }

    /** Number of equilibrium stages inside the column; the total condenser is not counted. */
    public int stageCount()
    {
        return stageCount;
    }

    /** 1-based feed stage, counted from the top. */
    public int feedStage()
    {
        return feedStage;
    }

    /** Reflux ratio R = L_r / D. */
    public double refluxRatio()
    {
        return refluxRatio;
    }

    /** Distillate molar flow D, mol/s. Required, no default. */
    public double distillateFlow()
    {
        return distillateFlow;
    }

    public double temperatureToleranceK()
    {
        return temperatureToleranceK;
    }

    public double compositionTolerance()
    {
        return compositionTolerance;
    }

    /** Material-closure threshold, mol/s (default 1e-8 * F). */
    public double materialTolerance()
    {
        return materialTolerance;
    }

    public double energyTolerance()
    {
        return energyTolerance;
    }

    public int maxOuterIterations()
    {
        return maxOuterIterations;
    }

    /** When true, Qc/Qr/R_E are mandatory and missing enthalpy data fail the solve. */
    public boolean requireEnergy()
    {
        return requireEnergy;
    }

    /** Debug-only ideal gamma = 1 fallback; the standard case never sets this. */
    public boolean allowIdealFallback()
    {
        return allowIdealFallback;
    }

    /** Lower bound of the activity-model fitted composition range, or null when not declared. */
    public Double activityFitMinMoleFraction()
    {
        return activityFitMinMoleFraction;
    }

    /** Upper bound of the activity-model fitted composition range, or null when not declared. */
    public Double activityFitMaxMoleFraction()
    {
        return activityFitMaxMoleFraction;
    }

    public Builder toBuilder()
    {
        Builder builder = new Builder();
        builder.feedMolarFlow = feedMolarFlow;
        builder.feedMoleFractions = new LinkedHashMap<>(feedMoleFractions);
        builder.feedTemperatureK = feedTemperatureK;
        builder.feedPressurePa = feedPressurePa;
        builder.pressurePa = pressurePa;
        builder.stageCount = stageCount;
        builder.feedStage = feedStage;
        builder.refluxRatio = refluxRatio;
        builder.distillateFlow = distillateFlow;
        builder.temperatureToleranceK = temperatureToleranceK;
        builder.compositionTolerance = compositionTolerance;
        builder.materialTolerance = materialTolerance;
        builder.energyTolerance = energyTolerance;
        builder.maxOuterIterations = maxOuterIterations;
        builder.requireEnergy = requireEnergy;
        builder.allowIdealFallback = allowIdealFallback;
        builder.activityFitMinMoleFraction = activityFitMinMoleFraction;
        builder.activityFitMaxMoleFraction = activityFitMaxMoleFraction;
        return builder;
    }

    /** Mutable builder with the P3.5-3a defaults. */
    public static final class Builder
    {
        private double feedMolarFlow = Double.NaN;
        private Map<SpeciesId, Double> feedMoleFractions = new LinkedHashMap<>();
        private double feedTemperatureK = Double.NaN;
        private double feedPressurePa = 101_325.0;
        private double pressurePa = 101_325.0;
        private int stageCount = 10;
        private int feedStage = 5;
        private double refluxRatio = 2.0;
        private double distillateFlow = Double.NaN;
        private double temperatureToleranceK = 1.0e-6;
        private double compositionTolerance = 1.0e-8;
        private double materialTolerance = 1.0e-8;
        private double energyTolerance = 0.05;
        private int maxOuterIterations = 300;
        private boolean requireEnergy = false;
        private boolean allowIdealFallback = false;
        private Double activityFitMinMoleFraction;
        private Double activityFitMaxMoleFraction;

        private Builder()
        {
        }

        public Builder feed(double totalMolarFlow, Map<SpeciesId, Double> moleFractions)
        {
            this.feedMolarFlow = totalMolarFlow;
            this.feedMoleFractions = new LinkedHashMap<>(Objects.requireNonNull(moleFractions, "mole fractions"));
            return this;
        }

        public Builder feedTemperatureK(double kelvin)
        {
            this.feedTemperatureK = kelvin;
            return this;
        }

        public Builder feedPressurePa(double pascals)
        {
            this.feedPressurePa = pascals;
            return this;
        }

        public Builder pressurePa(double pascals)
        {
            this.pressurePa = pascals;
            return this;
        }

        public Builder stageCount(int stages)
        {
            this.stageCount = stages;
            return this;
        }

        public Builder feedStage(int stage)
        {
            this.feedStage = stage;
            return this;
        }

        public Builder refluxRatio(double ratio)
        {
            this.refluxRatio = ratio;
            return this;
        }

        public Builder distillateFlow(double molPerSecond)
        {
            this.distillateFlow = molPerSecond;
            return this;
        }

        public Builder temperatureToleranceK(double kelvin)
        {
            this.temperatureToleranceK = kelvin;
            return this;
        }

        public Builder compositionTolerance(double tolerance)
        {
            this.compositionTolerance = tolerance;
            return this;
        }

        public Builder materialTolerance(double tolerance)
        {
            this.materialTolerance = tolerance;
            return this;
        }

        public Builder energyTolerance(double tolerance)
        {
            this.energyTolerance = tolerance;
            return this;
        }

        public Builder maxOuterIterations(int iterations)
        {
            this.maxOuterIterations = iterations;
            return this;
        }

        public Builder requireEnergy(boolean required)
        {
            this.requireEnergy = required;
            return this;
        }

        public Builder allowIdealFallback(boolean allowed)
        {
            this.allowIdealFallback = allowed;
            return this;
        }

        public Builder activityFitMoleFractionRange(double minimum, double maximum)
        {
            this.activityFitMinMoleFraction = minimum;
            this.activityFitMaxMoleFraction = maximum;
            return this;
        }

        public DistillationInput build()
        {
            if (feedMoleFractions == null || feedMoleFractions.isEmpty())
                throw new IllegalArgumentException("feed composition is required");
            for (Map.Entry<SpeciesId, Double> entry : feedMoleFractions.entrySet())
            {
                if (entry.getKey() == null) throw new IllegalArgumentException("feed composition has a null species");
                if (entry.getValue() == null)
                    throw new IllegalArgumentException("feed composition for " + entry.getKey() + " is null");
            }
            return new DistillationInput(this);
        }
    }
}
