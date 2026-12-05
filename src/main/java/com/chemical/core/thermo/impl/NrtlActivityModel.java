package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NRTL liquid-phase activity coefficients, tier-1.5.
 *
 * <p>Unified temperature form: {@code tau_ij = a_ij + b_ij / T} ({@code a}
 * dimensionless, {@code b} in kelvin), asymmetric, with one
 * {@code alpha_ij = alpha_ji} per pair. Energy-form parameters
 * ({@code g_ij}) are converted explicitly in {@link BinaryVleDataLoader} only;
 * this model never sees or re-interprets them.</p>
 *
 * <p>Multicomponent form (Renon &amp; Prausnitz):</p>
 * <pre>
 * ln gamma_i = sum_j [ x_j tau_ji G_ji / sum_k x_k G_ki ]
 *            + sum_j [ x_j G_ij / sum_k x_k G_kj ]
 *              * ( tau_ij - sum_m x_m tau_mj G_mj / sum_k x_k G_kj )
 * </pre>
 * <p>with {@code G_ij = exp(-alpha_ij tau_ij)}. The binary closed form used by
 * {@link #gammaBinary(double, double, double, double)} is the same expression
 * for two components; JUnit checks both independently.</p>
 *
 * <p>Data coverage is explicit: a missing pair, a missing direction or a
 * temperature outside the declared window throws
 * {@link MissingThermoDataException} naming the pair. There is no silent
 * gamma = 1 fallback in this class; an explicit ideal approximation lives in
 * {@link GammaPhiVleModel} and is returned with warnings.</p>
 */
public final class NrtlActivityModel implements ThermoApi.ActivityModel
{
    private final BinaryVleDataset data;

    public NrtlActivityModel(BinaryVleDataset data)
    {
        if (data == null) throw new IllegalArgumentException("binary activity dataset is required");
        this.data = data;
    }

    /** Convenience factory over the bundled dataset. */
    public NrtlActivityModel()
    {
        this(BinaryVleDataLoader.loadBundled());
    }

    public BinaryVleDataset dataset()
    {
        return data;
    }

    @Override
    public double activity(SpeciesId species, Phase phase, double temperatureK, double pressurePa,
                           Map<SpeciesId, Double> moleFractions)
    {
        if (species == null) throw new IllegalArgumentException("species is required");
        if (phase == null) throw new IllegalArgumentException("phase is required");
        if (!Double.isFinite(pressurePa) || pressurePa <= 0.0)
            throw new IllegalArgumentException("pressure must be finite and > 0 Pa, got " + pressurePa);
        if (moleFractions == null || moleFractions.isEmpty())
            throw new IllegalArgumentException("mole fractions are required");
        Double fraction = moleFractions.get(species);
        if (fraction == null)
            throw new IllegalArgumentException("mole fractions do not contain species '" + species.value() + "'");
        switch (phase)
        {
            case LIQUID:
            case AQUEOUS:
                return gamma(species, moleFractions, temperatureK) * fraction;
            case GAS:
                // Ideal-gas reference state: activity equals mole fraction. This is
                // deliberately explicit; NRTL does not model the vapour phase.
                return fraction;
            case SOLID:
            default:
                throw new UnsupportedOperationException("NRTL activity is a liquid-phase model; phase "
                        + phase + " is not supported (no silent ideal fallback)");
        }
    }

    /** Gamma of one species in a liquid mixture; composition is normalised here. */
    public double gamma(SpeciesId species, Map<SpeciesId, Double> moleFractions, double temperatureK)
    {
        if (species == null) throw new IllegalArgumentException("species is required");
        Map<SpeciesId, Double> normalised = normalise(moleFractions, "NRTL gamma");
        List<SpeciesId> components = new ArrayList<>(normalised.keySet());
        if (components.size() == 1)
        {
            if (!components.get(0).equals(species))
                throw new IllegalArgumentException("species '" + species.value()
                        + "' is not part of the mixture " + normalised.keySet());
            return 1.0;
        }
        double[] gammas = gammaAll(components, fractions(normalised, components), temperatureK);
        int index = components.indexOf(species);
        if (index < 0)
            throw new IllegalArgumentException("species '" + species.value() + "' is not part of the mixture "
                    + normalised.keySet());
        return gammas[index];
    }

    /** Gamma vector for an explicit component order and normalised-or-not mole fractions. */
    public double[] gammaAll(List<SpeciesId> components, double[] moleFractions, double temperatureK)
    {
        if (components == null || components.isEmpty())
            throw new IllegalArgumentException("components are required");
        if (moleFractions == null || moleFractions.length != components.size())
            throw new IllegalArgumentException("mole fraction vector must match the component count");
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + temperatureK);

        int n = components.size();
        double[] x = new double[n];
        double total = 0.0;
        for (int i = 0; i < n; i++)
        {
            SpeciesId component = components.get(i);
            if (component == null) throw new IllegalArgumentException("component " + i + " is null");
            double value = moleFractions[i];
            if (!Double.isFinite(value) || value < 0.0)
                throw new IllegalArgumentException("mole fraction for " + component
                        + " must be finite and >= 0, got " + value);
            x[i] = value;
            total += value;
        }
        if (!(total > 0.0))
            throw new IllegalArgumentException("mole fractions have no positive value");
        for (int i = 0; i < n; i++) x[i] /= total;

        // Coverage first, so a missing pair fails before any arithmetic.
        data.ensureCoverage(components);

        double[][] tau = new double[n][n];
        double[][] g = new double[n][n];
        for (int i = 0; i < n; i++)
        {
            g[i][i] = 1.0;
            for (int j = i + 1; j < n; j++)
            {
                BinaryPairData pair = data.requireCovering(components.get(i), components.get(j), temperatureK);
                double tauIJ;
                double tauJI;
                if (pair.first().equals(components.get(i)))
                {
                    tauIJ = pair.tauFirstToSecond(temperatureK);
                    tauJI = pair.tauSecondToFirst(temperatureK);
                }
                else
                {
                    tauIJ = pair.tauSecondToFirst(temperatureK);
                    tauJI = pair.tauFirstToSecond(temperatureK);
                }
                tau[i][j] = tauIJ;
                tau[j][i] = tauJI;
                g[i][j] = Math.exp(-pair.alpha() * tauIJ);
                g[j][i] = Math.exp(-pair.alpha() * tauJI);
                if (!Double.isFinite(g[i][j]) || !Double.isFinite(g[j][i])
                        || g[i][j] <= 0.0 || g[j][i] <= 0.0)
                    throw new VleConvergenceException("NRTL G_ij for pair " + pair.pairLabel()
                            + " is not positive/finite at T = " + temperatureK
                            + " K; the declared parameters are outside the numerically valid envelope");
            }
        }

        // Q_i = sum_j x_j tau_ji G_ji and D_i = sum_k x_k G_ki, then
        // ln gamma_i = Q_i/D_i + sum_j x_j G_ij (tau_ij - Q_j/D_j)/D_j
        // (the j = i term contributes -x_i Q_i/D_i^2 and must not be dropped).
        double[] q = new double[n];
        double[] d = new double[n];
        for (int i = 0; i < n; i++)
        {
            double denominator = 0.0;
            double weightedTau = 0.0;
            for (int k = 0; k < n; k++)
            {
                denominator += x[k] * g[k][i];
                weightedTau += x[k] * tau[k][i] * g[k][i];
            }
            d[i] = denominator;
            q[i] = weightedTau;
        }
        double[] lnGamma = new double[n];
        for (int i = 0; i < n; i++)
        {
            double sum = q[i] / d[i];
            for (int j = 0; j < n; j++)
                sum += x[j] * g[i][j] * (tau[i][j] - q[j] / d[j]) / d[j];
            lnGamma[i] = sum;
            if (!Double.isFinite(lnGamma[i]))
                throw new VleConvergenceException("NRTL ln(gamma) for " + components.get(i)
                        + " is not finite at T = " + temperatureK + " K");
        }
        double[] gammas = new double[n];
        for (int i = 0; i < n; i++) gammas[i] = Math.exp(lnGamma[i]);
        return gammas;
    }

    /**
     * Binary closed form, exposed for independent JUnit checks:
     * {@code ln gamma_1 = x2^2 [ tau21 (G21/(x1+x2 G21))^2 + tau12 G12/(x2+x1 G12)^2 ]}
     * and symmetrically for gamma_2. Composition is not normalised here; x1 and
     * x2 must already describe a two-component mixture.
     */
    public static double[] gammaBinary(double x1, double alpha, double tau12, double tau21)
    {
        if (!Double.isFinite(x1) || x1 < 0.0 || x1 > 1.0)
            throw new IllegalArgumentException("x1 must be within [0, 1], got " + x1);
        if (!Double.isFinite(alpha) || alpha <= 0.0 || alpha > 1.0)
            throw new IllegalArgumentException("alpha must be within (0, 1], got " + alpha);
        if (!Double.isFinite(tau12) || !Double.isFinite(tau21))
            throw new IllegalArgumentException("tau values must be finite");
        double x2 = 1.0 - x1;
        double g12 = Math.exp(-alpha * tau12);
        double g21 = Math.exp(-alpha * tau21);
        double ln1;
        double ln2;
        if (x1 == 0.0)
        {
            ln1 = tau21 + tau12 * g12;
            ln2 = 0.0;
        }
        else if (x2 == 0.0)
        {
            ln1 = 0.0;
            ln2 = tau12 + tau21 * g21;
        }
        else
        {
            ln1 = x2 * x2 * (tau21 * Math.pow(g21 / (x1 + x2 * g21), 2)
                    + tau12 * g12 / Math.pow(x2 + x1 * g12, 2));
            ln2 = x1 * x1 * (tau12 * Math.pow(g12 / (x2 + x1 * g12), 2)
                    + tau21 * g21 / Math.pow(x1 + x2 * g21, 2));
        }
        return new double[] {Math.exp(ln1), Math.exp(ln2)};
    }

    /** Fails explicitly when any pair among the components has no declared parameters. */
    public void ensureCoverage(Collection<SpeciesId> components)
    {
        data.ensureCoverage(components);
    }

    static Map<SpeciesId, Double> normalise(Map<SpeciesId, Double> composition, String what)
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
        if (positive.isEmpty() || !(total > 0.0))
            throw new IllegalArgumentException(what + " composition has no positive mole fraction");
        for (Map.Entry<SpeciesId, Double> entry : positive.entrySet())
            entry.setValue(entry.getValue() / total);
        return positive;
    }

    static double[] fractions(Map<SpeciesId, Double> normalised, List<SpeciesId> components)
    {
        double[] fractions = new double[components.size()];
        for (int i = 0; i < components.size(); i++)
            fractions[i] = normalised.getOrDefault(components.get(i), 0.0);
        return fractions;
    }
}
