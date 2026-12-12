package com.chemical.interaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.SimpleChemicalContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V2.4 precise scoop-out: the pure transfer behind
 * {@code VesselInteractions.scoopMillilitres}. A chosen millilitre count must
 * move exactly that much, clamp to the source volume and the target's free
 * capacity, keep a mixture proportional and conserve mass, and carry the assay
 * / ground flag / temperature with the material.
 *
 * <p>Headless: the fixtures are registered with density 1.0 (light) and 2.0
 * (heavy) so every expected gram is written down independently of the data
 * pack; the vessel/item plumbing is covered by the server self-test.</p>
 */
class ScoopTransferTest
{
    private static final String LIGHT = "p24_light";
    private static final String HEAVY = "p24_heavy";
    private static final double EPS = 1e-9;

    @BeforeAll
    static void fixtures()
    {
        if (SubstanceManager.get(LIGHT).isEmpty())
            SubstanceManager.register(new Substance(LIGHT, "H2O", LIGHT, LIGHT,
                    SubstanceState.LIQUID, 0xFFFFFFFF, 1.0, 18.0, 0.0, 100.0, Set.of()));
        if (SubstanceManager.get(HEAVY).isEmpty())
            SubstanceManager.register(new Substance(HEAVY, "CCl4", HEAVY, HEAVY,
                    SubstanceState.LIQUID, 0xFFFFFFFF, 2.0, 154.0, -23.0, 77.0, Set.of()));
    }

    private static SimpleChemicalContainer container(int capacity, String id, double grams)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(capacity);
        container.insert(id, grams);
        return container;
    }

    @Test
    void oneMillilitreStaysExactlyOneMillilitre()
    {
        SimpleChemicalContainer vessel = container(500, LIGHT, 100.0);
        SimpleChemicalContainer held = new SimpleChemicalContainer(500);

        double moved = ScoopTransfer.scoop(vessel, held, 1.0);

        assertEquals(1.0, moved, EPS);
        assertEquals(1.0, held.getMass(LIGHT), EPS);
        assertEquals(99.0, vessel.getMass(LIGHT), EPS);
        assertEquals(1.0, held.getTotalVolume(), EPS);
    }

    @Test
    void amountIsClampedToTheSourceVolumeAndTheTargetCapacity()
    {
        SimpleChemicalContainer vessel = container(500, LIGHT, 100.0);
        SimpleChemicalContainer held = new SimpleChemicalContainer(25);

        double moved = ScoopTransfer.scoop(vessel, held, 5000.0);

        assertEquals(25.0, moved, EPS);
        assertEquals(25.0, held.getMass(LIGHT), EPS);
        assertEquals(75.0, vessel.getMass(LIGHT), EPS);

        // a full target refuses and leaves the source untouched
        double again = ScoopTransfer.scoop(vessel, held, 10.0);
        assertEquals(0.0, again, EPS);
        assertEquals(75.0, vessel.getMass(LIGHT), EPS);
    }

    @Test
    void sourceVolumeClampsBeforeTheTargetCapacity()
    {
        SimpleChemicalContainer vessel = container(500, LIGHT, 3.0);
        SimpleChemicalContainer held = new SimpleChemicalContainer(100);

        double moved = ScoopTransfer.scoop(vessel, held, 50.0);

        assertEquals(3.0, moved, EPS);
        assertEquals(3.0, held.getMass(LIGHT), EPS);
        assertTrue(vessel.isEmpty());
    }

    @Test
    void mixtureMovesProportionallyAndConservesMass()
    {
        SimpleChemicalContainer vessel = new SimpleChemicalContainer(1000);
        vessel.insert(LIGHT, 100.0);  // 100 mL
        vessel.insert(HEAVY, 100.0);  // 50 mL
        assertEquals(150.0, vessel.getTotalVolume(), EPS);
        SimpleChemicalContainer held = new SimpleChemicalContainer(500);

        double moved = ScoopTransfer.scoop(vessel, held, 30.0);

        assertEquals(30.0, moved, EPS);
        // 20 % of the source volume: 20 g light + 10 mL * 2 g/mL heavy
        assertEquals(20.0, held.getMass(LIGHT), 1e-6);
        assertEquals(20.0, held.getMass(HEAVY), 1e-6);
        assertEquals(80.0, vessel.getMass(LIGHT), 1e-6);
        assertEquals(80.0, vessel.getMass(HEAVY), 1e-6);
        // no duplication: everything is in exactly one of the two containers
        assertEquals(200.0, held.getTotalMass() + vessel.getTotalMass(), EPS);
        assertEquals(30.0, held.getTotalVolume(), 1e-6);
    }

    @Test
    void purityGroundAndTemperatureTravelWithTheScoop()
    {
        SimpleChemicalContainer vessel = container(500, LIGHT, 100.0);
        vessel.setPurity(LIGHT, 0.4);
        vessel.setGround(LIGHT, true);
        vessel.setDissolved(LIGHT, true);
        vessel.setTemperature(55.0);
        SimpleChemicalContainer held = new SimpleChemicalContainer(500);

        double moved = ScoopTransfer.scoop(vessel, held, 10.0);

        assertEquals(10.0, moved, EPS);
        assertEquals(0.4, held.getPurity(LIGHT), 1e-9);
        assertTrue(held.isGround(LIGHT), "the ground flag must survive the scoop");
        assertTrue(held.isDissolved(LIGHT), "a dissolved solid stays dissolved");
        assertEquals(55.0, held.getTemperature(), 1e-9);
        assertEquals(0.4, vessel.getPurity(LIGHT), 1e-9);
        assertTrue(vessel.isGround(LIGHT));
        assertEquals(90.0, vessel.getMass(LIGHT), EPS);
    }

    @Test
    void invalidAndEmptyRequestsMoveNothing()
    {
        SimpleChemicalContainer empty = new SimpleChemicalContainer(500);
        SimpleChemicalContainer held = new SimpleChemicalContainer(500);
        assertEquals(0.0, ScoopTransfer.scoop(empty, held, 10.0), 0.0);
        assertTrue(held.isEmpty());

        SimpleChemicalContainer vessel = container(500, LIGHT, 100.0);
        assertEquals(0.0, ScoopTransfer.scoop(vessel, held, 0.0), 0.0);
        assertEquals(0.0, ScoopTransfer.scoop(vessel, held, Double.NaN), 0.0);
        assertEquals(0.0, ScoopTransfer.scoop(vessel, held, -5.0), 0.0);
        assertEquals(100.0, vessel.getMass(LIGHT), EPS);
        assertFalse(vessel.isEmpty());
    }
}
