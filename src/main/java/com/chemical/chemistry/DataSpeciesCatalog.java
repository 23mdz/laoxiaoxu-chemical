package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.core.species.SpeciesApi.Atom;
import com.chemical.core.species.SpeciesApi.Bond;
import com.chemical.core.species.SpeciesApi.FunctionalGroup;
import com.chemical.core.species.SpeciesApi.MolecularGraph;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.PropertyValue;
import com.chemical.core.species.SpeciesApi.SpeciesCatalog;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.species.impl.ConservationValidator;
import com.chemical.core.species.impl.ConservationValidator.Component;
import com.chemical.core.species.impl.ConservationValidator.Kind;
import com.chemical.core.species.impl.ConservationValidator.Report;
import com.chemical.core.species.impl.ConservationValidator.Violation;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Read-only P3 species catalog backed by the legacy {@link SubstanceManager}
 * table. Every substance is mapped to a {@link SpeciesDescriptor} (id, formula,
 * phase, optional functional groups / graph / properties); substances whose
 * JSON has no P3 fields still produce a valid descriptor with empty optionals,
 * so old substance files and old saves keep loading unchanged.
 *
 * <p>This adapter also owns the JSON parsing for the optional
 * {@code functional_groups}, {@code structure} and {@code properties} fields
 * and the reaction conservation gate (mass / element / charge) used by the
 * audit tooling. It is deliberately side-effect free apart from
 * {@link #fromRegistered()}: tests can build a catalog from an explicit
 * substance list without touching Minecraft's data loading.</p>
 */
public final class DataSpeciesCatalog implements SpeciesCatalog
{
    private final com.chemical.core.species.impl.DataSpeciesCatalog delegate;
    private final Map<String, Substance> substances;
    private final Map<String, SpeciesExtras> extras;

    private DataSpeciesCatalog(com.chemical.core.species.impl.DataSpeciesCatalog delegate,
                               Map<String, Substance> substances,
                               Map<String, SpeciesExtras> extras)
    {
        this.delegate = delegate;
        this.substances = substances;
        this.extras = extras;
    }

    /**
     * Builds the catalog from an explicit substance list plus its optional P3
     * data. Entries without extras get {@link SpeciesExtras#EMPTY}; descriptors
     * are built for every substance so the legacy API stays complete.
     */
    public static DataSpeciesCatalog of(Collection<Substance> substances, Map<String, SpeciesExtras> extras)
    {
        if (substances == null) throw new IllegalArgumentException("substances must not be null");
        Map<String, Substance> byId = new LinkedHashMap<>();
        Map<String, SpeciesExtras> extrasById = new HashMap<>();
        List<SpeciesDescriptor> descriptors = new ArrayList<>();
        List<Substance> sorted = new ArrayList<>();
        for (Substance substance : substances)
        {
            if (substance == null) throw new IllegalArgumentException("null substance");
            sorted.add(substance);
        }
        sorted.sort(Comparator.comparing(Substance::id));
        for (Substance substance : sorted)
        {
            if (byId.put(substance.id(), substance) != null)
                throw new IllegalArgumentException("duplicate substance id '" + substance.id() + "'");
            SpeciesExtras speciesExtras = extras == null
                    ? SpeciesExtras.EMPTY
                    : extras.getOrDefault(substance.id(), SpeciesExtras.EMPTY);
            extrasById.put(substance.id(), speciesExtras);
            descriptors.add(descriptor(substance, speciesExtras));
        }
        return new DataSpeciesCatalog(
                com.chemical.core.species.impl.DataSpeciesCatalog.of(descriptors), byId, extrasById);
    }

    /** Catalog for everything currently registered in {@link SubstanceManager}. */
    public static DataSpeciesCatalog fromRegistered()
    {
        return of(SubstanceManager.all(), SubstanceManager.allExtras());
    }

    @Override
    public Optional<SpeciesDescriptor> find(SpeciesId id)
    {
        return delegate.find(id);
    }

    public Optional<SpeciesDescriptor> find(String id)
    {
        return delegate.find(id);
    }

    @Override
    public Collection<SpeciesId> ids()
    {
        return delegate.ids();
    }

    public int size()
    {
        return delegate.size();
    }

    public Optional<Substance> substance(String id)
    {
        return Optional.ofNullable(id == null ? null : substances.get(id));
    }

    public Optional<SpeciesExtras> extras(String id)
    {
        return Optional.ofNullable(id == null ? null : extras.get(id));
    }

    private static SpeciesDescriptor descriptor(Substance substance, SpeciesExtras extras)
    {
        Set<FunctionalGroup> groups = new LinkedHashSet<>();
        for (String group : extras.functionalGroups()) groups.add(new FunctionalGroup(group));
        Optional<MolecularGraph> graph = extras.atoms().isEmpty()
                ? Optional.empty()
                : Optional.of(new ArrayGraph(extras.atoms(), extras.bonds()));
        Map<String, PropertyValue> properties = new LinkedHashMap<>();
        for (PropertyValue property : extras.properties()) properties.put(property.name(), property);
        return new SpeciesDescriptor(new SpeciesId(substance.id()), substance.formula(),
                phaseOf(substance), groups, graph, properties);
    }

    /**
     * Legacy substances have no charge field; a formula annotated with
     * "(aq)" is reported as an aqueous species, everything else follows the
     * room-temperature state. HCl(aq) is the only current example.
     */
    private static Phase phaseOf(Substance substance)
    {
        String formula = substance.formula() == null ? "" : substance.formula().replace(" ", "").toLowerCase(Locale.ROOT);
        if (formula.contains("(aq)")) return Phase.AQUEOUS;
        return switch (substance.state())
        {
            case SOLID -> Phase.SOLID;
            case LIQUID -> Phase.LIQUID;
            case GAS -> Phase.GAS;
        };
    }

    private record ArrayGraph(List<Atom> atoms, List<Bond> bonds) implements MolecularGraph
    {
    }

    // ------------------------------------------------------------------
    // Optional P3 JSON fields
    // ------------------------------------------------------------------

    /**
     * Parses the optional {@code common_name}, {@code functional_groups},
     * {@code structure} and {@code properties} fields of one substance entry.
     *
     * <p>Old entries without any of them return {@link SpeciesExtras#EMPTY}.
     * Malformed optional data throws {@link IllegalArgumentException} so the
     * caller rejects the entry (logged) instead of loading it partially; the
     * Python audit reports the same problems.</p>
     *
     * @param formula the substance formula, used to cross-check the atom graph
     */
    public static SpeciesExtras parseExtras(JsonObject object, String formula)
    {
        if (object == null) throw new IllegalArgumentException("substance entry must not be null");
        String commonName = parseCommonName(object);
        List<String> functionalGroups = parseFunctionalGroups(object);
        List<Atom> atoms = new ArrayList<>();
        List<Bond> bonds = new ArrayList<>();
        if (object.has("structure") && !object.get("structure").isJsonNull())
        {
            JsonElement structure = object.get("structure");
            if (!structure.isJsonObject())
                throw new IllegalArgumentException("structure must be an object");
            parseStructure(structure.getAsJsonObject(), atoms, bonds);
        }
        List<PropertyValue> properties = parseProperties(object);
        SpeciesExtras extras = new SpeciesExtras(commonName, functionalGroups, atoms, bonds, properties);
        if (extras.hasStructure()) validateStructureAgainstFormula(formula, extras);
        return extras;
    }

    /** Top-level {@code common_name}; missing, null or blank entries default to empty. */
    private static String parseCommonName(JsonObject object)
    {
        JsonElement element = object.get("common_name");
        if (element == null || element.isJsonNull()) return "";
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("common_name must be a string");
        return element.getAsString().trim();
    }

    private static List<String> parseFunctionalGroups(JsonObject object)
    {
        List<String> groups = new ArrayList<>();
        JsonElement element = object.get("functional_groups");
        if (element == null || element.isJsonNull()) return groups;
        if (!element.isJsonArray())
            throw new IllegalArgumentException("functional_groups must be an array");
        JsonArray array = element.getAsJsonArray();
        for (int i = 0; i < array.size(); i++)
        {
            JsonElement item = array.get(i);
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("functional_groups[" + i + "] must be a string");
            String name = item.getAsString().trim().toLowerCase(Locale.ROOT);
            if (name.isEmpty())
                throw new IllegalArgumentException("functional_groups[" + i + "] must not be blank");
            groups.add(name);
        }
        return groups;
    }

    private static void parseStructure(JsonObject structure, List<Atom> atoms, List<Bond> bonds)
    {
        JsonElement atomsElement = structure.get("atoms");
        if (atomsElement == null || !atomsElement.isJsonArray())
            throw new IllegalArgumentException("structure.atoms must be an array");
        JsonArray atomsArray = atomsElement.getAsJsonArray();
        if (atomsArray.size() == 0)
            throw new IllegalArgumentException("structure.atoms must not be empty");
        for (int i = 0; i < atomsArray.size(); i++)
        {
            JsonElement item = atomsArray.get(i);
            if (!item.isJsonObject())
                throw new IllegalArgumentException("structure.atoms[" + i + "] must be an object");
            JsonObject atom = item.getAsJsonObject();
            String elementName = requiredString(atom, "element", "structure.atoms[" + i + "]");
            int charge = 0;
            if (atom.has("formal_charge") && !atom.get("formal_charge").isJsonNull())
                charge = requiredInt(atom, "formal_charge", "structure.atoms[" + i + "]");
            atoms.add(new Atom(elementName, charge));
        }
        JsonElement bondsElement = structure.get("bonds");
        if (bondsElement == null || bondsElement.isJsonNull()) return;
        if (!bondsElement.isJsonArray())
            throw new IllegalArgumentException("structure.bonds must be an array");
        JsonArray bondsArray = bondsElement.getAsJsonArray();
        for (int i = 0; i < bondsArray.size(); i++)
        {
            JsonElement item = bondsArray.get(i);
            if (!item.isJsonObject())
                throw new IllegalArgumentException("structure.bonds[" + i + "] must be an object");
            JsonObject bond = item.getAsJsonObject();
            int first = requiredInt(bond, "first", "structure.bonds[" + i + "]");
            int second = requiredInt(bond, "second", "structure.bonds[" + i + "]");
            int order = requiredInt(bond, "order", "structure.bonds[" + i + "]");
            Bond parsed;
            try
            {
                parsed = new Bond(first, second, order);
            }
            catch (IllegalArgumentException e)
            {
                throw new IllegalArgumentException("structure.bonds[" + i + "]: " + e.getMessage());
            }
            if (first >= atoms.size() || second >= atoms.size())
                throw new IllegalArgumentException("structure.bonds[" + i + "] references atom "
                        + Math.max(first, second) + " but only " + atoms.size() + " atoms are declared");
            bonds.add(parsed);
        }
    }

    private static List<PropertyValue> parseProperties(JsonObject object)
    {
        List<PropertyValue> properties = new ArrayList<>();
        JsonElement element = object.get("properties");
        if (element == null || element.isJsonNull()) return properties;
        if (!element.isJsonArray())
            throw new IllegalArgumentException("properties must be an array");
        JsonArray array = element.getAsJsonArray();
        Set<String> names = new LinkedHashSet<>();
        for (int i = 0; i < array.size(); i++)
        {
            JsonElement item = array.get(i);
            if (!item.isJsonObject())
                throw new IllegalArgumentException("properties[" + i + "] must be an object");
            JsonObject property = item.getAsJsonObject();
            String where = "properties[" + i + "]";
            String name = requiredString(property, "name", where);
            where = "properties['" + name + "']";
            if (!names.add(name))
                throw new IllegalArgumentException("duplicate property '" + name + "'");
            double value = requiredNumber(property, "value", where);
            String unit = requiredString(property, "unit", where);
            String source = requiredString(property, "source", where);
            double confidence = requiredNumber(property, "confidence", where);
            double temperatureMinK = optionalNumber(property, "temperature_min_k", Double.NaN);
            double temperatureMaxK = optionalNumber(property, "temperature_max_k", Double.NaN);
            boolean estimate = optionalBoolean(property, "estimate", false);
            properties.add(new PropertyValue(name, value, unit, source, confidence,
                    temperatureMinK, temperatureMaxK, estimate));
        }
        return properties;
    }

    private static void validateStructureAgainstFormula(String formula, SpeciesExtras extras)
    {
        FormulaParser.Composition composition;
        try
        {
            composition = FormulaParser.parse(formula);
        }
        catch (RuntimeException e)
        {
            throw new IllegalArgumentException("structure declared but formula '" + formula
                    + "' cannot be parsed: " + e.getMessage());
        }
        Map<String, Integer> atomCounts = new java.util.TreeMap<>();
        for (Atom atom : extras.atoms()) atomCounts.merge(atom.element(), 1, Integer::sum);
        Map<String, Integer> formulaCounts = new java.util.TreeMap<>(composition.elements());
        if (!atomCounts.equals(formulaCounts))
            throw new IllegalArgumentException("structure atoms " + atomCounts
                    + " do not match formula '" + formula + "' " + formulaCounts);
    }

    private static String requiredString(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + "." + field + " must be a string");
        String value = element.getAsString().trim();
        if (value.isEmpty()) throw new IllegalArgumentException(where + "." + field + " must not be blank");
        return value;
    }

    private static double requiredNumber(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + "." + field + " must be a number");
        double value = element.getAsDouble();
        if (!Double.isFinite(value))
            throw new IllegalArgumentException(where + "." + field + " must be finite");
        return value;
    }

    private static double optionalNumber(JsonObject object, String field, double fallback)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull()) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(field + " must be a number");
        double value = element.getAsDouble();
        if (!Double.isFinite(value))
            throw new IllegalArgumentException(field + " must be finite");
        return value;
    }

    private static boolean optionalBoolean(JsonObject object, String field, boolean fallback)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull()) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException(field + " must be a boolean");
        return element.getAsBoolean();
    }

    private static int requiredInt(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + "." + field + " must be an integer");
        double number = element.getAsDouble();
        int value = (int) number;
        if (!Double.isFinite(number) || value != number)
            throw new IllegalArgumentException(where + "." + field + " must be an integer");
        return value;
    }

    // ------------------------------------------------------------------
    // Reaction conservation gate
    // ------------------------------------------------------------------

    /** One stoichiometric amount from the reaction JSON ({@code id} + {@code grams}). */
    public record Amount(String id, double grams)
    {
        public Amount
        {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("amount id must not be blank");
            if (!Double.isFinite(grams)) throw new IllegalArgumentException("amount grams must be finite: " + grams);
        }
    }

    /**
     * Validates one reaction's mass, element and charge balance. This is the
     * hook the reaction loader is expected to call; an imbalanced entry must be
     * rejected (logged) instead of registered.
     */
    public Report checkReaction(List<Amount> reactants, List<Amount> products)
    {
        return checkReaction(reactants, products, ConservationValidator.DEFAULT_RELATIVE_TOLERANCE);
    }

    public Report checkReaction(List<Amount> reactants, List<Amount> products, double relativeTolerance)
    {
        if (reactants == null) throw new IllegalArgumentException("reactants must not be null");
        if (products == null) throw new IllegalArgumentException("products must not be null");
        List<Violation> violations = new ArrayList<>();
        List<Component> left = resolve(reactants, violations);
        List<Component> right = resolve(products, violations);
        violations.addAll(ConservationValidator.check(left, right, relativeTolerance).violations());
        return new Report(violations);
    }

    private List<Component> resolve(List<Amount> amounts, List<Violation> violations)
    {
        List<Component> components = new ArrayList<>();
        for (Amount amount : amounts)
        {
            if (amount == null)
            {
                violations.add(new Violation(Kind.INVALID_AMOUNT, "null amount"));
                continue;
            }
            if (!(amount.grams() > 0))
            {
                violations.add(new Violation(Kind.INVALID_AMOUNT,
                        "species '" + amount.id() + "' has non-positive grams: " + amount.grams()));
                continue;
            }
            Substance substance = substances.get(amount.id());
            if (substance == null)
            {
                violations.add(new Violation(Kind.UNKNOWN_SPECIES,
                        "unknown species '" + amount.id() + "'"));
                continue;
            }
            FormulaParser.Composition composition;
            try
            {
                composition = FormulaParser.parse(substance.formula());
            }
            catch (RuntimeException e)
            {
                violations.add(new Violation(Kind.INVALID_FORMULA,
                        "species '" + substance.id() + "' formula '" + substance.formula()
                                + "' cannot be parsed: " + e.getMessage()));
                continue;
            }
            SpeciesExtras speciesExtras = extras.getOrDefault(substance.id(), SpeciesExtras.EMPTY);
            double moles = amount.grams() / substance.molarMass();
            components.add(new Component(substance.id(), substance.formula(), composition.elements(),
                    substance.molarMass(), moles, speciesExtras.totalFormalCharge()));
        }
        return components;
    }
}
