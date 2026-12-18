package com.chemical.sim;

/**
 * Right-hand side of the ODE system, dense-array implementation. All buffers
 * are owned by the instance, so evaluating the derivative allocates nothing:
 *
 * <pre>
 *   d n_i / dt = sum_j nu_ji * r_j * V + injection_i - k_d,i(T) * C_i * V
 *   d T / dt   = (-sum_j dH_j r_j V + P_heater - P_cool - P_ambient) / C
 *   r_j        = k_j(T) * prod x_i ^ order_ji
 * </pre>
 *
 * <p>The rate-law driving value {@code x_i} is the molar concentration
 * {@code C_i = n_i / V} for liquids and the dimensionless activity
 * {@code a_i = (n_i / n_gas) * P_total / P0} for gases, where
 * {@code P_total = max(0, boost) + sum_gas n_i R T / V} in kPa (the pressure
 * carried by the gas itself is always included; a compressor adds {@code boost}
 * on top of it) and {@code P0 = 101.325 kPa}. Forward and reverse steps use the
 * same activity law. Networks without gas species skip the pressure pass
 * entirely.</p>
 *
 * <p>{@code k_d,i(T)} is the first-order deactivation of species {@code i}
 * (catalyst decay), anchored at the same 298.15 K reference as the reaction
 * rate constants:
 * {@code k_d(T) = k0 * exp(-Ea/R * (1/T - 1/298.15))}. It only runs for
 * species that declare a deactivation, so stable species pay nothing. Using
 * the relative Arrhenius form means a data value of 1e-6 /s is the rate at
 * 25 C; at 80 C with Ea = 80 kJ/mol it becomes ~1.5e-4 /s (about 76 min
 * half-life) instead of a pre-factor that would never decay.</p>
 */
public final class Derivatives
{
    private final double[] rates;
    private final double[] concentrations;
    /** Driving value per species: concentration (liquid) or activity (gas). */
    private final double[] rateValues;
    private double reactionPowerW;
    private double coolantPowerW;
    private double ambientPowerW;
    private double heatCapacityJPerK;
    private double pressureTotalKpa;

    public Derivatives(int speciesCount, int reactionCount)
    {
        this.rates = new double[reactionCount];
        this.concentrations = new double[speciesCount];
        this.rateValues = new double[speciesCount];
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
        double inverseVolume = 1.0 / volumeL;
        for (int i = 0; i < species; i++)
        {
            dMoles[i] = injection[i];
            concentrations[i] = moles[i] * inverseVolume;
        }

        // --- rate-law driving values: pressure coupling for the gas phase ----
        if (network.hasGas())
        {
            double gasMoles = 0;
            for (int i = 0; i < species; i++)
                if (network.gas(i)) gasMoles += Math.max(0.0, moles[i]);
            // n R T / V with V in litres is kPa (1 J/L = 1 kPa)
            double pressure = Math.max(0.0, input.pressureBoostKpa())
                    + gasMoles * RateModel.GAS_CONSTANT * temperatureK * inverseVolume;
            pressureTotalKpa = pressure;
            for (int i = 0; i < species; i++)
            {
                if (network.gas(i))
                    rateValues[i] = gasMoles > 0
                            ? (Math.max(0.0, moles[i]) / gasMoles) * pressure / RateModel.STANDARD_PRESSURE_KPA
                            : 0.0;
                else
                    rateValues[i] = concentrations[i];
            }
        }
        else
        {
            pressureTotalKpa = Math.max(0.0, input.pressureBoostKpa());
            for (int i = 0; i < species; i++) rateValues[i] = concentrations[i];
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
                // catalysts have no stoichiometric coefficient but do carry an
                // exponent, so their concentration/activity multiplies the law
                double c = rateValues[i];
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

        // --- catalyst deactivation: first-order decay of the species charge ---
        if (temperatureK > 0)
        {
            double[] decayRate = network.decayRatePerSecond();
            double[] decayEa = network.decayActivationEnergy();
            double reference = RateModel.REFERENCE_TEMPERATURE_K;
            for (int i = 0; i < species; i++)
            {
                if (decayRate[i] <= 0) continue;
                // reference-anchored Arrhenius: k0 is the rate at 298.15 K (data
                // semantics), so 1e-6 /s with Ea = 80 kJ/mol is ~1.5e-4 /s at
                // 80 C instead of a pre-factor that never deactivates
                double kd = decayRate[i] * Math.exp(-decayEa[i] / RateModel.GAS_CONSTANT
                        * (1.0 / temperatureK - 1.0 / reference));
                dMoles[i] -= kd * concentrations[i] * volumeL;
            }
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

    /** Total pressure used by the last evaluation (kPa); boost only when no gas. */
    public double pressureTotalKpa()
    {
        return pressureTotalKpa;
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
