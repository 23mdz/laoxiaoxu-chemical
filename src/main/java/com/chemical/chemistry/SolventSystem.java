package com.chemical.chemistry;

import com.chemical.container.IChemicalContainer;

import java.util.Locale;
import java.util.OptionalDouble;

/**
 * Solvent abstraction (stage 5). Aqueous systems get a numeric pH from
 * {@link PhCalculator}; non-aqueous systems (organic solvents) report an
 * acidity level instead of a pH, because a pH scale is only meaningful in
 * water.
 */
public final class SolventSystem
{
    public enum Kind
    {
        AQUEOUS,
        NON_AQUEOUS
    }

    /** Acidity level of a non-aqueous system. */
    public enum Acidity
    {
        STRONGLY_ACIDIC,
        ACIDIC,
        NEUTRAL,
        BASIC,
        STRONGLY_BASIC
    }

    private SolventSystem()
    {
    }

    public static Kind kindOf(IChemicalContainer container)
    {
        return container.getMass("water") > 1e-6 ? Kind.AQUEOUS : Kind.NON_AQUEOUS;
    }

    /** Numeric pH when aqueous. */
    public static OptionalDouble ph(IChemicalContainer container)
    {
        return PhCalculator.estimate(container);
    }

    /**
     * Acid/base character. For aqueous systems the returned value is derived
     * from the numeric pH so callers can show one label; for non-aqueous
     * systems it is based on the strongest acid/base present.
     */
    public static Acidity acidity(IChemicalContainer container)
    {
        if (kindOf(container) == Kind.AQUEOUS)
        {
            OptionalDouble ph = ph(container);
            if (ph.isEmpty()) return Acidity.NEUTRAL;
            double value = ph.getAsDouble();
            if (value < 3.0) return Acidity.STRONGLY_ACIDIC;
            if (value < 6.5) return Acidity.ACIDIC;
            if (value > 11.0) return Acidity.STRONGLY_BASIC;
            if (value > 7.5) return Acidity.BASIC;
            return Acidity.NEUTRAL;
        }

        boolean strongAcid = false;
        boolean weakAcid = false;
        boolean strongBase = false;
        boolean weakBase = false;
        for (String id : container.getContents().keySet())
        {
            if (container.getMass(id) <= 0) continue;
            var entry = AcidityRegistry.get(id);
            if (entry.isEmpty()) continue;
            var e = entry.get();
            if (e.base())
            {
                if (e.strong()) strongBase = true;
                else weakBase = true;
            }
            else
            {
                if (e.strong()) strongAcid = true;
                else weakAcid = true;
            }
        }
        if (strongAcid) return Acidity.STRONGLY_ACIDIC;
        if (weakAcid) return Acidity.ACIDIC;
        if (strongBase) return Acidity.STRONGLY_BASIC;
        if (weakBase) return Acidity.BASIC;
        return Acidity.NEUTRAL;
    }

    /** Stable id for messages (e.g. {@code chemical.acidity.strongly_acidic}). */
    public static String key(Acidity acidity)
    {
        return "chemical.acidity." + acidity.name().toLowerCase(Locale.ROOT);
    }
}
