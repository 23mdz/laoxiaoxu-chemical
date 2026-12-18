package com.chemical.reaction.route;

import java.util.ArrayList;
import java.util.List;

/**
 * V16 one ranked candidate route: the ordered kinetic steps, the condition
 * gates that were evaluated, a 0..100 score, the scientific credibility class
 * and human-readable notes.
 *
 * <p>{@code score} combines the four documented factors of
 * {@link RouteSearch}: step count, condition satisfaction, scientific
 * credibility and equipment availability. An unverified gate is not counted as
 * satisfied and an UNKNOWN evidence class contributes zero credibility.</p>
 *
 * @param target            substance the route makes
 * @param route             computed route (steps in dependency order)
 * @param steps             convenience copy of {@code route.steps()}
 * @param gates             condition gates of all steps, in step order
 * @param score             ranking score in 0..100
 * @param evidence          weakest scientific-credibility class of the route
 * @param notes             structured human-readable notes
 * @param equipment         route-to-equipment advice for the supplied availability
 * @param satisfiedGates    number of SATISFIED gates
 * @param unsatisfiedGates  number of UNSATISFIED gates
 * @param unverifiedGates   number of UNVERIFIED gates
 */
public record RouteProposal(
        String target,
        Route route,
        List<RouteStep> steps,
        List<RouteGate> gates,
        double score,
        RouteEvidence evidence,
        List<String> notes,
        RouteEquipment.Advice equipment,
        int satisfiedGates,
        int unsatisfiedGates,
        int unverifiedGates)
{
    public RouteProposal
    {
        if (target == null || target.isBlank()) throw new IllegalArgumentException("target required");
        if (route == null) throw new IllegalArgumentException("route required");
        steps = steps == null ? route.steps() : List.copyOf(steps);
        gates = gates == null ? List.of() : List.copyOf(gates);
        if (!Double.isFinite(score) || score < 0.0 || score > 100.0)
            throw new IllegalArgumentException("score must be finite and in 0..100, got " + score);
        evidence = evidence == null ? RouteEvidence.UNKNOWN : evidence;
        notes = notes == null ? List.of() : List.copyOf(notes);
        if (equipment == null)
            equipment = RouteEquipment.advice(route, java.util.Set.of());
        if (satisfiedGates < 0 || unsatisfiedGates < 0 || unverifiedGates < 0)
            throw new IllegalArgumentException("gate counts must not be negative");
    }

    public int stepCount()
    {
        return route.stepCount();
    }

    /** True when every gate was evaluated and satisfied (no unverified axis). */
    public boolean allGatesSatisfied()
    {
        return satisfiedGates == gates.size() && unsatisfiedGates == 0 && unverifiedGates == 0;
    }

    /** Required equipment ids that the supplied availability lacks. */
    public List<String> missingEquipment()
    {
        return equipment.missingIds();
    }

    /** One-line identity summary, e.g. {@code "A -> R1 -> C"}. */
    public String summaryText()
    {
        return RouteReport.summary(route);
    }

    /** Steps as a flat list, used by tests and report code. */
    public List<RouteStep> stepList()
    {
        return new ArrayList<>(steps);
    }
}
