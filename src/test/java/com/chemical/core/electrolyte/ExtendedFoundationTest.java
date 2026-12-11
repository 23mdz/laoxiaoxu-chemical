package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Extended checks for the first-version electrolyte foundation. The catalog is
 * a local fixture on purpose: these tests must stay runnable when the data
 * loader is absent. Only this test file is owned by the task; the production
 * electrolyte classes are not modified.
 */
class ExtendedFoundationTest
{
    private static final SpeciesId H = new SpeciesId("hydrogen_ion");
    private static final SpeciesId OH = new SpeciesId("hydroxide");
    private static final SpeciesId NA = new SpeciesId("sodium");
    private static final SpeciesId CL = new SpeciesId("chloride");
    private static final SpeciesId ACETATE = new SpeciesId("acetate");
    private static final SpeciesId ACETIC = new SpeciesId("acetic_acid");

    private static final double TEMPERATURE_K = 298.15;
    private static final double PRESSURE_PA = 101325.0;

    private static IonicCatalog catalog()
    {
        return new IonicCatalog.MapIonicCatalog(List.of(
                descriptor(H, "H", "H+", 1, IonicDescriptor.Kind.CATION),
                descriptor(OH, "OH", "OH-", -1, IonicDescriptor.Kind.ANION),
                descriptor(NA, "Na", "Na+", 1, IonicDescriptor.Kind.CATION),
                descriptor(CL, "Cl", "Cl-", -1, IonicDescriptor.Kind.ANION),
                descriptor(ACETATE, "C2H3O2", "CH3COO-", -1, IonicDescriptor.Kind.ANION),
                descriptor(ACETIC, "C2H4O2", "CH3COOH", 0, IonicDescriptor.Kind.NEUTRAL)));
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
        return new ElectrolyteSolution(catalog(), moles, 1.0, TEMPERATURE_K,
                PRESSURE_PA, model);
    }

    private static Map<SpeciesId, Double> moles(SpeciesId species, double amount)
    {
        Map<SpeciesId, Double> map = new LinkedHashMap<>();
        map.put(species, amount);
        return map;
    }

    private static Map<SpeciesId, Double> moles(SpeciesId first, double firstAmount,
                                                SpeciesId second, double secondAmount)
    {
        Map<SpeciesId, Double> map = moles(first, firstAmount);
        map.put(second, secondAmount);
        return map;
    }

    @Test
    void idealModelGivesUnitActivityCoefficient()
    {
        ElectrolyteSolution neutral = solution(moles(ACETIC, 0.1), ActivityModels.ideal());

        assertEquals(0.0, neutral.ionicStrengthMolPerKg(), 1e-12);
        assertEquals(1.0, neutral.activityCoefficient(ACETIC).orElseThrow(), 1e-12);
        assertEquals(1.0, neutral.activityCoefficient(H).orElseThrow(), 1e-12);

        ActivityModel.Result result = ActivityModels.ideal().log10Gamma(H, 1, 0.5, TEMPERATURE_K);
        assertEquals(ActivityModel.Status.OK, result.status());
        assertEquals(0.0, result.log10Gamma(), 1e-12);
    }

    @Test
    void sodiumChlorideSolutionHasExpectedIonicStrength()
    {
        ElectrolyteSolution solution = solution(moles(NA, 0.1, CL, 0.1), ActivityModels.ideal());

        assertEquals(0.1, solution.molality(NA), 1e-12);
        assertEquals(0.1, solution.molality(CL), 1e-12);
        assertEquals(0.1, solution.ionicStrengthMolPerKg(), 1e-12);
        assertEquals(0.0, solution.totalChargeEq(), 1e-12);
        assertEquals(0.0, solution.electroneutralityResidual(), 1e-12);
    }

    @Test
    void chargeAndElectroneutralityResidualAreConsistent()
    {
        ElectrolyteSolution balanced = solution(moles(NA, 0.10, CL, 0.10), ActivityModels.ideal());
        assertEquals(1, balanced.chargeOf(NA));
        assertEquals(-1, balanced.chargeOf(CL));
        assertEquals(0, balanced.chargeOf(ACETIC));
        assertEquals(0.0, balanced.totalChargeEq(), 1e-12);
        assertEquals(0.0, balanced.electroneutralityResidual(), 1e-12);

        ElectrolyteSolution unbalanced = solution(moles(NA, 0.10, CL, 0.05), ActivityModels.ideal());
        assertEquals(0.05, unbalanced.totalChargeEq(), 1e-12);
        assertEquals(0.05 / 0.15, unbalanced.electroneutralityResidual(), 1e-12);
    }

    @Test
    void daviesLogGammaMatchesNumericValue()
    {
        ActivityModel.Result result = ActivityModels.davies().log10Gamma(H, 1, 0.1, TEMPERATURE_K);
        double expected = -0.509
                * (Math.sqrt(0.1) / (1.0 + Math.sqrt(0.1)) - 0.2 * 0.1);

        assertEquals(ActivityModel.Status.OK, result.status());
        assertEquals(-0.112, result.log10Gamma(), 0.01);
        assertEquals(expected, result.log10Gamma(), 1e-12);
        assertEquals(result.log10Gamma(),
                ActivityModels.davies().log10Gamma(CL, -1, 0.1, TEMPERATURE_K).log10Gamma(),
                1e-12);
    }

    @Test
    void daviesReportsModelRangeAboveHalfMolal()
    {
        ActivityModel.Result result = ActivityModels.davies().log10Gamma(H, 1, 0.8, TEMPERATURE_K);
        assertEquals(ActivityModel.Status.MODEL_RANGE, result.status());
        assertEquals(0.0, result.log10Gamma(), 0.0);

        ElectrolyteSolution concentrated = solution(moles(NA, 0.8, CL, 0.8), ActivityModels.davies());
        assertTrue(concentrated.ionicStrengthMolPerKg() > 0.5);
        assertTrue(concentrated.activityCoefficient(NA).isEmpty());
    }

    @Test
    void waterActivityIsExplicitlyUnsupported()
    {
        ElectrolyteSolution solution = solution(moles(NA, 0.1, CL, 0.1), ActivityModels.ideal());

        ActivityModel.WaterActivity ideal = ActivityModels.ideal().waterActivity(solution);
        assertEquals(ActivityModel.Status.UNSUPPORTED, ideal.status());
        assertTrue(Double.isNaN(ideal.activity()));

        ActivityModel.WaterActivity davies = ActivityModels.davies().waterActivity(solution);
        assertEquals(ActivityModel.Status.UNSUPPORTED, davies.status());
        assertTrue(Double.isNaN(davies.activity()));
    }

    @Test
    void diluteAceticAcidHasExpectedPH()
    {
        ElectrolyteSolution solution = solution(moles(ACETIC, 0.01), ActivityModels.ideal());
        AcidBaseSolver.Equilibrium equilibrium = new AcidBaseSolver.Equilibrium(
                ACETIC,
                List.of(new AcidBaseSolver.Step(ACETATE, 4.756, -0.4, TEMPERATURE_K)),
                false);

        AcidBaseSolver.Result result = AcidBaseSolver.solve(solution, List.of(equilibrium));

        assertEquals(AcidBaseSolver.Status.CONVERGED, result.status(),
                result.diagnostics().toString());
        assertEquals(3.38, result.pH(), 0.05);
        assertTrue(result.electroneutralityResidual() <= 1e-6);
        assertEquals(result.freeMolality().get(H), result.freeMolality().get(ACETATE), 1e-9);
    }

    @Test
    void strongAcidHasExpectedPH()
    {
        ElectrolyteSolution solution = solution(moles(H, 0.01, CL, 0.01), ActivityModels.ideal());

        assertEquals(2.0, solution.pH().orElseThrow(), 1e-9);
        assertEquals(0.0, solution.electroneutralityResidual(), 1e-12);
    }

    @Test
    void emptySolutionHasNoPH()
    {
        ElectrolyteSolution empty = solution(Map.of(), ActivityModels.ideal());

        assertTrue(empty.pH().isEmpty());
        assertTrue(empty.hydrogenActivity().isEmpty());
        assertEquals(0.0, empty.totalChargeEq(), 0.0);
        assertEquals(0.0, empty.ionicStrengthMolPerKg(), 0.0);
    }

    @Test
    void negativeAmountsOrSolventAreRejected()
    {
        assertThrows(IllegalArgumentException.class,
                () -> new ElectrolyteSolution(catalog(), moles(H, -0.1), 1.0,
                        TEMPERATURE_K, PRESSURE_PA, ActivityModels.ideal()));
        assertThrows(IllegalArgumentException.class,
                () -> new ElectrolyteSolution(catalog(), moles(H, 0.1), -1.0,
                        TEMPERATURE_K, PRESSURE_PA, ActivityModels.ideal()));
        assertThrows(IllegalArgumentException.class,
                () -> new ElectrolyteSolution(catalog(), moles(H, 0.1), 0.0,
                        TEMPERATURE_K, PRESSURE_PA, ActivityModels.ideal()));
    }
}
