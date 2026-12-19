package com.chemical.neoforge;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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

    private NeoSubstanceTable(Map<String, Substance> substances, Map<String, Double> heatCapacities)
    {
        this.substances = Collections.unmodifiableMap(substances);
        this.heatCapacities = Collections.unmodifiableMap(heatCapacities);
    }

    /** Empty table used before the server data pack has been loaded. */
    public static NeoSubstanceTable empty()
    {
        return new NeoSubstanceTable(new LinkedHashMap<>(), new LinkedHashMap<>());
    }

    /** Parses {@code neo/substances.json} into the ported 1.20.1 record. */
    public static NeoSubstanceTable parse(JsonObject root)
    {
        Map<String, Substance> substances = new LinkedHashMap<>();
        Map<String, Double> heatCapacities = new LinkedHashMap<>();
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
        }
        return new NeoSubstanceTable(substances, heatCapacities);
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
}
