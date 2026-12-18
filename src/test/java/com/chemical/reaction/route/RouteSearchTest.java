package com.chemical.reaction.route;

import com.chemical.core.thermo.impl.GibbsFeasibility;
import com.chemical.reaction.Reaction;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V16 target-to-route search: ranking factors, condition gates, scientific
 * credibility (including the UNKNOWN downgrade), equipment availability, caps
 * and the "no route" statuses. All networks are synthetic and local to the
 * test; nothing is read from or written to the global ReactionRegistry.
 */
class RouteSearchTest
{
    private static RouteSearch search(Reaction... reactions)
    {
        return RouteSearch.of(RouteBrowser.of(List.of(reactions)));
    }

    private static RouteSearch.Result run(RouteSearch search, String target)
    {
        return search.search(RouteTestSupport.satisfiedQuery(target));
    }

    private static RouteProposal byReaction(RouteSearch.Result result, String reactionId)
    {
        for (RouteProposal proposal : result.proposals())
            for (RouteStep step : proposal.steps())
                if (step.reactionId().equals(reactionId)) return proposal;
        throw new AssertionError("no proposal using " + reactionId + " in " + result.message());
    }

    private static RouteGate gate(RouteProposal proposal, RouteGate.Axis axis)
    {
        for (RouteGate gate : proposal.gates())
            if (gate.axis() == axis) return gate;
        throw new AssertionError("no " + axis + " gate");
    }

    private static List<String> keys(RouteSearch.Result result)
    {
        return result.proposals().stream().map(proposal -> proposal.route().key()).toList();
    }

    @Test
    void shorterRouteRanksAboveLongerOneWithTheSameEnvironment()
    {
        Reaction direct = RouteTestSupport.reaction("rs_short_direct", "rs_short_a", "rs_short_t",
                List.of("REACTOR"), 20.0, 200.0);
        Reaction first = RouteTestSupport.reaction("rs_short_first", "rs_short_a", "rs_short_m",
                List.of("REACTOR"), 20.0, 200.0);
        Reaction second = RouteTestSupport.reaction("rs_short_second", "rs_short_m", "rs_short_t",
                List.of("REACTOR"), 20.0, 200.0);
        RouteSearch.Result result = run(search(direct, first, second), "rs_short_t");

        assertEquals(2, result.proposals().size());
        RouteProposal shortest = result.proposals().get(0);
        RouteProposal longer = result.proposals().get(1);
        assertEquals("rs_short_direct", shortest.steps().get(0).reactionId());
        assertEquals(1, shortest.stepCount());
        assertEquals(2, longer.stepCount());
        assertTrue(shortest.score() > longer.score(),
                "1-step route must outscore the 2-step route: " + shortest.score() + " vs " + longer.score());
        assertEquals(90.0, shortest.score(), 0.001);
    }

    @Test
    void satisfiedConditionGatesRankAboveUnsatisfiedOnes()
    {
        Reaction room = RouteTestSupport.reaction("rs_cond_room", "rs_cond_a", "rs_cond_t",
                List.of("REACTOR"), 20.0, 200.0);
        Reaction hot = RouteTestSupport.reaction("rs_cond_hot", "rs_cond_a", "rs_cond_t",
                List.of("REACTOR"), 500.0, 800.0);
        RouteSearch.Result result = run(search(room, hot), "rs_cond_t");

        assertEquals("rs_cond_room", result.proposals().get(0).steps().get(0).reactionId());
        RouteProposal hotProposal = byReaction(result, "rs_cond_hot");
        assertEquals(1, hotProposal.unsatisfiedGates());
        assertEquals(RouteGate.Status.UNSATISFIED,
                gate(hotProposal, RouteGate.Axis.TEMPERATURE).status());
        assertTrue(result.proposals().get(0).score() > hotProposal.score());
    }

    @Test
    void missingEnvironmentLeavesGatesUnverifiedAndNeverSatisfied()
    {
        Reaction direct = RouteTestSupport.reaction("rs_env_direct", "rs_env_a", "rs_env_t",
                List.of("REACTOR"), 20.0, 200.0);
        RouteSearch search = search(direct);
        RouteSearch.Result unknownEnv = search.search(RouteSearch.Query.of("rs_env_t")
                .withAvailableEquipment(Set.of("flask")));
        RouteProposal proposal = unknownEnv.proposals().get(0);

        assertEquals(RouteGate.Status.UNVERIFIED,
                gate(proposal, RouteGate.Axis.TEMPERATURE).status());
        assertEquals(RouteGate.Status.SATISFIED,
                gate(proposal, RouteGate.Axis.PRESSURE).status());
        assertEquals(RouteGate.Status.SATISFIED,
                gate(proposal, RouteGate.Axis.CATALYSTS).status());
        assertEquals(2, proposal.satisfiedGates());
        assertEquals(1, proposal.unverifiedGates());
        assertEquals(0, proposal.unsatisfiedGates());
        assertFalse(proposal.allGatesSatisfied(), "an unverified axis is not a pass");
        assertTrue(proposal.notes().stream().anyMatch(note -> note.contains("unverified")),
                "notes must explain the unverified gate: " + proposal.notes());
        assertTrue(proposal.score() < 90.0);

        RouteSearch.Result knownEnv = run(search, "rs_env_t");
        assertEquals(90.0, knownEnv.proposals().get(0).score(), 0.001);
        assertTrue(knownEnv.proposals().get(0).allGatesSatisfied());
    }

    @Test
    void pressureGateUsesSuppliedPressureAndIsUnverifiedWithoutIt()
    {
        Reaction press = RouteTestSupport.reaction("rs_gate_press", new String[]{"rs_gate_a"},
                new String[]{"rs_gate_t"},
                List.of("REACTOR"), 20.0, 200.0,
                new Reaction.Condition(0.0, 14.0, 200.0, 1000.0), List.of());
        RouteSearch search = search(press);
        RouteSearch.Query base = RouteSearch.Query.of("rs_gate_t").withAvailableEquipment(Set.of("flask"));

        RouteProposal good = search.search(base.withEnvironment(
                new RouteSearch.Environment(25.0, 300.0, Set.of()))).proposals().get(0);
        assertEquals(RouteGate.Status.SATISFIED, gate(good, RouteGate.Axis.PRESSURE).status());
        RouteProposal low = search.search(base.withEnvironment(
                new RouteSearch.Environment(25.0, 101.325, Set.of()))).proposals().get(0);
        assertEquals(RouteGate.Status.UNSATISFIED, gate(low, RouteGate.Axis.PRESSURE).status());
        RouteProposal unknown = search.search(base.withEnvironment(
                new RouteSearch.Environment(25.0, null, Set.of()))).proposals().get(0);
        assertEquals(RouteGate.Status.UNVERIFIED, gate(unknown, RouteGate.Axis.PRESSURE).status());
    }

    @Test
    void catalystGateChecksPresenceAndEmptySetMeansNonePresent()
    {
        Reaction catalysed = RouteTestSupport.reaction("rs_gate_cat", new String[]{"rs_gate_a"},
                new String[]{"rs_gate_t"},
                List.of("REACTOR"), 20.0, 200.0, null,
                List.of(new Reaction.Catalyst("rs_gate_cat_x", 5.0, 0.9)));
        RouteSearch search = search(catalysed);
        RouteSearch.Query base = RouteSearch.Query.of("rs_gate_t").withAvailableEquipment(Set.of("flask"));

        RouteProposal present = search.search(base.withEnvironment(
                new RouteSearch.Environment(25.0, 101.325, Set.of("rs_gate_cat_x")))).proposals().get(0);
        assertEquals(RouteGate.Status.SATISFIED, gate(present, RouteGate.Axis.CATALYSTS).status());
        RouteProposal absent = search.search(base.withEnvironment(
                new RouteSearch.Environment(25.0, 101.325, Set.of()))).proposals().get(0);
        assertEquals(RouteGate.Status.UNSATISFIED, gate(absent, RouteGate.Axis.CATALYSTS).status());
        assertTrue(gate(absent, RouteGate.Axis.CATALYSTS).detail().contains("rs_gate_cat_x"));
        RouteProposal unknown = search.search(base.withEnvironment(
                new RouteSearch.Environment(25.0, 101.325, null))).proposals().get(0);
        assertEquals(RouteGate.Status.UNVERIFIED, gate(unknown, RouteGate.Axis.CATALYSTS).status());
    }

    @Test
    void literatureEvidenceRanksAbovePartialDataSupport()
    {
        Reaction literature = RouteTestSupport.reaction("rs_ev_lit", new String[]{"water"},
                new String[]{"hydrogen"}, List.of("REACTOR"), 20.0, 200.0);
        Reaction partial = RouteTestSupport.reaction("rs_ev_data", new String[]{"water", "rs_ev_x"},
                new String[]{"hydrogen"}, List.of("REACTOR"), 20.0, 200.0);
        RouteSearch.Result result = run(search(literature, partial), "hydrogen");

        assertEquals(2, result.proposals().size());
        RouteProposal first = result.proposals().get(0);
        RouteProposal second = result.proposals().get(1);
        assertEquals(RouteEvidence.LITERATURE, first.evidence());
        assertEquals(RouteEvidence.DATA_SUPPORTED, second.evidence());
        assertTrue(first.score() > second.score());
        assertEquals(100.0, first.score(), 0.001);
    }

    @Test
    void estimatedAndUnknownEvidenceAreRankedBelowDataSupportedAndUnknownIsNotUpgraded()
    {
        Reaction data = RouteTestSupport.reaction("rs_ev2_data", new String[]{"water"},
                new String[]{"rs_ev2_t"}, List.of("REACTOR"), 20.0, 200.0);
        Reaction estimated = RouteTestSupport.reaction("rs_ev2_est", new String[]{"rs_ev2_y"},
                new String[]{"rs_ev2_t"}, List.of("REACTOR"), 20.0, 200.0);
        Reaction unknown = RouteTestSupport.reaction("rs_ev2_unknown", new String[]{"rs_ev2_z"},
                new String[]{"rs_ev2_t"}, List.of("REACTOR"), 20.0, 200.0);
        RouteBrowser browser = RouteBrowser.of(List.of(data, estimated, unknown));
        GibbsFeasibility gibbs = GibbsFeasibility.loadBundled();
        RouteSearch search = RouteSearch.of(browser, step -> step.reactionId().equals("rs_ev2_unknown")
                ? RouteEvidence.UNKNOWN : RouteSearch.classifyEvidence(step, gibbs));
        RouteSearch.Result result = run(search, "rs_ev2_t");

        assertEquals(3, result.proposals().size());
        assertEquals(RouteEvidence.DATA_SUPPORTED, result.proposals().get(0).evidence());
        assertEquals(RouteEvidence.ESTIMATED, result.proposals().get(1).evidence());
        RouteProposal unknownProposal = result.proposals().get(2);
        assertEquals(RouteEvidence.UNKNOWN, unknownProposal.evidence());
        assertEquals(80.0, unknownProposal.score(), 0.001);
        assertTrue(unknownProposal.notes().stream().anyMatch(note -> note.contains("not upgraded")),
                "UNKNOWN must be reported as not upgraded: " + unknownProposal.notes());
        assertTrue(result.proposals().get(0).score() > result.proposals().get(1).score());
        assertTrue(result.proposals().get(1).score() > unknownProposal.score());
    }

    @Test
    void missingEvidenceTableOrNullResolverYieldsUnknownNotStrongerEvidence()
    {
        Reaction direct = RouteTestSupport.reaction("rs_nogibbs", "rs_nogibbs_a", "rs_nogibbs_t",
                List.of("REACTOR"), 20.0, 200.0);
        RouteBrowser browser = RouteBrowser.of(List.of(direct));
        RouteSearch.Result noTable = RouteSearch.of(browser, null, null)
                .search(RouteTestSupport.satisfiedQuery("rs_nogibbs_t"));
        assertEquals(1, noTable.proposals().size());
        assertEquals(RouteEvidence.UNKNOWN, noTable.proposals().get(0).evidence());
        assertTrue(noTable.proposals().get(0).notes().stream().anyMatch(note -> note.contains("not upgraded")));

        RouteSearch.Result nullResolver = RouteSearch.of(browser, step -> null)
                .search(RouteTestSupport.satisfiedQuery("rs_nogibbs_t"));
        assertEquals(RouteEvidence.UNKNOWN, nullResolver.proposals().get(0).evidence());
        assertEquals(RouteEvidence.UNKNOWN,
                RouteSearch.classifyEvidence(RouteStep.forward(direct), null));
    }

    @Test
    void equipmentAvailabilityChangesCoverageMissingItemsAndScore()
    {
        Reaction plain = RouteTestSupport.reaction("rs_eq_plain", "rs_eq_a", "rs_eq_t",
                List.of("REACTOR"), 20.0, 200.0);
        Reaction stirred = RouteTestSupport.reaction("rs_eq_stirred", "rs_eq_a", "rs_eq_t",
                List.of("REACTOR", "MIXES"), 20.0, 200.0);
        RouteSearch search = search(plain, stirred);
        RouteSearch.Query onlyFlask = RouteTestSupport.satisfiedQuery("rs_eq_t");
        RouteSearch.Result result = search.search(onlyFlask);

        RouteProposal plainProposal = byReaction(result, "rs_eq_plain");
        RouteProposal stirredProposal = byReaction(result, "rs_eq_stirred");
        assertTrue(plainProposal.score() > stirredProposal.score());
        assertEquals(1.0, plainProposal.equipment().coverage(), 0.0001);
        assertEquals(0.5, stirredProposal.equipment().coverage(), 0.0001);
        assertEquals(List.of("magnetic_stirrer"), stirredProposal.missingEquipment());

        RouteSearch.Result both = search.search(onlyFlask.withAvailableEquipment(
                Set.of("flask", "magnetic_stirrer")));
        assertEquals(90.0, byReaction(both, "rs_eq_plain").score(), 0.001);
        assertEquals(90.0, byReaction(both, "rs_eq_stirred").score(), 0.001);
        assertTrue(byReaction(both, "rs_eq_stirred").equipment().complete());
        assertTrue(byReaction(both, "rs_eq_stirred").equipment().missing().isEmpty());
    }

    @Test
    void noRouteRawMaterialAndUnknownTargetKeepTheBrowserReason()
    {
        Reaction first = RouteTestSupport.reaction("rs_nr_first", "rs_nr_a", "rs_nr_b",
                List.of("REACTOR"), 20.0, 200.0);
        Reaction second = RouteTestSupport.reaction("rs_nr_second", "rs_nr_b", "rs_nr_t",
                List.of("REACTOR"), 20.0, 200.0);
        RouteSearch search = search(first, second);

        RouteSearch.Result capped = search.search(RouteTestSupport.satisfiedQuery("rs_nr_t").withMaxSteps(1));
        assertFalse(capped.hasProposals());
        assertTrue(capped.message().contains("no route to rs_nr_t"), capped.message());
        RouteSearch.Result raw = search.search(RouteTestSupport.satisfiedQuery("rs_nr_a"));
        assertFalse(raw.hasProposals());
        assertTrue(raw.message().contains("raw material"), raw.message());
        RouteSearch.Result unknown = search.search(RouteTestSupport.satisfiedQuery("rs_nr_missing"));
        assertFalse(unknown.hasProposals());
        assertTrue(unknown.message().contains("unknown target"), unknown.message());
    }

    @Test
    void maxRoutesCapsProposalsDeterministically()
    {
        Reaction[] reactions = new Reaction[5];
        for (int i = 0; i < reactions.length; i++)
            reactions[i] = RouteTestSupport.reaction("rs_cap_" + i, "rs_cap_a", "rs_cap_t",
                    List.of("REACTOR"), 20.0, 200.0);
        RouteSearch search = search(reactions);
        RouteSearch.Query query = RouteTestSupport.satisfiedQuery("rs_cap_t").withMaxRoutes(2);
        RouteSearch.Result first = search.search(query);
        RouteSearch.Result second = search.search(query);

        assertEquals(5, first.source().routes().size(), "browser finds all five candidates");
        assertEquals(2, first.proposals().size());
        assertEquals(keys(first), keys(second), "ranking must be deterministic");
        assertEquals(List.of("rs_cap_0", "rs_cap_1"), first.proposals().stream()
                .map(proposal -> proposal.route().key()).toList());
    }

    @Test
    void evaluateRanksAnAlreadyComputedBrowserResult()
    {
        Reaction direct = RouteTestSupport.reaction("rs_eval_direct", "rs_eval_a", "rs_eval_t",
                List.of("REACTOR"), 20.0, 200.0);
        Reaction first = RouteTestSupport.reaction("rs_eval_first", "rs_eval_a", "rs_eval_m",
                List.of("REACTOR"), 20.0, 200.0);
        Reaction second = RouteTestSupport.reaction("rs_eval_second", "rs_eval_m", "rs_eval_t",
                List.of("REACTOR"), 20.0, 200.0);
        RouteBrowser browser = RouteBrowser.of(List.of(second, first, direct));
        RouteResult source = browser.routes(RouteQuery.of("rs_eval_t").withMaxRoutes(10));
        RouteSearch.Result result = RouteSearch.of(browser).evaluate(source,
                RouteTestSupport.satisfiedQuery("rs_eval_t").withMaxRoutes(1));

        assertEquals(1, result.proposals().size());
        assertEquals("rs_eval_direct", result.proposals().get(0).steps().get(0).reactionId());
        assertEquals(source, result.source());
        assertEquals("rs_eval_t", result.target());
    }

    @Test
    void queryClampsCapsAndNormalisesEnvironmentAndEquipment()
    {
        RouteSearch.Query defaults = RouteSearch.Query.of("rs_x");
        assertEquals(RouteQuery.DEFAULT_MAX_STEPS, defaults.maxSteps());
        assertEquals(RouteQuery.DEFAULT_MAX_ROUTES, defaults.maxRoutes());
        assertEquals(RouteSearch.Environment.UNKNOWN, defaults.environment());
        assertEquals(Set.of(), defaults.availableEquipment());
        assertEquals(RouteQuery.MAX_STEPS, defaults.withMaxSteps(999).maxSteps());
        assertEquals(RouteQuery.MAX_ROUTES, defaults.withMaxRoutes(999).maxRoutes());
        assertEquals(1, defaults.withMaxSteps(0).maxSteps());
        RouteSearch.Query normalised = defaults
                .withAvailableEquipment(Set.of(" Flask ", "HEATING_MANTLE"))
                .withEnvironment(new RouteSearch.Environment(25.0, 101.325, Set.of("Water")));
        assertEquals(Set.of("flask", "heating_mantle"), normalised.availableEquipment());
        assertEquals(Set.of("water"), normalised.environment().catalysts());
        assertThrows(IllegalArgumentException.class, () -> RouteSearch.Query.of("  "));
        assertNotNull(defaults.withRawMaterials(Set.of("rs_a")).rawMaterials());
    }

    @Test
    void evidenceAndEnvironmentHelpersArePureAndTotal()
    {
        assertEquals(RouteEvidence.LITERATURE, RouteEvidence.fromToken("literature"));
        assertEquals(null, RouteEvidence.fromToken("not_a_class"));
        assertEquals(null, RouteEvidence.fromToken(null));
        assertEquals(RouteEvidence.UNKNOWN, RouteEvidence.weakest(RouteEvidence.LITERATURE, RouteEvidence.UNKNOWN));
        assertEquals(RouteEvidence.LITERATURE, RouteEvidence.weakest(RouteEvidence.LITERATURE, null));
        assertEquals(RouteEvidence.LITERATURE, RouteEvidence.weakest(null, RouteEvidence.LITERATURE));
        assertEquals(0.0, RouteEvidence.UNKNOWN.weight(), 0.0);
        assertEquals(1.0, RouteEvidence.LITERATURE.weight(), 0.0);

        RouteSearch.Environment env = new RouteSearch.Environment(80.0, 200.0, Set.of("Cat"));
        assertEquals(80.0, env.temperatureC(), 0.0);
        assertEquals(Set.of("cat"), env.catalysts());
        assertTrue(env.describe().contains("temperature=80 C"));
        assertTrue(env.describe().contains("pressure=200 kPa"));
        assertFalse(RouteSearch.Environment.UNKNOWN.temperatureKnown());
        assertFalse(RouteSearch.Environment.UNKNOWN.pressureKnown());
        assertFalse(RouteSearch.Environment.UNKNOWN.catalystsKnown());
        assertTrue(RouteSearch.Environment.UNKNOWN.describe().contains("UNKNOWN"));
        double nan = Double.NaN;
        assertFalse(new RouteSearch.Environment(nan, nan, Set.of()).temperatureKnown());
    }
}
