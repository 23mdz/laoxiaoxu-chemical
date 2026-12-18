package com.chemical.neoforge;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * V20 P3: pure text builders behind {@code /chemical uses} and
 * {@code /chemical route}. Both commands are read-only; the builders take the
 * parsed migrated tables so JUnit can assert the output without a server.
 */
public final class NeoLookup
{
    /** Number of consumer/producer ids shown before the "+N more" tail. */
    public static final int MAX_IDS = 12;

    private NeoLookup()
    {
    }

    /** Lines of {@code /chemical route <target>}: producing step, inputs and k. */
    public static List<String> routeLines(String target, List<NeoReactionData.Reaction> reactions)
    {
        String query = target == null ? "" : target.trim();
        List<String> lines = new ArrayList<>();
        List<NeoReactionData.Step> producers = new ArrayList<>();
        if (reactions != null)
        {
            for (NeoReactionData.Reaction reaction : reactions)
                for (NeoReactionData.Step step : reaction.steps())
                    if (contains(step.outputs(), query)) producers.add(step);
        }
        int reactionCount = reactions == null ? 0 : reactions.size();
        lines.add("route " + query + ": " + producers.size() + " producer step(s) in "
                + reactionCount + " reactions");
        if (producers.isEmpty())
        {
            lines.add("  (no reaction produces " + query + ")");
            return lines;
        }
        for (NeoReactionData.Step step : producers)
        {
            StringBuilder text = new StringBuilder("  - ").append(step.id())
                    .append(" inputs=").append(ids(step.inputs()))
                    .append(' ').append(kineticsText(step.kinetics()));
            if (step.minTemperatureC() != 0 && step.maxTemperatureC() != 0)
                text.append(" T=").append(step.minTemperatureC()).append('-')
                        .append(step.maxTemperatureC()).append("C");
            else if (step.minTemperatureC() != 0)
                text.append(" Tmin=").append(step.minTemperatureC()).append("C");
            else if (step.maxTemperatureC() != 0)
                text.append(" Tmax=").append(step.maxTemperatureC()).append("C");
            lines.add(text.toString());
        }
        return lines;
    }

    /**
     * Lines of {@code /chemical uses <query>}: product-relation fields when the
     * id is one of the 18 tracked products, plus the reaction consumers derived
     * from the migrated 147-reaction table.
     */
    public static List<String> usesLines(String query, NeoProductUse use,
                                         NeoReactionData.Substance substance,
                                         List<NeoReactionData.Reaction> reactions)
    {
        String id = query == null ? "" : query.trim();
        List<String> lines = new ArrayList<>();
        StringBuilder header = new StringBuilder("uses ").append(id);
        if (substance != null) header.append(" formula=").append(substance.formula());
        else header.append(" formula=?");
        if (use != null)
        {
            header.append(" status=").append(use.status().isBlank() ? "UNKNOWN" : use.status());
            if (!use.item().isBlank()) header.append(" item=").append(use.item());
        }
        else
        {
            header.append(" status=SUBSTANCE_ONLY");
        }
        lines.add(header.toString());

        if (use != null)
        {
            lines.add("  classes=" + join(use.classes()) + " categories=" + join(use.categories()));
            lines.add("  recipe_consumers=" + use.recipeConsumers().size() + ": "
                    + joinLimited(use.recipeConsumers()));
            lines.add("  world_effect=" + (use.worldEffect().isBlank() ? "none" : use.worldEffect()));
            lines.add("  demand.who=" + use.demandWho());
            lines.add("  demand.frequency=" + join(use.demandPatterns()));
            lines.add("  demand.detail=" + use.demandDetail());
            lines.add("  demand.motivation=" + use.demandMotivation());
            lines.add("  recycling=" + join(use.recyclingRoutes()));
            lines.add("  disposition=" + (use.disposition().isBlank() ? "none" : use.disposition()));
        }
        else
        {
            lines.add("  product_relation=none (table tracks 18 products)");
        }

        List<String> consumers = consumersOf(id, reactions);
        lines.add("  reaction_consumers=" + consumers.size() + ": " + joinLimited(consumers));
        int producers = producersOf(id, reactions);
        lines.add("  reaction_producers=" + producers + " (use /chemical route " + id + ")");
        return lines;
    }

    /** Step ids whose inputs contain {@code id}, in table order. */
    public static List<String> consumersOf(String id, List<NeoReactionData.Reaction> reactions)
    {
        List<String> result = new ArrayList<>();
        if (reactions == null) return result;
        for (NeoReactionData.Reaction reaction : reactions)
            for (NeoReactionData.Step step : reaction.steps())
                if (contains(step.inputs(), id)) result.add(step.id());
        return result;
    }

    /** Number of steps whose outputs contain {@code id}. */
    public static int producersOf(String id, List<NeoReactionData.Reaction> reactions)
    {
        int count = 0;
        if (reactions == null) return 0;
        for (NeoReactionData.Reaction reaction : reactions)
            for (NeoReactionData.Step step : reaction.steps())
                if (contains(step.outputs(), id)) count++;
        return count;
    }

    private static boolean contains(List<NeoReactionData.Amount> amounts, String id)
    {
        for (NeoReactionData.Amount amount : amounts)
            if (amount.id().equals(id)) return true;
        return false;
    }

    private static String ids(List<NeoReactionData.Amount> amounts)
    {
        List<String> ids = new ArrayList<>();
        for (NeoReactionData.Amount amount : amounts) ids.add(amount.id());
        return join(ids);
    }

    private static String kineticsText(NeoReactionData.Kinetics kinetics)
    {
        if (kinetics == null) return "k=none";
        StringBuilder text = new StringBuilder("k=").append(number(kinetics.k0()))
                .append("/s@").append(number(NeoReactorEngine.REFERENCE_TEMPERATURE_K)).append('K');
        text.append(" Ea=").append(number(kinetics.eaKj())).append("kJ/mol");
        if (!kinetics.orders().isEmpty())
        {
            text.append(" orders=");
            boolean first = true;
            for (var entry : kinetics.orders().entrySet())
            {
                if (!first) text.append(',');
                text.append(entry.getKey()).append(':').append(number(entry.getValue()));
                first = false;
            }
        }
        if (kinetics.reversible())
        {
            text.append(" reversible=true keq=").append(number(kinetics.keq()));
        }
        return text.toString();
    }

    private static String join(List<String> values)
    {
        if (values == null || values.isEmpty()) return "none";
        return String.join(",", values);
    }

    private static String joinLimited(List<String> values)
    {
        if (values == null || values.isEmpty()) return "none";
        if (values.size() <= MAX_IDS) return String.join(",", values);
        return String.join(",", values.subList(0, MAX_IDS)) + " (+" + (values.size() - MAX_IDS) + " more)";
    }

    /** Compact number text: 0.002, 50, 4, 1.450e-08. */
    public static String number(double value)
    {
        if (!Double.isFinite(value)) return "?";
        if (value == 0.0) return "0";
        double abs = Math.abs(value);
        if (abs >= 1e-4 && abs < 1e7)
            return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
        return String.format(Locale.ROOT, "%.3e", value);
    }
}
