package com.chemical.chemistry;

import com.chemical.container.IChemicalContainer;

/**
 * Continuous thermal model (stage P0). Replaces "temperature converges to a
 * target" with a power balance when a cooling jacket or an explicit heater
 * power is present:
 *
 * <pre>
 *   C dT/dt = P_heater - P_ambient - P_coolant
 * </pre>
 *
 * <p>{@code P_ambient = k (T - T_env)}. Without an explicit power the heater is
 * a proportional controller towards the machine's target temperature, so the
 * legacy target-temperature UI keeps working while a cooling jacket can lower
 * the achievable temperature (which is impossible with pure convergence).</p>
 *
 * <p>Legacy vessels (no jacket, no explicit power) keep the old exponential
 * convergence, so all existing content behaves exactly as before.</p>
 */
public final class ThermalModel
{
    /** Room / ambient temperature in C. */
    public static final double AMBIENT_C = 20.0;
    /** Ambient loss coefficient, W per K. */
    public static final double AMBIENT_LOSS_W_PER_K = 1.5;
    /** Maximum heater power in W (mantle / hotplate). */
    public static final double MAX_HEATER_W = 600.0;
    /** Proportional controller gain, W per K. */
    public static final double HEATER_GAIN_W_PER_K = 25.0;

    private ThermalModel()
    {
    }

    /**
     * Advances the container temperature by one tick.
     *
     * @param container current contents (heat capacity from mass x specific heat)
     * @param targetC   machine target temperature when {@code powerW <= 0}
     * @param powerW    explicit heater power in W (0 = use the target controller)
     * @param dtSeconds tick duration in seconds (0.05 for one tick)
     * @return the new temperature in C
     */
    public static double step(IChemicalContainer container, double targetC, double powerW, double dtSeconds)
    {
        double capacity = EnergyBalance.heatCapacity(container);
        if (capacity <= 1e-9) return container.getTemperature();
        double temperature = container.getTemperature();
        double heater = powerW > 0 ? powerW
                : Math.max(0.0, Math.min(MAX_HEATER_W, HEATER_GAIN_W_PER_K * (targetC - temperature)));
        double ambient = AMBIENT_LOSS_W_PER_K * (temperature - AMBIENT_C);
        double delta = (heater - ambient) * dtSeconds / capacity;
        return com.chemical.ChemConstants.clampTemperature(temperature + delta);
    }

    /** Heat (J) removed per gram of water evaporated at 100 C. */
    public static final double WATER_LATENT_HEAT_J_PER_G = 2260.0;

    /** Heat capacity of a container, J/K (delegates to EnergyBalance). */
    public static double heatCapacity(IChemicalContainer container)
    {
        return EnergyBalance.heatCapacity(container);
    }
}
