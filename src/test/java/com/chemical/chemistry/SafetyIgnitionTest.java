package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.SimpleChemicalContainer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * P2.4: the flammable-gas side of the ignition chain. The gases are registered
 * as local fixtures (the real table arrives through the Forge data load), and
 * the expected equivalent is recomputed from the molar mass so the test fails
 * if either the substance or the combustion data changes.
 */
class SafetyIgnitionTest
{
    private static final String HYDROGEN = "p24_ignition_hydrogen";
    private static final String METHANE = "p24_ignition_methane";
    private static final String OXYGEN = "p24_ignition_oxygen";
    private static final String ETHANOL = "p24_ignition_ethanol";

    private static final double HYDROGEN_MOLAR_MASS = 2.016;
    private static final double METHANE_MOLAR_MASS = 16.04;
    private static final double HYDROGEN_TNT_KG_PER_MOL = 286.0 / ExplosiveGroups.TNT_KJ_PER_KG;
    private static final double METHANE_TNT_KG_PER_MOL = 890.0 / ExplosiveGroups.TNT_KJ_PER_KG;

    private static boolean registeredHydrogen;

    @BeforeAll
    static void registerFixtureData()
    {
        registeredHydrogen = SubstanceManager.get(HYDROGEN).isEmpty();
        register(HYDROGEN, "H2", SubstanceState.GAS, HYDROGEN_MOLAR_MASS, 1.0);
        register(METHANE, "CH4", SubstanceState.GAS, METHANE_MOLAR_MASS, 1.0);
        register(OXYGEN, "O2", SubstanceState.GAS, 32.0, 1.0);
        register(ETHANOL, "C2H5OH", SubstanceState.LIQUID, 46.07, 0.789);
        ExplosiveGroups.register(new ExplosiveGroups.Group(HYDROGEN, 286.0,
                HYDROGEN_TNT_KG_PER_MOL, "test fixture", "ESTIMATED"));
        ExplosiveGroups.register(new ExplosiveGroups.Group(METHANE, 890.0,
                METHANE_TNT_KG_PER_MOL, "test fixture", "ESTIMATED"));
    }

    @AfterAll
    static void removeFixtureData()
    {
        if (registeredHydrogen)
        {
            SubstanceManager.remove(HYDROGEN);
            SubstanceManager.remove(METHANE);
            SubstanceManager.remove(OXYGEN);
            SubstanceManager.remove(ETHANOL);
        }
    }

    private static void register(String id, String formula, SubstanceState state,
                                 double molarMass, double density)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, state,
                0xFFFFFFFF, density, molarMass, -100.0, 200.0, Set.of()));
    }

    private static SimpleChemicalContainer vessel(double grams, String substanceId)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(30000);
        container.insert(substanceId, grams);
        return container;
    }

    @Test
    void hydrogenEquivalentIsMolesTimesTntKgPerMol()
    {
        double equivalent = Safety.flammableGasKg(vessel(0.32, HYDROGEN));
        assertEquals(0.32 / HYDROGEN_MOLAR_MASS * HYDROGEN_TNT_KG_PER_MOL, equivalent, 1e-12);
    }

    @Test
    void methaneEquivalentIsMolesTimesTntKgPerMol()
    {
        double equivalent = Safety.flammableGasKg(vessel(1.604, METHANE));
        assertEquals(1.604 / METHANE_MOLAR_MASS * METHANE_TNT_KG_PER_MOL, equivalent, 1e-12);
    }

    @Test
    void mixtureAddsBothGasesAndIgnoresInertDiluent()
    {
        SimpleChemicalContainer mixture = new SimpleChemicalContainer(30000);
        mixture.insert(HYDROGEN, 0.2016);
        mixture.insert(METHANE, 1.604);
        mixture.insert(OXYGEN, 10.0);
        double expected = 0.1 * HYDROGEN_TNT_KG_PER_MOL + 0.1 * METHANE_TNT_KG_PER_MOL;
        assertEquals(expected, Safety.flammableGasKg(mixture), 1e-12);
    }

    @Test
    void onlyKnownFlammableGasesContribute()
    {
        assertEquals(0.0, Safety.flammableGasKg(vessel(5.0, OXYGEN)));
        assertEquals(0.0, Safety.flammableGasKg(vessel(10.0, ETHANOL)));
        assertEquals(0.0, Safety.flammableGasKg(vessel(5.0, "p24_unobtainium_gas")));
    }

    @Test
    void emptyContainerHasNoEquivalent()
    {
        assertEquals(0.0, Safety.flammableGasKg(new SimpleChemicalContainer(500)));
    }

    @Test
    void ignitionThresholdIsOneHundredthKilogram()
    {
        assertEquals(0.01, Safety.MIN_IGNITION_TNT_KG);
    }
}
