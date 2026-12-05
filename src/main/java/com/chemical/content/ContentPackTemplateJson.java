package com.chemical.content;

import com.chemical.core.sandbox.Atom;
import com.chemical.core.sandbox.FunctionalGroupPattern;
import com.chemical.core.sandbox.MolecularGraph;
import com.chemical.core.sandbox.ReactionConditions;
import com.chemical.core.sandbox.ReactionTemplate;
import com.chemical.core.sandbox.SandboxException;
import com.chemical.core.sandbox.SandboxTemplates;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parser for the content-pack {@code reaction_templates} payload.
 *
 * <p>Format ({@code {"templates":[...]}}):</p>
 * <pre>{@code
 * {
 *   "id": "p39_amide_condensation",
 *   "name": "Secondary amine amide condensation",
 *   "description": "R2NH + R'COOH -> R2N-CO-R' + H2O",
 *   "substrates": [{"key": "amine", "pattern": "p39_secondary_amine", "reactant": 0}],
 *   "map": [{"from": "n", "to": "p_n"}],
 *   "new_atoms": [{"label": "p_c", "element": "C"}],
 *   "bonds": [{"op": "add", "first": "p_n", "second": "p_c", "order": 1}],
 *   "atoms": [{"op": "implicit_h", "atom": "p_n", "delta": -1}],
 *   "byproducts": [{"id": "water", "substance_id": "water",
 *                   "graph": {"atoms": [{"element": "O"}, {"element": "H"}, {"element": "H"}],
 *                             "bonds": [{"first": 0, "second": 1, "order": 1},
 *                                       {"first": 0, "second": 2, "order": 1}]}}],
 *   "conditions": {"temperature_k": [380, 460], "catalyst": "sulfuric_acid",
 *                  "note": "amide condensation"}
 * }
 * }</pre>
 *
 * <p>Patterns are resolved by id against the patterns of the same pack plus the
 * built-in example patterns of {@link SandboxTemplates}; unknown pattern ids
 * are rejected. A {@code byproducts[].substance_id} is validated against the
 * pack's own substances plus the global registry. Nothing is registered here;
 * {@link ReactionTemplate}'s constructor performs the definition validation.</p>
 */
final class ContentPackTemplateJson
{
    private static final Set<String> TEMPLATE_FIELDS = Set.of("id", "name", "description", "substrates",
            "map", "new_atoms", "bonds", "atoms", "byproducts", "conditions");
    private static final Set<String> SUBSTRATE_FIELDS = Set.of("key", "pattern", "reactant");
    private static final Set<String> MAP_FIELDS = Set.of("from", "to");
    private static final Set<String> ATOM_FIELDS = Set.of("label", "element", "formal_charge",
            "implicit_h", "mass_number");
    private static final Set<String> BOND_EDIT_FIELDS = Set.of("op", "first", "second", "order");
    private static final Set<String> ATOM_EDIT_FIELDS = Set.of("op", "atom", "delta");
    private static final Set<String> BYPRODUCT_FIELDS = Set.of("id", "substance_id", "graph");
    private static final Set<String> GRAPH_FIELDS = Set.of("atoms", "bonds");
    private static final Set<String> GRAPH_ATOM_FIELDS = Set.of("element", "formal_charge",
            "implicit_h", "mass_number");
    private static final Set<String> GRAPH_BOND_FIELDS = Set.of("first", "second", "order");
    private static final Set<String> CONDITION_FIELDS = Set.of("temperature_k", "pressure_pa",
            "catalyst", "note");

    private ContentPackTemplateJson()
    {
    }

    /**
     * Additional pattern definitions the sandbox ships in code. Content packs
     * may reference them without redefining them.
     */
    static Map<String, FunctionalGroupPattern> builtinPatterns()
    {
        Map<String, FunctionalGroupPattern> patterns = new LinkedHashMap<>();
        for (FunctionalGroupPattern pattern : List.of(
                SandboxTemplates.aromaticRingCH(),
                SandboxTemplates.chlorineMolecule(),
                SandboxTemplates.alkene(),
                SandboxTemplates.hydrogenMolecule(),
                SandboxTemplates.alcoholOH()))
            patterns.put(pattern.id(), pattern);
        return Map.copyOf(patterns);
    }

    /**
     * Parses one template object.
     *
     * @throws SandboxException/IllegalArgumentException on malformed data
     */
    static ReactionTemplate parse(JsonObject object,
                                  String where,
                                  Map<String, FunctionalGroupPattern> patterns,
                                  Set<String> knownSubstances)
    {
        rejectUnknown(object, TEMPLATE_FIELDS, where);
        String id = requiredString(object, "id", where);
        String name = requiredString(object, "name", where);
        String description = optionalString(object, "description", "");
        ReactionTemplate.Builder builder = ReactionTemplate.builder(id, name).description(description);

        JsonArray substrates = requiredArray(object, "substrates", where);
        if (substrates.isEmpty()) throw new SandboxException(where + ".substrates must not be empty");
        Set<String> keys = new LinkedHashSet<>();
        for (int i = 0; i < substrates.size(); i++)
        {
            String at = where + ".substrates[" + i + "]";
            JsonObject slot = asObject(substrates.get(i), at);
            rejectUnknown(slot, SUBSTRATE_FIELDS, at);
            String key = requiredString(slot, "key", at);
            if (!keys.add(key)) throw new SandboxException(at + " duplicates substrate key '" + key + "'");
            String patternId = requiredString(slot, "pattern", at);
            FunctionalGroupPattern pattern = patterns.get(patternId);
            if (pattern == null)
                throw new SandboxException(at + " references unknown pattern '" + patternId
                        + "' (declared patterns: " + patterns.keySet() + ")");
            if (slot.has("reactant"))
                builder.substrate(key, pattern, requiredInt(slot, "reactant", at));
            else
                builder.substrate(key, pattern);
        }

        JsonArray mappings = optionalArray(object, "map", where);
        for (int i = 0; i < mappings.size(); i++)
        {
            String at = where + ".map[" + i + "]";
            JsonObject entry = asObject(mappings.get(i), at);
            rejectUnknown(entry, MAP_FIELDS, at);
            builder.map(requiredString(entry, "from", at), requiredString(entry, "to", at));
        }

        JsonArray newAtoms = optionalArray(object, "new_atoms", where);
        for (int i = 0; i < newAtoms.size(); i++)
        {
            String at = where + ".new_atoms[" + i + "]";
            JsonObject entry = asObject(newAtoms.get(i), at);
            rejectUnknown(entry, ATOM_FIELDS, at);
            builder.newAtom(requiredString(entry, "label", at), parseAtom(entry, at));
        }

        JsonArray bonds = optionalArray(object, "bonds", where);
        for (int i = 0; i < bonds.size(); i++)
        {
            String at = where + ".bonds[" + i + "]";
            JsonObject entry = asObject(bonds.get(i), at);
            rejectUnknown(entry, BOND_EDIT_FIELDS, at);
            String op = requiredString(entry, "op", at).toLowerCase(java.util.Locale.ROOT);
            String first = requiredString(entry, "first", at);
            String second = requiredString(entry, "second", at);
            switch (op)
            {
                case "add" -> builder.addBond(first, second, requiredOrder(entry, at));
                case "remove" -> builder.removeBond(first, second);
                case "set_order", "set_bond_order" -> builder.setBondOrder(first, second, requiredOrder(entry, at));
                default -> throw new SandboxException(at + " has unknown bond edit op '" + op + "'");
            }
        }

        JsonArray atomEdits = optionalArray(object, "atoms", where);
        for (int i = 0; i < atomEdits.size(); i++)
        {
            String at = where + ".atoms[" + i + "]";
            JsonObject entry = asObject(atomEdits.get(i), at);
            rejectUnknown(entry, ATOM_EDIT_FIELDS, at);
            String op = requiredString(entry, "op", at).toLowerCase(java.util.Locale.ROOT);
            String atom = requiredString(entry, "atom", at);
            int delta = requiredInt(entry, "delta", at);
            switch (op)
            {
                case "implicit_h", "implicit_hydrogens", "change_implicit_hydrogens" ->
                        builder.changeImplicitHydrogens(atom, delta);
                case "charge", "formal_charge", "change_formal_charge" ->
                        builder.changeFormalCharge(atom, delta);
                default -> throw new SandboxException(at + " has unknown atom edit op '" + op + "'");
            }
        }

        JsonArray byproducts = optionalArray(object, "byproducts", where);
        Set<String> byproductIds = new LinkedHashSet<>();
        for (int i = 0; i < byproducts.size(); i++)
        {
            String at = where + ".byproducts[" + i + "]";
            JsonObject entry = asObject(byproducts.get(i), at);
            rejectUnknown(entry, BYPRODUCT_FIELDS, at);
            String byproductId = requiredString(entry, "id", at);
            if (!byproductIds.add(byproductId))
                throw new SandboxException(at + " duplicates byproduct id '" + byproductId + "'");
            if (entry.has("substance_id") && !entry.get("substance_id").isJsonNull())
            {
                String substanceId = requiredString(entry, "substance_id", at);
                if (!knownSubstances.contains(substanceId))
                    throw new SandboxException(at + " references unknown substance '" + substanceId + "'");
            }
            JsonElement graphElement = entry.get("graph");
            if (graphElement == null || graphElement.isJsonNull())
                throw new SandboxException(at + ".graph is required");
            builder.byproduct(byproductId, parseGraph(asObject(graphElement, at + ".graph"), at + ".graph"));
        }

        if (object.has("conditions") && !object.get("conditions").isJsonNull())
            builder.conditions(parseConditions(asObject(object.get("conditions"), where + ".conditions"),
                    where + ".conditions"));

        try
        {
            return builder.build();
        }
        catch (SandboxException e)
        {
            throw new SandboxException(where + ": " + e.getMessage());
        }
    }

    private static Atom parseAtom(JsonObject object, String where)
    {
        String element = requiredString(object, "element", where);
        int charge = object.has("formal_charge") ? requiredInt(object, "formal_charge", where) : 0;
        int hydrogens = object.has("implicit_h") ? requiredInt(object, "implicit_h", where) : 0;
        int mass = object.has("mass_number") ? requiredInt(object, "mass_number", where) : 0;
        try
        {
            return Atom.of(element, charge, hydrogens, mass);
        }
        catch (SandboxException e)
        {
            throw new SandboxException(where + ": " + e.getMessage());
        }
    }

    static MolecularGraph parseGraph(JsonObject object, String where)
    {
        rejectUnknown(object, GRAPH_FIELDS, where);
        JsonArray atoms = requiredArray(object, "atoms", where);
        if (atoms.isEmpty()) throw new SandboxException(where + ".atoms must not be empty");
        MolecularGraph.Builder builder = MolecularGraph.builder();
        for (int i = 0; i < atoms.size(); i++)
        {
            String at = where + ".atoms[" + i + "]";
            JsonObject atom = asObject(atoms.get(i), at);
            rejectUnknown(atom, GRAPH_ATOM_FIELDS, at);
            builder.atom(parseAtom(atom, at));
        }
        JsonArray bonds = optionalArray(object, "bonds", where);
        for (int i = 0; i < bonds.size(); i++)
        {
            String at = where + ".bonds[" + i + "]";
            JsonObject bond = asObject(bonds.get(i), at);
            rejectUnknown(bond, GRAPH_BOND_FIELDS, at);
            int first = requiredInt(bond, "first", at);
            int second = requiredInt(bond, "second", at);
            int order = requiredOrder(bond, at);
            if (first < 0 || second < 0 || first >= atoms.size() || second >= atoms.size())
                throw new SandboxException(at + " references an atom outside 0.." + (atoms.size() - 1));
            builder.bond(first, second, order);
        }
        try
        {
            return builder.build();
        }
        catch (SandboxException e)
        {
            throw new SandboxException(where + ": " + e.getMessage());
        }
    }

    private static ReactionConditions parseConditions(JsonObject object, String where)
    {
        rejectUnknown(object, CONDITION_FIELDS, where);
        double minT = Double.NaN;
        double maxT = Double.NaN;
        if (object.has("temperature_k"))
        {
            double[] range = numberRange(object.get("temperature_k"), where + ".temperature_k");
            minT = range[0];
            maxT = range[1];
        }
        double minP = Double.NaN;
        double maxP = Double.NaN;
        if (object.has("pressure_pa"))
        {
            double[] range = numberRange(object.get("pressure_pa"), where + ".pressure_pa");
            minP = range[0];
            maxP = range[1];
        }
        String catalyst = optionalString(object, "catalyst", "");
        String note = optionalString(object, "note", "");
        try
        {
            return new ReactionConditions(minT, maxT, minP, maxP, catalyst, note);
        }
        catch (SandboxException e)
        {
            throw new SandboxException(where + ": " + e.getMessage());
        }
    }

    private static double[] numberRange(JsonElement element, String where)
    {
        if (element == null || !element.isJsonArray())
            throw new SandboxException(where + " must be an array of one or two numbers");
        JsonArray array = element.getAsJsonArray();
        if (array.isEmpty() || array.size() > 2)
            throw new SandboxException(where + " needs one or two numbers");
        double first = finiteNumber(array.get(0), where + "[0]");
        double second = array.size() > 1 ? finiteNumber(array.get(1), where + "[1]") : first;
        return new double[]{first, second};
    }

    static double finiteNumber(JsonElement element, String where)
    {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
            throw new SandboxException(where + " must be a number");
        double value = element.getAsDouble();
        if (!Double.isFinite(value))
            throw new SandboxException(where + " must be finite");
        return value;
    }

    private static int requiredOrder(JsonObject object, String where)
    {
        int order = requiredInt(object, "order", where);
        if (order < 1 || order > 3)
            throw new SandboxException(where + ".order must be 1..3, got " + order);
        return order;
    }

    private static String requiredString(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString())
            throw new SandboxException(where + "." + field + " must be a string");
        String value = element.getAsString().trim();
        if (value.isEmpty()) throw new SandboxException(where + "." + field + " must not be blank");
        return value;
    }

    private static String optionalString(JsonObject object, String field, String fallback)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull()) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
            throw new SandboxException(field + " must be a string");
        return element.getAsString();
    }

    private static int requiredInt(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber())
            throw new SandboxException(where + "." + field + " must be an integer");
        return element.getAsInt();
    }

    private static JsonArray requiredArray(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonArray())
            throw new SandboxException(where + "." + field + " must be an array");
        return element.getAsJsonArray();
    }

    private static JsonArray optionalArray(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull()) return new JsonArray();
        if (!element.isJsonArray())
            throw new SandboxException(where + "." + field + " must be an array");
        return element.getAsJsonArray();
    }

    private static JsonObject asObject(JsonElement element, String where)
    {
        if (element == null || !element.isJsonObject())
            throw new SandboxException(where + " must be a JSON object");
        return element.getAsJsonObject();
    }

    private static void rejectUnknown(JsonObject object, Set<String> allowed, String where)
    {
        for (String field : object.keySet())
            if (!allowed.contains(field))
                throw new SandboxException(where + " has unknown field '" + field + "'");
    }

    static List<String> referencedSubstanceIds(JsonObject template)
    {
        List<String> ids = new ArrayList<>();
        JsonElement byproducts = template.get("byproducts");
        if (byproducts != null && byproducts.isJsonArray())
        {
            for (JsonElement element : byproducts.getAsJsonArray())
            {
                if (!element.isJsonObject()) continue;
                JsonElement id = element.getAsJsonObject().get("substance_id");
                if (id != null && id.isJsonPrimitive() && id.getAsJsonPrimitive().isString())
                    ids.add(id.getAsString());
            }
        }
        return ids;
    }
}
