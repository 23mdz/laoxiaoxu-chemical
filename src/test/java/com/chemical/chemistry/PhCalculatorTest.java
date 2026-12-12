package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.SimpleChemicalContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.3b: the net strong acid/base model. When a strong acid and a strong base
 * are both present the pH now follows the net concentration
 * {@code d = strongAcid - strongBase} instead of collapsing to 7.0, which is
 * what makes a burette titration produce a real pH curve. The weak acid/base
 * branches stay intact.
 *
 * <p>Headless: the fixture substances are registered with density 1.0 so every
 * millilitre equals one gram and the expected pH can be written down
 * independently of the calculator. The dropwise tests replay exactly the 1 mL
 * burette additions of {@code VesselInteractions} through
 * {@link Titration.Session}.</p>
 */
class PhCalculatorTest
{
    private static final String WATER = "water";
    private static final String ACID = "p43b_hcl";
    private static final String BASE = "p43b_naoh";
    private static final String WEAK_ACID = "p43b_acetic_acid";
    private static final String WEAK_BASE = "p43b_ammonia";
    private static final double ACID_MOLAR_MASS = 36.46;
    private static final double BASE_MOLAR_MASS = 40.00;
    private static final double WATER_GRAMS = 1000.0;
    private static final double DROP_ML = 1.0;
    private static final double TITRANT_MOL_PER_ML = 0.0005; // 0.5 M
    private static final double EPS = 1e-6;

    @BeforeAll
    static void fixtures()
    {
        // water is deliberately not registered: other JUnit suites own its
        // builtin entry (formula/extras/molar mass) and the calculator only
        // needs its fallback density of 1.0 for the water volume
        register(ACID, "HCl", ACID_MOLAR_MASS, 1.0, Set.of("acid"));
        register(BASE, "NaOH", BASE_MOLAR_MASS, 1.0, Set.of("base"));
        register(WEAK_ACID, "CH3COOH", 60.05, 1.0, Set.of("acid"));
        register(WEAK_BASE, "NH3", 17.03, 1.0, Set.of("base"));
        AcidityRegistry.register(new AcidityRegistry.Entry(ACID, false, true, -6.0));
        AcidityRegistry.register(new AcidityRegistry.Entry(BASE, true, true, 14.0));
        AcidityRegistry.register(new AcidityRegistry.Entry(WEAK_ACID, false, false, 4.76));
        AcidityRegistry.register(new AcidityRegistry.Entry(WEAK_BASE, true, false, 9.25));
    }

    private static void register(String id, String formula, double molarMass, double density,
                                 Set<String> flags)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.LIQUID,
                0xFFFFFFFF, density, molarMass, -100.0, 200.0, flags));
    }

    /** 1000 g water plus the strong acid/base amounts (grams derived from mol). */
    private static SimpleChemicalContainer aqueous(double acidMol, double baseMol)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(4000);
        container.insert(WATER, WATER_GRAMS);
        insertMol(container, ACID, acidMol, ACID_MOLAR_MASS);
        insertMol(container, BASE, baseMol, BASE_MOLAR_MASS);
        return container;
    }

    private static void insertMol(SimpleChemicalContainer container, String id,
                                  double mol, double molarMass)
    {
        if (mol > 0) container.insert(id, mol * molarMass);
    }

    private static double phOf(SimpleChemicalContainer container)
    {
        OptionalDouble ph = PhCalculator.estimate(container);
        assertTrue(ph.isPresent(), "an aqueous solution must have a pH");
        return ph.getAsDouble();
    }

    /** Expected strong-acid/base pH; volumes are mass/density with density 1.0. */
    private static double expectedStrongPh(double acidMol, double baseMol)
    {
        double litres = (WATER_GRAMS + acidMol * ACID_MOLAR_MASS + baseMol * BASE_MOLAR_MASS) / 1000.0;
        double net = (acidMol - baseMol) / litres;
        if (net > 0) return -Math.log10(net);
        if (net < 0) return 14.0 + Math.log10(-net);
        return 7.0;
    }

    @Test
    void strongAcidAloneStaysLogarithmic()
    {
        double ph = phOf(aqueous(0.1, 0.0));
        // 0.1 mol HCl in ~1.0036 L => pH just above 1
        assertTrue(ph > 1.0 && ph < 1.1, "0.1 M HCl must be ~pH 1, got " + ph);
    }

    @Test
    void strongBaseAloneStaysLogarithmic()
    {
        double ph = phOf(aqueous(0.0, 0.1));
        // 0.1 mol NaOH in ~1.004 L => pH just below 13
        assertTrue(ph > 12.9 && ph < 13.0, "0.1 M NaOH must be ~pH 13, got " + ph);
    }

    @Test
    void excessStrongAcidUsesTheNetConcentration()
    {
        // the mixture used to return exactly 7.0; it must now be acidic
        double ph = phOf(aqueous(0.010, 0.004));
        assertTrue(ph < 7.0, "an acid excess must not be reported neutral, got " + ph);
        assertTrue(ph > 2.0 && ph < 2.5, "0.006 mol/L excess HCl must be ~pH 2.2, got " + ph);
        assertEquals(expectedStrongPh(0.010, 0.004), ph, 1e-9);
    }

    @Test
    void excessStrongBaseUsesTheNetConcentration()
    {
        double ph = phOf(aqueous(0.004, 0.010));
        assertTrue(ph > 7.0, "a base excess must not be reported neutral, got " + ph);
        assertTrue(ph > 11.0 && ph < 12.5, "0.006 mol/L excess NaOH must be ~pH 11.8, got " + ph);
        assertEquals(expectedStrongPh(0.004, 0.010), ph, 1e-9);
    }

    @Test
    void exactNeutralisationIsExactlySeven()
    {
        assertEquals(7.0, phOf(aqueous(0.01, 0.01)), 0.0);
        // an equal amount is still exactly neutral when weak species ride along
        SimpleChemicalContainer container = aqueous(0.01, 0.01);
        container.insert(WEAK_ACID, 0.05 * 60.05);
        assertEquals(7.0, phOf(container), 0.0);
    }

    @Test
    void weakAcidBranchIsRetained()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(4000);
        container.insert(WATER, WATER_GRAMS);
        container.insert(WEAK_ACID, 0.1 * 60.05); // 0.1 mol in ~1 L
        double litres = container.getTotalVolume() / 1000.0;
        double expected = 0.5 * (4.76 - Math.log10(0.1 / litres));
        double ph = phOf(container);
        assertEquals(expected, ph, 1e-9);
        assertTrue(ph > 2.8 && ph < 3.0, "0.1 M acetic acid must be ~pH 2.9, got " + ph);
    }

    @Test
    void weakBaseBranchIsRetained()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(4000);
        container.insert(WATER, WATER_GRAMS);
        container.insert(WEAK_BASE, 0.1 * 17.03); // 0.1 mol in ~1 L
        double litres = container.getTotalVolume() / 1000.0;
        // NH3 conjugate acid pKa 9.25 => pKb 4.75
        double expected = 14.0 - 0.5 * (4.75 - Math.log10(0.1 / litres));
        double ph = phOf(container);
        assertEquals(expected, ph, 1e-9);
        assertTrue(ph > 11.0 && ph < 11.2, "0.1 M ammonia must be ~pH 11.1, got " + ph);
    }

    @Test
    void strongSpeciesWinOverWeakOnes()
    {
        // a strong acid excess decides the pH even when a weak base is present
        SimpleChemicalContainer container = aqueous(0.01, 0.004);
        container.insert(WEAK_BASE, 0.05 * 17.03);
        double ph = phOf(container);
        assertTrue(ph < 7.0, "the strong acid excess must dominate, got " + ph);
        assertEquals(-Math.log10((0.006)
                / (container.getTotalVolume() / 1000.0)), ph, 1e-9);
    }

    @Test
    void nonAqueousSystemsHaveNoPh()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(1000);
        container.insert(ACID, 0.3646);
        assertFalse(PhCalculator.estimate(container).isPresent());
    }

    /**
     * 0.0102 mol HCl + 1 mL drops of 0.5 M NaOH: the equivalence point is at
     * 20.4 drops, so the first drop past the target is drop 21. Adding base
     * neutralises acid, so the pH must rise on every acid-side drop and the
     * endpoint must be recorded on that overshooting drop, not on the
     * neutral-equivalence drop.
     */
    @Test
    void dropwiseBaseIntoAcidTitrationRisesMonotonically()
    {
        SimpleChemicalContainer container = aqueous(0.0102, 0.0);
        Titration.Session session = new Titration.Session();
        List<Double> curve = new ArrayList<>();
        double previous = phOf(container);
        curve.add(previous);
        OptionalDouble hit = OptionalDouble.empty();
        int endpointDrop = -1;
        for (int drop = 1; drop <= 25; drop++)
        {
            container.insert(BASE, TITRANT_MOL_PER_ML * BASE_MOLAR_MASS);
            double current = phOf(container);
            hit = session.deliver(DROP_ML, OptionalDouble.of(previous), OptionalDouble.of(current));
            if (hit.isPresent()) endpointDrop = drop;
            if (drop <= 20)
                assertTrue(current > previous, "acid-side drop " + drop
                        + " must raise the pH (" + previous + " -> " + current + ")");
            previous = current;
            curve.add(previous);
        }
        // pH rises monotonically across the acid side and jumps on the overshoot
        for (int i = 1; i <= 20; i++)
            assertTrue(curve.get(i) > curve.get(i - 1),
                    "acid-side pH must rise at drop " + i + ": " + curve);
        assertEquals(21, endpointDrop, "the endpoint is the first drop past the target");
        assertEquals(21.0, session.endpointMl().orElseThrow(), EPS);
        assertEquals(25.0, session.deliveredMl(), EPS,
                "drops after the endpoint still accumulate volume");
        assertTrue(session.endpointPh().orElseThrow() > 7.0,
                "the overshooting drop must report a basic endpoint, got "
                        + session.endpointPh().orElseThrow());
        assertTrue(session.endpointPh().orElseThrow() < 12.5);
        assertTrue(curve.get(20) < 4.0, "drop 20 is still acidic, got " + curve.get(20));
    }

    /**
     * Reverse direction: 0.0102 mol NaOH titrated with 1 mL drops of 0.5 M HCl.
     * Adding acid neutralises base, so the pH must fall on every base-side drop
     * and endpoint past pH 7 downwards.
     */
    @Test
    void dropwiseAcidIntoBaseTitrationFallsMonotonically()
    {
        SimpleChemicalContainer container = aqueous(0.0, 0.0102);
        Titration.Session session = new Titration.Session();
        List<Double> curve = new ArrayList<>();
        double previous = phOf(container);
        curve.add(previous);
        OptionalDouble hit = OptionalDouble.empty();
        int endpointDrop = -1;
        for (int drop = 1; drop <= 25; drop++)
        {
            container.insert(ACID, TITRANT_MOL_PER_ML * ACID_MOLAR_MASS);
            double current = phOf(container);
            hit = session.deliver(DROP_ML, OptionalDouble.of(previous), OptionalDouble.of(current));
            if (hit.isPresent()) endpointDrop = drop;
            if (drop <= 20)
                assertTrue(current < previous, "base-side drop " + drop
                        + " must lower the pH (" + previous + " -> " + current + ")");
            previous = current;
            curve.add(previous);
        }
        for (int i = 1; i <= 20; i++)
            assertTrue(curve.get(i) < curve.get(i - 1),
                    "base-side pH must fall at drop " + i + ": " + curve);
        assertEquals(21, endpointDrop, "the endpoint is the first drop past the target");
        assertEquals(21.0, session.endpointMl().orElseThrow(), EPS);
        assertTrue(session.endpointPh().orElseThrow() < 7.0,
                "the overshooting drop must report an acidic endpoint, got "
                        + session.endpointPh().orElseThrow());
        assertTrue(session.endpointPh().orElseThrow() > 1.5);
        assertTrue(curve.get(20) > 10.0, "drop 20 is still basic, got " + curve.get(20));
    }
}
