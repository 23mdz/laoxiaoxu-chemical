package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.apparatus.flowsheet.ThermoAdapters;
import com.chemical.apparatus.flowsheet.WorldCstrReactionModel;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.CstrDevice;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Derivative-only ODE API used by the continuous CSTR plus the CSTR coupling
 * itself, exercised without a Minecraft level:
 *
 * <ul>
 *   <li>{@link OdeReactionAdapter#ratesMolPerSecond} returns net production
 *       rates (mol/s) for the esterification while leaving the container
 *       untouched;</li>
 *   <li>the same five-species state is fed into {@link CstrDevice} with the
 *       {@link WorldCstrReactionModel} adapter, and ethyl acetate is actually
 *       produced.</li>
 * </ul>
 */
class ContinuousRatesApiTest
{
    private static final String ESTERIFICATION_JSON = """
            {
              "id": "test_esterification",
              "name_en": "Test Esterification",
              "name_zh": "Test Esterification",
              "inputs": [
                {"id": "ethanol", "grams": 46.0, "min_purity": 0.9},
                {"id": "acetic_acid", "grams": 60.0, "min_purity": 0.95}
              ],
              "catalysts": [
                {"id": "sulfuric_acid", "grams": 5.0, "min_purity": 0.9,
                 "deactivation_rate_per_s": 2e-6,
                 "deactivation_energy_kj_per_mol": 80.0, "rate_order": 1}
              ],
              "vessel_flags": ["REACTOR"],
              "min_temperature": 70,
              "max_temperature": 200,
              "requires_heat": true,
              "duration_ticks": 600,
              "outputs": [
                {"id": "ethyl_acetate", "grams": 88.0, "purity": 0.9},
                {"id": "water", "grams": 18.0, "purity": 1.0}
              ],
              "kinetics": {
                "order": 2, "rate_constant_per_s": 0.002,
                "activation_energy_kj_per_mol": 50,
                "reversible": true, "equilibrium_constant": 4.0,
                "orders": {"ethanol": 1, "acetic_acid": 1},
                "solver": "ode"
              },
              "enthalpy_kj_per_mol": -5.0
            }
            """;

    private static Reaction esterification;

    @BeforeAll
    static void registerFixtures()
    {
        // plain JUnit has no Forge mod-data loader: register the five substances
        // the reaction needs so the adapter can resolve masses and molar masses
        register("ethanol", "C2H6O", 46.07, 0.789);
        register("acetic_acid", "C2H4O2", 60.05, 1.049);
        register("ethyl_acetate", "C4H8O2", 88.11, 0.902);
        register("water", "H2O", 18.015, 1.0);
        register("sulfuric_acid", "H2SO4", 98.08, 1.84);
        esterification = ReactionRegistry.parse(JsonParser.parseString(ESTERIFICATION_JSON).getAsJsonObject());
        ReactionRegistry.register(esterification);
    }

    private static void register(String id, String formula, double molarMass, double density)
    {
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.LIQUID,
                0xFFFFFF, density, molarMass, -50.0, 200.0, Set.of()));
    }

    private static SimpleChemicalContainer charge()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(4_000);
        container.insert("ethanol", 46.07);
        container.insert("acetic_acid", 60.05);
        container.insert("sulfuric_acid", 4.9);
        container.setTemperature(80.0);
        return container;
    }

    @Test
    void ratesApiReturnsNetProductionWithoutMutatingTheContainer()
    {
        SimpleChemicalContainer container = charge();
        Map<String, Double> before = new LinkedHashMap<>(container.getContents());
        double volumeBefore = container.getTotalVolume();

        Map<String, Double> rates = OdeReactionAdapter.ratesMolPerSecond(
                container, List.of(esterification), 353.15, 0.0,
                new OdeReactionAdapter.KernelCache());

        assertFalse(rates.isEmpty(), "the esterification network must produce rates");
        assertTrue(rates.getOrDefault("ethyl_acetate", 0.0) > 0.0, "ester is produced");
        assertTrue(rates.getOrDefault("ethanol", 0.0) < 0.0, "ethanol is consumed");
        assertTrue(rates.getOrDefault("water", 0.0) > 0.0, "water is produced");
        // catalyst decay is part of the derivative-only result
        assertTrue(rates.getOrDefault("sulfuric_acid", 0.0) < 0.0, "the catalyst deactivates");
        for (double rate : rates.values()) assertTrue(Double.isFinite(rate));
        assertEquals(5, rates.size(), "all five network species must be present");

        // derivative-only: nothing may be written back
        assertEquals(before.size(), container.getContents().size());
        for (Map.Entry<String, Double> entry : before.entrySet())
            assertEquals(entry.getValue(), container.getContents().get(entry.getKey()), 1.0e-12);
        assertEquals(volumeBefore, container.getTotalVolume(), 1.0e-9);
    }

    @Test
    void cstrCouplingProducesEsterFromTheSameFiveSpeciesState()
    {
        ArrayInventory holdup = new ArrayInventory();
        // one litre of the same charge: 1 mol ethanol + 1 mol acetic acid + 0.05 mol H2SO4
        holdup.setAmount(new SpeciesId("ethanol"), 1.0);
        holdup.setAmount(new SpeciesId("acetic_acid"), 1.0);
        holdup.setAmount(new SpeciesId("sulfuric_acid"), 0.05);
        holdup.setTemperatureK(353.15);
        holdup.setPressurePa(101_325.0);
        holdup.setPhase(Phase.LIQUID);

        WorldCstrReactionModel model = new WorldCstrReactionModel();
        CstrDevice device = new CstrDevice("cstr-test", ThermoAdapters.enthalpy(),
                ThermoAdapters.energyBalance(), model);

        ArrayMaterialStream feed = new ArrayMaterialStream();
        feed.setMolarFlow(new SpeciesId("ethanol"), 0.4);
        feed.setMolarFlow(new SpeciesId("acetic_acid"), 0.4);
        feed.setMolarFlow(new SpeciesId("sulfuric_acid"), 0.02);
        feed.setTemperatureK(353.15);
        feed.setPressurePa(101_325.0);
        feed.setPhase(Phase.LIQUID);
        ArrayMaterialStream outlet = new ArrayMaterialStream();

        Map<String, Double> parameters = new LinkedHashMap<>();
        parameters.put(CstrDevice.PARAMETER_HEAT_DUTY, 0.0);
        parameters.put(CstrDevice.PARAMETER_OVERFLOW, 1.0);
        parameters.put(CstrDevice.PARAMETER_PRESSURE, 101_325.0);
        DeviceContext context = new DeviceContext("cstr-test", 0.2,
                Map.of("in", feed), Map.of("out", outlet), holdup, parameters);

        try
        {
            device.evaluate(context);
        }
        catch (com.chemical.core.flowsheet.FlowsheetApi.DeviceException exception)
        {
            throw new AssertionError("CSTR coupling failed: " + exception.diagnosticCode()
                    + " " + exception.getMessage(), exception);
        }

        double ester = holdup.amount(new SpeciesId("ethyl_acetate"));
        double water = holdup.amount(new SpeciesId("water"));
        assertTrue(ester > 0.0, "the CSTR holdup must contain ethyl acetate");
        assertTrue(water > 0.0, "the CSTR holdup must contain the water coproduct");
        assertTrue(holdup.amount(new SpeciesId("ethanol")) < 1.0, "ethanol is consumed");
        assertFalse(model.lastEligibleReactions().isEmpty(),
                "the reversible catalysed reaction must be eligible in the CSTR");
        // the overflow removes both products in the same well-mixed proportion,
        // so ester and water stay within a fraction of a percent of 1:1
        assertEquals(ester, water, Math.max(1.0e-6, 0.01 * ester), "ester and water are produced 1:1");
        assertTrue(Double.isFinite(holdup.temperatureK()));
        assertTrue(holdup.temperatureK() > 0.0);
    }
}
