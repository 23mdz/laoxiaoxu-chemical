package com.chemical.apparatus.multiblock;

import com.chemical.ChemicalMod;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.io.Reader;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;

/**
 * First server {@code ResourceManager}-backed content loader of the mod:
 * reads {@code data/<namespace>/multiblocks/<path>.json} on every resource
 * reload (including vanilla {@code /reload}) and atomically swaps the pattern
 * snapshot.
 *
 * <p>Data packs override built-in patterns by shipping the same resource path;
 * a higher-priority pack wins through the normal {{@code ResourceManager}}
 * ordering. There is deliberately no {@code /chemical multiblock reload}`: the
 * resource lifecycle owns reloading.</p>
 */
public final class MultiblockReloadListener extends SimplePreparableReloadListener<Map<ResourceLocation, String>>
{
    private static final String DIRECTORY = "multiblocks";

    @Override
    protected Map<ResourceLocation, String> prepare(ResourceManager resourceManager, ProfilerFiller profiler)
    {
        Map<ResourceLocation, String> sources = new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
        Map<ResourceLocation, Resource> resources;
        try
        {
            resources = resourceManager.listResources(DIRECTORY, id -> id.getPath().endsWith(".json"));
        }
        catch (RuntimeException exception)
        {
            if (ChemicalMod.LOGGER != null)
                ChemicalMod.LOGGER.error("could not list multiblock patterns: {}", exception.getMessage());
            return sources;
        }
        for (Map.Entry<ResourceLocation, Resource> entry : resources.entrySet())
        {
            ResourceLocation key = entry.getKey();
            String path = key.getPath();
            if (!path.startsWith(DIRECTORY + "/") || !path.endsWith(".json")) continue;
            String idPath = path.substring(DIRECTORY.length() + 1, path.length() - ".json".length());
            ResourceLocation id;
            try
            {
                id = new ResourceLocation(key.getNamespace(), idPath);
            }
            catch (RuntimeException exception)
            {
                if (ChemicalMod.LOGGER != null)
                    ChemicalMod.LOGGER.warn("invalid multiblock resource path {}: {}", key, exception.getMessage());
                continue;
            }
            try (Reader reader = entry.getValue().openAsReader())
            {
                StringBuilder text = new StringBuilder();
                char[] buffer = new char[4096];
                int read;
                while ((read = reader.read(buffer)) >= 0) text.append(buffer, 0, read);
                sources.put(id, text.toString());
            }
            catch (Exception exception)
            {
                // a broken data pack file must not crash the reload; the id is
                // simply absent and controllers referencing it turn BROKEN
                if (ChemicalMod.LOGGER != null)
                    ChemicalMod.LOGGER.warn("could not read multiblock pattern {}: {}", id, exception.getMessage());
            }
        }
        return sources;
    }

    @Override
    protected void apply(Map<ResourceLocation, String> sources, ResourceManager resourceManager,
                         ProfilerFiller profiler)
    {
        MultiblockPatterns.apply(sources, id -> BuiltInRegistries.BLOCK.containsKey(id));
    }
}
