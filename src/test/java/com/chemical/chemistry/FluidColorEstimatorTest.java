package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V11.1 / 18.2: pure JUnit coverage of {@link FluidColorEstimator}.
 *
 * <p>No Minecraft bootstrap: the estimator only needs {@link Substance} records,
 * so the whole rule chain (data colour, Cu/Fe/Co/Ni/Mn/Cr salts, Cl2/Br2/NO2/I2,
 * organic default, unknown = transparent) is pinned here.</p>
 */
class FluidColorEstimatorTest
{
    private static Substance substance(String id, String formula, int color)
    {
        return new Substance(id, formula, id, id, SubstanceState.LIQUID, color,
                1.0, 18.0, 0.0, 100.0, Set.of());
    }

    @Test
    void dataColourWinsAndIsNotEstimated()
    {
        FluidColorEstimator.ColorEstimate estimate =
                FluidColorEstimator.estimate(substance("sample", "CuSO4", 0xFF3F76E4));
        assertEquals(0xFF3F76E4, estimate.argb());
        assertFalse(estimate.estimated());
        assertTrue(estimate.visible());
    }

    @Test
    void partiallyTransparentDataColourIsKept()
    {
        // alpha > 0 is data, not "missing colour" - keep the exact ARGB bytes
        FluidColorEstimator.ColorEstimate estimate =
                FluidColorEstimator.estimate(substance("sample", "C2H5OH", 0x8033AAFF));
        assertEquals(0x8033AAFF, estimate.argb());
        assertFalse(estimate.estimated());
    }

    @Test
    void zeroAlphaFallsBackToTheFormula()
    {
        FluidColorEstimator.ColorEstimate estimate =
                FluidColorEstimator.estimate(substance("sample", "CuSO4", 0x00000000));
        assertEquals(FluidColorEstimator.COPPER_SALT, estimate.argb());
        assertTrue(estimate.estimated());
    }

    @Test
    void nonZeroRgbWithZeroAlphaStillCountsAsNoData()
    {
        // legacy data may store bare RGB; alpha 0 must not be read as "bright red"
        FluidColorEstimator.ColorEstimate estimate =
                FluidColorEstimator.estimate(substance("sample", "Cl2", 0x00FF0000));
        assertEquals(FluidColorEstimator.CHLORINE_GAS, estimate.argb());
        assertTrue(estimate.estimated());
    }

    @Test
    void copperSaltIsBlueGreen()
    {
        FluidColorEstimator.ColorEstimate estimate =
                FluidColorEstimator.estimateFormula("CuSO4");
        assertEquals(FluidColorEstimator.COPPER_SALT, estimate.argb());
        assertTrue(estimate.estimated());
        int r = (estimate.argb() >> 16) & 0xFF;
        int g = (estimate.argb() >> 8) & 0xFF;
        int b = estimate.argb() & 0xFF;
        assertTrue(g > r && b > r, "blue-green must dominate red");
    }

    @Test
    void ironSaltIsYellowBrown()
    {
        FluidColorEstimator.ColorEstimate estimate =
                FluidColorEstimator.estimateFormula("FeCl3");
        assertEquals(FluidColorEstimator.IRON_SALT, estimate.argb());
        assertTrue(estimate.estimated());
    }

    @Test
    void cobaltAndNickelSaltsGetTheirColours()
    {
        assertEquals(FluidColorEstimator.COBALT_SALT,
                FluidColorEstimator.estimateFormula("CoCl2").argb());
        assertEquals(FluidColorEstimator.NICKEL_SALT,
                FluidColorEstimator.estimateFormula("NiSO4").argb());
    }

    @Test
    void manganeseAndChromiumSaltsGetTheirColours()
    {
        assertEquals(FluidColorEstimator.MANGANESE_SALT,
                FluidColorEstimator.estimateFormula("MnCl2").argb());
        assertEquals(FluidColorEstimator.CHROMIUM_SALT,
                FluidColorEstimator.estimateFormula("CrCl3").argb());
    }

    @Test
    void chlorineAndBromineGases()
    {
        assertEquals(FluidColorEstimator.CHLORINE_GAS,
                FluidColorEstimator.estimateFormula("Cl2").argb());
        assertEquals(FluidColorEstimator.BROMINE,
                FluidColorEstimator.estimateFormula("Br2").argb());
    }

    @Test
    void nitrogenDioxideIsBrownRed()
    {
        assertEquals(FluidColorEstimator.NITROGEN_DIOXIDE,
                FluidColorEstimator.estimateFormula("NO2").argb());
    }

    @Test
    void iodineVapourIsPurple()
    {
        assertEquals(FluidColorEstimator.IODINE,
                FluidColorEstimator.estimateFormula("I2").argb());
    }

    @Test
    void organicDefaultIsPaleYellow()
    {
        assertEquals(FluidColorEstimator.ORGANIC_DEFAULT,
                FluidColorEstimator.estimateFormula("C2H5OH").argb());
        assertEquals(FluidColorEstimator.ORGANIC_DEFAULT,
                FluidColorEstimator.estimateFormula("C6H6").argb());
    }

    @Test
    void hydrateUsesTheSameSaltColour()
    {
        assertEquals(FluidColorEstimator.COPPER_SALT,
                FluidColorEstimator.estimateFormula("CuSO4\u00b75H2O").argb());
    }

    @Test
    void colourlessSubstancesStayTransparent()
    {
        // NaCl, NO and water are colourless: the estimator must not invent a tint
        for (String formula : new String[]{"NaCl", "NO", "H2O"})
        {
            FluidColorEstimator.ColorEstimate estimate =
                    FluidColorEstimator.estimateFormula(formula);
            assertEquals(0, estimate.argb(), formula + " must stay transparent");
            assertFalse(estimate.visible(), formula + " must not be drawn");
            assertTrue(estimate.estimated(), formula + " was still an estimate");
        }
    }

    @Test
    void invalidAndMissingFormulasAreTransparent()
    {
        assertEquals(0, FluidColorEstimator.estimateFormula("Xx2").argb());
        assertEquals(0, FluidColorEstimator.estimateFormula("Cu(OH").argb());
        assertEquals(0, FluidColorEstimator.estimateFormula(null).argb());
        assertEquals(0, FluidColorEstimator.estimateFormula("  ").argb());
        // a null substance carries no formula at all, so it is not even an estimate
        assertEquals(0, FluidColorEstimator.estimate(null).argb());
        assertFalse(FluidColorEstimator.estimate(null).estimated());
    }
}
