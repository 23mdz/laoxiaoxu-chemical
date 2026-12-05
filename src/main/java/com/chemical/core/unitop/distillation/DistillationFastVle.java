package com.chemical.core.unitop.distillation;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.BinaryPairData;
import com.chemical.core.thermo.impl.BinaryVleDataset;
import com.chemical.core.thermo.impl.GammaPhiVleModel;
import com.chemical.core.thermo.impl.NrtlActivityModel;
import com.chemical.core.thermo.impl.ThermoProperties;
import com.chemical.core.thermo.impl.ThermoPropertyData;

import java.util.Locale;
import java.util.Optional;

/**
 * Fast, allocation-light bubble-point path for the bundled gamma-phi model.
 *
 * <p>The frozen {@link ThermoApi.VleModel} contract exposes only
 * {@code bubblePoint/dewPoint/flash}; the bundled
 * {@link GammaPhiVleModel#bubblePoint} solves the bubble temperature with a
 * 200-step bisection. At ten stages and tens of Wang-Henke iterations that
 * bisection dominates the column solve. This class is a <b>performance-only</b>
 * adapter: when the injected model is the bundled
 * {@link GammaPhiVleModel}, it reads the same public property/activity data
 * ({@link GammaPhiVleModel#properties()}, {@link GammaPhiVleModel#binaryData()},
 * {@link NrtlActivityModel#gammaBinary}) and solves the identical bubble
 * equation</p>
 *
 * <pre>
 *   sum_i x_i gamma_i(T,x) Psat_i(T) - P = 0
 * </pre>
 *
 * <p>with a <b>safeguarded Newton iteration</b>: the declared
 * Antoine/NRTL validity window is the bracket, every Newton step is clamped to
 * the bracket and to a fraction of its width, and the bracket endpoints are
 * always finite, so the root is never extrapolated. The converged temperature is
 * within the model's own 1e-9 K bisection tolerance (JUnit compares both paths
 * at several compositions). Vapour composition and K values are formed exactly
 * as in the model: {@code y_i = x_i gamma_i Psat_i / (P sum)}.</p>
 *
 * <p>Scope limits, deliberate: binary only (the fast path returns {@code null}
 * for anything else, and the solver falls back to the injected VLE); missing
 * property/pair data returns {@code null} so the injected model keeps its
 * {@code DIST_VLE_UNAVAILABLE} semantics; no dew point / flash (the feed
 * thermal-state path keeps using the injected model). The class does not copy
 * the NRTL or Antoine formulas: it calls the public thermodynamics helpers.</p>
 */
final class DistillationFastVle
{
    private static final double LOG10 = Math.log(10.0);
    private static final double TEMPERATURE_TOLERANCE_K = 1.0e-9;
    private static final double RESIDUAL_TOLERANCE_PA = 1.0e-7;
    private static final int MAX_ITERATIONS = 60;

    private final SpeciesId first;
    private final SpeciesId second;
    private final BinaryPairData pair;
    private final ThermoPropertyData firstData;
    private final ThermoPropertyData secondData;
    private final double alpha;
    private final boolean pairFirstIsFirst;
    private final double rangeLow;
    private final double rangeHigh;
    private final double pressurePa;
    private final double[] scratch = new double[2];

    private DistillationFastVle(SpeciesId first, SpeciesId second, BinaryPairData pair,
                                ThermoPropertyData firstData, ThermoPropertyData secondData,
                                double rangeLow, double rangeHigh, double pressurePa)
    {
        this.first = first;
        this.second = second;
        this.pair = pair;
        this.firstData = firstData;
        this.secondData = secondData;
        this.alpha = pair.alpha();
        this.pairFirstIsFirst = pair.first().equals(first);
        this.rangeLow = rangeLow;
        this.rangeHigh = rangeHigh;
        this.pressurePa = pressurePa;
    }

    /** Returns the fast path for this exact binary pair and pressure, or null (fallback to the injected VLE). */
    static DistillationFastVle create(ThermoApi.VleModel model, SpeciesId first, SpeciesId second,
                                      double pressurePa)
    {
        if (!(model instanceof GammaPhiVleModel bundled)) return null;
        if (first == null || second == null || first.equals(second)) return null;
        if (!(Double.isFinite(pressurePa)) || pressurePa <= 0.0) return null;
        ThermoProperties properties = bundled.properties();
        BinaryVleDataset binaryData = bundled.binaryData();
        Optional<ThermoPropertyData> firstData = properties.find(first);
        Optional<ThermoPropertyData> secondData = properties.find(second);
        Optional<BinaryPairData> pair = binaryData.find(first, second);
        if (firstData.isEmpty() || secondData.isEmpty() || pair.isEmpty()) return null;
        BinaryPairData data = pair.get();
        double low = Math.max(Math.max(firstData.get().antoine().validMinK(),
                secondData.get().antoine().validMinK()), data.validMinK());
        double high = Math.min(Math.min(firstData.get().antoine().validMaxK(),
                secondData.get().antoine().validMaxK()), data.validMaxK());
        if (!(low < high)) return null;
        return new DistillationFastVle(first, second, data, firstData.get(), secondData.get(),
                low, high, pressurePa);
    }

    SpeciesId first()
    {
        return first;
    }

    SpeciesId second()
    {
        return second;
    }

    /**
     * Solves the binary bubble point at a liquid mole fraction of {@code first}.
     *
     * @param out receives {temperatureK, yFirst, ySecond, kFirst, kSecond}; reused by the caller
     * @param hintTemperatureK previous stage temperature (or NaN for a cold start)
     * @param what              description used in diagnostics
     */
    void bubble(double firstMoleFraction, double hintTemperatureK, double[] out, String what)
    {
        double xa = firstMoleFraction;
        if (!Double.isFinite(xa) || xa < 0.0 || xa > 1.0)
            throw new IllegalArgumentException("liquid mole fraction must be within [0, 1], got " + xa);
        double xb = 1.0 - xa;
        if (!(xa > 0.0) || !(xb > 0.0))
            throw new DistillationFastVleException(what + " needs a two-component liquid composition");
        double temperature = solveTemperature(xa, hintTemperatureK, what);
        double pairFirst = pairFirstIsFirst ? xa : xb;
        double[] gamma = NrtlActivityModel.gammaBinary(pairFirst, alpha,
                pair.tauFirstToSecond(temperature), pair.tauSecondToFirst(temperature));
        double gammaFirst = pairFirstIsFirst ? gamma[0] : gamma[1];
        double gammaSecond = pairFirstIsFirst ? gamma[1] : gamma[0];
        double psatFirst = firstData.antoine().saturationPressurePa(temperature);
        double psatSecond = secondData.antoine().saturationPressurePa(temperature);
        double firstTerm = xa * gammaFirst * psatFirst;
        double secondTerm = xb * gammaSecond * psatSecond;
        double total = firstTerm + secondTerm;
        if (!(total > 0.0) || !Double.isFinite(total))
            throw new DistillationFastVleException(what + " produced a non-positive bubble pressure");
        out[0] = temperature;
        out[1] = firstTerm / total;
        out[2] = secondTerm / total;
        out[3] = gammaFirst * psatFirst / pressurePa;
        out[4] = gammaSecond * psatSecond / pressurePa;
    }

    /** Pure-component bubble temperature (used by the non-volatile data probe). */
    double pureBubbleTemperature(int index, double hintTemperatureK)
    {
        return solveTemperature(index == 0 ? 1.0 : 0.0, hintTemperatureK, "pure-component bubble point");
    }

    /**
     * Core safeguarded Newton on the bubble residual. {@code xa} = 1 or 0 selects
     * the pure-component form (no activity coefficient, no pair), otherwise the
     * binary mixture form.
     */
    private double solveTemperature(double xa, double hintTemperatureK, String what)
    {
        double low = rangeLow;
        double high = rangeHigh;
        double fLow = residual(xa, low);
        double fHigh = residual(xa, high);
        if (!Double.isFinite(fLow) || !Double.isFinite(fHigh))
            throw new DistillationFastVleException(what + " residual is not finite at the declared window limits");
        if (fLow > 0.0 || fHigh < 0.0)
            throw new DistillationFastVleException(String.format(Locale.ROOT,
                    "%s is not bracketed at P = %.6g Pa: residual is %.6g at %.4f K and %.6g at %.4f K "
                            + "(declared data window); refusing to extrapolate",
                    what, pressurePa, fLow, low, fHigh, high));
        if (fLow == 0.0) return low;
        if (fHigh == 0.0) return high;
        double temperature = Double.isFinite(hintTemperatureK)
                ? Math.min(Math.max(hintTemperatureK, low + 1.0e-6 * (high - low)),
                high - 1.0e-6 * (high - low))
                : 0.5 * (low + high);
        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++)
        {
            double value = residual(xa, temperature);
            if (!Double.isFinite(value))
                throw new DistillationFastVleException(what + " residual became non-finite during the solve");
            if (Math.abs(value) <= RESIDUAL_TOLERANCE_PA || high - low <= TEMPERATURE_TOLERANCE_K)
                return high - low <= TEMPERATURE_TOLERANCE_K ? 0.5 * (low + high) : temperature;
            if (value < 0.0) low = temperature;
            else high = temperature;
            double slope = derivative(xa, temperature);
            double next;
            if (Double.isFinite(slope) && slope > 0.0)
                next = temperature - value / slope;
            else
                next = 0.5 * (low + high);
            double width = high - low;
            if (!Double.isFinite(next) || next <= low || next >= high || Math.abs(next - temperature) > 0.3 * width)
                next = 0.5 * (low + high);
            temperature = next;
        }
        if (high - low <= 1.0e-6)
            return 0.5 * (low + high);
        throw new DistillationFastVleException(String.format(Locale.ROOT,
                "%s did not converge after %d safeguarded Newton iterations (bracket [%.6f, %.6f] K)",
                what, MAX_ITERATIONS, low, high));
    }

    /** Bubble residual in Pa; pure components skip activity coefficients. */
    private double residual(double xa, double temperature)
    {
        if (xa >= 1.0)
            return firstData.antoine().saturationPressurePa(temperature) - pressurePa;
        if (xa <= 0.0)
            return secondData.antoine().saturationPressurePa(temperature) - pressurePa;
        double pairFirst = pairFirstIsFirst ? xa : 1.0 - xa;
        double[] gamma = NrtlActivityModel.gammaBinary(pairFirst, alpha,
                pair.tauFirstToSecond(temperature), pair.tauSecondToFirst(temperature));
        double gammaFirst = pairFirstIsFirst ? gamma[0] : gamma[1];
        double gammaSecond = pairFirstIsFirst ? gamma[1] : gamma[0];
        return xa * gammaFirst * firstData.antoine().saturationPressurePa(temperature)
                + (1.0 - xa) * gammaSecond * secondData.antoine().saturationPressurePa(temperature)
                - pressurePa;
    }

    /** Analytic derivative ignoring d(gamma)/dT; the bracket safeguard keeps the iteration global. */
    private double derivative(double xa, double temperature)
    {
        if (xa >= 1.0)
            return psatSlope(firstData, temperature);
        if (xa <= 0.0)
            return psatSlope(secondData, temperature);
        double pairFirst = pairFirstIsFirst ? xa : 1.0 - xa;
        double[] gamma = NrtlActivityModel.gammaBinary(pairFirst, alpha,
                pair.tauFirstToSecond(temperature), pair.tauSecondToFirst(temperature));
        double gammaFirst = pairFirstIsFirst ? gamma[0] : gamma[1];
        double gammaSecond = pairFirstIsFirst ? gamma[1] : gamma[0];
        return xa * gammaFirst * psatSlope(firstData, temperature)
                + (1.0 - xa) * gammaSecond * psatSlope(secondData, temperature);
    }

    private static double psatSlope(ThermoPropertyData data, double temperature)
    {
        ThermoPropertyData.Antoine antoine = data.antoine();
        double denominator = antoine.c() + temperature;
        if (!(denominator > 0.0)) return Double.NaN;
        double psat = antoine.saturationPressurePa(temperature);
        return psat * LOG10 * antoine.b() / (denominator * denominator);
    }

    /** Internal non-convergence/bracket failure; the solver maps it to a stable DIST_* code. */
    static final class DistillationFastVleException extends RuntimeException
    {
        private static final long serialVersionUID = 1L;

        DistillationFastVleException(String message)
        {
            super(message);
        }
    }
}
