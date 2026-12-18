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
    private static volatile int elementCount;
    private static volatile int mineralCount;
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
        for (ReactionDef reaction : reactions)
            if (reaction.kPerSecond() > 0.0 && !reaction.input().isEmpty() && !reaction.output().isEmpty())
                return reaction;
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
                    String input = firstId(o.getAsJsonArray("inputs"));
                    String output = firstId(o.getAsJsonArray("outputs"));
                    double k = 0.0;
                    if (o.has("kinetics") && o.get("kinetics").isJsonObject())
                    {
                        JsonObject kinetics = o.getAsJsonObject("kinetics");
                        if (kinetics.has("rate_constant_per_s"))
                            k = kinetics.get("rate_constant_per_s").getAsDouble();
                    }
                    newReactions.add(new ReactionDef(id, input, output, Double.isFinite(k) ? k : 0.0));
                }
            });
            int[] otherCounts = new int[2];
            read(server, "neo/elements.json", root ->
                    otherCounts[0] = root.getAsJsonArray("elements").size());
            read(server, "neo/minerals.json", root ->
                    otherCounts[1] = root.getAsJsonArray("minerals").size());
            substances = List.copyOf(newSubstances);
            reactions = List.copyOf(newReactions);
            elementCount = otherCounts[0];
            mineralCount = otherCounts[1];
            loadCount++;
            ChemicalNeo.LOGGER.info("Chemical Neo data: {} substance(s), {} reaction(s), {} element(s), {} mineral(s)",
                    substances.size(), reactions.size(), elementCount, mineralCount);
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

    private static String firstId(JsonArray array)
    {
        if (array == null || array.isEmpty()) return "";
        JsonElement first = array.get(0);
        if (!first.isJsonObject()) return "";
        JsonElement id = first.getAsJsonObject().get("id");
        return id == null ? "" : id.getAsString();
    }
}
