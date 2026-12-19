package com.chemical.neoforge;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Collections;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * V20 P4a: pure-Java port of the 1.20.1 substance property data model.
 *
 * <p>Substances are parsed into the byte-identical copy of
 * {@link com.chemical.api.Substance} (the 1.20.1 record) and the molar heat
 * capacity is read from the {@code properties} block with the same rule as
 * {@link NeoReactionData#heatCapacity(JsonObject)}. The 1.20.1
 * {@code SubstanceManager.parseSubstance} fell back to {@code FormulaParser}
 * when {@code molar_mass} was missing; this port requires the migrated column
 * because all 208 rows carry it and the formula parser was not copied.</p>
 */
public final class NeoSubstanceTable
{
    private final Map<String, Substance> substances;
    private final Map<String, Double> heatCapacities;
    private final Map<String, List<String>> functionalGroups;
    private final Map<String, Integer> formalCharges;

    private NeoSubstanceTable(Map<String, Substance> substances, Map<String, Double> heatCapacities,
                              Map<String, List<String>> functionalGroups,
                              Map<String, Integer> formalCharges)
    {
        this.substances = Collections.unmodifiableMap(substances);
        this.heatCapacities = Collections.unmodifiableMap(heatCapacities);
        this.functionalGroups = Collections.unmodifiableMap(functionalGroups);
        this.formalCharges = Collections.unmodifiableMap(formalCharges);
    }

    /** Empty table used before the server data pack has been loaded. */
    public static NeoSubstanceTable empty()
    {
        return new NeoSubstanceTable(new LinkedHashMap<>(), new LinkedHashMap<>(),
                new LinkedHashMap<>(), new LinkedHashMap<>());
    }

    /** Parses {@code neo/substances.json} into the ported 1.20.1 record. */
    public static NeoSubstanceTable parse(JsonObject root)
    {
        Map<String, Substance> substances = new LinkedHashMap<>();
        Map<String, Double> heatCapacities = new LinkedHashMap<>();
        Map<String, List<String>> functionalGroups = new LinkedHashMap<>();
        Map<String, Integer> formalCharges = new LinkedHashMap<>();
        JsonArray array = root == null ? null : root.getAsJsonArray("substances");
        if (array == null) return empty();
        for (JsonElement element : array)
        {
            if (!element.isJsonObject()) continue;
            JsonObject o = element.getAsJsonObject();
            String id = string(o, "id", "");
            if (id.isBlank()) continue;
            Substance substance = parseSubstance(o);
            substances.put(id, substance);
            heatCapacities.put(id, NeoReactionData.heatCapacity(o));
            functionalGroups.put(id, functionalGroups(o));
            formalCharges.put(id, formalCharge(o));
        }
        return new NeoSubstanceTable(substances, heatCapacities, functionalGroups, formalCharges);
    }

    /** Port of {@code SubstanceManager.parseSubstance} (no FormulaParser fallback). */
    public static Substance parseSubstance(JsonObject o)
    {
        String id = o.get("id").getAsString();
        String formula = o.has("formula") ? o.get("formula").getAsString() : id;
        String nameEn = o.has("name_en") ? o.get("name_en").getAsString() : id;
        String nameZh = o.has("name_zh") ? o.get("name_zh").getAsString() : nameEn;
        SubstanceState state = SubstanceState.from(o.get("state").getAsString());
        String colorText = o.has("color") ? o.get("color").getAsString() : "#000000";
        int color = (int) Long.parseLong(colorText.replace("#", ""), 16) | 0xFF000000;
        double density = o.has("density") ? o.get("density").getAsDouble() : 1.0;
        if (!o.has("molar_mass"))
            throw new IllegalArgumentException("substance " + id + " has no molar_mass");
        double molarMass = o.get("molar_mass").getAsDouble();
        if (!Double.isFinite(density) || density <= 0) density = 1.0;
        if (!Double.isFinite(molarMass) || molarMass <= 0)
            throw new IllegalArgumentException("invalid molar mass for " + id + ": " + molarMass);
        double melting = o.has("melting_c") ? o.get("melting_c").getAsDouble()
                : (state == SubstanceState.GAS ? -200 : 0);
        double boiling = o.has("boiling_c") ? o.get("boiling_c").getAsDouble()
                : (state == SubstanceState.GAS ? -100 : 100);
        Set<String> flags = new LinkedHashSet<>();
        if (o.has("flags") && o.get("flags").isJsonArray())
            o.getAsJsonArray("flags").forEach(f -> flags.add(f.getAsString()));
        return new Substance(id, formula, nameEn, nameZh, state, color, density, molarMass,
                melting, boiling, flags);
    }

    public int size()
    {
        return substances.size();
    }

    public boolean contains(String id)
    {
        return substances.containsKey(id);
    }

    /** Ported substance record, or {@code null}. */
    public Substance substance(String id)
    {
        return substances.get(id);
    }

    public Map<String, Substance> substances()
    {
        return substances;
    }

    /** Molar heat capacity in J/(mol*K), or {@code 0} for an unknown id. */
    public double heatCapacity(String id)
    {
        return heatCapacities.getOrDefault(id, 0.0);
    }

    public Map<String, Double> heatCapacities()
    {
        return heatCapacities;
    }

    /** Functional-group tags declared on a substance ({@code functional_groups}), never null. */
    public List<String> functionalGroups(String id)
    {
        return functionalGroups.getOrDefault(id, List.of());
    }

    /** Summed formal charge of the authored structure atoms, 0 when no structure is declared. */
    public int formalCharge(String id)
    {
        return formalCharges.getOrDefault(id, 0);
    }

    public boolean gas(String id)
    {
        Substance substance = substances.get(id);
        return substance != null && substance.state() == SubstanceState.GAS;
    }

    private static String string(JsonObject o, String key, String fallback)
    {
        JsonElement element = o.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : fallback;
    }

    private static List<String> functionalGroups(JsonObject o)
    {
        JsonElement element = o.get("functional_groups");
        if (element == null || !element.isJsonArray()) return List.of();
        List<String> groups = new ArrayList<>();
        for (JsonElement item : element.getAsJsonArray())
            if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString())
            {
                String value = item.getAsString().trim();
                if (!value.isEmpty()) groups.add(value);
            }
        return List.copyOf(groups);
    }

    private static int formalCharge(JsonObject o)
    {
        JsonElement structure = o.get("structure");
        if (structure == null || !structure.isJsonObject()) return 0;
        JsonElement atoms = structure.getAsJsonObject().get("atoms");
        if (atoms == null || !atoms.isJsonArray()) return 0;
        int total = 0;
        for (JsonElement atom : atoms.getAsJsonArray())
        {
            if (!atom.isJsonObject()) continue;
            JsonElement charge = atom.getAsJsonObject().get("formal_charge");
            if (charge != null && charge.isJsonPrimitive()
                    && charge.getAsJsonPrimitive().isNumber())
                total += charge.getAsInt();
        }
        return total;
    }
}
