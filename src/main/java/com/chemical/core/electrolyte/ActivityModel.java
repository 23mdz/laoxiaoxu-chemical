package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;

/**
 * Activity-coefficient and water-activity models used by the aqueous
 * speciation solver. Implementations must state their validity range and must
 * never pretend to be validated outside it.
 */
public interface ActivityModel
{
    String id();

    Validity validity();

    Result log10Gamma(SpeciesId species, int charge,
                      double ionicStrengthMolPerKg, double temperatureK);

    WaterActivity waterActivity(ElectrolyteSolution solution);

    enum Status
    {
        OK,
        APPROXIMATE,
        MODEL_RANGE,
        UNSUPPORTED
    }

    record Validity(double minIonicStrength, double maxIonicStrength,
                    double minTemperatureK, double maxTemperatureK,
                    boolean validated, String note)
    {
        public Validity
        {
            if (!(minIonicStrength >= 0.0) || !(maxIonicStrength >= minIonicStrength))
                throw new IllegalArgumentException("invalid ionic-strength range");
            if (!(minTemperatureK >= 0.0) || !(maxTemperatureK >= minTemperatureK))
                throw new IllegalArgumentException("invalid temperature range");
            note = note == null ? "" : note;
        }
    }

    record Result(double log10Gamma, Status status, String note)
    {
        public Result
        {
            if (!Double.isFinite(log10Gamma))
                throw new IllegalArgumentException("log10Gamma must be finite");
            if (status == null) throw new IllegalArgumentException("status is required");
            note = note == null ? "" : note;
        }
    }

    record WaterActivity(double activity, Status status, String note)
    {
        public WaterActivity
        {
            if (status != Status.UNSUPPORTED && !Double.isFinite(activity))
                throw new IllegalArgumentException("water activity must be finite");
            note = note == null ? "" : note;
        }
    }
}
