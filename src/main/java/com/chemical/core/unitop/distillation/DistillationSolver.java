package com.chemical.core.unitop.distillation;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import com.chemical.core.thermo.impl.ThermoException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Simplified equilibrium-stage distillation with constant molar overflow (CMO).
 *
 * <h2>Model statement (read this before trusting any number)</h2>
 * <p>P3.5-3a first version: equilibrium stages (Murphree efficiency exactly 1),
 * <b>constant molar overflow</b> inside each column section, a stage-wise bubble
 * point from the injected {@link ThermoApi.VleModel}, a total condenser
 * ({@code x_D = y_1}) and an <b>independent</b> partial-vapourisation equilibrium
 * reboiler. {@code N} counts only the stages inside the column; the total
 * condenser and the reboiler are not stages, so the column has {@code N + 1} VLE
 * boundaries. The model solves M-E-S with CMO replacing the per-stage enthalpy
 * equations; {@code Qc}/{@code Qr} are post-solve energy boundaries and the
 * overall energy residual is a consistency diagnostic, not a constraint. It is
 * <b>not</b> a rigorous MESH model and must never be presented as one.</p>
 *
 * <h2>Algorithm</h2>
 * <p>Wang-Henke form: each outer iteration takes the stage bubble points at the
 * current liquid composition, assembles one tridiagonal component balance per
 * species (rows 1..N are stages, row N+1 is the reboiler boundary), solves with
 * Thomas' algorithm and recomputes the bubble points from the new compositions.
 * A rejected trial (negative composition or a bubble point outside the declared
 * VLE window) is damped towards the previous profile with the fixed sequence
 * 1/2, 1/4, ..., 1/1024; nothing is clamped and the VLE is never extrapolated.
 * The final verify pass recomputes the material balances, normalisation, bubble
 * residual, azeotrope limit and energy boundaries from the converged profile, so
 * a small step alone is never accepted as convergence evidence.</p>
 *
 * <p>The solver is deterministic: no random numbers, no wall clock, no parallel
 * reduction order; species are iterated in insertion order. Two fresh solver
 * instances solving the same input are bitwise identical (JUnit asserts this).
 * A solver instance also keeps its last converged profile as a deterministic
 * warm start for the next step of the same case, and the iteration is polished
 * to near machine precision after the specification criterion is met, so a cold
 * and a warm solve of the same input agree on the same fixed point to 1e-9
 * (JUnit asserts the comparison and the bitwise cold-start case). It is not
 * thread-safe (it caches one azeotrope per binary pair/pressure and the warm
 * start).</p>
 *
 * <h2>Units</h2>
 * <p>Everything is core SI: mol/s, K, Pa, W, J/mol.</p>
 */
public final class DistillationSolver
{
    /** Default maximum number of Wang-Henke outer iterations (specification cap). */
    public static final int MAX_OUTER_ITERATIONS = 300;
    /** Largest accepted temperature-convergence tolerance, K. */
    public static final double MAX_TEMPERATURE_TOLERANCE_K = 1.0e-4;
    /** Largest accepted composition-convergence tolerance. */
    public static final double MAX_COMPOSITION_TOLERANCE = 1.0e-6;

    private static final double RELATIVE_FLOW_EPSILON = 1.0e-9;
    private static final double TRACE_MOLE_FRACTION = 1.0e-10;
    private static final double AZEOTROPE_SCAN_STEPS = 400.0;
    private static final double AZEOTROPE_TOLERANCE = 1.0e-11;
    private static final int AZEOTROPE_BISECTION_ITERATIONS = 120;
    /**
     * After the specification convergence criterion is met, the iteration is
     * polished down to (near) machine precision so that a cold solve and a warm
     * solve of the same input end on the same fixed point (determinism).
     */
    private static final double POLISH_COMPOSITION_TOLERANCE = 1.0e-12;
    private static final double POLISH_TEMPERATURE_TOLERANCE = 1.0e-10;
    private static final int POLISH_ITERATION_BUDGET = 16;
    private static final double[] DAMPING_SEQUENCE = {1.0, 0.5, 0.25, 0.125, 0.0625, 0.03125,
            0.015625, 0.0078125, 1.0 / 1024.0};

    private final ThermoApi.VleModel vle;
    private final ThermoApi.EnthalpyService enthalpy;
    private final Map<String, Optional<Azeotrope>> azeotropeCache = new HashMap<>();
    /**
     * Last converged profile, reused as the initial guess of the next solve when
     * the case is unchanged. This is a deterministic performance cache: it only
     * changes the iteration path; a JUnit test asserts that a warm solve gives
     * the same converged profile as a cold solve. The solver is not thread-safe.
     */
    private WarmStart warmStart;

    public DistillationSolver(ThermoApi.VleModel vle, ThermoApi.EnthalpyService enthalpy)
    {
        if (vle == null) throw new IllegalArgumentException("a VLE model is required");
        this.vle = vle;
        this.enthalpy = enthalpy;
    }

    /** Solves one steady-state CMO column. Never throws for an infeasible operating point. */
    public DistillationResult solve(DistillationInput input)
    {
        if (input == null) throw new IllegalArgumentException("distillation input is required");
        Work work = new Work(input);
        try
        {
            DistillationResult result = work.run();
            if (result.converged()) rememberWarmStart(work);
            return result;
        }
        catch (SolveFailure failure)
        {
            return DistillationResult.failure(failure.code(), failure.getMessage());
        }
    }

    private void rememberWarmStart(Work work)
    {
        WarmStart warm = new WarmStart();
        warm.species = work.species.clone();
        warm.stages = work.n;
        warm.feedStage = work.in.feedStage();
        warm.pressurePa = work.in.pressurePa();
        warm.distillateFlow = work.d;
        warm.refluxRatio = work.in.refluxRatio();
        warm.feedComposition = work.z.clone();
        warm.temperature = work.temperature.clone();
        warm.x = new double[work.n + 2][];
        for (int stage = 1; stage <= work.n + 1; stage++) warm.x[stage] = work.x[stage].clone();
        warmStart = warm;
    }

    /** Cached initial profile; matched on the physics-defining inputs only. */
    private static final class WarmStart
    {
        private SpeciesId[] species;
        private int stages;
        private int feedStage;
        private double pressurePa;
        private double distillateFlow;
        private double refluxRatio;
        private double[] feedComposition;
        private double[] temperature;
        private double[][] x;

        private boolean matches(SpeciesId[] candidateSpecies, int candidateStages, int candidateFeedStage,
                                double candidatePressure, double candidateDistillate, double candidateReflux,
                                double[] candidateFeedComposition)
        {
            if (species.length != candidateSpecies.length || stages != candidateStages
                    || feedStage != candidateFeedStage) return false;
            if (Math.abs(pressurePa - candidatePressure) > 1.0e-9 * Math.max(1.0, Math.abs(pressurePa)))
                return false;
            if (Math.abs(distillateFlow - candidateDistillate)
                    > 1.0e-12 * Math.max(1.0, Math.abs(distillateFlow))) return false;
            if (Math.abs(refluxRatio - candidateReflux)
                    > 1.0e-12 * Math.max(1.0, Math.abs(refluxRatio))) return false;
            for (int i = 0; i < species.length; i++)
            {
                if (!species[i].equals(candidateSpecies[i])) return false;
                if (Math.abs(feedComposition[i] - candidateFeedComposition[i]) > 1.0e-12) return false;
            }
            return true;
        }
    }

    // ------------------------------------------------------------------
    // structured internal failure
    // ------------------------------------------------------------------

    private static final class SolveFailure extends RuntimeException
    {
        private static final long serialVersionUID = 1L;
        private final String code;

        private SolveFailure(String code, String message)
        {
            super(message);
            this.code = code;
        }

        private String code()
        {
            return code;
        }
    }

    private record Azeotrope(SpeciesId light, double lightMoleFraction, double temperatureK)
    {
    }

    private record Energy(double condenserDutyW, double reboilerDutyW, double residualW,
                          double relativeResidual, boolean available, double feedMolarEnthalpyJPerMol,
                          List<String> warnings)
    {
    }

    // ------------------------------------------------------------------
    // per-solve state
    // ------------------------------------------------------------------

    private final class Work
    {
        private final DistillationInput in;
        private final int n;
        private final int c;
        private final SpeciesId[] species;
        private final double[] z;
        private final double[] xd;
        private final double[][] x;
        private final double[][] y;
        private final double[][] k;
        private final double[] temperature;
        private final double[] liquidFlow;
        private final double[] vapourFlow;
        private final boolean[] volatileSpecies;
        private final List<SpeciesId> nonVolatile = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();
        private final double[] a;
        private final double[] b;
        private final double[] coefC;
        private final double[] rhs;
        private final double[] cp;
        private final double[] dp;
        private final double[][] solution;
        private final double[] trial;
        private final double[][] trialX;
        private final double[] trialTemperature;
        private final double[][] trialK;
        private final double[][] trialY;
        /** Fast bundled-data bubble path; null means the injected VLE model is used for every bubble. */
        private final DistillationFastVle fast;
        /** Reused result carrier and scratch buffer for the fast bubble path (no per-call objects). */
        private final Bubble fastBubble;
        private final double[] fastOut = new double[5];
        private double fastHint = Double.NaN;

        private double f;
        private double d;
        private double bFlow;
        private double lr;
        private double vr;
        private double ls;
        private double vs;
        private double q;
        private double feedEnthalpyJPerMol = Double.NaN;
        private boolean feedEnthalpyKnown;
        private int traceZeroed;
        private int dampingFallbacks;
        private double minimumDamping = 1.0;
        private double rT;
        private double rX;
        private double rM;
        private double rAll;
        private double rN;
        private double rP;
        private int iterations;
        private boolean compositionExtrapolation;
        private double feedNormalisationDeviation;
        private double azeotropeLightMoleFraction = Double.NaN;
        private double azeotropeTemperatureK = Double.NaN;

        private Work(DistillationInput in)
        {
            this.in = in;
            this.n = in.stageCount();
            Map<SpeciesId, Double> composition = in.feedMoleFractions();
            this.c = composition.size();
            this.species = new SpeciesId[c];
            this.z = new double[c];
            int index = 0;
            for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
            {
                species[index] = entry.getKey();
                z[index] = entry.getValue();
                index++;
            }
            this.xd = new double[c];
            this.x = new double[n + 2][c];
            this.y = new double[n + 2][c];
            this.k = new double[n + 2][c];
            this.temperature = new double[n + 2];
            this.liquidFlow = new double[n + 2];
            this.vapourFlow = new double[n + 2];
            this.volatileSpecies = new boolean[c];
            this.a = new double[n + 2];
            this.b = new double[n + 2];
            this.coefC = new double[n + 2];
            this.rhs = new double[n + 2];
            this.cp = new double[n + 2];
            this.dp = new double[n + 2];
            this.solution = new double[n + 2][c];
            this.trial = new double[c];
            this.trialX = new double[n + 2][c];
            this.trialTemperature = new double[n + 2];
            this.trialK = new double[n + 2][c];
            this.trialY = new double[n + 2][c];
            this.fast = c == 2
                    ? DistillationFastVle.create(vle, species[0], species[1], in.pressurePa())
                    : null;
            this.fastBubble = fast == null ? null : new Bubble(0.0, new double[2], new double[2]);
        }

        private DistillationResult run()
        {
            validateInputs();
            setupFlows();
            classifySpecies();
            q = determineFeedQuality();
            initialiseProfile();
            iterate();
            return verifyAndBuild();
        }

        // ----------------------------------------------------------
        // validation and flows
        // ----------------------------------------------------------

        private void validateInputs()
        {
            if (!Double.isFinite(in.feedMolarFlow()) || in.feedMolarFlow() <= 1.0e-12)
                throw failure(DistillationDiagnostics.DIST_NO_FEED,
                        "feed total molar flow must be finite and > 1e-12 mol/s, got " + in.feedMolarFlow());
            if (!Double.isFinite(in.feedTemperatureK()) || in.feedTemperatureK() <= 0.0)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "feed temperature must be finite and > 0 K, got " + in.feedTemperatureK());
            if (!Double.isFinite(in.feedPressurePa()) || in.feedPressurePa() < 0.0)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "feed pressure must be finite and >= 0 Pa, got " + in.feedPressurePa());
            if (!Double.isFinite(in.pressurePa()) || in.pressurePa() <= 0.0)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "column pressure must be finite and > 0 Pa, got " + in.pressurePa());
            if (n < 1)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT, "stage count N must be >= 1, got " + n);
            if (in.feedStage() < 1 || in.feedStage() > n)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "feed stage f must be within 1..N = 1.." + n + ", got " + in.feedStage());
            if (!Double.isFinite(in.refluxRatio()) || in.refluxRatio() < 0.0)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "reflux ratio R must be finite and >= 0, got " + in.refluxRatio());
            if (!Double.isFinite(in.distillateFlow()) || in.distillateFlow() <= 0.0
                    || in.distillateFlow() >= in.feedMolarFlow())
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "distillate flow D must be finite and 0 < D < F, got " + in.distillateFlow());
            if (!Double.isFinite(in.temperatureToleranceK()) || in.temperatureToleranceK() <= 0.0
                    || in.temperatureToleranceK() > MAX_TEMPERATURE_TOLERANCE_K)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "temperature tolerance must be in (0, " + MAX_TEMPERATURE_TOLERANCE_K
                                + "] K, got " + in.temperatureToleranceK());
            if (!Double.isFinite(in.compositionTolerance()) || in.compositionTolerance() <= 0.0
                    || in.compositionTolerance() > MAX_COMPOSITION_TOLERANCE)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "composition tolerance must be in (0, " + MAX_COMPOSITION_TOLERANCE
                                + "], got " + in.compositionTolerance());
            if (!Double.isFinite(in.materialTolerance()) || in.materialTolerance() <= 0.0)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "material tolerance must be finite and > 0 mol/s, got " + in.materialTolerance());
            if (!Double.isFinite(in.energyTolerance()) || in.energyTolerance() <= 0.0)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "energy tolerance must be finite and > 0, got " + in.energyTolerance());
            if (in.maxOuterIterations() < 1 || in.maxOuterIterations() > MAX_OUTER_ITERATIONS)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "max outer iterations must be within 1.." + MAX_OUTER_ITERATIONS
                                + ", got " + in.maxOuterIterations());

            double total = 0.0;
            for (int i = 0; i < c; i++)
            {
                double value = z[i];
                if (!Double.isFinite(value) || value < 0.0)
                    throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                            "feed mole fraction of " + species[i] + " must be finite and >= 0, got " + value);
                total += value;
            }
            if (!(total > 0.0))
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "feed composition has no positive mole fraction");
            feedNormalisationDeviation = Math.abs(total - 1.0);
            for (int i = 0; i < c; i++) z[i] /= total;
            if (feedNormalisationDeviation > 1.0e-9)
                warnings.add(String.format(Locale.ROOT,
                        "feed composition was renormalised (deviation from 1 was %.3e)", feedNormalisationDeviation));
        }

        private void setupFlows()
        {
            f = in.feedMolarFlow();
            d = in.distillateFlow();
            bFlow = f - d;
            lr = in.refluxRatio() * d;
            vr = (in.refluxRatio() + 1.0) * d;
            double epsilon = RELATIVE_FLOW_EPSILON * Math.max(f, 1.0);
            if (bFlow <= 0.0)
                throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                        "bottoms flow B = F - D must be > 0, got " + bFlow);
            if (lr < -epsilon || vr < -epsilon)
                throw failure(DistillationDiagnostics.DIST_NEGATIVE_FLOW,
                        "negative internal flow: L_r = " + lr + ", V_r = " + vr + " mol/s");
            if (lr < epsilon && in.feedStage() > 1)
                throw failure(DistillationDiagnostics.DIST_DRY_STAGE,
                        "rectifying section has no liquid (L_r = " + lr + " mol/s with R = "
                                + in.refluxRatio() + " and feed stage " + in.feedStage() + " > 1)");
            liquidFlow[1] = lr;
            vapourFlow[1] = vr;
        }

        private double determineFeedQuality()
        {
            Map<SpeciesId, Double> feedComposition = compositionOf(z);
            Bubble bubble = bubblePointAt(feedComposition, "feed bubble point");
            double bubbleTemperature = bubble.temperatureK;
            double feedTemperature = in.feedTemperatureK();
            double feedQuality;
            if (Math.abs(feedTemperature - bubbleTemperature) <= 1.0e-6 * bubbleTemperature)
            {
                feedQuality = 1.0;
            }
            else
            {
                Bubble dew = dewPointAt(feedComposition, "feed dew point");
                if (Math.abs(feedTemperature - dew.temperatureK) <= 1.0e-6 * dew.temperatureK)
                {
                    feedQuality = 0.0;
                }
                else
                {
                    feedQuality = enthalpyBasedFeedQuality(feedComposition, bubbleTemperature, dew.temperatureK);
                }
            }
            ls = lr + feedQuality * f;
            vs = vr - (1.0 - feedQuality) * f;
            double epsilon = RELATIVE_FLOW_EPSILON * Math.max(f, 1.0);
            if (ls < epsilon)
                throw failure(DistillationDiagnostics.DIST_DRY_STAGE,
                        "stripping section has no liquid (L_s = " + ls + " mol/s, q = " + feedQuality + ")");
            if (vs < epsilon)
                throw failure(DistillationDiagnostics.DIST_NO_VAPOR_FLOW,
                        "stripping section has no rising vapour (V_s = " + vs + " mol/s, q = " + feedQuality + ")");
            for (int stage = 1; stage <= n; stage++)
            {
                liquidFlow[stage] = stage < in.feedStage() ? lr : ls;
                vapourFlow[stage] = stage <= in.feedStage() ? vr : vs;
            }
            vapourFlow[n + 1] = vs;
            return feedQuality;
        }

        private double enthalpyBasedFeedQuality(Map<SpeciesId, Double> feedComposition, double bubbleTemperature,
                                                double dewTemperature)
        {
            if (enthalpy == null)
                throw failure(DistillationDiagnostics.DIST_ENTHALPY_UNAVAILABLE,
                        "no enthalpy service was injected, so the feed thermal state q cannot be derived "
                                + "from the feed temperature");
            double liquidSaturated = mixtureEnthalpy(feedComposition, Phase.LIQUID, bubbleTemperature);
            double vapourSaturated = mixtureEnthalpy(feedComposition, Phase.GAS, dewTemperature);
            double feedTemperature = in.feedTemperatureK();
            double feedEnthalpy;
            if (feedTemperature <= bubbleTemperature)
            {
                feedEnthalpy = mixtureEnthalpy(feedComposition, Phase.LIQUID, feedTemperature);
            }
            else if (feedTemperature >= dewTemperature)
            {
                feedEnthalpy = mixtureEnthalpy(feedComposition, Phase.GAS, feedTemperature);
            }
            else
            {
                double linear = (dewTemperature - feedTemperature) / (dewTemperature - bubbleTemperature);
                feedEnthalpy = linear * liquidSaturated + (1.0 - linear) * vapourSaturated;
            }
            double latent = vapourSaturated - liquidSaturated;
            if (!(Math.abs(latent) > 1.0e-9))
                throw failure(DistillationDiagnostics.DIST_ENTHALPY_UNAVAILABLE,
                        "feed enthalpy of vaporisation is zero; q cannot be derived from the enthalpy service");
            feedEnthalpyJPerMol = feedEnthalpy;
            feedEnthalpyKnown = true;
            return (vapourSaturated - feedEnthalpy) / latent;
        }

        // ----------------------------------------------------------
        // VLE helpers
        // ----------------------------------------------------------

        private void classifySpecies()
        {
            // Spec 4.3.4: a species with no property data is treated as non-volatile
            // and listed in the result. The fast path only exists when both species
            // have full Antoine + NRTL data, so every species is volatile there.
            if (fast != null)
            {
                for (int i = 0; i < c; i++) volatileSpecies[i] = true;
                return;
            }
            LinkedHashMap<SpeciesId, Double> probe = new LinkedHashMap<>();
            double positiveTotal = 0.0;
            for (int i = 0; i < c; i++)
            {
                volatileSpecies[i] = true;
                if (z[i] > 0.0)
                {
                    probe.put(species[i], z[i]);
                    positiveTotal += z[i];
                }
            }
            for (Map.Entry<SpeciesId, Double> entry : probe.entrySet())
                entry.setValue(entry.getValue() / positiveTotal);
            while (!probe.isEmpty())
            {
                try
                {
                    vle.bubblePoint(probe, in.pressurePa());
                    break;
                }
                catch (MissingThermoDataException missing)
                {
                    int index = missing.species() == null ? -1 : indexOf(missing.species());
                    if (index >= 0 && volatileSpecies[index] && isMissingPropertyData(missing.getMessage()))
                    {
                        volatileSpecies[index] = false;
                        nonVolatile.add(species[index]);
                        probe.remove(species[index]);
                        continue;
                    }
                    throw vleFailure(missing, "feed bubble point");
                }
                catch (ThermoException thermo)
                {
                    throw vleFailure(thermo, "feed bubble point");
                }
            }
            if (probe.isEmpty() && hasPositiveFeed())
                throw failure(DistillationDiagnostics.DIST_VLE_UNAVAILABLE,
                        "no feed species has usable VLE data; every component would be treated as non-volatile");
            if (!nonVolatile.isEmpty())
                warnings.add("species treated as non-volatile (no Antoine/activity data): " + nonVolatile);
        }

        private boolean hasPositiveFeed()
        {
            for (double value : z)
            {
                if (value > 0.0) return true;
            }
            return false;
        }

        private boolean isMissingPropertyData(String message)
        {
            if (message == null) return false;
            String lower = message.toLowerCase(Locale.ROOT);
            return lower.contains("not in the loaded") || lower.contains("tier-1 property set")
                    || lower.contains("no tier-1 property");
        }

        private final class Bubble
        {
            private double temperatureK;
            private final double[] vapour;
            private final double[] kValues;

            private Bubble(double temperatureK, double[] vapour, double[] kValues)
            {
                this.temperatureK = temperatureK;
                this.vapour = vapour;
                this.kValues = kValues;
            }

            private double temperatureK()
            {
                return temperatureK;
            }
        }

        /** Bubble point of a stage composition; zeros are used for non-volatile species and traces. */
        private Bubble bubbleAt(double[] composition, String what)
        {
            if (fast != null && composition[0] > TRACE_MOLE_FRACTION && composition[1] > TRACE_MOLE_FRACTION)
            {
                try
                {
                    fast.bubble(composition[0] / (composition[0] + composition[1]), fastHint, fastOut, what);
                }
                catch (DistillationFastVle.DistillationFastVleException exception)
                {
                    throw fastFailure(exception, what);
                }
                fastHint = fastOut[0];
                fastBubble.vapour[0] = fastOut[1];
                fastBubble.vapour[1] = fastOut[2];
                fastBubble.kValues[0] = fastOut[3];
                fastBubble.kValues[1] = fastOut[4];
                fastBubble.temperatureK = fastOut[0];
                return fastBubble;
            }
            Map<SpeciesId, Double> vleComposition = new LinkedHashMap<>();
            double volatileTotal = 0.0;
            for (int i = 0; i < c; i++)
            {
                if (!volatileSpecies[i] || composition[i] == 0.0) continue;
                if (composition[i] < TRACE_MOLE_FRACTION)
                {
                    traceZeroed++;
                    continue;
                }
                vleComposition.put(species[i], composition[i]);
                volatileTotal += composition[i];
            }
            if (!(volatileTotal > 0.0))
                throw failure(DistillationDiagnostics.DIST_VLE_UNAVAILABLE,
                        what + ": no volatile species has a positive liquid mole fraction");
            for (Map.Entry<SpeciesId, Double> entry : vleComposition.entrySet())
                entry.setValue(entry.getValue() / volatileTotal);
            return bubblePointAt(vleComposition, what);
        }

        private Bubble bubblePointAt(Map<SpeciesId, Double> vleComposition, String what)
        {
            if (fast != null)
            {
                double firstValue = vleComposition.getOrDefault(species[0], 0.0);
                double secondValue = vleComposition.getOrDefault(species[1], 0.0);
                if (firstValue > 0.0 && secondValue > 0.0)
                {
                    double total = 0.0;
                    for (double value : vleComposition.values()) total += value;
                    if (Math.abs(total - firstValue - secondValue) <= 1.0e-15 * total)
                    {
                        try
                        {
                            fast.bubble(firstValue / total, fastHint, fastOut, what);
                        }
                        catch (DistillationFastVle.DistillationFastVleException exception)
                        {
                            throw fastFailure(exception, what);
                        }
                        fastHint = fastOut[0];
                        fastBubble.temperatureK = fastOut[0];
                        fastBubble.vapour[0] = fastOut[1];
                        fastBubble.vapour[1] = fastOut[2];
                        fastBubble.kValues[0] = fastOut[3];
                        fastBubble.kValues[1] = fastOut[4];
                        return fastBubble;
                    }
                }
            }
            ThermoApi.VleResult result;
            try
            {
                result = vle.bubblePoint(vleComposition, in.pressurePa());
            }
            catch (ThermoException thermo)
            {
                throw vleFailure(thermo, what);
            }
            double[] vapour = new double[c];
            double[] kValues = new double[c];
            for (Map.Entry<SpeciesId, Double> entry : result.vapourMoleFractions().entrySet())
            {
                int index = indexOf(entry.getKey());
                if (index >= 0) vapour[index] = entry.getValue();
            }
            for (int i = 0; i < c; i++)
            {
                double liquid = vleComposition.getOrDefault(species[i], 0.0);
                kValues[i] = liquid > 0.0 ? vapour[i] / liquid : 0.0;
            }
            return new Bubble(result.temperatureK(), vapour, kValues);
        }

        private Bubble dewPointAt(Map<SpeciesId, Double> composition, String what)
        {
            ThermoApi.VleResult result;
            try
            {
                result = vle.dewPoint(composition, in.pressurePa());
            }
            catch (ThermoException thermo)
            {
                throw vleFailure(thermo, what);
            }
            return new Bubble(result.temperatureK(), new double[c], new double[c]);
        }

        private SolveFailure vleFailure(ThermoException exception, String what)
        {
            String message = exception.getMessage() == null ? exception.toString() : exception.getMessage();
            return classifyVleFailure(message, what);
        }

        private SolveFailure fastFailure(DistillationFastVle.DistillationFastVleException exception, String what)
        {
            return classifyVleFailure(exception.getMessage() == null ? exception.toString() : exception.getMessage(),
                    what);
        }

        private SolveFailure classifyVleFailure(String message, String what)
        {
            String lower = message.toLowerCase(Locale.ROOT);
            boolean temperature = lower.contains("declared window") || lower.contains("validity range")
                    || lower.contains("outside the declared") || lower.contains("not bracketed")
                    || lower.contains("temperature range") || lower.contains("temperature window");
            String code = temperature
                    ? DistillationDiagnostics.DIST_TEMPERATURE_OUT_OF_RANGE
                    : DistillationDiagnostics.DIST_VLE_UNAVAILABLE;
            return new SolveFailure(code, what + " failed: " + message);
        }

        private int indexOf(SpeciesId id)
        {
            for (int i = 0; i < c; i++)
            {
                if (species[i].equals(id)) return i;
            }
            return -1;
        }

        private Map<SpeciesId, Double> compositionOf(double[] composition)
        {
            LinkedHashMap<SpeciesId, Double> map = new LinkedHashMap<>();
            for (int i = 0; i < c; i++)
            {
                if (composition[i] > 0.0) map.put(species[i], composition[i]);
            }
            return map;
        }

        private double[] copyOf(double[] composition)
        {
            return composition.clone();
        }

        // ----------------------------------------------------------
        // initial profile
        // ----------------------------------------------------------

        private void initialiseProfile()
        {
            WarmStart warm = warmStart;
            if (warm != null && warm.matches(species, n, in.feedStage(), in.pressurePa(), d,
                    in.refluxRatio(), z))
            {
                // deterministic warm start from the previous converged profile
                for (int stage = 1; stage <= n + 1; stage++)
                {
                    System.arraycopy(warm.x[stage], 0, x[stage], 0, c);
                    temperature[stage] = warm.temperature[stage];
                }
                compileBubblePoints();
                return;
            }
            Map<SpeciesId, Double> feedComposition = compositionOf(z);
            Bubble bubble = bubblePointAt(feedComposition, "initial bubble point");
            for (int stage = 1; stage <= n + 1; stage++)
            {
                System.arraycopy(z, 0, x[stage], 0, c);
                System.arraycopy(bubble.vapour, 0, y[stage], 0, c);
                System.arraycopy(bubble.kValues, 0, k[stage], 0, c);
                temperature[stage] = bubble.temperatureK;
            }
        }

        // ----------------------------------------------------------
        // Wang-Henke iteration
        // ----------------------------------------------------------

        private void iterate()
        {
            int consecutive = 0;
            boolean polished = false;
            int polishIterations = 0;
            double previousStep = Double.NaN;
            int growingSteps = 0;
            for (iterations = 1; iterations <= in.maxOuterIterations(); iterations++)
            {
                // The profile's T/y/K arrays are kept consistent with the current x:
                // the cold initialiser fills them from the feed bubble point, the
                // warm initialiser calls compileBubblePoints() once, and every
                // accepted candidate writes the candidate bubble values. Recomputing
                // them here would duplicate one bubble solve per stage per iteration.
                double[][] oldX = new double[n + 2][c];
                double[] oldTemperature = new double[n + 2];
                for (int stage = 1; stage <= n + 1; stage++)
                {
                    System.arraycopy(x[stage], 0, oldX[stage], 0, c);
                    oldTemperature[stage] = temperature[stage];
                }
                solveTridiagonalSystems();
                acceptCandidate();
                double temperatureStep = 0.0;
                double compositionStep = 0.0;
                for (int stage = 1; stage <= n + 1; stage++)
                {
                    temperatureStep = Math.max(temperatureStep, Math.abs(temperature[stage] - oldTemperature[stage]));
                    for (int i = 0; i < c; i++)
                        compositionStep = Math.max(compositionStep, Math.abs(x[stage][i] - oldX[stage][i]));
                }
                rT = temperatureStep;
                rX = compositionStep;
                if (Double.isFinite(previousStep) && compositionStep > 1.0e-2 && compositionStep > previousStep)
                    growingSteps++;
                else
                    growingSteps = 0;
                previousStep = compositionStep;
                if (growingSteps >= 5)
                    throw failure(DistillationDiagnostics.DIST_NOT_CONVERGED,
                            "Wang-Henke iteration diverged at iteration " + iterations
                                    + ": max |dx| grew for 5 consecutive steps to " + compositionStep);
                if (polished)
                {
                    polishIterations++;
                    if ((compositionStep <= POLISH_COMPOSITION_TOLERANCE
                            && temperatureStep <= POLISH_TEMPERATURE_TOLERANCE)
                            || polishIterations >= POLISH_ITERATION_BUDGET) return;
                    continue;
                }
                if (compositionStep <= in.compositionTolerance() && temperatureStep <= in.temperatureToleranceK())
                {
                    consecutive++;
                    if (consecutive >= 2) polished = true;
                }
                else
                {
                    consecutive = 0;
                }
            }
            if (polished) return;
            throw failure(DistillationDiagnostics.DIST_NOT_CONVERGED,
                    "Wang-Henke iteration did not converge in " + in.maxOuterIterations()
                            + " outer iterations (last rT=" + rT + " K, rX=" + rX + ")");
        }

        private void compileBubblePoints()
        {
            for (int stage = 1; stage <= n + 1; stage++)
            {
                Bubble bubble = bubbleAt(x[stage], "stage " + stage + " bubble point");
                temperature[stage] = bubble.temperatureK;
                System.arraycopy(bubble.vapour, 0, y[stage], 0, c);
                System.arraycopy(bubble.kValues, 0, k[stage], 0, c);
            }
        }

        private void solveTridiagonalSystems()
        {
            int lastRow = n + 1;
            int feedStage = in.feedStage();
            for (int component = 0; component < c; component++)
            {
                for (int row = 1; row <= lastRow; row++)
                {
                    a[row] = 0.0;
                    b[row] = 0.0;
                    coefC[row] = 0.0;
                    rhs[row] = 0.0;
                }
                double liquid = liquidFlow[1];
                double nextVapour = n >= 2 ? vapourFlow[2] : vs;
                double nextK = n >= 2 ? k[2][component] : k[lastRow][component];
                b[1] = -(liquid + d * k[1][component]);
                coefC[1] = nextVapour * nextK;
                rhs[1] = feedStage == 1 ? -f * z[component] : 0.0;
                for (int row = 2; row <= n; row++)
                {
                    a[row] = liquidFlow[row - 1];
                    b[row] = -(liquidFlow[row] + vapourFlow[row] * k[row][component]);
                    coefC[row] = row < n
                            ? vapourFlow[row + 1] * k[row + 1][component]
                            : vapourFlow[n + 1] * k[n + 1][component];
                    rhs[row] = row == feedStage ? -f * z[component] : 0.0;
                }
                a[lastRow] = liquidFlow[n];
                b[lastRow] = -(vapourFlow[n + 1] * k[n + 1][component] + bFlow);
                double[] componentSolution = solveThomas(lastRow);
                for (int row = 1; row <= lastRow; row++)
                    solution[row][component] = componentSolution[row];
            }
            for (int stage = 1; stage <= lastRow; stage++)
            {
                double total = 0.0;
                for (int component = 0; component < c; component++) total += solution[stage][component];
                if (!Double.isFinite(total) || total <= 0.0)
                    throw failure(DistillationDiagnostics.DIST_PROFILE_INVALID,
                            "tridiagonal solution has non-positive composition sum at boundary " + stage
                                    + " (sum = " + total + ")");
            }
        }

        private final double[] componentSolution = new double[0];

        private double[] solveThomas(int lastRow)
        {
            double[] component = new double[lastRow + 2];
            double scale = 0.0;
            for (int row = 1; row <= lastRow; row++) scale = Math.max(scale, Math.abs(b[row]));
            cp[1] = coefC[1] / b[1];
            dp[1] = rhs[1] / b[1];
            for (int row = 2; row <= lastRow; row++)
            {
                double denominator = b[row] - a[row] * cp[row - 1];
                if (!Double.isFinite(denominator) || Math.abs(denominator) < 1.0e-14 * Math.max(scale, 1.0e-30))
                    throw failure(DistillationDiagnostics.DIST_SINGULAR_MATRIX,
                            "tridiagonal pivot vanished at row " + row + " (|pivot| = " + denominator + ")");
                cp[row] = coefC[row] / denominator;
                dp[row] = (rhs[row] - a[row] * dp[row - 1]) / denominator;
            }
            if (!Double.isFinite(dp[lastRow]))
                throw failure(DistillationDiagnostics.DIST_SINGULAR_MATRIX,
                        "tridiagonal back-substitution produced a non-finite value");
            component[lastRow] = dp[lastRow];
            for (int row = lastRow - 1; row >= 1; row--)
                component[row] = dp[row] - cp[row] * component[row + 1];
            for (int row = 1; row <= lastRow; row++)
            {
                if (!Double.isFinite(component[row]))
                    throw failure(DistillationDiagnostics.DIST_PROFILE_INVALID,
                            "tridiagonal solution component " + row + " is not finite");
            }
            return component;
        }

        /**
         * Accepts the full tridiagonal step when it is physical; otherwise damps
         * towards the previous profile with the fixed halving sequence. Nothing is
         * clamped and the VLE is never extrapolated.
         */
        private void acceptCandidate()
        {
            SolveFailure windowFailure = null;
            for (double damping : DAMPING_SEQUENCE)
            {
                boolean physical = true;
                for (int stage = 1; stage <= n + 1 && physical; stage++)
                {
                    double total = 0.0;
                    for (int i = 0; i < c; i++)
                    {
                        double value = x[stage][i] + damping * (solution[stage][i] - x[stage][i]);
                        if (!Double.isFinite(value) || value < 0.0)
                        {
                            physical = false;
                            break;
                        }
                        trial[i] = value;
                        total += value;
                    }
                    if (!physical || !(total > 0.0))
                    {
                        physical = false;
                        break;
                    }
                    for (int i = 0; i < c; i++) trialX[stage][i] = trial[i] / total;
                    try
                    {
                        Bubble bubble = bubbleAt(trialX[stage], "stage " + stage + " trial bubble point");
                        trialTemperature[stage] = bubble.temperatureK;
                        System.arraycopy(bubble.vapour, 0, trialY[stage], 0, c);
                        System.arraycopy(bubble.kValues, 0, trialK[stage], 0, c);
                    }
                    catch (SolveFailure window)
                    {
                        if (DistillationDiagnostics.DIST_TEMPERATURE_OUT_OF_RANGE.equals(window.code())
                                || DistillationDiagnostics.DIST_VLE_UNAVAILABLE.equals(window.code()))
                        {
                            windowFailure = window;
                            physical = false;
                        }
                        else
                        {
                            throw window;
                        }
                    }
                }
                if (!physical) continue;
                for (int stage = 1; stage <= n + 1; stage++)
                {
                    System.arraycopy(trialX[stage], 0, x[stage], 0, c);
                    temperature[stage] = trialTemperature[stage];
                    System.arraycopy(trialY[stage], 0, y[stage], 0, c);
                    System.arraycopy(trialK[stage], 0, k[stage], 0, c);
                }
                if (damping < 1.0)
                {
                    dampingFallbacks++;
                    minimumDamping = Math.min(minimumDamping, damping);
                }
                return;
            }
            if (windowFailure != null)
                throw windowFailure;
            throw failure(DistillationDiagnostics.DIST_NOT_CONVERGED,
                    "no physical Wang-Henke step could be accepted (all damping values failed the "
                            + "composition/VLE-window test); the operating point may be infeasible for the "
                            + "declared thermodynamics");
        }

        // ----------------------------------------------------------
        // verify and result
        // ----------------------------------------------------------

        private DistillationResult verifyAndBuild()
        {
            double maxXN = 0.0;
            double maxYN = 0.0;
            for (int stage = 1; stage <= n + 1; stage++)
            {
                Bubble bubble = bubbleAt(x[stage], "final stage " + stage + " bubble point");
                temperature[stage] = bubble.temperatureK;
                System.arraycopy(bubble.vapour, 0, y[stage], 0, c);
                System.arraycopy(bubble.kValues, 0, k[stage], 0, c);
                maxXN = Math.max(maxXN, Math.abs(sum(x[stage]) - 1.0));
                maxYN = Math.max(maxYN, Math.abs(sum(y[stage]) - 1.0));
                double bubbleResidual = 0.0;
                for (int i = 0; i < c; i++) bubbleResidual += k[stage][i] * x[stage][i];
                rP = Math.max(rP, Math.abs(bubbleResidual - 1.0));
            }
            rN = maxXN;
            for (int i = 0; i < c; i++) xd[i] = y[1][i];
            double[] xb = x[n + 1];
            for (int component = 0; component < c; component++)
            {
                for (int row = 1; row <= n + 1; row++)
                    rM = Math.max(rM, Math.abs(stageBalanceResidual(row, component)));
                double overall = f * z[component] - d * xd[component] - bFlow * xb[component];
                rAll = Math.max(rAll, Math.abs(overall));
            }
            double materialThreshold = Math.max(in.materialTolerance(), 1.0e-6 * f);
            if (rAll > materialThreshold)
                throw failure(DistillationDiagnostics.DIST_MATERIAL_CLOSURE_FAILED,
                        "overall material closure residual " + rAll + " mol/s exceeds the threshold "
                                + materialThreshold + " mol/s");
            if (rM > Math.max(in.materialTolerance(), 1.0e-6 * f))
                throw failure(DistillationDiagnostics.DIST_MATERIAL_CLOSURE_FAILED,
                        "per-stage material residual " + rM + " mol/s exceeds the threshold "
                                + Math.max(in.materialTolerance(), 1.0e-6 * f) + " mol/s");
            if (rN > 1.0e-9)
                throw failure(DistillationDiagnostics.DIST_PROFILE_INVALID,
                        "composition normalisation deviation " + rN + " exceeds 1e-9");
            if (rP > 1.0e-9)
                throw failure(DistillationDiagnostics.DIST_PROFILE_INVALID,
                        "bubble-point residual " + rP + " exceeds 1e-9");
            boolean monotone = monotoneProfile();
            if (!monotone)
                warnings.add("composition/temperature profile is not monotone; the column may be at a pinch "
                        + "or a non-standard operating point");
            checkAzeotrope();
            checkCompositionRange();
            Energy energy = computeEnergy();
            if (!energy.available())
            {
                warnings.add("Qc/Qr/R_E are N/A (enthalpy data): " + String.join("; ", energy.warnings()));
                if (in.requireEnergy())
                    throw failure(DistillationDiagnostics.DIST_ENTHALPY_UNAVAILABLE,
                            "require_energy is set but Qc/Qr cannot be computed: "
                                    + String.join("; ", energy.warnings()));
            }
            else if (energy.relativeResidual() > in.energyTolerance())
            {
                if (in.requireEnergy())
                    throw failure(DistillationDiagnostics.DIST_ENERGY_CLOSURE_FAILED,
                            "energy residual |R_E| / max(|Qc|, Qr, 1 W) = " + energy.relativeResidual()
                                    + " exceeds " + in.energyTolerance());
                warnings.add("energy residual " + energy.relativeResidual() + " exceeds the CMO consistency "
                        + "threshold " + in.energyTolerance());
            }
            if (feedPressureMismatch())
                warnings.add(String.format(Locale.ROOT,
                        "feed pressure %.1f Pa differs from column pressure %.1f Pa by more than 10%%; "
                                + "the first version does not pre-flash the feed",
                        in.feedPressurePa(), in.pressurePa()));
            if (compositionExtrapolation)
                warnings.add(DistillationDiagnostics.DIST_COMPOSITION_EXTRAPOLATION
                        + ": a stage/product composition is outside the declared activity-model fit range");
            List<DistillationResult.Stage> stages = buildStages();
            double distillateTemperature = bubblePointAt(compositionOf(xd), "distillate bubble point").temperatureK;
            return new DistillationResult("OK", "", true, warnings,
                    n, in.feedStage(), n + 1, f, d, bFlow, lr, vr, ls, vs, q, stages,
                    compositionOf(xd), compositionOf(xb), compositionOf(y[n + 1]),
                    distillateTemperature, temperature[n + 1],
                    energy.condenserDutyW(), energy.reboilerDutyW(), energy.residualW(),
                    energy.relativeResidual(), energy.available(),
                    rT, rX, rM, rAll, rN, rP, maxXN, maxYN, iterations, dampingFallbacks, minimumDamping,
                    monotone, compositionExtrapolation, traceZeroed, nonVolatile,
                    Double.isNaN(azeotropeLightMoleFraction) ? null : azeotropeLightMoleFraction,
                    Double.isNaN(azeotropeTemperatureK) ? null : azeotropeTemperatureK,
                    feedPressureMismatch());
        }

        private double stageBalanceResidual(int row, int component)
        {
            if (row == 1)
            {
                double liquid = liquidFlow[1];
                double nextVapour = n >= 2 ? vapourFlow[2] : vs;
                int nextStage = n >= 2 ? 2 : n + 1;
                double value = nextVapour * k[nextStage][component] * x[nextStage][component]
                        - (liquid + d * k[1][component]) * x[1][component];
                if (in.feedStage() == 1) value += f * z[component];
                return value;
            }
            if (row <= n)
            {
                double value = liquidFlow[row - 1] * x[row - 1][component]
                        - (liquidFlow[row] + vapourFlow[row] * k[row][component]) * x[row][component];
                int nextStage = row < n ? row + 1 : n + 1;
                double nextVapour = row < n ? vapourFlow[row + 1] : vapourFlow[n + 1];
                value += nextVapour * k[nextStage][component] * x[nextStage][component];
                if (row == in.feedStage()) value += f * z[component];
                return value;
            }
            return liquidFlow[n] * x[n][component]
                    - (vapourFlow[n + 1] * k[n + 1][component] + bFlow) * x[n + 1][component];
        }

        private List<DistillationResult.Stage> buildStages()
        {
            List<DistillationResult.Stage> stages = new ArrayList<>(n);
            for (int stage = 1; stage <= n; stage++)
            {
                stages.add(new DistillationResult.Stage(stage, compositionOf(x[stage]), compositionOf(y[stage]),
                        temperature[stage], liquidFlow[stage], vapourFlow[stage]));
            }
            return stages;
        }

        private boolean monotoneProfile()
        {
            int light = lightComponentIndex();
            for (int stage = 1; stage < n; stage++)
            {
                if (!(x[stage][light] > x[stage + 1][light])) return false;
            }
            if (!(x[n][light] > x[n + 1][light])) return false;
            for (int stage = 1; stage < n; stage++)
            {
                if (!(temperature[stage] < temperature[stage + 1])) return false;
            }
            return temperature[n] < temperature[n + 1];
        }

        private int lightComponentIndex()
        {
            int light = 0;
            double best = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < c; i++)
            {
                if (xd[i] > best)
                {
                    best = xd[i];
                    light = i;
                }
            }
            return light;
        }

        private void checkAzeotrope()
        {
            if (c != 2) return;
            Azeotrope azeotrope = findAzeotrope(species[0], species[1]);
            if (azeotrope == null) return;
            azeotropeLightMoleFraction = azeotrope.lightMoleFraction();
            azeotropeTemperatureK = azeotrope.temperatureK();
            int light = lightComponentIndex();
            SpeciesId lightSpecies = species[light];
            double limit = azeotrope.light().equals(lightSpecies)
                    ? azeotrope.lightMoleFraction()
                    : 1.0 - azeotrope.lightMoleFraction();
            double top = xd[light];
            if (top >= limit - 0.005)
                throw failure(DistillationDiagnostics.DIST_AZEOTROPE_LIMIT,
                        String.format(Locale.ROOT, "top mole fraction %.6f reached the azeotrope limit "
                                        + "(x_az = %.6f for %s at %.3f K); ordinary distillation cannot exceed "
                                        + "the azeotrope",
                                top, limit, lightSpecies, azeotrope.temperatureK()));
        }

        private Azeotrope findAzeotrope(SpeciesId first, SpeciesId second)
        {
            String key = (first.value().compareTo(second.value()) <= 0
                    ? first.value() + "|" + second.value()
                    : second.value() + "|" + first.value()) + "|" + in.pressurePa();
            if (azeotropeCache.containsKey(key)) return azeotropeCache.get(key).orElse(null);
            Azeotrope found = scanAzeotrope(first, second);
            azeotropeCache.put(key, Optional.ofNullable(found));
            return found;
        }

        private Azeotrope scanAzeotrope(SpeciesId first, SpeciesId second)
        {
            double previousX = Double.NaN;
            double previousDifference = Double.NaN;
            int steps = (int) AZEOTROPE_SCAN_STEPS;
            for (int step = 1; step < steps; step++)
            {
                double x = (double) step / steps;
                double difference;
                try
                {
                    difference = azeotropeDifference(first, second, x);
                }
                catch (ThermoException skipped)
                {
                    previousX = Double.NaN;
                    previousDifference = Double.NaN;
                    continue;
                }
                if (!Double.isNaN(previousDifference) && previousDifference * difference <= 0.0)
                {
                    double low = previousX;
                    double high = x;
                    for (int iteration = 0; iteration < AZEOTROPE_BISECTION_ITERATIONS; iteration++)
                    {
                        double middle = 0.5 * (low + high);
                        double value;
                        try
                        {
                            value = azeotropeDifference(first, second, middle);
                        }
                        catch (ThermoException failed)
                        {
                            return null;
                        }
                        if (value == 0.0)
                        {
                            low = middle;
                            high = middle;
                            break;
                        }
                        if ((value > 0.0) == (previousDifference > 0.0)) low = middle;
                        else high = middle;
                        if (high - low < AZEOTROPE_TOLERANCE) break;
                    }
                    double xAz = 0.5 * (low + high);
                    double temperature;
                    try
                    {
                        if (fast != null)
                        {
                            fast.bubble(xAz, fastHint, fastOut, "azeotrope temperature");
                            temperature = fastOut[0];
                            fastHint = temperature;
                        }
                        else
                        {
                            Map<SpeciesId, Double> composition = new LinkedHashMap<>();
                            composition.put(first, xAz);
                            composition.put(second, 1.0 - xAz);
                            temperature = vle.bubblePoint(composition, in.pressurePa()).temperatureK();
                        }
                    }
                    catch (ThermoException failed)
                    {
                        return null;
                    }
                    catch (DistillationFastVle.DistillationFastVleException failed)
                    {
                        return null;
                    }
                    return new Azeotrope(first, xAz, temperature);
                }
                previousX = x;
                previousDifference = difference;
            }
            return null;
        }

        private double azeotropeDifference(SpeciesId first, SpeciesId second, double x)
        {
            if (fast != null)
            {
                try
                {
                    fast.bubble(x, fastHint, fastOut, "azeotrope scan");
                }
                catch (DistillationFastVle.DistillationFastVleException exception)
                {
                    // the scan skips non-evaluable compositions, like the model path
                    throw new com.chemical.core.thermo.impl.VleConvergenceException(
                            exception.getMessage() == null ? "fast bubble failed" : exception.getMessage());
                }
                fastHint = fastOut[0];
                return fastOut[1] - x;
            }
            Map<SpeciesId, Double> composition = new LinkedHashMap<>();
            composition.put(first, x);
            composition.put(second, 1.0 - x);
            ThermoApi.VleResult result = vle.bubblePoint(composition, in.pressurePa());
            return result.vapourMoleFractions().getOrDefault(first, 0.0) - x;
        }

        private void checkCompositionRange()
        {
            Double minimum = in.activityFitMinMoleFraction();
            Double maximum = in.activityFitMaxMoleFraction();
            if (minimum == null || maximum == null) return;
            int light = lightComponentIndex();
            if (xd[light] > maximum || x[n + 1][light] < minimum) compositionExtrapolation = true;
        }

        // ----------------------------------------------------------
        // energy boundaries
        // ----------------------------------------------------------

        private Energy computeEnergy()
        {
            try
            {
                if (enthalpy == null)
                    return new Energy(Double.NaN, Double.NaN, Double.NaN, Double.NaN, false, Double.NaN,
                            List.of("no enthalpy service was injected"));
                double feedEnthalpy = feedEnthalpyKnown
                        ? feedEnthalpyJPerMol
                        : mixtureEnthalpy(compositionOf(z), Phase.LIQUID, in.feedTemperatureK());
                double distillateTemperature = bubblePointAt(compositionOf(xd),
                        "distillate bubble point").temperatureK();
                double distillateLiquid = mixtureEnthalpy(compositionOf(xd), Phase.LIQUID, distillateTemperature);
                double stageOneVapour = mixtureEnthalpy(compositionOf(y[1]), Phase.GAS, temperature[1]);
                double bottomsLiquid = mixtureEnthalpy(compositionOf(x[n + 1]), Phase.LIQUID, temperature[n + 1]);
                double reboilerVapour = mixtureEnthalpy(compositionOf(y[n + 1]), Phase.GAS, temperature[n + 1]);
                double stageNLiquid = mixtureEnthalpy(compositionOf(x[n]), Phase.LIQUID, temperature[n]);
                double condenserDuty = vr * (distillateLiquid - stageOneVapour);
                double reboilerDuty = vs * reboilerVapour + bFlow * bottomsLiquid - ls * stageNLiquid;
                double residual = f * feedEnthalpy + reboilerDuty + condenserDuty
                        - d * distillateLiquid - bFlow * bottomsLiquid;
                double denominator = Math.max(Math.max(Math.abs(condenserDuty), reboilerDuty), 1.0);
                double relative = Math.abs(residual) / denominator;
                List<String> energyWarnings = new ArrayList<>();
                if (!(condenserDuty < 0.0))
                    energyWarnings.add("Qc is not negative (it should remove heat)");
                if (!(reboilerDuty > 0.0))
                    energyWarnings.add("Qr is not positive (it should add heat)");
                return new Energy(condenserDuty, reboilerDuty, residual, relative, true,
                        feedEnthalpy, energyWarnings);
            }
            catch (ThermoException unavailable)
            {
                return new Energy(Double.NaN, Double.NaN, Double.NaN, Double.NaN, false, Double.NaN,
                        List.of(unavailable.getMessage() == null ? unavailable.toString() : unavailable.getMessage()));
            }
        }

        private double mixtureEnthalpy(Map<SpeciesId, Double> composition, Phase phase, double temperatureK)
        {
            double total = 0.0;
            for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
            {
                if (entry.getValue() <= 0.0) continue;
                total += entry.getValue()
                        * enthalpy.molarEnthalpyJPerMol(entry.getKey(), phase, temperatureK, in.pressurePa());
            }
            return total;
        }

        private boolean feedPressureMismatch()
        {
            return in.feedPressurePa() > 0.0
                    && Math.abs(in.feedPressurePa() - in.pressurePa()) > 0.1 * in.pressurePa();
        }
    }

    private static SolveFailure failure(String code, String message)
    {
        return new SolveFailure(code, message);
    }

    private static double sum(double[] values)
    {
        double total = 0.0;
        for (double value : values) total += value;
        return total;
    }
}
