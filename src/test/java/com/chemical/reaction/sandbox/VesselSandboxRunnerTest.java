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

    @BeforeAll
    static void registerFixtureSubstances()
    {
        register(HYDROGEN_ION, "H", 1.01);
        register(HYDROXIDE, "OH", 17.01);
        register(WATER, "H2O", 18.02);
    }

    private static void register(String id, String formula, double molarMass)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.LIQUID,
                0xFFFFFFFF, 1.0, molarMass, -100.0, 200.0, Set.of()));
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
        assertTrue(result.extentTotal() > 0.0, "extentTotal=" + result.extentTotal());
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
}
