package com.chemical.core.usecase;

import com.chemical.api.Substance;
import com.chemical.chemistry.CombustionHeatEstimator;
import com.chemical.chemistry.FertilizerInference;
import com.chemical.chemistry.FormulaParser;
import com.chemical.chemistry.SolubilityRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.hazard.Confidence;
import com.chemical.core.effect.SarEngine;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * V7.2b automatic use inference: turns a substance and its derived properties
 * into a list of plausible uses with parameters, all labelled ESTIMATED.
 *
 * <p><strong>Problem.</strong> The game has a handful of hand-authored product
 * recipes (fertiliser, dynamite, dye from indicators). Given any other
 * substance, the player cannot see whether it could be a fertiliser, an
 * explosive component, a dye, a fuel and so on. This class answers that
 * question from data: element composition, oxygen balance, estimated heat of
 * combustion, functional-group tags, SAR dimensions, solubility and the hazard
 * flags. It never hard-codes a substance id and never invents a use: a
 * substance that matches no rule is {@link Confidence#UNKNOWN}.</p>
 *
 * <p><strong>Oxygen balance.</strong> For a composition C<sub>a</sub>H<sub>b
 * </sub>O<sub>c</sub>N<sub>d</sub> the oxygen balance is the oxygen left after
 * complete oxidation of carbon to CO<sub>2</sub> and hydrogen to H<sub>2</sub>O,
 * expressed as a percentage of the molar mass:</p>
 *
 * <pre>
 * OB% = (O - 2C - 0.5H) / M * 1600
 * </pre>
 *
 * <p>The factor is 16 g/mol per oxygen atom times 100 percent. Nitrogen is part
 * of the molar mass M but contributes no oxygen demand (it leaves as N<sub>2
 * </sub>). The formula is only defined for C/H/O/N here: a formula with any
 * other element yields {@link OxygenBalance#unknown} instead of a guessed
 * number, exactly like the V7.1 combustion estimator.</p>
 *
 * <p><strong>Explosive eligibility.</strong> The strict energy gate is
 * {@code |OB%| <= 80} <em>and</em> an ESTIMATED heat of combustion of at least
 * {@code 50 kJ/mol} <em>and</em> a combustible composition. A positive oxygen
 * balance alone is not an explosion: the substance must reduce something.
 * Separately, an oxidiser salt (flag {@code oxidizer} plus a nitrate / chlorate
 * / perchlorate / permanganate / dichromate formula) is an explosive
 * <em>component</em>: it is the oxygen carrier for a fuel, and V7.1 correctly
 * reports no heat of combustion for it. Ammonium nitrate takes this second
 * path, so it lists both {@code fertilizer} and {@code explosive}; the
 * component role is spelled out in the use params instead of pretending its
 * combustion heat is known.</p>
 *
 * <p><strong>Multi-use.</strong> Unlike the hazard classifier this is not
 * first-match-wins: every matching rule contributes its domain, so a substance
 * can be fertiliser + explosive at the same time. For one domain the first
 * matching rule supplies the params (file order is meaningful) and further
 * matches of the same domain are ignored.</p>
 *
 * <p><strong>Data-driven categories.</strong> Categories are declared in the
 * rule document's {@code domains} array as {@code {id, label, description,
 * icon, source}} objects (plain id strings remain accepted). Every rule
 * {@code use_id} must be declared there, so a pack can add a category by
 * declaring it and attaching rules without a code change. Each inferred use
 * reports its {@code ruleId} and {@code source}. The eight V7.2b ids still
 * receive computed params; a new category gets the rule params plus the
 * match-condition summary as evidence.</p>
 *
 * <p><strong>Extensibility.</strong> The shipped table is
 * {@value #RULES_RESOURCE}. A data pack may add a classpath
 * {@value #RULES_EXTRA_RESOURCE} document (domains and rules appended after
 * the shipped ones, duplicate ids rejected) or call
 * {@link #extendRulesJson(String, String)} at runtime.</p>
 *
 * <p><strong>Cost.</strong> Results are memoised by substance id, formula,
 * flags, colour and species-extras hash, so the JEI page and the command only
 * pay for the first evaluation; {@link #clearCache()} runs on reload.</p>
 */
public final class UseInference
{
    /** Shipped rule table. */
    public static final String RULES_RESOURCE = "data/chemical/usecase/uses.json";
    /** Optional data-pack extension appended after the shipped rules. */
    public static final String RULES_EXTRA_RESOURCE = "data/chemical/usecase/uses_extra.json";
    /** Schema version of the rule document. */
    public static final int SCHEMA = 1;
    /** Oxygen-balance factor: 16 g/mol * 100 percent. */
    public static final double OXYGEN_BALANCE_FACTOR = 1600.0;
    /** Strict energy gate: maximum absolute oxygen balance, percent. */
    public static final double MAX_ABS_OXYGEN_BALANCE_PERCENT = 80.0;
    /** Strict energy gate: minimum estimated heat of combustion, kJ/mol. */
    public static final double MIN_DELTA_HC_KJ_PER_MOL = 50.0;
    /** Marker for an unknown oxygen balance. */
    public static final double UNKNOWN_OB = Double.NaN;
    /** Recognised chromophore / auxochrome tags (data-driven groups). */
    private static final Set<String> OXIDISER_GROUPS = Set.of(
            "peroxide", "nitro", "nitrate", "nitrite", "chlorate", "perchlorate",
            "permanganate", "dichromate");
    /** Formula fragments of the oxidiser salts accepted as explosive components. */
    private static final Pattern OXIDISER_SALT_FORMULA =
            Pattern.compile("NO3|MnO4|ClO3|ClO4|Cr2O7");
    /** Elements the oxygen-balance formula is defined for. */
    private static final Set<String> OB_ELEMENTS = Set.of("C", "H", "O", "N");
    /** Flags that make a solid non-inert for the building rule. */
    private static final Set<String> HAZARD_FLAGS = Set.of(
            "flammable", "toxic", "corrosive", "oxidizer", "acid", "base", "ion");

    private UseInference()
    {
    }

    // ------------------------------------------------------------- records ----

    /**
     * Oxygen balance of one formula.
     *
     * @param known   whether the C/H/O/N formula was parseable
     * @param percent OB%; {@link #UNKNOWN_OB} when not known
     * @param formula source formula
     * @param note    why it is unknown, empty when known
     */
    public record OxygenBalance(boolean known, double percent, String formula, String note)
    {
        public OxygenBalance
        {
            formula = formula == null ? "" : formula;
            note = note == null ? "" : note;
            if (!known || !Double.isFinite(percent))
            {
                known = false;
                percent = UNKNOWN_OB;
            }
        }

        public static OxygenBalance unknown(String formula, String note)
        {
            return new OxygenBalance(false, UNKNOWN_OB, formula, note);
        }

        /** Display string, {@code "UNKNOWN"} when not available. */
        public String label()
        {
            return known ? String.format(Locale.ROOT, "%+.2f%%", percent) : "UNKNOWN";
        }
    }

    /**
     * Explosive suitability of one substance.
     *
     * @param eligible          true when usable as an explosive or a component thereof
     * @param energyEligible    strict gate: |OB| within range AND heat of combustion
     *                          at or above the threshold AND combustible
     * @param oxidizerComponent true when the substance is an oxygen-carrier salt
     * @param role              {@code "energy"}, {@code "oxidizer_component"} or {@code "none"}
     */
    public record ExplosiveEligibility(boolean eligible, boolean energyEligible,
                                       boolean oxidizerComponent, OxygenBalance oxygenBalance,
                                       boolean deltaHcKnown, double deltaHcKjPerMol,
                                       String role, String reason)
    {
        public ExplosiveEligibility
        {
            role = role == null ? "none" : role;
            reason = reason == null ? "" : reason;
            if (!Double.isFinite(deltaHcKjPerMol) || deltaHcKjPerMol <= 0.0)
                deltaHcKjPerMol = 0.0;
            if (!deltaHcKnown) deltaHcKjPerMol = 0.0;
        }
    }

    /**
     * One inferred use.
     *
     * @param useId      one of the declared domain ids
     * @param confidence always {@link Confidence#ESTIMATED} for a rule match
     * @param ruleId     the rule that produced it
     * @param params     rule params plus computed values (grade, OB, dHc, SAR dims, ...)
     * @param evidence   short human-readable reason
     * @param source     rule-document location, e.g.
     *                   {@code data/chemical/usecase/uses.json:rules[5]}
     */
    public record InferredUse(String useId, Confidence confidence, String ruleId,
                              Map<String, String> params, String evidence, String source)
    {
        public InferredUse
        {
            useId = useId == null ? "" : useId;
            confidence = confidence == null ? Confidence.UNKNOWN : confidence;
            ruleId = ruleId == null ? "" : ruleId;
            params = params == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(params));
            evidence = evidence == null ? "" : evidence;
            source = source == null ? "" : source;
        }
    }

    /**
     * Result of one inference.
     *
     * @param substanceId   substance id
     * @param formula       formula text
     * @param uses          one entry per matched domain, in rule-file order
     * @param oxygenBalance oxygen balance
     * @param deltaHcKjPerMol estimated heat of combustion magnitude, NaN when unknown
     * @param deltaHcKnown  whether it is known
     * @param explosive     explosive eligibility detail
     * @param confidence    ESTIMATED when any rule matched, UNKNOWN otherwise
     * @param note          provenance/limit note
     */
    public record Uses(String substanceId, String formula, List<InferredUse> uses,
                       OxygenBalance oxygenBalance, double deltaHcKjPerMol, boolean deltaHcKnown,
                       String deltaHcSource, String deltaHcReason, ExplosiveEligibility explosive,
                       Confidence confidence, String note)
    {
        public Uses
        {
            substanceId = substanceId == null ? "" : substanceId;
            formula = formula == null ? "" : formula;
            uses = uses == null ? List.of() : List.copyOf(uses);
            oxygenBalance = oxygenBalance == null ? OxygenBalance.unknown(formula, "") : oxygenBalance;
            deltaHcKjPerMol = Double.isFinite(deltaHcKjPerMol) ? deltaHcKjPerMol : Double.NaN;
            deltaHcKnown = deltaHcKnown && Double.isFinite(deltaHcKjPerMol) && deltaHcKjPerMol > 0.0;
            if (!deltaHcKnown) deltaHcKjPerMol = Double.NaN;
            deltaHcSource = deltaHcSource == null ? "" : deltaHcSource;
            deltaHcReason = deltaHcReason == null ? "" : deltaHcReason;
            confidence = confidence == null ? Confidence.UNKNOWN : confidence;
            note = note == null ? "" : note;
        }

        /** True when at least one rule matched. */
        public boolean known()
        {
            return confidence != Confidence.UNKNOWN;
        }

        /** True when the named domain is among the matched uses. */
        public boolean hasUse(String useId)
        {
            if (useId == null || useId.isBlank()) return false;
            String wanted = useId.trim().toLowerCase(Locale.ROOT);
            for (InferredUse use : uses)
                if (use.useId().equals(wanted)) return true;
            return false;
        }

        /** Matched domain ids in display order. */
        public List<String> useIds()
        {
            List<String> ids = new ArrayList<>(uses.size());
            for (InferredUse use : uses) ids.add(use.useId());
            return List.copyOf(ids);
        }

        /** The entry for one domain, if any. */
        public Optional<InferredUse> use(String useId)
        {
            if (useId == null) return Optional.empty();
            String wanted = useId.trim().toLowerCase(Locale.ROOT);
            for (InferredUse use : uses)
                if (use.useId().equals(wanted)) return Optional.of(use);
            return Optional.empty();
        }

        /** {@code "fertilizer (estimated), explosive (estimated)"} or {@code "UNKNOWN"}. */
        public String summaryLine()
        {
            if (uses.isEmpty()) return "UNKNOWN";
            StringBuilder text = new StringBuilder();
            for (InferredUse use : uses)
            {
                if (text.length() > 0) text.append(", ");
                text.append(use.useId()).append(" (").append(use.confidence().key()).append(')');
            }
            return text.toString();
        }

        /**
         * Like {@link #summaryLine()} but appends a declared category's display
         * label when it differs from its id, e.g.
         * {@code "oxidizer/oxidizing agent (estimated)"}. The labels come from
         * the rule document's {@code domains} definitions, so no language key
         * is required.
         */
        public String labelSummaryLine()
        {
            if (uses.isEmpty()) return "UNKNOWN";
            StringBuilder text = new StringBuilder();
            for (InferredUse use : uses)
            {
                if (text.length() > 0) text.append(", ");
                text.append(use.useId());
                UseDomain domain = UseInference.domain(use.useId()).orElse(null);
                if (domain != null && !domain.label().equals(use.useId()))
                    text.append('/').append(domain.label());
                text.append(" (").append(use.confidence().key()).append(')');
            }
            return text.toString();
        }
    }

    // -------------------------------------------------------------- state ----

    private record Snapshot(Map<String, UseDomain> domains, List<UseRule> rules)
    {
        Snapshot
        {
            domains = domains == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(domains));
            rules = rules == null ? List.of() : List.copyOf(rules);
        }
    }

    private static volatile Snapshot snapshot = new Snapshot(Map.of(), List.of());
    private static volatile boolean loaded = false;
    private static final Map<String, Uses> CACHE = new ConcurrentHashMap<>();

    /** Number of loaded rules (0 before the first load on a broken table). */
    public static int ruleCount()
    {
        return table().rules().size();
    }

    /** Rule ids in file order, for diagnostics and tests. */
    public static List<String> ruleIds()
    {
        List<String> ids = new ArrayList<>();
        for (UseRule rule : table().rules()) ids.add(rule.id());
        return List.copyOf(ids);
    }

    /** Domain ids that have at least one shipped/loaded rule. */
    public static List<String> domains()
    {
        Set<String> ids = new LinkedHashSet<>();
        for (UseRule rule : table().rules()) ids.add(rule.useId());
        return List.copyOf(ids);
    }

    /** Every declared category id, in document order. */
    public static List<String> declaredDomains()
    {
        return List.copyOf(table().domains().keySet());
    }

    /** Declared category definitions, in document order. */
    public static List<UseDomain> domainDefinitions()
    {
        return List.copyOf(table().domains().values());
    }

    /** The declared definition for one category id, when loaded. */
    public static Optional<UseDomain> domain(String useId)
    {
        if (useId == null || useId.isBlank()) return Optional.empty();
        return Optional.ofNullable(table().domains().get(useId.trim().toLowerCase(Locale.ROOT)));
    }

    /** The loaded rules (immutable). */
    public static List<UseRule> rules()
    {
        return table().rules();
    }

    private static Snapshot table()
    {
        if (!loaded) loadBuiltin();
        return snapshot;
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;
        String json = readResource(RULES_RESOURCE);
        if (json == null)
        {
            warn("Use rule data " + RULES_RESOURCE + " is missing; every substance stays UNKNOWN");
            return;
        }
        try
        {
            Snapshot base = parse(json, RULES_RESOURCE);
            String extraJson = readResource(RULES_EXTRA_RESOURCE);
            if (extraJson != null)
            {
                try
                {
                    base = append(base, parse(extraJson, RULES_EXTRA_RESOURCE), RULES_EXTRA_RESOURCE);
                }
                catch (RuntimeException e)
                {
                    warn("Bad use rule extension " + RULES_EXTRA_RESOURCE
                            + "; keeping the shipped rules only");
                }
            }
            snapshot = base;
        }
        catch (RuntimeException e)
        {
            error("Bad use rule data " + RULES_RESOURCE
                    + "; every substance stays UNKNOWN", e);
        }
        CACHE.clear();
    }

    /** Clears the table and reloads the shipped classpath rules. */
    public static synchronized void reload()
    {
        loaded = false;
        CACHE.clear();
        loadBuiltin();
    }

    /** Replaces the table from a JSON document (tests / data packs). */
    public static synchronized void applyRulesJson(String json, String where)
    {
        snapshot = parse(json, where);
        loaded = true;
        CACHE.clear();
    }

    /**
     * Appends rules from a JSON document after the current table. Duplicate ids
     * are skipped (the first rule wins), so a pack can add rules but not
     * replace shipped ones.
     */
    public static synchronized void extendRulesJson(String json, String where)
    {
        snapshot = append(table(), parse(json, where), where);
        loaded = true;
        CACHE.clear();
    }

    /** Drops memoised inference results; called after a data reload. */
    public static void clearCache()
    {
        CACHE.clear();
    }

    // ------------------------------------------------------------ inference ----

    /** Infers uses for a substance, with extras looked up from the catalog. */
    public static Uses infer(Substance substance)
    {
        return infer(substance, extrasOf(substance));
    }

    /** Infers uses for a substance with an explicit species-extras snapshot. */
    public static Uses infer(Substance substance, SpeciesExtras extras)
    {
        if (substance == null)
            return empty("", "", "no substance");
        SpeciesExtras data = extras == null ? SpeciesExtras.EMPTY : extras;
        String key = cacheKey(substance, data);
        Uses cached = CACHE.get(key);
        if (cached != null) return cached;
        Uses computed = compute(substance, data);
        CACHE.put(key, computed);
        return computed;
    }

    /** A result that matched nothing; used for null/unknown input. */
    public static Uses empty(String substanceId, String formula, String note)
    {
        OxygenBalance ob = oxygenBalance(formula);
        return new Uses(substanceId, formula, List.of(), ob, Double.NaN, false, "UNKNOWN", "",
                new ExplosiveEligibility(false, false, false, ob, false, 0.0, "none", note),
                Confidence.UNKNOWN, note);
    }

    // ----------------------------------------------------------- oxygen OB ----

    /**
     * Oxygen balance of a formula: {@code (O - 2C - 0.5H) / M * 1600}, the
     * percent of oxygen left (negative = oxygen deficiency) after C becomes
     * CO2 and H becomes H2O. Only C/H/O/N formulas are accepted.
     */
    public static OxygenBalance oxygenBalance(String formula)
    {
        String text = formula == null ? "" : formula.trim();
        if (text.isEmpty()) return OxygenBalance.unknown("", "no formula");
        FormulaParser.Composition composition;
        try
        {
            composition = FormulaParser.parse(text);
        }
        catch (RuntimeException e)
        {
            return OxygenBalance.unknown(text, "formula is not parseable");
        }
        for (String element : composition.elements().keySet())
            if (!OB_ELEMENTS.contains(element))
                return OxygenBalance.unknown(text, "element " + element
                        + " is outside the C/H/O/N oxygen-balance formula");
        double molarMass = composition.molarMass();
        if (!Double.isFinite(molarMass) || molarMass <= 0.0)
            return OxygenBalance.unknown(text, "formula has no molar mass");
        int carbon = composition.count("C");
        int hydrogen = composition.count("H");
        int oxygen = composition.count("O");
        int nitrogen = composition.count("N");
        double percent = (oxygen - 2.0 * carbon - 0.5 * hydrogen)
                / molarMass * OXYGEN_BALANCE_FACTOR;
        if (!Double.isFinite(percent))
            return OxygenBalance.unknown(text, "non-finite oxygen balance");
        return new OxygenBalance(true, percent, text,
                "C=" + carbon + " H=" + hydrogen + " O=" + oxygen + " N=" + nitrogen);
    }

    /** Oxygen balance of a substance. */
    public static OxygenBalance oxygenBalance(Substance substance)
    {
        return oxygenBalance(substance == null ? "" : substance.formula());
    }

    // ---------------------------------------------------------- eligibility ----

    /**
     * Strict explosive gate and component check for one substance.
     *
     * <p>Energy gate: {@code |OB%| <= 80} AND estimated heat of combustion
     * {@code >= 50 kJ/mol} AND a combustible composition. A non-fuel oxidiser
     * (ammonium nitrate) fails the heat-of-combustion part, so it is reported
     * as an {@code oxidizer_component} instead: it carries oxygen for a fuel.
     * </p>
     */
    public static ExplosiveEligibility explosionEligibility(Substance substance)
    {
        return explosionEligibility(substance, extrasOf(substance));
    }

    /** Eligibility against an explicit species-extras snapshot. */
    public static ExplosiveEligibility explosionEligibility(Substance substance,
                                                            SpeciesExtras extras)
    {
        if (substance == null)
            return new ExplosiveEligibility(false, false, false,
                    OxygenBalance.unknown("", "no substance"), false, 0.0, "none", "no substance");
        OxygenBalance ob = oxygenBalance(substance);
        CombustionHeatEstimator.Estimate estimate = CombustionHeatEstimator.estimate(substance,
                extras == null ? SpeciesExtras.EMPTY : extras);
        boolean dhcKnown = estimate.known();
        double dhc = dhcKnown ? estimate.deltaHcKjPerMol() : 0.0;
        boolean combustible = CombustionHeatEstimator.isCombustible(substance);

        boolean obPass = ob.known()
                && Math.abs(ob.percent()) <= MAX_ABS_OXYGEN_BALANCE_PERCENT;
        boolean dhcPass = dhcKnown && dhc >= MIN_DELTA_HC_KJ_PER_MOL;
        boolean energy = obPass && dhcPass && combustible;

        boolean oxidizerComponent = isOxidiser(substance, groupsOf(extras))
                && OXIDISER_SALT_FORMULA.matcher(substance.formula() == null
                ? "" : substance.formula()).find();

        String role = energy ? "energy" : oxidizerComponent ? "oxidizer_component" : "none";
        String reason;
        if (energy)
            reason = "oxygen balance within +-" + (int) MAX_ABS_OXYGEN_BALANCE_PERCENT
                    + "% and estimated heat of combustion >= "
                    + (int) MIN_DELTA_HC_KJ_PER_MOL + " kJ/mol";
        else if (oxidizerComponent)
            reason = "oxygen-carrier salt (oxidiser); supplies oxygen for a fuel, "
                    + "heat of combustion is not applicable";
        else if (!ob.known)
            reason = "oxygen balance unknown: " + ob.note();
        else if (!obPass)
            reason = "oxygen balance outside the +-" + (int) MAX_ABS_OXYGEN_BALANCE_PERCENT
                    + "% window";
        else if (!combustible)
            reason = "composition has no oxidisable fuel element";
        else reason = "estimated heat of combustion is below "
                    + (int) MIN_DELTA_HC_KJ_PER_MOL + " kJ/mol";
        return new ExplosiveEligibility(energy || oxidizerComponent, energy, oxidizerComponent,
                ob, dhcKnown, dhc, role, reason);
    }

    // --------------------------------------------------------------- compute ----

    private static Uses compute(Substance substance, SpeciesExtras extras)
    {
        FormulaParser.Composition composition = compositionOf(substance);
        FertilizerInference.Profile fertiliser = FertilizerInference.infer(substance);
        OxygenBalance ob = oxygenBalance(substance);
        CombustionHeatEstimator.Estimate estimate = CombustionHeatEstimator.estimate(substance, extras);
        boolean dhcKnown = estimate.known();
        double dhc = dhcKnown ? estimate.deltaHcKjPerMol() : Double.NaN;
        boolean combustible = CombustionHeatEstimator.isCombustible(substance);
        Set<String> groups = groupsOf(extras);
        Set<String> flags = UseContext.normalise(substance.flags());
        boolean oxidizing = isOxidiser(substance, groups);
        boolean polymer = groups.contains("polymer") || flags.contains("polymer");
        boolean inert = isInert(substance, flags, combustible);
        double saturation = colorSaturation(substance.color());

        SarEngine.Assessment sar = null;
        boolean sarKnown = false;
        boolean sarHandwritten = false;
        int sarLevel = 0;
        if (needsSar())
        {
            try
            {
                sar = SarEngine.infer(substance.id(), extras == null ? SpeciesExtras.EMPTY : extras);
                if (sar != null)
                {
                    sarHandwritten = sar.handwritten();
                    for (SarEngine.Effect effect : sar.effects())
                        sarLevel = Math.max(sarLevel, effect.level());
                    sarKnown = !sarHandwritten && sarLevel > 0;
                }
            }
            catch (RuntimeException e)
            {
                sar = null;
            }
        }

        double solubilityAt20 = Double.NaN;
        boolean solubilityKnown = false;
        Optional<SolubilityRegistry.Solubility> solubility = SolubilityRegistry.get(substance.id());
        if (solubility.isPresent())
        {
            solubilityAt20 = solubility.get().at(20.0);
            solubilityKnown = Double.isFinite(solubilityAt20);
        }

        UseContext context = new UseContext(substance, composition, groups, flags, fertiliser, ob,
                dhc, dhcKnown, estimate.source(), estimate.reason(), combustible,
                sar, sarLevel, sarKnown, sarHandwritten, oxidizing, inert, polymer, saturation,
                solubilityAt20, solubilityKnown);

        Map<String, InferredUse> matched = new LinkedHashMap<>();
        for (UseRule rule : table().rules())
        {
            if (matched.containsKey(rule.useId())) continue;
            if (!rule.match().matches(context)) continue;
            Map<String, String> params = new LinkedHashMap<>(rule.params());
            params.putAll(computedParams(rule.useId(), context));
            matched.put(rule.useId(), new InferredUse(rule.useId(), rule.confidence(), rule.id(),
                    params, evidence(rule.useId(), context, rule.match()), rule.source()));
        }

        ExplosiveEligibility eligibility = explosionEligibility(substance, extras);
        Confidence confidence = matched.isEmpty() ? Confidence.UNKNOWN : Confidence.ESTIMATED;
        String note = matched.isEmpty()
                ? "no use rule matched; UNKNOWN is not guessed (read-only, no synthesis guidance)"
                : "ESTIMATED from data/chemical/usecase/uses.json (read-only, "
                        + "no synthesis/acquisition guidance)";
        return new Uses(substance.id(), substance.formula(), List.copyOf(matched.values()), ob,
                dhc, dhcKnown, estimate.source(), estimate.reason(), eligibility, confidence, note);
    }

    /** Computed params appended after the rule params; deterministic order. */
    private static Map<String, String> computedParams(String useId, UseContext context)
    {
        Map<String, String> params = new LinkedHashMap<>();
        switch (useId)
        {
            case "fertilizer" ->
            {
                FertilizerInference.Profile profile = context.fertiliser;
                if (profile != null)
                {
                    params.put("grade", profile.grade().name());
                    params.put("strength", profile.strength() + "/5");
                    params.put("total_wt_percent", String.format(Locale.ROOT, "%.2f",
                            profile.totalNutrientPercent()));
                    params.put("n_wt_percent", String.format(Locale.ROOT, "%.2f",
                            profile.nitrogenPercent()));
                    params.put("p_wt_percent", String.format(Locale.ROOT, "%.2f",
                            profile.phosphorusPercent()));
                    params.put("k_wt_percent", String.format(Locale.ROOT, "%.2f",
                            profile.potassiumPercent()));
                    params.put("crops", cropLabels(profile));
                }
            }
            case "explosive" ->
            {
                if (context.oxygenBalanceKnown)
                    params.put("ob_percent", String.format(Locale.ROOT, "%+.2f",
                            context.oxygenBalancePercent));
                else params.put("ob_percent", "UNKNOWN");
                if (context.deltaHcKnown)
                    params.put("delta_hc_kj_per_mol", String.format(Locale.ROOT, "%.1f",
                            context.deltaHcKjPerMol));
            }
            case "dye" ->
            {
                params.put("color", String.format(Locale.ROOT, "#%06X",
                        context.substance.color() & 0xFFFFFF));
                params.put("wool", WoolColors.nearest(context.substance.color()).id());
            }
            case "drug" -> params.put("dimensions", sarDimensions(context));
            case "fuel" ->
            {
                if (context.deltaHcKnown)
                    params.put("delta_hc_kj_per_mol", String.format(Locale.ROOT, "%.1f",
                            context.deltaHcKjPerMol));
            }
            case "disinfectant" -> params.put("oxidizing", Boolean.toString(context.oxidizing));
            case "building" -> params.put("material", context.polymer ? "polymer" : "inert");
            case "solvent" ->
            {
                params.put("state", context.substance.state().name().toLowerCase(Locale.ROOT));
                if (context.solubilityKnown)
                    params.put("water_solubility_g_per_100ml", String.format(Locale.ROOT, "%.2f",
                            context.solubilityAt20));
            }
            default ->
            {
                // Data-driven category: the rule params and match summary are the whole payload.
            }
        }
        return params;
    }

    /** One-line evidence string for the command/JEI. */
    private static String evidence(String useId, UseContext context, UseMatch match)
    {
        return switch (useId)
        {
            case "fertilizer" -> context.fertiliser == null ? "N/P/K"
                    : "N+P+K=" + String.format(Locale.ROOT, "%.2f wt%%",
                    context.totalNutrientPercent);
            case "explosive" -> context.oxygenBalanceKnown
                    ? "OB=" + String.format(Locale.ROOT, "%+.2f%%", context.oxygenBalancePercent)
                    + (context.deltaHcKnown
                    ? " dHc=" + String.format(Locale.ROOT, "%.1f kJ/mol",
                    context.deltaHcKjPerMol)
                    : " dHc=UNKNOWN")
                    : "oxidiser salt (component)";
            case "dye" -> "chromophore=" + chromophoreTags(context)
                    + " saturation=" + String.format(Locale.ROOT, "%.2f",
                    context.colorSaturation);
            case "drug" -> context.sarHandwritten ? "authored drug entry"
                    : "SAR " + sarDimensions(context);
            case "fuel" -> context.deltaHcKnown
                    ? "dHc=" + String.format(Locale.ROOT, "%.1f kJ/mol",
                    context.deltaHcKjPerMol)
                    : "dHc=UNKNOWN";
            case "disinfectant" -> "oxidiser flag/group";
            case "building" -> context.polymer ? "polymer" : "inert solid";
            case "solvent" -> context.solubilityKnown
                    ? "liquid, water solubility "
                    + String.format(Locale.ROOT, "%.2f g/100 mL", context.solubilityAt20)
                    : "liquid solvent flag";
            default ->
            {
                List<String> parts = match == null ? List.of() : match.describe();
                yield parts.isEmpty() ? "rule matched" : String.join("; ", parts);
            }
        };
    }

    private static String chromophoreTags(UseContext context)
    {
        Set<String> tags = new LinkedHashSet<>();
        for (String group : context.groups)
            if (group.equals("nitro") || group.equals("azo") || group.equals("diazo")
                    || group.equals("quinone")) tags.add(group);
        return tags.isEmpty() ? "none" : String.join(",", tags);
    }

    private static String sarDimensions(UseContext context)
    {
        if (context.sarHandwritten) return "authored";
        if (context.sar == null || context.sar.effects().isEmpty()) return "none";
        StringBuilder text = new StringBuilder();
        for (SarEngine.Effect effect : context.sar.effects())
        {
            if (text.length() > 0) text.append(',');
            text.append(effect.dimension()).append(':').append(effect.level());
        }
        return text.length() == 0 ? "none" : text.toString();
    }

    private static String cropLabels(FertilizerInference.Profile profile)
    {
        if (profile == null || profile.cropUses().isEmpty()) return "none";
        List<String> labels = new ArrayList<>();
        for (FertilizerInference.CropUse use : profile.cropUses()) labels.add(use.label());
        return String.join("+", labels);
    }

    // -------------------------------------------------------------- helpers ----

    /** True when the substance has an oxidising flag, group or oxidiser anion. */
    public static boolean isOxidiser(Substance substance, Set<String> groups)
    {
        if (substance == null) return false;
        if (substance.hasFlag("oxidizer")) return true;
        if (groups != null && !Collections.disjoint(groups, OXIDISER_GROUPS)) return true;
        String formula = substance.formula();
        return formula != null && OXIDISER_SALT_FORMULA.matcher(formula).find();
    }

    /** True when a solid is inert enough for the building rule. */
    static boolean isInert(Substance substance, Set<String> flags, boolean combustible)
    {
        if (substance == null || !substance.state().isSolid()) return false;
        if (combustible) return false;
        for (String hazard : HAZARD_FLAGS)
            if (flags.contains(hazard)) return false;
        return true;
    }

    /** HSV saturation of an ARGB colour, 0..1. */
    public static double colorSaturation(int argb)
    {
        double[] hsv = WoolColors.hsv((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF);
        return hsv[1];
    }

    private static boolean needsSar()
    {
        for (UseRule rule : table().rules())
            if (rule.match().sarMinLevel() != null) return true;
        return false;
    }

    private static Set<String> groupsOf(SpeciesExtras extras)
    {
        if (extras == null || extras.functionalGroups().isEmpty()) return Set.of();
        return UseContext.normalise(extras.functionalGroups());
    }

    private static FormulaParser.Composition compositionOf(Substance substance)
    {
        if (substance == null || substance.formula() == null || substance.formula().isBlank())
            return null;
        try
        {
            return FormulaParser.parse(substance.formula());
        }
        catch (RuntimeException e)
        {
            return null;
        }
    }

    private static SpeciesExtras extrasOf(Substance substance)
    {
        if (substance == null) return SpeciesExtras.EMPTY;
        return SubstanceManager.extras(substance.id()).orElse(SpeciesExtras.EMPTY);
    }

    private static String cacheKey(Substance substance, SpeciesExtras extras)
    {
        return substance.id() + '|' + substance.formula() + '|' + substance.state() + '|'
                + substance.color() + '|' + substance.flags() + '|' + extras.hashCode();
    }

    // ---------------------------------------------------------------- parse ----

    private static Snapshot parse(String json, String where)
    {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject())
            throw new IllegalArgumentException(where + ": document root must be an object");
        JsonObject object = root.getAsJsonObject();
        int schema = object.has("schema") ? object.get("schema").getAsInt() : -1;
        if (schema != SCHEMA)
            throw new IllegalArgumentException(where + ": schema must be " + SCHEMA
                    + ", got " + schema);
        if (object.has("kind"))
        {
            String kind = object.get("kind").getAsString();
            if (!"use_inference".equals(kind))
                throw new IllegalArgumentException(where + ": kind must be 'use_inference'");
        }
        if (!object.has("rules") || !object.get("rules").isJsonArray())
            throw new IllegalArgumentException(where + ": document needs a 'rules' array");
        Map<String, UseDomain> declared = parseDomains(object, where);
        List<UseRule> rules = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        JsonArray array = object.getAsJsonArray("rules");
        for (int i = 0; i < array.size(); i++)
        {
            JsonElement element = array.get(i);
            if (!element.isJsonObject())
                throw new IllegalArgumentException(where + ": rule #" + (i + 1)
                        + " must be an object");
            UseRule rule = UseRule.parse(element.getAsJsonObject(), where + ":rules[" + i + "]");
            if (!ids.add(rule.id()))
            {
                warn("Use rule data " + where + " repeats id '" + rule.id()
                        + "'; the first rule wins");
                continue;
            }
            rules.add(rule);
        }
        if (rules.isEmpty())
            throw new IllegalArgumentException(where + ": document has no use rules");
        Map<String, UseDomain> domains;
        if (declared == null)
        {
            // Legacy rule-only document: derive bare category definitions from
            // the rules so old data packs keep loading.
            domains = new LinkedHashMap<>();
            for (UseRule rule : rules)
                domains.putIfAbsent(rule.useId(),
                        new UseDomain(rule.useId(), rule.useId(), "", "", where));
        }
        else
        {
            domains = declared;
            for (UseRule rule : rules)
                if (!domains.containsKey(rule.useId()))
                    throw new IllegalArgumentException(where + ": rule '" + rule.id()
                            + "' uses use_id '" + rule.useId()
                            + "' that is not declared in domains");
        }
        return new Snapshot(domains, rules);
    }

    /**
     * Parses the optional {@code domains} array. Returns {@code null} when the
     * document omits it. Entries may be plain id strings or objects with
     * {@code id}, {@code label} ({@code name} accepted), {@code description},
     * {@code icon} and {@code source}.
     */
    private static Map<String, UseDomain> parseDomains(JsonObject object, String where)
    {
        if (!object.has("domains")) return null;
        JsonElement value = object.get("domains");
        if (!value.isJsonArray())
            throw new IllegalArgumentException(where + ": 'domains' must be an array");
        Map<String, UseDomain> domains = new LinkedHashMap<>();
        JsonArray array = value.getAsJsonArray();
        for (int i = 0; i < array.size(); i++)
        {
            JsonElement element = array.get(i);
            UseDomain domain;
            if (element.isJsonPrimitive())
            {
                if (!element.getAsJsonPrimitive().isString())
                    throw new IllegalArgumentException(where + ": domains[" + i
                            + "] must be a string id or an object");
                domain = new UseDomain(element.getAsString(), null, "", "", where);
            }
            else if (element.isJsonObject())
            {
                JsonObject entry = element.getAsJsonObject();
                if (!entry.has("id") || !entry.get("id").isJsonPrimitive())
                    throw new IllegalArgumentException(where + ": domains[" + i
                            + "] needs a string 'id'");
                String id = entry.get("id").getAsString();
                String label = text(entry, "label", text(entry, "name", null, where), where);
                domain = new UseDomain(id, label,
                        text(entry, "description", "", where),
                        text(entry, "icon", "", where),
                        text(entry, "source", where, where));
            }
            else
            {
                throw new IllegalArgumentException(where + ": domains[" + i
                        + "] must be a string id or an object");
            }
            if (domains.putIfAbsent(domain.id(), domain) != null)
                throw new IllegalArgumentException(where + ": domains declares '" + domain.id()
                        + "' more than once");
        }
        if (domains.isEmpty())
            throw new IllegalArgumentException(where + ": 'domains' array is empty");
        return domains;
    }

    private static String text(JsonObject object, String key, String fallback, String where)
    {
        if (!object.has(key)) return fallback;
        JsonElement value = object.get(key);
        if (!value.isJsonPrimitive())
            throw new IllegalArgumentException(where + ": domains field '" + key
                    + "' must be a string");
        return value.getAsString();
    }

    private static Snapshot append(Snapshot base, Snapshot extra, String where)
    {
        Map<String, UseDomain> domains = new LinkedHashMap<>(base.domains());
        for (Map.Entry<String, UseDomain> entry : extra.domains().entrySet())
        {
            UseDomain existing = domains.putIfAbsent(entry.getKey(), entry.getValue());
            if (existing != null && !existing.equals(entry.getValue()))
                warn("Use rule extension " + where + " redefines domain '" + entry.getKey()
                        + "'; keeping the first definition");
        }
        List<UseRule> merged = new ArrayList<>(base.rules());
        Set<String> seen = new LinkedHashSet<>();
        for (UseRule rule : base.rules()) seen.add(rule.id());
        for (UseRule rule : extra.rules())
        {
            if (!seen.add(rule.id()))
            {
                warn("Use rule extension " + where + " repeats id '" + rule.id()
                        + "'; the first rule wins");
                continue;
            }
            merged.add(rule);
        }
        return new Snapshot(domains, merged);
    }

    // ---------------------------------------------------------------- io/log ----

    private static String readResource(String path)
    {
        try (InputStream stream = UseInference.class.getClassLoader().getResourceAsStream(path))
        {
            if (stream == null) return null;
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            return null;
        }
    }

    private static void warn(String message)
    {
        try
        {
            org.slf4j.LoggerFactory.getLogger(UseInference.class).warn(message);
        }
        catch (RuntimeException e)
        {
            // logging is best-effort in headless tests
        }
    }

    private static void error(String message, RuntimeException cause)
    {
        try
        {
            org.slf4j.LoggerFactory.getLogger(UseInference.class).error(message, cause);
        }
        catch (RuntimeException e)
        {
            // logging is best-effort in headless tests
        }
    }
}
