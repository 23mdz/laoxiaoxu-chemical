package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.SimpleChemicalContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.OptionalDouble;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.3 titration closed loop, headless: the pure endpoint decision
 * ({@link Titration#endpointCrossing}), the cumulative consumption readout
 * ({@link Titration.Session}) and the indicator colour transition
 * ({@link Indicators#colourAt}).
 *
 * <p>The B1 interaction path ({@code VesselInteractions}) delivers 1 mL per
 * burette use and reports the single-addition volume plus the after-drop pH;
 * {@link Titration.Session} is the pure accumulation of exactly those drops, so
 * this test replays an under-dose, an endpoint and an over-dose without a
 * level.</p>
 *
 * <p><b>Model note:</b> {@link PhCalculator} now follows the net strong
 * acid/base concentration (P4.3b), so it can produce the pH ramp by itself;
 * the per-drop pH values below are still explicit readings so this test pins
 * the pure endpoint/session rules independently of the calculator. The
 * container test at the end pins the composition-based
 * {@link Indicators#colourOf} contract only.</p>
 */
class TitrationEndpointTest
{
    private static final double EPS = 1e-9;
    private static final String ACID = "p43_hcl";
    private static final String BASE = "p43_naoh";

    /** Litmus: red below the transition, purple at it, blue above it. */
    private static final Indicators.Indicator LITMUS =
            new Indicators.Indicator("p43_litmus", "red", "blue", "purple", 7.0);
    /** Phenolphthalein: colourless below 8.2, pink above it. */
    private static final Indicators.Indicator PHENOLPHTHALEIN =
            new Indicators.Indicator("p43_phenolphthalein", "colorless", "pink", "colorless", 8.2);

    @BeforeAll
    static void fixtures()
    {
        register(ACID, "HCl", 36.46, 1.18, Set.of("acid"));
        register(BASE, "NaOH", 40.00, 1.0, Set.of("base"));
        Indicators.register(LITMUS);
        Indicators.register(PHENOLPHTHALEIN);
    }

    private static void register(String id, String formula, double molarMass, double density,
                                 Set<String> flags)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.LIQUID,
                0xFFFFFFFF, density, molarMass, -100.0, 200.0, flags));
    }

    @Test
    void underDoseNeverEndpoints()
    {
        Titration.Session session = new Titration.Session();
        double[][] drops = {{1.30, 1.42}, {1.42, 1.55}, {1.55, 1.70}, {1.70, 1.88}};
        for (double[] drop : drops)
        {
            OptionalDouble hit = session.deliver(1.0,
                    OptionalDouble.of(drop[0]), OptionalDouble.of(drop[1]));
            assertTrue(hit.isEmpty(), "pH " + drop[1] + " is still acidic and must not endpoint");
        }
        assertEquals(4.0, session.deliveredMl(), EPS);
        assertTrue(session.endpointMl().isEmpty(), "no endpoint volume before the crossing");
        assertTrue(session.endpointPh().isEmpty());
        assertFalse(session.reached());
    }

    @Test
    void endpointReportsTheConsumedVolumeAndTheColorChange()
    {
        Titration.Session session = new Titration.Session();
        double[][] drops = {{6.60, 6.86}, {6.86, 6.98}, {6.98, 7.04}, {7.04, 12.30}};
        OptionalDouble hit = OptionalDouble.empty();
        for (double[] drop : drops)
            hit = session.deliver(1.0, OptionalDouble.of(drop[0]), OptionalDouble.of(drop[1]));

        // the third 1 mL drop crosses 7.0; the fourth is post-endpoint
        assertTrue(session.reached());
        assertEquals(4.0, session.deliveredMl(), EPS);
        assertEquals(3.0, session.endpointMl().orElseThrow(), EPS);
        assertEquals(7.04, session.endpointPh().orElseThrow(), EPS);
        assertTrue(hit.isEmpty(), "a drop after the endpoint is not a second endpoint");

        // the endpoint pH is read out with the indicator colour it implies
        assertEquals("red", Indicators.colourAt(LITMUS, 6.98));
        assertEquals("blue", Indicators.colourAt(LITMUS, session.endpointPh().orElseThrow()));
    }

    @Test
    void aSingleExcessDoseReportsTheFirstCrossingAndItsVolume()
    {
        Titration.Session session = new Titration.Session(Titration.STRONG_ACID_BASE_TARGET);
        OptionalDouble hit = session.deliver(15.0,
                OptionalDouble.of(3.0), OptionalDouble.of(12.4));

        assertEquals(12.4, hit.orElseThrow(), EPS);
        assertEquals(15.0, session.endpointMl().orElseThrow(), EPS,
                "the consumed volume is the whole over-dose, not an interpolated value");
        assertEquals(12.4, session.endpointPh().orElseThrow(), EPS);
        assertEquals("pink", Indicators.colourAt(PHENOLPHTHALEIN, hit.orElseThrow()));
        // a zero/negative volume must not accumulate
        session.deliver(0.0, OptionalDouble.of(12.4), OptionalDouble.of(12.5));
        assertEquals(15.0, session.deliveredMl(), EPS);
    }

    @Test
    void endpointDetectionIsDirectionAndAqueousAware()
    {
        OptionalDouble up = OptionalDouble.of(8.0);
        OptionalDouble down = OptionalDouble.of(4.0);
        OptionalDouble acid = OptionalDouble.of(1.5);
        OptionalDouble empty = OptionalDouble.empty();

        // acid -> base and base -> acid both endpoint
        assertTrue(Titration.endpointCrossing(acid, up, 7.0).isPresent());
        assertTrue(Titration.endpointCrossing(OptionalDouble.of(9.0), down, 7.0).isPresent());
        // moving towards the target without reaching it is not the endpoint
        assertTrue(Titration.endpointCrossing(acid, OptionalDouble.of(5.0), 7.0).isEmpty());
        // a non-aqueous side (no numeric pH) never endpoints
        assertTrue(Titration.endpointCrossing(empty, up, 7.0).isEmpty());
        assertTrue(Titration.endpointCrossing(acid, empty, 7.0).isEmpty());
        // exactly on the target counts as crossed, from the acid side only when
        // the before value was strictly below it
        assertTrue(Titration.endpointCrossing(acid, OptionalDouble.of(7.0), 7.0).isPresent());
        assertTrue(Titration.endpointCrossing(OptionalDouble.of(7.0),
                OptionalDouble.of(7.0), 7.0).isEmpty());
    }

    @Test
    void indicatorColourFollowsThePhAroundItsTransition()
    {
        // phenolphthalein: colourless below 8.2, neutral exactly at it, pink above
        assertEquals("colorless", Indicators.colourAt(PHENOLPHTHALEIN, 1.0));
        assertEquals("colorless", Indicators.colourAt(PHENOLPHTHALEIN, 8.2));
        assertEquals("pink", Indicators.colourAt(PHENOLPHTHALEIN, 8.3));
        // litmus spans red/purple/blue across pH 7
        assertEquals("red", Indicators.colourAt(LITMUS, 6.0));
        assertEquals("purple", Indicators.colourAt(LITMUS, 7.0));
        assertEquals("blue", Indicators.colourAt(LITMUS, 7.1));
        // an unavailable reading keeps the neutral colour instead of inventing one
        assertEquals("purple", Indicators.colourAt(LITMUS, Double.NaN));
        assertEquals("purple", Indicators.colourAt(LITMUS, Double.NEGATIVE_INFINITY));
    }

    /**
     * The composition-based {@link Indicators#colourOf} contract: an acid-only
     * vessel shows the acid colour, a base-only vessel the base colour, and a
     * mixture (the post-drop contents) the neutral colour. Note that this rule
     * flips on the first base drop, which is why the endpoint readout uses the
     * pH-based {@link Indicators#colourAt} above.
     */
    @Test
    void compositionColourChangesFromAcidToNeutralWhenTheBaseArrives()
    {
        SimpleChemicalContainer beaker = new SimpleChemicalContainer(1000);
        beaker.insert(ACID, 0.365); // 0.01 mol HCl
        assertEquals("red", Indicators.colourOf(LITMUS, beaker));

        beaker.insert(BASE, 0.400); // 0.01 mol NaOH: the stoichiometric amount
        assertEquals("purple", Indicators.colourOf(LITMUS, beaker));
        assertTrue(beaker.getMass(ACID) > 0.0, "the composition still holds both sides");

        SimpleChemicalContainer baseOnly = new SimpleChemicalContainer(1000);
        baseOnly.insert(BASE, 0.400);
        assertEquals("blue", Indicators.colourOf(LITMUS, baseOnly));
    }
}
