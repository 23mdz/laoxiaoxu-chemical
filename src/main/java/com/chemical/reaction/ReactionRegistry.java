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
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Data-driven reaction registry. Built-ins: data/chemical/reactions/*.json
 * (replaceable via data packs), user additions: config/chemical/reactions/.
 *
 * <p>V1.6b: the {@code templates/} directory under a reactions root is the
 * reaction-family catalog owned by {@code ReactionTemplateRegistry}, not a
 * reaction document directory. The scan skips it (and template-shaped
 * documents) instead of logging {@code Bad reaction file} for every family.</p>
 *
 * <p>After P2 every stoichiometric reaction must declare
 * {@code kinetics.solver = "ode"}. Entries without it are rejected (and logged)
 * instead of silently falling back to the removed legacy one-shot path; unit
 * operations ({@code op != none}) do not need kinetics.</p>
 */
public final class ReactionRegistry
{
    /** Directory name of the reaction-family template catalog (V1.6b). */
    static final String TEMPLATE_DIRECTORY = "templates";
    /** V15 template condition gate document; owned by TemplateConditions, never a reaction file. */
    static final String TEMPLATE_CONDITIONS_FILE = "template_conditions.json";

    private static final Map<String, Reaction> REACTIONS = new HashMap<>();
    /** Deterministic priority: more specific (more inputs/catalysts) first, then hotter. */
    private static final List<Reaction> PRIORITY = new ArrayList<>();
    /** Every chemistry reaction is indexed by each substance it consumes. */
    private static final Map<String, List<Reaction>> BY_SUBSTANCE = new HashMap<>();
    /** Reactions that need no specific substance (the unit-operation reactions). */
    private static final List<Reaction> NO_INPUTS = new ArrayList<>();
    /** id -> position in {@link #PRIORITY}, so candidates can be restored in priority order. */
    private static final Map<String, Integer> ORDER = new HashMap<>();
    /**
     * P3b-3: the two pure-consumption pseudo reactions. They are platform
     * container mechanics, not authored official chemistry, so the internal
     * official-reaction active filter never hides them.
     */
    private static final Set<String> PLATFORM_PSEUDO_IDS = Set.of("dry_contents", "evaporate_water");
    /**
     * P3b-3/P3b-5a active-view exclusion: non-null hides matching ids from the
     * active view only. Installed from the administrative control plane
     * ({@code disabled_packs: ["chemical_official"]}) through
     * {@code ReactionActiveFilter}, or by the internal test seam; never read
     * from a command or network message. Null by default.
     */
    private static volatile Predicate<String> activeExclusionForTests;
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

    /**
     * Installs (or clears, with {@code null}) the active-view exclusion
     * predicate. The predicate receives a reaction id and returns true when
     * that id must be hidden from lookups, listings, candidate queries and
     * producer/consumer queries. The raw table, priority index and
     * {@link #snapshot()} stay complete, so content-pack rollback and old NBT
     * keep seeing the original definitions. Platform operation reactions
     * ({@code op != none}) and the two pseudo reactions are never hidden.
     * Default (null) keeps every reaction active.
     */
    public static synchronized void setActiveExclusionForTests(Predicate<String> exclusion)
    {
        activeExclusionForTests = exclusion;
    }

    /** True when an active-view exclusion is installed (control plane or test seam). */
    public static boolean hasActiveExclusionForTests()
    {
        return activeExclusionForTests != null;
    }

    /**
     * Raw-table membership that ignores the internal active-view filter. Used
     * by ownership resolution ({@code ContentOwnership.activePackOwner}) so
     * asking "which provider owns this id" never re-enters the filter predicate
     * and ownership stays unchanged while the filter is installed. Gameplay
     * queries must use {@link #get(String)} / {@link #all()}.
     */
    public static synchronized boolean isRegistered(String id)
    {
        return id != null && REACTIONS.containsKey(id);
    }

    /** True for the seven unit operations and the two platform pseudo reactions. */
    public static boolean isPlatformOperationOrPseudo(Reaction reaction)
    {
        if (reaction == null) return false;
        return reaction.isOperation() || PLATFORM_PSEUDO_IDS.contains(reaction.id());
    }

    /** Id form of {@link #isPlatformOperationOrPseudo(Reaction)}. */
    public static boolean isPlatformOperationOrPseudo(String id)
    {
        return id != null && isPlatformOperationOrPseudo(REACTIONS.get(id));
    }

    private static boolean excludedFromActiveForTests(String id)
    {
        Predicate<String> exclusion = activeExclusionForTests;
        if (exclusion == null || id == null || !exclusion.test(id)) return false;
        Reaction reaction = REACTIONS.get(id);
        return reaction == null || !isPlatformOperationOrPseudo(reaction);
    }

    private static void rebuildPriority()
    {
        PRIORITY.clear();
        PRIORITY.addAll(REACTIONS.values());
        PRIORITY.sort(Comparator
                .comparingInt(Reaction::priority).reversed()
                .thenComparing(Comparator.comparingInt((Reaction r) -> complexity(r)).reversed())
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
            // P3.6-2: channel inputs/catalysts are candidate keys too, otherwise a
            // reaction whose only stoichiometry lives in its channels would never
            // be reached when a channel reactant is present
            addConsumed(consumed, reaction.inputs(), reaction.catalystSpecs());
            for (Reaction.Channel channel : reaction.channels())
                addConsumed(consumed, channel.inputs(), channel.catalysts());
            if (consumed.isEmpty()) noInputs.add(reaction);
            // A reversible reaction can be driven from its product side, so its
            // outputs are candidate keys too (otherwise pouring only the ester +
            // water into a vessel would never reach the esterification entry and
            // the reverse elementary step could never start). NO_INPUTS above
            // stays based on true inputs only.
            Set<String> indexed = consumed;
            if (hasReversibleSide(reaction))
            {
                indexed = new LinkedHashSet<>(consumed);
                addProduced(indexed, reaction.outputs());
                for (Reaction.Channel channel : reaction.channels())
                    if (channel.reversible()) addProduced(indexed, channel.outputs());
            }
            for (String id : indexed)
                bySubstance.computeIfAbsent(id, key -> new ArrayList<>()).add(reaction);
        }
        BY_SUBSTANCE.clear();
        BY_SUBSTANCE.putAll(bySubstance);
        NO_INPUTS.clear();
        NO_INPUTS.addAll(noInputs);
    }

    /** Ordering hint: number of declared reactants (top level + channels). */
    private static int complexity(Reaction reaction)
    {
        int size = reaction.inputs().size() + reaction.catalysts().size();
        for (Reaction.Channel channel : reaction.channels())
            size += channel.inputs().size() + channel.catalysts().size();
        return size;
    }

    private static void addConsumed(Set<String> ids, List<Reaction.Amount> inputs,
                                    List<Reaction.Catalyst> catalysts)
    {
        for (Reaction.Amount input : inputs) ids.add(input.id());
        for (Reaction.Catalyst catalyst : catalysts) ids.add(catalyst.id());
    }

    private static void addProduced(Set<String> ids, List<Reaction.Amount> outputs)
    {
        for (Reaction.Amount output : outputs) ids.add(output.id());
    }

    private static boolean hasReversibleSide(Reaction reaction)
    {
        if (reaction.kinetics() != null && reaction.kinetics().reversible()
                && !reaction.outputs().isEmpty()) return true;
        for (Reaction.Channel channel : reaction.channels())
            if (channel.reversible() && !channel.outputs().isEmpty()) return true;
        return false;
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
        if (activeExclusionForTests != null)
            result.removeIf(reaction -> excludedFromActiveForTests(reaction.id()));
        result.sort(Comparator.comparingInt(r -> ORDER.getOrDefault(r.id(), Integer.MAX_VALUE)));
        return result;
    }

    /** Reactions that produce the substance. */
    public static List<Reaction> reactionsProducing(String substanceId)
    {
        List<Reaction> result = new ArrayList<>();
        for (Reaction reaction : PRIORITY)
            if (!excludedFromActiveForTests(reaction.id()) && produces(reaction, substanceId))
                result.add(reaction);
        return result;
    }

    /** Reactions that consume the substance (inputs or catalysts). */
    public static List<Reaction> reactionsConsuming(String substanceId)
    {
        List<Reaction> result = new ArrayList<>();
        for (Reaction reaction : PRIORITY)
            if (!excludedFromActiveForTests(reaction.id()) && consumes(reaction, substanceId))
                result.add(reaction);
        return result;
    }

    private static boolean produces(Reaction reaction, String id)
    {
        for (Reaction.Amount output : reaction.outputs())
            if (output.id().equals(id)) return true;
        for (Reaction.Channel channel : reaction.channels())
            for (Reaction.Amount output : channel.outputs())
                if (output.id().equals(id)) return true;
        return false;
    }

    private static boolean consumes(Reaction reaction, String id)
    {
        for (Reaction.Amount input : reaction.inputs())
            if (input.id().equals(id)) return true;
        for (Reaction.Catalyst catalyst : reaction.catalystSpecs())
            if (catalyst.id().equals(id)) return true;
        for (Reaction.Channel channel : reaction.channels())
        {
            for (Reaction.Amount input : channel.inputs())
                if (input.id().equals(id)) return true;
            for (Reaction.Catalyst catalyst : channel.catalysts())
                if (catalyst.id().equals(id)) return true;
        }
        return false;
    }

    public static Optional<Reaction> get(String id)
    {
        if (excludedFromActiveForTests(id)) return Optional.empty();
        return Optional.ofNullable(REACTIONS.get(id));
    }

    public static Collection<Reaction> all()
    {
        if (activeExclusionForTests != null)
        {
            List<Reaction> active = new ArrayList<>(PRIORITY.size());
            for (Reaction reaction : PRIORITY)
                if (!excludedFromActiveForTests(reaction.id())) active.add(reaction);
            return java.util.Collections.unmodifiableList(active);
        }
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
            if (dir != null && Files.isDirectory(dir)) loadDirectory(dir);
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
        loadDirectory(dir);
    }

    /**
     * Loads every reaction document under {@code dir}, skipping the template
     * catalog directory (V1.6b).
     *
     * @return the number of reactions registered
     */
    static int loadDirectory(Path dir)
    {
        int loaded = 0;
        try
        {
            for (Path file : reactionFiles(dir)) loaded += loadFile(file);
        }
        catch (IOException e)
        {
            ChemicalMod.LOGGER.error("Failed to load reactions from {}", dir, e);
        }
        return loaded;
    }

    /**
     * Reaction documents under {@code dir}: JSON files outside any
     * {@code templates/} directory segment (V1.6b) and outside the V15
     * {@code template_conditions.json} condition gate.
     */
    static List<Path> reactionFiles(Path dir) throws IOException
    {
        try (Stream<Path> files = Files.walk(dir))
        {
            return files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .filter(path -> !isTemplateCatalogPath(dir, path))
                    .filter(path -> !TEMPLATE_CONDITIONS_FILE.equals(path.getFileName().toString()))
                    .sorted()
                    .toList();
        }
    }

    private static boolean isTemplateCatalogPath(Path root, Path file)
    {
        Path relative = root.relativize(file);
        // the last segment is the file name; only parent directories can opt out
        for (int i = 0; i < relative.getNameCount() - 1; i++)
            if (TEMPLATE_DIRECTORY.equals(relative.getName(i).toString())) return true;
        return false;
    }

    private static int loadFile(Path path)
    {
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(path));
            JsonArray arr = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("reactions");
            if (arr == null)
            {
                if (isTemplateDocument(root))
                {
                    // V1.6b: a reaction-family template document is owned by
                    // ReactionTemplateRegistry, never a bad reaction file
                    ChemicalMod.LOGGER.debug("Skipping reaction template document {}", path);
                    return 0;
                }
                ChemicalMod.LOGGER.error("Bad reaction file {}: missing 'reactions' array. {}",
                        path, com.chemical.chemistry.DataErrorNotice.REPORT_HINT);
                return 0;
            }
            int n = 0;
            for (JsonElement el : arr)
            {
                Reaction reaction = parse(el.getAsJsonObject());
                if (reaction == null) continue;
                register(reaction);
                n++;
            }
            ChemicalMod.LOGGER.info("Loaded {} reactions from {}", n, path);
            return n;
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad reaction file {}. {}",
                    path, com.chemical.chemistry.DataErrorNotice.REPORT_HINT, e);
            return 0;
        }
    }

    /**
     * True for a reaction-family template document: a single template object or
     * a {@code {"schema":1,"templates":[...]}} bundle, both without a
     * {@code reactions} array (V1.6b).
     */
    private static boolean isTemplateDocument(JsonElement root)
    {
        if (!root.isJsonObject()) return false;
        JsonObject object = root.getAsJsonObject();
        return !object.has("reactions")
                && (object.has("templates")
                        || (object.has("family") && object.has("reactants")));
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

        // P3.6-2: optional reaction channels. Each channel is parsed and
        // validated on its own (stoichiometry + element/mass/charge balance) and
        // replaces the top-level kinetic step; a reaction without channels keeps
        // the legacy single-channel behaviour below.
        List<Reaction.Channel> channels = List.of();
        if (o.has("channels") && !o.get("channels").isJsonNull())
        {
            JsonElement channelsElement = o.get("channels");
            if (!channelsElement.isJsonArray())
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: channels must be an array", id);
                return null;
            }
            try
            {
                channels = parseChannels(channelsElement.getAsJsonArray(), id, op);
            }
            catch (RuntimeException e)
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: bad channel data ({})", id, e.getMessage());
                return null;
            }
            if (channels == null) return null;
        }

        if (!channels.isEmpty())
        {
            if (!"none".equalsIgnoreCase(op))
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: channels are only valid for op=none", id);
                return null;
            }
            // The channels are the only kinetic steps: a default top-level step
            // would run next to them and silently double the stoichiometry.
            if (o.has("kinetics") || !inputs.isEmpty() || !outputs.isEmpty()
                    || !catalysts.isEmpty() || !catalystSpecs.isEmpty())
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: channels replace "
                        + "top-level inputs/outputs/catalysts/kinetics", id);
                return null;
            }
        }
        else
        {
            // P2: no legacy single-shot chemistry. An op == none entry without ODE
            // kinetics (or with an explicit non-ode solver) is rejected instead of
            // being silently registered with unreachable data.
            if (!"none".equalsIgnoreCase(op) && kinetics == null) kinetics = null;
            if ("none".equalsIgnoreCase(op) && kinetics == null)
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: op=none requires kinetics.solver=ode", id);
                return null;
            }
            // P3 conservation gate: mass, element and charge balance must hold before
            // a reaction is published. Unit operations and the two pure-consumption
            // pseudo reactions are exempt (they are not stoichiometric chemistry).
            if ("none".equalsIgnoreCase(op) && !outputs.isEmpty()
                    && !"evaporate_water".equals(id) && !"dry_contents".equals(id))
            {
                if (!conserved(inputs, outputs))
                {
                    ChemicalMod.LOGGER.error("Rejecting reaction {}: conservation violation", id);
                    return null;
                }
            }
        }
        int priority = o.has("priority") ? o.get("priority").getAsInt() : 0;
        return new Reaction(id, nameEn, nameZh, op, inputs, catalysts, flags, minTemp, maxTemp,
                heat, stir, sealed, duration, enthalpyKj, kinetics, conditions, outputs,
                priority, catalystSpecs, channels);
    }

    /**
     * Parses the {@code channels} array. A channel declares its own id, names,
     * inputs, outputs, catalysts, {@code kinetics} (mandatory, {@code solver =
     * "ode"}) and optional {@code conditions}. Every channel must be a valid
     * stoichiometric step: at least one input, unit-resolvable substances with
     * positive amounts, and an element/mass/charge-conserving output side
     * (reusing the same gate as top-level reactions).
     *
     * @return the channels, or {@code null} (logged) when any channel is invalid
     */
    private static List<Reaction.Channel> parseChannels(JsonArray arr, String reactionId, String op)
    {
        List<Reaction.Channel> out = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        int index = 0;
        for (JsonElement el : arr)
        {
            index++;
            if (!el.isJsonObject())
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: channel #{} is not an object",
                        reactionId, index);
                return null;
            }
            JsonObject o = el.getAsJsonObject();
            String channelId = o.has("id") ? o.get("id").getAsString() : "channel_" + index;
            if (channelId.isBlank() || !seenIds.add(channelId))
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: duplicate/blank channel id '{}'",
                        reactionId, channelId);
                return null;
            }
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
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: channel {} has no inputs",
                        reactionId, channelId);
                return null;
            }
            if (!o.has("kinetics"))
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: channel {} requires kinetics.solver=ode",
                        reactionId, channelId);
                return null;
            }
            Reaction.Kinetics kinetics = parseKinetics(o.getAsJsonObject("kinetics"), where, op);
            if (kinetics == null) return null;
            double enthalpyKj = o.has("enthalpy_kj_per_mol")
                    ? o.get("enthalpy_kj_per_mol").getAsDouble() : 0.0;
            Reaction.ChannelConditions conditions = Reaction.ChannelConditions.ANY;
            if (o.has("conditions"))
            {
                if (!o.get("conditions").isJsonObject()) throw new IllegalArgumentException(
                        "channel " + channelId + ": conditions must be an object");
                conditions = parseChannelConditions(o.getAsJsonObject("conditions"), where);
            }
            if (!outputs.isEmpty() && !conserved(inputs, outputs))
            {
                ChemicalMod.LOGGER.error("Rejecting reaction {}: channel {} fails "
                        + "element/mass conservation", reactionId, channelId);
                return null;
            }
            out.add(new Reaction.Channel(channelId, nameEn, nameZh, inputs, outputs,
                    catalysts, kinetics, enthalpyKj, conditions));
        }
        if (out.isEmpty())
        {
            // "channels": [] is not a channel declaration: the reaction falls
            // back to the legacy single-channel gate instead.
            return List.of();
        }
        return List.copyOf(out);
    }

    /**
     * Parses the optional {@code conditions} block of one channel.
     *
     * <pre>
     * "conditions": {
     *   "solvents": ["water"], "ph_range": [2, 7],
     *   "functional_groups": ["aromatic"], "temperature_c": [20, 90],
     *   "min_catalyst_activity": 0.25, "poison_ids": ["sulfur"],
     *   "regeneration_ids": ["hydrogen"], "phase": "liquid"
     * }
     * </pre>
     *
     * @throws IllegalArgumentException on a malformed window (rejected by the caller)
     */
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
                        o.get("phase").getAsString().trim().toUpperCase(java.util.Locale.ROOT));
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
            throw new IllegalArgumentException(where + ": min_catalyst_activity must be within 0..1");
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
                throw new IllegalArgumentException(where + ": " + field + " must not contain blanks");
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
            throw new IllegalArgumentException(where + ": " + field + " needs one or two numbers");
        double first = array.get(0).getAsDouble();
        double second = array.size() > 1 ? array.get(1).getAsDouble() : first;
        return new double[]{first, second};
    }

    /** Mass/element/charge conservation gate shared by top-level reactions and channels. */
    private static boolean conserved(List<Reaction.Amount> inputs, List<Reaction.Amount> outputs)
    {
        var reactants = new java.util.ArrayList<com.chemical.chemistry.DataSpeciesCatalog.Amount>();
        for (Reaction.Amount a : inputs)
            reactants.add(new com.chemical.chemistry.DataSpeciesCatalog.Amount(a.id(), a.grams()));
        var products = new java.util.ArrayList<com.chemical.chemistry.DataSpeciesCatalog.Amount>();
        for (Reaction.Amount a : outputs)
            products.add(new com.chemical.chemistry.DataSpeciesCatalog.Amount(a.id(), a.grams()));
        var report = com.chemical.chemistry.DataSpeciesCatalog.fromRegistered()
                .checkReaction(reactants, products);
        if (!report.conserved()) ChemicalMod.LOGGER.error("Conservation violation: {}", report);
        return report.conserved();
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

    /**
     * Immutable snapshot of the reaction table plus its load flag, used by the
     * content-pack transaction rollback (ADR-001 D4/P1b). Derived indexes are
     * rebuilt by {@link #restore(Snapshot)}.
     */
    public record Snapshot(Map<String, Reaction> reactions, boolean builtinLoaded)
    {
        public Snapshot
        {
            reactions = Map.copyOf(reactions);
        }
    }

    /** Captures the current reaction table. */
    public static synchronized Snapshot snapshot()
    {
        return new Snapshot(REACTIONS, builtinLoaded);
    }

    /** Restores a snapshot taken by {@link #snapshot()}, rebuilding every index. */
    public static synchronized void restore(Snapshot snapshot)
    {
        if (snapshot == null) return;
        REACTIONS.clear();
        REACTIONS.putAll(snapshot.reactions());
        builtinLoaded = snapshot.builtinLoaded();
        rebuildPriority();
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
