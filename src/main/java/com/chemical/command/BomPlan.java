package com.chemical.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * V10.6: dry-run bill of materials for one {@link FlowsheetPlan.Plan}.
 *
 * <p>The class compares the apparatus the planned route asks for with what the
 * caller already owns ({@code family id -> count}) and renders one line per
 * shortfall. Nothing is bought, crafted or placed: the output is text only, so
 * the command is read-only and the JUnit tests need no world.</p>
 *
 * <p>An owned count above the requirement absorbs it; a family the map does not
 * mention counts as zero owned, which is how an unknown device surfaces. A plan
 * with no equipment (and a null plan, i.e. no route) has nothing missing and
 * reports {@value #COMPLETE}.</p>
 */
public final class BomPlan
{
    /** The single line printed when every requirement is covered. */
    public static final String COMPLETE = "齐套";
    /** Prefix of one shortfall line: {@code 缺 <id> xN}. */
    public static final String MISSING_PREFIX = "缺 ";

    /** One requirement compared with the owned count. */
    public record Shortfall(String id, int required, int owned, int missing)
    {
        public Shortfall
        {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("equipment id required");
            if (required <= 0) throw new IllegalArgumentException("required count must be positive: " + id);
            if (owned < 0) throw new IllegalArgumentException("owned count must not be negative: " + id);
            if (missing < 0) throw new IllegalArgumentException("missing count must not be negative: " + id);
        }
    }

    private BomPlan()
    {
    }

    /**
     * Requirements the owned apparatus does not cover, in the deterministic
     * order of {@link FlowsheetPlan.Plan#equipment()}.
     */
    public static List<Shortfall> shortfalls(FlowsheetPlan.Plan plan,
                                             Map<String, Integer> ownedApparatus)
    {
        if (plan == null) return List.of();
        Map<String, Integer> owned = ownedApparatus == null ? Map.of() : ownedApparatus;
        List<Shortfall> out = new ArrayList<>();
        for (FlowsheetPlan.Equipment equipment : plan.equipment())
        {
            Integer count = owned.get(equipment.id());
            int have = count == null ? 0 : Math.max(0, count);
            int missing = Math.max(0, equipment.count() - have);
            if (missing > 0)
                out.add(new Shortfall(equipment.id(), equipment.count(), have, missing));
        }
        return List.copyOf(out);
    }

    /**
     * Plain-text BOM lines: one {@code 缺 <id> xN} per shortfall, or the single
     * {@value #COMPLETE} line when nothing is missing.
     */
    public static List<String> lines(FlowsheetPlan.Plan plan,
                                     Map<String, Integer> ownedApparatus)
    {
        List<Shortfall> shortfalls = shortfalls(plan, ownedApparatus);
        if (shortfalls.isEmpty()) return List.of(COMPLETE);
        List<String> lines = new ArrayList<>(shortfalls.size());
        for (Shortfall shortfall : shortfalls)
            lines.add(MISSING_PREFIX + shortfall.id() + " x" + shortfall.missing());
        return List.copyOf(lines);
    }
}
