package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.multiblock.MultiblockPatterns;
import com.chemical.apparatus.multiblock.MultiblockService;
import com.chemical.block.MultiblockControllerBlock;
import com.chemical.blockentity.MultiblockControllerBlockEntity;
import com.chemical.core.multiblock.Dir;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * V9-a.1 in-world acceptance for the multiblock controller.
 *
 * <p>Runs on a real {@link ServerLevel} in its own chunk (spawn chunk +48/+48,
 * y=100), so it cannot disturb the other self-test rigs. The scenario follows
 * the player lifecycle:</p>
 * <ol>
 *   <li>place the shipped {@code chemical:large_reactor} shell + controller
 *       (empty-hand interactions are covered by the menu tests);</li>
 *   <li>select the pattern and assemble: {@code FORMED}, blockstate
 *       {@code formed=true}, ports exposed, 17,500 mL capacity;</li>
 *   <li>fill water, break one shell block: {@code BROKEN}, blockstate
 *       {@code formed=false}, ports closed, contents gram-exact;</li>
 *   <li>replace the block: automatic recovery to {@code FORMED};</li>
 *   <li>save the chunk, force an unload, reload it: pattern/state/contents
 *       survive the disk round trip (falls back to an NBT round trip with a
 *       warning only when the server-start thread cannot run the unload);</li>
 *   <li>drop the controller through {@code getDrops}: item carries the
 *       {@code "multiblock"} payload; place it: {@code IDLE}, never
 *       auto-formed, contents/pattern restored, can be assembled again;</li>
 *   <li>write a world data pack overriding {@code chemical:large_reactor}
 *       maturity to {@code STABLE}, reload the server resources (the same path
 *       {@code /reload} uses), verify the snapshot revision and override, then
 *       remove the pack and verify the restore.</li>
 * </ol>
 *
 * <p>Every check logs {@code [PASS]} or {@code [FAIL]} so the local verification harness
 * counts it with the rest of the headless self-test.</p>
 */
public final class MultiblockSelfTest
{
    private static final String PATTERN_ID = "chemical:large_reactor";
    private static final String PACK_NAME = "chemical_multiblock_selftest";

    private static ServerLevel level;
    private static int chunkX;
    private static int chunkZ;
    private static BlockPos base;
    private static int FAILURES;

    private MultiblockSelfTest()
    {
    }

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }

    public static int run(ServerLevel serverLevel)
    {
        ChemicalMod.LOGGER.info("=== Chemical multiblock (V9-a.1) tests ===");
        level = serverLevel;
        try
        {
            BlockPos spawn = level.getSharedSpawnPos();
            chunkX = (spawn.getX() >> 4) + 48;
            chunkZ = (spawn.getZ() >> 4) + 48;
            base = new BlockPos(chunkX * 16 + 8, 100, chunkZ * 16 + 8);
            level.setChunkForced(chunkX, chunkZ, true);
            level.getChunk(chunkX, chunkZ);

            MultiblockPattern pattern = MultiblockPatterns.pattern(ResourceLocation.tryParse(PATTERN_ID)).orElse(null);
            check("large_reactor pattern is loaded", pattern != null);
            if (pattern == null) return FAILURES;

            check("structure cells placed", placeStructure(pattern, Direction.NORTH));
            MultiblockControllerBlockEntity be = controller();
            check("controller block entity exists", be != null);
            if (be == null) return FAILURES;
            check("controller starts IDLE and unformed",
                    be.multiblockState() == MultiblockState.IDLE && !formedState());
            check("large_reactor pattern selected", be.selectPattern(ResourceLocation.tryParse(pattern.id())));

            boolean assembled = be.assemble();
            check("assemble succeeds", assembled);
            check("assembled state is FORMED", be.multiblockState() == MultiblockState.FORMED);
            check("formed blockstate is set", formedState());
            check("selected pattern is kept", be.selectedPatternId() != null
                    && be.selectedPatternId().toString().equals(pattern.id()));
            check("per_interior scaling applied 17,500 mL (got "
                            + be.getContainer().getCapacity() + ")",
                    be.getContainer().getCapacity() == 17_500);
            check("all six controller faces expose the port table", be.getPorts().size() == 6);
            check("feed port is on the controller front and product on the right",
                    "feed".equals(be.portName(Direction.NORTH)) && "product".equals(be.portName(Direction.EAST)));

            // insert() returns the amount that did NOT fit
            double rejected = be.getContainer().insert("water", 500.0);
            double waterMass = be.getContainer().getMass("water");
            check("water inserted into the controller container (" + fmt(waterMass) + " g, "
                            + fmt(rejected) + " g rejected)",
                    rejected < 1.0e-6 && waterMass > 100.0);
            int capacityBefore = be.getContainer().getCapacity();

            // -------------------------------------------------- break -> BROKEN --
            LocalPos breakLocal = null;
            for (Map.Entry<LocalPos, MultiblockPattern.Cell> entry : pattern.cells().entrySet())
            {
                if (entry.getValue().kind() == MultiblockPattern.CellKind.BLOCKS)
                {
                    breakLocal = entry.getKey();
                    break;
                }
            }
            check("a shell cell exists to break", breakLocal != null);
            if (breakLocal == null) return FAILURES;
            BlockPos breakPos = worldPos(breakLocal);
            BlockState shellState = level.getBlockState(breakPos);
            level.setBlockAndUpdate(breakPos, Blocks.AIR.defaultBlockState());
            MultiblockService.markNear(level, breakPos);
            tickController(be);
            check("breaking one shell block moves the controller to BROKEN",
                    be.multiblockState() == MultiblockState.BROKEN);
            check("broken controller clears the formed blockstate", !formedState());
            check("broken controller exposes no open ports (empty table)", be.getPorts().isEmpty());
            check("broken controller keeps the contents gram-exact (" + fmt(be.getContainer().getMass("water"))
                            + " g)",
                    Math.abs(be.getContainer().getMass("water") - waterMass) < 1.0e-9);
            check("broken controller reports a diagnostic",
                    be.multiblockDiagnostics().stream().anyMatch(d -> "MISSING_BLOCK".equals(d.code())
                            || "WRONG_BLOCK".equals(d.code()) || "UNEXPECTED_BLOCK".equals(d.code())));

            // ------------------------------------------------ replace -> FORMED --
            level.setBlockAndUpdate(breakPos, shellState);
            MultiblockService.markNear(level, breakPos);
            tickController(be);
            check("replacing the shell block auto-recovers FORMED",
                    be.multiblockState() == MultiblockState.FORMED && formedState());
            check("recovered controller keeps the contents gram-exact",
                    Math.abs(be.getContainer().getMass("water") - waterMass) < 1.0e-9);
            check("recovered controller keeps the scaled capacity",
                    be.getContainer().getCapacity() == capacityBefore);

            // ------------------------------------------- save -> unload -> reload --
            boolean unloaded = attemptChunkUnload();
            if (unloaded)
            {
                check("chunk unloaded after saving the controller", !level.isLoaded(base));
                level.setChunkForced(chunkX, chunkZ, true);
                level.getChunk(chunkX, chunkZ);
                check("chunk reloaded from disk", level.isLoaded(base));
                MultiblockControllerBlockEntity reloaded = controller();
                check("controller block entity reloaded from disk", reloaded != null);
                if (reloaded != null)
                {
                    tickController(reloaded);
                    check("reloaded controller is still FORMED with the formed blockstate",
                            reloaded.multiblockState() == MultiblockState.FORMED && formedState());
                    check("reloaded controller keeps the pattern",
                            reloaded.selectedPatternId() != null
                                    && reloaded.selectedPatternId().toString().equals(pattern.id()));
                    check("reloaded controller keeps the contents gram-exact",
                            Math.abs(reloaded.getContainer().getMass("water") - waterMass) < 1.0e-9);
                    check("reloaded controller keeps the scaled capacity",
                            reloaded.getContainer().getCapacity() == capacityBefore);
                }
            }
            else
            {
                ChemicalMod.LOGGER.warn("[WARN] multiblock unload test: the chunk stayed loaded; "
                        + "falling back to a block-entity NBT save/reload");
                check("chunk unload supported by the server-start thread", false);
                MultiblockControllerBlockEntity current = controller();
                if (current != null)
                {
                    CompoundTag saved = current.saveWithoutMetadata();
                    BlockState currentState = level.getBlockState(base);
                    level.setBlockAndUpdate(base, Blocks.AIR.defaultBlockState());
                    level.setBlockAndUpdate(base, currentState.setValue(MultiblockControllerBlock.FORMED, false));
                    MultiblockControllerBlockEntity replaced = controller();
                    check("fallback controller recreated", replaced != null);
                    if (replaced != null)
                    {
                        replaced.load(saved);
                        tickController(replaced);
                        check("NBT-reloaded controller keeps FORMED/pattern/contents",
                                replaced.multiblockState() == MultiblockState.FORMED
                                        && replaced.selectedPatternId() != null
                                        && replaced.selectedPatternId().toString().equals(pattern.id())
                                        && Math.abs(replaced.getContainer().getMass("water") - waterMass) < 1.0e-9);
                    }
                }
            }

            // ------------------------------------------------- drop and place ----
            dropAndPlace(pattern, waterMass);

            // --------------------------------------------------- data pack reload -
            datapackOverride(pattern, waterMass);
        }
        catch (RuntimeException exception)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] multiblock self-test threw", exception);
        }
        finally
        {
            try
            {
                level.setChunkForced(chunkX, chunkZ, false);
            }
            catch (RuntimeException ignored)
            {
                // hygiene only
            }
            ChemicalMod.LOGGER.info("=== multiblock self-test done, {} failure(s) ===", FAILURES);
        }
        return FAILURES;
    }

    // ------------------------------------------------------------- scenarios --

    private static void dropAndPlace(MultiblockPattern pattern, double waterMass)
    {
        MultiblockControllerBlockEntity be = controller();
        check("drop test setup", be != null && be.multiblockState() == MultiblockState.FORMED);
        if (be == null) return;
        BlockState formed = level.getBlockState(base);
        List<ItemStack> drops = formed.getBlock().getDrops(formed, new LootParams.Builder(level)
                .withParameter(LootContextParams.BLOCK_ENTITY, be)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(base)));
        check("controller drops exactly one item", drops.size() == 1);
        if (drops.isEmpty()) return;
        ItemStack stack = drops.get(0);
        CompoundTag itemData = stack.getTagElement(MultiblockControllerBlockEntity.ITEM_DATA);
        check("dropped controller item carries the multiblock payload",
                stack.getItem() == ChemicalRegistries.MULTIBLOCK_CONTROLLER_ITEM.get()
                        && itemData != null && itemData.contains("data_version"));
        check("dropped controller item carries pattern and contents",
                itemData != null && itemData.contains("container"));

        level.setBlockAndUpdate(base, Blocks.AIR.defaultBlockState());
        BlockState placed = formed.getBlock().defaultBlockState()
                .setValue(MultiblockControllerBlock.FACING, Direction.NORTH);
        level.setBlockAndUpdate(base, placed);
        MultiblockControllerBlockEntity rebuilt = controller();
        check("placed controller block entity exists", rebuilt != null);
        if (rebuilt == null) return;
        ((MultiblockControllerBlock) placed.getBlock()).setPlacedBy(level, base, placed, null, stack);
        check("placed controller is IDLE and not auto-formed",
                rebuilt.multiblockState() == MultiblockState.IDLE && !formedState()
                        && rebuilt.getPorts().isEmpty());
        check("placed controller restores the pattern",
                rebuilt.selectedPatternId() != null
                        && rebuilt.selectedPatternId().toString().equals(pattern.id()));
        check("placed controller restores the contents gram-exact",
                Math.abs(rebuilt.getContainer().getMass("water") - waterMass) < 1.0e-9);
        check("placed controller keeps a capacity that holds the contents",
                rebuilt.getContainer().getCapacity() >= Math.ceil(rebuilt.getContainer().getTotalVolume()));
        check("placed controller can be assembled again",
                rebuilt.assemble() && rebuilt.multiblockState() == MultiblockState.FORMED && formedState());
        check("re-assembled controller keeps the contents gram-exact",
                Math.abs(rebuilt.getContainer().getMass("water") - waterMass) < 1.0e-9);
    }

    private static void datapackOverride(MultiblockPattern pattern, double waterMass)
    {
        MinecraftServer server = level.getServer();
        check("dedicated server is available for reload", server != null);
        if (server == null) return;
        String bundled = readBundled("/data/chemical/multiblocks/large_reactor.json");
        String overridden = bundled == null ? null
                : bundled.replaceAll("\"maturity\"\\s*:\\s*\"[A-Za-z]+\"", "\"maturity\": \"STABLE\"");
        check("bundled large_reactor.json can be overridden",
                bundled != null && overridden != null && !overridden.equals(bundled));
        if (overridden == null || overridden.equals(bundled)) return;

        MinecraftServer mcServer = server;
        Path pack = mcServer.getWorldPath(LevelResource.ROOT).resolve("datapacks").resolve(PACK_NAME);
        PackRepository repository = mcServer.getPackRepository();
        String packId = null;
        long revisionBefore = MultiblockPatterns.revision();
        try
        {
            Files.createDirectories(pack.resolve("data").resolve("chemical").resolve("multiblocks"));
            Files.writeString(pack.resolve("pack.mcmeta"),
                    "{\"pack\":{\"pack_format\":15,\"description\":\"V9-a.1 multiblock self-test override\"}}",
                    StandardCharsets.UTF_8);
            Files.writeString(pack.resolve("data").resolve("chemical").resolve("multiblocks")
                    .resolve("large_reactor.json"), overridden, StandardCharsets.UTF_8);
            repository.reload();
            for (String id : repository.getAvailableIds())
            {
                if (id.contains(PACK_NAME))
                {
                    packId = id;
                    break;
                }
            }
            check("self-test data pack discovered by the pack repository", packId != null);
            if (packId == null) return;
            boolean added = repository.addPack(packId);
            check("self-test data pack selected for reload",
                    added || repository.getSelectedIds().contains(packId));
            mcServer.reloadResources(repository.getSelectedIds()).join();
            check("server reload increments the multiblock pattern revision",
                    MultiblockPatterns.revision() > revisionBefore);
            MultiblockPattern updated = MultiblockPatterns
                    .pattern(ResourceLocation.tryParse(PATTERN_ID)).orElse(null);
            check("data pack override sets large_reactor maturity to STABLE",
                    updated != null && updated.maturity() == MultiblockPattern.Maturity.STABLE);
            MultiblockControllerBlockEntity current = controller();
            if (current != null)
            {
                MultiblockService.markAll(level);
                tickController(current);
                check("controller stays FORMED after the pattern override",
                        current.multiblockState() == MultiblockState.FORMED
                                && Math.abs(current.getContainer().getMass("water") - waterMass) < 1.0e-9);
            }
        }
        catch (IOException | RuntimeException exception)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] multiblock data pack override threw", exception);
        }
        finally
        {
            long revisionAfterOverride = MultiblockPatterns.revision();
            try
            {
                if (packId != null) repository.removePack(packId);
                deleteRecursively(pack);
                repository.reload();
                mcServer.reloadResources(repository.getSelectedIds()).join();
            }
            catch (RuntimeException exception)
            {
                ChemicalMod.LOGGER.warn("[WARN] multiblock data pack cleanup threw: {}", exception.toString());
            }
            MultiblockPattern restored = MultiblockPatterns
                    .pattern(ResourceLocation.tryParse(PATTERN_ID)).orElse(null);
            check("removing the data pack restores the built-in pattern",
                    restored != null && restored.maturity() != MultiblockPattern.Maturity.STABLE
                            && restored.id().equals(pattern.id()));
            check("cleanup reload increments the pattern revision",
                    MultiblockPatterns.revision() > revisionAfterOverride);
        }
    }

    // --------------------------------------------------------------- helpers --

    private static MultiblockControllerBlockEntity controller()
    {
        return level.getBlockEntity(base) instanceof MultiblockControllerBlockEntity be ? be : null;
    }

    private static boolean formedState()
    {
        BlockState state = level.getBlockState(base);
        return state.getBlock() instanceof MultiblockControllerBlock && state.getValue(MultiblockControllerBlock.FORMED);
    }

    private static void tickController(MultiblockControllerBlockEntity be)
    {
        MultiblockControllerBlockEntity.serverTick(level, base, level.getBlockState(base), be);
    }

    private static BlockPos worldPos(LocalPos local)
    {
        LocalPos rotated = MultiblockPattern.rotateLocalToWorld(local, Dir.NORTH);
        return base.offset(rotated.x(), rotated.y(), rotated.z());
    }

    private static boolean placeStructure(MultiblockPattern pattern, Direction facing)
    {
        Block controllerBlock = ChemicalRegistries.MULTIBLOCK_CONTROLLER_BLOCK.get();
        for (Map.Entry<LocalPos, MultiblockPattern.Cell> entry : pattern.cells().entrySet())
        {
            BlockPos pos = worldPos(entry.getKey());
            BlockState state = stateFor(entry.getValue(), controllerBlock, facing);
            if (state == null) return false;
            level.setBlockAndUpdate(pos, state);
        }
        // keep every declared port face open: the neighbour outside the pattern is air
        for (MultiblockPattern.Port port : pattern.ports())
        {
            Dir worldFace = port.face().toWorld(Dir.NORTH);
            LocalPos localNeighbour = new LocalPos(-worldFace.stepX(), worldFace.stepY(), -worldFace.stepZ());
            MultiblockPattern.Cell cell = pattern.cellAt(localNeighbour);
            if (cell == null || cell.kind() == MultiblockPattern.CellKind.AIR
                    || cell.kind() == MultiblockPattern.CellKind.INTERIOR)
            {
                BlockPos neighbour = base.relative(direction(worldFace));
                if (!level.getBlockState(neighbour).isAir())
                    level.setBlockAndUpdate(neighbour, Blocks.AIR.defaultBlockState());
            }
        }
        return true;
    }

    private static BlockState stateFor(MultiblockPattern.Cell cell, Block controllerBlock, Direction facing)
    {
        return switch (cell.kind())
        {
            case CONTROLLER -> controllerBlock.defaultBlockState()
                    .setValue(MultiblockControllerBlock.FACING, facing);
            case AIR, INTERIOR -> Blocks.AIR.defaultBlockState();
            case BLOCKS, OPTIONAL_BLOCKS ->
            {
                for (String blockId : cell.blocks())
                {
                    ResourceLocation id = ResourceLocation.tryParse(blockId);
                    if (id == null) continue;
                    Block block = BuiltInRegistries.BLOCK.get(id);
                    if (block != Blocks.AIR) yield block.defaultBlockState();
                }
                yield null;
            }
        };
    }

    private static Direction direction(Dir dir)
    {
        return switch (dir)
        {
            case NORTH -> Direction.NORTH;
            case EAST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
            case UP -> Direction.UP;
            case DOWN -> Direction.DOWN;
        };
    }

    /** Removes the forceload ticket and drives the chunk source; true when the chunk unloaded. */
    private static boolean attemptChunkUnload()
    {
        level.setChunkForced(chunkX, chunkZ, false);
        try
        {
            ServerChunkCache chunkSource = (ServerChunkCache) level.getChunkSource();
            for (int i = 0; i < 40 && level.isLoaded(base); i++)
            {
                chunkSource.tick(() -> true, false);
                if (i % 10 == 9) chunkSource.save(false);
            }
        }
        catch (RuntimeException exception)
        {
            ChemicalMod.LOGGER.warn("multiblock unload attempt threw: {}", exception.toString());
        }
        return !level.isLoaded(base);
    }

    private static String readBundled(String resourcePath)
    {
        try (InputStream stream = MultiblockSelfTest.class.getResourceAsStream(resourcePath))
        {
            if (stream == null) return null;
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException exception)
        {
            return null;
        }
    }

    private static void deleteRecursively(Path directory)
    {
        if (directory == null || !Files.exists(directory)) return;
        try (Stream<Path> paths = Files.walk(directory))
        {
            paths.sorted(Comparator.reverseOrder()).forEach(path ->
            {
                try
                {
                    Files.deleteIfExists(path);
                }
                catch (IOException ignored)
                {
                    // best effort cleanup of the self-test pack
                }
            });
        }
        catch (IOException ignored)
        {
            // best effort cleanup of the self-test pack
        }
    }

    private static String fmt(double value)
    {
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }
}
