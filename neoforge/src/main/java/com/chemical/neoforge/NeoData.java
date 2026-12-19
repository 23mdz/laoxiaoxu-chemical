package com.chemical.neoforge;

import com.chemical.core.thermo.impl.ThermoDataLoader;
import com.chemical.core.thermo.impl.ThermoProperties;
import com.chemical.reaction.Reaction;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.Resource;

import java.io.Reader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * V20 P3 data tables: the migrated 1.20.1 tables (208 substances, 147
 * reactions, 60 elements, 8 minerals) plus the 18-product relation table. The
 * JSON is read from the server's resource manager; parsing lives in the
 * pure-Java {@link NeoReactionData} / {@link NeoProductUse} so the same mapping
 * is covered by JUnit without a Minecraft runtime.
 */
public final class NeoData
{
    private static volatile Map<String, NeoReactionData.Substance> substances = Map.of();
    private static volatile List<NeoReactionData.Reaction> reactions = List.of();
    private static volatile List<NeoProductUse> productUses = List.of();
    private static volatile Map<String, NeoProductUse> productUseById = Map.of();
    private static volatile int elementCount;
    private static volatile int mineralCount;
    private static volatile long loadCount;
    private static volatile boolean reactorEngineReady;
    private static volatile List<Reaction> portedReactions = List.of();
    private static volatile NeoSubstanceTable portedSubstances = NeoSubstanceTable.empty();
    private static volatile Map<String, Map<String, Map<String, Double>>> networkFeeds = Map.of();
    private static volatile Map<String, String> primaryFeedKeys = Map.of();
    private static volatile Map<String, String> networkSummaries = Map.of();
    private static volatile List<String> networkIds = List.of();
    private static volatile int portedKineticSteps;
    private static volatile int portedChannels;
    private static volatile List<String> portedRejected = List.of();
    private static volatile List<String> conservationLines = List.of();
    private static volatile List<String> eligibilityLines = List.of();
    private static volatile NeoConservationGate.Audit conservationAudit =
            new NeoConservationGate.Audit(0, 0, 0, 0, 0, List.of());
    private static volatile NeoThermo thermo = NeoThermo.empty();
    private static volatile boolean thermoReady;
    private static volatile Map<String, NeoRealBundle.ElementRow> realElements = Map.of();
    private static volatile Map<String, NeoRealBundle.MineralRow> realMinerals = Map.of();
    private static volatile Map<String, NeoRealBundle.RecipeRow> realRecipes = Map.of();
    private static volatile boolean realBundleParity;
    private static volatile List<String> realBundleLines = List.of();
    private static volatile int loadedChemicalRecipes;
    private static volatile int loadedChemicalAdvancements;
    private static volatile int loadedAllRecipes;

    private NeoData()
    {
    }

    public static Map<String, NeoReactionData.Substance> substances()
    {
        return substances;
    }

    public static List<NeoReactionData.Reaction> reactions()
    {
        return reactions;
    }

    public static List<NeoProductUse> productUses()
    {
        return productUses;
    }

    /** One substance from the migrated table, or {@code null}. */
    public static NeoReactionData.Substance substance(String id)
    {
        return substances.get(id);
    }

    /** One product-use row, or {@code null}. */
    public static NeoProductUse productUse(String id)
    {
        return productUseById.get(id);
    }

    public static long loadCount()
    {
        return loadCount;
    }

    public static boolean reactorEngineReady()
    {
        return reactorEngineReady;
    }

    /** Ported 1.20.1 reaction records (147 rows, channels included). */
    public static List<Reaction> portedReactions()
    {
        return portedReactions;
    }

    /** Ported 1.20.1 substance table (208 rows with heat capacities). */
    public static NeoSubstanceTable substanceTable()
    {
        return portedSubstances;
    }

    /** Network names probed during the last data load. */
    public static List<String> networkIds()
    {
        return networkIds;
    }

    /** One-line summaries for {@code /chemical neo networks}. */
    public static List<String> networkLines()
    {
        List<String> lines = new java.util.ArrayList<>();
        for (String id : networkIds)
            lines.add(networkSummaries.getOrDefault(id, id + "(unavailable)"));
        return lines;
    }

    /** Per-step feed batches of a probed network (immutable). */
    public static Map<String, Map<String, Double>> networkFeeds(String networkId)
    {
        return networkFeeds.getOrDefault(networkId, Map.of());
    }

    /** Primary feed key of a probed network, or {@code null}. */
    public static String primaryFeedKey(String networkId)
    {
        return primaryFeedKeys.get(networkId);
    }

    public static int portedKineticSteps()
    {
        return portedKineticSteps;
    }

    public static int portedChannels()
    {
        return portedChannels;
    }

    public static List<String> portedRejected()
    {
        return portedRejected;
    }

    /** V20 P4b: conservation gate summary and every rejected step (command/log view). */
    public static List<String> conservationLines()
    {
        return conservationLines;
    }

    /** V20 P4b: {@code all} network compile-time eligibility summary and skipped steps. */
    public static List<String> eligibilityLines()
    {
        return eligibilityLines;
    }

    public static NeoConservationGate.Audit conservationAudit()
    {
        return conservationAudit;
    }

    /** V20 P4c: tier-1 thermo dataset and azeotrope/specific-heat tables. */
    public static NeoThermo thermo()
    {
        return thermo;
    }

    public static boolean thermoReady()
    {
        return thermoReady;
    }

    // ---- V20 P4e: real 1.20.1 data bundle ----

    /** True when the real substances/reactions directories matched the flat 208/147 tables. */
    public static boolean realBundleParity()
    {
        return realBundleParity;
    }

    /** Real {@code elements/*.json} rows keyed by symbol (60). */
    public static Map<String, NeoRealBundle.ElementRow> realElements()
    {
        return realElements;
    }

    public static NeoRealBundle.ElementRow realElement(String symbol)
    {
        return realElements.get(symbol);
    }

    /** Real {@code minerals/*.json} rows keyed by id (8). */
    public static Map<String, NeoRealBundle.MineralRow> realMinerals()
    {
        return realMinerals;
    }

    public static NeoRealBundle.MineralRow realMineral(String id)
    {
        return realMinerals.get(id);
    }

    /** Real 1.20.1 recipes keyed by file name (171), archived under {@code real/recipes}. */
    public static Map<String, NeoRealBundle.RecipeRow> realRecipes()
    {
        return realRecipes;
    }

    public static NeoRealBundle.RecipeRow realRecipe(String id)
    {
        return realRecipes.get(id);
    }

    /** V20 P4h1: chemical recipes actually loaded by the 1.21.1 recipe manager. */
    public static int loadedChemicalRecipes()
    {
        return loadedChemicalRecipes;
    }

    /** V20 P4h1: chemical advancements actually loaded by the advancement manager. */
    public static int loadedChemicalAdvancements()
    {
        return loadedChemicalAdvancements;
    }

    /** V20 P4h1: all recipes loaded by the server (vanilla + mods). */
    public static int loadedAllRecipes()
    {
        return loadedAllRecipes;
    }

    /** Real-bundle counts and active 1.21.1 resource counts, also shown by {@code /chemical neo bundle}. */
    public static List<String> realBundleLines()
    {
        return realBundleLines;
    }

    /** One-line thermo counts for {@code /chemical neo thermo}. */
    public static List<String> thermoLines()
    {
        return thermo.summaryLines();
    }

    /** Read-only VLE report behind {@code /chemical neo vle}. */
    public static NeoThermo.Report vleReport(String substance, double temperatureK)
    {
        return thermo.vleReport(substance, temperatureK);
    }

    /** Read-only binary VLE report behind {@code /chemical neo vle ... <other>}. */
    public static NeoThermo.Report binaryVleReport(String first, String second, double temperatureK)
    {
        return thermo.binaryVleReport(first, second, temperatureK);
    }

    /** Builds a fresh stateful reactor engine (one per block entity). */
    public static NeoReactorEngine newReactorEngine()
    {
        return newReactorEngine(NeoReactorEngine.NETWORK_ESTERIFICATION);
    }

    /** Builds a fresh stateful reactor engine for the named network. */
    public static NeoReactorEngine newReactorEngine(String networkId)
    {
        try
        {
            NeoReactorEngine engine =
                    buildEngine(networkId, reactions, substances, portedReactions, portedSubstances);
            if (engine != null && !thermo.isEmpty())
                engine.setHeatCapacitySource(thermo::cpJPerMolK);
            return engine;
        }
        catch (RuntimeException e)
        {
            ChemicalNeo.LOGGER.error("Chemical Neo reactor engine {} failed: {}", networkId, e.toString());
            return null;
        }
    }

    private static NeoReactorEngine buildEngine(String networkId,
                                                List<NeoReactionData.Reaction> legacyReactions,
                                                Map<String, NeoReactionData.Substance> legacySubstances,
                                                List<Reaction> ported,
                                                NeoSubstanceTable table)
    {
        return switch (networkId)
        {
            case NeoReactorEngine.NETWORK_ESTERIFICATION ->
                    NeoReactorEngine.create(legacyReactions, legacySubstances);
            case NeoReactorEngine.NETWORK_MULTI -> NeoReactorEngine.createMulti(networkId, ported,
                    NeoReactorEngine.MULTI_REACTION_IDS, table);
            case NeoReactorEngine.NETWORK_CHANNELS -> NeoReactorEngine.createMulti(networkId, ported,
                    List.of(NeoReactorEngine.CHANNEL_REACTION_ID), table);
            case NeoReactorEngine.NETWORK_ALL -> NeoReactorEngine.createAll(ported, table);
            default -> throw new IllegalArgumentException("unknown reactor network " + networkId);
        };
    }

    public static void load(MinecraftServer server)
    {
        Map<String, NeoReactionData.Substance> newSubstances = Map.of();
        List<NeoReactionData.Reaction> newReactions = List.of();
        List<NeoProductUse> newProductUses = List.of();
        List<Reaction> newPortedReactions = List.of();
        NeoSubstanceTable newPortedSubstances = NeoSubstanceTable.empty();
        int elements = 0;
        int minerals = 0;
        try
        {
            JsonObject substancesRoot = read(server, "neo/substances.json");
            JsonObject reactionsRoot = read(server, "neo/reactions.json");
            JsonObject elementsRoot = read(server, "neo/elements.json");
            JsonObject mineralsRoot = read(server, "neo/minerals.json");
            JsonObject usesRoot = read(server, "neo/product_relations.json");
            Map<String, NeoReactionData.Substance> flatSubstances = substancesRoot == null
                    ? Map.of() : NeoReactionData.parseSubstances(substancesRoot);
            List<NeoReactionData.Reaction> flatReactions = reactionsRoot == null
                    ? List.of() : NeoReactionData.parseReactions(reactionsRoot);
            NeoReactionLoader.LoadResult flatPorted = reactionsRoot == null
                    ? new NeoReactionLoader.LoadResult(List.of(), List.of())
                    : NeoReactionLoader.parseAll(reactionsRoot);
            NeoSubstanceTable flatSubstanceTable = substancesRoot == null
                    ? NeoSubstanceTable.empty() : NeoSubstanceTable.parse(substancesRoot);
            if (usesRoot != null) newProductUses = NeoProductUse.parseAll(usesRoot);
            elements = arraySize(elementsRoot, "elements");
            minerals = arraySize(mineralsRoot, "minerals");

            // V20 P4e: the real 1.20.1 directories (substances/*.json, reactions/*.json)
            // are the primary source. The flattened neo/*.json copies remain the fallback
            // and the parity reference: the id sets must stay at 208 substances / 147 reactions.
            NeoRealBundle.MergeResult realSubstancesMerge = null;
            NeoRealBundle.MergeResult realReactionsMerge = null;
            Map<String, NeoReactionData.Substance> realSubstances = Map.of();
            List<NeoReactionData.Reaction> realReactions = List.of();
            NeoReactionLoader.LoadResult realPorted = new NeoReactionLoader.LoadResult(List.of(), List.of());
            NeoSubstanceTable realSubstanceTable = NeoSubstanceTable.empty();
            boolean realParity = false;
            try
            {
                realSubstancesMerge = NeoRealBundle.mergeSubstances(readDir(server, "substances"));
                realReactionsMerge = NeoRealBundle.mergeReactions(readDir(server, "reactions"));
                realSubstances = NeoRealBundle.parseSubstances(realSubstancesMerge);
                realReactions = NeoRealBundle.parseReactions(realReactionsMerge);
                realPorted = NeoRealBundle.parsePortedReactions(realReactionsMerge);
                realSubstanceTable = NeoRealBundle.parseSubstanceTable(realSubstancesMerge);
                realParity = realSubstances.size() == 208 && realReactions.size() == 147
                        && flatSubstances.size() == 208 && flatReactions.size() == 147
                        && NeoRealBundle.sameIds(realSubstances.keySet(), flatSubstances.keySet())
                        && NeoRealBundle.sameIds(reactionIds(realReactions), reactionIds(flatReactions));
            }
            catch (RuntimeException | IOException e)
            {
                ChemicalNeo.LOGGER.error("Chemical Neo real data bundle unavailable: {}", e.toString());
            }
            NeoReactionLoader.LoadResult ported;
            if (realParity)
            {
                newSubstances = realSubstances;
                newReactions = realReactions;
                newPortedReactions = realPorted.reactions();
                newPortedSubstances = realSubstanceTable;
                ported = realPorted;
            }
            else
            {
                newSubstances = flatSubstances;
                newReactions = flatReactions;
                newPortedReactions = flatPorted.reactions();
                newPortedSubstances = flatSubstanceTable;
                ported = flatPorted;
                ChemicalNeo.LOGGER.error("Chemical Neo real data bundle does not match the flat 208/147 tables; "
                                + "using neo/*.json fallback (real substances={}, real reactions={})",
                        realSubstances.size(), realReactions.size());
            }

            NeoConservationGate.Audit audit =
                    NeoConservationGate.audit(newPortedReactions, newPortedSubstances);
            NeoConservationGate.Audit legacyAudit =
                    NeoConservationGate.audit1_20_1(newPortedReactions, newPortedSubstances);
            List<String> newConservationLines = new java.util.ArrayList<>();
            newConservationLines.add("conservation: " + audit.summary()
                    + " (1.20.1 tolerance=" + NeoConservationGate.DEFAULT_RELATIVE_TOLERANCE
                    + ", mass precision=" + NeoConservationGate.DEFAULT_MASS_PRECISION_GRAMS + " g; "
                    + "pure-1.20.1 rejected=" + legacyAudit.rejectedCount() + ")");
            for (NeoConservationGate.StepResult step : audit.rejectedSteps())
                newConservationLines.add("rejected " + step.stepId() + ": " + step.summary());

            Map<String, NeoProductUse> usesById = new LinkedHashMap<>();
            for (NeoProductUse use : newProductUses) usesById.put(use.id(), use);

            int kineticSteps = 0;
            int channels = 0;
            for (Reaction reaction : newPortedReactions)
            {
                if (reaction.kinetics() != null) kineticSteps++;
                kineticSteps += reaction.channels().size();
                channels += reaction.channels().size();
            }

            boolean ready = true;
            Map<String, Map<String, Map<String, Double>>> feedsById = new LinkedHashMap<>();
            Map<String, String> primaryKeys = new LinkedHashMap<>();
            Map<String, String> summaries = new LinkedHashMap<>();
            List<String> newEligibilityLines = new java.util.ArrayList<>();
            for (String networkId : NeoReactorEngine.NETWORK_IDS)
            {
                try
                {
                    NeoReactorEngine probe = buildEngine(networkId, newReactions, newSubstances,
                            newPortedReactions, newPortedSubstances);
                    Map<String, Map<String, Double>> networkFeedCopy = new LinkedHashMap<>();
                    for (var entry : probe.feeds().entrySet())
                        networkFeedCopy.put(entry.getKey(), Map.copyOf(entry.getValue()));
                    feedsById.put(networkId, networkFeedCopy);
                    String primary = probe.primaryFeedKey();
                    primaryKeys.put(networkId, primary == null ? "" : primary);
                    summaries.put(networkId, networkId + "(species="
                            + probe.network().speciesCount() + ", steps="
                            + probe.reactionSpecIds().size() + ", reactions="
                            + probe.reactionIds().size() + ", feeds="
                            + probe.feedKeys().size() + ")");
                    ChemicalNeo.LOGGER.info("Chemical Neo reactor network {}: species={}, steps={}, "
                                    + "reactions={}, feeds={}", networkId,
                            probe.network().speciesCount(), probe.reactionSpecIds().size(),
                            probe.reactionIds().size(), probe.feedKeys().size());
                    if (NeoReactorEngine.NETWORK_ALL.equals(networkId))
                    {
                        newEligibilityLines.add("all eligibility: compiled=" + probe.reactionIds().size()
                                + " skipped=" + probe.skippedReactions().size()
                                + " (conservation + eligibility at the 100 C reactor design point)");
                        for (String skip : probe.skippedReactions())
                            newEligibilityLines.add("skipped " + skip);
                        ChemicalNeo.LOGGER.info("Chemical Neo all network eligibility: compiled={}, skipped={}",
                                probe.reactionIds().size(), probe.skippedReactions().size());
                        for (String skip : probe.skippedReactions())
                            ChemicalNeo.LOGGER.info("Chemical Neo all network skip: {}", skip);
                    }
                    if (NeoReactorEngine.NETWORK_ESTERIFICATION.equals(networkId))
                        ChemicalNeo.LOGGER.info("Chemical Neo reactor engine: {} (species={}, reaction_steps={})",
                                probe.reactionId(), probe.network().speciesCount(),
                                probe.reactionSpecIds().size());
                }
                catch (RuntimeException e)
                {
                    ready = false;
                    ChemicalNeo.LOGGER.error("Chemical Neo reactor network {} unavailable: {}",
                            networkId, e.toString());
                }
            }

            NeoThermo newThermo = NeoThermo.empty();
            boolean newThermoReady = false;
            try
            {
                JsonObject thermoIndex = read(server, "properties/index.json");
                Map<String, Double> molarMasses = new HashMap<>();
                for (var substance : newPortedSubstances.substances().values())
                    molarMasses.put(substance.id(), substance.molarMass());
                ThermoProperties parsedProperties = thermoIndex == null
                        ? new ThermoProperties(List.of())
                        : ThermoDataLoader.load(thermoIndex,
                                name -> readUnchecked(server, "properties/" + name));
                JsonObject azeotropeRoot = read(server, "azeotropes/water.json");
                JsonObject specificHeatRoot = read(server, "thermo/builtin.json");
                newThermo = NeoThermo.load(parsedProperties, azeotropeRoot, specificHeatRoot, molarMasses);
                newThermoReady = !newThermo.isEmpty();
            }
            catch (RuntimeException | IOException e)
            {
                ChemicalNeo.LOGGER.error("Chemical Neo thermo data unavailable: {}", e.toString());
            }

            SecondaryBundle secondary = loadSecondaryBundle(server);

            substances = newSubstances;
            reactions = newReactions;
            productUses = newProductUses;
            productUseById = Map.copyOf(usesById);
            elementCount = elements;
            mineralCount = minerals;
            portedReactions = newPortedReactions;
            portedSubstances = newPortedSubstances;
            networkFeeds = Map.copyOf(feedsById);
            primaryFeedKeys = Map.copyOf(primaryKeys);
            networkSummaries = Map.copyOf(summaries);
            networkIds = List.copyOf(NeoReactorEngine.NETWORK_IDS);
            portedKineticSteps = kineticSteps;
            portedChannels = channels;
            portedRejected = ported.rejected();
            conservationLines = List.copyOf(newConservationLines);
            eligibilityLines = List.copyOf(newEligibilityLines);
            conservationAudit = audit;
            thermo = newThermo;
            thermoReady = newThermoReady;
            realElements = secondary.elements();
            realMinerals = secondary.minerals();
            realRecipes = secondary.recipes();
            realBundleParity = realParity;
            realBundleLines = secondary.lines();
            loadedChemicalRecipes = secondary.loadedChemicalRecipes();
            loadedAllRecipes = secondary.loadedAllRecipes();
            loadedChemicalAdvancements = secondary.loadedChemicalAdvancements();
            reactorEngineReady = ready;
            loadCount++;
            if (!ready)
                ChemicalNeo.LOGGER.error("Chemical Neo reactor engine unavailable: one or more networks failed");
            ChemicalNeo.LOGGER.info("Chemical Neo data: {} substance(s), {} reaction(s), {} element(s), {} mineral(s)",
                    substances.size(), reactions.size(), elementCount, mineralCount);
            ChemicalNeo.LOGGER.info("Chemical Neo product relations: {} product(s)", productUses.size());
            ChemicalNeo.LOGGER.info("Chemical Neo ported tables: {} substance(s) (1.20.1 Substance), "
                            + "{} reaction(s) (1.20.1 Reaction), {} kinetic step(s), {} channel(s), {} rejected",
                    newPortedSubstances.size(), newPortedReactions.size(), kineticSteps, channels,
                    ported.rejected().size());
            for (String reason : ported.rejected())
                ChemicalNeo.LOGGER.warn("Chemical Neo reaction row rejected: {}", reason);
            ChemicalNeo.LOGGER.info("Chemical Neo conservation gate: {}", audit.summary());
            for (NeoConservationGate.StepResult step : audit.rejectedSteps())
                ChemicalNeo.LOGGER.warn("Chemical Neo conservation rejection: {}: {}",
                        step.stepId(), step.summary());
            ChemicalNeo.LOGGER.info("Chemical Neo thermo: {} species, {} azeotrope(s), "
                            + "{} specific-heat row(s) ({} with molar mass), ready={}",
                    newThermo.propertyCount(), newThermo.azeotropes().size(),
                    newThermo.specificHeatRowCount(), newThermo.specificHeatJPerMolK().size(),
                    newThermoReady);
            for (String line : newThermo.summaryLines())
                ChemicalNeo.LOGGER.info("Chemical Neo {}", line);
            ChemicalNeo.LOGGER.info("Chemical Neo real bundle source: parity={} (substances {} from {} file(s), "
                            + "reactions {} from {} reaction file(s), {} template/non-reaction document(s) skipped); "
                            + "flat neo/*.json kept as fallback",
                    realParity, realSubstances.size(),
                    realSubstancesMerge == null ? 0 : realSubstancesMerge.documents(),
                    realReactions.size(),
                    realReactionsMerge == null ? 0 : realReactionsMerge.documents(),
                    realReactionsMerge == null ? 0 : realReactionsMerge.skippedDocuments());
            for (String line : secondary.lines())
                ChemicalNeo.LOGGER.info("Chemical Neo {}", line);
        }
        catch (RuntimeException | IOException e)
        {
            ChemicalNeo.LOGGER.error("Chemical Neo data load failed: {}", e.toString());
        }
    }

    private static int arraySize(JsonObject root, String key)
    {
        if (root == null) return 0;
        JsonArray array = root.getAsJsonArray(key);
        return array == null ? 0 : array.size();
    }

    /** Secondary real-bundle tables and counts loaded after the source tables. */
    private record SecondaryBundle(Map<String, NeoRealBundle.ElementRow> elements,
                                   Map<String, NeoRealBundle.MineralRow> minerals,
                                   Map<String, NeoRealBundle.RecipeRow> recipes,
                                   List<String> lines, int loadedChemicalRecipes,
                                   int loadedAllRecipes, int loadedChemicalAdvancements)
    {
    }

    private static SecondaryBundle loadSecondaryBundle(MinecraftServer server)
    {
        Map<String, NeoRealBundle.ElementRow> elementsOut = Map.of();
        Map<String, NeoRealBundle.MineralRow> mineralsOut = Map.of();
        Map<String, NeoRealBundle.RecipeRow> recipesOut = Map.of();
        List<String> lines = new java.util.ArrayList<>();
        int loadedChemRecipes = 0;
        int loadedAll = 0;
        int loadedChemAdvancements = 0;
        try
        {
            List<JsonElement> elementDocs = readDir(server, "elements");
            List<JsonElement> mineralDocs = readDir(server, "minerals");
            Map<String, JsonElement> recipeDocs = readNamedDir(server, "real/recipes");
            List<NeoRealBundle.ElementRow> elementRows = NeoRealBundle.parseElements(elementDocs);
            List<NeoRealBundle.MineralRow> mineralRows = NeoRealBundle.parseMinerals(mineralDocs);
            List<NeoRealBundle.RecipeRow> recipeRows = NeoRealBundle.parseRecipes(recipeDocs);

            Map<String, NeoRealBundle.ElementRow> elementMap = new LinkedHashMap<>();
            for (NeoRealBundle.ElementRow row : elementRows) elementMap.put(row.symbol(), row);
            Map<String, NeoRealBundle.MineralRow> mineralMap = new LinkedHashMap<>();
            for (NeoRealBundle.MineralRow row : mineralRows) mineralMap.put(row.id(), row);
            Map<String, NeoRealBundle.RecipeRow> recipeMap = new LinkedHashMap<>();
            for (NeoRealBundle.RecipeRow row : recipeRows) recipeMap.put(row.id(), row);
            elementsOut = java.util.Collections.unmodifiableMap(elementMap);
            mineralsOut = java.util.Collections.unmodifiableMap(mineralMap);
            recipesOut = java.util.Collections.unmodifiableMap(recipeMap);

            int advancementFiles = readDir(server, "real/advancements").size();
            int lootTableFiles = readDir(server, "real/loot_tables").size();
            int legacyWorldgenFiles = readDir(server, "real/worldgen").size();
            int forgeModifierFiles = readDir(server, "real/forge/biome_modifier").size();
            int tagFiles = readDir(server, "real/tags").size();
            int damageTypeFiles = countResources(server, "damage_type");
            int effectFiles = countResources(server, "effects");
            int activeRecipes = countResources(server, "recipe");
            int activeLootTables = countResources(server, "loot_table");
            int activeWorldgen = countResources(server, "worldgen");
            int activeBiomeModifiers = countResources(server, "neoforge/biome_modifier");
            try
            {
                var recipeHolders = server.getRecipeManager().getRecipes();
                loadedAll = recipeHolders.size();
                loadedChemRecipes = (int) recipeHolders.stream()
                        .filter(holder -> ChemicalNeo.MOD_ID.equals(holder.id().getNamespace())).count();
                loadedChemAdvancements = (int) server.getAdvancements().getAllAdvancements().stream()
                        .filter(holder -> ChemicalNeo.MOD_ID.equals(holder.id().getNamespace())).count();
            }
            catch (RuntimeException e)
            {
                lines.add("live recipe/advancement query failed: " + e);
            }

            int shaped = 0;
            int shapeless = 0;
            int smelting = 0;
            for (NeoRealBundle.RecipeRow row : recipeRows)
            {
                switch (row.type())
                {
                    case "minecraft:crafting_shaped" -> shaped++;
                    case "minecraft:crafting_shapeless" -> shapeless++;
                    case "minecraft:smelting" -> smelting++;
                    default ->
                    {
                    }
                }
            }
            lines.add("real elements: " + elementRows.size() + " row(s) from " + elementDocs.size()
                    + " file(s) (profiles skipped)");
            lines.add("real minerals: " + mineralRows.size() + " row(s) from " + mineralDocs.size()
                    + " file(s) (index skipped)");
            lines.add("real recipes: " + recipeRows.size() + " file(s) (shaped=" + shaped
                    + ", shapeless=" + shapeless + ", smelting=" + smelting
                    + "; 1.20.1 schema archived under data/chemical/real/recipes)");
            lines.add("real archives: advancements=" + advancementFiles + ", loot_tables=" + lootTableFiles
                    + ", legacy worldgen=" + legacyWorldgenFiles + ", forge biome_modifiers="
                    + forgeModifierFiles + ", tag files=" + tagFiles + ", effects=" + effectFiles);
            lines.add("active 1.21.1 resources: recipe=" + activeRecipes + ", loot_table=" + activeLootTables
                    + ", worldgen=" + activeWorldgen + ", neoforge biome_modifier=" + activeBiomeModifiers
                    + ", damage_type=" + damageTypeFiles);
            NeoContentPlan.Migration migration = NeoContentPlan.migration();
            lines.add("recipe manager: chemical=" + loadedChemRecipes + ", total=" + loadedAll
                    + "; advancement manager: chemical=" + loadedChemAdvancements);
            lines.add("migrated legacy content: recipes=" + migration.recipes()
                    + " (+" + migration.p4eExisting() + " P4e), advancements=" + migration.advancements()
                    + ", loot_tables=" + migration.lootTables() + ", degraded_recipes="
                    + migration.degradedRecipes().size() + " (chemical:substance -> chemical:bottle)");
            lines.add("apparatus catalog: " + NeoApparatusData.types().size() + " type(s), "
                    + NeoApparatusData.families().size() + " family/families, "
                    + NeoApparatusData.aliases().size() + " alias(es)");
        }
        catch (RuntimeException | IOException e)
        {
            ChemicalNeo.LOGGER.error("Chemical Neo real bundle secondary load failed: {}", e.toString());
            lines.add("real bundle secondary load failed: " + e);
        }
        return new SecondaryBundle(elementsOut, mineralsOut, recipesOut, List.copyOf(lines),
                loadedChemRecipes, loadedAll, loadedChemAdvancements);
    }

    private static List<String> reactionIds(List<NeoReactionData.Reaction> rows)
    {
        List<String> ids = new java.util.ArrayList<>(rows.size());
        for (NeoReactionData.Reaction row : rows) ids.add(row.id());
        return ids;
    }

    private static int countResources(MinecraftServer server, String dir)
    {
        return server.getResourceManager()
                .listResources(dir, NeoData::isOwnJson).size();
    }

    /** Restricts data dir listings to this mod's namespace and JSON files. */
    private static boolean isOwnJson(ResourceLocation location)
    {
        return ChemicalNeo.MOD_ID.equals(location.getNamespace()) && location.getPath().endsWith(".json");
    }

    /** Reads every JSON document below {@code data/chemical/<dir>} in a stable order. */
    private static List<JsonElement> readDir(MinecraftServer server, String dir) throws IOException
    {
        Map<ResourceLocation, Resource> found = server.getResourceManager()
                .listResources(dir, NeoData::isOwnJson);
        List<ResourceLocation> keys = new java.util.ArrayList<>(found.keySet());
        keys.sort(java.util.Comparator.comparing(ResourceLocation::toString));
        List<JsonElement> out = new java.util.ArrayList<>();
        for (ResourceLocation key : keys)
        {
            try (Reader reader = found.get(key).openAsReader())
            {
                JsonElement root = JsonParser.parseReader(reader);
                if (root != null && !root.isJsonNull()) out.add(root);
            }
        }
        return out;
    }

    /** Like {@link #readDir} but keyed by the path relative to {@code dir} without the .json suffix. */
    private static Map<String, JsonElement> readNamedDir(MinecraftServer server, String dir) throws IOException
    {
        Map<ResourceLocation, Resource> found = server.getResourceManager()
                .listResources(dir, NeoData::isOwnJson);
        List<ResourceLocation> keys = new java.util.ArrayList<>(found.keySet());
        keys.sort(java.util.Comparator.comparing(ResourceLocation::toString));
        Map<String, JsonElement> out = new LinkedHashMap<>();
        String prefix = dir + "/";
        for (ResourceLocation key : keys)
        {
            try (Reader reader = found.get(key).openAsReader())
            {
                JsonElement root = JsonParser.parseReader(reader);
                if (root == null || root.isJsonNull()) continue;
                String path = key.getPath();
                String name = path.startsWith(prefix) ? path.substring(prefix.length()) : path;
                if (name.endsWith(".json")) name = name.substring(0, name.length() - 5);
                out.put(name, root);
            }
        }
        return out;
    }

    private static JsonObject read(MinecraftServer server, String path) throws IOException
    {
        Optional<Resource> resource = server.getResourceManager()
                .getResource(ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, path));
        if (resource.isEmpty()) return null;
        try (Reader reader = resource.get().openAsReader())
        {
            JsonElement root = JsonParser.parseReader(reader);
            return root != null && root.isJsonObject() ? root.getAsJsonObject() : null;
        }
    }

    /** Reader adapter for the strict thermo loader, which cannot throw checked exceptions. */
    private static JsonObject readUnchecked(MinecraftServer server, String path)
    {
        try
        {
            return read(server, path);
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }
}
