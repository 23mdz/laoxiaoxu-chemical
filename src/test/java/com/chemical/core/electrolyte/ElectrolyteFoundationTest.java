package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ElectrolyteFoundationTest
{
    private static final SpeciesId H = new SpeciesId("hydrogen_ion");
    private static final SpeciesId OH = new SpeciesId("hydroxide");
    private static final SpeciesId CL = new SpeciesId("chloride");
    private static final SpeciesId ACETATE = new SpeciesId("acetate");
    private static final SpeciesId ACETIC = new SpeciesId("acetic_acid");

    private static IonicCatalog catalog()
    {
        return new IonicCatalog.MapIonicCatalog(List.of(
                descriptor(H, "H", "H+", 1, IonicDescriptor.Kind.CATION),
                descriptor(OH, "OH", "OH-", -1, IonicDescriptor.Kind.ANION),
                descriptor(CL, "Cl", "Cl-", -1, IonicDescriptor.Kind.ANION),
                descriptor(ACETATE, "C2H3O2", "CH3COO-", -1, IonicDescriptor.Kind.ANION)));
    }

    private static IonicDescriptor descriptor(SpeciesId id, String formula, String display,
                                              int charge, IonicDescriptor.Kind kind)
    {
        return new IonicDescriptor(id, formula, display, charge, kind, true,
                Map.of("H", 1), "test fixture", 273.15, 323.15, "unit test");
    }

    private static ElectrolyteSolution solution(Map<SpeciesId, Double> moles,
                                                ActivityModel model)
    {
        return new ElectrolyteSolution(catalog(), moles, 1.0, 298.15, 101325.0, model);
    }

    @Test
    void idealStrongAcidHasUnitPH()
    {
        Map<SpeciesId, Double> moles = new LinkedHashMap<>();
        moles.put(H, 0.100);
        moles.put(CL, 0.100);
        ElectrolyteSolution solution = solution(moles, ActivityModels.ideal());

        assertEquals(1.000, solution.pH().orElseThrow(), 0.02);
        assertEquals(0.0, solution.totalChargeEq(), 1e-12);
        assertEquals(0.0, solution.electroneutralityResidual(), 1e-12);
    }

    @Test
    void daviesChangesStrongAcidPH()
    {
        Map<SpeciesId, Double> moles = new LinkedHashMap<>();
        moles.put(H, 0.100);
        moles.put(CL, 0.100);
        ElectrolyteSolution solution = solution(moles, ActivityModels.davies());

        double pH = solution.pH().orElseThrow();
        assertTrue(pH > 1.05 && pH < 1.20, "Davies pH " + pH);
        assertEquals(0.0, solution.electroneutralityResidual(), 1e-12);
    }

    @Test
    void idealAceticAcidHasExpectedPH()
    {
        Map<SpeciesId, Double> moles = new LinkedHashMap<>();
        moles.put(ACETIC, 0.100);
        ElectrolyteSolution solution = solution(moles, ActivityModels.ideal());

        AcidBaseSolver.Equilibrium equilibrium = new AcidBaseSolver.Equilibrium(
                ACETIC, List.of(new AcidBaseSolver.Step(ACETATE, 4.756, -0.4, 298.15)), false);
        AcidBaseSolver.Result result = AcidBaseSolver.solve(solution, List.of(equilibrium));

        assertEquals(AcidBaseSolver.Status.CONVERGED, result.status(), result.diagnostics().toString());
        assertEquals(2.878, result.pH(), 0.02);
        assertEquals(result.freeMolality().get(H), result.freeMolality().get(ACETATE), 1e-9);
        assertEquals(0.100, result.freeMolality().get(ACETIC) + result.freeMolality().get(ACETATE), 1e-9);
        assertTrue(result.electroneutralityResidual() <= 1e-6);
    }

    @Test
    void ionicDescriptorIsTheChargeAuthority()
    {
        IonicDescriptor descriptor = descriptor(H, "H", "H+", 1, IonicDescriptor.Kind.CATION);
        assertEquals(1, descriptor.formalCharge());
        assertEquals(1, catalog().formalCharge(H).orElseThrow());
        assertFalse(catalog().formalCharge(ACETIC).isPresent());
    }

    @Test
    void ionicDescriptorRejectsInconsistentKind()
    {
        assertThrows(IllegalArgumentException.class,
                () -> descriptor(H, "H", "H+", -1, IonicDescriptor.Kind.CATION));
        assertThrows(IllegalArgumentException.class,
                () -> descriptor(ACETIC, "C2H4O2", "CH3COOH", 0, IonicDescriptor.Kind.ANION));
    }

    @Test
    void activityModelReportsRange()
    {
        ActivityModel.Result high = ActivityModels.davies().log10Gamma(H, 1, 0.8, 298.15);
        assertEquals(ActivityModel.Status.MODEL_RANGE, high.status());
        assertEquals(ActivityModel.Status.UNSUPPORTED,
                ActivityModels.ideal().waterActivity(solution(Map.of(H, 0.1), ActivityModels.ideal())).status());
    }
}
