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
            if (substancesRoot != null) newSubstances = NeoReactionData.parseSubstances(substancesRoot);
            if (reactionsRoot != null) newReactions = NeoReactionData.parseReactions(reactionsRoot);
            if (usesRoot != null) newProductUses = NeoProductUse.parseAll(usesRoot);
            NeoReactionLoader.LoadResult ported = reactionsRoot == null
                    ? new NeoReactionLoader.LoadResult(List.of(), List.of())
                    : NeoReactionLoader.parseAll(reactionsRoot);
            newPortedReactions = ported.reactions();
            if (substancesRoot != null) newPortedSubstances = NeoSubstanceTable.parse(substancesRoot);
            elements = arraySize(elementsRoot, "elements");
            minerals = arraySize(mineralsRoot, "minerals");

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
