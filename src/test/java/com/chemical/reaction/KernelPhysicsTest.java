package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.debug.StubHost;
import com.chemical.sim.ChemSolver;
import com.chemical.sim.Derivatives;
import com.chemical.sim.RateModel;
import com.chemical.sim.ReactionNetwork;
import com.chemical.sim.ReactionSpec;
import com.chemical.sim.Rk4Solver;
import com.chemical.sim.SimState;
import com.chemical.sim.SimulationInput;
import com.chemical.sim.Species;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kernel physics of the P2 wave: catalyst deactivation (optional JSON fields
 * {@code deactivation_rate_per_s} / {@code deactivation_energy_kj_per_mol} /
 * {@code rate_order}) and gas/pressure coupling
 * ({@code a_i = x_i P_total / P0}, {@code P_total = boost + sum_gas n R T / V}).
 *
 * <p>Pure kernel: no Minecraft classes are touched, so this runs as a plain
 * JUnit test.</p>
 */
class KernelPhysicsTest
{
    private static final double R = RateModel.GAS_CONSTANT;
    private static final double P0 = RateModel.STANDARD_PRESSURE_KPA;
    private static final double CP = 100.0;

    private static Species liquid(String id)
    {
        return new Species(id, 1.0, CP);
    }

    private static Species gas(String id)
    {
        return new Species(id, 1.0, CP, true);
    }

    private static ChemSolver solver(ReactionNetwork network)
    {
        return new ChemSolver(network, new Rk4Solver(network.speciesCount(), network.reactionCount()));
    }

    // --------------------------------------------------------------------- a) --

    /**
     * First-order deactivation: with k_d = 0.01 /s the catalyst charge (and so
     * its rate-law activity) must be at 50 % after ln2 / k_d seconds.
     */
    @Test
    void firstOrderDeactivationHalvesActivityAfterOneHalfLife()
    {
        ReactionNetwork network = new ReactionNetwork(
                List.of(liquid("A"), liquid("B"), liquid("catalyst")),
                List.of(new ReactionSpec("catalysed",
                        Map.of("A", 1.0), Map.of("B", 1.0), Map.of("A", 1.0),
                        1.0, 0.0, 0.0,
                        Map.of("catalyst", 1.0),
                        Map.of("catalyst", new double[]{0.01, 0.0}))));
        assertTrue(network.decays(2), "the catalyst must be a decaying species");

        ChemSolver solver = solver(network);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setMoles(2, 1.0);
        state.setTemperatureK(353.15);
        SimulationInput input = solver.newInput();
        input.setAmbientTemperatureK(353.15);

        double halfLifeSeconds = Math.log(2.0) / 0.01;
        int steps = (int) Math.round(halfLifeSeconds / 0.5);
        for (int i = 0; i < steps; i++) solver.step(state, input, 0.5);

        double activity = state.moles(2) / 1.0;
        System.out.println("[KernelPhysicsTest] deactivation: t=" + halfLifeSeconds
                + " s, activity=" + activity + " (expected 0.5)");
        assertEquals(0.5, activity, 1.0e-3, "first-order deactivation half-life");
        assertTrue(state.moles(0) < 1.0 && state.moles(1) > 0.0,
                "the catalysed reaction must still run while the catalyst decays");
        assertTrue(Double.isFinite(state.moles(0)) && Double.isFinite(state.moles(1))
                        && Double.isFinite(state.moles(2)) && Double.isFinite(state.temperatureK()),
                "deactivation must keep every state finite");
    }

    // --------------------------------------------------------------------- b) --

    /**
     * The catalysed rate is linear in the catalyst activity (concentration
     * here) while the catalyst itself is not consumed by the stoichiometry.
     */
    @Test
    void catalyticRateIsLinearInCatalystActivity()
    {
        ReactionNetwork network = new ReactionNetwork(
                List.of(liquid("A"), liquid("B"), liquid("catalyst")),
                List.of(new ReactionSpec("catalysed",
                        Map.of("A", 1.0), Map.of("B", 1.0), Map.of("A", 1.0),
                        1.0, 0.0, 0.0,
                        Map.of("catalyst", 1.0), Map.of())));
        double[] moles = {1.0, 0.0, 1.0};
        double[] dMoles = new double[3];
        SimulationInput input = new SimulationInput(network.speciesCount());
        Derivatives derivative = new Derivatives(network.speciesCount(), network.reactionCount());

        double full = rateAt(network, derivative, moles, dMoles, input, 1.0);
        double half = rateAt(network, derivative, moles, dMoles, input, 0.5);
        double quarter = rateAt(network, derivative, moles, dMoles, input, 0.25);

        System.out.println("[KernelPhysicsTest] catalytic rate: cat=1.0 -> " + full
                + ", cat=0.5 -> " + half + ", cat=0.25 -> " + quarter);
        assertEquals(0.5, half / full, 1.0e-9, "rate halves with half the catalyst");
        assertEquals(0.25, quarter / full, 1.0e-9, "rate quarters with a quarter catalyst");

        // catalyst is a rate-law species only: its mole balance is untouched
        moles[2] = 1.0;
        derivative.evaluate(network, moles, 298.15, 1.0, input, dMoles);
        assertEquals(0.0, dMoles[2], 0.0, "catalyst must not be consumed by the step");
        assertEquals(-full, dMoles[0], 1.0e-12, "A is consumed at the reaction rate");
        assertEquals(full, dMoles[1], 1.0e-12, "B is produced at the reaction rate");
    }

    private static double rateAt(ReactionNetwork network, Derivatives derivative, double[] moles,
                                 double[] dMoles, SimulationInput input, double catalystMoles)
    {
        moles[2] = catalystMoles;
        derivative.evaluate(network, moles, 298.15, 1.0, input, dMoles);
        return derivative.rates()[0];
    }

    // --------------------------------------------------------------------- c) --

    /**
     * Le Chatelier: a gas reaction with dNu = -2 shifts further to products as
     * the external pressure rises, dNu = +1 shifts back to reactants.
     */
    @Test
    void pressureShiftsGasEquilibriumMonotonically()
    {
        // dNu = -2:  3 A(g) <-> B(g)
        ReactionNetwork contraction = new ReactionNetwork(
                List.of(gas("A"), gas("B")),
                List.of(new ReactionSpec("association",
                                Map.of("A", 3.0), Map.of("B", 1.0), Map.of("A", 3.0),
                                0.002, 0.0, 0.0),
                        new ReactionSpec("dissociation",
                                Map.of("B", 1.0), Map.of("A", 3.0), Map.of("B", 1.0),
                                0.002 / 0.88, 0.0, 0.0)));
        // dNu = +1:  A(g) <-> 2 B(g)
        ReactionNetwork expansion = new ReactionNetwork(
                List.of(gas("A"), gas("B")),
                List.of(new ReactionSpec("cracking",
                                Map.of("A", 1.0), Map.of("B", 2.0), Map.of("A", 1.0),
                                0.002, 0.0, 0.0),
                        new ReactionSpec("recombination",
                                Map.of("B", 2.0), Map.of("A", 1.0), Map.of("B", 2.0),
                                0.002 / 0.422, 0.0, 0.0)));

        double[] boosts = {0.0, 100.0, 300.0};
        double[] contractionConversion = new double[boosts.length];
        double[] expansionConversion = new double[boosts.length];
        for (int i = 0; i < boosts.length; i++)
        {
            // 3 A -> B: conversion of A = 3 * extent / 3 * nA0 = n_B / (3 nA0 / 3)
            double b = equilibriumMoles(contraction, 0, 0.03, 1, boosts[i], 600.0);
            contractionConversion[i] = b / (0.03 / 3.0);
            // A -> 2 B: conversion of A = extent / nA0 = (n_B / 2) / nA0
            double b2 = equilibriumMoles(expansion, 0, 0.02, 1, boosts[i], 600.0);
            expansionConversion[i] = (b2 / 2.0) / 0.02;
        }

        System.out.println("[KernelPhysicsTest] conversion dNu=-2 at 0/100/300 kPa: "
                + contractionConversion[0] + " / " + contractionConversion[1] + " / "
                + contractionConversion[2]);
        System.out.println("[KernelPhysicsTest] conversion dNu=+1 at 0/100/300 kPa: "
                + expansionConversion[0] + " / " + expansionConversion[1] + " / "
                + expansionConversion[2]);

        for (int i = 0; i < boosts.length; i++)
        {
            assertTrue(contractionConversion[i] > 0.10 && contractionConversion[i] < 0.95,
                    "dNu=-2 equilibrium must be an interior point at " + boosts[i] + " kPa: "
                            + contractionConversion[i]);
            assertTrue(expansionConversion[i] > 0.05 && expansionConversion[i] < 0.95,
                    "dNu=+1 equilibrium must be an interior point at " + boosts[i] + " kPa: "
                            + expansionConversion[i]);
        }
        assertTrue(contractionConversion[1] > contractionConversion[0] + 0.02
                        && contractionConversion[2] > contractionConversion[1] + 0.02,
                "dNu=-2 conversion must rise monotonically with pressure");
        assertTrue(expansionConversion[1] < expansionConversion[0] - 0.02
                        && expansionConversion[2] < expansionConversion[1] - 0.02,
                "dNu=+1 conversion must fall monotonically with pressure");
    }

    /**
     * Integrates one gas reaction to equilibrium at a fixed external pressure
     * boost and returns the equilibrium amount of {@code productIndex}.
     *
     * @param initialIndex species charged with {@code initialMoles}
     * @param productIndex species whose equilibrium moles are returned
     */
    private static double equilibriumMoles(ReactionNetwork network, int initialIndex,
                                           double initialMoles, int productIndex,
                                           double pressureBoostKpa, double seconds)
    {
        ChemSolver solver = solver(network);
        SimState state = solver.newState(1.0);
        state.setMoles(initialIndex, initialMoles);
        state.setTemperatureK(500.0);
        SimulationInput input = solver.newInput();
        input.setAmbientTemperatureK(500.0);
        input.setHeatLossWPerK(0.0);
        input.setPressureBoostKpa(pressureBoostKpa);
        double dt = 0.5;
        int steps = (int) Math.round(seconds / dt);
        for (int i = 0; i < steps; i++) solver.step(state, input, dt);
        return state.moles(productIndex);
    }

    // --------------------------------------------------------------------- d) --

    /**
     * Coupled worst case (decaying catalyst + gas pressure + exotherm) must
     * never produce NaN / Inf / negative amounts, and the pressure used by the
     * RHS must be finite and include the boost.
     */
    @Test
    void coupledDeactivationPressureAndExothermStayNumericallySafe()
    {
        ReactionNetwork network = new ReactionNetwork(
                List.of(gas("A"), gas("B"), liquid("catalyst")),
                List.of(new ReactionSpec("exothermic",
                        Map.of("A", 1.0), Map.of("B", 1.0), Map.of("A", 1.0),
                        0.05, 0.0, -200_000.0,
                        Map.of("catalyst", 1.0),
                        Map.of("catalyst", new double[]{0.5, 0.0}))));

        ChemSolver solver = solver(network);
        SimState state = solver.newState(0.05);
        state.setMoles(0, 0.02);
        state.setMoles(2, 1.0);
        state.setTemperatureK(500.0);
        SimulationInput input = solver.newInput();
        input.setAmbientTemperatureK(500.0);
        input.setPressureBoostKpa(250.0);

        for (int i = 0; i < 200; i++) solver.step(state, input, 0.5);

        System.out.println("[KernelPhysicsTest] coupled run: moles="
                + java.util.Arrays.toString(state.molesArray())
                + ", T=" + state.temperatureK() + " K");
        for (int i = 0; i < state.size(); i++)
        {
            assertTrue(Double.isFinite(state.moles(i)) && state.moles(i) >= 0.0,
                    "amount " + i + " must stay finite and non-negative: " + state.moles(i));
        }
        assertTrue(Double.isFinite(state.temperatureK())
                        && state.temperatureK() >= 0.0 && state.temperatureK() <= 1500.0,
                "temperature must stay finite and inside the simulated range: " + state.temperatureK());
        for (double rate : solver.lastRates())
            assertTrue(Double.isFinite(rate), "rate must be finite: " + rate);
        assertTrue(state.moles(2) < 1.0, "the catalyst must have deactivated");

        Derivatives derivative = new Derivatives(network.speciesCount(), network.reactionCount());
        double[] dMoles = new double[network.speciesCount()];
        derivative.evaluate(network, state.molesArray(), state.temperatureK(), state.volumeL(), input, dMoles);
        assertTrue(Double.isFinite(derivative.pressureTotalKpa())
                        && derivative.pressureTotalKpa() >= 250.0,
                "total pressure must be finite and include the boost: " + derivative.pressureTotalKpa());
        for (double rate : derivative.rates())
            assertTrue(Double.isFinite(rate), "derivative rate must be finite: " + rate);
        for (double value : dMoles)
            assertTrue(Double.isFinite(value), "derivative amount must be finite: " + value);
    }

    // -------------------------------------------------------------------- ext) --

    /**
     * JSON wiring: the registry must accept the optional per-catalyst fields and
     * fall back to the documented defaults when they are absent (this is the
     * only place the data-pack contract is exercised without a Forge server).
     */
    @Test
    void registryParsesOptionalCatalystDeactivationFields()
    {
        registerTestSubstances();
        String json = """
                {
                  "id": "kernel_test_reaction",
                  "inputs": [{"id": "ethanol", "grams": 46.0},
                             {"id": "acetic_acid", "grams": 60.0}],
                  "catalysts": [
                    {"id": "sulfuric_acid", "grams": 1.0, "min_purity": 0.9},
                    {"id": "platinum", "grams": 0.5, "rate_order": 2,
                     "deactivation_rate_per_s": 0.02, "deactivation_energy_kj_per_mol": 55.0}
                  ],
                  "outputs": [{"id": "ethyl_acetate", "grams": 88.0},
                              {"id": "water", "grams": 18.0}],
                  "enthalpy_kj_per_mol": -5.0,
                  "kinetics": {"solver": "ode", "rate_constant_per_s": 0.01,
                    "activation_energy_kj_per_mol": 50.0}
                }
                """;
        Reaction reaction = ReactionRegistry.parse(
                com.google.gson.JsonParser.parseString(json).getAsJsonObject());

        assertEquals(2, reaction.catalystSpecs().size(), "both catalyst entries parsed");
        Reaction.Catalyst legacy = reaction.catalystSpec("sulfuric_acid");
        Reaction.Catalyst configured = reaction.catalystSpec("platinum");
        assertEquals(Reaction.Catalyst.DEFAULT_DEACTIVATION_RATE_PER_S,
                legacy.deactivationRatePerS(), 0.0, "default deactivation rate");
        assertEquals(Reaction.Catalyst.DEFAULT_DEACTIVATION_EA_KJ,
                legacy.deactivationEaKj(), 0.0, "default deactivation energy");
        assertEquals(Reaction.Catalyst.DEFAULT_RATE_ORDER, legacy.rateOrder(),
                "default rate order");
        assertEquals(0.02, configured.deactivationRatePerS(), 1.0e-15, "explicit deactivation rate");
        assertEquals(55.0, configured.deactivationEaKj(), 1.0e-15, "explicit deactivation energy");
        assertEquals(2, configured.rateOrder(), "explicit rate order");
        assertEquals(2, reaction.catalysts().size(), "legacy Amount list stays aligned");
        assertTrue(Math.abs(legacy.grams() - 1.0) < 1e-12);
    }

    /** Gas rates use the dimensionless activity, liquids keep the concentration law. */
    @Test
    void gasActivityIsDimensionlessAndLiquidPathUnchanged()
    {
        ReactionNetwork network = new ReactionNetwork(
                List.of(gas("A"), gas("B"), liquid("C")),
                List.of(new ReactionSpec("gas",
                        Map.of("A", 1.0), Map.of("B", 1.0), Map.of("A", 1.0),
                        0.01, 0.0, 0.0)));
        assertTrue(network.hasGas());
        assertTrue(network.gas(0) && network.gas(1) && !network.gas(2));

        double[] moles = {1.0, 0.0, 3.0};
        double[] dMoles = new double[3];
        SimulationInput input = new SimulationInput(3);
        Derivatives derivative = new Derivatives(3, 1);
        derivative.evaluate(network, moles, 298.15, 5.0, input, dMoles);

        // 1 mol in 5 L = ~495.7 kPa of pure gas -> activity = P/P0 ~ 4.89,
        // not the 0.2 mol/L concentration of the old kernel
        double expectedPressure = 1.0 * R * 298.15 / 5.0;
        double expectedActivity = expectedPressure / P0;
        double expectedRate = 0.01 * expectedActivity;
        System.out.println("[KernelPhysicsTest] gas activity: P=" + derivative.pressureTotalKpa()
                + " kPa, rate=" + derivative.rates()[0] + " (expected " + expectedRate + ")");
        assertEquals(expectedPressure, derivative.pressureTotalKpa(), 1.0e-9);
        assertEquals(expectedRate, derivative.rates()[0], 1.0e-12);
        assertTrue(derivative.rates()[0] > 0.01 * (1.0 / 5.0),
                "activity rate must not equal the old concentration rate");
    }

    // ============================================================ P2-B2 fixes ==

    /**
     * Defect 1: a stiff candidate accepted at the minimum step used to be
     * clamped at zero moles, which created mass (A+B -> C kept the full product
     * while the reactants only contributed what was available). The step is now
     * scaled as a whole, so the mass balance stays exact.
     */
    @Test
    void stiffCandidateStepConservesMassAndStaysNonNegative()
    {
        ReactionNetwork network = new ReactionNetwork(
                List.of(new Species("A", 1.0, CP), new Species("B", 1.0, CP),
                        new Species("C", 2.0, CP)),
                List.of(new ReactionSpec("burst",
                        Map.of("A", 1.0, "B", 1.0), Map.of("C", 1.0),
                        Map.of("A", 1.0, "B", 1.0), 1.0e5, 0.0, -1.0e6)));

        ChemSolver solver = solver(network);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setMoles(1, 1.0);
        state.setTemperatureK(298.15);
        SimulationInput input = solver.newInput();
        input.setAmbientTemperatureK(298.15);
        input.setHeatLossWPerK(0.0);

        for (int i = 0; i < 5; i++) solver.step(state, input, 0.05);

        double mass = 1.0 * state.moles(0) + 1.0 * state.moles(1) + 2.0 * state.moles(2);
        int minStepHits = solver.solver() instanceof Rk4Solver rk ? rk.minStepHits() : -1;
        System.out.println("[KernelPhysicsTest] stiff step: moles="
                + java.util.Arrays.toString(state.molesArray()) + ", mass=" + mass
                + " (expected 2.0), T=" + state.temperatureK() + " K, minStepHits="
                + minStepHits);
        assertTrue(Math.abs(mass - 2.0) <= 1.0e-9 * 2.0,
                "mass must be conserved to 1e-9 relative (" + mass + " vs 2.0)");
        for (int i = 0; i < state.size(); i++)
            assertTrue(Double.isFinite(state.moles(i)) && state.moles(i) >= 0.0,
                    "amount " + i + " must stay finite and non-negative: " + state.moles(i));
        assertEquals(1.0, state.moles(2), 1.0e-6,
                "the available reactants must convert completely, without creating extra product");
        assertTrue(Double.isFinite(state.temperatureK())
                && state.temperatureK() <= 1500.0, "temperature stays in range");
    }

    /**
     * Defect 3: pseudo reactions (evaporate_water / dry_contents) have no
     * products. The kernel must accept an empty product map and consume the
     * reactant instead of the adapter dropping the reaction (specOf returned
     * null before).
     */
    @Test
    void pureConsumptionReactionWithoutProductsAdvances()
    {
        ReactionNetwork network = new ReactionNetwork(
                List.of(liquid("water")),
                List.of(new ReactionSpec("evaporate_water",
                        Map.of("water", 1.0), Map.of(), Map.of("water", 1.0),
                        0.05, 0.0, 0.0)));
        ChemSolver solver = solver(network);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setTemperatureK(353.15); // 80 C
        SimulationInput input = solver.newInput();
        input.setAmbientTemperatureK(353.15);
        input.setHeatLossWPerK(0.0);

        double[] dMoles = new double[1];
        Derivatives derivative = new Derivatives(1, 1);
        derivative.evaluate(network, state.molesArray(), state.temperatureK(), state.volumeL(), input, dMoles);
        assertTrue(derivative.rates()[0] > 0.0, "evaporation rate must be positive at 80 C");
        assertTrue(dMoles[0] < 0.0, "pure consumption must remove the reactant");

        solver.step(state, input, 1.0);
        System.out.println("[KernelPhysicsTest] evaporation: rate=" + derivative.rates()[0]
                + " /s, water " + 1.0 + " -> " + state.moles(0) + " mol");
        assertEquals(Math.exp(-0.05), state.moles(0), 1.0e-4,
                "first-order pure consumption over one second");
    }

    /**
     * Defect 4: the data equilibrium constant is concentration based, the
     * kernel balances activities for gases. K_a = K_c * (R T0 / P0)^dNuGas;
     * this hand-checks a 300 kPa equilibrium.
     */
    @Test
    void gasEquilibriumConstantConvertsToActivityScale()
    {
        double rt0OverP0 = R * 298.15 / P0; // ~24.47 L/mol
        assertEquals(4.0 / rt0OverP0, RateModel.gasActivityKeq(4.0, -1.0, 298.15), 1.0e-12);
        assertEquals(4.0 * rt0OverP0, RateModel.gasActivityKeq(4.0, 1.0, 298.15), 1.0e-9);
        assertEquals(4.0, RateModel.gasActivityKeq(4.0, 0.0, 298.15), 0.0);

        // Hand solution: 2 A(g) <-> B(g) (dNuGas = -1), V = 1 L, T = 500 K,
        // external boost 300 kPa. At 50 % conversion: n_A = 0.005, n_B = 0.0025,
        // n_tot = 0.0075, P = 300 + n_tot*R*500 = 331.179 kPa and
        // a_B/a_A^2 = (n_B*n_tot/n_A^2)*(P0/P) = 0.2294638 = K_a.
        // With K_a = K_c/24.4652 the data constant is K_c = 5.6057.
        double handKa = 0.2294638;
        double keqData = handKa * rt0OverP0;
        double keqActivity = RateModel.gasActivityKeq(keqData, -1.0, 298.15);
        assertEquals(handKa, keqActivity, 1.0e-9, "converted activity constant");

        ReactionNetwork converted = reversibleGasNetwork(0.002 / keqActivity);
        double convertedConversion = 1.0 - equilibriumMoles(converted, 0, 0.01, 0, 300.0, 600.0) / 0.01;

        // control: the raw concentration constant would balance at ~88 % instead
        ReactionNetwork unconverted = reversibleGasNetwork(0.002 / keqData);
        double unconvertedConversion = 1.0 - equilibriumMoles(unconverted, 0, 0.01, 0, 300.0, 600.0) / 0.01;

        System.out.println("[KernelPhysicsTest] gas keq: K_c=" + keqData + " -> K_a="
                + keqActivity + "; conversion with conversion=" + convertedConversion
                + ", without=" + unconvertedConversion + " (hand 0.5)");
        assertEquals(0.5, convertedConversion, 0.01,
                "activity-converted keq must reproduce the hand equilibrium at 300 kPa");
        assertTrue(Math.abs(unconvertedConversion - 0.5) > 0.1,
                "the concentration-based keq would balance elsewhere: " + unconvertedConversion);
    }

    private static ReactionNetwork reversibleGasNetwork(double reversePre)
    {
        return new ReactionNetwork(
                List.of(gas("A"), gas("B")),
                List.of(new ReactionSpec("association",
                                Map.of("A", 2.0), Map.of("B", 1.0), Map.of("A", 2.0),
                                0.002, 0.0, 0.0),
                        new ReactionSpec("dissociation",
                                Map.of("B", 1.0), Map.of("A", 2.0), Map.of("B", 1.0),
                                reversePre, 0.0, 0.0)));
    }

    /**
     * Defect 2: a reversible reaction can be driven from its product side.
     * The registry indexes reversible outputs and the eligibility predicate
     * accepts a product-only charge (only the reverse elementary step runs).
     */
    @Test
    void reversibleReactionIsIndexedAndEligibleFromProductSide()
    {
        registerSubstance("alpha", "C2H6O", 46.0, 1.0);
        registerSubstance("beta", "C2H6O", 46.0, 1.0);
        registerSubstance("gamma", "C2H6O", 46.0, 1.0);
        Reaction reversible = ReactionRegistry.parse(JsonParser.parseString("""
                {
                  "id": "kernel_test_reversible",
                  "inputs": [{"id": "alpha", "grams": 46.0}],
                  "outputs": [{"id": "beta", "grams": 46.0}],
                  "enthalpy_kj_per_mol": -5.0,
                  "kinetics": {"order": 1, "rate_constant_per_s": 0.01,
                    "activation_energy_kj_per_mol": 10, "keq": 4.0,
                    "reversible": true, "solver": "ode"}
                }
                """).getAsJsonObject());
        Reaction forwardOnly = ReactionRegistry.parse(JsonParser.parseString("""
                {
                  "id": "kernel_test_forward_only",
                  "inputs": [{"id": "alpha", "grams": 46.0}],
                  "outputs": [{"id": "gamma", "grams": 46.0}],
                  "kinetics": {"order": 1, "rate_constant_per_s": 0.01,
                    "activation_energy_kj_per_mol": 10, "solver": "ode"}
                }
                """).getAsJsonObject());
        ReactionRegistry.register(reversible);
        ReactionRegistry.register(forwardOnly);
        try
        {
            Map<String, Double> productsOnly = Map.of("beta", 88.0);
            assertFalse(reversible.forwardInputsPresent(productsOnly),
                    "the forward reactants are absent");
            assertTrue(reversible.productSidePresent(productsOnly),
                    "the reverse step has its reactants");
            assertFalse(reversible.productSidePresent(Map.of()),
                    "an empty vessel cannot start a reverse step");
            assertFalse(forwardOnly.productSidePresent(Map.of("gamma", 88.0)),
                    "an irreversible reaction has no product side");

            assertTrue(hasCandidate(ReactionRegistry.candidatesFor(Set.of("beta")), "kernel_test_reversible"),
                    "reversible outputs must be registry candidate keys");
            assertTrue(hasCandidate(ReactionRegistry.candidatesFor(Set.of("alpha")), "kernel_test_reversible"),
                    "forward inputs stay candidate keys");
            assertFalse(hasCandidate(ReactionRegistry.candidatesFor(Set.of("gamma")), "kernel_test_forward_only"),
                    "irreversible outputs must not become candidate keys");
        }
        finally
        {
            ReactionRegistry.remove("kernel_test_reversible");
            ReactionRegistry.remove("kernel_test_forward_only");
        }
    }

    private static boolean hasCandidate(Collection<Reaction> candidates, String id)
    {
        for (Reaction reaction : candidates)
            if (reaction.id().equals(id)) return true;
        return false;
    }

    /**
     * Defect 2 end-to-end: pour only ethyl acetate + water on the acid catalyst
     * and the reverse esterification step must produce ethanol.
     */
    @Test
    void esterificationRunsFromProductSideAndFormsEthanol()
    {
        registerTestSubstances();
        Reaction esterification = ReactionRegistry.parse(JsonParser.parseString("""
                {
                  "id": "kernel_test_esterification",
                  "name_en": "Kernel Test Esterification",
                  "inputs": [{"id": "ethanol", "grams": 46.0},
                             {"id": "acetic_acid", "grams": 60.0}],
                  "catalysts": [{"id": "sulfuric_acid", "grams": 1.0,
                                 "deactivation_rate_per_s": 0.0}],
                  "vessel_flags": ["REACTOR"],
                  "min_temperature": 60, "max_temperature": 200,
                  "duration_ticks": 1200,
                  "outputs": [{"id": "ethyl_acetate", "grams": 88.0},
                              {"id": "water", "grams": 18.0}],
                  "enthalpy_kj_per_mol": -5.0,
                  "kinetics": {"order": 2, "rate_constant_per_s": 0.01,
                    "activation_energy_kj_per_mol": 10, "keq": 4.0, "reversible": true,
                    "orders": {"ethanol": 1, "acetic_acid": 1}, "solver": "ode"}
                }
                """).getAsJsonObject());
        ReactionRegistry.register(esterification);
        try
        {
            SimpleChemicalContainer container = new SimpleChemicalContainer(5000);
            container.insert("ethyl_acetate", 88.0); // 1 mol
            container.insert("water", 18.0);         // 1 mol
            container.insert("sulfuric_acid", 1.0);
            container.setTemperature(80.0);
            // 90 W balances the kernel's 1.5 W/K ambient loss at 80 C, keeping the
            // vessel at the temperature the data K_c is evaluated for
            StubHost host = new StubHost(container, Set.of("REACTOR")).withHeaterPower(90.0);
            ReactionEngine engine = new ReactionEngine(host);
            for (int tick = 0; tick < 4000; tick++) engine.tick();

            double ethanol = container.getMass("ethanol");
            System.out.println("[KernelPhysicsTest] reverse esterification: T="
                    + container.getTemperature() + " C, ethanol=" + ethanol
                    + " g, acetic_acid=" + container.getMass("acetic_acid")
                    + " g, ethyl_acetate=" + container.getMass("ethyl_acetate")
                    + " g (equilibrium ~17 g ethanol at K_c(353 K)=2.93)");
            assertTrue(ethanol > 14.0, "the reverse step must produce ethanol: " + ethanol);
            assertTrue(container.getMass("ethyl_acetate") < 88.0,
                    "ethyl acetate must be consumed");
            assertTrue(container.getMass("acetic_acid") > 10.0,
                    "acetic acid must be produced");
        }
        finally
        {
            ReactionRegistry.remove("kernel_test_esterification");
        }
    }

    /**
     * Defect 1 end-to-end: the reported symptom was extra mass in the vessel
     * (polyethylene +4.7 kg, peptide bond 737 g). This drives an extreme-rate
     * reaction through the real engine/adapter and checks the container mass
     * afterwards.
     */
    @Test
    void engineStiffReactionDoesNotCreateMass()
    {
        registerSubstance("nalpha", "H2", 2.0, 1.0);
        registerSubstance("nbeta", "O2", 32.0, 1.0);
        registerSubstance("nproduct", "H2O", 18.0, 1.0);
        Reaction burst = ReactionRegistry.parse(JsonParser.parseString("""
                {
                  "id": "kernel_test_mass_burst",
                  "name_en": "Kernel Test Mass Burst",
                  "inputs": [{"id": "nalpha", "grams": 2.0},
                             {"id": "nbeta", "grams": 16.0}],
                  "outputs": [{"id": "nproduct", "grams": 18.0}],
                  "vessel_flags": ["REACTOR"],
                  "min_temperature": 20, "max_temperature": 1500,
                  "duration_ticks": 100,
                  "kinetics": {"order": 2, "rate_constant_per_s": 10000.0,
                    "activation_energy_kj_per_mol": 0.0,
                    "orders": {"nalpha": 1, "nbeta": 1}, "solver": "ode"}
                }
                """).getAsJsonObject());
        ReactionRegistry.register(burst);
        try
        {
            SimpleChemicalContainer container = new SimpleChemicalContainer(5000);
            container.insert("nalpha", 2.0);
            container.insert("nbeta", 16.0);
            container.setTemperature(500.0);
            StubHost host = new StubHost(container, Set.of("REACTOR"));
            ReactionEngine engine = new ReactionEngine(host);
            for (int tick = 0; tick < 5; tick++) engine.tick();

            double total = 0.0;
            for (double mass : container.getContents().values()) total += mass;
            System.out.println("[KernelPhysicsTest] engine mass burst: total mass=" + total
                    + " g (expected 18.0), contents=" + container.getContents());
            assertTrue(Math.abs(total - 18.0) <= 1.0e-9 * 18.0,
                    "the stiff engine step must not create or destroy mass (" + total + " vs 18.0)");
            for (var entry : container.getContents().entrySet())
                assertTrue(Double.isFinite(entry.getValue()) && entry.getValue() >= 0.0,
                        entry.getKey() + " must stay finite and non-negative: " + entry.getValue());
            assertTrue(container.getMass("nproduct") > 17.0,
                    "the available reactants must end up as product: " + container.getMass("nproduct"));
        }
        finally
        {
            ReactionRegistry.remove("kernel_test_mass_burst");
        }
    }

    private static void registerTestSubstances()
    {
        registerSubstance("ethanol", "C2H6O", 46.07, 0.789);
        registerSubstance("acetic_acid", "C2H4O2", 60.05, 1.049);
        registerSubstance("ethyl_acetate", "C4H8O2", 88.11, 0.902);
        registerSubstance("water", "H2O", 18.02, 1.0);
        registerSubstance("sulfuric_acid", "H2SO4", 98.08, 1.84);
    }

    /**
     * Defect 3 end-to-end: a pseudo reaction with no products (evaporate_water)
     * must reach the adapter with a one-species network and actually remove the
     * water, instead of being dropped because specOf/ids required a product.
     */
    @Test
    void evaporationPseudoReactionRunsThroughTheEngine()
    {
        registerTestSubstances();
        Reaction evaporation = ReactionRegistry.parse(JsonParser.parseString("""
                {
                  "id": "kernel_test_evaporation",
                  "name_en": "Kernel Test Evaporation",
                  "inputs": [{"id": "water", "grams": 18.0}],
                  "vessel_flags": ["EVAPORATES"],
                  "min_temperature": 60, "max_temperature": 300,
                  "requires_heat": true, "duration_ticks": 300,
                  "enthalpy_kj_per_mol": 0.0,
                  "kinetics": {"order": 1, "rate_constant_per_s": 0.01,
                    "activation_energy_kj_per_mol": 0.0, "solver": "ode"}
                }
                """).getAsJsonObject());
        ReactionRegistry.register(evaporation);
        try
        {
            SimpleChemicalContainer container = new SimpleChemicalContainer(1000);
            container.insert("water", 100.0);
            container.setTemperature(85.0);
            StubHost host = new StubHost(container, Set.of("EVAPORATES"))
                    .withHeaterPower(100.0);
            ReactionEngine engine = new ReactionEngine(host);
            for (int tick = 0; tick < 200; tick++) engine.tick();

            double water = container.getMass("water");
            // 200 engine ticks x 0.5 s/step = 100 s of ODE at k = 0.01 /s:
            // n = 5.55 mol * exp(-1) = 2.04 mol ~ 36.8 g
            System.out.println("[KernelPhysicsTest] pseudo evaporation through engine: water "
                    + "100 -> " + water + " g, T=" + container.getTemperature() + " C");
            assertTrue(water < 60.0, "evaporation must remove water: " + water + " g");
            assertTrue(water > 20.0, "the vessel must not be emptied instantly: " + water + " g");
            assertTrue(container.getTotalVolume() > 0.0, "the vessel keeps its water volume");
        }
        finally
        {
            ReactionRegistry.remove("kernel_test_evaporation");
        }
    }

    private static void registerSubstance(String id, String formula, double molarMass, double density)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.LIQUID,
                0xFFFFFFFF, density, molarMass, -100.0, 100.0, Set.of()));
    }

    /**
     * P2-B3: the deactivation rate is anchored at 298.15 K, exactly like the
     * data-pack reaction rate constants:
     * {@code k_d(T) = k0 * exp(-Ea/R * (1/T - 1/298.15))}.
     * <p>So {@code k0 = 1e-6 /s} with Ea = 80 kJ/mol is ~1.53e-4 /s at 80 C
     * (half-life ~76 min) and 1e-5 is ~1.53e-3 /s (~7.6 min) - not the ~1e-17 /s
     * a pre-exponential reading would give. The rates are measured from the
     * integrated ODE, not recomputed from the formula.</p>
     */
    @Test
    void deactivationIsAnchoredAtReferenceTemperature()
    {
        double kData = measuredDeactivationRate(1.0e-6, 80_000.0, 200.0);
        double kDefault = measuredDeactivationRate(1.0e-5, 80_000.0, 200.0);
        double halfLifeData = Math.log(2.0) / kData;
        double halfLifeDefault = Math.log(2.0) / kDefault;
        System.out.println("[KernelPhysicsTest] anchored deactivation at 80 C: k0=1e-6 -> k="
                + kData + " /s (half-life " + halfLifeData / 60.0 + " min); k0=1e-5 -> k="
                + kDefault + " /s (half-life " + halfLifeDefault / 60.0 + " min)");

        // acceptance values: 1.53e-4 /s (75 min) and 1.53e-3 /s (7.5 min)
        assertTrue(kData > 1.51e-4 && kData < 1.54e-4,
                "1e-6/s anchored at 298.15 K must be ~1.53e-4 /s at 80 C: " + kData);
        assertTrue(kDefault > 1.51e-3 && kDefault < 1.54e-3,
                "1e-5/s anchored at 298.15 K must be ~1.53e-3 /s at 80 C: " + kDefault);
        assertEquals(10.0, kDefault / kData, 1.0e-6, "same Ea scales linearly with k0");
        assertTrue(halfLifeData / 60.0 > 70.0 && halfLifeData / 60.0 < 80.0,
                "data value half-life must be ~76 min: " + halfLifeData / 60.0 + " min");
        assertTrue(halfLifeDefault / 60.0 > 7.0 && halfLifeDefault / 60.0 < 8.5,
                "default value half-life must be ~7.6 min: " + halfLifeDefault / 60.0 + " min");
        // task-10 item 5 criterion: the 1e-5 default is < 30 min at 80 C, so the
        // data side should write 1e-6 explicitly (constant is out of this scope)
        assertTrue(halfLifeDefault < 30.0 * 60.0,
                "the old default 1e-5 /s is a <30 min half-life at 80 C");
        assertTrue(halfLifeData > 30.0 * 60.0,
                "the 1e-6 /s data value keeps the catalyst alive for >30 min");

        // the compiled network stores the data semantics unchanged (298.15 K rate)
        ReactionNetwork network = catalysedNetwork(1.0e-6, 80_000.0);
        assertEquals(1.0e-6, network.decayRatePerSecond()[2], 0.0,
                "decayRatePerSecond is the rate at the 298.15 K reference");
        assertEquals(80_000.0, network.decayEa()[2], 0.0);
    }

    /** Integrates a catalysed network at 80 C and fits k_d from the catalyst decay. */
    private static double measuredDeactivationRate(double k0, double activationEnergyJ, double seconds)
    {
        ReactionNetwork network = catalysedNetwork(k0, activationEnergyJ);
        ChemSolver solver = solver(network);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setMoles(2, 1.0);
        state.setTemperatureK(353.15);
        SimulationInput input = solver.newInput();
        input.setAmbientTemperatureK(353.15);
        int steps = (int) Math.round(seconds / 0.5);
        for (int i = 0; i < steps; i++) solver.step(state, input, 0.5);
        return -Math.log(state.moles(2) / 1.0) / seconds;
    }

    private static ReactionNetwork catalysedNetwork(double k0, double activationEnergyJ)
    {
        return new ReactionNetwork(
                List.of(liquid("A"), liquid("B"), liquid("catalyst")),
                List.of(new ReactionSpec("catalysed",
                        Map.of("A", 1.0), Map.of("B", 1.0), Map.of("A", 1.0),
                        1.0, 0.0, 0.0, Map.of("catalyst", 1.0),
                        Map.of("catalyst", new double[]{k0, activationEnergyJ}))));
    }
}
