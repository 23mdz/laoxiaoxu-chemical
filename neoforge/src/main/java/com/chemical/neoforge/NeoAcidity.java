package com.chemical.neoforge;

import com.chemical.api.Substance;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * V20 P4b: pure-Java port of the 1.20.1 {@code PhCalculator} model and the
 * data-driven acid/base table ({@code data/chemical/acidity/builtin.json}).
 *
 * <p>Only aqueous systems (water present) get a pH. Strong acids/bases are
 * fully dissociated; weak acids/bases use Henderson-Hasselbalch; when both a
 * strong acid and a strong base are present, the net strong concentration
 * decides the pH. The numbers are the gameplay model used by 1.20.1's
 * {@code OdeReactionAdapter.channelConditionsSatisfied}, not a thermodynamic
 * database.</p>
 */
public final class NeoAcidity
{
    public record Entry(String substance, boolean base, boolean strong, double pKa)
    {
    }

    private static final String BUILTIN_RESOURCE = "/data/chemical/acidity/builtin.json";
    private static volatile NeoAcidity builtin;

    private final Map<String, Entry> entries;

    private NeoAcidity(Map<String, Entry> entries)
    {
        this.entries = Map.copyOf(entries);
    }

    public static NeoAcidity empty()
    {
        return new NeoAcidity(Map.of());
    }

    /** Loads the bundled 1.20.1 acidity table from the mod resources. */
    public static NeoAcidity builtin()
    {
        NeoAcidity cached = builtin;
        if (cached != null) return cached;
        synchronized (NeoAcidity.class)
        {
            if (builtin != null) return builtin;
            NeoAcidity loaded = empty();
            try (InputStream stream = NeoAcidity.class.getResourceAsStream(BUILTIN_RESOURCE))
            {
                if (stream != null)
                    loaded = parse(JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                            .getAsJsonObject());
            }
            catch (IOException | RuntimeException e)
            {
                loaded = empty();
            }
            builtin = loaded;
            return loaded;
        }
    }

    public static NeoAcidity parse(JsonObject root)
    {
        Map<String, Entry> entries = new LinkedHashMap<>();
        JsonElement array = root == null ? null : root.get("acidity");
        if (array == null || !array.isJsonArray()) return new NeoAcidity(entries);
        for (JsonElement element : array.getAsJsonArray())
        {
            if (!element.isJsonObject()) continue;
            JsonObject o = element.getAsJsonObject();
            String substance = string(o, "substance", "");
            if (substance.isBlank()) continue;
            String type = string(o, "type", "acid");
            String strength = string(o, "strength", "weak");
            boolean base = "base".equalsIgnoreCase(type);
            boolean strong = "strong".equalsIgnoreCase(strength);
            double pKa = o.has("pka") && o.get("pka").isJsonPrimitive()
                    ? o.get("pka").getAsDouble() : (base ? 14.0 : 7.0);
            if (!Double.isFinite(pKa)) pKa = base ? 14.0 : 7.0;
            entries.put(substance, new Entry(substance, base, strong, pKa));
        }
        return new NeoAcidity(entries);
    }

    public Optional<Entry> entry(String speciesId)
    {
        return Optional.ofNullable(entries.get(speciesId));
    }

    public int size()
    {
        return entries.size();
    }

    /**
     * Numeric pH of the vessel, or empty when the vessel is not aqueous.
     *
     * @param vessel  vessel contents and volume
     * @param table   substance table for molar masses
     * @param water   water substance id; 1.20.1 uses {@code "water"}
     */
    public OptionalDouble estimate(NeoVesselView vessel, NeoSubstanceTable table, String water)
    {
        if (vessel == null || table == null) return OptionalDouble.empty();
        if (vessel.grams(water) <= 1e-6) return OptionalDouble.empty();
        if (entries.isEmpty()) return OptionalDouble.of(7.0);
        double litres = vessel.volumeLitres();
        if (litres <= 1e-9) return OptionalDouble.of(7.0);

        double strongAcid = 0.0;
        double strongBase = 0.0;
        double weakAcidPKa = Double.MAX_VALUE;
        double weakAcidConc = 0.0;
        double weakBasePKa = -Double.MAX_VALUE;
        double weakBaseConc = 0.0;
        for (String id : vessel.contentsGrams().keySet())
        {
            Entry entry = entries.get(id);
            if (entry == null) continue;
            Substance substance = table.substance(id);
            if (substance == null || !(substance.molarMass() > 0.0)) continue;
            double concentration = (vessel.grams(id) / substance.molarMass()) / litres;
            if (concentration <= 0.0) continue;
            if (entry.strong())
            {
                if (entry.base()) strongBase += concentration;
                else strongAcid += concentration;
            }
            else if (entry.base())
            {
                if (entry.pKa() > weakBasePKa)
                {
                    weakBasePKa = entry.pKa();
                    weakBaseConc = concentration;
                }
            }
            else if (entry.pKa() < weakAcidPKa)
            {
                weakAcidPKa = entry.pKa();
                weakAcidConc = concentration;
            }
        }

        double ph;
        if (strongAcid > 0.0 || strongBase > 0.0)
        {
            double net = strongAcid - strongBase;
            if (net > 0.0)
            {
                ph = -Math.log10(Math.max(net, 1e-12));
            }
            else if (net < 0.0)
            {
                ph = 14.0 + Math.log10(Math.max(-net, 1e-12));
            }
            else
            {
                return OptionalDouble.of(7.0);
            }
        }
        else if (weakAcidConc > 0.0)
        {
            ph = 0.5 * (weakAcidPKa - Math.log10(Math.max(weakAcidConc, 1e-12)));
        }
        else if (weakBaseConc > 0.0)
        {
            double pKb = 14.0 - weakBasePKa;
            ph = 14.0 - 0.5 * (pKb - Math.log10(Math.max(weakBaseConc, 1e-12)));
        }
        else
        {
            return OptionalDouble.of(7.0);
        }
        return OptionalDouble.of(Math.max(0.0, Math.min(14.0, ph)));
    }

    /** Convenience overload for the standard {@code water} id. */
    public OptionalDouble estimate(NeoVesselView vessel, NeoSubstanceTable table)
    {
        return estimate(vessel, table, "water");
    }

    private static String string(JsonObject o, String key, String fallback)
    {
        JsonElement element = o.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : fallback;
    }
}
