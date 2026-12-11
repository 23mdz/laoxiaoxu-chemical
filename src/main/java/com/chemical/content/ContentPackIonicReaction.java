package com.chemical.content;

import com.chemical.chemistry.FormulaParser;
import com.chemical.core.electrolyte.IonicDescriptor;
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
 * One ion-level reaction declaration of a schema 3 content pack.
 *
 * <p>JSON format ({@code {"schema":1,"ionic_reactions":[...]}}):</p>
 * <pre>{@code
 * {
 *   "id": "p4_strong_acid_base_neutralization",
 *   "name_en": "Strong acid/base neutralisation",
 *   "name_zh": "强酸强碱中和",
 *   "note": "H+ + OH- -> H2O",
 *   "inputs":  [{"species": "hydrogen_ion", "coefficient": 1},
 *               {"species": "hydroxide", "coefficient": 1}],
 *   "outputs": [{"species": "water", "coefficient": 1}]
 * }
 * }</pre>
 *
 * <p>Instances are validated at load time: ids are unique inside the pack, both
 * sides are non-empty, every species resolves to a packed ionic descriptor, a
 * globally loaded {@link com.chemical.chemistry.ionic.IonicRegistry} descriptor
 * or a known substance, and the reaction conserves elements and net charge.
 * The class is a strict declaration record only: there is no ion-level reaction
 * runtime registry yet, so the loader parses it and reports the count in
 * {@link ContentPackLoadReport} instead of registering it.</p>
 *
 * @param id       declaration id, unique inside the pack
 * @param nameEn   English display name, defaults to the id
 * @param nameZh   Chinese display name, defaults to {@code nameEn}
 * @param note     free-form note (documentation only)
 * @param inputs   consumed ion amounts (coefficients in formula units)
 * @param outputs  produced ion amounts
 */
public record ContentPackIonicReaction(String id, String nameEn, String nameZh, String note,
                                       List<IonicAmount> inputs, List<IonicAmount> outputs)
{
    /** One species amount of an ion-level reaction; coefficient is a positive formula-unit count. */
    public record IonicAmount(String species, double coefficient)
    {
        public IonicAmount
        {
            if (species == null || species.isBlank())
                throw new IllegalArgumentException("ionic reaction species must not be blank");
            species = species.trim();
            if (!Double.isFinite(coefficient) || coefficient <= 0.0)
                throw new IllegalArgumentException("ionic reaction coefficient must be finite and positive for '"
                        + species + "', got " + coefficient);
        }
    }

    public ContentPackIonicReaction
    {
        if (id == null || id.isBlank())
            throw new IllegalArgumentException("ionic reaction id must not be blank");
        id = id.trim();
        if (inputs == null || inputs.isEmpty())
            throw new IllegalArgumentException("ionic reaction '" + id + "' declares no inputs");
        if (outputs == null || outputs.isEmpty())
            throw new IllegalArgumentException("ionic reaction '" + id + "' declares no outputs");
        nameEn = nameEn == null || nameEn.isBlank() ? id : nameEn.trim();
        nameZh = nameZh == null || nameZh.isBlank() ? nameEn : nameZh.trim();
        note = note == null ? "" : note;
        inputs = List.copyOf(inputs);
        outputs = List.copyOf(outputs);
        rejectDuplicateSpecies(inputs, "input", id);
        rejectDuplicateSpecies(outputs, "output", id);
    }

    private static void rejectDuplicateSpecies(List<IonicAmount> amounts, String side, String id)
    {
        Set<String> seen = new LinkedHashSet<>();
        for (IonicAmount amount : amounts)
            if (!seen.add(amount.species()))
                throw new IllegalArgumentException("ionic reaction '" + id + "' lists '" + amount.species()
                        + "' twice on the " + side + " side");
    }

    private static final Set<String> FIELDS =
            Set.of("id", "name_en", "name_zh", "note", "inputs", "outputs");
    private static final Set<String> AMOUNT_FIELDS = Set.of("species", "coefficient");
    private static final double ELEMENT_TOLERANCE = 1.0e-6;
    private static final double CHARGE_TOLERANCE = 1.0e-9;

    /**
     * Parses and balances one entry.
     *
     * @param where      file/entry location used in error messages
     * @param ions       known ionic descriptors (packed and globally loaded), keyed by id
     * @param formulas   formulas of known substances (packed and globally loaded), keyed by id
     */
    static ContentPackIonicReaction parse(JsonObject object, String where,
                                          Map<String, IonicDescriptor> ions,
                                          Map<String, String> formulas)
    {
        ContentPackJson.rejectUnknown(object, FIELDS, where);
        String id = ContentPackJson.requiredString(object, "id", where);
        String nameEn = ContentPackJson.optionalString(object, "name_en", id, where);
        String nameZh = ContentPackJson.optionalString(object, "name_zh", nameEn, where);
        String note = ContentPackJson.optionalString(object, "note", "", where);
        List<IonicAmount> inputs = parseAmounts(
                ContentPackJson.requiredArray(object, "inputs", where), "inputs", where);
        List<IonicAmount> outputs = parseAmounts(
                ContentPackJson.requiredArray(object, "outputs", where), "outputs", where);
        ContentPackIonicReaction reaction =
                new ContentPackIonicReaction(id, nameEn, nameZh, note, inputs, outputs);
        checkBalance(reaction, where, ions, formulas);
        return reaction;
    }

    private static List<IonicAmount> parseAmounts(JsonArray array, String side, String where)
    {
        if (array.size() == 0)
            throw new IllegalArgumentException(where + "." + side + " must not be empty");
        List<IonicAmount> amounts = new ArrayList<>(array.size());
        for (int index = 0; index < array.size(); index++)
        {
            String amountWhere = where + "." + side + "[" + index + "]";
            JsonElement element = array.get(index);
            if (element == null || !element.isJsonObject())
                throw new IllegalArgumentException(amountWhere + " must be a JSON object");
            JsonObject entry = element.getAsJsonObject();
            ContentPackJson.rejectUnknown(entry, AMOUNT_FIELDS, amountWhere);
            amounts.add(new IonicAmount(
                    ContentPackJson.requiredString(entry, "species", amountWhere),
                    ContentPackJson.requiredFinite(entry, "coefficient", amountWhere)));
        }
        return List.copyOf(amounts);
    }

    private static void checkBalance(ContentPackIonicReaction reaction, String where,
                                     Map<String, IonicDescriptor> ions,
                                     Map<String, String> formulas)
    {
        Map<String, Double> leftElements = new LinkedHashMap<>();
        Map<String, Double> rightElements = new LinkedHashMap<>();
        double leftCharge = accumulate(reaction.inputs(), "input", where, ions, formulas, leftElements);
        double rightCharge = accumulate(reaction.outputs(), "output", where, ions, formulas, rightElements);
        if (Math.abs(leftCharge - rightCharge) > CHARGE_TOLERANCE)
            throw new IllegalArgumentException(where + " is not charge balanced: inputs carry "
                    + leftCharge + ", outputs carry " + rightCharge);
        Set<String> elements = new LinkedHashSet<>(leftElements.keySet());
        elements.addAll(rightElements.keySet());
        for (String element : elements)
        {
            double left = leftElements.getOrDefault(element, 0.0);
            double right = rightElements.getOrDefault(element, 0.0);
            if (Math.abs(left - right) > ELEMENT_TOLERANCE)
                throw new IllegalArgumentException(where + " is not element balanced: " + element
                        + " " + left + " -> " + right);
        }
    }

    private static double accumulate(List<IonicAmount> amounts, String side, String where,
                                     Map<String, IonicDescriptor> ions,
                                     Map<String, String> formulas,
                                     Map<String, Double> elements)
    {
        double charge = 0.0;
        for (IonicAmount amount : amounts)
        {
            Species species = resolve(amount.species(), side, where, ions, formulas);
            charge += species.charge() * amount.coefficient();
            for (Map.Entry<String, Integer> entry : species.elements().entrySet())
                elements.merge(entry.getKey(), entry.getValue() * amount.coefficient(), Double::sum);
        }
        return charge;
    }

    private static Species resolve(String speciesId, String side, String where,
                                   Map<String, IonicDescriptor> ions,
                                   Map<String, String> formulas)
    {
        IonicDescriptor ion = ions.get(speciesId);
        if (ion != null) return new Species(ion.elements(), ion.formalCharge());
        String formula = formulas.get(speciesId);
        if (formula == null)
            throw new IllegalArgumentException(where + " references unknown " + side
                    + " species '" + speciesId + "'");
        try
        {
            FormulaParser.Composition composition = FormulaParser.parse(formula);
            // Legacy substance data carries no net-charge annotation; a substance is
            // treated as neutral here. Authored ions belong in the electrolytes kind.
            return new Species(composition.elements(), 0);
        }
        catch (RuntimeException e)
        {
            throw new IllegalArgumentException(where + " species '" + speciesId
                    + "' has an unparseable formula '" + formula + "': " + e.getMessage(), e);
        }
    }

    private record Species(Map<String, Integer> elements, int charge)
    {
    }
}
