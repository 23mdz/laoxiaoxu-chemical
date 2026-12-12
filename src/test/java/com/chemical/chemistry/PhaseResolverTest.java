package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.core.species.SpeciesApi.Phase;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * P6a.1: one-substance phase resolution. The bundled melting/boiling points
 * are authored at the 1 atm baseline; 373 K is the whole-kelvin gas side of
 * water's nominal 100 C boiling point (the resolver documents this 1 K
 * resolution instead of pretending the SI 373.15 K value).
 */
class PhaseResolverTest
{
    private static final double ATM_KPA = 101.325;
    private static final double WATER_BOILING_K = 373.15;

    private static Substance substance(double meltingC, double boilingC, SubstanceState state)
    {
        return new Substance("test_substance", "X", "Test", "Test", state, 0xFF808080,
                1.0, 10.0, meltingC, boilingC, Set.of());
    }

    @Test
    void waterResolvesSolidLiquidAndGasAtOneAtmosphere()
    {
        Substance water = substance(0.0, 100.0, SubstanceState.LIQUID);

        assertEquals(Phase.SOLID, PhaseResolver.resolve(water, 250.0, ATM_KPA),
                "250 K is below water's melting point");
        assertEquals(Phase.LIQUID, PhaseResolver.resolve(water, 298.0, ATM_KPA),
                "298 K is between water's melting and boiling points");
        assertEquals(Phase.GAS, PhaseResolver.resolve(water, 373.0, ATM_KPA),
                "373 K is the gas side of the 100 C normal boiling point");
        assertEquals(WATER_BOILING_K, PhaseResolver.normalBoilingPointK(water), 1.0e-9,
                "the reported normal boiling point keeps the SI conversion");
    }

    @Test
    void pressureIsValidatedButDoesNotShiftTheOneAtmosphereBaseline()
    {
        Substance water = substance(0.0, 100.0, SubstanceState.LIQUID);

        assertEquals(Phase.LIQUID, PhaseResolver.resolve(water, 298.0, 1.0),
                "no Clausius-Clapeyron correction is modelled");
        assertEquals(Phase.GAS, PhaseResolver.resolve(water, 373.0, 5000.0));
        assertEquals(Phase.SOLID, PhaseResolver.resolve(water, 250.0, 1.0));
        assertEquals(PhaseResolver.resolve(water, 350.0, ATM_KPA),
                PhaseResolver.resolveAtStandardPressure(water, 350.0));
    }

    @Test
    void gasesSolidsAndDegenerateBoundariesResolveSafely()
    {
        Substance hydrogen = substance(-259.0, -253.0, SubstanceState.GAS);
        assertEquals(Phase.SOLID, PhaseResolver.resolve(hydrogen, 10.0, ATM_KPA));
        assertEquals(Phase.GAS, PhaseResolver.resolve(hydrogen, 298.0, ATM_KPA),
                "the room-temperature state hint is not needed when the point is above the boiling point");

        // No liquid window for entries whose authored boiling point is not above melting.
        Substance noLiquidWindow = substance(233.0, 233.0, SubstanceState.SOLID);
        assertEquals(Phase.SOLID, PhaseResolver.resolve(noLiquidWindow, 298.0, ATM_KPA));
        assertEquals(Phase.GAS, PhaseResolver.resolve(noLiquidWindow, 600.0, ATM_KPA));
    }

    @Test
    void nonFiniteBoundariesFallBackToTheRoomTemperatureHint()
    {
        Substance hinted = substance(Double.NaN, Double.NaN, SubstanceState.SOLID);
        assertEquals(Phase.SOLID, PhaseResolver.resolve(hinted, 900.0, ATM_KPA));

        Substance direct = substance(0.0, 100.0, SubstanceState.LIQUID);
        assertThrows(IllegalArgumentException.class, () -> PhaseResolver.resolve(null, 298.0, ATM_KPA));
        assertThrows(IllegalArgumentException.class, () -> PhaseResolver.resolve(direct, 0.0, ATM_KPA));
        assertThrows(IllegalArgumentException.class, () -> PhaseResolver.resolve(direct, Double.NaN, ATM_KPA));
        assertThrows(IllegalArgumentException.class, () -> PhaseResolver.resolve(direct, 298.0, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> PhaseResolver.resolve(direct, 298.0, Double.POSITIVE_INFINITY));
    }
}
