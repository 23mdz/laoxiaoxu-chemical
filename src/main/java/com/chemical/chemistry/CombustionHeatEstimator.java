package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.chemistry.FormulaParser.Composition;
import com.chemical.chemistry.hazard.Confidence;
import com.chemical.core.species.SpeciesApi.Atom;
import com.chemical.core.species.SpeciesApi.Bond;
import com.chemical.core.species.SpeciesApi.PropertyValue;
import com.chemical.core.species.impl.SpeciesExtras;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * V7.1: estimates the heat of complete combustion of a substance, so a
 * molecule with no authored {@code enthalpy_combustion} still gets a TNT
 * equivalent instead of a zero blast.
 *
 * <p><strong>Precedence.</strong> A declared species property
 * {@code enthalpy_combustion} (negative by convention, kJ/mol) wins. That is the
 * literature tier when {@link PropertyValue#estimate()} is false. Next comes the
 * structural tier, then the formula-only tier. The estimator never invents a
 * value: no formula, an unparseable formula, an element outside C/H/O/N/S, an
 * ionic species or a non-combustible composition returns
 * {@link Confidence#UNKNOWN} with {@link Double#NaN}. Every produced value is
 * labelled {@link #ESTIMATED} (or {@link #LITERATURE} when it came from a
 * non-estimated authored property). The class never presents an estimate as a
 * measured constant.</p>
 *
 * <p><strong>Formula tier.</strong> Complete combustion of C/H/O/N/S gives
 * CO<sub>2</sub>, H<sub>2</sub>O, SO<sub>2</sub> and N<sub>2</sub>. The
 * textbook standard combustion enthalpies of those products give the base
 * estimate</p>
 *
 * <pre>
 * Hc = 393.5*nC + 120.9*nH + 296.8*nS - 160.0*nO   [kJ/mol]
 * </pre>
 *
 * <p>Nitrogen is treated as N<sub>2</sub> (zero contribution) and oxygen is
 * already part-oxidised, hence the negative oxygen term. The constants are the
 * usual rounded product formation enthalpies, not fitted game values.</p>
 *
 * <p><strong>Structural tier.</strong> When the species declares an atom/bond
 * graph that matches its formula, structural motives add a fixed group
 * increment on top of the formula baseline: +146 per C=C, +272 per C&#8801;C,
 * +180 per aromatic ring, +90 per aldehyde, -60 per carboxyl, -60 per amide,
 * +110 per nitrile and +250 per nitro group. The increments are engineering
 * estimates calibrated against the 20-substance literature audit documented in
 * {@code design-docs/progress/V7.1-combustion.md} (tolerance
 * {@value #AUDIT_TOLERANCE} relative); they are ESTIMATED, never measured.
 * Motives are read from the authored functional-group tags, or detected from
 * the bond graph when a structure has no tags.</p>
 *
 * <p><strong>Blast gate.</strong> {@link #isCombustible(Substance)} answers
 * whether the composition has an oxidisable fuel element at all. Oxygen,
 * nitrogen, water, CO<sub>2</sub>, SO<sub>2</sub>, NO and N<sub>2</sub>O are
 * therefore not combustible; CO, H<sub>2</sub>, NH<sub>3</sub> and H<sub>2</sub>S
 * are. {@link ExplosiveGroups} uses this gate before turning an estimate into
 * TNT-equivalent mass, so a broken data pack cannot turn every gas into a bomb.
 * </p>
 *
 * <p><strong>Cost.</strong> Estimates are cached by substance id, formula and
 * species-extras hash; the per-tick safety path stays a hash lookup.</p>
 */
public final class CombustionHeatEstimator
{
    /** Authored property name of the standard heat of combustion, kJ/mol. */
    public static final String PROPERTY = "enthalpy_combustion";
    /** TNT detonation energy, kJ per kg (4.184 MJ/kg). */
    public static final double TNT_KJ_PER_KG = 4184.0;
    /** Relative deviation above which the audit labels a value LEGACY/UNKNOWN. */
    public static final double AUDIT_TOLERANCE = 0.30;
    /** Provenance label of an estimated value. */
    public static final String ESTIMATED = "ESTIMATED";
    /** Provenance label of a non-estimated authored value. */
    public static final String LITERATURE = "LITERATURE";
    /** Provenance label of a value the estimator refuses to produce. */
    public static final String UNKNOWN = "UNKNOWN";
    /** Audit label of a value that missed the ±30% literature window. */
    public static final String LEGACY_OR_UNKNOWN = "LEGACY/UNKNOWN";

    /** Elements the product-enthalpy baseline can represent without guessing. */
    private static final List<String> SUPPORTED_ELEMENTS =
            List.of("H", "C", "N", "O", "S");

    /** Fixed combustion increments, kJ/mol; ESTIMATED engineering values. */
    private static final Map<String, Double> INCREMENTS = Map.of(
            "ALKENE", 146.0,
            "ALKYNE", 272.0,
            "AROMATIC", 180.0,
            "ALDEHYDE", 90.0,
            "CARBOXYL", -60.0,
            "AMIDE", -60.0,
            "NITRILE", 110.0,
            "NITRO", 250.0);

    /** Deterministic report order of the recognised group ids. */
    private static final List<String> GROUP_ORDER = List.of(
            "HYDROXYL", "CARBONYL", "ALDEHYDE", "KETONE", "CARBOXYL", "ESTER",
            "ETHER", "AMINE", "AMIDE", "NITRILE", "NITRO", "ALKENE", "ALKYNE",
            "AROMATIC", "METHYL", "ALKYL", "HALO", "POLYMER");

    /** Method that produced an estimate; {@link #NONE} for UNKNOWN. */
    public enum Method
    {
        /** A non-estimated authored {@code enthalpy_combustion} property. */
        LITERATURE_PROPERTY,
        /** Formula baseline plus structural group increments. */
        GROUP_CONTRIBUTION,
        /** Formula baseline only (no usable structure). */
        ELEMENT_FORMULA,
        /** No value was produced. */
        NONE;

        /** Lower-case JSON/report key, e.g. {@code "group_contribution"}. */
        public String key()
        {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * One estimate.
     *
     * @param confidence  LITERATURE, ESTIMATED or UNKNOWN
     * @param label       {@value #LITERATURE}, {@value #ESTIMATED} or {@value #UNKNOWN}
     * @param deltaHcKjPerMol positive combustion enthalpy magnitude, or NaN when UNKNOWN
     * @param method      producing method
     * @param groups      recognised structural motives in deterministic order
     * @param source      provenance string for diagnostics
     * @param reason      why the estimate is UNKNOWN, empty otherwise
     * @param combustible whether the composition has an oxidisable fuel element
     */
    public record Estimate(Confidence confidence, String label, double deltaHcKjPerMol,
                           Method method, List<String> groups, String source, String reason,
                           boolean combustible)
    {
        public Estimate
        {
            confidence = confidence == null ? Confidence.UNKNOWN : confidence;
            method = method == null ? Method.NONE : method;
            groups = groups == null ? List.of() : List.copyOf(groups);
            source = source == null ? "" : source;
            reason = reason == null ? "" : reason;
            label = label == null || label.isBlank() ? UNKNOWN : label;
            if (!Double.isFinite(deltaHcKjPerMol) || deltaHcKjPerMol <= 0
                    || confidence == Confidence.UNKNOWN)
            {
                deltaHcKjPerMol = Double.NaN;
                label = UNKNOWN;
            }
        }

        /** True when a positive value is available. */
        public boolean known()
        {
            return confidence != Confidence.UNKNOWN && deltaHcKjPerMol > 0.0;
        }

        /** True when the value is an engineering estimate, not literature. */
        public boolean estimated()
        {
            return known() && confidence == Confidence.ESTIMATED;
        }

        /** TNT-equivalent kilograms per mole; 0 when UNKNOWN. */
        public double tntKgPerMol()
        {
            return known() ? deltaHcKjPerMol / TNT_KJ_PER_KG : 0.0;
        }

        /** One-line provenance summary used by tests, commands and the report. */
        public String summary()
        {
            if (!known())
                return UNKNOWN + " (" + reason + ")";
            return String.format(Locale.ROOT, "%s: Hc=%.1f kJ/mol (%s%s)",
                    label, deltaHcKjPerMol, method.key(),
                    groups.isEmpty() ? "" : ", " + String.join(",", groups));
        }
    }

    /** Audit verdict of one estimate against a literature value. */
    public enum AuditStatus
    {
        /** Within {@value #AUDIT_TOLERANCE} of the literature value. */
        PASS,
        /** Outside the window; the value is labelled {@value #LEGACY_OR_UNKNOWN}. */
        LEGACY_OR_UNKNOWN;

        /** Report label, e.g. {@code "LEGACY/UNKNOWN"}. */
        public String label()
        {
            return this == PASS ? "PASS" : CombustionHeatEstimator.LEGACY_OR_UNKNOWN;
        }
    }

    /**
     * One row of the literature audit.
     *
     * @param substanceId       id used by the report/test
     * @param estimatedKjPerMol produced estimate
     * @param literatureKjPerMol reference value used for the comparison
     * @param relativeDeviation signed relative deviation, NaN for bad input
     * @param status            PASS or LEGACY/UNKNOWN
     */
    public record Audit(String substanceId, double estimatedKjPerMol, double literatureKjPerMol,
                        double relativeDeviation, AuditStatus status)
    {
        public Audit
        {
            substanceId = substanceId == null ? "" : substanceId;
            status = status == null ? AuditStatus.LEGACY_OR_UNKNOWN : status;
        }

        public boolean passed()
        {
            return status == AuditStatus.PASS;
        }
    }

    private static final Map<String, Estimate> CACHE = new ConcurrentHashMap<>();

    private CombustionHeatEstimator()
    {
    }

    /** Estimates with literature-property precedence; UNKNOWN is never a guess. */
    public static Estimate estimate(Substance substance)
    {
        return estimate(substance, extrasOf(substance), true);
    }

    /** Estimates with an explicit species-extras snapshot and literature precedence. */
    public static Estimate estimate(Substance substance, SpeciesExtras extras)
    {
        return estimate(substance, extras, true);
    }

    /**
     * Estimates from formula/structure only, ignoring the authored
     * {@code enthalpy_combustion} property. This is the audited path: it shows
     * what the estimator would produce for a molecule without data.
     */
    public static Estimate estimateComposition(Substance substance)
    {
        return estimate(substance, extrasOf(substance), false);
    }

    /** Composition-only estimate against an explicit species-extras snapshot. */
    public static Estimate estimateComposition(Substance substance, SpeciesExtras extras)
    {
        return estimate(substance, extras, false);
    }

    private static Estimate estimate(Substance substance, SpeciesExtras extras, boolean useLiterature)
    {
        if (substance == null)
            return unknown("no substance", false);
        SpeciesExtras data = extras == null ? SpeciesExtras.EMPTY : extras;
        String key = cacheKey(substance, data, useLiterature);
        Estimate cached = CACHE.get(key);
        if (cached != null) return cached;
        Estimate computed = compute(substance, data, useLiterature);
        CACHE.put(key, computed);
        return computed;
    }

    /** Drops the memoised estimates; call after a substance/data reload. */
    public static void clearCache()
    {
        CACHE.clear();
    }

    /** True when the formula contains an element that complete combustion can oxidise. */
    public static boolean isCombustible(Substance substance)
    {
        if (substance == null) return false;
        Composition composition = compositionOf(substance);
        return composition != null && combustible(composition);
    }

    /**
     * Compares one estimate with a literature value and applies the ±30% gate.
     * A non-positive or non-finite pair cannot pass and is labelled
     * {@value #LEGACY_OR_UNKNOWN} rather than being silently accepted.
     */
    public static Audit audit(String substanceId, double estimatedKjPerMol, double literatureKjPerMol)
    {
        if (!Double.isFinite(estimatedKjPerMol) || estimatedKjPerMol <= 0
                || !Double.isFinite(literatureKjPerMol) || literatureKjPerMol <= 0)
            return new Audit(substanceId, estimatedKjPerMol, literatureKjPerMol, Double.NaN,
                    AuditStatus.LEGACY_OR_UNKNOWN);
        double deviation = (estimatedKjPerMol - literatureKjPerMol) / literatureKjPerMol;
        AuditStatus status = Math.abs(deviation) <= AUDIT_TOLERANCE
                ? AuditStatus.PASS : AuditStatus.LEGACY_OR_UNKNOWN;
        return new Audit(substanceId, estimatedKjPerMol, literatureKjPerMol, deviation, status);
    }

    // ------------------------------------------------------------- compute ----

    private static Estimate compute(Substance substance, SpeciesExtras extras, boolean useLiterature)
    {
        if (useLiterature)
        {
            Estimate literature = fromProperty(extras);
            if (literature != null) return literature;
        }
        if (substance.formula() == null || substance.formula().isBlank())
            return unknown("no formula", false);
        if (substance.hasFlag("ion"))
            return unknown("ionic species has no standard heat of combustion", false);

        Composition composition = compositionOf(substance);
        if (composition == null)
            return unknown("unparseable formula: " + substance.formula(), false);

        for (String element : composition.elements().keySet())
            if (!SUPPORTED_ELEMENTS.contains(element))
                return unknown("unsupported element: " + element, false);
        if (!combustible(composition))
            return unknown("no oxidisable fuel element", false);

        double baseline = baseline(composition);
        Map<String, Integer> motives = new LinkedHashMap<>();
        Method method = Method.ELEMENT_FORMULA;
        if (extras.hasStructure())
        {
            Map<String, Integer> structural = structureMotives(extras, composition);
            if (structural != null)
            {
                motives.putAll(structural);
                if (!motives.isEmpty()) method = Method.GROUP_CONTRIBUTION;
            }
        }
        double correction = 0.0;
        for (String group : orderedGroups(motives))
            correction += INCREMENTS.getOrDefault(group, 0.0) * motives.getOrDefault(group, 0);
        double heat = baseline + correction;
        if (!Double.isFinite(heat) || heat <= 0.0)
            return unknown("non-positive estimate (" + heat + " kJ/mol)", true);

        List<String> groups = orderedGroups(motives);
        String source = ESTIMATED + " (" + method.key() + ")";
        return new Estimate(Confidence.ESTIMATED, ESTIMATED, heat, method, groups, source, "", true);
    }

    private static Estimate fromProperty(SpeciesExtras extras)
    {
        Optional<PropertyValue> property = extras.property(PROPERTY);
        if (property.isEmpty()) return null;
        PropertyValue value = property.get();
        if (!Double.isFinite(value.value()) || Math.abs(value.value()) <= 0.0) return null;
        Confidence confidence = value.estimate() ? Confidence.ESTIMATED : Confidence.LITERATURE;
        String label = labelOf(confidence);
        return new Estimate(confidence, label, Math.abs(value.value()),
                Method.LITERATURE_PROPERTY, List.of(), value.source(), "", true);
    }

    private static String labelOf(Confidence confidence)
    {
        if (confidence == Confidence.LITERATURE) return LITERATURE;
        if (confidence == Confidence.ESTIMATED) return ESTIMATED;
        return UNKNOWN;
    }

    private static Estimate unknown(String reason, boolean combustible)
    {
        return new Estimate(Confidence.UNKNOWN, UNKNOWN, Double.NaN, Method.NONE,
                List.of(), UNKNOWN, reason, combustible);
    }

    private static SpeciesExtras extrasOf(Substance substance)
    {
        if (substance == null) return SpeciesExtras.EMPTY;
        return SubstanceManager.extras(substance.id()).orElse(SpeciesExtras.EMPTY);
    }

    private static String cacheKey(Substance substance, SpeciesExtras extras, boolean literature)
    {
        return (literature ? "L|" : "C|") + substance.id() + "|" + substance.formula()
                + "|" + extras.hashCode();
    }

    private static Composition compositionOf(Substance substance)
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

    private static double baseline(Composition composition)
    {
        return 393.5 * composition.count("C")
                + 120.9 * composition.count("H")
                + 296.8 * composition.count("S")
                - 160.0 * composition.count("O");
    }

    /**
     * True when the composition contains an element that can be oxidised to a
     * stable product: carbon not already fully oxidised, sulfur, or hydrogen in
     * a reduced compound. Water, oxygen, CO2, SO2, NO and N2O are rejected.
     */
    private static boolean combustible(Composition composition)
    {
        int carbon = composition.count("C");
        int hydrogen = composition.count("H");
        int oxygen = composition.count("O");
        int sulfur = composition.count("S");
        if (carbon > 0)
            return hydrogen > 0 || oxygen < 2 * carbon;
        if (sulfur > 0)
            return hydrogen > 0 || carbon > 0;
        return hydrogen > 0 && oxygen == 0;
    }

    // ------------------------------------------------------------ structure ----

    /**
     * Group motives of an authored structure.
     *
     * @return null when the structure cannot be trusted (atom set differs from
     *         the formula); an empty map when it matches but exposes no motive
     */
    private static Map<String, Integer> structureMotives(SpeciesExtras extras, Composition composition)
    {
        List<Atom> atoms = extras.atoms();
        if (atoms.isEmpty()) return Map.of();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Atom atom : atoms)
        {
            if (atom == null) return null;
            counts.merge(atom.element(), 1, Integer::sum);
        }
        if (!counts.equals(composition.elements())) return null;

        List<String> declared = canonicalGroups(extras.functionalGroups());
        if (!declared.isEmpty()) return counts(declared);
        return detected(extras);
    }

    private static Map<String, Integer> counts(List<String> groups)
    {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (String group : groups)
            if (group != null && !group.isBlank()) result.merge(group, 1, Integer::sum);
        return result;
    }

    private static List<String> canonicalGroups(List<String> functionalGroups)
    {
        if (functionalGroups == null || functionalGroups.isEmpty()) return List.of();
        LinkedHashSet<String> groups = new LinkedHashSet<>();
        for (String name : functionalGroups)
        {
            String canonical = canonicalGroup(name);
            if (canonical != null) groups.add(canonical);
        }
        return List.copyOf(groups);
    }

    private static String canonicalGroup(String name)
    {
        if (name == null) return null;
        return switch (name.trim().toLowerCase(Locale.ROOT))
        {
            case "hydroxyl" -> "HYDROXYL";
            case "carbonyl" -> "CARBONYL";
            case "aldehyde" -> "ALDEHYDE";
            case "ketone" -> "KETONE";
            case "carboxyl", "carboxylic", "acid" -> "CARBOXYL";
            case "ester" -> "ESTER";
            case "ether" -> "ETHER";
            case "amine" -> "AMINE";
            case "amide" -> "AMIDE";
            case "nitrile", "cyano" -> "NITRILE";
            case "nitro" -> "NITRO";
            case "alkene", "alkenyl" -> "ALKENE";
            case "alkyne", "alkynyl" -> "ALKYNE";
            case "aromatic", "aryl" -> "AROMATIC";
            case "methyl" -> "METHYL";
            case "alkyl" -> "ALKYL";
            case "halo", "halide", "halogen" -> "HALO";
            case "polymer" -> "POLYMER";
            default -> null;
        };
    }

    /** Motive detection for structures that carry no functional-group tags. */
    private static Map<String, Integer> detected(SpeciesExtras extras)
    {
        List<Atom> atoms = extras.atoms();
        List<List<int[]>> neighbours = new ArrayList<>(atoms.size());
        for (int index = 0; index < atoms.size(); index++) neighbours.add(new ArrayList<>());
        for (Bond bond : extras.bonds())
        {
            neighbours.get(bond.first()).add(new int[]{bond.second(), bond.order()});
            neighbours.get(bond.second()).add(new int[]{bond.first(), bond.order()});
        }

        Map<String, Integer> motives = new LinkedHashMap<>();
        for (int index = 0; index < atoms.size(); index++)
        {
            String element = atoms.get(index).element();
            for (int[] neighbour : neighbours.get(index))
            {
                String other = atoms.get(neighbour[0]).element();
                int order = neighbour[1];
                if (index > neighbour[0]) continue; // count each bond once
                if ("C".equals(element) && "C".equals(other))
                {
                    if (order == 2) motives.merge("ALKENE", 1, Integer::sum);
                    else if (order == 3) motives.merge("ALKYNE", 1, Integer::sum);
                }
                else if (order == 3
                        && (("C".equals(element) && "N".equals(other))
                        || ("N".equals(element) && "C".equals(other))))
                    motives.merge("NITRILE", 1, Integer::sum);
            }
        }

        for (int index = 0; index < atoms.size(); index++)
        {
            if (!"C".equals(atoms.get(index).element())) continue;
            if (!hasBond(neighbours.get(index), atoms, "O", 2)) continue;
            List<int[]> carbonNeighbours = neighbours.get(index);
            boolean aldehyde = false;
            boolean carboxyl = false;
            boolean ester = false;
            for (int[] neighbour : carbonNeighbours)
            {
                String other = atoms.get(neighbour[0]).element();
                if ("H".equals(other) && neighbour[1] == 1) aldehyde = true;
                if ("O".equals(other) && neighbour[1] == 1)
                {
                    if (hasElement(neighbours.get(neighbour[0]), atoms, "H"))
                        carboxyl = true;
                    else if (hasElement(neighbours.get(neighbour[0]), atoms, "C"))
                        ester = true;
                }
            }
            if (carboxyl) motives.merge("CARBOXYL", 1, Integer::sum);
            else if (aldehyde) motives.merge("ALDEHYDE", 1, Integer::sum);
            else if (ester) motives.merge("ESTER", 1, Integer::sum);
            else motives.merge("KETONE", 1, Integer::sum);
        }
        return motives;
    }

    private static boolean hasBond(List<int[]> neighbours, List<Atom> atoms,
                                   String element, int order)
    {
        for (int[] neighbour : neighbours)
            if (neighbour[1] == order && element.equals(atoms.get(neighbour[0]).element()))
                return true;
        return false;
    }

    private static boolean hasElement(List<int[]> neighbours, List<Atom> atoms, String element)
    {
        for (int[] neighbour : neighbours)
            if (element.equals(atoms.get(neighbour[0]).element())) return true;
        return false;
    }

    private static List<String> orderedGroups(Map<String, Integer> motives)
    {
        List<String> groups = new ArrayList<>();
        for (String group : GROUP_ORDER)
            if (motives.getOrDefault(group, 0) > 0) groups.add(group);
        for (String group : motives.keySet())
            if (!groups.contains(group) && motives.getOrDefault(group, 0) > 0) groups.add(group);
        return List.copyOf(groups);
    }
}
