package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MassActionKineticsTest
{
    private static final SpeciesId A = new SpeciesId("test_a");
    private static final SpeciesId B = new SpeciesId("test_b");

    private static ReactionInstance reaction()
    {
        return new ReactionInstance("test_isomerisation", TemplateFamily.ACID_BASE,
                Map.of(A, 1.0), Map.of(B, 1.0), Map.of("a", A));
    }

    private static MassActionKinetics.Parameters params(double k, double keq, double ea)
    {
        return new MassActionKinetics.Parameters(k, ea, keq,
                Map.of(A, 1), Map.of(B, 1), -10.0);
    }

    private static SandboxState run(double keq, double k, double ea, double temperatureK)
    {
        SandboxState state = new SandboxState(Map.of(A, 1.0), 1.0, temperatureK);
        for (int i = 0; i < 400; i++)
            state = MassActionKinetics.step(reaction(), state, params(k, keq, ea), 0.1).nextState();
        return state;
    }

    @Test
    void reversibleMassActionReachesKeq()
    {
        SandboxState state = run(4.0, 0.2, 0.0, 298.15);
        double b = state.moles().getOrDefault(B, 0.0);
        double a = state.moles().getOrDefault(A, 0.0);
        assertEquals(0.8, b, 0.03);
        assertEquals(0.2, a, 0.03);
        assertEquals(1.0, a + b, 1e-9);
    }

    @Test
    void differentKeqGivesDifferentProductSplit()
    {
        SandboxState state = run(1.0, 0.2, 0.0, 298.15);
        assertEquals(0.5, state.moles().getOrDefault(B, 0.0), 0.03);
        assertEquals(1.0, state.moles().getOrDefault(A, 0.0)
                + state.moles().getOrDefault(B, 0.0), 1e-9);
    }

    @Test
    void activationEnergySlowsApproach()
    {
        SandboxState hot = run(4.0, 0.2, 50000.0, 400.0);
        SandboxState cold = run(4.0, 0.2, 50000.0, 300.0);
        double hotB = hot.moles().getOrDefault(B, 0.0);
        double coldB = cold.moles().getOrDefault(B, 0.0);
        assertTrue(hotB > coldB, "hot=" + hotB + " cold=" + coldB);
        assertTrue(hotB <= 0.81 && coldB >= 0.0);
    }

    @Test
    void stepReportsMassConservedAndHeat()
    {
        SandboxState state = new SandboxState(Map.of(A, 1.0), 1.0, 298.15);
        SandboxReactionResult result = MassActionKinetics.step(reaction(), state,
                params(0.2, 4.0, 0.0), 0.1);
        double consumed = result.consumedMol().getOrDefault(A, 0.0);
        double produced = result.producedMol().getOrDefault(B, 0.0);
        assertEquals(consumed, produced, 1e-12);
        assertEquals(1.0 - consumed, result.nextState().moles().getOrDefault(A, 0.0), 1e-12);
        assertTrue(result.heatPowerW() > 0.0);
        assertEquals(SandboxReactionResult.Status.CONVERGED, result.status());
    }

    @Test
    void reverseReactionIsLimitedByAvailableProduct()
    {
        ReactionInstance reaction = new ReactionInstance("test_reverse", TemplateFamily.ACID_BASE,
                Map.of(A, 1.0), Map.of(B, 2.0), Map.of("a", A));
        SandboxState state = new SandboxState(Map.of(B, 1.0), 1.0, 298.15);
        SandboxReactionResult result = MassActionKinetics.step(reaction, state,
                params(0.2, 0.001, 0.0), 10.0);
        assertEquals(SandboxReactionResult.Status.BOUNDARY, result.status());
        assertEquals(0.0, result.nextState().moles().getOrDefault(B, 0.0), 1e-12);
    }
}
