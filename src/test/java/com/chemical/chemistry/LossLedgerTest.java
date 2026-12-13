package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.SimpleChemicalContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V10.5 no silent loss: the ledger must balance a known bookkeeping, expose an
 * unexplained remainder as {@code unaccounted} (never zero it) and treat a
 * full receiver / blocked pipe / overflow as an explicit entry.
 *
 * <p>Headless: a fixture liquid with density 1.0 is registered so the gram
 * expectations do not depend on the shipped data pack; the blocked-pipe case
 * runs through the real {@link FluidTransport} plus
 * {@link SimpleChemicalContainer} path.</p>
 */
class LossLedgerTest
{
    private static final String LIQUID = "v10_ledger_liquid";
    private static final double EPS = 1.0e-6;

    @BeforeAll
    static void fixture()
    {
        if (SubstanceManager.get(LIQUID).isEmpty())
            SubstanceManager.register(new Substance(LIQUID, "H2O", LIQUID, LIQUID,
                    SubstanceState.LIQUID, 0xFFFFFFFF, 1.0, 18.0, 0.0, 100.0, Set.of()));
    }

    private static SimpleChemicalContainer container(int capacity, double grams)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(capacity);
        container.insert(LIQUID, grams);
        return container;
    }

    private static double mass(SimpleChemicalContainer container)
    {
        return container.getMass(LIQUID);
    }

    @Test
    void aFullyBookedOperationBalancesWithinTheTolerance()
    {
        LossLedger ledger = new LossLedger()
                .addInput("feed", 100.0)
                .addOutput("product", 60.0)
                .addInventory("holdup", 40.0);

        assertTrue(ledger.balanced());
        assertTrue(ledger.balanced(EPS));
        assertEquals(0.0, ledger.unaccounted(), EPS);
        assertEquals(100.0, ledger.totalInput(), EPS);
        assertEquals(60.0, ledger.totalOutput(), EPS);
        assertEquals(40.0, ledger.totalInventory(), EPS);
    }

    @Test
    void aDifferenceOutsideTheToleranceIsNotBalanced()
    {
        LossLedger ledger = new LossLedger()
                .addInput("feed", 100.0)
                .addOutput("product", 99.999);

        assertFalse(ledger.balanced(1.0e-6));
        assertTrue(ledger.balanced(1.0e-2));
        assertEquals(1.0e-3, ledger.unaccounted(), 1.0e-6);
    }

    @Test
    void anUnexplainedDifferenceStaysVisibleAndIsNeverZeroed()
    {
        LossLedger ledger = new LossLedger()
                .addInput("feed", 100.0)
                .addOutput("product", 60.0);

        assertEquals(40.0, ledger.unaccounted(), EPS);
        assertFalse(ledger.balanced());
        String text = ledger.describe();
        assertTrue(text.contains("unaccounted=40.000000"), text);
        assertFalse(text.contains("unaccounted=0.000000"), text);
        assertTrue(text.contains("balanced=false"), text);
    }

    @Test
    void aBlockedPipeBooksTheInputAsHoldupAndConservesMass()
    {
        SimpleChemicalContainer pipe = container(200, 50.0);
        SimpleChemicalContainer fullTank = container(100, 100.0);
        double before = mass(pipe) + mass(fullTank);

        double moved = FluidTransport.transferLiquid(pipe, fullTank, 50.0);

        assertEquals(0.0, moved, 1.0e-9);
        assertEquals(before, mass(pipe) + mass(fullTank), EPS);
        assertEquals(50.0, mass(pipe), EPS);

        LossLedger ledger = new LossLedger()
                .addInput("pipe feed", 50.0)
                .addOutput("tank", moved)
                .addInventory("pipe holdup", mass(pipe));
        assertTrue(ledger.balanced(EPS), ledger.describe());
        assertEquals(0.0, ledger.unaccounted(), EPS);
        assertEquals(0.0, ledger.totalOutput(), EPS);
    }

    @Test
    void aPartialTransferIsBalancedWhenTheRemainderIsBooked()
    {
        SimpleChemicalContainer pipe = container(200, 120.0);
        SimpleChemicalContainer tank = new SimpleChemicalContainer(60);
        double movedMl = FluidTransport.transferLiquid(pipe, tank, 200.0);

        assertTrue(movedMl > 0.0 && movedMl <= 60.0);
        assertEquals(120.0, mass(pipe) + mass(tank), EPS);
        LossLedger ledger = new LossLedger()
                .addInput("pipe feed", 120.0)
                .addOutput("tank", mass(tank))
                .addInventory("pipe holdup", mass(pipe));
        assertTrue(ledger.balanced(EPS), ledger.describe());
        assertEquals(0.0, ledger.unaccounted(), EPS);
    }

    @Test
    void byproductDepositionAndOverflowCountAsVisibleSinks()
    {
        LossLedger ledger = new LossLedger()
                .addInput("reaction output", 120.0)
                .addOutput("receiver", 100.0)
                .addVisibleSink("overflow spill", 12.0)
                .addVisibleSink("deposited solid", 8.0);

        assertTrue(ledger.balanced(EPS), ledger.describe());
        assertEquals(20.0, ledger.totalVisibleSink(), EPS);
        assertEquals(12.0, ledger.visibleSinks().get("overflow spill"), EPS);
        assertEquals(8.0, ledger.visibleSinks().get("deposited solid"), EPS);
    }

    @Test
    void aVisibleSinkCannotHideAnUnexplainedGap()
    {
        LossLedger ledger = new LossLedger()
                .addInput("reaction output", 120.0)
                .addOutput("receiver", 90.0)
                .addVisibleSink("overflow spill", 20.0);

        assertEquals(10.0, ledger.unaccounted(), EPS);
        assertFalse(ledger.balanced());
        assertTrue(ledger.describe().contains("unaccounted=10.000000"), ledger.describe());
    }

    @Test
    void describeListsEveryCategoryAndTheVerdict()
    {
        LossLedger ledger = new LossLedger()
                .addInput("feed", 100.0)
                .addOutput("product", 60.0)
                .addInventory("holdup", 30.0)
                .addVisibleSink("spill", 10.0);

        String text = ledger.describe();
        assertTrue(text.contains("inputs=100.000000 g [feed=100.000000]"), text);
        assertTrue(text.contains("outputs=60.000000 g [product=60.000000]"), text);
        assertTrue(text.contains("inventory=30.000000 g [holdup=30.000000]"), text);
        assertTrue(text.contains("visible_sinks=10.000000 g [spill=10.000000]"), text);
        assertTrue(text.contains("unaccounted=0.000000 g"), text);
        assertTrue(text.contains("balanced=true"), text);
    }

    @Test
    void labelsAddUpAndBlankLabelsGetAStableName()
    {
        LossLedger ledger = new LossLedger()
                .addInput("feed", 10.0)
                .addInput("feed", 15.0)
                .addInput("  ", 5.0);

        assertEquals(30.0, ledger.totalInput(), EPS);
        assertEquals(25.0, ledger.inputs().get("feed"), EPS);
        assertEquals(5.0, ledger.inputs().get("unlabelled"), EPS);
    }

    @Test
    void negativeAndNonFiniteAmountsAreRejected()
    {
        LossLedger ledger = new LossLedger();
        assertThrows(IllegalArgumentException.class, () -> ledger.addInput("feed", -1.0));
        assertThrows(IllegalArgumentException.class, () -> ledger.addOutput("out", Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> ledger.addVisibleSink("spill", Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> ledger.balanced(-1.0));
        assertThrows(IllegalArgumentException.class, () -> ledger.balanced(Double.NaN));
    }

    @Test
    void toleranceIsInclusiveAtTheBoundary()
    {
        LossLedger ledger = new LossLedger().addInput("feed", 1.0);
        assertTrue(ledger.balanced(1.0));
        assertFalse(ledger.balanced(0.999999));
    }
}
