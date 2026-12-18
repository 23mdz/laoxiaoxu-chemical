package com.chemical.sim;

/** Numeric constants and Arrhenius helpers shared by the kernel. */
public final class RateModel
{
    /** Universal gas constant, J/(mol K). */
    public static final double GAS_CONSTANT = 8.314462618;

    /**
     * Standard pressure, kPa (1 atm). Gas-phase activities are partial pressure
     * over this reference: {@code a_i = x_i * P_total / P0}.
     */
    public static final double STANDARD_PRESSURE_KPA = 101.325;

    /**
     * Reference temperature at which data-pack rate constants are defined, K
     * (298.15 K = 25 C). Reaction pre-factors and catalyst deactivation are
     * both anchored here, so a data {@code rate_constant_per_s} /
     * {@code deactivation_rate_per_s} means "per second at 25 C" and the
     * temperature dependence is the relative Arrhenius form
     * {@code k(T) = k0 * exp(-Ea/R * (1/T - 1/Tref))}.
     */
    public static final double REFERENCE_TEMPERATURE_K = 298.15;

    private RateModel()
    {
    }

    /** Arrhenius rate constant. */
    public static double rateConstant(double preExponential, double activationEnergyJPerMol,
                                      double temperatureK)
    {
        if (temperatureK <= 0) return 0.0;
        return preExponential
                * Math.exp(-activationEnergyJPerMol / (GAS_CONSTANT * temperatureK));
    }

    /** Mass-action rate: k(T) * prod(C_i ^ order_i). C in mol/L. */
    public static double massActionRate(ReactionSpec reaction, double temperatureK, double[] concentrations,
                                        ReactionNetwork network)
    {
        double rate = reaction.rateConstant(temperatureK);
        for (var entry : reaction.orders().entrySet())
        {
            int i = network.indexOf(entry.getKey());
            double c = Math.max(0.0, concentrations[i]);
            if (c <= 0) return 0.0;
            rate *= Math.pow(c, entry.getValue());
        }
        return rate;
    }

    /**
     * Converts a <b>concentration</b> equilibrium constant {@code K_c} (data
     * pack semantics, activities measured in mol/L) into the
     * <b>activity</b> equilibrium constant the kernel's rate law actually
     * reproduces when gas species are involved:
     *
     * <pre>
     *   K_a = K_c * (R T_ref / P0) ^ deltaNuGas
     * </pre>
     *
     * <p>For a gas the kernel uses {@code a_i = x_i P / P0 = C_i R T / P0}
     * (P0 = 101.325 kPa), so each gas coefficient contributes the dimensionless
     * factor {@code R T / P0} (about 24.47 L/mol at 298.15 K). Liquids keep
     * their concentration, so only the net number of gas moles matters. With
     * {@code deltaNuGas == 0} the conversion is the identity.</p>
     *
     * @param concentrationKeq K_c as stored in the reaction JSON
     * @param deltaNuGas       sum of product gas coefficients minus sum of
     *                         reactant gas coefficients of that elementary step
     * @param referenceK       temperature the data {@code K_c} is anchored at (K)
     */
    public static double gasActivityKeq(double concentrationKeq, double deltaNuGas, double referenceK)
    {
        if (deltaNuGas == 0.0) return concentrationKeq;
        if (!Double.isFinite(concentrationKeq) || concentrationKeq <= 0) return concentrationKeq;
        return concentrationKeq
                * Math.pow(GAS_CONSTANT * referenceK / STANDARD_PRESSURE_KPA, deltaNuGas);
    }
}
