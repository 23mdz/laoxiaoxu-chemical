package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalDouble;

/**
 * Aqueous composition in mol/kg solvent. This is a computed view of a
 * container/stream; it is never a second inventory and is never persisted.
 */
public final class ElectrolyteSolution
{
    private final IonicCatalog catalog;
    private final Map<SpeciesId, Double> moles;
    private final double solventMassKg;
    private final double temperatureK;
    private final double pressurePa;
    private final ActivityModel activityModel;

    public ElectrolyteSolution(IonicCatalog catalog, Map<SpeciesId, Double> moles,
                               double solventMassKg, double temperatureK,
                               double pressurePa, ActivityModel activityModel)
    {
        if (catalog == null) throw new IllegalArgumentException("catalog is required");
        if (moles == null) throw new IllegalArgumentException("moles are required");
        if (!(solventMassKg > 0.0) || !Double.isFinite(solventMassKg))
            throw new IllegalArgumentException("solvent mass must be finite and > 0 kg");
        if (!(temperatureK > 0.0) || !Double.isFinite(temperatureK))
            throw new IllegalArgumentException("temperature must be finite and > 0 K");
        if (!(pressurePa > 0.0) || !Double.isFinite(pressurePa))
            throw new IllegalArgumentException("pressure must be finite and > 0 Pa");
        if (activityModel == null) throw new IllegalArgumentException("activity model is required");
        Map<SpeciesId, Double> copy = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : moles.entrySet())
        {
            if (entry.getKey() == null) throw new IllegalArgumentException("null species");
            double amount = entry.getValue() == null ? 0.0 : entry.getValue();
            if (!Double.isFinite(amount) || amount < 0.0)
                throw new IllegalArgumentException("negative/non-finite amount for " + entry.getKey());
            if (amount > 0.0) copy.put(entry.getKey(), amount);
        }
        this.catalog = catalog;
        this.moles = Map.copyOf(copy);
        this.solventMassKg = solventMassKg;
        this.temperatureK = temperatureK;
        this.pressurePa = pressurePa;
        this.activityModel = activityModel;
    }

    public double molality(SpeciesId species)
    {
        return moles.getOrDefault(species, 0.0) / solventMassKg;
    }

    public double ionicStrengthMolPerKg()
    {
        double sum = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : moles.entrySet())
        {
            int charge = chargeOf(entry.getKey());
            double m = entry.getValue() / solventMassKg;
            sum += m * charge * charge;
        }
        return 0.5 * sum;
    }

    public double totalChargeEq()
    {
        double sum = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : moles.entrySet())
            sum += chargeOf(entry.getKey()) * (entry.getValue() / solventMassKg);
        return sum;
    }

    public double electroneutralityResidual()
    {
        double absolute = 0.0;
        double scale = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : moles.entrySet())
        {
            double contribution = Math.abs(chargeOf(entry.getKey())) * (entry.getValue() / solventMassKg);
            absolute += contribution;
            scale += contribution;
        }
        if (scale == 0.0) return 0.0;
        return Math.abs(totalChargeEq()) / Math.max(1e-12, scale);
    }

    public OptionalDouble activityCoefficient(SpeciesId species)
    {
        int charge = chargeOf(species);
        ActivityModel.Result result = activityModel.log10Gamma(
                species, charge, ionicStrengthMolPerKg(), temperatureK);
        if (result.status() == ActivityModel.Status.MODEL_RANGE
                || result.status() == ActivityModel.Status.UNSUPPORTED)
            return OptionalDouble.empty();
        return OptionalDouble.of(Math.pow(10.0, result.log10Gamma()));
    }

    public OptionalDouble hydrogenActivity()
    {
        SpeciesId hydrogen = new SpeciesId("hydrogen_ion");
        double m = molality(hydrogen);
        if (m <= 0.0) return OptionalDouble.empty();
        OptionalDouble gamma = activityCoefficient(hydrogen);
        return gamma.isPresent() ? OptionalDouble.of(m * gamma.getAsDouble()) : OptionalDouble.empty();
    }

    public OptionalDouble pH()
    {
        OptionalDouble activity = hydrogenActivity();
        if (activity.isEmpty() || activity.getAsDouble() <= 0.0) return OptionalDouble.empty();
        return OptionalDouble.of(-Math.log10(activity.getAsDouble()));
    }

    public int chargeOf(SpeciesId species)
    {
        OptionalDouble descriptor = catalog.formalCharge(species).isPresent()
                ? OptionalDouble.of(catalog.formalCharge(species).getAsInt())
                : OptionalDouble.empty();
        if (descriptor.isPresent()) return (int) descriptor.getAsDouble();
        return 0;
    }

    public IonicCatalog catalog()
    {
        return catalog;
    }

    public Map<SpeciesId, Double> moles()
    {
        return moles;
    }

    public double solventMassKg()
    {
        return solventMassKg;
    }

    public double temperatureK()
    {
        return temperatureK;
    }

    public double pressurePa()
    {
        return pressurePa;
    }

    public ActivityModel activityModel()
    {
        return activityModel;
    }
}
