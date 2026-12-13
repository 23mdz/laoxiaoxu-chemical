package com.chemical.client;

import com.chemical.reaction.Reaction;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * V10.3/17.3: one-line kinetics readout of the active reaction.
 *
 * <p>The reactor panel shows the active reaction; the same line now carries the
 * data a player needs to reason about it, in SI units and without a second
 * screen:</p>
 *
 * <pre>
 * Ea 50.0 kJ/mol · orders: acetic_acid=1, ethanol=1 · ΔH -52.0 kJ/mol · E° n/a
 * </pre>
 *
 * <p>Every field falls back to {@code n/a} when the reaction has no data:
 * unit operations have no {@link Reaction.Kinetics} block (Ea and orders), the
 * data model stores an absent enthalpy and activation energy as {@code 0.0},
 * and {@link Reaction} carries no standard electrode potential today. The class
 * is pure Java so the reactor screen, a future tooltip and JUnit share the one
 * formatter.</p>
 */
public final class KineticsSummary
{
    /** Placeholder for a field the reaction has no data for. */
    public static final String NONE = "n/a";

    private KineticsSummary()
    {
    }

    /** Summary of the reaction's own data, with E° reported as {@code n/a}. */
    public static String line(Reaction reaction)
    {
        return line(reaction, Double.NaN);
    }

    /**
     * Summary with an explicit standard electrode potential (volts, e.g. from a
     * future electrochemical data table); a non-finite value renders
     * {@code E° n/a}.
     */
    public static String line(Reaction reaction, double standardPotentialVolt)
    {
        if (reaction == null)
            return "Ea " + NONE + " · orders: " + NONE + " · ΔH " + NONE
                    + " · E° " + NONE;

        String activation = activationEnergy(reaction.kinetics());
        String orders = orders(reaction.kinetics());
        String enthalpy = enthalpy(reaction.enthalpyKj());
        String potential = potential(standardPotentialVolt);
        return "Ea " + activation + " · orders: " + orders + " · ΔH " + enthalpy
                + " · E° " + potential;
    }

    /** Activation energy text ({@code 50.0 kJ/mol}) or {@link #NONE}. */
    public static String activationEnergy(Reaction.Kinetics kinetics)
    {
        if (kinetics == null || !Double.isFinite(kinetics.eaKj())) return NONE;
        return number(kinetics.eaKj()) + " kJ/mol";
    }

    /**
     * Sorted explicit orders ({@code acetic_acid=1, ethanol=1}) or
     * {@link #NONE}. Sorting keeps the line stable: {@link Map#copyOf(Map)}
     * does not promise an iteration order.
     */
    public static String orders(Reaction.Kinetics kinetics)
    {
        if (kinetics == null || kinetics.orders().isEmpty()) return NONE;
        List<String> parts = new ArrayList<>(kinetics.orders().size());
        List<String> ids = new ArrayList<>(kinetics.orders().keySet());
        ids.sort(String::compareTo);
        for (String id : ids) parts.add(id + "=" + kinetics.orders().get(id));
        return String.join(", ", parts);
    }

    /**
     * Reaction enthalpy text ({@code -52.0 kJ/mol}) or {@link #NONE}. The data
     * model cannot tell a declared zero from a missing field, and every absent
     * value is parsed as {@code 0.0}, so zero renders as {@link #NONE}.
     */
    public static String enthalpy(double enthalpyKj)
    {
        if (!Double.isFinite(enthalpyKj) || enthalpyKj == 0.0) return NONE;
        return number(enthalpyKj) + " kJ/mol";
    }

    /** Electrode potential text ({@code 1.230 V}) or {@link #NONE}. */
    public static String potential(double standardPotentialVolt)
    {
        if (!Double.isFinite(standardPotentialVolt)) return NONE;
        return String.format(Locale.ROOT, "%.3f V", standardPotentialVolt);
    }

    private static String number(double value)
    {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
