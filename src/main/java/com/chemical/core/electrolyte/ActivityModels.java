package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;

/** Built-in activity models. Both are deliberately small and range-checked. */
public final class ActivityModels
{
    private ActivityModels()
    {
    }

    /** Gamma = 1 for every species; water activity is explicitly unsupported. */
    public static ActivityModel ideal()
    {
        return Ideal.INSTANCE;
    }

    /**
     * Davies equation, log10(gamma) = -A z^2 (sqrt(I)/(1+sqrt(I)) - 0.2 I).
     * A is fixed at 0.509 (298.15 K); validity is the first-version 0..0.1
     * mol/kg range plus an approximate 0.1..0.5 range.
     */
    public static ActivityModel davies()
    {
        return Davies.INSTANCE;
    }

    private enum Ideal implements ActivityModel
    {
        INSTANCE;

        private static final Validity VALIDITY =
                new Validity(0.0, Double.POSITIVE_INFINITY, 0.0, Double.POSITIVE_INFINITY,
                        true, "ideal solution; no activity correction");

        @Override
        public String id()
        {
            return "ideal";
        }

        @Override
        public Validity validity()
        {
            return VALIDITY;
        }

        @Override
        public Result log10Gamma(SpeciesId species, int charge,
                                 double ionicStrengthMolPerKg, double temperatureK)
        {
            return new Result(0.0, Status.OK, "ideal model");
        }

        @Override
        public WaterActivity waterActivity(ElectrolyteSolution solution)
        {
            return new WaterActivity(Double.NaN, Status.UNSUPPORTED,
                    "ideal model does not define water activity");
        }
    }

    private enum Davies implements ActivityModel
    {
        INSTANCE;

        private static final double A = 0.509;
        private static final Validity VALIDITY =
                new Validity(0.0, 0.5, 273.15, 323.15, false,
                        "validated only up to 0.1 mol/kg; 0.1-0.5 is approximate");

        @Override
        public String id()
        {
            return "davies";
        }

        @Override
        public Validity validity()
        {
            return VALIDITY;
        }

        @Override
        public Result log10Gamma(SpeciesId species, int charge,
                                 double ionicStrengthMolPerKg, double temperatureK)
        {
            if (!Double.isFinite(ionicStrengthMolPerKg) || ionicStrengthMolPerKg < 0.0)
                return new Result(0.0, Status.MODEL_RANGE, "negative/non-finite ionic strength");
            if (temperatureK < VALIDITY.minTemperatureK() || temperatureK > VALIDITY.maxTemperatureK())
                return new Result(0.0, Status.MODEL_RANGE, "temperature outside Davies range");
            if (ionicStrengthMolPerKg > VALIDITY.maxIonicStrength())
                return new Result(0.0, Status.MODEL_RANGE, "ionic strength above 0.5 mol/kg");
            if (charge == 0)
                return new Result(0.0, Status.OK, "neutral species");

            double sqrtI = Math.sqrt(ionicStrengthMolPerKg);
            double log = -A * charge * charge * (sqrtI / (1.0 + sqrtI) - 0.2 * ionicStrengthMolPerKg);
            Status status = ionicStrengthMolPerKg <= 0.1 ? Status.OK : Status.APPROXIMATE;
            String note = ionicStrengthMolPerKg <= 0.1
                    ? "validated range"
                    : "approximate: 0.1-0.5 mol/kg not validated for every system";
            return new Result(log, status, note);
        }

        @Override
        public WaterActivity waterActivity(ElectrolyteSolution solution)
        {
            return new WaterActivity(Double.NaN, Status.UNSUPPORTED,
                    "Davies log-gamma is not a complete water-activity model");
        }
    }
}
