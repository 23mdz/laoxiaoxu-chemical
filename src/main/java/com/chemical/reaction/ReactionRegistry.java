package com.chemical.reaction;

import com.chemical.ChemicalMod;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Data-driven reaction registry. Built-ins: data/chemical/reactions/*.json
 * (replaceable via data packs), user additions: config/chemical/reactions/.
 */
public final class ReactionRegistry
{
    private static final Map<String, Reaction> REACTIONS = new HashMap<>();
    /** Deterministic priority: more specific (more inputs/catalysts) first, then hotter. */
    private static final List<Reaction> PRIORITY = new ArrayList<>();
    private static volatile boolean builtinLoaded = false;

    private ReactionRegistry()
    {
    }

    public static synchronized void register(Reaction r)
    {
        REACTIONS.put(r.id(), r);
        rebuildPriority();
    }

    /** Deletes a registered reaction (content pack / disable list). */
    public static synchronized void remove(String id)
    {
        if (REACTIONS.remove(id) != null) rebuildPriority();
    }

    private static void rebuildPriority()
    {
        PRIORITY.clear();
        PRIORITY.addAll(REACTIONS.values());
        PRIORITY.sort(Comparator
                .comparingInt(Reaction::priority).reversed()
                .thenComparing(Comparator.comparingInt((Reaction r) -> r.inputs().size() + r.catalysts().size()).reversed())
                .thenComparing(Comparator.comparingDouble(Reaction::minTemperature).reversed())
                .thenComparing(Comparator.comparingDouble(Reaction::maxTemperature))
                .thenComparing(Reaction::id));
    }

    /** Reactions that produce the substance (direct outputs or step outputs). */
    public static List<Reaction> reactionsProducing(String substanceId)
    {
        List<Reaction> result = new java.util.ArrayList<>();
        for (Reaction reaction : PRIORITY)
        {
            if (produces(reaction, substanceId)) result.add(reaction);
        }
        return result;
    }

    /** Reactions that consume the substance (direct inputs, catalysts or step inputs). */
    public static List<Reaction> reactionsConsuming(String substanceId)
    {
        List<Reaction> result = new java.util.ArrayList<>();
        for (Reaction reaction : PRIORITY)
        {
            if (consumes(reaction, substanceId)) result.add(reaction);
        }
        return result;
    }

    private static boolean produces(Reaction reaction, String id)
    {
        for (Reaction.Amount output : reaction.outputs())
            if (output.id().equals(id)) return true;
        for (Reaction.Step step : reaction.steps())
            for (Reaction.Amount output : step.outputs())
                if (output.id().equals(id)) return true;
        return false;
    }

    private static boolean consumes(Reaction reaction, String id)
    {
        for (Reaction.Amount input : reaction.inputs())
            if (input.id().equals(id)) return true;
        for (Reaction.Amount catalyst : reaction.catalysts())
            if (catalyst.id().equals(id)) return true;
        for (Reaction.Step step : reaction.steps())
            for (Reaction.Amount input : step.inputs())
                if (input.id().equals(id)) return true;
        return false;
    }

    public static Optional<Reaction> get(String id)
    {
        return Optional.ofNullable(REACTIONS.get(id));
    }

    public static Collection<Reaction> all()
    {
        return List.copyOf(PRIORITY);
    }

    public static synchronized void loadBuiltin()
    {
        if (builtinLoaded) return;
        builtinLoaded = true;
        loadDirFromMod();
        loadDirFromConfig();
    }

    private static void loadDirFromMod()
    {
        try
        {
            Path dir = ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                    .findResource("data", "chemical", "reactions");
            if (dir != null && Files.isDirectory(dir))
            {
                try (Stream<Path> files = Files.walk(dir))
                {
                    files.filter(Files::isRegularFile)
                            .filter(p -> p.toString().endsWith(".json"))
                            .sorted()
                            .forEach(ReactionRegistry::loadFile);
                }
            }
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load built-in reactions", e);
        }
    }

    private static void loadDirFromConfig()
    {
        Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("reactions");
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".json"))
                    .sorted()
                    .forEach(ReactionRegistry::loadFile);
        }
        catch (IOException e)
        {
            ChemicalMod.LOGGER.error("Failed to load config reactions", e);
        }
    }

    private static void loadFile(Path path)
    {
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(path));
            JsonArray arr = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("reactions");
            int n = 0;
            for (JsonElement el : arr)
            {
                register(parse(el.getAsJsonObject()));
                n++;
            }
            ChemicalMod.LOGGER.info("Loaded {} reactions from {}", n, path);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad reaction file {}", path, e);
        }
    }

    public static Reaction parse(JsonObject o)
    {
        String id = o.get("id").getAsString();
        String nameEn = o.has("name_en") ? o.get("name_en").getAsString() : id;
        String nameZh = o.has("name_zh") ? o.get("name_zh").getAsString() : nameEn;
        String op = o.has("op") ? o.get("op").getAsString() : "none";
        List<Reaction.Amount> inputs = o.has("inputs") ? parseAmounts(o.getAsJsonArray("inputs"), true) : List.of();
        List<Reaction.Amount> catalysts = o.has("catalysts") ? parseAmounts(o.getAsJsonArray("catalysts"), true) : List.of();
        List<String> flags = new ArrayList<>();
        if (o.has("vessel_flags")) o.getAsJsonArray("vessel_flags").forEach(f -> flags.add(f.getAsString()));
        double minTemp = o.has("min_temperature") ? o.get("min_temperature").getAsDouble() : 20.0;
        double maxTemp = o.has("max_temperature") ? o.get("max_temperature").getAsDouble() : Double.MAX_VALUE;
        boolean heat = o.has("requires_heat") && o.get("requires_heat").getAsBoolean();
        boolean stir = o.has("requires_stir") && o.get("requires_stir").getAsBoolean();
        boolean sealed = o.has("requires_sealed") && o.get("requires_sealed").getAsBoolean();
        int duration = o.has("duration_ticks") ? o.get("duration_ticks").getAsInt() : 100;
        double exotherm = o.has("exotherm") ? o.get("exotherm").getAsDouble() : 0.0;
        double enthalpyKj = o.has("enthalpy_kj_per_mol") ? o.get("enthalpy_kj_per_mol").getAsDouble() : 0.0;
        Reaction.Kinetics kinetics = null;
        if (o.has("kinetics"))
        {
            JsonObject k = o.getAsJsonObject("kinetics");
            java.util.Map<String, Integer> orders = new java.util.LinkedHashMap<>();
            if (k.has("orders") && k.get("orders").isJsonObject())
                for (var entry : k.getAsJsonObject("orders").entrySet())
                    orders.put(entry.getKey(), entry.getValue().getAsInt());
            kinetics = new Reaction.Kinetics(
                    k.has("order") ? k.get("order").getAsInt() : 1,
                    k.has("rate_constant_per_s") ? k.get("rate_constant_per_s").getAsDouble() : 0.01,
                    k.has("activation_energy_kj_per_mol") ? k.get("activation_energy_kj_per_mol").getAsDouble() : 0.0,
                    k.has("reversible") && k.get("reversible").getAsBoolean(),
                    k.has("equilibrium_constant") ? k.get("equilibrium_constant").getAsDouble() : 1.0,
                    k.has("catalyst_factor") ? k.get("catalyst_factor").getAsDouble() : 1.0,
                    k.has("stir_factor") ? k.get("stir_factor").getAsDouble() : 1.0,
                    java.util.Map.copyOf(orders),
                    k.has("catalyst_loss") ? k.get("catalyst_loss").getAsDouble() : 0.0,
                    "ode".equalsIgnoreCase(k.has("solver") ? k.get("solver").getAsString() : "legacy")
                            ? Reaction.Solver.ODE : Reaction.Solver.LEGACY);
        }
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
        double selectivity = o.has("selectivity") ? o.get("selectivity").getAsDouble() : 1.0;
        List<Reaction.Amount> sideProducts = o.has("side_products")
                ? parseAmounts(o.getAsJsonArray("side_products"), false) : List.of();
        List<Reaction.Amount> outputs = o.has("outputs") ? parseAmounts(o.getAsJsonArray("outputs"), false) : List.of();
        List<Reaction.Step> steps = List.of();
        if (o.has("steps") && o.get("steps").isJsonArray())
        {
            List<Reaction.Step> parsed = new java.util.ArrayList<>();
            for (var element : o.getAsJsonArray("steps"))
            {
                var step = element.getAsJsonObject();
                List<Reaction.Amount> stepInputs = step.has("inputs")
                        ? parseAmounts(step.getAsJsonArray("inputs"), true) : List.of();
                List<Reaction.Amount> stepOutputs = step.has("outputs")
                        ? parseAmounts(step.getAsJsonArray("outputs"), false) : List.of();
                int stepDuration = step.has("duration_ticks") ? step.get("duration_ticks").getAsInt() : 100;
                parsed.add(new Reaction.Step(stepInputs, stepOutputs, stepDuration));
            }
            steps = List.copyOf(parsed);
        }
        int priority = o.has("priority") ? o.get("priority").getAsInt() : 0;
        Reaction.ThermalWindow thermalWindow = null;
        if (o.has("thermal_window") && o.get("thermal_window").isJsonObject())
        {
            var w = o.getAsJsonObject("thermal_window");
            thermalWindow = new Reaction.ThermalWindow(
                    w.has("optimal_min") ? w.get("optimal_min").getAsDouble() : minTemp,
                    w.has("optimal_max") ? w.get("optimal_max").getAsDouble() : maxTemp,
                    w.has("safe_min") ? w.get("safe_min").getAsDouble() : minTemp,
                    w.has("safe_max") ? w.get("safe_max").getAsDouble() : maxTemp,
                    w.has("edge_factor") ? w.get("edge_factor").getAsDouble() : 0.4);
        }
        Reaction.TimeBehavior timeBehavior = null;
        if (o.has("time_behavior") && o.get("time_behavior").isJsonObject())
        {
            var tb = o.getAsJsonObject("time_behavior");
            timeBehavior = new Reaction.TimeBehavior(
                    tb.has("under_reaction_ticks") ? tb.get("under_reaction_ticks").getAsInt() : 0,
                    tb.has("optimal_ticks") ? tb.get("optimal_ticks").getAsInt() : 0,
                    tb.has("over_reaction_ticks") ? tb.get("over_reaction_ticks").getAsInt() : 0);
        }
        Reaction.OverReaction overReaction = null;
        if (o.has("over_reaction") && o.get("over_reaction").isJsonObject())
        {
            var or = o.getAsJsonObject("over_reaction");
            overReaction = new Reaction.OverReaction(
                    or.has("outputs") ? parseAmounts(or.getAsJsonArray("outputs"), false) : List.of(),
                    or.has("selectivity_loss") ? or.get("selectivity_loss").getAsDouble() : 0.0,
                    or.has("side_products") ? parseAmounts(or.getAsJsonArray("side_products"), false) : List.of());
        }
        List<Reaction.SideReaction> sideReactions = List.of();
        if (o.has("side_reactions") && o.get("side_reactions").isJsonArray())
        {
            List<Reaction.SideReaction> parsed = new ArrayList<>();
            for (var element : o.getAsJsonArray("side_reactions"))
            {
                var sr = element.getAsJsonObject();
                parsed.add(new Reaction.SideReaction(
                        sr.has("trigger") ? sr.get("trigger").getAsString() : "",
                        sr.has("substance") ? sr.get("substance").getAsString() : "",
                        sr.has("threshold") ? sr.get("threshold").getAsDouble() : 0.0,
                        sr.has("outputs") ? parseAmounts(sr.getAsJsonArray("outputs"), false) : List.of(),
                        sr.has("priority") ? sr.get("priority").getAsInt() : 0));
            }
            sideReactions = List.copyOf(parsed);
        }
        Reaction.ConversionCurve conversionCurve = null;
        if (o.has("conversion_curve") && o.get("conversion_curve").isJsonObject())
        {
            var cc = o.getAsJsonObject("conversion_curve");
            conversionCurve = new Reaction.ConversionCurve(
                    cc.has("incomplete_below_ticks") ? cc.get("incomplete_below_ticks").getAsInt() : 0,
                    cc.has("full_at_ticks") ? cc.get("full_at_ticks").getAsInt() : 0);
        }
        Reaction.ExcessBehavior excessBehavior = null;
        if (o.has("excess_reactant_behavior") && o.get("excess_reactant_behavior").isJsonObject())
        {
            var eb = o.getAsJsonObject("excess_reactant_behavior");
            excessBehavior = new Reaction.ExcessBehavior(
                    eb.has("substance") ? eb.get("substance").getAsString() : "",
                    eb.has("max_molar_ratio") ? eb.get("max_molar_ratio").getAsDouble() : Double.MAX_VALUE,
                    eb.has("over_excess_side_products")
                            ? parseAmounts(eb.getAsJsonArray("over_excess_side_products"), false) : List.of(),
                    eb.has("main_rate_factor") ? eb.get("main_rate_factor").getAsDouble() : 0.5);
        }
        return new Reaction(id, nameEn, nameZh, op, inputs, catalysts, flags, minTemp, maxTemp,
                heat, stir, sealed, duration, exotherm, enthalpyKj, kinetics, conditions, selectivity,
                sideProducts, outputs, steps, priority, thermalWindow, timeBehavior, overReaction,
                sideReactions, conversionCurve, excessBehavior);
    }

    private static List<Reaction.Amount> parseAmounts(JsonArray arr, boolean inputSide)
    {
        List<Reaction.Amount> out = new ArrayList<>();
        for (JsonElement el : arr)
        {
            JsonObject o = el.getAsJsonObject();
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
            out.add(new Reaction.Amount(o.get("id").getAsString(), o.get("grams").getAsDouble(),
                    purity, maxPurity,
                    o.has("route") ? o.get("route").getAsString() : "container"));
        }
        return out;
    }
    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */
    public static synchronized void reload()
    {
        REACTIONS.clear();
        PRIORITY.clear();
        builtinLoaded = false;
        loadBuiltin();
    }
}
