package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;

/**
 * Tier-1 vapour/liquid equilibrium: ideal Raoult's law with Antoine saturation
 * pressures, {@code P = sum_i x_i * Psat_i(T)} for the bubble point and
 * {@code P = 1 / sum_i (y_i / Psat_i(T))} for the dew point. The isothermal
 * flash solves Rachford-Rice for the vapour fraction.
 *
 * <p>Compositions are normalised by the model. Missing species data,
 * temperatures outside the declared Antoine range and non-bracketed operating
 * points fail explicitly ({@link MissingThermoDataException},
 * {@link VleConvergenceException}); nothing is extrapolated or clamped. A
 * single-phase flash has no split and raises {@link SinglePhaseFlashException}
 * rather than inventing x = y = z.</p>
 */
public final class RaoultVleModel implements ThermoApi.VleModel
{
    private static final int MAX_ITERATIONS = 200;
    private static final double TEMPERATURE_TOLERANCE_K = 1.0e-9;
    private static final double COMPOSITION_TOLERANCE = 1.0e-6;

    private final ThermoProperties properties;
    private final AntoineVaporPressureModel vaporPressure;

    public RaoultVleModel(ThermoProperties properties)
    {
        if (properties == null) throw new IllegalArgumentException("thermo properties are required");
        this.properties = properties;
        this.vaporPressure = new AntoineVaporPressureModel(properties);
    }

    /** Flash split including the vapour fraction that {@link VleResult} cannot carry. */
    public record Flash(ThermoApi.VleResult result, double vaporFraction)
    {
        public Flash
        {
            if (result == null) throw new IllegalArgumentException("flash result is required");
            if (!Double.isFinite(vaporFraction) || vaporFraction <= 0.0 || vaporFraction >= 1.0)
                throw new IllegalArgumentException("two-phase flash needs 0 < vapour fraction < 1, got "
                        + vaporFraction);
        }
    }

    @Override
    public ThermoApi.VleResult bubblePoint(Map<SpeciesId, Double> liquidMoleFractions, double pressurePa)
    {
        requirePressure(pressurePa);
        Map<SpeciesId, Double> liquid = normalize(liquidMoleFractions, "bubble point");
        List<SpeciesId> species = new ArrayList<>(liquid.keySet());
        double[] range = validRange(species, "bubble point");

        DoubleUnaryOperator residual = temperatureK ->
        {
            double sum = 0.0;
            for (SpeciesId component : species)
                sum += liquid.get(component) * vaporPressure.requireSaturationPressurePa(component, temperatureK);
            return sum - pressurePa;
        };
        double lowResidual = residual.applyAsDouble(range[0]);
        double highResidual = residual.applyAsDouble(range[1]);
        if (lowResidual > 0.0 || highResidual < 0.0)
            throw notBracketed("bubble point", pressurePa, range, lowResidual, highResidual);

        double temperatureK = bisect(residual, range[0], range[1], "bubble point");
        Map<SpeciesId, Double> vapour = new LinkedHashMap<>();
        double vapourTotal = 0.0;
        for (SpeciesId component : species)
        {
            double value = liquid.get(component) * vaporPressure.requireSaturationPressurePa(component, temperatureK)
                    / pressurePa;
            vapour.put(component, value);
            vapourTotal += value;
        }
        requireNormalized(vapourTotal, "bubble point vapour");
        scale(vapour, vapourTotal);
        return new ThermoApi.VleResult(temperatureK, pressurePa, vapour, liquid);
    }

    @Override
    public ThermoApi.VleResult dewPoint(Map<SpeciesId, Double> vapourMoleFractions, double pressurePa)
    {
        requirePressure(pressurePa);
        Map<SpeciesId, Double> vapour = normalize(vapourMoleFractions, "dew point");
        List<SpeciesId> species = new ArrayList<>(vapour.keySet());
        double[] range = validRange(species, "dew point");

        DoubleUnaryOperator residual = temperatureK ->
        {
            double sum = 0.0;
            for (SpeciesId component : species)
                sum += vapour.get(component)
                        / vaporPressure.requireSaturationPressurePa(component, temperatureK);
            return pressurePa * sum - 1.0;
        };
        double lowResidual = residual.applyAsDouble(range[0]);
        double highResidual = residual.applyAsDouble(range[1]);
        if (lowResidual <= 0.0 || highResidual >= 0.0)
            throw notBracketed("dew point", pressurePa, range, lowResidual, highResidual);

        double temperatureK = bisect(residual, range[0], range[1], "dew point");
        Map<SpeciesId, Double> liquid = new LinkedHashMap<>();
        double liquidTotal = 0.0;
        for (SpeciesId component : species)
        {
            double value = vapour.get(component) * pressurePa
                    / vaporPressure.requireSaturationPressurePa(component, temperatureK);
            liquid.put(component, value);
            liquidTotal += value;
        }
        requireNormalized(liquidTotal, "dew point liquid");
        scale(liquid, liquidTotal);
        return new ThermoApi.VleResult(temperatureK, pressurePa, vapour, liquid);
    }

    @Override
    public ThermoApi.VleResult flash(Map<SpeciesId, Double> feedMoleFractions,
                                     double temperatureK, double pressurePa)
    {
        return flashWithFraction(feedMoleFractions, temperatureK, pressurePa).result();
    }

    /**
     * Isothermal flash at fixed T and P. Requires a genuine two-phase split;
     * a subcooled liquid or superheated vapour state raises
     * {@link SinglePhaseFlashException} with the state named.
     */
    public Flash flashWithFraction(Map<SpeciesId, Double> feedMoleFractions,
                                   double temperatureK, double pressurePa)
    {
        requireTemperature(temperatureK);
        requirePressure(pressurePa);
        Map<SpeciesId, Double> feed = normalize(feedMoleFractions, "flash feed");
        List<SpeciesId> species = new ArrayList<>(feed.keySet());
        Map<SpeciesId, Double> kValues = new LinkedHashMap<>();
        for (SpeciesId component : species)
        {
            double psat = vaporPressure.requireSaturationPressurePa(component, temperatureK);
            kValues.put(component, psat / pressurePa);
        }

        double atZeroVapour = 0.0;
        double atAllVapour = 0.0;
        for (SpeciesId component : species)
        {
            double k = kValues.get(component);
            double z = feed.get(component);
            atZeroVapour += z * (k - 1.0);
            atAllVapour += z * (k - 1.0) / k;
        }
        if (atZeroVapour <= 0.0)
            throw new SinglePhaseFlashException(SinglePhaseFlashException.State.SUBCOOLED_LIQUID,
                    String.format(Locale.ROOT, "isothermal flash at T = %.4f K, P = %.6g Pa is subcooled liquid "
                            + "(Rachford-Rice residual at beta=0 is %.6g <= 0); no vapour split exists",
                            temperatureK, pressurePa, atZeroVapour));
        if (atAllVapour >= 0.0)
            throw new SinglePhaseFlashException(SinglePhaseFlashException.State.SUPERHEATED_VAPOUR,
                    String.format(Locale.ROOT, "isothermal flash at T = %.4f K, P = %.6g Pa is superheated vapour "
                            + "(Rachford-Rice residual at beta=1 is %.6g >= 0); no liquid split exists",
                            temperatureK, pressurePa, atAllVapour));

        DoubleUnaryOperator residual = beta ->
        {
            double sum = 0.0;
            for (SpeciesId component : species)
            {
                double k = kValues.get(component);
                sum += feed.get(component) * (k - 1.0) / (1.0 + beta * (k - 1.0));
            }
            return sum;
        };
        double beta = bisect(residual, 0.0, 1.0, "isothermal flash vapour fraction");

        Map<SpeciesId, Double> liquid = new LinkedHashMap<>();
        Map<SpeciesId, Double> vapour = new LinkedHashMap<>();
        double liquidTotal = 0.0;
        double vapourTotal = 0.0;
        for (SpeciesId component : species)
        {
            double k = kValues.get(component);
            double x = feed.get(component) / (1.0 + beta * (k - 1.0));
            double y = k * x;
            liquid.put(component, x);
            vapour.put(component, y);
            liquidTotal += x;
            vapourTotal += y;
        }
        requireNormalized(liquidTotal, "flash liquid");
        requireNormalized(vapourTotal, "flash vapour");
        scale(liquid, liquidTotal);
        scale(vapour, vapourTotal);
        return new Flash(new ThermoApi.VleResult(temperatureK, pressurePa, vapour, liquid), beta);
    }

    private double[] validRange(Collection<SpeciesId> species, String what)
    {
        double low = Double.NEGATIVE_INFINITY;
        double high = Double.POSITIVE_INFINITY;
        for (SpeciesId component : species)
        {
            ThermoPropertyData.Antoine antoine = properties.require(component).antoine();
            low = Math.max(low, antoine.validMinK());
            high = Math.min(high, antoine.validMaxK());
        }
        if (!(low < high))
            throw MissingThermoDataException.of(null, what + " temperature range",
                    String.format(Locale.ROOT, "the declared Antoine validity ranges have no common interval "
                            + "(intersection is [%.4f, %.4f] K)", low, high));
        if (!Double.isFinite(low) || !Double.isFinite(high))
            throw MissingThermoDataException.of(null, what + " temperature range",
                    "no positive composition was supplied");
        return new double[] {low, high};
    }

    private static double bisect(DoubleUnaryOperator residual, double low, double high, String what)
    {
        double lowValue = residual.applyAsDouble(low);
        double highValue = residual.applyAsDouble(high);
        if (!Double.isFinite(lowValue) || !Double.isFinite(highValue))
            throw new VleConvergenceException(what + " residual is not finite at the validity-range limits");
        if (lowValue == 0.0) return low;
        if (highValue == 0.0) return high;
        boolean increasing = highValue > lowValue;
        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++)
        {
            double middle = 0.5 * (low + high);
            if (high - low <= TEMPERATURE_TOLERANCE_K) return middle;
            double value = residual.applyAsDouble(middle);
            if (!Double.isFinite(value))
                throw new VleConvergenceException(what + " residual became non-finite during the solve");
            if (value == 0.0) return middle;
            if ((value > 0.0) == increasing)
                high = middle;
            else
                low = middle;
        }
        throw new VleConvergenceException(what + " did not converge after " + MAX_ITERATIONS
                + " bisection iterations");
    }

    private static VleConvergenceException notBracketed(String what, double pressurePa, double[] range,
                                                        double lowResidual, double highResidual)
    {
        return new VleConvergenceException(String.format(Locale.ROOT,
                "%s is not bracketed at P = %.6g Pa: residual is %.6g at %.4f K and %.6g at %.4f K "
                        + "(declared data window); the requested pressure lies outside the model range, "
                        + "refusing to extrapolate",
                what, pressurePa, lowResidual, range[0], highResidual, range[1]));
    }

    private static Map<SpeciesId, Double> normalize(Map<SpeciesId, Double> composition, String what)
    {
        if (composition == null || composition.isEmpty())
            throw new IllegalArgumentException(what + " composition is required");
        Map<SpeciesId, Double> positive = new LinkedHashMap<>();
        double total = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
        {
            SpeciesId component = entry.getKey();
            Double value = entry.getValue();
            if (component == null) throw new IllegalArgumentException(what + " composition has a null species");
            if (value == null || !Double.isFinite(value) || value < 0.0)
                throw new IllegalArgumentException(what + " mole fraction for " + component
                        + " must be finite and >= 0, got " + value);
            if (value == 0.0) continue;
            positive.put(component, value);
            total += value;
        }
        if (positive.isEmpty() || total <= 0.0)
            throw new IllegalArgumentException(what + " composition has no positive mole fraction");
        for (Map.Entry<SpeciesId, Double> entry : positive.entrySet())
            entry.setValue(entry.getValue() / total);
        return positive;
    }

    private static void requireNormalized(double total, String what)
    {
        if (!Double.isFinite(total) || Math.abs(total - 1.0) > COMPOSITION_TOLERANCE)
            throw new VleConvergenceException(String.format(Locale.ROOT,
                    "%s composition sums to %.12f instead of 1; VLE solve is inconsistent", what, total));
    }

    private static void scale(Map<SpeciesId, Double> composition, double total)
    {
        for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
            entry.setValue(entry.getValue() / total);
    }

    private static void requirePressure(double pressurePa)
    {
        if (!Double.isFinite(pressurePa) || pressurePa <= 0.0)
            throw new IllegalArgumentException("pressure must be finite and > 0 Pa, got " + pressurePa);
    }

    private static void requireTemperature(double temperatureK)
    {
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + temperatureK);
    }
}
