package com.chemical.reaction.route;

import com.chemical.core.thermo.impl.GibbsFeasibility;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * V16 target-to-route search.
 *
 * <p>Pure Java over the existing {@link RouteBrowser}: the browser enumerates
 * the routes of the open reaction network and this class ranks the candidates
 * by four documented factors instead of returning only the shortest one:</p>
 * <ol>
 *   <li><b>step count</b> - a shorter route scores higher;</li>
 *   <li><b>condition satisfaction</b> - temperature, pressure and catalyst
 *       gates evaluated against the caller's {@link Environment}; an axis the
 *       caller did not supply is UNVERIFIED and never counted as satisfied;</li>
 *   <li><b>scientific credibility</b> - LITERATURE / DATA_SUPPORTED /
 *       ESTIMATED / UNKNOWN; a route is only as credible as its weakest step
 *       and UNKNOWN contributes zero;</li>
 *   <li><b>equipment availability</b> - the route's apparatus requirement
 *       ({@link RouteEquipment}) measured against the caller's available
 *       equipment ids.</li>
 * </ol>
 *
 * <p>The weights are fixed and public ({@link #STEP_WEIGHT} etc.), the search
 * is deterministic and the browser's own cap/truncation flag is preserved. No
 * route, score or evidence value is invented: everything is derived from the
 * step data and the caller's environment.</p>
 */
public final class RouteSearch
{
    /** Maximum score contribution of the step count factor. */
    public static final double STEP_WEIGHT = 30.0;
    /** Maximum score contribution of the condition satisfaction factor. */
    public static final double CONDITION_WEIGHT = 30.0;
    /** Maximum score contribution of the scientific credibility factor. */
    public static final double EVIDENCE_WEIGHT = 20.0;
    /** Maximum score contribution of the equipment availability factor. */
    public static final double EQUIPMENT_WEIGHT = 20.0;

    /** Evidence resolver injected into the search (tests, custom data packs). */
    public interface EvidenceResolver
    {
        /** Classifies one step; returning null is treated as UNKNOWN. */
        RouteEvidence classify(RouteStep step);
    }

    /**
     * Condition environment the caller can provide. A null temperature or
     * pressure, or a null catalyst set, means "not supplied" and yields
     * UNVERIFIED gates instead of an assumed pass. An empty catalyst set means
     * "supplied and no catalyst is present".
     */
    public record Environment(Double temperatureC, Double pressureKpa, Set<String> catalysts)
    {
        /** Nothing supplied: every axis is unverified. */
        public static final Environment UNKNOWN = new Environment(null, null, null);

        public Environment
        {
            if (temperatureC != null && !Double.isFinite(temperatureC)) temperatureC = null;
            if (pressureKpa != null && !Double.isFinite(pressureKpa)) pressureKpa = null;
            if (catalysts != null)
            {
                Set<String> clean = new TreeSet<>();
                for (String id : catalysts)
                    if (id != null && !id.isBlank()) clean.add(id.trim().toLowerCase(Locale.ROOT));
                catalysts = Collections.unmodifiableSet(clean);
            }
        }

        public boolean temperatureKnown()
        {
            return temperatureC != null;
        }

        public boolean pressureKnown()
        {
            return pressureKpa != null;
        }

        public boolean catalystsKnown()
        {
            return catalysts != null;
        }

        public Environment withTemperature(double celsius)
        {
            return new Environment(celsius, pressureKpa, catalysts);
        }

        public Environment withPressure(double kpa)
        {
            return new Environment(temperatureC, kpa, catalysts);
        }

        public Environment withCatalysts(Collection<String> ids)
        {
            return new Environment(temperatureC, pressureKpa,
                    ids == null ? null : new LinkedHashSet<>(ids));
        }

        /** Compact structured description, UNKNOWN for every axis not supplied. */
        public String describe()
        {
            String temperature = temperatureC == null ? "UNKNOWN" : number(temperatureC) + " C";
            String pressure = pressureKpa == null ? "UNKNOWN" : number(pressureKpa) + " kPa";
            String catalyst = catalysts == null
                    ? "UNKNOWN" : (catalysts.isEmpty() ? "none" : String.join("/", catalysts));
            return "temperature=" + temperature + ", pressure=" + pressure + ", catalysts=" + catalyst;
        }

        private static String number(double value)
        {
            if (value == Math.rint(value) && Math.abs(value) < 1.0e9)
                return Long.toString((long) value);
            return String.format(Locale.ROOT, "%.2f", value);
        }
    }

    /**
     * One target query.
     *
     * @param target             substance to make
     * @param maxSteps           maximum kinetic steps (1..{@link RouteQuery#MAX_STEPS})
     * @param maxRoutes          maximum proposals returned (1..{@link RouteQuery#MAX_ROUTES})
     * @param rawMaterials       authoritative raw materials; empty = derive from the network
     * @param environment        conditions the caller can provide
     * @param availableEquipment equipment ids the caller can provide; empty = none supplied
     */
    public record Query(
            String target,
            int maxSteps,
            int maxRoutes,
            Set<String> rawMaterials,
            Environment environment,
            Set<String> availableEquipment)
    {
        public Query
        {
            if (target == null || target.isBlank()) throw new IllegalArgumentException("target required");
            target = target.trim();
            maxSteps = Math.max(1, Math.min(RouteQuery.MAX_STEPS, maxSteps));
            maxRoutes = Math.max(1, Math.min(RouteQuery.MAX_ROUTES, maxRoutes));
            rawMaterials = rawMaterials == null ? Set.of()
                    : Collections.unmodifiableSet(new TreeSet<>(rawMaterials));
            environment = environment == null ? Environment.UNKNOWN : environment;
            Set<String> clean = new TreeSet<>();
            if (availableEquipment != null)
                for (String id : availableEquipment)
                    if (id != null && !id.isBlank()) clean.add(id.trim().toLowerCase(Locale.ROOT));
            availableEquipment = Collections.unmodifiableSet(clean);
        }

        public static Query of(String target)
        {
            return new Query(target, RouteQuery.DEFAULT_MAX_STEPS, RouteQuery.DEFAULT_MAX_ROUTES,
                    Set.of(), Environment.UNKNOWN, Set.of());
        }

        public Query withMaxSteps(int steps)
        {
            return new Query(target, steps, maxRoutes, rawMaterials, environment, availableEquipment);
        }

        public Query withMaxRoutes(int routes)
        {
            return new Query(target, maxSteps, routes, rawMaterials, environment, availableEquipment);
        }

        public Query withRawMaterials(Collection<String> substances)
        {
            return new Query(target, maxSteps, maxRoutes,
                    substances == null ? Set.of() : Set.copyOf(substances), environment, availableEquipment);
        }

        public Query withEnvironment(Environment value)
        {
            return new Query(target, maxSteps, maxRoutes, rawMaterials,
                    value == null ? Environment.UNKNOWN : value, availableEquipment);
        }

        public Query withAvailableEquipment(Collection<String> ids)
        {
            return new Query(target, maxSteps, maxRoutes, rawMaterials, environment,
                    ids == null ? Set.of() : Set.copyOf(ids));
        }
    }

    /**
     * Search result: the underlying browser result plus ranked proposals. When
     * the browser found no route the proposals are empty and {@link #message()}
     * is the browser's precise reason.
     */
    public record Result(Query query, RouteResult source, List<RouteProposal> proposals)
    {
        public Result
        {
            if (query == null) throw new IllegalArgumentException("query required");
            if (source == null) throw new IllegalArgumentException("source required");
            proposals = proposals == null ? List.of() : List.copyOf(proposals);
        }

        public String target()
        {
            return query.target();
        }

        public boolean hasProposals()
        {
            return !proposals.isEmpty();
        }

        /** Structured one-line summary, or the browser's no-route reason. */
        public String message()
        {
            if (proposals.isEmpty()) return source.message();
            return "route search for " + query.target() + ": " + proposals.size() + " candidate(s)"
                    + (source.truncated() ? " (capped)" : "");
        }
    }

    private final RouteBrowser browser;
    private final GibbsFeasibility gibbs;
    private final EvidenceResolver resolver;

    private RouteSearch(RouteBrowser browser, GibbsFeasibility gibbs, EvidenceResolver resolver)
    {
        if (browser == null) throw new IllegalArgumentException("browser required");
        this.browser = browser;
        this.gibbs = gibbs;
        this.resolver = resolver == null
                ? step -> classifyEvidence(step, this.gibbs) : resolver;
    }

    /** Search over the currently registered reactions with the bundled Gibbs evidence table. */
    public static RouteSearch fromRegistry()
    {
        return of(RouteBrowser.fromRegistry());
    }

    /** Search over an explicit browser using the bundled Gibbs evidence table. */
    public static RouteSearch of(RouteBrowser browser)
    {
        return of(browser, bundledGibbs(), null);
    }

    /** Search with a custom evidence resolver (the Gibbs table still backs the default). */
    public static RouteSearch of(RouteBrowser browser, EvidenceResolver resolver)
    {
        return of(browser, bundledGibbs(), resolver);
    }

    /** Search with an explicit Gibbs table and optional resolver; null resolver uses the table. */
    public static RouteSearch of(RouteBrowser browser, GibbsFeasibility gibbs, EvidenceResolver resolver)
    {
        return new RouteSearch(browser, gibbs, resolver);
    }

    /**
     * Default step evidence from the bundled Gibbs formation table:
     * all-literate participants are LITERATURE, any literature or sourced
     * formation support is DATA_SUPPORTED, no known formation value is
     * ESTIMATED and a missing table/step is UNKNOWN. It never upgrades a missing
     * value to a known class.
     */
    public static RouteEvidence classifyEvidence(RouteStep step, GibbsFeasibility table)
    {
        if (step == null || table == null) return RouteEvidence.UNKNOWN;
        Set<String> participants = new LinkedHashSet<>();
        for (String id : step.inputIds()) if (id != null && !id.isBlank()) participants.add(id);
        for (String id : step.outputIds()) if (id != null && !id.isBlank()) participants.add(id);
        if (participants.isEmpty()) return RouteEvidence.UNKNOWN;
        int literature = 0;
        int known = 0;
        for (String participant : participants)
        {
            Optional<GibbsFeasibility.FormationData> formation = table.find(participant);
            if (formation.isEmpty() || !formation.get().known()) continue;
            known++;
            if (formation.get().confidence() == GibbsFeasibility.Confidence.LITERATURE) literature++;
        }
        if (literature == participants.size()) return RouteEvidence.LITERATURE;
        if (literature > 0 || known > 0) return RouteEvidence.DATA_SUPPORTED;
        return RouteEvidence.ESTIMATED;
    }

    /** Runs the browser and ranks every candidate route; never returns null. */
    public Result search(Query query)
    {
        if (query == null) throw new IllegalArgumentException("query required");
        // Ask the browser for more candidates than we return: ranking by score
        // may prefer a slightly longer route with satisfied conditions or known
        // equipment over the shortest one. The browser still enforces its own
        // step/node caps and exposes truncation.
        int candidateLimit = Math.min(RouteQuery.MAX_ROUTES, Math.max(query.maxRoutes() * 5, 20));
        RouteQuery routeQuery = new RouteQuery(query.target(), query.maxSteps(), candidateLimit,
                query.rawMaterials(), RouteFilter.ANY);
        return evaluate(browser.routes(routeQuery), query);
    }

    /**
     * Ranks routes from an already-computed browser result. Used by JEI, which
     * already enumerates interesting targets, so the network is not searched
     * twice.
     */
    public Result evaluate(RouteResult source, Query query)
    {
        if (source == null) throw new IllegalArgumentException("source required");
        if (query == null) throw new IllegalArgumentException("query required");
        List<RouteProposal> proposals = new ArrayList<>();
        for (Route route : source.routes())
            proposals.add(propose(route, query.environment(), query.availableEquipment(), source.truncated()));
        proposals.sort(Comparator
                .comparingDouble(RouteProposal::score).reversed()
                .thenComparingInt(RouteProposal::stepCount)
                .thenComparing(proposal -> proposal.evidence().rank(), Comparator.reverseOrder())
                .thenComparing(proposal -> proposal.route().key()));
        if (proposals.size() > query.maxRoutes())
            proposals = new ArrayList<>(proposals.subList(0, query.maxRoutes()));
        return new Result(query, source, proposals);
    }

    /** Evaluates one route against the supplied environment and equipment availability. */
    public RouteProposal propose(Route route, Environment environment, Set<String> availableEquipment)
    {
        return propose(route, environment, availableEquipment, false);
    }

    private RouteProposal propose(Route route, Environment environment, Set<String> availableEquipment,
                                  boolean truncated)
    {
        if (route == null) throw new IllegalArgumentException("route required");
        Environment env = environment == null ? Environment.UNKNOWN : environment;
        List<RouteGate> gates = new ArrayList<>();
        RouteEvidence evidence = RouteEvidence.LITERATURE;
        for (RouteStep step : route.steps())
        {
            gates.add(temperatureGate(step, env));
            gates.add(pressureGate(step, env));
            gates.add(catalystGate(step, env));
            RouteEvidence stepEvidence = resolver.classify(step);
            evidence = RouteEvidence.weakest(evidence, stepEvidence == null ? RouteEvidence.UNKNOWN : stepEvidence);
        }
        if (route.steps().isEmpty()) evidence = RouteEvidence.UNKNOWN;

        int satisfied = 0;
        int unsatisfied = 0;
        int unverified = 0;
        for (RouteGate gate : gates)
        {
            switch (gate.status())
            {
                case SATISFIED -> satisfied++;
                case UNSATISFIED -> unsatisfied++;
                case UNVERIFIED -> unverified++;
            }
        }
        RouteEquipment.Advice equipment = RouteEquipment.advice(route, availableEquipment);
        double stepScore = 1.0 / Math.max(1, route.stepCount());
        double conditionScore = gates.isEmpty() ? 1.0 : (double) satisfied / gates.size();
        double equipmentScore = equipment.coverage();
        double score = STEP_WEIGHT * stepScore
                + CONDITION_WEIGHT * conditionScore
                + EVIDENCE_WEIGHT * evidence.weight()
                + EQUIPMENT_WEIGHT * equipmentScore;
        score = Math.round(score * 100.0) / 100.0;

        List<String> notes = new ArrayList<>();
        if (evidence == RouteEvidence.UNKNOWN)
            notes.add("scientific credibility UNKNOWN: not upgraded; credibility weight 0");
        else
            notes.add("scientific credibility " + evidence.token() + " (weakest step)");
        if (unverified > 0)
            notes.add(unverified + " gate(s) unverified: missing environment data is not counted as satisfied");
        if (unsatisfied > 0) notes.add(unsatisfied + " gate(s) unsatisfied");
        if (!equipment.required().isEmpty() && availableEquipment != null && availableEquipment.isEmpty())
            notes.add("no available equipment supplied: all required items are listed missing");
        if (!equipment.missing().isEmpty())
        {
            List<String> ids = new ArrayList<>();
            for (RouteEquipment.Item item : equipment.missing()) ids.add(item.id());
            notes.add("missing equipment: " + String.join(", ", ids));
        }
        else if (!equipment.required().isEmpty())
        {
            notes.add("all required equipment supplied");
        }
        if (truncated) notes.add("route search hit a cap; candidates may be incomplete");

        return new RouteProposal(route.target(), route, route.steps(), gates, score, evidence, notes,
                equipment, satisfied, unsatisfied, unverified);
    }

    private static RouteGate temperatureGate(RouteStep step, Environment env)
    {
        RouteConditions conditions = step.conditions();
        if (env.temperatureC() == null)
            return new RouteGate(step.displayId(), RouteGate.Axis.TEMPERATURE,
                    conditions.restrictsTemperature()
                            ? RouteGate.Status.UNVERIFIED : RouteGate.Status.SATISFIED,
                    conditions.restrictsTemperature() ? "temperature not provided" : "no declared temperature window");
        double actual = env.temperatureC();
        boolean ok = conditions.allowsTemperature(actual);
        return new RouteGate(step.displayId(), RouteGate.Axis.TEMPERATURE,
                ok ? RouteGate.Status.SATISFIED : RouteGate.Status.UNSATISFIED,
                conditions.restrictsTemperature()
                        ? "at " + number(actual) + " C " + (ok ? "within " : "outside ")
                                + range(conditions.minTemperatureC(), conditions.maxTemperatureC()) + " C"
                        : "at " + number(actual) + " C (no declared temperature window)");
    }

    private static RouteGate pressureGate(RouteStep step, Environment env)
    {
        RouteConditions conditions = step.conditions();
        if (!conditions.restrictsPressure())
            return new RouteGate(step.displayId(), RouteGate.Axis.PRESSURE,
                    RouteGate.Status.SATISFIED, "no declared pressure window");
        if (env.pressureKpa() == null)
            return new RouteGate(step.displayId(), RouteGate.Axis.PRESSURE,
                    RouteGate.Status.UNVERIFIED, "pressure not provided");
        double actual = env.pressureKpa();
        boolean ok = actual >= conditions.minPressureKpa() && actual <= conditions.maxPressureKpa();
        return new RouteGate(step.displayId(), RouteGate.Axis.PRESSURE,
                ok ? RouteGate.Status.SATISFIED : RouteGate.Status.UNSATISFIED,
                "at " + number(actual) + " kPa " + (ok ? "within " : "outside ")
                        + range(conditions.minPressureKpa(), conditions.maxPressureKpa()) + " kPa");
    }

    private static RouteGate catalystGate(RouteStep step, Environment env)
    {
        List<String> required = step.catalystIds();
        if (required.isEmpty())
            return new RouteGate(step.displayId(), RouteGate.Axis.CATALYSTS,
                    RouteGate.Status.SATISFIED, "no catalyst required");
        if (env.catalysts() == null)
            return new RouteGate(step.displayId(), RouteGate.Axis.CATALYSTS,
                    RouteGate.Status.UNVERIFIED, "catalyst inventory not provided");
        List<String> missing = new ArrayList<>();
        for (String id : required)
            if (!env.catalysts().contains(id.toLowerCase(Locale.ROOT))) missing.add(id);
        return new RouteGate(step.displayId(), RouteGate.Axis.CATALYSTS,
                missing.isEmpty() ? RouteGate.Status.SATISFIED : RouteGate.Status.UNSATISFIED,
                missing.isEmpty() ? "required catalyst(s) present" : "missing catalyst(s) " + String.join(", ", missing));
    }

    private static String range(double min, double max)
    {
        String lower = min <= 0.0 ? "0" : number(min);
        String upper = max >= Double.MAX_VALUE ? "unbounded" : number(max);
        return lower + ".." + upper;
    }

    private static String number(double value)
    {
        if (value == Math.rint(value) && Math.abs(value) < 1.0e9)
            return Long.toString((long) value);
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static GibbsFeasibility bundledGibbs()
    {
        try
        {
            return GibbsFeasibility.loadBundled();
        }
        catch (RuntimeException e)
        {
            // missing table = no evidence; callers still get honest UNKNOWN/ESTIMATED
            // classes instead of a crash, and never a fabricated value
            return null;
        }
    }
}
