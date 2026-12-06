package com.chemical.reaction.sandbox;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.SimpleChemicalContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration test for the game-side {@link VesselSandboxRunner}: the runner
 * must convert container grams to moles, execute the bundled sandbox
 * templates, and write the consumed/produced amounts back through
 * {@code extract}/{@code insert}.
 *
 * <p>Substances are registered as a local fixture (the same way the reaction
 * engine tests do) so the test is headless: the real substance data usually
 * arrives through the Minecraft/Forge bootstrap.</p>
 */
class VesselSandboxRunnerTest
{
    private static final String HYDROGEN_ION = "hydrogen_ion";
    private static final String HYDROXIDE = "hydroxide";
    private static final String WATER = "water";
    private static final String CALCIUM_CARBONATE = "calcium_carbonate";
    private static final String CALCIUM_OXIDE = "calcium_oxide";
    private static final String CARBON_DIOXIDE = "carbon_dioxide";
    private static final String HYDROGEN = "hydrogen";
    private static final String OXYGEN = "oxygen";

    @BeforeAll
    static void registerFixtureSubstances()
    {
        register(HYDROGEN_ION, "H", 1.01);
        register(HYDROXIDE, "OH", 17.01);
        register(WATER, "H2O", 18.02);
        // gas-producing fixtures used by the electrolysis/capacity checks
        register(HYDROGEN, "H2", 2.016, SubstanceState.GAS, 1.0);
        register(OXYGEN, "O2", 32.0, SubstanceState.GAS, 1.0);
        register(CALCIUM_CARBONATE, "CaCO3", 100.09, SubstanceState.SOLID, 2.71);
        register(CALCIUM_OXIDE, "CaO", 56.08, SubstanceState.SOLID, 3.34);
        register(CARBON_DIOXIDE, "CO2", 44.01, SubstanceState.GAS, 1.0);
    }

    private static void register(String id, String formula, double molarMass)
    {
        register(id, formula, molarMass, SubstanceState.LIQUID, 1.0);
    }

    private static void register(String id, String formula, double molarMass,
                                 SubstanceState state, double density)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, state,
                0xFFFFFFFF, density, molarMass, -100.0, 200.0, Set.of()));
    }

    @Test
    void strongAcidBaseRunWritesWaterBackToTheContainer()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(500);
        assertEquals(0.0, container.insert(HYDROGEN_ION, 0.1008), 1e-12);
        assertEquals(0.0, container.insert(HYDROXIDE, 1.7007), 1e-12);

        VesselSandboxRunner.Result result = VesselSandboxRunner.run(container, 1);

        assertTrue(result.diagnostics().stream()
                        .noneMatch(diagnostic -> diagnostic.contains("no sandbox reaction matched")),
                "unexpected diagnostics: " + result.diagnostics());
        assertTrue(result.extentTotal() > 0.0, "extentTotal=" + result.extentTotal()
                + " diagnostics=" + result.diagnostics());
        assertTrue(result.consumedGrams().getOrDefault(HYDROGEN_ION, 0.0) > 0.0,
                "consumed=" + result.consumedGrams());
        assertTrue(result.consumedGrams().getOrDefault(HYDROXIDE, 0.0) > 0.0,
                "consumed=" + result.consumedGrams());
        assertTrue(result.producedGrams().getOrDefault(WATER, 0.0) > 0.0,
                "produced=" + result.producedGrams());

        assertTrue(container.getMass(WATER) > 0.0,
                "water was not written back, contents=" + container.getContents());
        assertTrue(container.getMass(HYDROGEN_ION) < 0.1008,
                "H+ was not consumed, contents=" + container.getContents());
        assertTrue(container.getMass(HYDROXIDE) < 1.7007,
                "OH- was not consumed, contents=" + container.getContents());
    }

    @Test
    void emptyContainerReturnsNoOutputAndADiagnostic()
    {
        VesselSandboxRunner.Result result = VesselSandboxRunner.run(new SimpleChemicalContainer(500), 1);

        assertEquals(0, result.steps());
        assertTrue(result.producedGrams().isEmpty(), "produced=" + result.producedGrams());
        assertTrue(result.consumedGrams().isEmpty(), "consumed=" + result.consumedGrams());
        assertEquals(0.0, result.extentTotal(), 0.0);
        assertTrue(result.diagnostics().stream()
                        .anyMatch(diagnostic -> diagnostic.contains("no convertible contents")),
                "diagnostics=" + result.diagnostics());
    }

    @Test
    void capacityOverflowDoesNotConsumeReactantsOrLoseMass()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(500);
        double carbonateGrams = 5.0;
        assertEquals(0.0, container.insert(CALCIUM_CARBONATE, carbonateGrams), 1e-12);

        // shrink the free volume to less than the gas volume of one calcination
        // step while still holding the initial carbonate
        container.setCapacity((int) Math.ceil(container.getTotalVolume()));
        double initialMass = container.getTotalMass();

        VesselSandboxRunner.Result result = VesselSandboxRunner.stepOnce(container);

        assertEquals(carbonateGrams, container.getMass(CALCIUM_CARBONATE), 1e-9,
                "a rejected step must not consume the carbonate, contents="
                        + container.getContents());
        assertEquals(initialMass, container.getTotalMass(), 1e-9,
                "a rejected step must not lose mass, contents=" + container.getContents());
        assertEquals(0.0, result.extentTotal(), 1e-12,
                "rejected step must not report an extent, diagnostics=" + result.diagnostics());
        assertTrue(result.producedGrams().isEmpty(), "produced=" + result.producedGrams());
        assertTrue(result.consumedGrams().isEmpty(), "consumed=" + result.consumedGrams());
        assertTrue(result.diagnostics().stream()
                        .anyMatch(diagnostic -> diagnostic.toLowerCase().contains("capacity")),
                "expected a capacity diagnostic, got " + result.diagnostics());
    }
}
