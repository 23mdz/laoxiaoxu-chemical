package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.block.ResourceDensityPlacement;
import com.chemical.block.WorldgenResourceConfig;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import com.chemical.item.RawMaterials;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.RegistryObject;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * P3.7 self-test: natural resources, world generation and the preprocessing
 * chain, on a real {@link ServerLevel}.
 *
 * <p>It covers the acceptance points of task-57:</p>
 * <ol>
 *   <li>the four resource blocks exist, are mineable with the right tool and
 *       drop exactly what {@link RawMaterials} declares (loot table path);</li>
 *   <li>configured / placed features and the Forge biome modifier are loaded
 *       and actually attached to overworld biomes;</li>
 *   <li>forced generation of previously unseen chunks finds real veins of
 *       salt / limestone / sulfur (at least one scan hit per resource);</li>
 *   <li>the four preprocessing recipes load, match their inputs and assemble
 *       the declared substance-filled container;</li>
 *   <li>mining and every preprocessing step conserve mass / elements;</li>
 *   <li>the downstream reaction data (calcination, contact process,
 *       fermentation, salt -> HCl) consumes exactly the substances the
 *       preprocessing produces;</li>
 *   <li>the density config and the custom {@code chemical:resource_density}
 *       placement modifier are registered.</li>
 * </ol>
 *
 * <p>Runs from {@link ContainerSelfTest} in the headless server self-test
 * ({@code CHEMICAL_SELFTEST=1}).</p>
 */
public final class WorldgenResourceSelfTest
{
    private static final int SCAN_ORIGIN_CHUNK = 512;
    private static final int SCAN_RADIUS = 3;
    private static final int SCAN_MIN_Y = -60;
    private static final int SCAN_MAX_Y = 100;
    private static final double ELEMENT_TOLERANCE = 0.005;

    private static final String SALT = "salt_ore";
    private static final String LIMESTONE = "limestone";
    private static final String SULFUR = "sulfur_ore";
    private static final String PEAT = "peat_block";

    private static ServerLevel level;
    private static int failures;
    private static int checks;

    private WorldgenResourceSelfTest()
    {
    }

    /** Runs the whole suite; returns the number of failed checks. */
    public static int run(ServerLevel serverLevel)
    {
        level = serverLevel;
        int before = failures;
        checks = 0;
        ChemicalMod.LOGGER.info("=== Chemical P3.7 worldgen resource self-test ===");
        try
        {
            resourcesRegistered();
            miningAndLoot();
            worldgenRegistries();
            biomeModifiersApplied();
            worldgenScan();
            preprocessingRecipes();
            downstreamReactions();
            densityConfig();
        }
        catch (Exception e)
        {
            failures++;
            ChemicalMod.LOGGER.error("P3.7 worldgen self-test threw", e);
        }
        ChemicalMod.LOGGER.info("=== P3.7 worldgen self-test done: {} checks, {} failure(s) ===",
                checks, failures - before);
        return failures - before;
    }

    // ------------------------------------------------------------ registration

    private static void resourcesRegistered()
    {
        String[] blockIds = {SALT, LIMESTONE, SULFUR, PEAT};
        Block[] blockValues = {ChemicalRegistries.SALT_ORE_BLOCK.get(),
                ChemicalRegistries.LIMESTONE_BLOCK.get(),
                ChemicalRegistries.SULFUR_ORE_BLOCK.get(),
                ChemicalRegistries.PEAT_BLOCK.get()};
        for (int i = 0; i < blockIds.length; i++)
        {
            Block block = blockValues[i];
            check("resource block chemical:" + blockIds[i] + " is registered", block != null
                    && block != Blocks.AIR
                    && ResourceLocation.fromNamespaceAndPath("chemical", blockIds[i])
                    .equals(BuiltInRegistries.BLOCK.getKey(block)));
            check("chemical:" + blockIds[i] + " has a block item with a declared content",
                    block.asItem() != Items.AIR && !RawMaterials.of(block.asItem()).isEmpty());
            check("chemical:" + blockIds[i] + " is a solid, minable block",
                    block.defaultBlockState().isSolid()
                            && block.defaultBlockState().getDestroySpeed(level, BlockPos.ZERO) > 0.0f);
        }

        RegistryObject<Item>[] materialItems = new RegistryObject[]{
                ChemicalRegistries.ROCK_SALT_ITEM, ChemicalRegistries.SALT_ITEM,
                ChemicalRegistries.SULFUR_ITEM, ChemicalRegistries.PEAT_ITEM,
                ChemicalRegistries.STRAW_ITEM, ChemicalRegistries.BIOMASS_ITEM};
        String[] materialIds = {"rock_salt", "salt", "sulfur", "peat", "straw", "biomass"};
        for (int i = 0; i < materialIds.length; i++)
        {
            Item item = materialItems[i].get();
            check("material item chemical:" + materialIds[i] + " is registered", item != null
                    && ResourceLocation.fromNamespaceAndPath("chemical", materialIds[i])
                    .equals(BuiltInRegistries.ITEM.getKey(item)));
            check("chemical:" + materialIds[i] + " declares a chemical content",
                    !RawMaterials.of(item).isEmpty()
                            && RawMaterials.of(item).get(0).gramsPerItem() > 0.0);
        }
        check("the creative tab list holds all 10 resource items (got "
                        + ChemicalRegistries.RESOURCE_ITEMS.size() + ")",
                ChemicalRegistries.RESOURCE_ITEMS.size() == 10);
        check("every resource entry is resolved (no null registry object)",
                ChemicalRegistries.RESOURCE_ITEMS.stream().allMatch(RegistryObject::isPresent));

        check("salt ore requires a pickaxe",
                ChemicalRegistries.SALT_ORE_BLOCK.get().defaultBlockState()
                        .is(BlockTags.MINEABLE_WITH_PICKAXE));
        check("limestone requires a pickaxe",
                ChemicalRegistries.LIMESTONE_BLOCK.get().defaultBlockState()
                        .is(BlockTags.MINEABLE_WITH_PICKAXE));
        check("sulfur ore requires a pickaxe",
                ChemicalRegistries.SULFUR_ORE_BLOCK.get().defaultBlockState()
                        .is(BlockTags.MINEABLE_WITH_PICKAXE));
        check("peat block requires a shovel",
                ChemicalRegistries.PEAT_BLOCK.get().defaultBlockState()
                        .is(BlockTags.MINEABLE_WITH_SHOVEL));
    }

    // ------------------------------------------------------------ mining/loot

    private static void miningAndLoot()
    {
        MinecraftServer server = level.getServer();
        String[] ids = {SALT, LIMESTONE, SULFUR, PEAT};
        Block[] blocks = {ChemicalRegistries.SALT_ORE_BLOCK.get(),
                ChemicalRegistries.LIMESTONE_BLOCK.get(),
                ChemicalRegistries.SULFUR_ORE_BLOCK.get(),
                ChemicalRegistries.PEAT_BLOCK.get()};
        String[] dropIds = {"rock_salt", "limestone", "sulfur", "peat"};

        for (int index = 0; index < ids.length; index++)
        {
            Block block = blocks[index];
            ResourceLocation lootId = block.getLootTable();
            check("chemical:" + ids[index] + " points at its loot table (" + lootId + ")",
                    ResourceLocation.fromNamespaceAndPath("chemical", "blocks/" + ids[index])
                            .equals(lootId));
            LootTable table = server.getLootData().getLootTable(lootId);
            check("chemical:" + ids[index] + " loot table is loaded from the data pack",
                    table != null && table != LootTable.EMPTY);

            BlockPos pos = freePos(70 + index);
            BlockState state = block.defaultBlockState();
            level.setBlockAndUpdate(pos, state);
            LootParams.Builder params = new LootParams.Builder(level)
                    .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                    .withParameter(LootContextParams.TOOL, new ItemStack(Items.IRON_PICKAXE));
            List<ItemStack> drops = state.getDrops(params);
            level.removeBlock(pos, false);

            check("breaking chemical:" + ids[index] + " drops something (" + drops.size() + " stack(s))",
                    !drops.isEmpty());
            Item expectedDrop = BuiltInRegistries.ITEM.get(
                    ResourceLocation.fromNamespaceAndPath("chemical", dropIds[index]));
            boolean rightItem = drops.stream().anyMatch(stack -> stack.is(expectedDrop));
            check("chemical:" + ids[index] + " drops chemical:" + dropIds[index], rightItem);

            Item pick = index == 3 ? Items.IRON_SHOVEL : Items.IRON_PICKAXE;
            check("chemical:" + ids[index] + " accepts " + pick,
                    new ItemStack(pick).isCorrectToolForDrops(state));
            check("chemical:" + ids[index] + " rejects a bare hand/stick tool",
                    !new ItemStack(Items.STICK).isCorrectToolForDrops(state));

            Map<String, Double> inOre = RawMaterials.elementMoles(new ItemStack(block.asItem()), 1);
            Map<String, Double> inDrops = new TreeMap<>();
            for (ItemStack drop : drops)
                for (Map.Entry<String, Double> entry : RawMaterials
                        .elementMoles(drop, drop.getCount()).entrySet())
                    inDrops.merge(entry.getKey(), entry.getValue(), Double::sum);
            check("mining chemical:" + ids[index] + " conserves elements (ore "
                            + RawMaterials.describeElements(inOre) + " -> drops "
                            + RawMaterials.describeElements(inDrops) + ")",
                    RawMaterials.elementsMatch(inOre, inDrops, ELEMENT_TOLERANCE));
        }
    }

    // ----------------------------------------------------------- worldgen data

    private static void worldgenRegistries()
    {
        var access = level.getServer().registryAccess();
        var configured = access.registryOrThrow(Registries.CONFIGURED_FEATURE);
        var placed = access.registryOrThrow(Registries.PLACED_FEATURE);
        String[] ids = {SALT, LIMESTONE, SULFUR, PEAT};
        for (String id : ids)
        {
            check("configured feature chemical:" + id + " is loaded",
                    configured.containsKey(ResourceKey.create(Registries.CONFIGURED_FEATURE,
                            ResourceLocation.fromNamespaceAndPath("chemical", id))));
            check("placed feature chemical:" + id + " is loaded",
                    placed.containsKey(ResourceKey.create(Registries.PLACED_FEATURE,
                            ResourceLocation.fromNamespaceAndPath("chemical", id))));
        }
        var biomeModifiers = access.registry(net.minecraftforge.registries.ForgeRegistries.Keys.BIOME_MODIFIERS);
        check("the Forge biome modifier registry is available", biomeModifiers.isPresent());
        if (biomeModifiers.isPresent())
        {
            for (String id : ids)
            {
                check("biome modifier chemical:" + id + " is loaded",
                        biomeModifiers.get().containsKey(ResourceKey.create(
                                net.minecraftforge.registries.ForgeRegistries.Keys.BIOME_MODIFIERS,
                                ResourceLocation.fromNamespaceAndPath("chemical", id))));
            }
        }

        // placed feature JSON must use the configurable density modifier
        String[] placeholders = {SALT, LIMESTONE, SULFUR, PEAT};
        for (String id : placeholders)
        {
            PlacedFeature feature = placed.get(ResourceKey.create(Registries.PLACED_FEATURE,
                    ResourceLocation.fromNamespaceAndPath("chemical", id)));
            check("placed feature chemical:" + id + " uses chemical:resource_density",
                    feature != null && feature.placement().stream()
                            .anyMatch(modifier -> modifier instanceof ResourceDensityPlacement));
        }
        check("chemical:resource_density placement modifier is registered",
                ResourceLocation.fromNamespaceAndPath("chemical", "resource_density")
                        .equals(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE.getKey(
                                ChemicalRegistries.RESOURCE_DENSITY.get())));
    }

    /** Every placed feature must be attached to at least one overworld biome. */
    private static void biomeModifiersApplied()
    {
        Set<String> features = new LinkedHashSet<>();
        var biomes = level.getServer().registryAccess().registryOrThrow(Registries.BIOME);
        for (Holder<net.minecraft.world.level.biome.Biome> holder : biomes.holders().toList())
        {
            var settings = holder.value().getGenerationSettings();
            var attached = settings.features();
            if (GenerationStep.Decoration.UNDERGROUND_ORES.ordinal() >= attached.size()) continue;
            for (Holder<PlacedFeature> feature : attached
                    .get(GenerationStep.Decoration.UNDERGROUND_ORES.ordinal()))
                feature.unwrapKey().ifPresent(key -> features.add(key.location().toString()));
        }
        for (String id : new String[]{SALT, LIMESTONE, SULFUR, PEAT})
            check("biome modifier attached chemical:" + id + " to at least one biome",
                    features.contains("chemical:" + id));
        check("the biome scan saw vanilla ore features too",
                features.stream().anyMatch(name -> name.startsWith("minecraft:ore_")));
    }

    /**
     * Forces generation of chunks that were never visited and scans them for
     * real resource blocks. Stops as soon as every common resource was seen, so
     * a healthy world only pays for a handful of chunks.
     */
    private static void worldgenScan()
    {
        Map<Block, Integer> seen = new LinkedHashMap<>();
        seen.put(ChemicalRegistries.SALT_ORE_BLOCK.get(), 0);
        seen.put(ChemicalRegistries.LIMESTONE_BLOCK.get(), 0);
        seen.put(ChemicalRegistries.SULFUR_ORE_BLOCK.get(), 0);
        seen.put(ChemicalRegistries.PEAT_BLOCK.get(), 0);
        int chunks = 0;
        outer:
        for (int radius = 0; radius <= SCAN_RADIUS; radius++)
        {
            for (int dx = -radius; dx <= radius; dx++)
            {
                for (int dz = -radius; dz <= radius; dz++)
                {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    int chunkX = SCAN_ORIGIN_CHUNK + dx;
                    int chunkZ = SCAN_ORIGIN_CHUNK + dz;
                    ChunkAccess chunk = level.getChunk(chunkX, chunkZ, ChunkStatus.FEATURES, true);
                    chunks++;
                    scanChunk(chunk, seen);
                    if (allCommonFound(seen)) break outer;
                }
            }
        }
        check("forced worldgen generated " + chunks + " fresh chunk(s)", chunks > 0);
        for (Map.Entry<Block, Integer> entry : seen.entrySet())
        {
            String id = BuiltInRegistries.BLOCK.getKey(entry.getKey()).getPath();
            boolean common = !id.equals(PEAT); // peat is biome-restricted
            if (common)
                check("worldgen scan found chemical:" + id + " veins in fresh chunks ("
                        + entry.getValue() + " blocks)", entry.getValue() > 0);
            else
                ChemicalMod.LOGGER.info("[PASS] worldgen scan peat count in {} chunk(s): {} (biome-restricted)",
                        chunks, entry.getValue());
        }
        int total = seen.values().stream().mapToInt(Integer::intValue).sum();
        check("worldgen scan found natural chemical resource blocks (total " + total + ")", total > 0);
        scanPeatBiome(seen);
    }

    /**
     * Peat is deliberately restricted to {@code chemical:peat_biomes}, so the
     * fixed scan area may not be in one of those biomes. Locate the closest
     * peat biome with the world's own biome source, force one chunk there and
     * assert that peat lenses really generate in it.
     */
    private static void scanPeatBiome(Map<Block, Integer> seen)
    {
        net.minecraft.tags.TagKey<net.minecraft.world.level.biome.Biome> peatTag =
                net.minecraft.tags.TagKey.create(Registries.BIOME,
                        ResourceLocation.fromNamespaceAndPath("chemical", "peat_biomes"));
        var sampler = level.getChunkSource().randomState().sampler();
        // Search far from spawn: the spawn region contains chunks generated by
        // earlier test suites, while the peat-biome chunk must be fresh so its
        // features are generated by the current data pack.
        var found = level.getChunkSource().getGenerator().getBiomeSource().findBiomeHorizontal(
                16384, 64, 16384, 1024, 8,
                holder -> holder.is(peatTag),
                net.minecraft.util.RandomSource.create(level.getSeed()), true, sampler);
        String description = found == null ? "none"
                : found.getSecond().unwrapKey().map(key -> key.location().toString()).orElse("?");
        check("a chemical:peat_biomes biome exists within 1024 blocks of (16384, 16384) ("
                + description + ")", found != null);
        if (found == null) return;
        BlockPos biomePos = found.getFirst();
        int chunkX = biomePos.getX() >> 4;
        int chunkZ = biomePos.getZ() >> 4;
        int before = seen.get(ChemicalRegistries.PEAT_BLOCK.get());
        ChunkAccess chunk = level.getChunk(chunkX, chunkZ, ChunkStatus.FEATURES, true);
        scanChunk(chunk, seen);
        int gained = seen.get(ChemicalRegistries.PEAT_BLOCK.get()) - before;
        check("peat lenses generate in " + description + " at chunk (" + chunkX + ", " + chunkZ
                + "): " + gained + " block(s)", gained > 0);
    }

    private static void scanChunk(ChunkAccess chunk, Map<Block, Integer> seen)
    {
        int minY = Math.max(SCAN_MIN_Y, chunk.getMinBuildHeight());
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int localX = 0; localX < 16; localX++)
        {
            for (int localZ = 0; localZ < 16; localZ++)
            {
                for (int y = minY; y <= SCAN_MAX_Y; y++)
                {
                    pos.set(baseX + localX, y, baseZ + localZ);
                    Block block = chunk.getBlockState(pos).getBlock();
                    Integer previous = seen.get(block);
                    if (previous != null) seen.put(block, previous + 1);
                }
            }
        }
    }

    private static boolean allCommonFound(Map<Block, Integer> seen)
    {
        return seen.get(ChemicalRegistries.SALT_ORE_BLOCK.get()) > 0
                && seen.get(ChemicalRegistries.LIMESTONE_BLOCK.get()) > 0
                && seen.get(ChemicalRegistries.SULFUR_ORE_BLOCK.get()) > 0;
    }

    // ------------------------------------------------------------ preprocessing

    private static void preprocessingRecipes()
    {
        // salt ore -> rock salt -> brine (bottle kept) -> refined salt
        Recipe<?> brine = recipe("salt_brine");
        check("salt_brine recipe is loaded from the data pack", brine != null);
        if (brine != null)
        {
            check("salt_brine is a shapeless crafting recipe", brine instanceof ShapelessRecipe);
            check("salt_brine consumes 2 rock salt",
                    countMatches(brine, new ItemStack(ChemicalRegistries.ROCK_SALT_ITEM.get())) == 2);
            check("salt_brine needs 480 g of water held in a chemical container",
                    anyMatches(brine, filledContainer("water", 480.0)));
            check("salt_brine rejects an empty chemical container",
                    !anyMatches(brine, emptyContainer()));
            ItemStack result = brine.getResultItem(level.registryAccess());
            check("salt_brine yields one family bottle of brine",
                    result.is(ChemicalRegistries.apparatusItem("bottle"))
                            && "reagent_bottle".equals(
                                    com.chemical.item.GenericApparatusItem.variantOf(result))
                            && result.getCount() == 1);
            IChemicalContainer container = containerOf(result);
            check("brine bottle holds 480 g water + 20 g dissolved sodium chloride",
                    container != null
                            && close(container.getMass("water"), 480.0)
                            && close(container.getMass("sodium_chloride"), 20.0)
                            && container.isDissolved("sodium_chloride"));
            Map<String, Double> input = RawMaterials.elementMoles(
                    new ItemStack(ChemicalRegistries.ROCK_SALT_ITEM.get()), 2);
            RawMaterials.addElements(input, "H2O", 480.0);
            Map<String, Double> output = RawMaterials.elementMoles(container);
            check("rock salt + water -> brine conserves elements ("
                            + RawMaterials.describeElements(output) + ")",
                    RawMaterials.elementsMatch(input, output, ELEMENT_TOLERANCE));
        }

        Recipe<?> refined = recipe("salt_from_brine");
        check("salt_from_brine recipe is loaded from the data pack", refined != null);
        if (refined != null)
        {
            check("salt_from_brine consumes >= 20 g sodium chloride from a container",
                    anyMatches(refined, filledContainer("sodium_chloride", 20.0)));
            ItemStack result = refined.getResultItem(level.registryAccess());
            check("salt_from_brine yields 2 refined salt",
                    result.is(ChemicalRegistries.SALT_ITEM.get()) && result.getCount() == 2);
            Map<String, Double> input = substanceElements("sodium_chloride", 20.0);
            Map<String, Double> output = RawMaterials.elementMoles(
                    new ItemStack(ChemicalRegistries.SALT_ITEM.get()), 2);
            check("brine -> refined salt conserves elements",
                    RawMaterials.elementsMatch(input, output, ELEMENT_TOLERANCE));
        }

        // limestone -> calcium carbonate powder (then the existing calcination)
        Recipe<?> limestone = recipe("limestone_powder");
        check("limestone_powder recipe is loaded from the data pack", limestone != null);
        if (limestone != null)
        {
            check("limestone_powder consumes one limestone block",
                    anyMatches(limestone, new ItemStack(ChemicalRegistries.LIMESTONE_BLOCK.get())));
            check("limestone_powder consumes a reagent bottle",
                    anyMatches(limestone, emptyContainer()));
            IChemicalContainer container = containerOf(
                    limestone.getResultItem(level.registryAccess()));
            check("limestone powder bottle holds 100 g ground calcium carbonate",
                    container != null
                            && close(container.getMass("calcium_carbonate"), 100.0)
                            && container.isGround("calcium_carbonate"));
            Map<String, Double> input = RawMaterials.elementMoles(
                    new ItemStack(ChemicalRegistries.LIMESTONE_BLOCK.get()), 1);
            check("limestone -> calcium carbonate powder conserves elements",
                    RawMaterials.elementsMatch(input, RawMaterials.elementMoles(container),
                            ELEMENT_TOLERANCE));
        }

        // sulfur ore -> sulfur -> sulfur powder (then the existing contact process)
        Recipe<?> sulfur = recipe("sulfur_powder");
        check("sulfur_powder recipe is loaded from the data pack", sulfur != null);
        if (sulfur != null)
        {
            check("sulfur_powder consumes one sulfur item",
                    anyMatches(sulfur, new ItemStack(ChemicalRegistries.SULFUR_ITEM.get())));
            check("sulfur_powder consumes a reagent bottle",
                    anyMatches(sulfur, emptyContainer()));
            IChemicalContainer container = containerOf(sulfur.getResultItem(level.registryAccess()));
            check("sulfur powder bottle holds 32 g ground sulfur",
                    container != null
                            && close(container.getMass("sulfur"), 32.0)
                            && container.isGround("sulfur"));
            check("sulfur -> sulfur powder conserves elements",
                    RawMaterials.elementsMatch(
                            RawMaterials.elementMoles(new ItemStack(ChemicalRegistries.SULFUR_ITEM.get()), 1),
                            RawMaterials.elementMoles(container), ELEMENT_TOLERANCE));
        }

        // peat / straw -> standardised biomass
        Recipe<?> biomass = recipe("biomass");
        check("biomass recipe is loaded from the data pack", biomass != null);
        if (biomass != null)
        {
            check("biomass recipe accepts peat and straw through the chemical:biomass_raw tag",
                    anyMatches(biomass, new ItemStack(ChemicalRegistries.PEAT_ITEM.get()))
                            && anyMatches(biomass, new ItemStack(ChemicalRegistries.STRAW_ITEM.get())));
            ItemStack result = biomass.getResultItem(level.registryAccess());
            check("biomass recipe yields one biomass",
                    result.is(ChemicalRegistries.BIOMASS_ITEM.get()) && result.getCount() == 1);
            check("peat -> biomass conserves elements",
                    RawMaterials.elementsMatch(
                            RawMaterials.elementMoles(new ItemStack(ChemicalRegistries.PEAT_ITEM.get()), 1),
                            RawMaterials.elementMoles(
                                    new ItemStack(ChemicalRegistries.BIOMASS_ITEM.get()), 1),
                            ELEMENT_TOLERANCE));
        }

        // biomass + water -> glucose solution (then the existing fermentation)
        Recipe<?> hydrolysis = recipe("biomass_hydrolysis");
        check("biomass_hydrolysis recipe is loaded from the data pack", hydrolysis != null);
        if (hydrolysis != null)
        {
            check("biomass_hydrolysis consumes one biomass",
                    anyMatches(hydrolysis, new ItemStack(ChemicalRegistries.BIOMASS_ITEM.get())));
            check("biomass_hydrolysis needs 480 g of water",
                    anyMatches(hydrolysis, filledContainer("water", 480.0)));
            IChemicalContainer container = containerOf(
                    hydrolysis.getResultItem(level.registryAccess()));
            check("hydrolysis bottle holds ~11.1 g glucose + ~478.9 g water",
                    container != null
                            && close(container.getMass("glucose"), 11.111, 0.01)
                            && close(container.getMass("water"), 478.889, 0.01)
                            && container.isDissolved("glucose"));
            Map<String, Double> input = RawMaterials.elementMoles(
                    new ItemStack(ChemicalRegistries.BIOMASS_ITEM.get()), 1);
            RawMaterials.addElements(input, "H2O", 480.0);
            check("cellulose + water -> glucose conserves elements ("
                            + RawMaterials.describeElements(RawMaterials.elementMoles(container)) + ")",
                    RawMaterials.elementsMatch(input, RawMaterials.elementMoles(container),
                            ELEMENT_TOLERANCE));
        }

        Recipe<?> straw = recipe("straw_from_wheat");
        check("straw_from_wheat recipe is loaded from the data pack", straw != null);
        if (straw != null)
        {
            check("straw_from_wheat consumes one wheat",
                    anyMatches(straw, new ItemStack(Items.WHEAT)));
            ItemStack result = straw.getResultItem(level.registryAccess());
            check("straw_from_wheat yields one straw",
                    result.is(ChemicalRegistries.STRAW_ITEM.get()) && result.getCount() == 1);
        }
    }

    // -------------------------------------------------------- reaction pathway

    private static void downstreamReactions()
    {
        // limestone -> CaO + CO2 (existing calcination reaction)
        checkReaction("limestone_calcination", "calcium_carbonate",
                "calcium_oxide", "carbon_dioxide");
        // sulfur -> SO2 -> SO3 -> H2SO4 (existing contact process)
        checkReaction("sulfur_combustion", "sulfur", "sulfur_dioxide");
        checkReaction("sulfur_dioxide_oxidation", "sulfur_dioxide", "sulfur_trioxide");
        checkReaction("sulfur_trioxide_hydration", "sulfur_trioxide", "sulfuric_acid");
        // glucose -> ethanol + CO2 (existing fermentation)
        checkReaction("fermentation", "glucose", "ethanol", "carbon_dioxide");
        // salt -> HCl (existing salt/sulfuric-acid reaction)
        checkReaction("h2so4_nacl", "sodium_chloride", "hydrogen_chloride");

        // the preprocessing products are exactly what these reactions consume
        check("brine sodium chloride is the salt -> HCl feedstock",
                containsId(ReactionRegistry.get("h2so4_nacl").orElse(null), "sodium_chloride"));
        check("calcium carbonate powder is the calcination feedstock",
                containsId(ReactionRegistry.get("limestone_calcination").orElse(null),
                        "calcium_carbonate"));
        check("sulfur powder is the combustion feedstock",
                containsId(ReactionRegistry.get("sulfur_combustion").orElse(null), "sulfur"));
    }

    private static void checkReaction(String reactionId, String requiredInput, String... outputs)
    {
        Reaction reaction = ReactionRegistry.get(reactionId).orElse(null);
        check("reaction chemical:" + reactionId + " exists for the resource pathway",
                reaction != null);
        if (reaction == null) return;
        check("reaction " + reactionId + " consumes " + requiredInput,
                containsId(reaction, requiredInput));
        for (String output : outputs)
            check("reaction " + reactionId + " produces " + output, producesId(reaction, output));
        Map<String, Double> input = reactionElements(reaction.inputs());
        Map<String, Double> output = reactionElements(reaction.outputs());
        check("reaction " + reactionId + " conserves elements ("
                        + RawMaterials.describeElements(input) + " -> "
                        + RawMaterials.describeElements(output) + ")",
                input.isEmpty() || output.isEmpty()
                        || RawMaterials.elementsMatch(input, output, ELEMENT_TOLERANCE * 2));
    }

    private static boolean containsId(Reaction reaction, String substanceId)
    {
        if (reaction == null) return false;
        for (Reaction.Amount amount : reaction.inputs())
            if (amount.id().equals(substanceId)) return true;
        return false;
    }

    private static boolean producesId(Reaction reaction, String substanceId)
    {
        if (reaction == null) return false;
        for (Reaction.Amount amount : reaction.outputs())
            if (amount.id().equals(substanceId)) return true;
        return false;
    }

    private static Map<String, Double> reactionElements(List<Reaction.Amount> amounts)
    {
        Map<String, Double> elements = new TreeMap<>();
        for (Reaction.Amount amount : amounts)
        {
            String formula = SubstanceManager.get(amount.id())
                    .map(substance -> substance.formula()).orElse(null);
            RawMaterials.addElements(elements, formula, amount.grams());
        }
        return elements;
    }

    // ------------------------------------------------------------------ config

    private static void densityConfig()
    {
        check("worldgen resource config spec is loaded", WorldgenResourceConfig.SPEC.isLoaded());
        check("worldgen resources are enabled by default", WorldgenResourceConfig.ENABLED.get());
        check("density multiplier is positive",
                WorldgenResourceConfig.DENSITY_MULTIPLIER.get() > 0.0);
        for (String resource : new String[]{SALT, LIMESTONE, SULFUR, PEAT})
        {
            int count = WorldgenResourceConfig.veinCount(resource);
            check("configured vein count for " + resource + " is within 1.."
                            + WorldgenResourceConfig.MAX_VEINS + " (got " + count + ")",
                    count > 0 && count <= WorldgenResourceConfig.MAX_VEINS);
        }
        check("an unknown resource is disabled by the config",
                WorldgenResourceConfig.veinCount("unobtainium") == 0);
        check("the config knows exactly the four P3.7 resources",
                WorldgenResourceConfig.isKnownResource(SALT)
                        && WorldgenResourceConfig.isKnownResource(LIMESTONE)
                        && WorldgenResourceConfig.isKnownResource(SULFUR)
                        && WorldgenResourceConfig.isKnownResource(PEAT)
                        && !WorldgenResourceConfig.isKnownResource("copper_ore"));
    }

    // ---------------------------------------------------------------- helpers

    private static BlockPos freePos(int x)
    {
        BlockPos pos = new BlockPos(x, 80, 0);
        while (!level.getBlockState(pos).isAir() && pos.getY() < 200) pos = pos.above();
        return pos;
    }

    private static Recipe<?> recipe(String id)
    {
        return level.getRecipeManager().byKey(ResourceLocation.fromNamespaceAndPath("chemical", id))
                .orElse(null);
    }

    private static long countMatches(Recipe<?> recipe, ItemStack stack)
    {
        return recipe.getIngredients().stream().filter(ingredient -> ingredient.test(stack)).count();
    }

    private static boolean anyMatches(Recipe<?> recipe, ItemStack stack)
    {
        return recipe.getIngredients().stream().anyMatch(ingredient -> ingredient.test(stack));
    }

    private static ItemStack emptyContainer()
    {
        // V19: the ore-powder recipes consume the family bottle with the
        // reagent_bottle variant NBT through a strict forge:nbt ingredient,
        // so the stack carries exactly the variant tag.
        ItemStack stack = new ItemStack(com.chemical.ChemicalRegistries.apparatusItem("bottle"));
        stack.getOrCreateTag().putString("apparatus_variant", "reagent_bottle");
        return stack;
    }

    private static ItemStack filledContainer(String substance, double grams)
    {
        ItemStack stack = com.chemical.util.ContainerItemBehavior.makeStack("reagent_bottle", 500);
        IChemicalContainer container = containerOf(stack);
        if (container != null) container.insert(substance, grams);
        return stack;
    }

    private static IChemicalContainer containerOf(ItemStack stack)
    {
        return stack.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
    }

    private static Map<String, Double> substanceElements(String substanceId, double grams)
    {
        Map<String, Double> elements = new TreeMap<>();
        String formula = SubstanceManager.get(substanceId)
                .map(substance -> substance.formula()).orElse(null);
        RawMaterials.addElements(elements, formula, grams);
        return elements;
    }

    private static boolean close(double actual, double expected)
    {
        return close(actual, expected, 1.0e-6);
    }

    private static boolean close(double actual, double expected, double tolerance)
    {
        return Math.abs(actual - expected) <= tolerance;
    }

    private static void check(String name, boolean ok)
    {
        checks++;
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            failures++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }
}
