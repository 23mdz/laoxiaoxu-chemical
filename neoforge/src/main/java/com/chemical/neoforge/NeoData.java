package com.chemical.neoforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.Resource;

import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * V20 P1 minimal data tables. Reads 1.21.1 data-pack JSON directly from the
 * server's resource manager (no 1.20.1 schema coupling).
 */
public final class NeoData
{
    public record SubstanceDef(String id, String formula)
    {
    }

    public record ReactionDef(String id, String input, String output, double kPerSecond)
    {
    }

    private static volatile List<SubstanceDef> substances = List.of();
    private static volatile List<ReactionDef> reactions = List.of();
    private static volatile long loadCount;

    private NeoData()
    {
    }

    public static List<SubstanceDef> substances()
    {
        return substances;
    }

    public static List<ReactionDef> reactions()
    {
        return reactions;
    }

    public static long loadCount()
    {
        return loadCount;
    }

    public static ReactionDef firstReaction()
    {
        return reactions.isEmpty() ? null : reactions.get(0);
    }

    public static void load(MinecraftServer server)
    {
        List<SubstanceDef> newSubstances = new ArrayList<>();
        List<ReactionDef> newReactions = new ArrayList<>();
        try
        {
            read(server, "neo/substances.json", root ->
            {
                JsonArray array = root.getAsJsonArray("substances");
                if (array == null) return;
                for (JsonElement element : array)
                {
                    JsonObject o = element.getAsJsonObject();
                    String id = o.get("id").getAsString();
                    String formula = o.has("formula") ? o.get("formula").getAsString() : "?";
                    if (!id.isBlank()) newSubstances.add(new SubstanceDef(id, formula));
                }
            });
            read(server, "neo/reactions.json", root ->
            {
                JsonArray array = root.getAsJsonArray("reactions");
                if (array == null) return;
                for (JsonElement element : array)
                {
                    JsonObject o = element.getAsJsonObject();
                    String id = o.get("id").getAsString();
                    String input = o.get("input").getAsString();
                    String output = o.get("output").getAsString();
                    double k = o.get("k_per_second").getAsDouble();
                    if (k > 0.0 && Double.isFinite(k)) newReactions.add(new ReactionDef(id, input, output, k));
                }
            });
            substances = List.copyOf(newSubstances);
            reactions = List.copyOf(newReactions);
            loadCount++;
            ChemicalNeo.LOGGER.info("Chemical Neo data: {} substance(s), {} reaction(s)",
                    substances.size(), reactions.size());
        }
        catch (RuntimeException | java.io.IOException e)
        {
            ChemicalNeo.LOGGER.error("Chemical Neo data load failed: {}", e.toString());
        }
    }

    private static void read(MinecraftServer server, String path, java.util.function.Consumer<JsonObject> consumer)
            throws java.io.IOException
    {
        Optional<Resource> resource = server.getResourceManager()
                .getResource(ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, path));
        if (resource.isEmpty()) return;
        try (Reader reader = resource.get().openAsReader())
        {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            consumer.accept(root);
        }
    }
}
