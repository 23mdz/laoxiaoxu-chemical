package com.chemical.sim;

/** Numeric constants and Arrhenius helpers shared by the kernel. */
public final class RateModel
{
    /** Universal gas constant, J/(mol K). */
    public static final double GAS_CONSTANT = 8.314462618;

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
}
