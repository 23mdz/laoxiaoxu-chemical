package com.chemical.neoforge;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.util.List;

/**
 * V20 P3/P4a commands and data loading. {@code /chemical uses} and
 * {@code /chemical route} are read-only views of the migrated product-relation
 * and reaction tables; {@code /chemical neo status} keeps the P1/P2 reactor
 * readout. P4a adds {@code /chemical neo networks}, {@code mode} and
 * {@code charge} so a reactor can run the multi-reaction/channel networks and
 * be fed by real reaction id. P4f adds {@code /chemical neo api} showing the
 * public API version, ownership counts, registry counts and the built-in
 * example extension ({@link NeoApiExample}).
 */
@EventBusSubscriber(modid = ChemicalNeo.MOD_ID)
public final class NeoCommands
{
    private NeoCommands()
    {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event)
    {
        NeoData.load(event.getServer());
        for (String line : NeoApiExample.statusLines())
            ChemicalNeo.LOGGER.info("Chemical API {}", line);
        ChemicalNeo.LOGGER.info("Chemical Neo P4h1 {}", NeoContent.coverageLine());
        ChemicalNeo.LOGGER.info("Chemical Neo P4h1 recipes loaded: chemical={}, total={}; advancements loaded: chemical={}",
                NeoData.loadedChemicalRecipes(), NeoData.loadedAllRecipes(),
                NeoData.loadedChemicalAdvancements());
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event)
    {
        event.getDispatcher().register(Commands.literal("chemical")
                .then(Commands.literal("uses")
                        .then(Commands.argument("substance", StringArgumentType.word())
                                .suggests((ctx, builder) ->
                                {
                                    for (NeoProductUse use : NeoData.productUses()) builder.suggest(use.id());
                                    for (String id : NeoData.substances().keySet()) builder.suggest(id);
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> uses(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "substance")))))
                .then(Commands.literal("route")
                        .then(Commands.argument("target", StringArgumentType.word())
                                .suggests((ctx, builder) ->
                                {
                                    for (String id : NeoData.substances().keySet()) builder.suggest(id);
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> route(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "target")))))
                .then(Commands.literal("neo")
                        .then(Commands.literal("status").executes(ctx ->
                        {
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    NeoReactorBlockEntity.lastStatus() + " | data="
                                            + NeoData.substances().size() + "sub/"
                                            + NeoData.reactions().size() + "rxn uses="
                                            + NeoData.productUses().size() + " engine="
                                            + (NeoData.reactorEngineReady() ? "ready" : "off")
                                            + " networks=" + String.join(",", NeoData.networkIds())), false);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(Commands.literal("networks").executes(ctx ->
                        {
                            for (String line : NeoData.networkLines())
                                ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(Commands.literal("api").executes(ctx -> api(ctx.getSource())))
                        .then(Commands.literal("thermo").executes(ctx ->
                        {
                            for (String line : NeoData.thermoLines())
                                ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(Commands.literal("vle")
                                .then(Commands.argument("substance", StringArgumentType.word())
                                        .suggests((ctx, builder) ->
                                        {
                                            for (String id : NeoData.thermo().propertyIds())
                                                builder.suggest(id);
                                            return builder.buildFuture();
                                        })
                                        .then(Commands.argument("temperatureK", DoubleArgumentType.doubleArg(0.1))
                                                .executes(ctx -> vle(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "substance"),
                                                        DoubleArgumentType.getDouble(ctx, "temperatureK")))
                                                .then(Commands.argument("other", StringArgumentType.word())
                                                        .suggests((ctx, builder) ->
                                                        {
                                                            for (String id : NeoData.thermo().propertyIds())
                                                                builder.suggest(id);
                                                            return builder.buildFuture();
                                                        })
                                                        .executes(ctx -> binaryVle(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "substance"),
                                                                StringArgumentType.getString(ctx, "other"),
                                                                DoubleArgumentType.getDouble(ctx, "temperatureK")))))))
                        .then(Commands.literal("energy")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> energy(ctx.getSource(),
                                                BlockPosArgument.getBlockPos(ctx, "pos")))))
                        .then(Commands.literal("mode")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .then(Commands.argument("network", StringArgumentType.word())
                                                .suggests((ctx, builder) ->
                                                {
                                                    for (String id : NeoData.networkIds())
                                                        builder.suggest(id);
                                                    return builder.buildFuture();
                                                })
                                                .executes(ctx -> mode(ctx.getSource(),
                                                        BlockPosArgument.getBlockPos(ctx, "pos"),
                                                        StringArgumentType.getString(ctx, "network"))))))
                        .then(Commands.literal("charge")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .then(Commands.argument("reaction", StringArgumentType.string())
                                                .suggests((ctx, builder) ->
                                                {
                                                    for (String networkId : NeoData.networkIds())
                                                        for (String key : NeoData.networkFeeds(networkId).keySet())
                                                            builder.suggest(key);
                                                    return builder.buildFuture();
                                                })
                                                .executes(ctx -> charge(ctx.getSource(),
                                                        BlockPosArgument.getBlockPos(ctx, "pos"),
                                                        StringArgumentType.getString(ctx, "reaction"), 1.0))
                                                .then(Commands.argument("batches",
                                                                DoubleArgumentType.doubleArg(0.001))
                                                        .executes(ctx -> charge(ctx.getSource(),
                                                                BlockPosArgument.getBlockPos(ctx, "pos"),
                                                                StringArgumentType.getString(ctx, "reaction"),
                                                                DoubleArgumentType.getDouble(ctx, "batches")))))))
                        .then(Commands.literal("conservation").executes(ctx ->
                        {
                            for (String line : NeoData.conservationLines())
                                ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(Commands.literal("eligibility").executes(ctx ->
                        {
                            for (String line : NeoData.eligibilityLines())
                                ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(Commands.literal("flowsheet")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> flowsheet(ctx.getSource(),
                                                BlockPosArgument.getBlockPos(ctx, "pos")))))
                        .then(Commands.literal("mass")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> mass(ctx.getSource(),
                                                BlockPosArgument.getBlockPos(ctx, "pos")))))
                        .then(Commands.literal("bundle")
                                .executes(ctx -> bundle(ctx.getSource()))
                                .then(Commands.literal("element")
                                        .then(Commands.argument("symbol", StringArgumentType.word())
                                                .executes(ctx -> bundleElement(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "symbol")))))
                                .then(Commands.literal("mineral")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .executes(ctx -> bundleMineral(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "id")))))
                                .then(Commands.literal("recipe")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .executes(ctx -> bundleRecipe(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "id")))))
                                .then(Commands.literal("apparatus")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .executes(ctx -> bundleApparatus(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "id"))))))
                        .then(Commands.literal("worldgen")
                                .executes(ctx -> worldgen(ctx.getSource()))
                                .then(Commands.literal("scan")
                                        .executes(ctx -> worldgenScan(ctx.getSource()))))));
    }

    private static int api(CommandSourceStack source)
    {
        for (String line : NeoApiExample.statusLines())
            source.sendSuccess(() -> Component.literal(line), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int uses(CommandSourceStack source, String id)
    {
        NeoProductUse use = NeoData.productUse(id);
        NeoReactionData.Substance substance = NeoData.substance(id);
        if (use == null && substance == null)
        {
            source.sendFailure(Component.literal("unknown substance or product: " + id));
            return 0;
        }
        List<String> lines = NeoLookup.usesLines(id, use, substance, NeoData.reactions());
        for (String line : lines)
            source.sendSuccess(() -> Component.literal(line), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int route(CommandSourceStack source, String target)
    {
        List<String> lines = NeoLookup.routeLines(target, NeoData.reactions());
        for (String line : lines)
            source.sendSuccess(() -> Component.literal(line), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int mode(CommandSourceStack source, BlockPos pos, String network)
    {
        NeoReactorBlockEntity reactor = reactorAt(source, pos);
        if (reactor == null) return 0;
        if (!NeoReactorEngine.NETWORK_IDS.contains(network))
        {
            source.sendFailure(Component.literal("unknown reactor network: " + network
                    + " (choose " + String.join(", ", NeoReactorEngine.NETWORK_IDS) + ")"));
            return 0;
        }
        if (!reactor.setNetwork(network))
        {
            source.sendFailure(Component.literal("cannot switch reactor to network " + network));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("network=" + network + " -> " + reactor.status()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int charge(CommandSourceStack source, BlockPos pos, String reaction, double batches)
    {
        NeoReactorBlockEntity reactor = reactorAt(source, pos);
        if (reactor == null) return 0;
        if (!reactor.chargeReaction(reaction, batches))
        {
            source.sendFailure(Component.literal("network " + reactor.networkId()
                    + " has no feed '" + reaction + "' (known: "
                    + String.join(", ", NeoData.networkFeeds(reactor.networkId()).keySet()) + ")"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("charged " + reaction + " x" + batches
                + " -> " + reactor.status()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int vle(CommandSourceStack source, String substance, double temperatureK)
    {
        return sendReport(source, NeoData.vleReport(substance, temperatureK));
    }

    private static int binaryVle(CommandSourceStack source, String first, String second,
                                 double temperatureK)
    {
        return sendReport(source, NeoData.binaryVleReport(first, second, temperatureK));
    }

    private static int sendReport(CommandSourceStack source, NeoThermo.Report report)
    {
        if (!report.ok())
        {
            for (String line : report.lines())
                source.sendFailure(Component.literal(line));
            return 0;
        }
        for (String line : report.lines())
            source.sendSuccess(() -> Component.literal(line), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int energy(CommandSourceStack source, BlockPos pos)
    {
        NeoReactorBlockEntity reactor = reactorAt(source, pos);
        if (reactor == null) return 0;
        source.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT,
                "energy[%s] network=%s T=%.4fK holdupCp=%.4fJ/K reactionPower=%.4fW thermoCp=%s(updated=%d)",
                pos.toShortString(), reactor.networkId(), reactor.getTemperatureK(),
                reactor.heatCapacityJPerK(), reactor.reactionPowerW(),
                reactor.usesThermoCp() ? "on" : "off", reactor.thermoCpUpdated())), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int mass(CommandSourceStack source, BlockPos pos)
    {
        NeoReactorBlockEntity reactor = reactorAt(source, pos);
        if (reactor == null) return 0;
        source.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT,
                "mass=%.6fg species=%d network=%s", reactor.totalMassGrams(),
                reactor.speciesMolesSnapshot().size(), reactor.networkId())), false);
        return Command.SINGLE_SUCCESS;
    }

    /** V20 P4d: read-only view of the pump's tank -> pump -> heater -> reactor flow line. */
    private static int flowsheet(CommandSourceStack source, BlockPos pos)
    {
        if (!(source.getLevel().getBlockEntity(pos) instanceof NeoPumpBlockEntity pump))
        {
            source.sendFailure(Component.literal("no chemical pump at " + pos.toShortString()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(pump.status()), false);
        return Command.SINGLE_SUCCESS;
    }

    /** V20 P4e: real-bundle counts and active 1.21.1 resource counts. */
    private static int bundle(CommandSourceStack source)
    {
        source.sendSuccess(() -> Component.literal("real bundle parity=" + NeoData.realBundleParity()
                + " substances=" + NeoData.substances().size() + " reactions=" + NeoData.reactions().size()
                + " elements=" + NeoData.realElements().size() + " minerals=" + NeoData.realMinerals().size()
                + " recipes=" + NeoData.realRecipes().size()
                + " apparatus=" + NeoApparatusData.types().size()), false);
        source.sendSuccess(() -> Component.literal(NeoContent.coverageLine()), false);
        source.sendSuccess(() -> Component.literal("live recipes: chemical=" + NeoData.loadedChemicalRecipes()
                + ", total=" + NeoData.loadedAllRecipes()
                + "; live advancements: chemical=" + NeoData.loadedChemicalAdvancements()), false);
        for (String line : NeoData.realBundleLines())
            source.sendSuccess(() -> Component.literal(line), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int bundleElement(CommandSourceStack source, String symbol)
    {
        NeoRealBundle.ElementRow row = NeoData.realElement(symbol);
        if (row == null)
        {
            source.sendFailure(Component.literal("unknown real element: " + symbol));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("element " + row.symbol() + " Z=" + row.atomicNumber()
                + " name=" + row.name() + " category=" + row.category() + " period=" + row.period()
                + " group=" + row.group()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int bundleMineral(CommandSourceStack source, String id)
    {
        NeoRealBundle.MineralRow row = NeoData.realMineral(id);
        if (row == null)
        {
            source.sendFailure(Component.literal("unknown real mineral: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("mineral " + row.id() + " ore_block=" + row.oreBlock()
                + " drop=" + row.dropItem() + " x" + row.dropCount() + " rarity=" + row.rarity()
                + " density=" + row.density() + " product=" + row.product()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int bundleRecipe(CommandSourceStack source, String id)
    {
        ResourceLocation key = ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, id);
        var active = source.getServer().getRecipeManager().byKey(key);
        NeoRealBundle.RecipeRow row = NeoData.realRecipe(id);
        if (row == null && active.isEmpty())
        {
            source.sendFailure(Component.literal("unknown recipe: " + id));
            return 0;
        }
        if (row != null)
        {
            source.sendSuccess(() -> Component.literal("real recipe " + row.id() + " type=" + row.type()
                    + " result=" + row.resultItem() + " x" + row.resultCount()
                    + " ingredients=" + row.ingredients()), false);
        }
        if (active.isPresent())
        {
            var holder = active.get();
            ResourceLocation serializer = BuiltInRegistries.RECIPE_SERIALIZER.getKey(holder.value().getSerializer());
            ResourceLocation result = BuiltInRegistries.ITEM.getKey(
                    holder.value().getResultItem(source.registryAccess()).getItem());
            source.sendSuccess(() -> Component.literal("active recipe " + holder.id() + " serializer=" + serializer
                    + " result=" + result + " x"
                    + holder.value().getResultItem(source.registryAccess()).getCount()), false);
        }
        else
        {
            source.sendSuccess(() -> Component.literal("active recipe " + key + ": not loaded"), false);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int bundleApparatus(CommandSourceStack source, String id)
    {
        if (NeoApparatusData.get(id) == null && NeoApparatusData.familyOf(id) == null)
        {
            source.sendFailure(Component.literal("unknown apparatus: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(NeoApparatusData.describe(id)), false);
        return Command.SINGLE_SUCCESS;
    }

    /** V20 P4e: reports whether the ore features, biome modifiers, loot tables and blocks are live. */
    private static int worldgen(CommandSourceStack source)
    {
        MinecraftServer server = source.getServer();
        RegistryAccess access = server.registryAccess();
        Registry<ConfiguredFeature<?, ?>> configured = access.registryOrThrow(Registries.CONFIGURED_FEATURE);
        Registry<PlacedFeature> placed = access.registryOrThrow(Registries.PLACED_FEATURE);
        Registry<Biome> biomes = access.registryOrThrow(Registries.BIOME);
        List<String> samples = List.of("plains", "forest", "desert", "ocean", "swamp");
        for (String id : List.of("salt_ore", "sulfur_ore"))
        {
            ResourceLocation location = ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, id);
            boolean configuredPresent = configured.get(location) != null;
            PlacedFeature placedFeature = placed.get(location);
            List<String> biomeHits = new java.util.ArrayList<>();
            if (placedFeature != null)
            {
                for (String biomeName : samples)
                {
                    Biome biome = biomes.get(ResourceLocation.withDefaultNamespace(biomeName));
                    if (biome != null && biome.getGenerationSettings().hasFeature(placedFeature))
                        biomeHits.add(biomeName);
                }
            }
            ResourceKey<LootTable> lootKey = ResourceKey.create(Registries.LOOT_TABLE,
                    ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, "blocks/" + id));
            boolean lootPresent = server.reloadableRegistries().getLootTable(lootKey) != LootTable.EMPTY;
            boolean blockPresent = BuiltInRegistries.BLOCK.get(location) != Blocks.AIR;
            String dropId = "salt_ore".equals(id) ? "rock_salt" : "sulfur";
            boolean dropItemPresent = BuiltInRegistries.ITEM.get(
                    ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, dropId)) != Items.AIR;
            String line = "worldgen " + id + ": configured=" + configuredPresent
                    + " placed=" + (placedFeature != null)
                    + " biome_feature=" + biomeHits + " (sample " + samples + ")"
                    + " loot_table=" + lootPresent + " block=" + blockPresent
                    + " drop_item=" + dropItemPresent;
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return Command.SINGLE_SUCCESS;
    }

    /** V20 P4e: counts both ores in the 3x3 chunks around spawn (generates them if needed). */
    private static int worldgenScan(CommandSourceStack source)
    {
        ServerLevel level = source.getLevel();
        BlockPos spawn = level.getSharedSpawnPos();
        int minX = (spawn.getX() >> 4 << 4) - 16;
        int minZ = (spawn.getZ() >> 4 << 4) - 16;
        int maxX = minX + 47;
        int maxZ = minZ + 47;
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++)
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++)
                level.getChunk(chunkX, chunkZ);
        Block salt = BuiltInRegistries.BLOCK.get(
                ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, "salt_ore"));
        Block sulfur = BuiltInRegistries.BLOCK.get(
                ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, "sulfur_ore"));
        int saltCount = 0;
        int sulfurCount = 0;
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight() - 1;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++)
        {
            for (int z = minZ; z <= maxZ; z++)
            {
                for (int y = minY; y <= maxY; y++)
                {
                    BlockState state = level.getBlockState(cursor.set(x, y, z));
                    if (state.is(salt)) saltCount++;
                    else if (state.is(sulfur)) sulfurCount++;
                }
            }
        }
        final int saltFinal = saltCount;
        final int sulfurFinal = sulfurCount;
        source.sendSuccess(() -> Component.literal("worldgen scan: 3x3 chunks around spawn ("
                + minX + "," + minZ + ")-(" + maxX + "," + maxZ + ") y=" + minY + ".." + maxY
                + " salt_ore=" + saltFinal + " sulfur_ore=" + sulfurFinal), false);
        return Command.SINGLE_SUCCESS;
    }

    private static NeoReactorBlockEntity reactorAt(CommandSourceStack source, BlockPos pos)
    {
        if (source.getLevel().getBlockEntity(pos) instanceof NeoReactorBlockEntity reactor)
            return reactor;
        source.sendFailure(Component.literal("no chemical reactor at " + pos.toShortString()));
        return null;
    }
}
