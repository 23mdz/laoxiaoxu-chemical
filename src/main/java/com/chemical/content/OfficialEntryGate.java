package com.chemical.content;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraftforge.event.LootTableLoadEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * P3b-5b: entry-point gate for the bundled official recipes, block loot tables
 * and world generation.
 *
 * <p>ADR-001 gives the {@code chemical} data namespace to the logical
 * {@code chemical_official} pack (D1/D5). Recipes, loot tables and placed
 * features are loaded by vanilla/Forge reload paths rather than by the custom
 * content-pack loader, so this gate inspects the same authoritative control
 * plane ({@link ContentPackRuntime#officialContentDisabled()}) at those entry
 * points:</p>
 *
 * <ul>
 *   <li>{@link #onLootTableLoad(LootTableLoadEvent)} replaces official
 *       {@code chemical:*} block loot tables with {@link LootTable#EMPTY}
 *       while the official pack is disabled;</li>
 *   <li>{@link #newRecipeReloadListener(RecipeManager)} adds a server resource
 *       reload listener that runs after {@code RecipeManager} has loaded the
 *       recipes and removes official {@code chemical:*} recipes from the
 *       server manager while the official pack is disabled (the server
 *       recipe packet is built from that manager, so clients do not receive
 *       them either);</li>
 *   <li>{@code com.chemical.block.ResourceDensityPlacement} calls
 *       {@link #blocksWorldgenFeature(ResourceLocation)} for the placed
 *       feature it is currently placing, because every bundled official
 *       placed feature uses {@code chemical:resource_density}. The block is
 *       in a third-party placed feature's namespace, that feature is left
 *       alone.</li>
 * </ul>
 *
 * <p>The gate is derived from the control plane, which is adopted only after
 * all active-view filters switched successfully (P3b-5a), so a malformed or
 * failed switch cannot leave recipes/loot/worldgen half-gated. Default
 * (enabled) behaviour never removes or rewrites an entry. Re-enabling the
 * pack and reloading the server data restores the original entries because
 * the reload listeners run again and the worldgen placement check reads the
 * live control plane. Nothing here mutates data files, saves, IDs or chemical
 * definitions.</p>
 */
public final class OfficialEntryGate
{
    /** Data namespace owned by the bundled official pack (ADR-001 D1/D5). */
    public static final String OFFICIAL_NAMESPACE = "chemical";

    private OfficialEntryGate()
    {
    }

    /** True when {@code content_packs.json} disables {@code chemical_official}. */
    public static boolean officialContentDisabled()
    {
        return ContentPackRuntime.officialContentDisabled();
    }

    /**
     * True when {@code id} is an official entry and the official pack is
     * currently disabled. Third-party namespaces are never blocked.
     */
    public static boolean blocksEntry(ResourceLocation id)
    {
        return blocksEntry(id, officialContentDisabled());
    }

    /** Pure decision, used by the entry handlers and by the tests. */
    public static boolean blocksEntry(ResourceLocation id, boolean officialDisabled)
    {
        return officialDisabled && id != null
                && OFFICIAL_NAMESPACE.equals(id.getNamespace());
    }

    /** Recipe entry decision ({@code data/chemical/recipes}). */
    public static boolean blocksRecipe(ResourceLocation id)
    {
        return blocksEntry(id);
    }

    /** Loot-table entry decision ({@code data/chemical/loot_tables}). */
    public static boolean blocksLootTable(ResourceLocation id)
    {
        return blocksEntry(id);
    }

    /** Placed-feature entry decision ({@code data/chemical/worldgen}). */
    public static boolean blocksWorldgenFeature(ResourceLocation id)
    {
        return blocksEntry(id);
    }

    /**
     * Forge loot-table load hook. The event is fired for built-in/mod loot
     * tables and again on every server resource reload, so replacing the table
     * is undone by the next reload after the official pack is re-enabled.
     */
    public static void onLootTableLoad(LootTableLoadEvent event)
    {
        if (event == null) return;
        if (blocksLootTable(event.getName()))
            event.setTable(LootTable.EMPTY);
    }

    /**
     * Creates the server resource reload listener for one server resource
     * generation. Forge appends {@code AddReloadListenerEvent} listeners after
     * the vanilla listeners, so this one runs after {@code RecipeManager} has
     * applied the freshly loaded recipes.
     */
    public static SimplePreparableReloadListener<Void> newRecipeReloadListener(RecipeManager manager)
    {
        return new RecipeReloadListener(manager);
    }

    /**
     * Removes official recipes from a loaded server manager while the official
     * pack is disabled. No-op when enabled or when nothing official is present,
     * so the default path never rebuilds the recipe maps.
     */
    static void filterRecipes(RecipeManager manager)
    {
        if (manager == null || !officialContentDisabled()) return;
        List<Recipe<?>> visible = new ArrayList<>();
        boolean removed = false;
        for (Recipe<?> recipe : manager.getRecipes())
        {
            if (recipe == null) continue;
            if (blocksRecipe(recipe.getId()))
            {
                removed = true;
                continue;
            }
            visible.add(recipe);
        }
        if (removed) manager.replaceRecipes(visible);
    }

    private static final class RecipeReloadListener extends SimplePreparableReloadListener<Void>
    {
        private final RecipeManager manager;

        private RecipeReloadListener(RecipeManager manager)
        {
            this.manager = manager;
        }

        @Override
        protected Void prepare(ResourceManager resourceManager, ProfilerFiller profiler)
        {
            return null;
        }

        @Override
        protected void apply(Void unused, ResourceManager resourceManager, ProfilerFiller profiler)
        {
            filterRecipes(manager);
        }
    }
}
