package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.util.HashSet;
import java.util.Set;

/**
 * V14-01: reloads the mineral catalogue on every server resource reload
 * (including vanilla {@code /reload}). The mineral documents are bundled on the
 * classpath, so this re-reads and re-validates them; unknown block/item
 * references are checked against the live registries and logged as warnings.
 */
public final class MineralReloadListener extends SimplePreparableReloadListener<Void>
{
    @Override
    protected Void prepare(ResourceManager resourceManager, ProfilerFiller profiler)
    {
        return null;
    }

    @Override
    protected void apply(Void ignored, ResourceManager resourceManager, ProfilerFiller profiler)
    {
        ChemicalMod.reloadMinerals("resource reload");
    }

    /** Live block/item ids used to turn unknown mineral references into warnings. */
    public static Minerals.KnownReferences knownReferences()
    {
        Set<String> blocks = new HashSet<>();
        for (ResourceLocation id : BuiltInRegistries.BLOCK.keySet())
            blocks.add(id.toString());
        Set<String> items = new HashSet<>();
        for (ResourceLocation id : BuiltInRegistries.ITEM.keySet())
            items.add(id.toString());
        return new Minerals.KnownReferences(blocks, items, null);
    }
}
