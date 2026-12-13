package com.chemical.chemistry;

import com.chemical.api.Substance;

import java.util.Map;

/**
 * V11.1 / 18.2: estimates the render colour of a substance for fluid
 * visibility (the transparent pipe's liquid column, particle fallbacks, ...).
 *
 * <p>Pure Java on purpose: no Minecraft types, so every rule can be pinned by a
 * plain JUnit test. Resolution order:</p>
 * <ol>
 *   <li>an explicit {@link Substance#color()} with a non-zero alpha wins and is
 *       reported as <em>not</em> estimated;</li>
 *   <li>otherwise the formula is parsed and a colour is guessed from the
 *       elements ({@code estimated = true}):</li>
 *   <li>no rule applies -> {@code argb = 0} (transparent). The estimator never
 *       guesses a colour for colourless chemistry such as NaCl or NO.</li>
 * </ol>
 */
public final class FluidColorEstimator
{
    private FluidColorEstimator()
    {
    }

    /**
     * Estimated colour, ARGB. {@code estimated} is false only for a colour that
     * came straight from the substance data; a guess (including "no idea",
     * which is transparent) sets it to true.
     */
    public record ColorEstimate(int argb, boolean estimated)
    {
        /** True when the colour is visible (alpha &gt; 0). */
        public boolean visible()
        {
            return (argb >>> 24) != 0;
        }

        /** RGB channels without alpha, for colour-only APIs. */
        public int rgb()
        {
            return argb & 0xFFFFFF;
        }
    }

    /** Formula parsed, but nothing can be inferred: draw nothing. */
    public static final ColorEstimate TRANSPARENT = new ColorEstimate(0, true);

    /** No substance at all to estimate (nothing was guessed). */
    public static final ColorEstimate NO_SUBSTANCE = new ColorEstimate(0, false);

    // ---- estimated salt / molecule colours (ARGB, opaque) -------------------
    /** Cu(II) salts: blue-green. */
    public static final int COPPER_SALT = 0xFF2E9E8F;
    /** Fe(III) salts: yellow-brown. */
    public static final int IRON_SALT = 0xFFB5802E;
    /** Co(II) salts: pink. */
    public static final int COBALT_SALT = 0xFFE0709B;
    /** Ni(II) salts: green. */
    public static final int NICKEL_SALT = 0xFF43A047;
    /** Mn(II) salts: pale pink. */
    public static final int MANGANESE_SALT = 0xFFE9A7C8;
    /** Cr(III) salts: green. */
    public static final int CHROMIUM_SALT = 0xFF3B8C3F;
    /** Chlorine gas: yellow-green. */
    public static final int CHLORINE_GAS = 0xFFC3D94A;
    /** Bromine: brown. */
    public static final int BROMINE = 0xFF9A3B13;
    /** Nitrogen dioxide: brown-red. */
    public static final int NITROGEN_DIOXIDE = 0xFFB33A1E;
    /** Iodine (vapour): purple. */
    public static final int IODINE = 0xFF7B4FBF;
    /** Organic default: white / pale yellow. */
    public static final int ORGANIC_DEFAULT = 0xFFF5EFD2;

    /**
     * Colour for a substance: data colour when visible, otherwise a formula
     * estimate. Returns {@link #NO_SUBSTANCE} for {@code null}.
     */
    public static ColorEstimate estimate(Substance substance)
    {
        if (substance == null) return NO_SUBSTANCE;
        int color = substance.color();
        // alpha 0 means "no colour data" even when the RGB bytes are non-zero
        if ((color >>> 24) != 0) return new ColorEstimate(color, false);
        return estimateFormula(substance.formula());
    }

    /**
     * Colour estimate for a raw formula (for ids that are not registered as a
     * {@link Substance}). Malformed / unsupported formulas are transparent.
     */
    public static ColorEstimate estimateFormula(String formula)
    {
        if (formula == null || formula.isBlank()) return TRANSPARENT;
        FormulaParser.Composition composition;
        try
        {
            composition = FormulaParser.parse(formula);
        }
        catch (RuntimeException e)
        {
            return TRANSPARENT;
        }
        return fromElements(composition.elements());
    }

    private static ColorEstimate fromElements(Map<String, Integer> elements)
    {
        // ---- small molecules with a textbook colour -------------------------
        if (only(elements, "Cl", 2)) return new ColorEstimate(CHLORINE_GAS, true);
        if (only(elements, "Br", 2)) return new ColorEstimate(BROMINE, true);
        if (only(elements, "I", 2)) return new ColorEstimate(IODINE, true);
        if (elements.size() == 2 && count(elements, "N") == 1 && count(elements, "O") == 2)
            return new ColorEstimate(NITROGEN_DIOXIDE, true);

        // ---- transition-metal salts ----------------------------------------
        // first match wins; the order is the colour rule documented above
        if (count(elements, "Cu") > 0) return new ColorEstimate(COPPER_SALT, true);
        if (count(elements, "Fe") > 0) return new ColorEstimate(IRON_SALT, true);
        if (count(elements, "Co") > 0) return new ColorEstimate(COBALT_SALT, true);
        if (count(elements, "Ni") > 0) return new ColorEstimate(NICKEL_SALT, true);
        if (count(elements, "Mn") > 0) return new ColorEstimate(MANGANESE_SALT, true);
        if (count(elements, "Cr") > 0) return new ColorEstimate(CHROMIUM_SALT, true);

        // ---- organic default: white / pale yellow --------------------------
        if (count(elements, "C") > 0 && count(elements, "H") > 0)
            return new ColorEstimate(ORGANIC_DEFAULT, true);

        // NaCl, water, NO, ... are colourless; do not invent a colour
        return TRANSPARENT;
    }

    private static boolean only(Map<String, Integer> elements, String element, int amount)
    {
        return elements.size() == 1 && count(elements, element) == amount;
    }

    private static int count(Map<String, Integer> elements, String element)
    {
        return elements.getOrDefault(element, 0);
    }
}
