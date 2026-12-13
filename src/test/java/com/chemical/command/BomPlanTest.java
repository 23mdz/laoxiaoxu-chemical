package com.chemical.command;

import com.chemical.reaction.route.Route;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V10.6: the dry-run bill of materials compared with the owned apparatus.
 *
 * <p>Pure text: the plan carries the requirement (the aggregation itself is
 * covered by {@code FlowsheetPlanTest}) and the map carries what the caller
 * owns, so these tests need no world or player.</p>
 */
class BomPlanTest
{
    private static FlowsheetPlan.Plan plan(FlowsheetPlan.Equipment... equipment)
    {
        Route route = Route.of("bom-target", List.of());
        return new FlowsheetPlan.Plan("bom-target", route, List.of(equipment));
    }

    private static FlowsheetPlan.Equipment need(String id, int count)
    {
        return new FlowsheetPlan.Equipment(id, count);
    }

    @Test
    void zeroMissingReportsComplete()
    {
        FlowsheetPlan.Plan plan = plan(need("flask", 1), need("condenser", 2));
        List<String> lines = BomPlan.lines(plan, Map.of("flask", 1, "condenser", 2));
        assertEquals(List.of(BomPlan.COMPLETE), lines);
        assertTrue(BomPlan.shortfalls(plan, Map.of("flask", 1, "condenser", 2)).isEmpty());
    }

    @Test
    void ownedSurplusStaysComplete()
    {
        FlowsheetPlan.Plan plan = plan(need("flask", 2));
        assertEquals(List.of(BomPlan.COMPLETE), BomPlan.lines(plan, Map.of("flask", 5)));
    }

    @Test
    void oneMissingReportsItsShortfall()
    {
        FlowsheetPlan.Plan plan = plan(need("flask", 2));
        List<BomPlan.Shortfall> shortfalls = BomPlan.shortfalls(plan, Map.of("flask", 1));
        assertEquals(1, shortfalls.size());
        BomPlan.Shortfall shortfall = shortfalls.get(0);
        assertEquals("flask", shortfall.id());
        assertEquals(2, shortfall.required());
        assertEquals(1, shortfall.owned());
        assertEquals(1, shortfall.missing());
        assertEquals(List.of("缺 flask x1"), BomPlan.lines(plan, Map.of("flask", 1)));
    }

    @Test
    void severalMissingKeepThePlanOrder()
    {
        FlowsheetPlan.Plan plan = plan(need("condenser", 2), need("flask", 3));
        List<String> lines = BomPlan.lines(plan, Map.of("flask", 1));
        assertEquals(List.of("缺 condenser x2", "缺 flask x2"), lines);
        assertEquals(2, BomPlan.shortfalls(plan, Map.of("flask", 1)).size());
    }

    @Test
    void unknownDeviceCountsAsZeroOwned()
    {
        FlowsheetPlan.Plan plan = plan(need("electrolysis_cell", 1), need("flask", 1));
        List<String> lines = BomPlan.lines(plan, Map.of("flask", 1));
        assertEquals(List.of("缺 electrolysis_cell x1"), lines);
        BomPlan.Shortfall shortfall = BomPlan.shortfalls(plan, Map.of("flask", 1)).get(0);
        assertEquals(0, shortfall.owned());
        assertEquals(1, shortfall.missing());
    }

    @Test
    void emptyPlanReportsComplete()
    {
        FlowsheetPlan.Plan plan = plan();
        assertTrue(plan.equipment().isEmpty());
        assertEquals(List.of(BomPlan.COMPLETE), BomPlan.lines(plan, Map.of()));
        assertEquals(List.of(BomPlan.COMPLETE), BomPlan.lines(plan, null));
    }

    @Test
    void nullPlanReportsComplete()
    {
        assertEquals(List.of(BomPlan.COMPLETE), BomPlan.lines(null, Map.of("flask", 1)));
        assertTrue(BomPlan.shortfalls(null, Map.of()).isEmpty());
    }

    @Test
    void nullOwnedMapCountsEverythingAsMissing()
    {
        FlowsheetPlan.Plan plan = plan(need("flask", 1));
        assertEquals(List.of("缺 flask x1"), BomPlan.lines(plan, null));
    }

    @Test
    void negativeOwnedCountIsTreatedAsZero()
    {
        FlowsheetPlan.Plan plan = plan(need("flask", 1));
        assertEquals(List.of("缺 flask x1"), BomPlan.lines(plan, Map.of("flask", -3)));
    }

    @Test
    void shortfallRejectsImpossibleNumbers()
    {
        assertThrows(IllegalArgumentException.class, () -> new BomPlan.Shortfall("", 1, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new BomPlan.Shortfall("flask", 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new BomPlan.Shortfall("flask", 1, -1, 2));
        assertThrows(IllegalArgumentException.class, () -> new BomPlan.Shortfall("flask", 1, 0, -1));
    }
}
