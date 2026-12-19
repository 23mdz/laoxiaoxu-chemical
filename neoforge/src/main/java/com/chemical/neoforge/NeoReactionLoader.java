package com.chemical.neoforge;

import com.chemical.reaction.Reaction;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * V20 P4a: pure-Java port of the 1.20.1 {@code ReactionRegistry.parse} path.
 *
 * <p>The 1.20.1 registry mixed JSON parsing with Forge paths, logging and the
 * element/mass/charge conservation gate ({@code DataSpeciesCatalog}, which in
 * turn depends on Minecraft-adjacent species code). This port keeps the data
 * mapping and validation rules — {@code solver=ode} kinetics, channel/top-level
 * exclusivity, purity/route fields, catalyst deactivation defaults, channel
 * condition windows, {@code order}/{@code orders} and {@code keq} aliases — and
 * drops only the Forge file discovery and the conservation gate. Rejected rows
 * are returned with their reason instead of being logged to a Forge logger;
 * the conservation gate is listed as a P4a gap.</p>
 */
public final class NeoReactionLoader
{
    private NeoReactionLoader()
    {
    }

    /** Result of parsing {@code reactions.json}: accepted rows and rejected ids. */
    public record LoadResult(List<Reaction> reactions, List<String> rejected)
    {
        public LoadResult
        {
            reactions = List.copyOf(reactions);
            rejected = List.copyOf(rejected);
        }
    }

    /** Parses every entry, collecting per-row rejection reasons. */
    public static LoadResult parseAll(JsonObject root)
    {
        List<Reaction> reactions = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        JsonArray array = root == null ? null : root.getAsJsonArray("reactions");
        if (array == null) return new LoadResult(reactions, rejected);
        for (JsonElement element : array)
        {
            if (!element.isJsonObject())
            {
                rejected.add("row is not an object");
                continue;
            }
            JsonObject o = element.getAsJsonObject();
            String id = o.has("id") && o.get("id").isJsonPrimitive()
                    ? o.get("id").getAsString() : "?";
            try
            {
                reactions.add(parse(o));
            }
            catch (RuntimeException e)
            {
                rejected.add(id + ": " + e.getMessage());
            }
        }
        return new LoadResult(reactions, rejected);
    }

    /**
     * Port of {@code ReactionRegistry.parse} without the conservation gate.
     * Throws {@link IllegalArgumentException} when a row must be rejected.
     */
    public static Reaction parse(JsonObject o)
    {
        if (!o.has("id") || !o.get("id").isJsonPrimitive())
            throw new IllegalArgumentException("missing id");
        String id = o.get("id").getAsString();
        String nameEn = o.has("name_en") ? o.get("name_en").getAsString() : id;
        String nameZh = o.has("name_zh") ? o.get("name_zh").getAsString() : nameEn;
        String op = o.has("op") ? o.get("op").getAsString() : "none";
        List<Reaction.Amount> inputs = o.has("inputs")
                ? parseAmounts(o.getAsJsonArray("inputs"), true) : List.of();
        List<Reaction.Amount> catalysts = o.has("catalysts")
                ? parseAmounts(o.getAsJsonArray("catalysts"), true) : List.of();
        List<Reaction.Catalyst> catalystSpecs = o.has("catalysts")
                ? parseCatalysts(o.getAsJsonArray("catalysts")) : List.of();
        List<String> flags = new ArrayList<>();
        if (o.has("vessel_flags"))
            o.getAsJsonArray("vessel_flags").forEach(f -> flags.add(f.getAsString()));
        double minTemp = o.has("min_temperature") ? o.get("min_temperature").getAsDouble() : 20.0;
        double maxTemp = o.has("max_temperature") ? o.get("max_temperature").getAsDouble()
                : Double.MAX_VALUE;
        boolean heat = o.has("requires_heat") && o.get("requires_heat").getAsBoolean();
        boolean stir = o.has("requires_stir") && o.get("requires_stir").getAsBoolean();
        boolean sealed = o.has("requires_sealed") && o.get("requires_sealed").getAsBoolean();
        int duration = o.has("duration_ticks") ? o.get("duration_ticks").getAsInt() : 100;
        double enthalpyKj = o.has("enthalpy_kj_per_mol")
                ? o.get("enthalpy_kj_per_mol").getAsDouble() : 0.0;

        Reaction.Kinetics kinetics = null;
        if (o.has("kinetics"))
            kinetics = parseKinetics(o.getAsJsonObject("kinetics"), id, op);

        Reaction.Condition conditions = null;
        if (o.has("ph_range") || o.has("pressure_range_kpa"))
        {
            double minPh = 0, maxPh = 14, minP = 0, maxP = Double.MAX_VALUE;
            if (o.has("ph_range"))
            {
                var ph = o.getAsJsonArray("ph_range");
                minPh = ph.get(0).getAsDouble();
                maxPh = ph.size() > 1 ? ph.get(1).getAsDouble() : 14.0;
            }
            if (o.has("pressure_range_kpa"))
            {
                var pr = o.getAsJsonArray("pressure_range_kpa");
                minP = pr.get(0).getAsDouble();
                maxP = pr.size() > 1 ? pr.get(1).getAsDouble() : Double.MAX_VALUE;
            }
            conditions = new Reaction.Condition(minPh, maxPh, minP, maxP);
        }
        List<Reaction.Amount> outputs = o.has("outputs")
                ? parseAmounts(o.getAsJsonArray("outputs"), false) : List.of();

        List<Reaction.Channel> channels = List.of();
        if (o.has("channels") && !o.get("channels").isJsonNull())
        {
            JsonElement channelsElement = o.get("channels");
            if (!channelsElement.isJsonArray())
                throw new IllegalArgumentException("channels must be an array");
            channels = parseChannels(channelsElement.getAsJsonArray(), id, op);
        }

        if (!channels.isEmpty())
        {
            if (!"none".equalsIgnoreCase(op))
                throw new IllegalArgumentException("channels are only valid for op=none");
            if (o.has("kinetics") || !inputs.isEmpty() || !outputs.isEmpty()
                    || !catalysts.isEmpty() || !catalystSpecs.isEmpty())
                throw new IllegalArgumentException(
                        "channels replace top-level inputs/outputs/catalysts/kinetics");
        }
        else if ("none".equalsIgnoreCase(op) && kinetics == null)
        {
            throw new IllegalArgumentException("op=none requires kinetics.solver=ode");
        }
        // The 1.20.1 element/mass/charge conservation gate is not ported in P4a:
        // it depends on DataSpeciesCatalog, which is not part of the pure-Java subset.
        int priority = o.has("priority") ? o.get("priority").getAsInt() : 0;
        return new Reaction(id, nameEn, nameZh, op, inputs, catalysts, flags, minTemp, maxTemp,
                heat, stir, sealed, duration, enthalpyKj, kinetics, conditions, outputs,
                priority, catalystSpecs, channels);
    }

    private static List<Reaction.Channel> parseChannels(JsonArray arr, String reactionId, String op)
    {
        List<Reaction.Channel> out = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        int index = 0;
        for (JsonElement el : arr)
        {
            index++;
            if (!el.isJsonObject())
                throw new IllegalArgumentException("channel #" + index + " is not an object");
            JsonObject o = el.getAsJsonObject();
            String channelId = o.has("id") ? o.get("id").getAsString() : "channel_" + index;
            if (channelId.isBlank() || !seenIds.add(channelId))
                throw new IllegalArgumentException("duplicate/blank channel id '" + channelId + "'");
            String nameEn = o.has("name_en") ? o.get("name_en").getAsString()
                    : o.has("name") ? o.get("name").getAsString() : channelId;
            String nameZh = o.has("name_zh") ? o.get("name_zh").getAsString() : nameEn;
            List<Reaction.Amount> inputs = o.has("inputs")
                    ? parseAmounts(o.getAsJsonArray("inputs"), true) : List.of();
            List<Reaction.Amount> outputs = o.has("outputs")
                    ? parseAmounts(o.getAsJsonArray("outputs"), false) : List.of();
            List<Reaction.Catalyst> catalysts = o.has("catalysts")
                    ? parseCatalysts(o.getAsJsonArray("catalysts")) : List.of();
            String where = reactionId + "#" + channelId;
            if (inputs.isEmpty())
                throw new IllegalArgumentException("channel " + channelId + " has no inputs");
            if (!o.has("kinetics"))
                throw new IllegalArgumentException(
                        "channel " + channelId + " requires kinetics.solver=ode");
            Reaction.Kinetics kinetics = parseKinetics(o.getAsJsonObject("kinetics"), where, op);
            if (kinetics == null)
                throw new IllegalArgumentException("channel " + channelId + " has invalid kinetics");
            double enthalpyKj = o.has("enthalpy_kj_per_mol")
                    ? o.get("enthalpy_kj_per_mol").getAsDouble() : 0.0;
            Reaction.ChannelConditions conditions = Reaction.ChannelConditions.ANY;
            if (o.has("conditions"))
            {
                if (!o.get("conditions").isJsonObject())
                    throw new IllegalArgumentException(
                            "channel " + channelId + ": conditions must be an object");
                conditions = parseChannelConditions(o.getAsJsonObject("conditions"), where);
            }
            out.add(new Reaction.Channel(channelId, nameEn, nameZh, inputs, outputs,
                    catalysts, kinetics, enthalpyKj, conditions));
        }
        if (out.isEmpty()) return List.of();
        return List.copyOf(out);
    }

    private static Reaction.ChannelConditions parseChannelConditions(JsonObject o, String where)
    {
        List<String> solvents = stringList(o, "solvents", where);
        if (solvents.isEmpty()) solvents = stringList(o, "solvent_ids", where);
        List<String> groups = stringList(o, "functional_groups", where);
        List<String> poisons = stringList(o, "poison_ids", where);
        List<String> regenerations = stringList(o, "regeneration_ids", where);
        double minPh = 0.0, maxPh = 14.0;
        if (o.has("ph_range"))
        {
            double[] range = numberRange(o.get("ph_range"), "ph_range", where);
            minPh = range[0];
            maxPh = range[1];
        }
        double minT = Reaction.ChannelConditions.MIN_TEMPERATURE_C;
        double maxT = Reaction.ChannelConditions.MAX_TEMPERATURE_C;
        if (o.has("temperature_c"))
        {
            double[] range = numberRange(o.get("temperature_c"), "temperature_c", where);
            minT = range[0];
            maxT = range[1];
        }
        else
        {
            if (o.has("min_temperature")) minT = o.get("min_temperature").getAsDouble();
            if (o.has("max_temperature")) maxT = o.get("max_temperature").getAsDouble();
        }
        double minCatalystActivity = o.has("min_catalyst_activity")
                ? o.get("min_catalyst_activity").getAsDouble() : 0.0;
        Reaction.ChannelConditions.Phase phase = Reaction.ChannelConditions.Phase.ANY;
        if (o.has("phase"))
        {
            try
            {
                phase = Reaction.ChannelConditions.Phase.valueOf(
                        o.get("phase").getAsString().trim().toUpperCase(Locale.ROOT));
            }
            catch (IllegalArgumentException e)
            {
                throw new IllegalArgumentException(where + ": unknown phase '"
                        + o.get("phase").getAsString() + "'");
            }
        }
        if (!(minPh >= 0.0 && maxPh <= 14.0 && minPh <= maxPh))
            throw new IllegalArgumentException(where + ": ph_range must be within 0..14");
        if (!(Double.isFinite(minT) && Double.isFinite(maxT) && minT <= maxT))
            throw new IllegalArgumentException(where + ": invalid temperature range");
        if (!(Double.isFinite(minCatalystActivity) && minCatalystActivity >= 0.0
                && minCatalystActivity <= 1.0))
            throw new IllegalArgumentException(
                    where + ": min_catalyst_activity must be within 0..1");
        return new Reaction.ChannelConditions(solvents, minPh, maxPh, groups, minT, maxT,
                minCatalystActivity, poisons, regenerations, phase);
    }

    private static List<String> stringList(JsonObject o, String field, String where)
    {
        if (!o.has(field) || o.get(field).isJsonNull()) return List.of();
        JsonElement element = o.get(field);
        if (!element.isJsonArray())
            throw new IllegalArgumentException(where + ": " + field + " must be an array");
        List<String> out = new ArrayList<>();
        for (JsonElement item : element.getAsJsonArray())
        {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException(where + ": " + field + " must contain strings");
            String value = item.getAsString().trim();
            if (value.isEmpty())
                throw new IllegalArgumentException(
                        where + ": " + field + " must not contain blanks");
            out.add(value);
        }
        return List.copyOf(out);
    }

    private static double[] numberRange(JsonElement element, String field, String where)
    {
        if (!element.isJsonArray())
            throw new IllegalArgumentException(where + ": " + field + " must be an array");
        JsonArray array = element.getAsJsonArray();
        if (array.isEmpty() || array.size() > 2)
            throw new IllegalArgumentException(
                    where + ": " + field + " needs one or two numbers");
        double first = array.get(0).getAsDouble();
        double second = array.size() > 1 ? array.get(1).getAsDouble() : first;
        return new double[]{first, second};
    }

    private static Reaction.Kinetics parseKinetics(JsonObject k, String reactionId, String op)
    {
        String solver = k.has("solver") ? k.get("solver").getAsString() : "";
        if (!"ode".equalsIgnoreCase(solver))
            throw new IllegalArgumentException(
                    "kinetics.solver must be 'ode' (got '" + solver + "')");
        Map<String, Integer> orders = new LinkedHashMap<>();
        if (k.has("orders") && k.get("orders").isJsonObject())
            for (var entry : k.getAsJsonObject("orders").entrySet())
                orders.put(entry.getKey(), Math.max(0, Math.min(8, entry.getValue().getAsInt())));
        // docs name the field "keq"; older data used "equilibrium_constant"
        double keq = k.has("keq") ? k.get("keq").getAsDouble()
                : k.has("equilibrium_constant") ? k.get("equilibrium_constant").getAsDouble()
                : 1.0;
        if (!Double.isFinite(keq) || keq <= 0) keq = 1.0;
        double k0 = k.has("rate_constant_per_s")
                ? k.get("rate_constant_per_s").getAsDouble() : 0.0;
        if (!Double.isFinite(k0) || k0 <= 0)
            throw new IllegalArgumentException("kinetics.rate_constant_per_s must be > 0");
        k0 = Math.min(k0, 1.0e6);
        double eaKj = k.has("activation_energy_kj_per_mol")
                ? k.get("activation_energy_kj_per_mol").getAsDouble() : 0.0;
        if (!Double.isFinite(eaKj) || eaKj < 0) eaKj = 0.0;
        eaKj = Math.min(eaKj, 500.0);
        return new Reaction.Kinetics(k0, eaKj,
                k.has("reversible") && k.get("reversible").getAsBoolean(),
                keq, orders, Reaction.Solver.ODE);
    }

    private static List<Reaction.Catalyst> parseCatalysts(JsonArray arr)
    {
        List<Reaction.Catalyst> out = new ArrayList<>();
        for (JsonElement el : arr)
        {
            JsonObject o = el.getAsJsonObject();
            if (!o.has("id") || !o.has("grams")) continue;
            double grams = o.get("grams").getAsDouble();
            if (!Double.isFinite(grams) || grams <= 0) continue;
            double purity = o.has("min_purity") ? o.get("min_purity").getAsDouble() : 0.0;
            purity = Double.isFinite(purity) ? Math.max(0.0, Math.min(1.0, purity)) : 0.0;
            double deactivationRate = o.has("deactivation_rate_per_s")
                    ? o.get("deactivation_rate_per_s").getAsDouble()
                    : Reaction.Catalyst.DEFAULT_DEACTIVATION_RATE_PER_S;
            if (!Double.isFinite(deactivationRate) || deactivationRate < 0)
                deactivationRate = Reaction.Catalyst.DEFAULT_DEACTIVATION_RATE_PER_S;
            deactivationRate = Math.min(deactivationRate, 1.0e3);
            double deactivationEa = o.has("deactivation_energy_kj_per_mol")
                    ? o.get("deactivation_energy_kj_per_mol").getAsDouble()
                    : Reaction.Catalyst.DEFAULT_DEACTIVATION_EA_KJ;
            if (!Double.isFinite(deactivationEa) || deactivationEa < 0)
                deactivationEa = Reaction.Catalyst.DEFAULT_DEACTIVATION_EA_KJ;
            deactivationEa = Math.min(deactivationEa, 500.0);
            int rateOrder = o.has("rate_order")
                    ? Math.max(0, Math.min(8, o.get("rate_order").getAsInt()))
                    : Reaction.Catalyst.DEFAULT_RATE_ORDER;
            out.add(new Reaction.Catalyst(o.get("id").getAsString(), grams, purity,
                    deactivationRate, deactivationEa, rateOrder));
        }
        return List.copyOf(out);
    }

    private static List<Reaction.Amount> parseAmounts(JsonArray arr, boolean inputSide)
    {
        List<Reaction.Amount> out = new ArrayList<>();
        for (JsonElement el : arr)
        {
            JsonObject o = el.getAsJsonObject();
            if (!o.has("id") || !o.has("grams")) continue;
            double grams = o.get("grams").getAsDouble();
            // a zero/negative batch would let the engine create mass out of nothing
            if (!Double.isFinite(grams) || grams <= 0) continue;
            double purity;
            double maxPurity = 1.0;
            if (inputSide)
            {
                purity = o.has("min_purity") ? o.get("min_purity").getAsDouble() : 0.0;
                maxPurity = o.has("max_purity") ? o.get("max_purity").getAsDouble() : 1.0;
            }
            else
            {
                purity = o.has("purity") ? o.get("purity").getAsDouble() : 1.0;
            }
            purity = Double.isFinite(purity) ? Math.max(0.0, Math.min(1.0, purity)) : 0.0;
            maxPurity = Double.isFinite(maxPurity) ? Math.max(0.0, Math.min(1.0, maxPurity)) : 1.0;
            out.add(new Reaction.Amount(o.get("id").getAsString(), grams, purity, maxPurity,
                    o.has("route") ? o.get("route").getAsString() : "container"));
        }
        return out;
    }
}
