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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Data-driven reaction registry. Built-ins: data/chemical/reactions/*.json
 * (replaceable via data packs), user additions: config/chemical/reactions/.
 *
 * <p>After P2 every stoichiometric reaction must declare
 * {@code kinetics.solver = "ode"}. Entries without it are rejected (and logged)
 * instead of silently falling back to the removed legacy one-shot path; unit
 * operations ({@code op != none}) do not need kinetics.</p>
 */
public final class ReactionRegistry
{
    private static final Map<String, Reaction> REACTIONS = new HashMap<>();
    /** Deterministic priority: more specific (more inputs/catalysts) first, then hotter. */
    private static final List<Reaction> PRIORITY = new ArrayList<>();
    /** Every chemistry reaction is indexed by each substance it consumes. */
    private static final Map<String, List<Reaction>> BY_SUBSTANCE = new HashMap<>();
    /** Reactions that need no specific substance (the unit-operation reactions). */
    private static final List<Reaction> NO_INPUTS = new ArrayList<>();
    /** id -> position in {@link #PRIORITY}, so candidates can be restored in priority order. */
    private static final Map<String, Integer> ORDER = new HashMap<>();
    private static volatile boolean builtinLoaded = false;

    private ReactionRegistry()
    {
    }

    public static synchronized void register(Reaction r)
    {
        if (r == null || r.id() == null) return;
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

        // candidate index: a reactor only has to look at reactions that use one of
        // its current substances (plus the input-less unit operations)
        Map<String, List<Reaction>> bySubstance = new HashMap<>();
        List<Reaction> noInputs = new ArrayList<>();
        ORDER.clear();
        for (int i = 0; i < PRIORITY.size(); i++)
        {
            Reaction reaction = PRIORITY.get(i);
            ORDER.put(reaction.id(), i);
            Set<String> consumed = new LinkedHashSet<>();
            for (Reaction.Amount input : reaction.inputs()) consumed.add(input.id());
            for (Reaction.Catalyst catalyst : reaction.catalystSpecs()) consumed.add(catalyst.id());
            if (consumed.isEmpty()) noInputs.add(reaction);
            // A reversible reaction can be driven from its product side, so its
            // outputs are candidate keys too (otherwise pouring only the ester +
            // water into a vessel would never reach the esterification entry and
            // the reverse elementary step could never start). NO_INPUTS above
            // stays based on true inputs only.
            Set<String> indexed = consumed;
            if (reaction.kinetics() != null && reaction.kinetics().reversible()
                    && !reaction.outputs().isEmpty())
            {
                indexed = new LinkedHashSet<>(consumed);
                for (Reaction.Amount output : reaction.outputs()) indexed.add(output.id());
            }
            for (String id : indexed)
                bySubstance.computeIfAbsent(id, key -> new ArrayList<>()).add(reaction);
        }
        BY_SUBSTANCE.clear();
        BY_SUBSTANCE.putAll(bySubstance);
        NO_INPUTS.clear();
        NO_INPUTS.addAll(noInputs);
    }

    /**
     * Reactions worth testing for a container holding the given substances, in
     * priority order. Replaces scanning all reactions on every rematch.
     */
    public static List<Reaction> candidatesFor(Collection<String> substanceIds)
    {
        LinkedHashSet<Reaction> candidates = new LinkedHashSet<>();
        if (substanceIds != null)
            for (String id : substanceIds)
            {
                List<Reaction> list = BY_SUBSTANCE.get(id);
                if (list != null) candidates.addAll(list);
            }
        candidates.addAll(NO_INPUTS);
        List<Reaction> result = new ArrayList<>(candidates);
        result.sort(Comparator.comparingInt(r -> ORDER.getOrDefault(r.id(), Integer.MAX_VALUE)));
        return result;
    }

    /** Reactions that produce the substance. */
    public static List<Reaction> reactionsProducing(String substanceId)
    {
        List<Reaction> result = new ArrayList<>();
        for (Reaction reaction : PRIORITY)
            if (produces(reaction, substanceId)) result.add(reaction);
        return result;
    }

    /** Reactions that consume the substance (inputs or catalysts). */
    public static List<Reaction> reactionsConsuming(String substanceId)
    {
        List<Reaction> result = new ArrayList<>();
        for (Reaction reaction : PRIORITY)
            if (consumes(reaction, substanceId)) result.add(reaction);
        return result;
    }

    private static boolean produces(Reaction reaction, String id)
    {
        for (Reaction.Amount output : reaction.outputs())
            if (output.id().equals(id)) return true;
        return false;
    }

    private static boolean consumes(Reaction reaction, String id)
    {
        for (Reaction.Amount input : reaction.inputs())
            if (input.id().equals(id)) return true;
        for (Reaction.Catalyst catalyst : reaction.catalystSpecs())
            if (catalyst.id().equals(id)) return true;
        return false;
    }

    public static Optional<Reaction> get(String id)
    {
        return Optional.ofNullable(REACTIONS.get(id));
    }

    public static Collection<Reaction> all()
    {
        // a read-only view of the backing list: copying the whole table on every
        // caller (the engine's candidate scan) was measurable garbage
        return java.util.Collections.unmodifiableList(PRIORITY);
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
                Reaction reaction = parse(el.getAsJsonObject());
                if (reaction == null) continue;
                register(reaction);
                n++;
            }
            ChemicalMod.LOGGER.info("Loaded {} reactions from {}", n, path);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad reaction file {}", path, e);
        }
    }

    /**
     * Parses one reaction entry.
     *
     * @return the reaction, or {@code null} when a required field is missing or
     *         a stoichiometric entry does not declare {@code solver = "ode"}
     *         (logged): the legacy one-shot path was removed, so such an entry
     *         must not be published
     */
    public static Reaction parse(JsonObject o)
    {
        String id = o.get("id").getAsString();
        String nameEn = o.has("name_en") ? o.get("name_en").getAsString() : id;
        String nameZh = o.has("name_zh") ? o.get("name_zh").getAsString() : nameEn;
        String op = o.has("op") ? o.get("op").getAsString() : "none";
        List<Reaction.Amount> inputs = o.has("inputs") ? parseAmounts(o.getAsJsonArray("inputs"), true) : List.of();
        List<Reaction.Amount> catalysts = o.has("catalysts") ? parseAmounts(o.getAsJsonArray("catalysts"), true) : List.of();
        List<Reaction.Catalyst> catalystSpecs = o.has("catalysts")
                ? parseCatalysts(o.getAsJsonArray("catalysts")) : List.of();
        List<String> flags = new ArrayList<>();
        if (o.has("vessel_flags")) o.getAsJsonArray("vessel_flags").forEach(f -> flags.add(f.getAsString()));
        double minTemp = o.has("min_temperature") ? o.get("min_temperature").getAsDouble() : 20.0;
        double maxTemp = o.has("max_temperature") ? o.get("max_temperature").getAsDouble() : Double.MAX_VALUE;
        boolean heat = o.has("requires_heat") && o.get("requires_heat").getAsBoolean();
        boolean stir = o.has("requires_stir") && o.get("requires_stir").getAsBoolean();
        boolean sealed = o.has("requires_sealed") && o.get("requires_sealed").getAsBoolean();
        int duration = o.has("duration_ticks") ? o.get("duration_ticks").getAsInt() : 100;
        double enthalpyKj = o.has("enthalpy_kj_per_mol") ? o.get("enthalpy_kj_per_mol").getAsDouble() : 0.0;

        Reaction.Kinetics kinetics = null;
        if (o.has("kinetics"))
            kinetics = parseKinetics(o.getAsJsonObject("kinetics"), id, op);

        // P2: no legacy single-shot chemistry. An op == none entry without ODE
        // kinetics (or with an explicit non-ode solver) is rejected instead of
        // being silently registered with unreachable data.
        if (!"none".equalsIgnoreCase(op) && kinetics == null) kinetics = null;
        if ("none".equalsIgnoreCase(op) && kinetics == null)
        {
            ChemicalMod.LOGGER.error("Rejecting reaction {}: op=none requires kinetics.solver=ode", id);
            return null;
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
        List<Reaction.Amount> outputs = o.has("outputs") ? parseAmounts(o.getAsJsonArray("outputs"), false) : List.of();
        // P3 conservation gate: mass, element and charge balance must hold before
        // a reaction is published. Unit operations and the two pure-consumption
        // pseudo reactions are exempt (they are not stoichiometric chemistry).
        if ("none".equalsIgnoreCase(op) && !outputs.isEmpty()
                && !"evaporate_water".equals(id) && !"dry_contents".equals(id))
        {
            var reactants = new java.util.ArrayList<com.chemical.chemistry.DataSpeciesCatalog.Amount>();
            for (Reaction.Amount a : inputs) reactants.add(new com.chemical.chemistry.DataSpeciesCatalog.Amount(a.id(), a.grams()));
            var products = new java.util.ArrayList<com.chemical.chemistry.DataSpeciesCatalog.Amount>();
            for (Reaction.Amount a : outputs) products.add(new com.chemical.chemistry.DataSpeciesCatalog.Amount(a.id(), a.grams()));
            var report = com.chemical.chemistry.DataSpeciesCatalog.fromRegistered().checkReaction(reactants, products);
            if (!report.conserved())
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: conservation violation {}", id, report);
                return null;
            }
        }
        int priority = o.has("priority") ? o.get("priority").getAsInt() : 0;
        return new Reaction(id, nameEn, nameZh, op, inputs, catalysts, flags, minTemp, maxTemp,
                heat, stir, sealed, duration, enthalpyKj, kinetics, conditions, outputs,
                priority, catalystSpecs);
    }

    /**
     * Parses the {@code kinetics} block. Only {@code solver = "ode"} is accepted;
     * a missing solver (the old data packs kept it implicit) is treated as
     * legacy and rejected, matching the P2 removal of the one-shot engine.
     */
    private static Reaction.Kinetics parseKinetics(JsonObject k, String reactionId, String op)
    {
        String solver = k.has("solver") ? k.get("solver").getAsString() : "";
        if (!"ode".equalsIgnoreCase(solver))
        {
            ChemicalMod.LOGGER.error(
                    "Rejecting reaction {}: kinetics.solver must be 'ode' (got '{}')",
                    reactionId, solver);
            return null;
        }
        Map<String, Integer> orders = new java.util.LinkedHashMap<>();
        if (k.has("orders") && k.get("orders").isJsonObject())
            for (var entry : k.getAsJsonObject("orders").entrySet())
                orders.put(entry.getKey(), Math.max(0, Math.min(8, entry.getValue().getAsInt())));
        // docs name the field "keq"; older data used "equilibrium_constant"
        double keq = k.has("keq") ? k.get("keq").getAsDouble()
                : k.has("equilibrium_constant") ? k.get("equilibrium_constant").getAsDouble()
                : 1.0;
        if (!Double.isFinite(keq) || keq <= 0) keq = 1.0;
        // clamp the Arrhenius pair: a data pack writing Ea in J (or a huge k0)
        // would otherwise produce an infinite pre-exponential factor
        double k0 = k.has("rate_constant_per_s") ? k.get("rate_constant_per_s").getAsDouble() : 0.0;
        if (!Double.isFinite(k0) || k0 <= 0)
        {
            ChemicalMod.LOGGER.error("Rejecting reaction {}: kinetics.rate_constant_per_s must be > 0", reactionId);
            return null;
        }
        k0 = Math.min(k0, 1.0e6);
        double eaKj = k.has("activation_energy_kj_per_mol")
                ? k.get("activation_energy_kj_per_mol").getAsDouble() : 0.0;
        if (!Double.isFinite(eaKj) || eaKj < 0) eaKj = 0.0;
        eaKj = Math.min(eaKj, 500.0);
        return new Reaction.Kinetics(k0, eaKj,
                k.has("reversible") && k.get("reversible").getAsBoolean(),
                keq, orders, Reaction.Solver.ODE);
    }

    /**
     * Parses {@code catalysts} entries together with their optional deactivation
     * kinetics. Mirrors {@link #parseAmounts} filtering (id + positive grams) so
     * the Amount list and the spec list stay aligned.
     */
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
            // first-order deactivation anchored at 298.15 K: k0 in 1/s, Ea in
            // kJ/mol; clamped so a data pack writing Ea in J cannot poison the
            // Arrhenius factor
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
            if (!Double.isFinite(grams) || grams <= 0)
            {
                ChemicalMod.LOGGER.warn("Ignoring amount with invalid grams for {}: {}", o.get("id"), grams);
                continue;
            }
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
            out.add(new Reaction.Amount(o.get("id").getAsString(), grams,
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
