package com.chemical.reaction.route;

import com.chemical.reaction.Reaction;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V16 structured text report: score/evidence/gates/equipment/missing/notes and
 * the multi-route equipment comparison. Pure formatting, no server needed.
 */
class RouteSearchReportTest
{
    private static RouteSearch.Result result(boolean withEquipment)
    {
        Reaction room = RouteTestSupport.reaction("rs_rep_room", "rs_rep_a", "rs_rep_t",
                List.of("REACTOR"), 20.0, 200.0);
        Reaction hot = RouteTestSupport.reaction("rs_rep_hot", "rs_rep_a", "rs_rep_t",
                List.of("REACTOR"), 500.0, 800.0);
        Reaction stirred = RouteTestSupport.reaction("rs_rep_stirred", "rs_rep_a", "rs_rep_t",
                List.of("REACTOR", "MIXES"), 20.0, 200.0);
        RouteSearch search = RouteSearch.of(RouteBrowser.of(List.of(room, hot, stirred)));
        RouteSearch.Query query = RouteTestSupport.satisfiedQuery("rs_rep_t");
        if (!withEquipment) query = query.withAvailableEquipment(Set.of());
        return search.search(query);
    }

    private static String join(List<String> lines)
    {
        return String.join("\n", lines);
    }

    @Test
    void linesCarryHeaderQueryScoreEvidenceGatesAndEquipment()
    {
        List<String> lines = RouteSearchReport.lines(result(true), 3);
        String all = join(lines);
        assertTrue(lines.get(0).contains("route search for rs_rep_t: 3 candidate(s)"), lines.get(0));
        assertTrue(lines.get(1).startsWith("query: maxSteps=4"), lines.get(1));
        assertTrue(lines.get(1).contains("environment: temperature=25 C, pressure="), lines.get(1));
        assertTrue(lines.get(1).contains("catalysts=none"), lines.get(1));
        assertTrue(all.contains("route 1: score=90.00 evidence=ESTIMATED steps=1 gates=3/3"), all);
        assertTrue(all.contains("status: satisfied=3, unsatisfied=0, unverified=0"), all);
        assertTrue(all.contains("path: rs_rep_room -> rs_rep_t"), all);
        assertTrue(all.contains("raw materials: rs_rep_a"), all);
        assertTrue(all.contains("step 1: rs_rep_a 10 g -> rs_rep_room -> rs_rep_t 10 g"), all);
        assertTrue(all.contains("gate: step=rs_rep_room axis=TEMPERATURE status=SATISFIED"), all);
        assertTrue(all.contains("gate: step=rs_rep_hot axis=TEMPERATURE status=UNSATISFIED"), all);
        assertTrue(all.contains("equipment: flask x1"), all);
        assertTrue(all.contains("equipment missing: none"), all);
        assertTrue(all.contains("equipment coverage: 100%"), all);
        assertTrue(all.contains("note: "), all);
    }

    @Test
    void missingEquipmentNotesAndAvailabilityArePrinted()
    {
        List<String> lines = RouteSearchReport.lines(result(false), 3);
        String all = join(lines);
        assertTrue(all.contains("available equipment=none supplied"), all);
        assertTrue(all.contains("equipment missing: flask x1"), all);
        assertTrue(all.contains("equipment coverage: 0%"), all);
        assertTrue(all.contains("note: no available equipment supplied"), all);
        assertTrue(all.contains("note: missing equipment: flask"), all);
        assertTrue(all.contains("gate: step=rs_rep_hot axis=TEMPERATURE status=UNSATISFIED"), all);
        // the stirred route needs equipment that nothing supplied
        assertTrue(all.contains("equipment missing: flask x1, magnetic_stirrer x1"), all);
    }

    @Test
    void maxProposalsCapsPrintedRoutesAndZeroPrintsOnlyTheHeader()
    {
        RouteSearch.Result result = result(true);
        List<String> one = RouteSearchReport.lines(result, 1);
        assertTrue(join(one).contains("route 1:"));
        assertFalse(join(one).contains("route 2:"));
        assertTrue(join(one).contains("... 2 more candidate(s) not shown"));

        List<String> none = RouteSearchReport.lines(result, 0);
        assertTrue(none.size() == 2, "only message and query lines: " + none);
        assertFalse(join(none).contains("route 1"));
    }

    @Test
    void noRouteResultExplainsWhyAndHasNoRouteBody()
    {
        Reaction direct = RouteTestSupport.reaction("rs_rep_only", "rs_rep_a", "rs_rep_t",
                List.of("REACTOR"), 20.0, 200.0);
        RouteSearch search = RouteSearch.of(RouteBrowser.of(List.of(direct)));
        RouteSearch.Result missing = search.search(RouteTestSupport.satisfiedQuery("rs_rep_missing"));
        List<String> lines = RouteSearchReport.lines(missing, 3);
        assertTrue(lines.get(0).contains("unknown target rs_rep_missing"), lines.get(0));
        assertTrue(lines.get(1).startsWith("query: "), lines.get(1));
        assertFalse(join(lines).contains("route 1"));
        assertTrue(RouteSearchReport.lines(null, 3).isEmpty());
    }

    @Test
    void equipmentLinesCompareRequiredMissingCommonAndUnion()
    {
        RouteSearch.Result result = result(true);
        List<String> lines = RouteSearchReport.equipmentLines(result, 3);
        String all = join(lines);
        assertTrue(lines.get(0).contains("equipment comparison for rs_rep_t: 3 candidate(s)"),
                lines.get(0));
        assertTrue(lines.get(0).contains("available=flask"), lines.get(0));
        assertTrue(all.contains("route 1: score=90.00 steps=1 required=flask x1 missing=none coverage=100%"), all);
        assertTrue(all.contains("route 3: score=70.00 steps=1 required=flask x1, heating_mantle x1"
                + " missing=heating_mantle x1 coverage=50%"), all);
        assertTrue(all.contains("common equipment: flask x1"), all);
        assertTrue(all.contains("union equipment: flask x1, heating_mantle x1, magnetic_stirrer x1"), all);
        assertTrue(all.contains("missing on every route: none"), all);
    }

    @Test
    void equipmentLinesShowSharedMissingItemsAndNoRouteFallback()
    {
        RouteSearch.Result result = result(false);
        String all = join(RouteSearchReport.equipmentLines(result, 3));
        assertTrue(all.contains("available=none supplied"), all);
        assertTrue(all.contains("common equipment: flask x1"), all);
        assertTrue(all.contains("missing on every route: flask"), all);
        assertTrue(all.contains("route 1: score=70.00 steps=1 required=flask x1 missing=flask x1 coverage=0%"),
                all);

        Reaction direct = RouteTestSupport.reaction("rs_rep_only", "rs_rep_a", "rs_rep_t",
                List.of("REACTOR"), 20.0, 200.0);
        RouteSearch search = RouteSearch.of(RouteBrowser.of(List.of(direct)));
        RouteSearch.Result missing = search.search(RouteTestSupport.satisfiedQuery("rs_rep_missing"));
        List<String> fallback = RouteSearchReport.equipmentLines(missing, 3);
        assertTrue(fallback.get(0).contains("unknown target rs_rep_missing"), fallback.get(0));
        assertFalse(join(fallback).contains("route 1"));
        assertTrue(RouteSearchReport.equipmentLines(null, 3).isEmpty());
    }

    @Test
    void queryLineDescribesExplicitRawMaterialsAndAvailability()
    {
        RouteSearch.Query query = RouteSearch.Query.of("target")
                .withRawMaterials(Set.of("water", "hydrogen"))
                .withAvailableEquipment(Set.of("flask", "condenser"));
        String line = RouteSearchReport.queryLine(query);
        assertTrue(line.contains("raw materials=hydrogen,water"), line);
        assertTrue(line.contains("available equipment=condenser,flask"), line);
        assertTrue(RouteSearchReport.queryLine(null).equals("query: none"));
    }
}
