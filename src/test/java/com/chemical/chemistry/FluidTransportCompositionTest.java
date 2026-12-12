package com.chemical.chemistry;

import com.chemical.container.SimpleChemicalContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Composition conservation for the network liquid transport primitives.
 *
 * <p>Regression: the old implementation spent the millilitre budget in map
 * iteration order, so a 50/50 mixture could move mostly water. The invariant is
 * now that every species loses the same volume fraction of the source.</p>
 */
class FluidTransportCompositionTest
{
    private static final double EPS = 1e-6;

    @BeforeAll
    static void bootstrap() throws Exception
    {
        com.chemical.TestBootstrap.bootstrapOnce();
    }

    private static SimpleChemicalContainer mixture()
    {
        SimpleChemicalContainer c = new SimpleChemicalContainer(500);
        // 50 mL water + 50 mL ethanol at 20 C. The bundled species data does
        // not override the density, so liquid volumeOf() is 1 mL/g for both.
        c.insert("water", 50.0);
        c.insert("ethanol", 50.0);
        return c;
    }

    @Test
    void equalizeKeepsTheVolumeRatio()
    {
        SimpleChemicalContainer a = mixture();
        SimpleChemicalContainer b = new SimpleChemicalContainer(500);
        double beforeWater = a.getVolume("water");
        double beforeEthanol = a.getVolume("ethanol");

        // maxMl is the per-step cap, so 20 mL leaves the 100 mL source and
        // every species loses the same 20 % of its volume.
        double moved = FluidTransport.equalizeLiquid(a, b, 20.0);
        assertEquals(20.0, moved, 1e-3);
        assertEquals(beforeWater * 0.8, a.getVolume("water"), 1e-3);
        assertEquals(beforeEthanol * 0.8, a.getVolume("ethanol"), 1e-3);
        assertEquals(10.0, b.getVolume("water"), 1e-3);
        assertEquals(10.0, b.getVolume("ethanol"), 1e-3);
    }

    @Test
    void equalizeIsOrderIndependent()
    {
        SimpleChemicalContainer reversed = new SimpleChemicalContainer(500);
        reversed.insert("ethanol", 50.0);
        reversed.insert("water", 50.0);
        SimpleChemicalContainer target = new SimpleChemicalContainer(500);

        assertEquals(20.0, FluidTransport.equalizeLiquid(reversed, target, 20.0), 1e-3);
        assertEquals(10.0, target.getVolume("water"), 1e-3);
        assertEquals(10.0, target.getVolume("ethanol"), 1e-3);
    }

    @Test
    void transferIsOrderIndependentAndCompositionConserving()
    {
        SimpleChemicalContainer source = mixture();
        SimpleChemicalContainer target = new SimpleChemicalContainer(500);
        double moved = FluidTransport.transferLiquid(source, target, 10.0);
        assertEquals(10.0, moved, 1e-3);
        assertEquals(5.0, target.getVolume("water"), 1e-3);
        assertEquals(5.0, target.getVolume("ethanol"), 1e-3);

        // Same data, reversed insertion order: same split.
        SimpleChemicalContainer reversed = new SimpleChemicalContainer(500);
        reversed.insert("ethanol", 50.0);
        reversed.insert("water", 50.0);
        SimpleChemicalContainer target2 = new SimpleChemicalContainer(500);
        assertEquals(10.0, FluidTransport.transferLiquid(reversed, target2, 10.0), 1e-3);
        assertEquals(5.0, target2.getVolume("water"), 1e-3);
        assertEquals(5.0, target2.getVolume("ethanol"), 1e-3);
    }

    @Test
    void targetFreeVolumeClampsTheBudgetWithoutBias()
    {
        SimpleChemicalContainer source = mixture();
        SimpleChemicalContainer target = new SimpleChemicalContainer(500);
        // Leave only 4 mL of free volume in the target.
        target.insert("water", 496.0);
        double moved = FluidTransport.transferLiquid(source, target, 10.0);
        assertEquals(4.0, moved, 1e-3);
        assertEquals(2.0, target.getVolume("water") - 496.0, 2e-3);
        assertEquals(2.0, target.getVolume("ethanol"), 2e-3);
    }

    @Test
    void singleLiquidStillMovesTheWholeBudget()
    {
        SimpleChemicalContainer source = new SimpleChemicalContainer(100);
        source.insert("water", 80.0);
        SimpleChemicalContainer target = new SimpleChemicalContainer(100);
        assertEquals(10.0, FluidTransport.transferLiquid(source, target, 10.0), 1e-3);
        assertEquals(10.0, target.getVolume("water"), 1e-3);
        assertEquals(70.0, source.getVolume("water"), 1e-3);
    }

    @Test
    void emptyContainersMoveNothing()
    {
        SimpleChemicalContainer empty = new SimpleChemicalContainer(100);
        SimpleChemicalContainer target = new SimpleChemicalContainer(100);
        assertEquals(0.0, FluidTransport.transferLiquid(empty, target, 10.0), EPS);
        List<String> scratch = new ArrayList<>();
        assertEquals(0.0, FluidTransport.equalizeLiquid(empty, target, 10.0, scratch), EPS);
        assertTrue(scratch.isEmpty());
    }

    @Test
    void equalizeIntoAnEmptyTargetKeepsTheRatio()
    {
        SimpleChemicalContainer source = mixture();
        SimpleChemicalContainer target = new SimpleChemicalContainer(100);
        assertEquals(10.0, FluidTransport.equalizeLiquid(source, target, 10.0), 1e-3);
        assertEquals(5.0, target.getVolume("water"), 1e-3);
        assertEquals(5.0, target.getVolume("ethanol"), 1e-3);
    }
}
