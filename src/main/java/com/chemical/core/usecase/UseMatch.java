package com.chemical.core.usecase;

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
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * One {@code match} block of a use rule: the material conditions a substance
 * must satisfy.
 *
 * <p>The V7.2b schema supports the eight condition families the task names,
 * plus a few cheap structural filters (state, flags, formula regex) that make
 * the shipped rules precise:</p>
 *
 * <ul>
 *   <li>N/P/K content: {@code nutrient_any} and
 *       {@code nutrient_min_wt_percent} (elemental wt%);</li>
 *   <li>oxygen balance: {@code oxygen_balance} with
 *       {@code max_abs_percent}/{@code min_percent}/{@code max_percent};</li>
 *   <li>heat of combustion: {@code combustion_heat_min_kj_per_mol};</li>
 *   <li>chromophore: {@code chromophore} with {@code groups_any} and
 *       {@code min_color_saturation};</li>
 *   <li>SAR dimensions: {@code sar_min_level} (any inferred dimension);</li>
 *   <li>oxidising power: {@code oxidizing};</li>
 *   <li>inert/polymer: {@code inert_or_polymer} (and {@code polymer});</li>
 *   <li>solubility: {@code solubility} with {@code require_known} and
 *       {@code min_at_20_g_per_100ml};</li>
 *   <li>structure tags: {@code functional_groups} with any/all/none;</li>
 *   <li>element composition: {@code elements_all} and {@code elements_any}
 *       (element symbols from the parsed formula, e.g. {@code F} matches
 *       fluoride salts and {@code HF} but never iron {@code Fe});</li>
 *   <li>state/flags/formula: {@code state}, {@code flags}, {@code formula_regex}.</li>
 * </ul>
 *
 * <p>Semantics: every listed condition must hold (AND). Within one value list
 * the values are OR-ed ({@code groups.any}, {@code flags.any}). A condition
 * whose input is unknown fails instead of being treated as satisfied, so a
 * missing formula can never turn a substance into an explosive. A rule with no
 * condition at all is rejected while parsing, so a malformed data pack cannot
 * become a catch-all.</p>
 */
public record UseMatch(
        boolean nutrientAny,
        Map<String, Double> nutrientMinWtPercent,
        Double maxAbsOxygenBalancePercent,
        Double minOxygenBalancePercent,
        Double maxOxygenBalancePercent,
        Double minDeltaHcKjPerMol,
        Set<String> functionalGroupsAny,
        Set<String> functionalGroupsAll,
        Set<String> functionalGroupsNone,
        Set<String> elementsAll,
        Set<String> elementsAny,
        Set<String> chromophoreGroupsAny,
        Double chromophoreMinSaturation,
        Integer sarMinLevel,
        boolean oxidizing,
        boolean inertOrPolymer,
        boolean polymerOnly,
        String state,
        Set<String> flagsAny,
        Set<String> flagsAll,
        Double minWaterSolubilityGPer100ml,
        boolean requireSolubilityKnown,
        Pattern formulaRegex,
        int conditionCount)
{
    public UseMatch
    {
        nutrientMinWtPercent = nutrientMinWtPercent == null
                ? Map.of() : Map.copyOf(nutrientMinWtPercent);
        functionalGroupsAny = functionalGroupsAny == null ? Set.of() : Set.copyOf(functionalGroupsAny);
        functionalGroupsAll = functionalGroupsAll == null ? Set.of() : Set.copyOf(functionalGroupsAll);
        functionalGroupsNone = functionalGroupsNone == null ? Set.of() : Set.copyOf(functionalGroupsNone);
        elementsAll = elementsAll == null ? Set.of() : Set.copyOf(elementsAll);
        elementsAny = elementsAny == null ? Set.of() : Set.copyOf(elementsAny);
        chromophoreGroupsAny = chromophoreGroupsAny == null ? Set.of() : Set.copyOf(chromophoreGroupsAny);
        flagsAny = flagsAny == null ? Set.of() : Set.copyOf(flagsAny);
        flagsAll = flagsAll == null ? Set.of() : Set.copyOf(flagsAll);
        state = state == null || state.isBlank() ? "" : state.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Parses and validates one {@code match} object.
     *
     * @throws IllegalArgumentException when the block is empty, contains an
     *                                  unknown-looking value or a broken regex
     */
    public static UseMatch parse(JsonObject json, String where)
    {
        if (json == null) throw new IllegalArgumentException(where + ": match must be an object");
        Builder builder = new Builder(where);
        if (json.has("nutrient_any"))
        {
            builder.count++;
            builder.nutrientAny = bool(json, "nutrient_any", where);
        }
        if (json.has("nutrient_min_wt_percent"))
        {
            builder.count++;
            Map<String, Double> minimums = new LinkedHashMap<>();
            JsonObject map = object(json, "nutrient_min_wt_percent", where);
            for (String element : map.keySet())
            {
                String key = element.trim().toUpperCase(Locale.ROOT);
                if (!key.equals("N") && !key.equals("P") && !key.equals("K"))
                    throw new IllegalArgumentException(where + ": nutrient '" + element
                            + "' is not N/P/K");
                double value = number(map, element, where + ".nutrient_min_wt_percent");
                if (!Double.isFinite(value) || value < 0.0 || value > 100.0)
                    throw new IllegalArgumentException(where + ": nutrient minimum for " + element
                            + " must be 0..100 wt%");
                minimums.put(key, value);
            }
            if (minimums.isEmpty())
                throw new IllegalArgumentException(where + ": nutrient_min_wt_percent is empty");
            builder.nutrientMinWtPercent = minimums;
        }
        if (json.has("oxygen_balance"))
        {
            builder.count++;
            JsonObject window = object(json, "oxygen_balance", where);
            if (window.has("max_abs_percent"))
                builder.maxAbsOxygenBalancePercent = nonNegative(window, "max_abs_percent",
                        where + ".oxygen_balance");
            if (window.has("min_percent"))
                builder.minOxygenBalancePercent = number(window, "min_percent",
                        where + ".oxygen_balance");
            if (window.has("max_percent"))
            {
                builder.maxOxygenBalancePercent = number(window, "max_percent",
                        where + ".oxygen_balance");
                if (builder.minOxygenBalancePercent != null
                        && builder.maxOxygenBalancePercent < builder.minOxygenBalancePercent)
                    throw new IllegalArgumentException(where
                            + ": oxygen_balance max_percent is below min_percent");
            }
            if (window.size() == 0)
                throw new IllegalArgumentException(where
                        + ": oxygen_balance must declare max_abs_percent/min_percent/max_percent");
        }
        if (json.has("combustion_heat_min_kj_per_mol"))
        {
            builder.count++;
            builder.minDeltaHcKjPerMol = nonNegative(json, "combustion_heat_min_kj_per_mol", where);
        }
        if (json.has("functional_groups"))
        {
            builder.count++;
            JsonObject filter = object(json, "functional_groups", where);
            builder.functionalGroupsAny = strings(filter, "any", where + ".functional_groups");
            builder.functionalGroupsAll = strings(filter, "all", where + ".functional_groups");
            builder.functionalGroupsNone = strings(filter, "none", where + ".functional_groups");
            if (filter.size() == 0)
                throw new IllegalArgumentException(where
                        + ": functional_groups must declare any/all/none");
        }
        if (json.has("elements_all"))
        {
            builder.count++;
            builder.elementsAll = elements(json, "elements_all", where);
            if (builder.elementsAll.isEmpty())
                throw new IllegalArgumentException(where + ": elements_all is empty");
        }
        if (json.has("elements_any"))
        {
            builder.count++;
            builder.elementsAny = elements(json, "elements_any", where);
            if (builder.elementsAny.isEmpty())
                throw new IllegalArgumentException(where + ": elements_any is empty");
        }
        if (json.has("chromophore"))
        {
            builder.count++;
            JsonObject chromophore = object(json, "chromophore", where);
            builder.chromophoreGroupsAny = strings(chromophore, "groups_any",
                    where + ".chromophore");
            if (chromophore.has("min_color_saturation"))
                builder.chromophoreMinSaturation = unit(chromophore, "min_color_saturation",
                        where + ".chromophore");
            if (builder.chromophoreGroupsAny.isEmpty() && builder.chromophoreMinSaturation == null)
                throw new IllegalArgumentException(where
                        + ": chromophore must declare groups_any or min_color_saturation");
        }
        if (json.has("sar_min_level"))
        {
            builder.count++;
            double level = number(json, "sar_min_level", where);
            if (!Double.isFinite(level) || level < 1 || level > 5)
                throw new IllegalArgumentException(where + ": sar_min_level must be 1..5");
            builder.sarMinLevel = (int) Math.round(level);
        }
        if (json.has("oxidizing"))
        {
            builder.count++;
            builder.oxidizing = bool(json, "oxidizing", where);
            if (!builder.oxidizing)
                throw new IllegalArgumentException(where + ": oxidizing must be true when present");
        }
        if (json.has("inert_or_polymer"))
        {
            builder.count++;
            builder.inertOrPolymer = bool(json, "inert_or_polymer", where);
            if (!builder.inertOrPolymer)
                throw new IllegalArgumentException(where
                        + ": inert_or_polymer must be true when present");
        }
        if (json.has("polymer"))
        {
            builder.count++;
            builder.polymerOnly = bool(json, "polymer", where);
            if (!builder.polymerOnly)
                throw new IllegalArgumentException(where + ": polymer must be true when present");
        }
        if (json.has("state"))
        {
            builder.count++;
            String value = json.get("state").getAsString().trim().toLowerCase(Locale.ROOT);
            if (!value.equals("solid") && !value.equals("liquid") && !value.equals("gas"))
                throw new IllegalArgumentException(where + ": state must be solid/liquid/gas");
            builder.state = value;
        }
        if (json.has("flags"))
        {
            builder.count++;
            JsonObject filter = object(json, "flags", where);
            builder.flagsAny = strings(filter, "any", where + ".flags");
            builder.flagsAll = strings(filter, "all", where + ".flags");
            if (filter.size() == 0)
                throw new IllegalArgumentException(where + ": flags must declare any/all");
        }
        if (json.has("solubility"))
        {
            builder.count++;
            JsonObject solubility = object(json, "solubility", where);
            if (solubility.has("require_known"))
                builder.requireSolubilityKnown = bool(solubility, "require_known",
                        where + ".solubility");
            if (solubility.has("min_at_20_g_per_100ml"))
                builder.minWaterSolubilityGPer100ml = nonNegative(solubility,
                        "min_at_20_g_per_100ml", where + ".solubility");
            if (!builder.requireSolubilityKnown
                    && builder.minWaterSolubilityGPer100ml == null)
                throw new IllegalArgumentException(where
                        + ": solubility must declare require_known or min_at_20_g_per_100ml");
        }
        if (json.has("formula_regex"))
        {
            builder.count++;
            String regex = json.get("formula_regex").getAsString();
            try
            {
                builder.formulaRegex = Pattern.compile(regex);
            }
            catch (PatternSyntaxException e)
            {
                throw new IllegalArgumentException(where + ": formula_regex is invalid ("
                        + e.getDescription() + ")");
            }
            if (regex.isBlank())
                throw new IllegalArgumentException(where + ": formula_regex is blank");
        }
        if (builder.count == 0)
            throw new IllegalArgumentException(where
                    + ": match has no conditions; a catch-all rule is not allowed");
        return builder.build();
    }

    /**
     * True when every declared condition holds. An unknown input fails its
     * condition instead of passing silently.
     */
    public boolean matches(UseContext context)
    {
        if (context == null) return false;
        if (nutrientAny && context.totalNutrientPercent <= 0.0) return false;
        for (Map.Entry<String, Double> entry : nutrientMinWtPercent.entrySet())
            if (context.nutrientPercent(entry.getKey()) < entry.getValue()) return false;

        if (maxAbsOxygenBalancePercent != null)
        {
            if (!context.oxygenBalanceKnown) return false;
            if (Math.abs(context.oxygenBalancePercent) > maxAbsOxygenBalancePercent) return false;
        }
        if (minOxygenBalancePercent != null)
        {
            if (!context.oxygenBalanceKnown) return false;
            if (context.oxygenBalancePercent < minOxygenBalancePercent) return false;
        }
        if (maxOxygenBalancePercent != null)
        {
            if (!context.oxygenBalanceKnown) return false;
            if (context.oxygenBalancePercent > maxOxygenBalancePercent) return false;
        }
        if (minDeltaHcKjPerMol != null)
        {
            if (!context.deltaHcKnown) return false;
            if (context.deltaHcKjPerMol < minDeltaHcKjPerMol) return false;
        }

        if (!groupMatch(context.groups, functionalGroupsAny, functionalGroupsAll,
                functionalGroupsNone)) return false;

        if (!elementsAll.isEmpty() || !elementsAny.isEmpty())
        {
            if (context.composition == null) return false;
            Set<String> present = context.composition.elements().keySet();
            if (!present.containsAll(elementsAll)) return false;
            if (!elementsAny.isEmpty()
                    && java.util.Collections.disjoint(present, elementsAny)) return false;
        }

        if (!chromophoreGroupsAny.isEmpty() || chromophoreMinSaturation != null)
        {
            if (!chromophoreGroupsAny.isEmpty()
                    && java.util.Collections.disjoint(context.groups, chromophoreGroupsAny))
                return false;
            if (chromophoreMinSaturation != null
                    && context.colorSaturation < chromophoreMinSaturation)
                return false;
        }

        if (sarMinLevel != null)
        {
            if (context.sarHandwritten)
            {
                // authored drug entry: treated as a confirmed pharmacological use
            }
            else if (!context.sarKnown || context.sarLevel < sarMinLevel)
            {
                return false;
            }
        }

        if (oxidizing && !context.oxidizing) return false;
        if (inertOrPolymer && !(context.inert || context.polymer)) return false;
        if (polymerOnly && !context.polymer) return false;
        if (!state.isEmpty()
                && !context.substance.state().name().equalsIgnoreCase(state)) return false;
        if (!context.flags.containsAll(flagsAll)) return false;
        if (!flagsAny.isEmpty() && java.util.Collections.disjoint(context.flags, flagsAny))
            return false;

        if (requireSolubilityKnown && !context.solubilityKnown) return false;
        if (minWaterSolubilityGPer100ml != null
                && (!context.solubilityKnown
                || context.solubilityAt20 < minWaterSolubilityGPer100ml)) return false;

        if (formulaRegex != null)
        {
            String formula = context.substance.formula();
            if (formula == null || !formulaRegex.matcher(formula).find()) return false;
        }
        return true;
    }

    private static boolean groupMatch(Set<String> actual, Set<String> any, Set<String> all,
                                      Set<String> none)
    {
        if (!all.isEmpty() && !actual.containsAll(all)) return false;
        if (!any.isEmpty() && java.util.Collections.disjoint(actual, any)) return false;
        for (String forbidden : none)
            if (actual.contains(forbidden)) return false;
        return true;
    }

    private static JsonObject object(JsonObject parent, String key, String where)
    {
        JsonElement value = parent.get(key);
        if (value == null || !value.isJsonObject())
            throw new IllegalArgumentException(where + ": '" + key + "' must be an object");
        return value.getAsJsonObject();
    }

    private static boolean bool(JsonObject json, String key, String where)
    {
        try
        {
            return json.get(key).getAsBoolean();
        }
        catch (RuntimeException e)
        {
            throw new IllegalArgumentException(where + ": '" + key + "' must be a boolean");
        }
    }

    private static double number(JsonObject json, String key, String where)
    {
        try
        {
            return json.get(key).getAsDouble();
        }
        catch (RuntimeException e)
        {
            throw new IllegalArgumentException(where + ": '" + key + "' must be a number");
        }
    }

    private static double nonNegative(JsonObject json, String key, String where)
    {
        double value = number(json, key, where);
        if (!Double.isFinite(value) || value < 0.0)
            throw new IllegalArgumentException(where + ": '" + key + "' must be >= 0");
        return value;
    }

    private static double unit(JsonObject json, String key, String where)
    {
        double value = number(json, key, where);
        if (!Double.isFinite(value) || value < 0.0 || value > 1.0)
            throw new IllegalArgumentException(where + ": '" + key + "' must be 0..1");
        return value;
    }

    private static Set<String> strings(JsonObject json, String key, String where)
    {
        if (!json.has(key)) return Set.of();
        JsonElement value = json.get(key);
        if (!value.isJsonArray())
            throw new IllegalArgumentException(where + ": '" + key + "' must be an array");
        Set<String> result = new LinkedHashSet<>();
        JsonArray array = value.getAsJsonArray();
        for (JsonElement element : array)
        {
            String text = element.getAsString().trim();
            if (text.isEmpty())
                throw new IllegalArgumentException(where + ": '" + key + "' has a blank entry");
            result.add(text.toLowerCase(Locale.ROOT));
        }
        return result;
    }

    /** Element symbols from the parsed formula: canonical case, e.g. "F", "Na". */
    private static Set<String> elements(JsonObject json, String key, String where)
    {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonArray())
            throw new IllegalArgumentException(where + ": '" + key + "' must be an array");
        Set<String> result = new LinkedHashSet<>();
        for (JsonElement element : value.getAsJsonArray())
        {
            String raw = element.getAsString().trim();
            if (raw.isEmpty())
                throw new IllegalArgumentException(where + ": '" + key + "' has a blank entry");
            String symbol = raw.substring(0, 1).toUpperCase(Locale.ROOT)
                    + raw.substring(1).toLowerCase(Locale.ROOT);
            if (!symbol.matches("[A-Z][a-z]?"))
                throw new IllegalArgumentException(where + ": invalid element symbol '" + raw + "'");
            result.add(symbol);
        }
        return result;
    }

    private static final class Builder
    {
        final String where;
        int count;
        boolean nutrientAny;
        Map<String, Double> nutrientMinWtPercent = Map.of();
        Double maxAbsOxygenBalancePercent;
        Double minOxygenBalancePercent;
        Double maxOxygenBalancePercent;
        Double minDeltaHcKjPerMol;
        Set<String> functionalGroupsAny = Set.of();
        Set<String> functionalGroupsAll = Set.of();
        Set<String> functionalGroupsNone = Set.of();
        Set<String> elementsAll = Set.of();
        Set<String> elementsAny = Set.of();
        Set<String> chromophoreGroupsAny = Set.of();
        Double chromophoreMinSaturation;
        Integer sarMinLevel;
        boolean oxidizing;
        boolean inertOrPolymer;
        boolean polymerOnly;
        String state = "";
        Set<String> flagsAny = Set.of();
        Set<String> flagsAll = Set.of();
        Double minWaterSolubilityGPer100ml;
        boolean requireSolubilityKnown;
        Pattern formulaRegex;

        Builder(String where)
        {
            this.where = where;
        }

        UseMatch build()
        {
            return new UseMatch(nutrientAny, nutrientMinWtPercent, maxAbsOxygenBalancePercent,
                    minOxygenBalancePercent, maxOxygenBalancePercent, minDeltaHcKjPerMol,
                    functionalGroupsAny, functionalGroupsAll, functionalGroupsNone,
                    elementsAll, elementsAny,
                    chromophoreGroupsAny, chromophoreMinSaturation, sarMinLevel, oxidizing,
                    inertOrPolymer, polymerOnly, state, flagsAny, flagsAll,
                    minWaterSolubilityGPer100ml, requireSolubilityKnown, formulaRegex, count);
        }
    }

    /** Human-readable one-line summary of the declared conditions. */
    public List<String> describe()
    {
        List<String> parts = new ArrayList<>();
        if (nutrientAny) parts.add("nutrient_any");
        if (!nutrientMinWtPercent.isEmpty()) parts.add("nutrients_min=" + nutrientMinWtPercent);
        if (maxAbsOxygenBalancePercent != null) parts.add("|OB|%<=" + maxAbsOxygenBalancePercent);
        if (minOxygenBalancePercent != null) parts.add("OB%>=" + minOxygenBalancePercent);
        if (maxOxygenBalancePercent != null) parts.add("OB%<=" + maxOxygenBalancePercent);
        if (minDeltaHcKjPerMol != null) parts.add("dHc>=" + minDeltaHcKjPerMol);
        if (!functionalGroupsAny.isEmpty()) parts.add("groups_any=" + functionalGroupsAny);
        if (!functionalGroupsAll.isEmpty()) parts.add("groups_all=" + functionalGroupsAll);
        if (!functionalGroupsNone.isEmpty()) parts.add("groups_none=" + functionalGroupsNone);
        if (!elementsAll.isEmpty()) parts.add("elements_all=" + elementsAll);
        if (!elementsAny.isEmpty()) parts.add("elements_any=" + elementsAny);
        if (!chromophoreGroupsAny.isEmpty()) parts.add("chromophore=" + chromophoreGroupsAny);
        if (chromophoreMinSaturation != null) parts.add("saturation>=" + chromophoreMinSaturation);
        if (sarMinLevel != null) parts.add("sar_level>=" + sarMinLevel);
        if (oxidizing) parts.add("oxidizing");
        if (inertOrPolymer) parts.add("inert_or_polymer");
        if (polymerOnly) parts.add("polymer");
        if (!state.isEmpty()) parts.add("state=" + state);
        if (!flagsAny.isEmpty()) parts.add("flags_any=" + flagsAny);
        if (!flagsAll.isEmpty()) parts.add("flags_all=" + flagsAll);
        if (minWaterSolubilityGPer100ml != null) parts.add("solubility>=" + minWaterSolubilityGPer100ml);
        if (requireSolubilityKnown) parts.add("solubility_known");
        if (formulaRegex != null) parts.add("formula_regex=" + formulaRegex.pattern());
        return List.copyOf(parts);
    }
}
