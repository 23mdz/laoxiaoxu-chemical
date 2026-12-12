package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.chemistry.ExplosionSafety;
import com.chemical.chemistry.PressureModel;
import com.chemical.chemistry.SafetyRegistry;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.item.IncidentReport;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * P2.5 self-test: the scorched blast residue, on a real {@link ServerLevel}.
 *
 * <p>Acceptance points:</p>
 * <ol>
 *   <li>{@code chemical:scorched_stone} block + item are registered, carry a
 *       shipped blockstate / block model / item model / 16x16 texture and both
 *       language names;</li>
 *   <li>the block is stone-like (hardness 1.5, pickaxe tag, correct tool) and
 *       loots itself;</li>
 *   <li>a real detonation through {@link ExplosionSafety#explode} marks at most
 *       nine surviving solid blocks, never air, water or block entities;</li>
 *   <li>a destructive blast still leaves at least one scorched block on the
 *       surviving rim;</li>
 *   <li>a player (fake server player) can dig the residue away.</li>
 * </ol>
 *
 * <p>P2.8 adds the incident report checks: the report item/model/texture/lang
 * ship, a pre-detonation capture freezes the vessel state into the item NBT,
 * and the frozen stack is dropped above the blast centre.</p>
 *
 * <p>Runs from {@link ContainerSelfTest} in the headless server self-test
 * ({@code -Dchemical.selfTestEnabled=true}).</p>
 */
public final class ScorchedBlockSelfTest
{
    private static final String BLOCK_ID = "scorched_stone";
    /** Far from the other self-tests; y=120 is open sky in the default world. */
    private static final int BASE_X = 401;
    private static final int BASE_Y = 120;
    private static final int BASE_Z = 401;
    private static final int STRONG_X = BASE_X + 12;
    private static final int MIXED_X = BASE_X + 24;
    private static final int DIG_X = BASE_X + 32;
    private static final int INCIDENT_X = BASE_X + 44;
    /** P2.8 report item id (model / texture / lang live under assets/chemical). */
    private static final String REPORT_ID = "incident_report";

    private static ServerLevel level;
    private static int checks;
    private static int failures;

    private ScorchedBlockSelfTest()
    {
    }

    /** Runs the suite; returns the number of failed checks. */
    public static int run(ServerLevel serverLevel)
    {
        level = serverLevel;
        int before = failures;
        checks = 0;
        ChemicalMod.LOGGER.info("=== Chemical P2.5 scorched blast residue self-test ===");
        try
        {
            registration();
            assets();
            weakBlastLeavesTheBlastLayerScorched();
            blastSkipsAirLiquidAndBlockEntities();
            destructiveBlastMarksOnlyTheSurvivors();
            playerCanDigTheResidue();
            incidentReportAssets();
            incidentReportFromPreBlastCapture();
        }
        catch (Exception exception)
        {
            failures++;
            ChemicalMod.LOGGER.error("P2.5 scorched self-test threw", exception);
        }
        ChemicalMod.LOGGER.info("=== P2.5 scorched self-test done: {} checks, {} failure(s) ===",
                checks, failures - before);
        return failures - before;
    }

    // -------------------------------------------------------------- registration

    private static void registration()
    {
        Block block = block();
        check("chemical:scorched_stone block is registered", block != null
                && block != Blocks.AIR
                && ResourceLocation.fromNamespaceAndPath("chemical", BLOCK_ID)
                .equals(BuiltInRegistries.BLOCK.getKey(block)));
        Item item = item();
        check("chemical:scorched_stone item is registered", item != null
                && item != Items.AIR
                && ResourceLocation.fromNamespaceAndPath("chemical", BLOCK_ID)
                .equals(BuiltInRegistries.ITEM.getKey(item)));
        check("the scorched stone block item points back at the block",
                block != null && item != null && block.asItem() == item);

        if (block != null)
        {
            BlockState state = block.defaultBlockState();
            float hardness = state.getDestroySpeed(level, BlockPos.ZERO);
            check("scorched stone keeps stone-like hardness (1.5, got " + hardness + ")",
                    Math.abs(hardness - 1.5f) < 1.0e-6);
            check("scorched stone is diggable and on the pickaxe tag",
                    state.isSolid() && state.is(BlockTags.MINEABLE_WITH_PICKAXE));
            check("scorched stone is mined correctly with a pickaxe",
                    new ItemStack(Items.NETHERITE_PICKAXE).isCorrectToolForDrops(state)
                            && !new ItemStack(Items.STICK).isCorrectToolForDrops(state));
        }
    }

    // ------------------------------------------------------------------- assets

    private static void assets()
    {
        check("scorched_stone blockstate ships",
                resource("/assets/chemical/blockstates/" + BLOCK_ID + ".json") != null);
        check("scorched_stone block model ships",
                resource("/assets/chemical/models/block/" + BLOCK_ID + ".json") != null);
        check("scorched_stone item model ships",
                resource("/assets/chemical/models/item/" + BLOCK_ID + ".json") != null);
        check("scorched_stone texture is a shipped 16x16 PNG", textureIs16x16());
        check("scorched_stone block model uses the shipped texture", modelUsesShippedTexture());
        check("en_us names the scorched block and item",
                langHas("en_us", "block.chemical." + BLOCK_ID)
                        && langHas("en_us", "item.chemical." + BLOCK_ID));
        check("zh_cn names the scorched block and item",
                langHas("zh_cn", "block.chemical." + BLOCK_ID)
                        && langHas("zh_cn", "item.chemical." + BLOCK_ID));
    }

    private static byte[] resource(String path)
    {
        try (InputStream stream = ScorchedBlockSelfTest.class.getResourceAsStream(path))
        {
            return stream == null ? null : stream.readAllBytes();
        }
        catch (IOException exception)
        {
            return null;
        }
    }

    private static boolean textureIs16x16()
    {
        return textureIs16x16("/assets/chemical/textures/block/" + BLOCK_ID + ".png");
    }

    private static boolean textureIs16x16(String path)
    {
        byte[] png = resource(path);
        if (png == null || png.length < 24) return false;
        boolean signature = (png[0] & 0xFF) == 0x89 && png[1] == 'P' && png[2] == 'N' && png[3] == 'G';
        int width = ((png[16] & 0xFF) << 24) | ((png[17] & 0xFF) << 16)
                | ((png[18] & 0xFF) << 8) | (png[19] & 0xFF);
        int height = ((png[20] & 0xFF) << 24) | ((png[21] & 0xFF) << 16)
                | ((png[22] & 0xFF) << 8) | (png[23] & 0xFF);
        return signature && width == 16 && height == 16;
    }

    private static boolean modelUsesShippedTexture()
    {
        byte[] data = resource("/assets/chemical/models/block/" + BLOCK_ID + ".json");
        if (data == null) return false;
        JsonObject model = JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
        if (!model.has("textures")) return false;
        JsonObject textures = model.getAsJsonObject("textures");
        return textures.has("all")
                && ("chemical:block/" + BLOCK_ID).equals(textures.get("all").getAsString());
    }

    private static boolean langHas(String language, String key)
    {
        byte[] data = resource("/assets/chemical/lang/" + language + ".json");
        if (data == null) return false;
        JsonObject translations = JsonParser.parseString(new String(data, StandardCharsets.UTF_8))
                .getAsJsonObject();
        return translations.has(key) && !translations.get(key).getAsString().isEmpty();
    }

    // -------------------------------------------------------- blast residue in world

    /**
     * A weak blast cannot break stone (the ray power is spent on the centre
     * block), so the whole 3x3 blast layer survives and must become the residue.
     */
    private static void weakBlastLeavesTheBlastLayerScorched()
    {
        BlockPos centre = new BlockPos(BASE_X, BASE_Y, BASE_Z);
        Block scorched = block();
        if (scorched == null)
        {
            check("weak blast residue test needs the scorched block", false);
            return;
        }
        clearCell(centre, 2);
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                level.setBlockAndUpdate(centre.offset(dx, 0, dz), Blocks.STONE.defaultBlockState());

        check("weak blast detonates", ExplosionSafety.explode(level, centre, 0.05, true));
        int marked = countScorched(centre, scorched);
        check("a blast leaves at least one scorched block (" + marked + ")", marked >= 1);
        check("the whole solid 3x3 blast layer turns scorched (" + marked + ")", marked == 9);
        check("the block at the blast centre is one of them",
                level.getBlockState(centre).is(scorched));
    }

    /**
     * Only still-solid, non-liquid, block-entity-free blocks become residue:
     * a water source and a chest inside the radius stay untouched.
     */
    private static void blastSkipsAirLiquidAndBlockEntities()
    {
        BlockPos centre = new BlockPos(MIXED_X, BASE_Y, BASE_Z);
        Block scorched = block();
        if (scorched == null) return;
        clearCell(centre, 2);
        BlockPos waterPos = centre.north();
        BlockPos chestPos = centre.south();
        level.setBlockAndUpdate(centre, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(waterPos, Blocks.WATER.defaultBlockState());
        level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());

        check("the scorch predicate accepts solid stone",
                ExplosionSafety.isScorchable(level, centre, level.getBlockState(centre)));
        check("the scorch predicate rejects air",
                !ExplosionSafety.isScorchable(level, centre.east(), level.getBlockState(centre.east())));
        check("the scorch predicate rejects liquids",
                !ExplosionSafety.isScorchable(level, waterPos, level.getBlockState(waterPos)));
        check("the scorch predicate rejects block entities",
                !ExplosionSafety.isScorchable(level, chestPos, level.getBlockState(chestPos)));

        check("mixed blast detonates", ExplosionSafety.explode(level, centre, 0.05, true));
        check("the solid block at the centre is scorched", level.getBlockState(centre).is(scorched));
        check("water is never replaced by scorched stone",
                level.getBlockState(waterPos).is(Blocks.WATER));
        check("a chest block entity is not replaced (state + block entity kept)",
                level.getBlockState(chestPos).is(Blocks.CHEST) && level.getBlockEntity(chestPos) != null);
        check("air next to the blast is not filled with scorched stone",
                level.getBlockState(centre.east()).isAir());
    }

    /**
     * A radius-3 blast destroys the stone at the centre and the ordinary stone
     * rim; the obsidian (blast resistance 1200) survives and becomes the mark, so
     * a destructive blast still leaves at least one visible scorched block.
     */
    private static void destructiveBlastMarksOnlyTheSurvivors()
    {
        BlockPos centre = new BlockPos(STRONG_X, BASE_Y, BASE_Z);
        Block scorched = block();
        if (scorched == null) return;
        clearCell(centre, 4);
        BlockPos obsidianPos = centre.east();
        level.setBlockAndUpdate(centre, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(obsidianPos, Blocks.OBSIDIAN.defaultBlockState());

        check("destructive blast detonates", ExplosionSafety.explode(level, centre, 1.0, true));
        check("the blast still destroys the stone at its centre", level.getBlockState(centre).isAir());
        int marked = countScorched(centre, scorched);
        check("a destructive blast leaves at least one scorched block (" + marked + ")", marked >= 1);
        check("the scorch pass replaces no more than nine blocks (" + marked + ")",
                marked <= ExplosionSafety.SCORCH_LIMIT);
        check("the blast-resistant survivor became the scorch mark",
                level.getBlockState(obsidianPos).is(scorched));
    }

    // ------------------------------------------------------------------ mining

    private static void playerCanDigTheResidue()
    {
        BlockPos pos = new BlockPos(DIG_X, BASE_Y, BASE_Z);
        Block scorched = block();
        Item residueItem = item();
        if (scorched == null || residueItem == null) return;
        clearCell(pos, 1);
        BlockState residue = scorched.defaultBlockState();
        level.setBlockAndUpdate(pos, residue);

        LootParams.Builder params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                .withParameter(LootContextParams.TOOL, new ItemStack(Items.NETHERITE_PICKAXE));
        List<ItemStack> drops = residue.getDrops(params);
        check("the residue loots itself when mined with a pickaxe",
                drops.stream().anyMatch(stack -> stack.is(residueItem)));

        ServerPlayer player = FakePlayerFactory.getMinecraft(level);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.NETHERITE_PICKAXE));
        check("a player can mine the scorched residue", player.gameMode.destroyBlock(pos));
        check("the mined scorched block is gone", level.getBlockState(pos).isAir());
    }

    // ------------------------------------------------- P2.8 incident report ----

    private static void incidentReportAssets()
    {
        check("incident_report item model ships",
                resource("/assets/chemical/models/item/" + REPORT_ID + ".json") != null);
        check("incident_report texture is a shipped 16x16 PNG",
                textureIs16x16("/assets/chemical/textures/item/" + REPORT_ID + ".png"));
        check("incident_report item model uses the shipped texture",
                reportModelUsesShippedTexture());
        check("en_us names the incident report",
                langHas("en_us", "item.chemical." + REPORT_ID));
        check("zh_cn names the incident report",
                langHas("zh_cn", "item.chemical." + REPORT_ID));
    }

    private static boolean reportModelUsesShippedTexture()
    {
        byte[] data = resource("/assets/chemical/models/item/" + REPORT_ID + ".json");
        if (data == null) return false;
        JsonObject model = JsonParser.parseString(new String(data, StandardCharsets.UTF_8))
                .getAsJsonObject();
        if (!model.has("textures")) return false;
        JsonObject textures = model.getAsJsonObject("textures");
        return textures.has("layer0")
                && ("chemical:item/" + REPORT_ID).equals(textures.get("layer0").getAsString());
    }

    /**
     * P2.8: the vessel state is frozen before a detonation, carried in the item
     * NBT and dropped one block above the blast centre.
     */
    private static void incidentReportFromPreBlastCapture()
    {
        BlockPos centre = new BlockPos(INCIDENT_X, BASE_Y, BASE_Z);
        Item reportItem = incidentReportItem();
        check("chemical:incident_report item is registered", reportItem != null
                && reportItem != Items.AIR
                && ResourceLocation.fromNamespaceAndPath("chemical", REPORT_ID)
                .equals(BuiltInRegistries.ITEM.getKey(reportItem)));
        if (reportItem == null) return;
        clearCell(centre, 3);
        level.setBlockAndUpdate(centre, Blocks.STONE.defaultBlockState());

        SimpleChemicalContainer vessel = new SimpleChemicalContainer(20_000);
        vessel.insert("hydrogen", 1.0);
        vessel.setSealed(true);
        vessel.setTemperature(800.0);
        // The compressor boost is what pushes the test vessel over the 300 kPa
        // limit, so the report really exercises the overpressure branch.
        vessel.setPressureBoostKpa(200.0);
        double expected = PressureModel.pressureKpa(vessel);
        double limit = SafetyRegistry.pressureLimitKpa();

        ItemStack report = ExplosionSafety.createIncidentReport(level, centre, vessel, "overpressure");
        check("the pre-blast capture produces a chemical:incident_report stack",
                report.is(reportItem));
        IncidentReport frozen = IncidentReport.read(report);
        check("the report stack carries a readable incident tag", frozen != null);
        if (frozen != null)
        {
            check("the report records the blast centre (" + frozen.x() + ", " + frozen.y() + ", "
                            + frozen.z() + ")",
                    Math.abs(frozen.x() - (centre.getX() + 0.5)) < 1.0e-9
                            && Math.abs(frozen.y() - (centre.getY() + 0.5)) < 1.0e-9
                            && Math.abs(frozen.z() - (centre.getZ() + 0.5)) < 1.0e-9);
            check("the report records the measured pressure (" + frozen.peakPressureKpa() + " kPa)",
                    Math.abs(frozen.peakPressureKpa() - expected) < 1.0e-6);
            check("the report keeps a bounded curve (" + frozen.trendPointCount() + " point(s))",
                    frozen.trendPointCount() >= 1
                            && frozen.trendPointCount() <= IncidentReport.MAX_TREND_POINTS);
            check("the report names the apparatus (" + frozen.containerApparatus() + ")",
                    !frozen.containerApparatus().isEmpty());
            check("the report keeps the vessel temperature (" + frozen.temperatureC() + " C)",
                    Math.abs(frozen.temperatureC() - 800.0) < 1.0e-6);
            check("the report names the dominant substance (" + frozen.dominantSubstance() + ")",
                    "hydrogen".equals(frozen.dominantSubstance()));
            check("the overpressure flag matches the measured pressure (" + expected
                            + " kPa vs limit " + limit + " kPa)",
                    frozen.overpressured() == (expected >= limit));
            if (expected >= limit)
            {
                check("the overpressure point is the detonation tick ("
                                + frozen.overpressureTick() + ")",
                        frozen.overpressureTick() == (int) level.getGameTime());
                check("the summary names the overpressure point",
                        String.join("\n", frozen.summaryLines())
                                .contains("overpressure point: tick"));
            }
            check("the summary names the peak pressure",
                    String.join("\n", frozen.summaryLines()).contains("peak pressure"));
        }

        check("the report is dropped above the blast centre",
                ExplosionSafety.dropIncidentReport(level, centre, report));
        List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class,
                new AABB(centre.above()).inflate(2.0));
        check("a report item entity sits above the blast centre",
                dropped.stream().anyMatch(entity -> entity.getItem().is(reportItem)));
        dropped.forEach(ItemEntity::discard);
        check("dropping an empty report is refused",
                !ExplosionSafety.dropIncidentReport(level, centre, ItemStack.EMPTY));
    }

    // ------------------------------------------------------------------ helpers

    private static Item incidentReportItem()
    {
        return ChemicalRegistries.INCIDENT_REPORT_ITEM != null
                && ChemicalRegistries.INCIDENT_REPORT_ITEM.isPresent()
                ? ChemicalRegistries.INCIDENT_REPORT_ITEM.get() : null;
    }

    private static Block block()
    {
        return ChemicalRegistries.SCORCHED_STONE_BLOCK != null
                && ChemicalRegistries.SCORCHED_STONE_BLOCK.isPresent()
                ? ChemicalRegistries.SCORCHED_STONE_BLOCK.get() : null;
    }

    private static Item item()
    {
        return ChemicalRegistries.SCORCHED_STONE_ITEM != null
                && ChemicalRegistries.SCORCHED_STONE_ITEM.isPresent()
                ? ChemicalRegistries.SCORCHED_STONE_ITEM.get() : null;
    }

    private static int countScorched(BlockPos centre, Block scorched)
    {
        int count = 0;
        for (BlockPos pos : BlockPos.betweenClosed(centre.offset(-1, -1, -1), centre.offset(1, 1, 1)))
            if (level.getBlockState(pos).is(scorched)) count++;
        return count;
    }

    private static void clearCell(BlockPos centre, int radius)
    {
        boolean dirty = false;
        for (BlockPos pos : BlockPos.betweenClosed(
                centre.offset(-radius, -radius, -radius), centre.offset(radius, radius, radius)))
        {
            if (level.getBlockState(pos).isAir()) continue;
            level.removeBlock(pos, false);
            dirty = true;
        }
        if (dirty) ChemicalMod.LOGGER.info("P2.5 test cell {} cleared", centre);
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
