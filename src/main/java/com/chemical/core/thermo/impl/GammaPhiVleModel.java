package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.DoubleUnaryOperator;

/**
 * Tier-1.5 gamma-phi vapour/liquid equilibrium with <b>explicit phi = 1</b>.
 *
 * <p>Model: {@code y_i P = x_i gamma_i Psat_i(T)} with NRTL liquid-phase
 * activity coefficients from {@link NrtlActivityModel} and Antoine saturation
 * pressures from the tier-1 dataset. The vapour phase is treated as an ideal
 * gas, i.e. the fugacity coefficient is exactly {@code phi = 1} for every
 * species. This is a deliberate, documented simplification: no cubic EOS, no
 * vapour-phase association (relevant for acetic acid) and no pressure
 * correction to the liquid reference state. {@link #ASSUMPTIONS} states it in
 * one line for callers and command output.</p>
 *
 * <p>Exact mode is the default for every {@link ThermoApi.VleModel} method:
 * missing pair parameters, missing Antoine data or a temperature outside the
 * declared windows throws {@link MissingThermoDataException}. The explicit
 * ideal approximation is a separate, named API
 * ({@link #bubblePointIdealFallback}, {@link #dewPointIdealFallback},
 * {@link #flashIdealFallback}) that returns an {@link ApproximateVle} carrying
 * warnings; the exact path never silently uses gamma = 1.</p>
 */
public final class GammaPhiVleModel implements ThermoApi.VleModel
{
    /** The vapour-phase assumption made by this model. */
    public static final String ASSUMPTIONS =
            "gamma-phi with phi = 1 (ideal-gas vapour, no EOS, no vapour association); "
                    + "liquid activity from NRTL (tau_ij = a_ij + b_ij/T)";

    private static final int MAX_ITERATIONS = 200;
    private static final double TEMPERATURE_TOLERANCE_K = 1.0e-9;
    private static final double COMPOSITION_TOLERANCE = 1.0e-11;
    private static final int AZEOTROPE_SCAN_STEPS = 600;

    private final ThermoProperties properties;
    private final BinaryVleDataset binaryData;
    private final NrtlActivityModel activity;
    private final AntoineVaporPressureModel vaporPressure;
    private final RaoultVleModel raoult;

    public GammaPhiVleModel(ThermoProperties properties, BinaryVleDataset binaryData)
    {
        if (properties == null) throw new IllegalArgumentException("thermo properties are required");
        if (binaryData == null) throw new IllegalArgumentException("binary activity dataset is required");
        this.properties = properties;
        this.binaryData = binaryData;
        this.activity = new NrtlActivityModel(binaryData);
        this.vaporPressure = new AntoineVaporPressureModel(properties);
        this.raoult = new RaoultVleModel(properties);
    }

    /** Convenience factory over the two bundled datasets. */
    public static GammaPhiVleModel bundled()
    {
        return new GammaPhiVleModel(ThermoProperties.loadBundled(), BinaryVleDataLoader.loadBundled());
    }

    public BinaryVleDataset binaryData()
    {
        return binaryData;
    }

    public ThermoProperties properties()
    {
        return properties;
    }

    /** Documents the vapour-phase assumption in one line (contains {@code phi = 1}). */
    public String assumptions()
    {
        return ASSUMPTIONS;
    }

    @Override
    public ThermoApi.VleResult bubblePoint(Map<SpeciesId, Double> liquidMoleFractions, double pressurePa)
    {
        requirePressure(pressurePa);
        Map<SpeciesId, Double> liquid = NrtlActivityModel.normalise(liquidMoleFractions, "bubble point");
        List<SpeciesId> species = new ArrayList<>(liquid.keySet());
        double[] range = validTemperatureRange(species, "bubble point");
        double temperatureK = bubbleTemperatureAt(species, liquid, pressurePa, range);
        Map<SpeciesId, Double> vapour = equilibriumVapour(species, liquid, temperatureK, pressurePa);
        return new ThermoApi.VleResult(temperatureK, pressurePa, vapour, liquid);
    }

    @Override
    public ThermoApi.VleResult dewPoint(Map<SpeciesId, Double> vapourMoleFractions, double pressurePa)
    {
        requirePressure(pressurePa);
        Map<SpeciesId, Double> vapour = NrtlActivityModel.normalise(vapourMoleFractions, "dew point");
        List<SpeciesId> species = new ArrayList<>(vapour.keySet());
        double[] range = validTemperatureRange(species, "dew point");
        DewSolver inner = new DewSolver(species, vapour, pressurePa);
        DoubleUnaryOperator residual = temperatureK ->
        {
            inner.solve(temperatureK);
            return Math.log(inner.sumYOverK);
        };
        double low = residual.applyAsDouble(range[0]);
        double high = residual.applyAsDouble(range[1]);
        if (low <= 0.0 || high >= 0.0)
            throw new VleConvergenceException(String.format(Locale.ROOT,
                    "dew point is not bracketed at P = %.6g Pa: K-value residual is %.6g at %.4f K and "
                            + "%.6g at %.4f K (declared data window); refusing to extrapolate",
                    pressurePa, low, range[0], high, range[1]));
        double temperatureK = bisect(residual, range[0], range[1], "dew point");
        inner.solve(temperatureK);
        Map<SpeciesId, Double> liquid = new LinkedHashMap<>(inner.x);
        Map<SpeciesId, Double> recomputed = equilibriumVapour(species, liquid, temperatureK, pressurePa);
        requireCompositionClose(recomputed, vapour, "dew point");
        return new ThermoApi.VleResult(temperatureK, pressurePa, vapour, liquid);
    }

    @Override
    public ThermoApi.VleResult flash(Map<SpeciesId, Double> feedMoleFractions, double temperatureK,
                                     double pressurePa)
    {
        return flashWithFraction(feedMoleFractions, temperatureK, pressurePa).result();
    }

    /** Isothermal flash including the thermodynamic vapour fraction. */
    public Flash flashWithFraction(Map<SpeciesId, Double> feedMoleFractions, double temperatureK,
                                   double pressurePa)
    {
        requireTemperature(temperatureK);
        requirePressure(pressurePa);
        Map<SpeciesId, Double> feed = NrtlActivityModel.normalise(feedMoleFractions, "flash feed");
        List<SpeciesId> species = new ArrayList<>(feed.keySet());
        requireTemperatureRange(species, temperatureK, "isothermal flash");
        int n = species.size();
        double[] z = new double[n];
        double[] psat = new double[n];
        for (int i = 0; i < n; i++)
        {
            z[i] = feed.get(species.get(i));
            psat[i] = vaporPressure.requireSaturationPressurePa(species.get(i), temperatureK);
        }

        double[] x = z.clone();
        double[] k = new double[n];
        double[] gamma = activity.gammaAll(species, x, temperatureK);
        for (int i = 0; i < n; i++) k[i] = gamma[i] * psat[i] / pressurePa;

        double beta = Double.NaN;
        boolean converged = false;
        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++)
        {
            beta = rachfordRice(k, z);
            if (Double.isNaN(beta))
                throw singlePhase(k, z, temperatureK, pressurePa);
            double total = 0.0;
            for (int i = 0; i < n; i++)
            {
                x[i] = z[i] / (1.0 + beta * (k[i] - 1.0));
                total += x[i];
            }
            for (int i = 0; i < n; i++) x[i] /= total;
            gamma = activity.gammaAll(species, x, temperatureK);
            double change = 0.0;
            for (int i = 0; i < n; i++)
            {
                double newK = gamma[i] * psat[i] / pressurePa;
                change = Math.max(change, Math.abs(newK - k[i]) / Math.max(1.0e-300, Math.abs(k[i])));
                k[i] = newK;
            }
            if (change < 1.0e-12)
            {
                converged = true;
                break;
            }
        }
        if (!converged)
            throw new VleConvergenceException("gamma-phi isothermal flash did not converge after "
                    + MAX_ITERATIONS + " successive-substitution iterations at T = " + temperatureK
                    + " K, P = " + pressurePa + " Pa");

        // Re-evaluate the split at the converged K values (the last composition update
        // used the previous K set, so recompute x/beta consistently).
        beta = rachfordRice(k, z);
        if (Double.isNaN(beta))
            throw singlePhase(k, z, temperatureK, pressurePa);
        double[] liquid = new double[n];
        double[] vapour = new double[n];
        double liquidTotal = 0.0;
        double vapourTotal = 0.0;
        for (int i = 0; i < n; i++)
        {
            liquid[i] = z[i] / (1.0 + beta * (k[i] - 1.0));
            vapour[i] = k[i] * liquid[i];
            liquidTotal += liquid[i];
            vapourTotal += vapour[i];
        }
        if (!(beta > 0.0 && beta < 1.0))
            throw new VleConvergenceException("converged flash returned vapour fraction outside (0, 1): " + beta);
        if (Math.abs(liquidTotal - 1.0) > 1.0e-8 || Math.abs(vapourTotal - 1.0) > 1.0e-8)
            throw new VleConvergenceException(String.format(Locale.ROOT,
                    "gamma-phi flash composition is not normalised (liquid %.12f, vapour %.12f)",
                    liquidTotal, vapourTotal));
        Map<SpeciesId, Double> liquidMap = new LinkedHashMap<>();
        Map<SpeciesId, Double> vapourMap = new LinkedHashMap<>();
        for (int i = 0; i < n; i++)
        {
            liquidMap.put(species.get(i), liquid[i] / liquidTotal);
            vapourMap.put(species.get(i), vapour[i] / vapourTotal);
        }
        return new Flash(new ThermoApi.VleResult(temperatureK, pressurePa, vapourMap, liquidMap), beta);
    }

    /** Flash split including the vapour fraction that {@link ThermoApi.VleResult} cannot carry. */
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

    /** Result of an explicit ideal approximation; the warning list is never empty. */
    public record ApproximateVle(ThermoApi.VleResult result, boolean idealApproximation, List<String> warnings)
    {
        public ApproximateVle
        {
            if (result == null) throw new IllegalArgumentException("approximation result is required");
            warnings = List.copyOf(warnings);
            if (idealApproximation && warnings.isEmpty())
                throw new IllegalArgumentException("an ideal approximation must carry a warning");
        }
    }

    /**
     * Exact bubble point first; only when NRTL parameters or Antoine data are
     * missing does this method fall back to Raoult's law, and then it says so in
     * the warning list. The regular {@link #bubblePoint} never does this.
     */
    public ApproximateVle bubblePointIdealFallback(Map<SpeciesId, Double> liquidMoleFractions, double pressurePa)
    {
        try
        {
            return new ApproximateVle(bubblePoint(liquidMoleFractions, pressurePa), false, List.of());
        }
        catch (MissingThermoDataException e)
        {
            return new ApproximateVle(raoult.bubblePoint(liquidMoleFractions, pressurePa), true,
                    List.of("EXPLICIT IDEAL APPROXIMATION (gamma_i = 1): " + e.getMessage()));
        }
    }

    public ApproximateVle dewPointIdealFallback(Map<SpeciesId, Double> vapourMoleFractions, double pressurePa)
    {
        try
        {
            return new ApproximateVle(dewPoint(vapourMoleFractions, pressurePa), false, List.of());
        }
        catch (MissingThermoDataException e)
        {
            return new ApproximateVle(raoult.dewPoint(vapourMoleFractions, pressurePa), true,
                    List.of("EXPLICIT IDEAL APPROXIMATION (gamma_i = 1): " + e.getMessage()));
        }
    }

    public ApproximateVle flashIdealFallback(Map<SpeciesId, Double> feedMoleFractions, double temperatureK,
                                             double pressurePa)
    {
        try
        {
            return new ApproximateVle(flash(feedMoleFractions, temperatureK, pressurePa), false, List.of());
        }
        catch (MissingThermoDataException e)
        {
            return new ApproximateVle(raoult.flash(feedMoleFractions, temperatureK, pressurePa), true,
                    List.of("EXPLICIT IDEAL APPROXIMATION (gamma_i = 1): " + e.getMessage()));
        }
    }

    /** The tier-1 ideal model, exposed so callers can compare or report the approximation explicitly. */
    public RaoultVleModel idealModel()
    {
        return raoult;
    }

    /** One binary azeotrope at a fixed pressure. */
    public record Azeotrope(SpeciesId first,
                            SpeciesId second,
                            double temperatureK,
                            double pressurePa,
                            Map<SpeciesId, Double> liquidMoleFractions,
                            Map<SpeciesId, Double> vapourMoleFractions)
    {
        public Azeotrope
        {
            if (first == null || second == null || first.equals(second))
                throw new IllegalArgumentException("azeotrope needs two different species");
            if (!Double.isFinite(temperatureK) || !Double.isFinite(pressurePa))
                throw new IllegalArgumentException("azeotrope state must be finite");
            liquidMoleFractions = Map.copyOf(liquidMoleFractions);
            vapourMoleFractions = Map.copyOf(vapourMoleFractions);
        }
    }

    /**
     * Solves for an interior binary azeotrope at fixed pressure by bracket +
     * bisection on the relative volatility
     * {@code alpha12 = gamma1 Psat1 / (gamma2 Psat2)}. Returns empty when no
     * interior composition satisfies {@code gamma1 Psat1 = gamma2 Psat2}.
     */
    public Optional<Azeotrope> azeotrope(SpeciesId a, SpeciesId b, double pressurePa)
    {
        requirePressure(pressurePa);
        if (a == null || b == null) throw new IllegalArgumentException("pair species are required");
        if (a.equals(b))
            throw new IllegalArgumentException("an azeotrope requires two different species");
        binaryData.require(a, b);
        for (SpeciesId component : List.of(a, b))
        {
            if (properties.find(component).isEmpty())
                throw MissingThermoDataException.of(component, "Antoine saturation pressure",
                        "species is not in the loaded tier-1 dataset; azeotrope detection needs vapour pressures");
        }
        double[] range = validTemperatureRange(List.of(a, b), "azeotrope");
        double previousX = Double.NaN;
        double previousLogAlpha = Double.NaN;
        int evaluableCompositions = 0;
        for (int step = 1; step <= AZEOTROPE_SCAN_STEPS; step++)
        {
            double x = (double) step / (AZEOTROPE_SCAN_STEPS + 1.0);
            double logAlpha;
            try
            {
                logAlpha = logRelativeVolatility(a, b, x, pressurePa, range);
            }
            catch (VleConvergenceException nearPureComponent)
            {
                // Near the pure ends one component's Antoine window can end before
                // the bubble point; such a trial composition is not evaluable, but
                // it does not invalidate the interior scan. The relative volatility
                // limit there is not needed: the crossing, if any, lies inside the
                // evaluable window (ethanol-water: x_ethanol ~ 0.9).
                continue;
            }
            evaluableCompositions++;
            if (!Double.isNaN(previousLogAlpha))
            {
                if (previousLogAlpha == 0.0)
                    return Optional.of(azeotropeAt(a, b, previousX, pressurePa, range));
                if ((previousLogAlpha > 0.0) != (logAlpha > 0.0))
                {
                    double low = previousX;
                    double high = x;
                    for (int iteration = 0; iteration < 100; iteration++)
                    {
                        double middle = 0.5 * (low + high);
                        double value = logRelativeVolatility(a, b, middle, pressurePa, range);
                        if (value == 0.0) return Optional.of(azeotropeAt(a, b, middle, pressurePa, range));
                        if ((value > 0.0) == (previousLogAlpha > 0.0)) low = middle;
                        else high = middle;
                    }
                    return Optional.of(azeotropeAt(a, b, 0.5 * (low + high), pressurePa, range));
                }
            }
            previousX = x;
            previousLogAlpha = logAlpha;
        }
        if (evaluableCompositions == 0)
            throw new VleConvergenceException("azeotrope scan for " + a.value() + "/" + b.value()
                    + " could not evaluate a single composition at P = " + pressurePa
                    + " Pa inside the declared data window; refusing to report 'no azeotrope' from no data");
        return Optional.empty();
    }

    private Azeotrope azeotropeAt(SpeciesId a, SpeciesId b, double xA, double pressurePa, double[] range)
    {
        Map<SpeciesId, Double> liquid = new LinkedHashMap<>();
        liquid.put(a, xA);
        liquid.put(b, 1.0 - xA);
        double temperatureK = bubbleTemperatureAt(List.of(a, b), liquid, pressurePa, range);
        Map<SpeciesId, Double> vapour = equilibriumVapour(List.of(a, b), liquid, temperatureK, pressurePa);
        return new Azeotrope(a, b, temperatureK, pressurePa, liquid, vapour);
    }

    private double logRelativeVolatility(SpeciesId a, SpeciesId b, double xA, double pressurePa, double[] range)
    {
        Map<SpeciesId, Double> liquid = new LinkedHashMap<>();
        liquid.put(a, xA);
        liquid.put(b, 1.0 - xA);
        double temperatureK = bubbleTemperatureAt(List.of(a, b), liquid, pressurePa, range);
        double gammaA = activity.gamma(a, liquid, temperatureK);
        double gammaB = activity.gamma(b, liquid, temperatureK);
        double psatA = vaporPressure.requireSaturationPressurePa(a, temperatureK);
        double psatB = vaporPressure.requireSaturationPressurePa(b, temperatureK);
        return Math.log(gammaA * psatA / (gammaB * psatB));
    }

    private double bubbleTemperatureAt(List<SpeciesId> species, Map<SpeciesId, Double> liquid,
                                       double pressurePa, double[] range)
    {
        DoubleUnaryOperator residual = temperatureK ->
                bubblePressure(species, liquid, temperatureK) - pressurePa;
        double low = residual.applyAsDouble(range[0]);
        double high = residual.applyAsDouble(range[1]);
        if (low > 0.0 || high < 0.0)
            throw notBracketed("bubble point", pressurePa, range, low, high);
        return bisect(residual, range[0], range[1], "bubble point");
    }

    private double bubblePressure(List<SpeciesId> species, Map<SpeciesId, Double> liquid, double temperatureK)
    {
        double pressure = 0.0;
        for (SpeciesId component : species)
        {
            double gamma = species.size() == 1 ? 1.0 : activity.gamma(component, liquid, temperatureK);
            pressure += liquid.get(component) * gamma
                    * vaporPressure.requireSaturationPressurePa(component, temperatureK);
        }
        return pressure;
    }

    private Map<SpeciesId, Double> equilibriumVapour(List<SpeciesId> species, Map<SpeciesId, Double> liquid,
                                                     double temperatureK, double pressurePa)
    {
        Map<SpeciesId, Double> vapour = new LinkedHashMap<>();
        double total = 0.0;
        for (SpeciesId component : species)
        {
            double gamma = species.size() == 1 ? 1.0 : activity.gamma(component, liquid, temperatureK);
            double value = liquid.get(component) * gamma
                    * vaporPressure.requireSaturationPressurePa(component, temperatureK) / pressurePa;
            vapour.put(component, value);
            total += value;
        }
        if (!Double.isFinite(total) || Math.abs(total - 1.0) > 1.0e-8)
            throw new VleConvergenceException(String.format(Locale.ROOT,
                    "gamma-phi bubble-point vapour composition sums to %.12f instead of 1", total));
        for (Map.Entry<SpeciesId, Double> entry : vapour.entrySet())
            entry.setValue(entry.getValue() / total);
        return vapour;
    }

    private double rachfordRice(double[] k, double[] z)
    {
        double atZero = 0.0;
        double atOne = 0.0;
        for (int i = 0; i < z.length; i++)
        {
            if (!(k[i] > 0.0)) return Double.NaN;
            atZero += z[i] * (k[i] - 1.0);
            atOne += z[i] * (k[i] - 1.0) / k[i];
        }
        if (atZero <= 0.0 || atOne >= 0.0) return Double.NaN;
        DoubleUnaryOperator residual = beta ->
        {
            double sum = 0.0;
            for (int i = 0; i < z.length; i++)
                sum += z[i] * (k[i] - 1.0) / (1.0 + beta * (k[i] - 1.0));
            return sum;
        };
        return bisect(residual, 0.0, 1.0, "isothermal flash vapour fraction");
    }

    private VleConvergenceException singlePhase(double[] k, double[] z, double temperatureK, double pressurePa)
    {
        double atZero = 0.0;
        double atOne = 0.0;
        for (int i = 0; i < z.length; i++)
        {
            atZero += z[i] * (k[i] - 1.0);
            atOne += z[i] * (k[i] - 1.0) / k[i];
        }
        String state = atZero <= 0.0 ? "subcooled liquid" : "superheated vapour";
        return new VleConvergenceException(String.format(Locale.ROOT,
                "gamma-phi isothermal flash at T = %.4f K, P = %.6g Pa is a single-phase %s "
                        + "(Rachford-Rice bounds %.6g / %.6g); no two-phase split exists",
                temperatureK, pressurePa, state, atZero, atOne));
    }

    /** Inner dew-point composition loop for one trial temperature. */
    private final class DewSolver
    {
        private final List<SpeciesId> species;
        private final Map<SpeciesId, Double> y;
        private final double pressurePa;
        private Map<SpeciesId, Double> x;
        private double sumYOverK = Double.NaN;

        private DewSolver(List<SpeciesId> species, Map<SpeciesId, Double> y, double pressurePa)
        {
            this.species = species;
            this.y = y;
            this.pressurePa = pressurePa;
            this.x = new LinkedHashMap<>(y);
        }

        private void solve(double temperatureK)
        {
            Map<SpeciesId, Double> current = new LinkedHashMap<>(y);
            for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++)
            {
                double[] k = new double[species.size()];
                double sum = 0.0;
                for (int i = 0; i < species.size(); i++)
                {
                    SpeciesId component = species.get(i);
                    double gamma = activity.gamma(component, current, temperatureK);
                    k[i] = gamma * vaporPressure.requireSaturationPressurePa(component, temperatureK) / pressurePa;
                    sum += y.get(component) / k[i];
                }
                if (!(sum > 0.0) || !Double.isFinite(sum))
                    throw new VleConvergenceException("dew-point inner loop produced an invalid sum at T = "
                            + temperatureK + " K");
                Map<SpeciesId, Double> next = new LinkedHashMap<>();
                double change = 0.0;
                for (int i = 0; i < species.size(); i++)
                {
                    SpeciesId component = species.get(i);
                    double value = y.get(component) / k[i] / sum;
                    next.put(component, value);
                    change = Math.max(change, Math.abs(value - current.get(component)));
                }
                current = next;
                if (change < COMPOSITION_TOLERANCE)
                {
                    this.x = current;
                    this.sumYOverK = sumYOverK(temperatureK, current);
                    return;
                }
            }
            throw new VleConvergenceException("gamma-phi dew-point inner loop did not converge at T = "
                    + temperatureK + " K");
        }

        private double sumYOverK(double temperatureK, Map<SpeciesId, Double> liquid)
        {
            double sum = 0.0;
            for (SpeciesId component : species)
            {
                double gamma = activity.gamma(component, liquid, temperatureK);
                double k = gamma * vaporPressure.requireSaturationPressurePa(component, temperatureK) / pressurePa;
                sum += y.get(component) / k;
            }
            return sum;
        }
    }

    private double[] validTemperatureRange(List<SpeciesId> species, String what)
    {
        double low = Double.NEGATIVE_INFINITY;
        double high = Double.POSITIVE_INFINITY;
        for (SpeciesId component : species)
        {
            ThermoPropertyData data = properties.require(component);
            low = Math.max(low, data.antoine().validMinK());
            high = Math.min(high, data.antoine().validMaxK());
        }
        for (int i = 0; i < species.size(); i++)
        {
            for (int j = i + 1; j < species.size(); j++)
            {
                BinaryPairData pair = binaryData.require(species.get(i), species.get(j));
                low = Math.max(low, pair.validMinK());
                high = Math.min(high, pair.validMaxK());
            }
        }
        if (!(low < high) || !Double.isFinite(low) || !Double.isFinite(high))
            throw MissingThermoDataException.of(null, what + " temperature range",
                    String.format(Locale.ROOT, "the declared Antoine/NRTL validity ranges have no common interval "
                            + "(intersection is [%.4f, %.4f] K); refusing to extrapolate", low, high));
        return new double[] {low, high};
    }

    private void requireTemperatureRange(List<SpeciesId> species, double temperatureK, String what)
    {
        double[] range = validTemperatureRange(species, what);
        if (temperatureK < range[0] || temperatureK > range[1])
            throw MissingThermoDataException.of(null, what + " temperature",
                    String.format(Locale.ROOT, "T = %.4f K is outside the declared window [%.4f, %.4f] K; "
                            + "refusing to extrapolate", temperatureK, range[0], range[1]));
    }

    private static void requireCompositionClose(Map<SpeciesId, Double> computed, Map<SpeciesId, Double> expected,
                                                String what)
    {
        for (SpeciesId component : expected.keySet())
        {
            double actual = computed.getOrDefault(component, 0.0);
            if (Math.abs(actual - expected.get(component)) > 1.0e-6)
                throw new VleConvergenceException(String.format(Locale.ROOT,
                        "%s composition for %s is %.12f but the input was %.12f; the solve is inconsistent",
                        what, component, actual, expected.get(component)));
        }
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
            if ((value > 0.0) == increasing) high = middle;
            else low = middle;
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
