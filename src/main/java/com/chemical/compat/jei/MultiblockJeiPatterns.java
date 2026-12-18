package com.chemical.compat.jei;

import com.chemical.ChemicalMod;
import com.chemical.core.multiblock.MultiblockPatternJson;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * V9-a.1 client-side JEI pattern source.
 *
 * <p>The JEI page deliberately reads the client's own resources
 * ({@code data/<namespace>/multiblocks/*.json} from the mod jar and enabled
 * resource packs), not the server snapshot: the server snapshot is not synced
 * to the client. Patterns added by a server data pack are therefore not shown
 * in JEI (documented v1 limitation); the menu still shows them because its
 * view comes from the controller's update tag.</p>
 */
final class MultiblockJeiPatterns
{
    private MultiblockJeiPatterns()
    {
    }

    /** Parses every loadable multiblock pattern resource; never throws. */
    static List<MultiblockJeiModel.Model> loadModels()
    {
        List<MultiblockJeiModel.Model> models = new ArrayList<>();
        try
        {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) return models;
            ResourceManager resources = minecraft.getResourceManager();
            Map<ResourceLocation, Resource> found = resources.listResources("multiblocks",
                    id -> id.getPath().endsWith(".json"));
            List<ResourceLocation> keys = new ArrayList<>(found.keySet());
            keys.sort(Comparator.comparing(ResourceLocation::toString));
            for (ResourceLocation key : keys)
            {
                String path = key.getPath();
                if (!path.startsWith("multiblocks/") || !path.endsWith(".json")) continue;
                String expectedId = key.getNamespace() + ":"
                        + path.substring("multiblocks/".length(), path.length() - ".json".length());
                if (ResourceLocation.tryParse(expectedId) == null) continue;
                String json;
                try (Reader reader = found.get(key).openAsReader())
                {
                    StringBuilder text = new StringBuilder();
                    char[] buffer = new char[4096];
                    int read;
                    while ((read = reader.read(buffer)) >= 0) text.append(buffer, 0, read);
                    json = text.toString();
                }
                catch (IOException | RuntimeException exception)
                {
                    if (ChemicalMod.LOGGER != null)
                        ChemicalMod.LOGGER.warn("JEI could not read multiblock pattern {}: {}",
                                expectedId, exception.getMessage());
                    continue;
                }
                MultiblockPatternJson.ParseResult parsed = MultiblockPatternJson.parse(json, expectedId);
                if (parsed.pattern() != null)
                {
                    models.add(MultiblockJeiModel.build(parsed.pattern()));
                }
                else if (ChemicalMod.LOGGER != null)
                {
                    ChemicalMod.LOGGER.warn("JEI skipped invalid multiblock pattern {} ({} diagnostic(s))",
                            expectedId, parsed.diagnostics().size());
                }
            }
        }
        catch (RuntimeException exception)
        {
            // JEI must never crash the mod when the client resource tree is unusual
            if (ChemicalMod.LOGGER != null)
                ChemicalMod.LOGGER.error("Could not load multiblock patterns for JEI", exception);
        }
        return models;
    }
}
