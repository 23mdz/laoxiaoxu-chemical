package com.chemical.reaction;

/**
 * Maps a reaction's optional {@link Reaction.Kinetics} to a tick duration and
 * a reversible conversion fraction. This is a deliberately coarse model: the
 * duration is the time to complete one "reaction as written" at the current
 * rate, so the existing progress / one-shot-consume pipeline keeps working
 * while temperature, catalysts and stirring now change how fast it runs.
 */
public final class KineticSolver
{
    private static final double REFERENCE_K = 298.15;
    private static final double GAS_CONSTANT = 8.314; // J / (mol K)
    private static final int MIN_TICKS = 10;
    private static final int MAX_TICKS = 12000; // 10 minutes

    private KineticSolver()
    {
    }

    /** Tick duration for one execution of the reaction at current conditions. */
    public static int durationTicks(Reaction reaction, double temperatureC,
                                    boolean catalystPresent, boolean stirring)
    {
        return durationTicks(reaction, null, temperatureC, catalystPresent, stirring);
    }

    /**
     * Tick duration with concentration dependence: when the reaction declares
     * per-substance {@code orders}, the rate is multiplied by
     * {@code prod(concentration_i ^ order_i)} (concentrations in mol/L).
     */
    public static int durationTicks(Reaction reaction, com.chemical.container.IChemicalContainer container,
                                    double temperatureC, boolean catalystPresent, boolean stirring)
    {
        if (reaction.kinetics() == null) return reaction.durationTicks();
        Reaction.Kinetics k = reaction.kinetics();

        double kelvin = temperatureC + 273.15;
        if (kelvin <= 0) kelvin = 1.0;
        double eaJoules = k.eaKj() * 1000.0;
        double arrhenius = Math.exp(-eaJoules / GAS_CONSTANT * (1.0 / kelvin - 1.0 / REFERENCE_K));

        double rate = Math.max(1e-9, k.k0() * arrhenius); // per second
        if (catalystPresent) rate *= Math.max(1.0, k.catalystFactor());
        if (stirring) rate *= Math.max(1.0, k.stirFactor());
        rate *= concentrationFactor(k, container);

        int ticks = (int) Math.round(20.0 / rate);
        return Math.max(MIN_TICKS, Math.min(MAX_TICKS, ticks));
    }

    /** prod(concentration ^ order) with concentrations in mol/L (1.0 when no orders). */
    static double concentrationFactor(Reaction.Kinetics kinetics, com.chemical.container.IChemicalContainer container)
    {
        if (kinetics.orders().isEmpty() || container == null) return 1.0;
        double litres = container.getTotalVolume() / 1000.0;
        if (litres <= 1e-9) return 1e-9;
        double factor = 1.0;
        for (var entry : kinetics.orders().entrySet())
        {
            var substance = com.chemical.chemistry.SubstanceManager.get(entry.getKey());
            if (substance.isEmpty() || substance.get().molarMass() <= 0) continue;
            double concentration = (container.getMass(entry.getKey()) / substance.get().molarMass()) / litres;
            factor *= Math.pow(Math.max(1e-6, concentration), Math.max(0, entry.getValue()));
        }
        return Math.max(1e-12, factor);
    }

    /** Fraction of the stoichiometric amounts converted (1.0 = full). */
    public static double conversionFraction(Reaction reaction)
    {
        if (reaction.kinetics() == null || !reaction.kinetics().reversible()) return 1.0;
        double keq = reaction.kinetics().keq();
        if (keq <= 0) return 1.0;
        return Math.min(1.0, keq / (keq + 1.0));
    }
}
