package com.chemical.neoforge;

import com.chemical.api.Substance;
import com.chemical.chemistry.FormulaParser;
import com.chemical.core.species.impl.ConservationValidator.Kind;
import com.chemical.core.species.impl.ConservationValidator.Report;
import com.chemical.reaction.Reaction;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P4b: the ported element/mass/charge conservation gate, the data-driven
 * eligibility screen and the {@code all} network compiled from real primary
 * kinetic reactions.
 */
class NeoP4bGateEligibilityTest
{
    private static NeoSubstanceTable substances()
    {
        return NeoSubstanceTable.parse(NeoTestData.resource("substances.json"));
    }

    private static List<Reaction> reactions()
    {
        return NeoReactionLoader.parseAll(NeoTestData.resource("reactions.json")).reactions();
    }

    private static Reaction reaction(String id)
    {
        for (Reaction reaction : reactions())
            if (reaction.id().equals(id)) return reaction;
        throw new AssertionError("missing reaction " + id);
    }

    private static Reaction.Channel channel(Reaction reaction, String id)
    {
        for (Reaction.Channel channel : reaction.channels())
            if (channel.id().equals(id)) return channel;
        throw new AssertionError("missing channel " + reaction.id() + "#" + id);
    }

    private static Reaction.Amount amount(String id, double grams)
    {
        return new Reaction.Amount(id, grams, 0.0, 1.0, "container");
    }

    private static NeoSubstanceTable syntheticTable(String json)
    {
        return NeoSubstanceTable.parse(JsonParser.parseString(json).getAsJsonObject());
    }

    private static Map<String, Double> contents(Object... idGrams)
    {
        Map<String, Double> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < idGrams.length; i += 2)
            map.put((String) idGrams[i], ((Number) idGrams[i + 1]).doubleValue());
        return map;
    }

    private static Map<String, Double> elementTotals(NeoReactorEngine engine, NeoSubstanceTable table)
    {
        Map<String, Double> totals = new LinkedHashMap<>();
        for (String id : engine.speciesIds())
        {
            double moles = engine.moles(id);
            if (!(moles > 0.0)) continue;
            Substance substance = table.substance(id);
            if (substance == null) continue;
            FormulaParser.Composition composition = FormulaParser.parse(substance.formula());
            for (Map.Entry<String, Integer> entry : composition.elements().entrySet())
                totals.merge(entry.getKey(), moles * entry.getValue(), Double::sum);
        }
        return totals;
    }

    @Test
    void conservationAuditCovers147ReactionsAnd155KineticSteps()
    {
        NeoConservationGate.Audit audit =
                NeoConservationGate.audit1_20_1(reactions(), substances());
        assertEquals(147, audit.reactionCount());
        assertEquals(155, audit.stepCount(), "127 primary kinetic + 28 channels");
        assertEquals(153, audit.checkedCount());
        assertEquals(2, audit.exemptCount(), "evaporate_water and dry_contents have no output side");
        assertEquals(0, audit.rejectedCount(), "the unchanged 1.20.1 gate rejects none of the shipped rows");
        assertTrue(audit.step("esterification").conserved());
        assertTrue(audit.step("evaporate_water").exempt());
        assertTrue(audit.step("dry_contents").exempt());
        assertTrue(audit.step("p36_esterification_side_reactions#esterification").conserved());
        assertEquals(28, audit.steps().stream().filter(s -> s.stepId().contains("#")).count());
    }

    @Test
    void neoforgeGateRejectsFatSaponificationAndCopperDiluteNitric()
    {
        NeoConservationGate.Audit audit = NeoConservationGate.audit(reactions(), substances());
        assertEquals(155, audit.stepCount());
        assertEquals(153, audit.checkedCount());
        assertEquals(2, audit.rejectedCount());
        assertEquals(Set.of("fat_saponification", "copper_dilute_nitric"), audit.rejectedStepIds());
        assertEquals(Set.of("fat_saponification", "copper_dilute_nitric"),
                audit.rejectedReactionIds());
        NeoConservationGate.StepResult fat = audit.step("fat_saponification");
        assertNotNull(fat);
        assertTrue(fat.rejected());
        assertEquals(1.4, fat.massDeltaGrams(), 0.01);
        assertTrue(fat.violations().stream().anyMatch(v -> v.kind() == Kind.MASS
                        && v.message().contains("declared mass drift")),
                "fat_saponification is rejected by the declared mass precision check: " + fat);
        Reaction reaction = reaction("fat_saponification");
        assertTrue(NeoConservationGate.check1_20_1(reaction.inputs(), reaction.outputs(), substances())
                        .conserved(),
                "the 1.20.1 2% gate accepts fat_saponification; P4b adds the 0.5 g precision gate");
        assertFalse(NeoConservationGate.check(reaction.inputs(), reaction.outputs(), substances())
                .conserved());
    }

    @Test
    void gateRejectsElementImbalanceWithBalancedMass()
    {
        NeoSubstanceTable table = syntheticTable("""
                {"substances":[
                  {"id":"a","formula":"CO","state":"liquid","density":1.0,"molar_mass":28.0},
                  {"id":"b","formula":"N2","state":"gas","density":1.0,"molar_mass":28.0}
                ]}
                """);
        Report report = NeoConservationGate.check(List.of(amount("a", 28.0)),
                List.of(amount("b", 28.0)), table);
        assertFalse(report.conserved());
        assertTrue(report.has(Kind.ELEMENT), "CO -> N2 has balanced mass but different elements");
        assertFalse(report.has(Kind.MASS));
        assertFalse(report.has(Kind.CHARGE));
    }

    @Test
    void gateRejectsChargeImbalance()
    {
        NeoSubstanceTable table = syntheticTable("""
                {"substances":[
                  {"id":"na_ion","formula":"Na","state":"solid","density":1.0,"molar_mass":22.99,
                   "structure":{"atoms":[{"element":"Na","formal_charge":1}]}},
                  {"id":"na_atom","formula":"Na","state":"solid","density":1.0,"molar_mass":22.99,
                   "structure":{"atoms":[{"element":"Na"}]}}
                ]}
                """);
        assertEquals(1, table.formalCharge("na_ion"));
        assertEquals(0, table.formalCharge("na_atom"));
        Report report = NeoConservationGate.check(List.of(amount("na_ion", 22.99)),
                List.of(amount("na_atom", 22.99)), table);
        assertTrue(report.has(Kind.CHARGE), "Na+ -> Na must fail the formal-charge gate");
        assertFalse(report.has(Kind.MASS));
        assertFalse(report.has(Kind.ELEMENT));
    }

    @Test
    void gateReportsUnknownSpeciesAndInvalidFormula()
    {
        NeoSubstanceTable table = syntheticTable("""
                {"substances":[
                  {"id":"good","formula":"H2O","state":"liquid","density":1.0,"molar_mass":18.02},
                  {"id":"bad","formula":"Xx2","state":"solid","density":1.0,"molar_mass":10.0}
                ]}
                """);
        Report unknown = NeoConservationGate.check(List.of(amount("missing", 1.0)),
                List.of(amount("good", 18.02)), table);
        assertTrue(unknown.has(Kind.UNKNOWN_SPECIES));
        Report badFormula = NeoConservationGate.check(List.of(amount("good", 18.02)),
                List.of(amount("bad", 10.0)), table);
        assertTrue(badFormula.has(Kind.INVALID_FORMULA));
        assertEquals("Xx2", table.substance("bad").formula());
    }

    @Test
    void formulaParserHandles121FormulaForms()
    {
        FormulaParser.Composition hydroxide = FormulaParser.parse("Ca(OH)2");
        assertEquals(1, hydroxide.count("Ca"));
        assertEquals(2, hydroxide.count("O"));
        assertEquals(2, hydroxide.count("H"));
        FormulaParser.Composition hydrate = FormulaParser.parse("CuSO4\u00B75H2O");
        assertEquals(1, hydrate.count("Cu"));
        assertEquals(1, hydrate.count("S"));
        assertEquals(9, hydrate.count("O"));
        assertEquals(10, hydrate.count("H"));
        FormulaParser.Composition acid = FormulaParser.parse("HCl(aq)");
        assertEquals(1, acid.count("H"));
        assertEquals(1, acid.count("Cl"));
    }

    @Test
    void substanceTableExposes121Extras()
    {
        NeoSubstanceTable table = substances();
        assertTrue(table.functionalGroups("ethanol").contains("hydroxyl"));
        assertTrue(table.functionalGroups("acetic_acid").contains("carboxyl"));
        assertTrue(table.functionalGroups("benzene").contains("aromatic"));
        assertEquals(0, table.formalCharge("ethanol"));
    }

    @Test
    void acidityTableMatches121Values()
    {
        NeoSubstanceTable table = substances();
        NeoAcidity acidity = NeoAcidity.builtin();
        assertEquals(16, acidity.size(), "the 1.20.1 builtin.json entries");
        NeoVessel acid = NeoVessel.of(contents("water", 1000.0, "hydrochloric_acid", 3.646),
                25.0, Set.of("REACTOR"), false, false, false);
        OptionalDouble ph = acidity.estimate(acid, table);
        assertTrue(ph.isPresent());
        assertEquals(1.0, ph.getAsDouble(), 0.05, "0.1 M HCl has pH 1");
        NeoVessel neutral = NeoVessel.of(contents("water", 1000.0), 25.0,
                Set.of("REACTOR"), false, false, false);
        assertEquals(7.0, acidity.estimate(neutral, table).orElse(-1.0), 0.01);
    }

    @Test
    void eligibilityReactionChecksTemperatureFlagsAndHeat()
    {
        Reaction esterification = reaction("esterification");
        NeoVessel design = NeoReactorEngine.reactorDesign(reactions());
        NeoAcidity acidity = NeoAcidity.builtin();
        NeoSubstanceTable table = substances();
        NeoEligibility.Decision ok = NeoEligibility.reaction(esterification, design, table, acidity);
        assertTrue(ok.eligible(), ok.summary());
        NeoEligibility.Decision cold = NeoEligibility.reaction(esterification,
                design.withTemperatureC(25.0), table, acidity);
        assertFalse(cold.eligible());
        assertTrue(cold.summary().contains("temperature"), cold.summary());
        NeoEligibility.Decision unheated = NeoEligibility.reaction(esterification,
                design.withCapabilities(false, true, true), table, acidity);
        assertFalse(unheated.eligible());
        assertTrue(unheated.summary().contains("requires heat"), unheated.summary());
        NeoEligibility.Decision wrongFlag = NeoEligibility.reaction(esterification,
                design.withFlags(Set.of("MIXES")), table, acidity);
        assertFalse(wrongFlag.eligible());
        assertTrue(wrongFlag.summary().contains("vessel flag REACTOR"), wrongFlag.summary());
    }

    @Test
    void eligibilityReactionChecksAssayGates()
    {
        Reaction neutralization = reaction("neutralization_hcl_naoh");
        NeoSubstanceTable table = substances();
        NeoAcidity acidity = NeoAcidity.builtin();
        NeoVessel design = NeoReactorEngine.reactorDesign(reactions());
        NeoEligibility.Decision pure = NeoEligibility.reaction(neutralization,
                design.withContents(contents("hydrochloric_acid", 100.0, "sodium_hydroxide", 100.0)),
                table, acidity);
        assertTrue(pure.eligible(), pure.summary());
        NeoEligibility.Decision impure = NeoEligibility.reaction(neutralization,
                design.withPurity("hydrochloric_acid", 0.05), table, acidity);
        assertFalse(impure.eligible());
        assertTrue(impure.summary().contains("purity"), impure.summary());
    }

    @Test
    void eligibilityChannelChecksTemperatureCatalystActivityAndPresence()
    {
        Reaction side = reaction("p36_esterification_side_reactions");
        Reaction.Channel esterification = channel(side, "esterification");
        NeoSubstanceTable table = substances();
        NeoAcidity acidity = NeoAcidity.builtin();
        NeoVessel good = NeoVessel.of(contents("ethanol", 46.07, "acetic_acid", 60.05,
                "sulfuric_acid", 5.0), 120.0, Set.of("REACTOR"), true, true, true);
        NeoEligibility.Decision ok = NeoEligibility.channel(side, esterification, good, table, acidity);
        assertTrue(ok.eligible(), ok.summary());
        NeoVessel lowCatalyst = good.withContents(contents("ethanol", 46.07, "acetic_acid", 60.05,
                "sulfuric_acid", 0.5));
        NeoEligibility.Decision low = NeoEligibility.channel(side, esterification, lowCatalyst,
                table, acidity);
        assertFalse(low.eligible());
        assertTrue(low.summary().contains("activity"), low.summary());
        NeoEligibility.Decision cold = NeoEligibility.channel(side, esterification,
                good.withTemperatureC(90.0), table, acidity);
        assertFalse(cold.eligible());
        assertTrue(cold.summary().contains("channel temperature"), cold.summary());
    }

    @Test
    void eligibilityChannelChecksSolventsAndPoisonRegeneration()
    {
        Reaction side = reaction("p36_ethyne_partial_hydrogenation");
        Reaction.Channel ethene = channel(side, "ethene");
        NeoSubstanceTable table = substances();
        NeoAcidity acidity = NeoAcidity.builtin();
        NeoVessel noSolvent = NeoVessel.of(contents("ethyne", 26.04, "hydrogen", 2.016,
                "nickel", 2.0), 50.0, Set.of("REACTOR"), true, false, false);
        NeoEligibility.Decision dry = NeoEligibility.channel(side, ethene, noSolvent, table, acidity);
        assertFalse(dry.eligible());
        assertTrue(dry.summary().contains("solvent"), dry.summary());
        NeoVessel withHexane = noSolvent.withContents(contents("ethyne", 26.04, "hydrogen", 2.016,
                "nickel", 2.0, "hexane", 20.0));
        assertTrue(NeoEligibility.channel(side, ethene, withHexane, table, acidity).eligible());
        NeoVessel poisoned = withHexane.withContents(contents("ethyne", 26.04, "hydrogen", 2.016,
                "nickel", 2.0, "hexane", 20.0, "sulfur", 0.01));
        assertTrue(NeoEligibility.channel(side, ethene, poisoned, table, acidity).eligible(),
                "hydrogen is a declared regeneration substance and is present");
        NeoVessel poisonedNoRegen = withHexane.withContents(contents("ethyne", 26.04,
                "nickel", 2.0, "hexane", 20.0, "sulfur", 0.01));
        NeoEligibility.Decision blocked = NeoEligibility.channel(side, ethene, poisonedNoRegen,
                table, acidity);
        assertFalse(blocked.eligible());
        assertTrue(blocked.summary().contains("poison"), blocked.summary());
    }

    @Test
    void eligibilityChannelChecksPhAndAqueousPhase()
    {
        Reaction side = reaction("p36_glucose_fermentation_competition");
        Reaction.Channel ethanol = channel(side, "ethanol");
        Reaction.Channel lactic = channel(side, "lactic");
        NeoSubstanceTable table = substances();
        NeoAcidity acidity = NeoAcidity.builtin();
        NeoVessel neutral = NeoVessel.of(contents("water", 1000.0, "glucose", 180.16), 35.0,
                Set.of("REACTOR"), false, false, false);
        assertTrue(NeoEligibility.channel(side, lactic, neutral, table, acidity).eligible());
        NeoEligibility.Decision ethanolNeutral = NeoEligibility.channel(side, ethanol, neutral,
                table, acidity);
        assertFalse(ethanolNeutral.eligible());
        assertTrue(ethanolNeutral.summary().contains("pH"), ethanolNeutral.summary());
        NeoVessel acidic = neutral.withContents(contents("water", 1000.0, "glucose", 180.16,
                "acetic_acid", 0.001));
        assertTrue(NeoEligibility.channel(side, ethanol, acidic, table, acidity).eligible());
        NeoEligibility.Decision lacticAcidic = NeoEligibility.channel(side, lactic, acidic,
                table, acidity);
        assertFalse(lacticAcidic.eligible());
        assertTrue(lacticAcidic.summary().contains("pH"), lacticAcidic.summary());
    }

    @Test
    void eligibilityChannelChecksGasPhase()
    {
        Reaction side = reaction("p36_methanol_carbonylation_oxidation");
        Reaction.Channel formaldehyde = channel(side, "formaldehyde");
        NeoSubstanceTable table = substances();
        NeoAcidity acidity = NeoAcidity.builtin();
        NeoVessel liquidDominant = NeoVessel.of(contents("methanol", 32.04, "oxygen", 16.0,
                "copper", 2.0), 300.0, Set.of("REACTOR"), true, false, false);
        NeoEligibility.Decision liquid = NeoEligibility.channel(side, formaldehyde,
                liquidDominant, table, acidity);
        assertFalse(liquid.eligible());
        assertTrue(liquid.summary().contains("phase"), liquid.summary());
        NeoVessel gasDominant = liquidDominant.withContents(contents("methanol", 32.04,
                "oxygen", 200.0, "copper", 2.0));
        assertTrue(NeoEligibility.channel(side, formaldehyde, gasDominant, table, acidity).eligible());
    }

    @Test
    void eligibilityChannelRequiresFunctionalGroupOnPresentInputs()
    {
        Reaction.Channel channel = new Reaction.Channel("aromatic_only", "Aromatic", "芳构",
                List.of(amount("ethanol", 46.07), amount("water", 18.02)),
                List.of(amount("water", 18.02)), List.of(),
                new Reaction.Kinetics(0.01, 20.0, false, 1.0, Map.of(), Reaction.Solver.ODE),
                0.0,
                new Reaction.ChannelConditions(List.of(), 0.0, 14.0, List.of("aromatic"),
                        20.0, 90.0, 0.0, List.of(), List.of(),
                        Reaction.ChannelConditions.Phase.ANY));
        Reaction synthetic = new Reaction("synthetic_reaction", "Synthetic", "合成", "none",
                List.of(), List.of(), List.of(), 0.0, 1000.0, false, false, false, 100, 0.0,
                null, null, List.of(), 0, List.of(), List.of(channel));
        NeoVessel vessel = NeoVessel.of(contents("ethanol", 46.07, "water", 18.02), 50.0,
                Set.of(), false, false, false);
        NeoEligibility.Decision decision = NeoEligibility.channel(synthetic, channel, vessel,
                substances(), NeoAcidity.builtin());
        assertFalse(decision.eligible());
        assertTrue(decision.summary().contains("functional group aromatic"), decision.summary());
    }

    @Test
    void compilerRecordsConservationAndEligibilitySkips()
    {
        NeoVessel design = NeoReactorEngine.reactorDesign(reactions());
        NeoReactionCompiler.Compiled compiled = NeoReactionCompiler.compile("test", reactions(),
                List.of("esterification", "fat_saponification", "ammonia_synthesis",
                        "neutralization_hcl_naoh"),
                substances(), true, design, NeoAcidity.builtin());
        assertTrue(compiled.reactionIds().contains("esterification"));
        assertTrue(compiled.reactionIds().contains("neutralization_hcl_naoh"));
        assertFalse(compiled.reactionIds().contains("fat_saponification"));
        assertFalse(compiled.reactionIds().contains("ammonia_synthesis"));
        assertTrue(compiled.skipped().stream().anyMatch(s -> s.startsWith("fat_saponification: conservation")),
                compiled.skipped().toString());
        assertTrue(compiled.skipped().stream().anyMatch(s -> s.startsWith("ammonia_synthesis: eligibility")),
                compiled.skipped().toString());
    }

    @Test
    void compilerFiltersChannelsAtCompileTime()
    {
        NeoVessel vessel = NeoVessel.of(contents("ethanol", 46.07, "acetic_acid", 60.05,
                "sulfuric_acid", 5.0), 120.0, Set.of("REACTOR"), true, false, false);
        NeoReactionCompiler.Compiled compiled = NeoReactionCompiler.compile("channels", reactions(),
                List.of("p36_esterification_side_reactions"), substances(), true, vessel,
                NeoAcidity.builtin());
        assertTrue(compiled.reactionIds().contains("p36_esterification_side_reactions"));
        assertEquals(2, compiled.specs().size(), "only the reversible esterification channel qualifies");
        assertTrue(compiled.skipped().stream().anyMatch(s -> s.startsWith(
                "p36_esterification_side_reactions#etherification: eligibility")), compiled.skipped().toString());
        assertTrue(compiled.skipped().stream().anyMatch(s -> s.startsWith(
                "p36_esterification_side_reactions#dehydration: eligibility")), compiled.skipped().toString());
    }

    @Test
    void allNetworkCompilesAtLeast20PrimaryKineticReactions()
    {
        NeoReactorEngine all = NeoReactorEngine.createAll(reactions(), substances());
        assertEquals(NeoReactorEngine.NETWORK_ALL, all.networkId());
        assertTrue(all.reactionIds().size() >= 20,
                "the all network must compile at least 20 primary kinetic reactions, got "
                        + all.reactionIds().size());
        assertEquals(76, all.reactionIds().size(),
                "all 127 primary kinetic rows minus 2 conservation rejections minus 49 eligibility skips");
        assertTrue(all.reactionIds().contains("esterification"));
        assertTrue(all.reactionIds().contains("neutralization_hcl_naoh"));
        assertFalse(all.reactionIds().contains("fat_saponification"));
        assertFalse(all.reactionIds().contains("copper_dilute_nitric"));
        assertFalse(all.reactionIds().contains("ammonia_synthesis"), "350 C is above the 100 C design point");
        assertEquals(127, all.reactionIds().size() + all.skippedReactions().size(),
                "every primary kinetic row is either compiled or reported as skipped");
        assertTrue(all.hasSpecies("sulfuric_acid"), "catalysts are included in the all network");
        assertTrue(all.feeds().get("esterification").containsKey("sulfuric_acid"),
                "the esterification feed carries its catalyst charge");
        ReactionNetworkAssertions.catalystOrderAndDeactivation(all);
    }

    @Test
    void allNetworkRunsEsterificationWithCatalystDeactivation()
    {
        NeoReactorEngine all = NeoReactorEngine.createAll(reactions(), substances());
        assertTrue(all.chargeReaction("esterification", 1.0) > 0.0);
        double catalystBefore = all.moles("sulfuric_acid");
        for (int tick = 0; tick < 2000; tick++)
        {
            all.setTemperatureK(373.15);
            all.tick(0.05);
        }
        assertTrue(all.moles("ethyl_acetate") > 0.3,
                "esterification must run inside the all network: " + all.moles("ethyl_acetate"));
        assertTrue(all.moles("sulfuric_acid") < catalystBefore,
                "the catalyst-aware all network carries the data deactivation of sulfuric acid: "
                        + catalystBefore + " -> " + all.moles("sulfuric_acid"));
        for (String id : all.speciesIds())
        {
            double moles = all.moles(id);
            assertTrue(Double.isFinite(moles), id + " finite");
            assertTrue(moles >= 0.0, id + " non-negative, got " + moles);
        }
    }

    @Test
    void allNetworkPrecipitationConservesMassAndElements()
    {
        NeoSubstanceTable table = substances();
        NeoReactorEngine all = NeoReactorEngine.createAll(reactions(), table);
        assertTrue(all.chargeReaction("silver_nitrate_chloride", 1.0) > 0.0);
        double massBefore = all.totalMassGrams();
        Map<String, Double> elementsBefore = elementTotals(all, table);
        for (int tick = 0; tick < 600; tick++)
        {
            all.setTemperatureK(373.15);
            all.tick(0.05);
        }
        assertTrue(all.moles("silver_chloride") > 0.1,
                "silver nitrate + sodium chloride must run inside the all network: "
                        + all.moles("silver_chloride"));
        assertTrue(all.moles("sodium_nitrate") > 0.1);
        assertEquals(massBefore, all.totalMassGrams(), 1e-6,
                "this precipitation step has no catalyst deactivation and equal declared masses");
        Map<String, Double> elementsAfter = elementTotals(all, table);
        for (String element : Set.of("Ag", "Na", "Cl", "N", "O"))
        {
            double before = elementsBefore.getOrDefault(element, 0.0);
            double after = elementsAfter.getOrDefault(element, 0.0);
            double scale = Math.max(Math.max(before, after), 1e-12);
            assertTrue(Math.abs(before - after) / scale < 0.02,
                    element + " drift " + before + " -> " + after);
        }
    }

    /** Small helper so the all-network assertion reads as one sentence. */
    private static final class ReactionNetworkAssertions
    {
        private ReactionNetworkAssertions()
        {
        }

        static void catalystOrderAndDeactivation(NeoReactorEngine all)
        {
            assertTrue(all.network().contains("sulfuric_acid"));
            int sulfuricAcid = all.network().indexOf("sulfuric_acid");
            int esterification = all.reactionSpecIds().indexOf("esterification");
            assertTrue(esterification >= 0, "esterification must be in the all network");
            assertEquals(1.0, all.network().orderExponent(esterification, sulfuricAcid), 0.0);
            assertEquals(2e-6, all.network().decayRatePerSecond()[sulfuricAcid], 0.0);
            assertTrue(all.network().speciesCount() > 4);
        }
    }
}
