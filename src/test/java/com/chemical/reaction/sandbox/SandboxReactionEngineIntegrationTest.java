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
 * Headless integration test for the sandbox path that
 * {@code ReactionEngine.tick()} now calls when no authored reaction matches:
 * one {@link VesselSandboxRunner#stepOnce} call must convert H+/OH- and write
 * water back into the container, and a second call must be a harmless no-op.
 *
 * <p><b>Not covered here:</b> the {@code ReactionEngine.tick()} wiring itself
 * needs a {@code Host} with a live {@code Level} and a {@code BlockPos}, and
 * the global {@code ReactionRegistry} may already be populated by other test
 * classes; constructing that state headlessly would make this test depend on
 * suite order. The tick branch is compile-verified, and the test exercises the
 * exact {@code stepOnce} contract the branch calls.</p>
 */
class SandboxReactionEngineIntegrationTest
{
    private static final String HYDROGEN_ION = "hydrogen_ion";
    private static final String HYDROXIDE = "hydroxide";
    private static final String WATER = "water";
    private static final String HYDROGEN = "hydrogen";
    private static final String OXYGEN = "oxygen";

    @BeforeAll
    static void registerFixtureSubstances()
    {
        register(HYDROGEN_ION, "H", 1.01);
        register(HYDROXIDE, "OH", 17.01);
        register(WATER, "H2O", 18.02);
        register(HYDROGEN, "H2", 2.02);
        register(OXYGEN, "O2", 32.0);
    }

    private static void register(String id, String formula, double molarMass)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.LIQUID,
                0xFFFFFFFF, 1.0, molarMass, -100.0, 200.0, Set.of()));
    }

    @Test
    void stepOnceTwiceConvertsAcidBaseAndWritesWater()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(500);
        assertEquals(0.0, container.insert(HYDROGEN_ION, 0.1008), 1e-12);
        assertEquals(0.0, container.insert(HYDROXIDE, 1.7007), 1e-12);
        double initialMass = container.getTotalMass();

        VesselSandboxRunner.Result first = VesselSandboxRunner.stepOnce(container);

        assertEquals(1, first.steps());
        assertTrue(first.extentTotal() > 0.0, "extentTotal=" + first.extentTotal());
        assertTrue(first.producedGrams().getOrDefault(WATER, 0.0) > 0.0,
                "produced=" + first.producedGrams());
        assertEquals(0.0, container.getMass(HYDROGEN_ION), 1e-12,
                "H+ must be consumed, contents=" + container.getContents());
        assertTrue(container.getMass(HYDROXIDE) < 1.7007,
                "OH- must be consumed, contents=" + container.getContents());
        double waterAfterFirst = container.getMass(WATER);
        assertTrue(waterAfterFirst > 1.0, "water was not written back, contents="
                + container.getContents());
        assertEquals(initialMass, container.getTotalMass(), 1e-9,
                "sandbox must conserve mass");

        VesselSandboxRunner.Result second = VesselSandboxRunner.stepOnce(container);

        assertEquals(1, second.steps());
        // All eleven seed templates are now parameterised, so the remaining water
        // is slowly electrolysed instead of being a second no-op.
        assertTrue(second.extentTotal() > 0.0,
                "expected the water-electrolysis family, extent=" + second.extentTotal());
        assertTrue(container.getMass(HYDROGEN) > 0.0,
                "hydrogen was not written back, contents=" + container.getContents());
        assertTrue(container.getMass(WATER) < waterAfterFirst,
                "water must be consumed by electrolysis, contents=" + container.getContents());
        assertEquals(initialMass, container.getTotalMass(), 1e-9,
                "sandbox must conserve mass across both steps");
    }
}
