package com.chemical.neoforge;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V20 P3: assertions on the migrated reaction, substance and product-use tables. */
class NeoReactionDataTest
{
    @Test
    void substancesKeep208AndKnownValues()
    {
        Map<String, NeoReactionData.Substance> substances = NeoTestData.substances();
        assertEquals(208, substances.size());
        NeoReactionData.Substance ethanol = substances.get("ethanol");
        assertNotNull(ethanol);
        assertEquals("C2H5OH", ethanol.formula());
        assertEquals(46.07, ethanol.molarMass(), 0.0);
        assertEquals(112.1, ethanol.heatCapacity(), 0.0);
        assertFalse(ethanol.gas());
        NeoReactionData.Substance water = substances.get("water");
        assertNotNull(water);
        assertEquals("H2O", water.formula());
        assertEquals(18.02, water.molarMass(), 0.0);
        assertEquals(75.3, water.heatCapacity(), 0.0);
        assertTrue(substances.get("chlorine").gas(), "chlorine is a gas species");
    }

    @Test
    void reactionsKeep147AndEsterificationFields()
    {
        List<NeoReactionData.Reaction> reactions = NeoTestData.reactions();
        assertEquals(147, reactions.size());
        Set<String> ids = new HashSet<>();
        for (NeoReactionData.Reaction reaction : reactions) ids.add(reaction.id());
        assertEquals(147, ids.size(), "reaction ids must be unique");

        NeoReactionData.Reaction esterification = NeoReactionData.find(reactions, "esterification");
        assertNotNull(esterification);
        NeoReactionData.Step step = esterification.primary();
        assertNotNull(step);
        assertEquals(2, step.inputs().size());
        assertEquals("ethanol", step.inputs().get(0).id());
        assertEquals(46.0, step.inputs().get(0).grams(), 0.0);
        assertEquals("acetic_acid", step.inputs().get(1).id());
        assertEquals(60.0, step.inputs().get(1).grams(), 0.0);
        assertEquals(2, step.outputs().size());
        assertEquals("ethyl_acetate", step.outputs().get(0).id());
        assertEquals(88.0, step.outputs().get(0).grams(), 0.0);
        assertEquals("water", step.outputs().get(1).id());
        assertEquals(18.0, step.outputs().get(1).grams(), 0.0);
        assertEquals(-5.0, step.enthalpyKj(), 0.0);
        assertEquals(70, step.minTemperatureC());
        assertEquals(200, step.maxTemperatureC());

        NeoReactionData.Kinetics kinetics = step.kinetics();
        assertNotNull(kinetics);
        assertEquals(0.002, kinetics.k0(), 0.0);
        assertEquals(50.0, kinetics.eaKj(), 0.0);
        assertEquals(1.0, kinetics.orders().get("ethanol"), 0.0);
        assertEquals(1.0, kinetics.orders().get("acetic_acid"), 0.0);
        assertTrue(kinetics.reversible());
        assertEquals(4.0, kinetics.keq(), 0.0);

        assertEquals(1, step.catalysts().size());
        NeoReactionData.Catalyst sulfuricAcid = step.catalysts().get(0);
        assertEquals("sulfuric_acid", sulfuricAcid.id());
        assertEquals(1, sulfuricAcid.rateOrder());
        assertEquals(2e-6, sulfuricAcid.deactivationRatePerS(), 0.0);
        assertEquals(80.0, sulfuricAcid.deactivationEaKj(), 0.0);
    }

    @Test
    void channelsAreExposedAsExtraRouteSteps()
    {
        List<NeoReactionData.Reaction> reactions = NeoTestData.reactions();
        int channels = 0;
        int steps = 0;
        for (NeoReactionData.Reaction reaction : reactions)
        {
            channels += reaction.channels().size();
            steps += reaction.steps().size();
        }
        assertEquals(28, channels);
        assertEquals(155, steps, "147 reaction entries minus 20 pure operations plus 28 channels");

        NeoReactionData.Reaction side =
                NeoReactionData.find(reactions, "p36_esterification_side_reactions");
        assertNotNull(side);
        assertEquals(3, side.channels().size());
        assertEquals(3, side.steps().size());
        assertEquals("p36_esterification_side_reactions#esterification", side.steps().get(0).id());
        NeoReactionData.Kinetics channelKinetics = side.steps().get(0).kinetics();
        assertNotNull(channelKinetics);
        assertEquals(4.58e-5, channelKinetics.k0(), 0.0);
        assertEquals(60.0, channelKinetics.eaKj(), 0.0);
        assertTrue(channelKinetics.reversible());
        assertEquals(4.0, channelKinetics.keq(), 0.0);
    }

    @Test
    void gramAmountsConvertToMolesWithMigratedMasses()
    {
        NeoReactionData.Reaction esterification =
                NeoReactionData.find(NeoTestData.reactions(), "esterification");
        Map<String, Double> reactants = NeoReactionData.toMoles(esterification.primary().inputs(),
                NeoTestData.substances());
        assertEquals(46.0 / 46.07, reactants.get("ethanol"), 1e-12);
        assertEquals(60.0 / 60.05, reactants.get("acetic_acid"), 1e-12);
        Map<String, Double> products = NeoReactionData.toMoles(esterification.primary().outputs(),
                NeoTestData.substances());
        assertEquals(88.0 / 88.11, products.get("ethyl_acetate"), 1e-12);
        assertEquals(18.0 / 18.02, products.get("water"), 1e-12);
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> NeoReactionData.toMoles(List.of(new NeoReactionData.Amount("missing", 1.0)),
                        NeoTestData.substances()));
        assertTrue(unknown.getMessage().contains("missing"));
    }

    @Test
    void elementsAndMineralsStaySixtyAndEight()
    {
        assertEquals(60, NeoTestData.resource("elements.json").getAsJsonArray("elements").size());
        assertEquals(8, NeoTestData.resource("minerals.json").getAsJsonArray("minerals").size());
    }

    @Test
    void productRelationsCopyIsByteIdenticalToRootTable()
    {
        String root = NeoTestData.rootResource("data/chemical/economy/product_relations.json");
        Path copy = Path.of("src/main/resources/data/chemical/neo/product_relations.json");
        try
        {
            assertEquals(root, Files.readString(copy, StandardCharsets.UTF_8),
                    "neo/product_relations.json must be an exact copy of the 1.20.1 table");
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + copy.toAbsolutePath(), e);
        }
        assertEquals(18, NeoTestData.productUses().size());
        Set<String> ids = new HashSet<>();
        for (NeoProductUse use : NeoTestData.productUses()) ids.add(use.id());
        assertEquals(18, ids.size());
    }

    @Test
    void productRelationFieldsKeepUsesDemandAndRecycling()
    {
        NeoProductUse sheet = NeoTestData.productUse("polymer_sheet");
        assertNotNull(sheet);
        assertEquals("chemical:polymer_sheet", sheet.item());
        assertEquals("ESTIMATED", sheet.status());
        assertEquals(List.of("construction", "recyclable"), sheet.classes());
        assertEquals(List.of("material", "polymer"), sheet.categories());
        assertEquals(List.of("filter_membrane", "flash_drum_polymer", "heat_exchanger_polymer",
                "plastic_waste_from_sheet", "polymer_insulation_block_from_wool", "polymer_pipe",
                "process_tank_polymer"), sheet.recipeConsumers());
        assertTrue(sheet.worldEffect().isBlank());
        assertTrue(sheet.demandWho().contains("process_tank"));
        assertEquals(List.of("per_machine", "per_recycling_cycle"), sheet.demandPatterns());
        assertFalse(sheet.demandDetail().isBlank());
        assertFalse(sheet.demandMotivation().isBlank());
        assertEquals(List.of("mechanical"), sheet.recyclingRoutes());
        assertTrue(sheet.disposition().isBlank());

        NeoProductUse fuel = NeoTestData.productUse("plastic_fuel");
        assertNotNull(fuel);
        assertTrue(fuel.worldEffect().contains("furnace fuel"), fuel.worldEffect());
        assertTrue(fuel.recyclingRoutes().contains("pyrolysis"));

        NeoProductUse medication = NeoTestData.productUse("medication");
        assertNotNull(medication);
        assertTrue(medication.worldEffect().startsWith("right-click"));
        assertNull(NeoTestData.substances().get("medication"),
                "product table ids are item ids and need not be chemical substances");
    }
}
