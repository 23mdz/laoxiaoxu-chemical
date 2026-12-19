package com.chemical.neoforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * V20 P3: pure-Java readers for the migrated 1.20.1 data tables
 * ({@code neo/substances.json} and {@code neo/reactions.json}). Keeping this
 * free of Minecraft types lets the JUnit suite assert the real data mapping
 * without starting a server. The reactions file is the same 147-reaction table
 * migrated in P2a; channels are exposed as extra steps so route queries also
 * see channel-only products.
 */
public final class NeoReactionData
{
    private NeoReactionData()
    {
    }

    /** One substance from {@code neo/substances.json}. */
    public record Substance(String id, String formula, double molarMass, double heatCapacity, boolean gas)
    {
    }

    /** One gram amount in a reaction step. */
    public record Amount(String id, double grams)
    {
    }

    /** One catalyst entry (rate-law exponent and optional deactivation). */
    public record Catalyst(String id, double grams, int rateOrder,
                           double deactivationRatePerS, double deactivationEaKj)
    {
    }

    /**
     * Kinetic block of a reaction or channel. {@code k0} and the deactivation
     * rates are anchored at the 298.15 K reference; {@code eaKj} is in kJ/mol.
     */
    public record Kinetics(double k0, double eaKj, Map<String, Double> orders,
                           boolean reversible, double keq)
    {
        public Kinetics
        {
            orders = Collections.unmodifiableMap(new LinkedHashMap<>(orders == null ? Map.of() : orders));
        }
    }

    /** One executable step: the reaction itself or one of its channels. */
    public record Step(String id, List<Amount> inputs, List<Amount> outputs, List<Catalyst> catalysts,
                       Kinetics kinetics, double enthalpyKj, int minTemperatureC, int maxTemperatureC)
    {
        public Step
        {
            inputs = List.copyOf(inputs == null ? List.of() : inputs);
            outputs = List.copyOf(outputs == null ? List.of() : outputs);
            catalysts = List.copyOf(catalysts == null ? List.of() : catalysts);
        }

        public boolean usable()
        {
            return !inputs.isEmpty() && kinetics != null;
        }
    }

    /** One reaction definition with its optional channels. */
    public record Reaction(String id, Step primary, List<Step> channels)
    {
        public Reaction
        {
            channels = List.copyOf(channels == null ? List.of() : channels);
        }

        /**
         * The reaction itself when it carries top-level inputs/outputs/kinetics,
         * followed by every channel. Pure operation entries (distillation,
         * filtering, ...) yield no steps.
         */
        public List<Step> steps()
        {
            List<Step> steps = new ArrayList<>();
            if (primary != null && (!primary.inputs().isEmpty() || !primary.outputs().isEmpty()
                    || primary.kinetics() != null))
                steps.add(primary);
            steps.addAll(channels);
            return List.copyOf(steps);
        }
    }

    /** Reads the substance table into an insertion-ordered map. */
    public static Map<String, Substance> parseSubstances(JsonObject root)
    {
        Map<String, Substance> result = new LinkedHashMap<>();
        JsonArray array = root == null ? null : root.getAsJsonArray("substances");
        if (array == null) return Collections.emptyMap();
        for (JsonElement element : array)
        {
            if (!element.isJsonObject()) continue;
            JsonObject o = element.getAsJsonObject();
            String id = string(o, "id", "");
            if (id.isBlank()) continue;
            String formula = string(o, "formula", "?");
            double molarMass = number(o, "molar_mass", 0.0);
            String state = string(o, "state", "");
            double heatCapacity = heatCapacity(o);
            result.put(id, new Substance(id, formula, molarMass, heatCapacity, "gas".equals(state)));
        }
        return Collections.unmodifiableMap(result);
    }

    /** Reads the reaction table (147 entries plus their channels). */
    public static List<Reaction> parseReactions(JsonObject root)
    {
        List<Reaction> result = new ArrayList<>();
        JsonArray array = root == null ? null : root.getAsJsonArray("reactions");
        if (array == null) return List.of();
        for (JsonElement element : array)
        {
            if (!element.isJsonObject()) continue;
            JsonObject o = element.getAsJsonObject();
            String id = string(o, "id", "");
            if (id.isBlank()) continue;

            int minTemp = (int) number(o, "min_temperature", 0.0);
            int maxTemp = (int) number(o, "max_temperature", 0.0);
            Step primary = new Step(id, amounts(o, "inputs"), amounts(o, "outputs"),
                    catalysts(o), kinetics(o), number(o, "enthalpy_kj_per_mol", 0.0),
                    minTemp, maxTemp);

            List<Step> channels = new ArrayList<>();
            JsonArray channelArray = array(o, "channels");
            if (channelArray != null)
            {
                for (JsonElement channelElement : channelArray)
                {
                    if (!channelElement.isJsonObject()) continue;
                    JsonObject c = channelElement.getAsJsonObject();
                    String channelId = string(c, "id", "");
                    if (channelId.isBlank()) continue;
                    int channelMin = (int) number(c, "min_temperature", minTemp);
                    int channelMax = (int) number(c, "max_temperature", maxTemp);
                    channels.add(new Step(id + "#" + channelId, amounts(c, "inputs"),
                            amounts(c, "outputs"), catalysts(c), kinetics(c),
                            number(c, "enthalpy_kj_per_mol", 0.0), channelMin, channelMax));
                }
            }
            result.add(new Reaction(id, primary, channels));
        }
        return List.copyOf(result);
    }

    /** Finds one reaction by id, or {@code null}. */
    public static Reaction find(List<Reaction> reactions, String id)
    {
        if (reactions == null || id == null) return null;
        for (Reaction reaction : reactions)
            if (id.equals(reaction.id())) return reaction;
        return null;
    }

    /**
     * Converts gram amounts to moles with the migrated molar masses. Missing
     * substances throw so a broken data pack fails loudly instead of silently
     * building an unbalanced network.
     */
    public static Map<String, Double> toMoles(List<Amount> amounts, Map<String, Substance> substances)
    {
        Map<String, Double> moles = new LinkedHashMap<>();
        for (Amount amount : amounts)
        {
            Substance substance = substances.get(amount.id());
            if (substance == null)
                throw new IllegalArgumentException("unknown substance " + amount.id());
            if (!(substance.molarMass() > 0.0))
                throw new IllegalArgumentException("substance " + amount.id() + " has no molar mass");
            moles.merge(amount.id(), amount.grams() / substance.molarMass(), Double::sum);
        }
        return moles;
    }

    /** Heat capacity reader shared with the ported 1.20.1 substance table. */
    static double heatCapacity(JsonObject o)
    {
        JsonArray properties = array(o, "properties");
        if (properties != null)
        {
            double fallback = 0.0;
            for (JsonElement element : properties)
            {
                if (!element.isJsonObject()) continue;
                JsonObject property = element.getAsJsonObject();
                String name = string(property, "name", "");
                if (!name.startsWith("heat_capacity")) continue;
                double value = number(property, "value", 0.0);
                if (!(value > 0.0)) continue;
                if ("heat_capacity_liquid".equals(name)) return value;
                if (fallback <= 0.0) fallback = value;
            }
            if (fallback > 0.0) return fallback;
        }
        // Solids/gases without a heat-capacity property still need a positive
        // value for the kernel's sensible-heat term; 100 J/(mol K) is the same
        // fallback scale used by the 1.20.1 thermo registry.
        return 100.0;
    }

    private static List<Amount> amounts(JsonObject o, String key)
    {
        List<Amount> result = new ArrayList<>();
        JsonArray array = array(o, key);
        if (array == null) return result;
        for (JsonElement element : array)
        {
            if (!element.isJsonObject()) continue;
            JsonObject a = element.getAsJsonObject();
            String id = string(a, "id", "");
            if (id.isBlank()) continue;
            result.add(new Amount(id, number(a, "grams", 0.0)));
        }
        return result;
    }

    private static List<Catalyst> catalysts(JsonObject o)
    {
        List<Catalyst> result = new ArrayList<>();
        JsonArray array = array(o, "catalysts");
        if (array == null) return result;
        for (JsonElement element : array)
        {
            if (!element.isJsonObject()) continue;
            JsonObject c = element.getAsJsonObject();
            String id = string(c, "id", "");
            if (id.isBlank()) continue;
            result.add(new Catalyst(id, number(c, "grams", 0.0), (int) number(c, "rate_order", 0.0),
                    number(c, "deactivation_rate_per_s", 0.0),
                    number(c, "deactivation_energy_kj_per_mol", 0.0)));
        }
        return result;
    }

    private static Kinetics kinetics(JsonObject o)
    {
        JsonElement element = o.get("kinetics");
        if (element == null || !element.isJsonObject()) return null;
        JsonObject k = element.getAsJsonObject();
        double k0 = number(k, "rate_constant_per_s", 0.0);
        double eaKj = number(k, "activation_energy_kj_per_mol", 0.0);
        boolean reversible = k.has("reversible") && k.get("reversible").isJsonPrimitive()
                && k.get("reversible").getAsBoolean();
        double keq = k.has("keq")
                ? number(k, "keq", 0.0)
                : number(k, "equilibrium_constant", 0.0);
        Map<String, Double> orders = new LinkedHashMap<>();
        JsonElement ordersElement = k.get("orders");
        if (ordersElement != null && ordersElement.isJsonObject())
        {
            for (var entry : ordersElement.getAsJsonObject().entrySet())
            {
                if (entry.getValue().isJsonPrimitive())
                    orders.put(entry.getKey(), entry.getValue().getAsDouble());
            }
        }
        return new Kinetics(k0, eaKj, orders, reversible, keq);
    }

    private static JsonArray array(JsonObject o, String key)
    {
        JsonElement element = o == null ? null : o.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }

    private static String string(JsonObject o, String key, String fallback)
    {
        JsonElement element = o.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : fallback;
    }

    private static double number(JsonObject o, String key, double fallback)
    {
        JsonElement element = o.get(key);
        if (element == null || !element.isJsonPrimitive()) return fallback;
        double value = element.getAsDouble();
        return Double.isFinite(value) ? value : fallback;
    }
}
