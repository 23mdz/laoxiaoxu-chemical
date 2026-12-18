package com.chemical.neoforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.Resource;

import java.io.Reader;
import java.io.IOException;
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

    /** Builds a fresh stateful reactor engine (one per block entity). */
    public static NeoReactorEngine newReactorEngine()
    {
        try
        {
            return NeoReactorEngine.create(reactions, substances);
        }
        catch (RuntimeException e)
        {
            ChemicalNeo.LOGGER.error("Chemical Neo reactor engine failed: {}", e.toString());
            return null;
        }
    }

    public static void load(MinecraftServer server)
    {
        Map<String, NeoReactionData.Substance> newSubstances = Map.of();
        List<NeoReactionData.Reaction> newReactions = List.of();
        List<NeoProductUse> newProductUses = List.of();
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
            elements = arraySize(elementsRoot, "elements");
            minerals = arraySize(mineralsRoot, "minerals");

            Map<String, NeoProductUse> usesById = new LinkedHashMap<>();
            for (NeoProductUse use : newProductUses) usesById.put(use.id(), use);

            boolean ready = false;
            String engineError = "";
            try
            {
                NeoReactorEngine probe = NeoReactorEngine.create(newReactions, newSubstances);
                ready = true;
                ChemicalNeo.LOGGER.info("Chemical Neo reactor engine: {} (species={}, reaction_steps={})",
                        probe.reactionId(), probe.network().speciesCount(),
                        probe.reactionSpecIds().size());
            }
            catch (RuntimeException e)
            {
                engineError = e.toString();
            }

            substances = newSubstances;
            reactions = newReactions;
            productUses = newProductUses;
            productUseById = Map.copyOf(usesById);
            elementCount = elements;
            mineralCount = minerals;
            reactorEngineReady = ready;
            loadCount++;
            if (!ready)
                ChemicalNeo.LOGGER.error("Chemical Neo reactor engine unavailable: {}", engineError);
            ChemicalNeo.LOGGER.info("Chemical Neo data: {} substance(s), {} reaction(s), {} element(s), {} mineral(s)",
                    substances.size(), reactions.size(), elementCount, mineralCount);
            ChemicalNeo.LOGGER.info("Chemical Neo product relations: {} product(s)", productUses.size());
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
}
