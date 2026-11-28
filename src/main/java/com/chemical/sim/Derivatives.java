package com.chemical.sim;

/**
 * Right-hand side of the ODE system, dense-array implementation. All buffers
 * are owned by the instance, so evaluating the derivative allocates nothing:
 *
 * <pre>
 *   d n_i / dt = sum_j nu_ji * r_j * V + injection_i
 *   d T / dt   = (-sum_j dH_j r_j V + P_heater - P_cool - P_ambient) / C
 * </pre>
 */
public final class Derivatives
{
    private final double[] rates;
    private final double[] concentrations;
    private double reactionPowerW;
    private double coolantPowerW;
    private double ambientPowerW;
    private double heatCapacityJPerK;

    public Derivatives(int speciesCount, int reactionCount)
    {
        this.rates = new double[reactionCount];
        this.concentrations = new double[speciesCount];
    }

    /**
     * Fills {@code dMoles} with d n_i/dt and returns dT/dt.
     * No allocation; all arrays are caller-owned and sized to the network.
     */
    public double evaluate(ReactionNetwork network, double[] moles, double temperatureK, double volumeL,
                           SimulationInput input, double[] dMoles)
    {
        int species = moles.length;
        java.util.Arrays.fill(dMoles, 0.0);
        java.util.Arrays.fill(rates, 0.0);

        double[] injection = input.injectionMolPerS();
        for (int i = 0; i < species; i++)
        {
            dMoles[i] = injection[i];
            concentrations[i] = moles[i] / volumeL;
        }

        double capacity = 0;
        for (int i = 0; i < species; i++) capacity += moles[i] * network.molarHeatCapacity(i);
        heatCapacityJPerK = capacity;
        if (capacity <= 1e-12)
        {
            reactionPowerW = 0;
            coolantPowerW = 0;
            ambientPowerW = 0;
            return 0.0;
        }

        double[][] stoich = network.stoichiometry();
        double[] pre = network.preExponential();
        double[] ea = network.activationEnergy();
        double[] dh = network.enthalpy();
        double heat = 0.0;

        for (int j = 0; j < network.reactionCount(); j++)
        {
            double rate = pre[j] * Math.exp(-ea[j] / (RateModel.GAS_CONSTANT * temperatureK));
            if (rate <= 0) continue;
            for (int i = 0; i < species; i++)
            {
                double exponent = network.orderExponent(j, i);
                if (exponent <= 0) continue;
                double c = concentrations[i];
                if (c <= 0)
                {
                    rate = 0;
                    break;
                }
                rate *= Math.pow(c, exponent);
            }
            rates[j] = rate;
            if (rate <= 0) continue;
            double extent = rate * volumeL;
            double[] nu = stoich[j];
            for (int i = 0; i < species; i++) dMoles[i] += nu[i] * extent;
            heat += -dh[j] * extent;
        }

        // sensible heat carried by the injected reagent (dropping funnel)
        double[] injectT = input.injectionTemperatureK();
        for (int i = 0; i < species; i++)
        {
            if (injection[i] == 0) continue;
            heat += injection[i] * network.molarHeatCapacity(i) * (injectT[i] - temperatureK);
        }
        coolantPowerW = input.coolingPower(temperatureK);
        ambientPowerW = input.heatLossWPerK() * (temperatureK - input.ambientTemperatureK());
        reactionPowerW = heat;
        return (heat + input.heaterPowerW() - coolantPowerW - ambientPowerW) / capacity;
    }

    public double[] rates()
    {
        return rates;
    }

    public double reactionPowerW()
    {
        return reactionPowerW;
    }

    public double coolantPowerW()
    {
        return coolantPowerW;
    }

    public double ambientPowerW()
    {
        return ambientPowerW;
    }

    public double heatCapacityJPerK()
    {
        return heatCapacityJPerK;
    }
}
