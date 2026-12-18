package com.chemical.neoforge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/** V20 P3: shared readers for the migrated neoforge resources. */
final class NeoTestData
{
    private static Map<String, NeoReactionData.Substance> substances;
    private static List<NeoReactionData.Reaction> reactions;
    private static List<NeoProductUse> productUses;

    private NeoTestData()
    {
    }

    static JsonObject resource(String name)
    {
        var stream = NeoTestData.class.getResourceAsStream("/data/chemical/neo/" + name);
        assertNotNull(stream, "resource " + name);
        return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    static synchronized Map<String, NeoReactionData.Substance> substances()
    {
        if (substances == null) substances = NeoReactionData.parseSubstances(resource("substances.json"));
        return substances;
    }

    static synchronized List<NeoReactionData.Reaction> reactions()
    {
        if (reactions == null) reactions = NeoReactionData.parseReactions(resource("reactions.json"));
        return reactions;
    }

    static synchronized List<NeoProductUse> productUses()
    {
        if (productUses == null) productUses = NeoProductUse.parseAll(resource("product_relations.json"));
        return productUses;
    }

    static NeoProductUse productUse(String id)
    {
        for (NeoProductUse use : productUses())
            if (id.equals(use.id())) return use;
        return null;
    }

    static String rootResource(String relative)
    {
        Path path = Path.of("..", "src", "main", "resources", relative);
        try
        {
            return Files.readString(path, StandardCharsets.UTF_8);
        }
        catch (java.io.IOException e)
        {
            throw new AssertionError("cannot read " + path.toAbsolutePath(), e);
        }
    }
}
