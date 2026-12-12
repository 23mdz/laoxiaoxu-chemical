package com.chemical.reaction;

import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.thermo.impl.GibbsFeasibility;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * P6b.5b: one Gibbs screen + display badge for a reaction, shared by the JEI
 * reaction page (bottom-right badge) and reusable by any other client UI.
 *
 * <p>The mole stoichiometry is derived from the declared input/output gram
 * amounts (negative reactants, positive products) and the bundled 298.15 K
 * formation table, exactly like {@code /chemical feasibility}. A reaction whose
 * data cannot produce a stoichiometry or whose formation data is UNKNOWN is
 * reported as {@link GibbsFeasibility.Feasibility#UNKNOWN}; it is never
 * rendered as INFEASIBLE, because missing data is not a thermodynamic result.
 * The badge text for UNKNOWN is {@code "?"}.</p>
 */
public final class ReactionFeasibility
{
    /** Reaction vessel flag that marks an electrolysis-driven reaction. */
    public static final String ELECTROLYSIS_FLAG = "ELECTROLYSES";

    /** Badge text for the UNKNOWN state: missing data, not infeasible. */
    public static final String UNKNOWN_BADGE = "?";

    public static final int FEASIBLE_COLOR = 0xFF1E7B1E;
    public static final int INFEASIBLE_COLOR = 0xFFB22222;
    public static final int UNKNOWN_COLOR = 0xFF777777;
    public static final int EQUILIBRIUM_COLOR = 0xFF8A6D00;

    /** One render-ready badge: state, text and ARGB colour. */
    public record Badge(GibbsFeasibility.Feasibility feasibility, String text, int color)
    {
        public Badge
        {
            if (feasibility == null) throw new IllegalArgumentException("feasibility is required");
            if (text == null || text.isBlank()) throw new IllegalArgumentException("badge text is required");
        }

        public boolean known()
        {
            return feasibility != GibbsFeasibility.Feasibility.UNKNOWN;
        }
    }

    private ReactionFeasibility()
    {
    }

    /** Screens the reaction and returns its badge; never throws for a valid reaction/table. */
    public static Badge badge(Reaction reaction, GibbsFeasibility table)
    {
        if (reaction == null) throw new IllegalArgumentException("reaction is required");
        if (table == null) throw new IllegalArgumentException("Gibbs table is required");
        GibbsFeasibility.Feasibility feasibility = assess(reaction, table).feasibility();
        return new Badge(feasibility, badgeText(feasibility), badgeColor(feasibility));
    }

    /** Badge used when the formation table itself cannot be loaded. */
    public static Badge unknownBadge()
    {
        return new Badge(GibbsFeasibility.Feasibility.UNKNOWN, UNKNOWN_BADGE, UNKNOWN_COLOR);
    }

    /**
     * Three-state screen using the declared masses, mirroring
     * {@code /chemical feasibility}: an electrolysis flag declared on the
     * reaction counts as external work.
     */
    public static GibbsFeasibility.Assessment assess(Reaction reaction, GibbsFeasibility table)
    {
        if (reaction == null) throw new IllegalArgumentException("reaction is required");
        if (table == null) throw new IllegalArgumentException("Gibbs table is required");
        boolean electrolysis = reaction.requiresFlag(ELECTROLYSIS_FLAG);
        Map<String, Double> stoichiometry = stoichiometry(reaction);
        if (stoichiometry == null)
            return new GibbsFeasibility.Assessment(
                    GibbsFeasibility.Feasibility.UNKNOWN, null, electrolysis);
        return table.assess(stoichiometry, electrolysis);
    }

    /** Mole stoichiometry of the declared reaction: negative inputs, positive outputs. */
    public static Map<String, Double> stoichiometry(Reaction reaction)
    {
        if (reaction == null) throw new IllegalArgumentException("reaction is required");
        Map<String, Double> stoichiometry = new LinkedHashMap<>();
        add(stoichiometry, reaction.inputs(), -1.0);
        add(stoichiometry, reaction.outputs(), 1.0);
        stoichiometry.entrySet().removeIf(entry -> Math.abs(entry.getValue()) < 1.0e-12);
        return stoichiometry.isEmpty() ? null : stoichiometry;
    }

    public static String badgeText(GibbsFeasibility.Feasibility feasibility)
    {
        if (feasibility == null) throw new IllegalArgumentException("feasibility is required");
        return feasibility == GibbsFeasibility.Feasibility.UNKNOWN
                ? UNKNOWN_BADGE : feasibility.name();
    }

    public static int badgeColor(GibbsFeasibility.Feasibility feasibility)
    {
        if (feasibility == null) throw new IllegalArgumentException("feasibility is required");
        return switch (feasibility)
        {
            case FEASIBLE -> FEASIBLE_COLOR;
            case INFEASIBLE -> INFEASIBLE_COLOR;
            case EQUILIBRIUM -> EQUILIBRIUM_COLOR;
            case UNKNOWN -> UNKNOWN_COLOR;
        };
    }

    private static void add(Map<String, Double> target, java.util.List<Reaction.Amount> amounts,
                            double sign)
    {
        if (amounts == null) return;
        for (Reaction.Amount amount : amounts)
        {
            if (amount == null || !Double.isFinite(amount.grams()) || amount.grams() <= 0.0) continue;
            double molarMass = SubstanceManager.getOrFallback(amount.id()).molarMass();
            if (!Double.isFinite(molarMass) || molarMass <= 0.0) continue;
            target.merge(amount.id(), sign * amount.grams() / molarMass, Double::sum);
        }
    }
}
