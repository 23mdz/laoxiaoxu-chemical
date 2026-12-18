package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceLayers.ElementalSubstance;
import com.chemical.chemistry.SubstanceLayers.Property;
import com.chemical.core.species.impl.SpeciesExtras;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * V14-02/V14-03 runtime wiring: loads the bundled element table and its
 * five-layer elemental substances, then installs every record as a
 * {@link Substance} in {@link SubstanceManager}.
 *
 * <p>The five-layer registry remains the source of truth. This class only
 * adapts a layer-2 {@link ElementalSubstance} into the flat substance record
 * the rest of the game uses. The conversion is deliberately conservative:</p>
 * <ul>
 *   <li>density, melting point and boiling point come from the authored
 *       layer-4 properties when present; missing values fall back to the same
 *       neutral placeholders the legacy substance loader uses;</li>
 *   <li>the room-temperature state comes from the standard state of the
 *       element (a short gas/liquid table, everything else solid); a generated
 *       placeholder never claims a molecular or crystal model;</li>
 *   <li>generated placeholders keep formula = element symbol and are tagged
 *       {@value #ELEMENT_FLAG} and {@value #GENERATED_FLAG}; profile records
 *       are tagged {@value #ELEMENT_FLAG} only;</li>
 *   <li>authored data always wins: an existing non-element substance with the
 *       same id is kept untouched, and an existing by-formula owner keeps
 *       formula precedence even after a profile record with the same formula
 *       is registered (e.g. carbon stays the owner of {@code C}).</li>
 * </ul>
 *
 * <p>{@link SubstanceManager#loadBuiltin()} calls {@link #registerBuiltin()}
 * before the substance JSON files, so during a normal startup/reload the
 * shipped hand-written substances are loaded afterwards and win both id and
 * formula collisions. Config/data-pack substances loaded after the element
 * records can likewise override a generated {@code element_<symbol>}
 * placeholder.</p>
 */
public final class ElementSubstances
{
    /** Marker set on every substance produced by this adapter. */
    public static final String ELEMENT_FLAG = "element";
    /** Extra marker on a layer-2 record whose origin is {@code GENERATED}. */
    public static final String GENERATED_FLAG = "generated";

    private static final int PLACEHOLDER_COLOR = 0xFF9A9A9A;

    /** Elements that are gases at 25 C / 1 atm (within the shipped table and commonly used neighbours). */
    private static final Set<String> GAS_ELEMENTS = Set.of(
            "H", "He", "N", "O", "F", "Ne", "Cl", "Ar", "Kr", "Xe", "Rn");
    /** Elements that are liquids at 25 C / 1 atm. */
    private static final Set<String> LIQUID_ELEMENTS = Set.of("Br", "Hg");

    /**
     * Standard atomic masses for shipped elements absent from
     * {@link FormulaParser#MASSES}. Kept local so this wiring slice does not
     * have to modify the shared formula parser.
     */
    private static final Map<String, Double> ATOMIC_MASS_FALLBACK = Map.ofEntries(
            Map.entry("V", 50.9415), Map.entry("Ga", 69.723), Map.entry("Ge", 72.630),
            Map.entry("Y", 88.90584), Map.entry("Zr", 91.224), Map.entry("Nb", 92.90637),
            Map.entry("Ru", 101.07), Map.entry("Rh", 102.90549), Map.entry("Pd", 106.42),
            Map.entry("In", 114.818), Map.entry("Cs", 132.90545), Map.entry("La", 138.90547));

    /**
     * Outcome of one registration pass. {@code elements}/{@code substances}
     * mirror the five-layer report; {@code registered} counts records actually
     * installed, {@code skipped} the ones an authored id kept out.
     */
    public record LoadReport(int elements,
                             int substances,
                             int registered,
                             int skipped,
                             int explicitSubstances,
                             int generatedSubstances,
                             List<String> errors)
    {
        public LoadReport
        {
            errors = errors == null ? List.of() : List.copyOf(errors);
        }

        public boolean ok()
        {
            return errors.isEmpty();
        }
    }

    private static volatile LoadReport lastReport = new LoadReport(0, 0, 0, 0, 0, 0, List.of());

    private ElementSubstances()
    {
    }

    /** Alias of {@link #registerBuiltin()}; named for symmetry with the other registries. */
    public static LoadReport loadBuiltin()
    {
        return registerBuiltin();
    }

    /** Re-reads the element table and profiles and reinstalls all elemental substances. */
    public static LoadReport reload()
    {
        return registerBuiltin();
    }

    /**
     * Loads the bundled element table and five-layer substances and registers
     * them. Never throws: malformed data stays in {@link LoadReport#errors()}
     * and the remaining records still register.
     */
    public static synchronized LoadReport registerBuiltin()
    {
        return registerRecords(SubstanceLayersRegistry.reload());
    }

    /**
     * Registers whatever the five-layer registry currently holds without
     * discarding runtime profile overrides made through
     * {@link SubstanceLayersRegistry#applyProfile(String, String)}. Records
     * that were installed by this adapter but are no longer in the catalog
     * (for example a generated placeholder replaced by an explicit profile)
     * are removed from {@link SubstanceManager}.
     */
    public static synchronized LoadReport registerCurrent()
    {
        return registerRecords(SubstanceLayersRegistry.loadBuiltin());
    }

    private static LoadReport registerRecords(SubstanceLayersRegistry.LoadReport layerReport)
    {
        List<String> errors = new ArrayList<>(layerReport.errors());
        List<ElementalSubstance> records = new ArrayList<>(SubstanceLayersRegistry.substances().values());
        Set<String> currentIds = new LinkedHashSet<>();
        for (ElementalSubstance record : records) currentIds.add(record.id());

        // Authored substances (no element marker) always keep formula
        // precedence. Snapshot them before element records and stale element
        // records touch the by-formula index.
        Map<String, Substance> authoredByFormula = new LinkedHashMap<>();
        Map<String, SpeciesExtras> authoredExtras = new LinkedHashMap<>();
        for (Substance substance : SubstanceManager.sorted())
        {
            if (substance.hasFlag(ELEMENT_FLAG)) continue;
            if (substance.formula() != null && !substance.formula().isBlank())
                authoredByFormula.putIfAbsent(SubstanceManager.normalizeFormula(substance.formula()), substance);
            authoredExtras.putIfAbsent(substance.id(),
                    SubstanceManager.extras(substance.id()).orElse(SpeciesExtras.EMPTY));
        }

        // Collect the formulas whose by-formula owner could change: the
        // records we are about to register and the stale adapter records we
        // are about to remove.
        Set<String> touchedFormulas = new LinkedHashSet<>();
        for (ElementalSubstance record : records)
            touchedFormulas.add(SubstanceManager.normalizeFormula(record.formula()));

        List<String> staleIds = new ArrayList<>();
        for (Substance substance : SubstanceManager.all())
        {
            if (!substance.hasFlag(ELEMENT_FLAG)) continue;
            if (currentIds.contains(substance.id())) continue;
            staleIds.add(substance.id());
            touchedFormulas.add(SubstanceManager.normalizeFormula(substance.formula()));
        }

        Map<String, Substance> previousFormulaOwners = new LinkedHashMap<>();
        for (String formula : touchedFormulas)
        {
            Substance owner = authoredByFormula.get(formula);
            if (owner != null) previousFormulaOwners.put(formula, owner);
        }

        // Drop adapter records that the catalog no longer contains.
        for (String staleId : staleIds) SubstanceManager.remove(staleId);

        int registered = 0;
        for (ElementalSubstance record : records)
        {
            Substance existing = SubstanceManager.get(record.id()).orElse(null);
            if (existing != null && !existing.hasFlag(ELEMENT_FLAG))
            {
                // Authored data with this id wins; never replace it.
                continue;
            }
            Substance substance;
            try
            {
                substance = toSubstance(record);
            }
            catch (RuntimeException e)
            {
                errors.add("cannot register element substance '" + record.id() + "': " + describe(e));
                continue;
            }
            SubstanceManager.register(substance, SpeciesExtras.EMPTY);
            registered++;
        }

        // Restore authored formula precedence that element records or stale
        // adapter records displaced. A full load registers the hand-written
        // substances after this method, so the loop is normally empty there.
        for (Map.Entry<String, Substance> entry : previousFormulaOwners.entrySet())
        {
            Substance owner = entry.getValue();
            Substance current = SubstanceManager.byFormula(entry.getKey()).orElse(null);
            if (current != null && current.id().equals(owner.id())) continue;
            SubstanceManager.register(owner, authoredExtras.getOrDefault(owner.id(), SpeciesExtras.EMPTY));
        }

        LoadReport report = new LoadReport(layerReport.elements(), layerReport.substances(),
                registered, layerReport.substances() - registered,
                layerReport.explicitSubstances(), layerReport.generatedSubstances(), errors);
        lastReport = report;
        return report;
    }

    /** Report of the last {@link #registerBuiltin()} call (all zeros before the first call). */
    public static LoadReport lastLoadReport()
    {
        return lastReport;
    }

    // ------------------------------------------------------------ conversion ----

    private static Substance toSubstance(ElementalSubstance record)
    {
        if (!ElementRegistry.isKnown(record.elementSymbol()))
            throw new IllegalArgumentException("unknown element '" + record.elementSymbol() + "'");
        SubstanceState state = defaultState(record.elementSymbol());
        double defaultDensity = state == SubstanceState.GAS ? 0.001 : 1.0;
        double density = property(record, SubstanceLayers.DENSITY).orElse(defaultDensity);
        if (!Double.isFinite(density) || density <= 0.0) density = defaultDensity;
        double melting = property(record, SubstanceLayers.MELTING_POINT)
                .orElse(state == SubstanceState.GAS ? -200.0 : 0.0);
        double boiling = property(record, SubstanceLayers.BOILING_POINT)
                .orElse(state == SubstanceState.GAS ? -100.0 : 100.0);
        if (!Double.isFinite(melting)) melting = state == SubstanceState.GAS ? -200.0 : 0.0;
        if (!Double.isFinite(boiling)) boiling = state == SubstanceState.GAS ? -100.0 : 100.0;
        double molarMass = molarMass(record).orElseThrow(() -> new IllegalArgumentException(
                "no atomic mass available for formula '" + record.formula() + "'"));
        Set<String> flags = record.generated()
                ? Set.of(ELEMENT_FLAG, GENERATED_FLAG)
                : Set.of(ELEMENT_FLAG);
        return new Substance(record.id(), record.formula(), record.name(), record.nameZh(),
                state, PLACEHOLDER_COLOR, density, molarMass, melting, boiling, flags);
    }

    private static OptionalDouble property(ElementalSubstance record, String name)
    {
        Optional<Property> property = record.properties().find(name);
        if (property.isEmpty()) return OptionalDouble.empty();
        double value = property.get().value();
        return Double.isFinite(value) ? OptionalDouble.of(value) : OptionalDouble.empty();
    }

    private static OptionalDouble molarMass(ElementalSubstance record)
    {
        try
        {
            double mass = FormulaParser.parse(record.formula()).molarMass();
            if (Double.isFinite(mass) && mass > 0.0) return OptionalDouble.of(mass);
        }
        catch (RuntimeException ignored)
        {
            // fall through to the element fallback below
        }
        if (record.formula().equals(record.elementSymbol()))
        {
            Double mass = ATOMIC_MASS_FALLBACK.get(record.elementSymbol());
            if (mass != null) return OptionalDouble.of(mass);
            mass = FormulaParser.MASSES.get(record.elementSymbol());
            if (mass != null) return OptionalDouble.of(mass);
        }
        return OptionalDouble.empty();
    }

    /** Standard room-temperature state; everything not listed is treated as a solid. */
    private static SubstanceState defaultState(String symbol)
    {
        if (GAS_ELEMENTS.contains(symbol)) return SubstanceState.GAS;
        if (LIQUID_ELEMENTS.contains(symbol)) return SubstanceState.LIQUID;
        return SubstanceState.SOLID;
    }

    private static String describe(Throwable error)
    {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }
}
