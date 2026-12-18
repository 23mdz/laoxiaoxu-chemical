package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.ContainerTransfer;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Headless self-test for the container plumbing, enabled with the environment
 * variable {@code CHEMICAL_SELFTEST=1} (e.g. {@code gradlew runServer}).
 * It places a vessel, fills a bottle through the capability, moves the
 * contents both ways and verifies that the item NBT actually persists it.
 */
public final class ContainerSelfTest
{
    private ContainerSelfTest()
    {
    }

    public static void run(MinecraftServer server)
    {
        ChemicalMod.LOGGER.info("=== Chemical container self-test ===");
        ServerLevel level = server.overworld();
        // P2.11: the suites below assert the historical OBSERVE baseline. A
        // freshly generated self-test world would otherwise start in COMMIT
        // because its first scheduler tick is inside the first 100 game ticks.
        com.chemical.apparatus.flowsheet.FlowsheetScheduler.setLevelCommitMode(level, false);
        BlockPos pos = new BlockPos(0, 80, 0);
        while (!level.getBlockState(pos).isAir() && pos.getY() < 200) pos = pos.above();


        try
        {
            level.setBlockAndUpdate(pos, com.chemical.ChemicalRegistries.VESSEL_BLOCKS.get("beaker").get().defaultBlockState());
            VesselBlockEntity vessel = (VesselBlockEntity) level.getBlockEntity(pos);
            check("vessel block entity created", vessel != null);
            if (vessel == null) return;

            // bottle -> capability -> NBT persistence
            ItemStack bottle = ContainerItemBehavior.makeStack("reagent_bottle", 500);
            var cap = bottle.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
            check("bottle has container capability", cap != null);
            if (cap != null)
            {
                cap.insert("water", 200.0);
                CompoundTag nbt = bottle.getTagElement("container");
                check("bottle NBT written by insert", nbt != null && nbt.contains("contents")
                        && nbt.getList("contents", CompoundTag.TAG_COMPOUND).size() == 1);
                double capVolume = cap.getTotalVolume();
                check("bottle volume ~200 mL (got " + String.format("%.2f", capVolume) + ")", Math.abs(capVolume - 200.0) < 1.0);

                // pour into the vessel through the same helper the interaction uses
                double moved = ContainerTransfer.move(cap, vessel.getContainer(), false);
                check("poured grams " + String.format("%.2f", moved) + " > 0", moved > 0);
                check("vessel now holds water", vessel.getContainer().getMass("water") > 190.0);
                check("bottle is empty after pouring", cap.getContents().isEmpty());
                CompoundTag afterPour = bottle.getTagElement("container");
                check("bottle NBT is empty after pouring",
                        afterPour != null && afterPour.getList("contents", CompoundTag.TAG_COMPOUND).isEmpty());

                // scoop back out
                double taken = ContainerTransfer.move(vessel.getContainer(), cap, false);
                check("scooped grams " + String.format("%.2f", taken) + " > 0", taken > 0);
                CompoundTag afterScoop = bottle.getTagElement("container");
                check("bottle NBT has contents after scooping",
                        afterScoop != null && !afterScoop.getList("contents", CompoundTag.TAG_COMPOUND).isEmpty());
                check("vessel is empty after scooping", vessel.getContainer().isEmpty());

                // a fresh stack built from that NBT must see the contents
                ItemStack copy = bottle.copy();
                var copyCap = copy.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
                check("copied stack keeps contents", copyCap != null && copyCap.getMass("water") > 190.0);

                // purity: set, dilute by adding more, and persist through NBT
                if (copyCap != null)
                {
                    copyCap.setPurity("water", 0.5);
                    check("purity stored", Math.abs(copyCap.getPurity("water") - 0.5) < 1e-6);
                    ItemStack copy2 = copy.copy();
                    var copy2Cap = copy2.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
                    check("purity survives NBT", copy2Cap != null && Math.abs(copy2Cap.getPurity("water") - 0.5) < 1e-6);
                    double concentration = copy2Cap.getConcentration("water");
                    check("concentration computed (" + String.format("%.1f", concentration) + " g/L)", concentration > 500);
                }

                // block entity save/load round trip keeps contents
                vessel.getContainer().insert("water", 50.0);
                CompoundTag saved = vessel.saveWithoutMetadata();
                VesselBlockEntity reloaded = ((VesselBlockEntity) level.getBlockEntity(pos));
                if (reloaded != null)
                {
                    reloaded.load(saved);
                    check("block entity NBT round trip keeps contents",
                            reloaded.getContainer().getMass("water") > 40.0);
                }
            }

            // size scaling: 10 L variant should be SIZE 5
            int biggest = vessel.getVesselType().allCapacities()
                    .stream().mapToInt(Integer::intValue).max().orElse(0);
            int size = vessel.sizeFor(biggest);
            check("largest capacity maps to SIZE 5 (got " + size + ")", size == 5);

            apparatusIdDerivation(level);
            assayAndPressureRoundTrip(level);
            purityCarriesThroughPour();
            brokenVesselKeepsItsContents(level);
            blockDropsKeepFluids(level);
            jacketAcceptsCoolantFromContainer(level);
            buretteTitration(level);
            buretteIncompatibility(level);
            reagentBottleStillPours(level);
            emptyContainerScoops(level);
            emptyContainerOnEmptyVesselPlaces(level);
            pipetteScoopsItsCapacity(level);
            separatingFunnelDrawsDensest(level);
            indicatorDroppersTestPh(level);
            variantCraftResultsInteract(level);
            p53bIndicatorDyeRecipes(level);
            v19CoolingJacketRecipe(level);
            droppingFunnelChargedThroughBottle(level);
            pourAmounts(level);
            scoopAmounts(level);
            mortarGrinding(level);
            balanceWeighs(level);
            valveGatesNetwork(level);
            frittedFiltersAttach(level);
            explosionSafetyConfig();
            explosionPreservesDrops(level);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("self-test threw", e);
            FAILURES++;
        }
        finally
        {
            ChemicalMod.LOGGER.info("=== self-test done, {} failure(s) ===", FAILURES);
            ChemistrySelfTest.run(server.overworld());
            BleachDataSelfTest.run();
            ToxicityClassSelfTest.run();
            InfectionSelfTest.run(server.overworld());
            ChemicalDamageSelfTest.run(server.overworld());
            WorkflowSelfTest.run();
            WorldIntegrationSelfTest.run(server.overworld());
            ThermalScenarioSelfTest.run();
            OrganicReactionSelfTest.run();
            NetworkSelfTest.run(server.overworld());
            RedstoneControlTest.run(server.overworld());
            FlowsheetSelfTest.run(server.overworld());
            ContinuousUnitSelfTest.run(server.overworld());
            P35DevicesSelfTest.run(server.overworld());
            P42DevicesSelfTest.run(server.overworld());
            DistillationDeviceSelfTest.run(server.overworld());
            P36ChannelSelfTest.run(server.overworld());
            ProductionLineSelfTest.run(server.overworld());
            PerfSelfTest.run();
            LegacyRemovalTest.run();
            WorldgenResourceSelfTest.run(server.overworld());
            PolymerProductSelfTest.run(server.overworld());
            SurvivalEconomySelfTest.run(server.overworld());
            ControllerSelfTest.run(server.overworld());
            SaveMigrationSelfTest.run(server.overworld());
            ScorchedBlockSelfTest.run(server.overworld());
            GasTankSelfTest.run(server.overworld());
            MultiblockSelfTest.run(server.overworld());
            BudgetSelfTest.run();
            server.halt(false);
        }
    }

    private static int FAILURES;

    /**
     * A vessel created by /setblock never sees setPlacedBy and carries no
     * apparatus NBT, so it must derive its id from the registered block. A
     * generic runtime apparatus block keeps the NBT id (empty = unknown), and
     * NBT that already has a valid id always wins.
     */
    private static void apparatusIdDerivation(ServerLevel level)
    {
        var beakerState = com.chemical.ChemicalRegistries.VESSEL_BLOCKS.get("beaker").get()
                .defaultBlockState();
        BlockPos pos = new BlockPos(16, 80, 0);

        VesselBlockEntity derived = new VesselBlockEntity(pos, beakerState);
        check("command-placed beaker derives 'beaker' from its block id (got '"
                + derived.getApparatusId() + "')", "beaker".equals(derived.getApparatusId()));
        check("derived beaker type is known", derived.isTypeKnown());
        check("derived beaker resolves its vessel type",
                derived.getVesselType() != null && "beaker".equals(derived.getVesselType().id()));
        check("derived beaker placeholder agrees with the vessel type",
                "beaker".equals(derived.getTypeOrPlaceholder().id()));

        // load(new CompoundTag()) is the /data get block / old-save path
        VesselBlockEntity loaded = new VesselBlockEntity(pos.offset(0, 0, 1), beakerState);
        loaded.load(new CompoundTag());
        check("beaker with empty NBT derives its id in load()",
                "beaker".equals(loaded.getApparatusId()) && loaded.isTypeKnown());
        CompoundTag saved = loaded.saveWithoutMetadata();
        check("beaker serialises the derived apparatus id ('"
                + saved.getString("apparatus") + "')", "beaker".equals(saved.getString("apparatus")));

        // the derived block must behave exactly like the item-placed one
        VesselBlockEntity itemPlaced = new VesselBlockEntity(pos.offset(0, 0, 2), beakerState);
        itemPlaced.loadFromItem(com.chemical.ChemicalRegistries.apparatusStack("beaker", 500));
        check("derived and item-placed beakers expose the same behaviors",
                derived.behaviorIds().equals(itemPlaced.behaviorIds()));
        check("derived and item-placed beakers agree on capacity and size",
                derived.getContainer().getCapacity() == itemPlaced.getContainer().getCapacity()
                        && derived.sizeFor(1000) == itemPlaced.sizeFor(1000));

        // the alcohol lamp must be recognised and keep its flame through NBT
        var lampState = com.chemical.ChemicalRegistries.VESSEL_BLOCKS.get("alcohol_lamp").get()
                .defaultBlockState();
        VesselBlockEntity lamp = new VesselBlockEntity(pos.offset(0, 0, 3), lampState);
        check("command-placed alcohol lamp is an alcohol lamp", lamp.isAlcoholLamp());
        lamp.setLampHeated(true);
        CompoundTag lampNbt = lamp.saveWithoutMetadata();
        VesselBlockEntity lampReloaded = new VesselBlockEntity(pos.offset(0, 0, 3), lampState);
        lampReloaded.load(lampNbt);
        check("lampLit survives the save/load round trip ('" + lampNbt.getString("apparatus") + "')",
                lampReloaded.isLampHeated() && lampReloaded.isAlcoholLamp()
                        && "alcohol_lamp".equals(lampReloaded.getApparatusId()));

        // compatibility: a valid NBT id wins, an empty one is derived
        CompoundTag validNbt = new CompoundTag();
        validNbt.putString("apparatus", "alcohol_lamp");
        VesselBlockEntity nbtWins = new VesselBlockEntity(pos.offset(0, 0, 4), beakerState);
        nbtWins.load(validNbt);
        check("a valid NBT apparatus id wins over the block-derived id",
                "alcohol_lamp".equals(nbtWins.getApparatusId()) && nbtWins.isAlcoholLamp());

        CompoundTag emptyId = new CompoundTag();
        emptyId.putString("apparatus", "");
        VesselBlockEntity oldSave = new VesselBlockEntity(pos.offset(0, 0, 5), beakerState);
        oldSave.load(emptyId);
        check("an old save with an empty apparatus id derives it",
                "beaker".equals(oldSave.getApparatusId()) && oldSave.isTypeKnown());

        // the real /setblock path: place the block in a level and store it again
        BlockPos placedPos = new BlockPos(20, 80, 0);
        while (!level.getBlockState(placedPos).isAir() && placedPos.getY() < 200)
            placedPos = placedPos.above();
        level.setBlockAndUpdate(placedPos, beakerState);
        VesselBlockEntity setblock = level.getBlockEntity(placedPos)
                instanceof VesselBlockEntity placed ? placed : null;
        check("a block placed in the level resolves its apparatus id ("
                        + (setblock == null ? "no block entity" : setblock.getApparatusId()) + ")",
                setblock != null && "beaker".equals(setblock.getApparatusId())
                        && "beaker".equals(setblock.saveWithoutMetadata().getString("apparatus")));
        if (setblock != null) level.removeBlock(placedPos, false);

        // the generic runtime block must keep the unknown/placeholder behaviour
        var genericState = com.chemical.ChemicalRegistries.GENERIC_APPARATUS_BLOCK.get()
                .defaultBlockState();
        VesselBlockEntity generic = new VesselBlockEntity(pos.offset(0, 0, 6), genericState);
        boolean genericOk;
        try
        {
            generic.load(new CompoundTag());
            genericOk = generic.getApparatusId().isEmpty() && !generic.isTypeKnown()
                    && generic.getVesselType() == null && generic.getTypeOrPlaceholder() != null
                    && generic.behaviorIds() != null;
        }
        catch (RuntimeException e)
        {
            genericOk = false;
        }
        check("generic apparatus with empty NBT stays unknown without throwing", genericOk);
    }

    /**
     * Assay, compressed pressure and dissolved solids are part of the container
     * state: a reload may not silently upgrade every reagent to 100 % pure.
     */
    private static void assayAndPressureRoundTrip(ServerLevel level)
    {
        var original = new com.chemical.container.SimpleChemicalContainer(1000);
        original.insert("nitric_acid", 100.0);
        original.setPurity("nitric_acid", 0.68);
        original.insert("potassium_nitrate", 20.0);
        original.setDissolved("potassium_nitrate", true);
        original.setPressureBoostKpa(150.0);
        original.setTemperature(42.0);
        CompoundTag tag = original.serializeNBT();

        var reloaded = new com.chemical.container.SimpleChemicalContainer(1000);
        reloaded.deserializeNBT(tag);
        check("assay survives container NBT (" + String.format("%.2f", reloaded.getPurity("nitric_acid")) + ")",
                Math.abs(reloaded.getPurity("nitric_acid") - 0.68) < 1e-6);
        check("compressor pressure survives container NBT",
                Math.abs(reloaded.getPressureBoostKpa() - 150.0) < 1e-6);
        check("dissolved state survives container NBT", reloaded.isDissolved("potassium_nitrate"));
        check("temperature survives container NBT",
                Math.abs(reloaded.getTemperature() - 42.0) < 1e-6);

        // inserting more of the same substance is a weighted mean, not a division
        var mixing = new com.chemical.container.SimpleChemicalContainer(1000);
        mixing.insert("ethanol", 100.0);
        mixing.setPurity("ethanol", 0.5);
        mixing.insert("ethanol", 100.0);
        check("adding pure material raises the assay to the weighted mean ("
                        + String.format("%.2f", mixing.getPurity("ethanol")) + ")",
                Math.abs(mixing.getPurity("ethanol") - 0.75) < 1e-6);
    }

    /** Pouring keeps the assay of the source instead of upgrading it to 100 %. */
    private static void purityCarriesThroughPour()
    {
        var source = new com.chemical.container.SimpleChemicalContainer(500);
        source.insert("hydrochloric_acid", 200.0);
        source.setPurity("hydrochloric_acid", 0.2);
        var target = new com.chemical.container.SimpleChemicalContainer(1000);
        double moved = ContainerTransfer.move(source, target, false);
        check("impure acid pours " + String.format("%.1f", moved) + " g",
                moved > 190.0);
        check("poured acid keeps its 20 % assay ("
                        + String.format("%.2f", target.getPurity("hydrochloric_acid")) + ")",
                Math.abs(target.getPurity("hydrochloric_acid") - 0.2) < 1e-6);

        // mixing with an existing batch is a mass-weighted mean
        var second = new com.chemical.container.SimpleChemicalContainer(1000);
        second.insert("sulfuric_acid", 100.0);
        second.setPurity("sulfuric_acid", 0.6);
        var more = new com.chemical.container.SimpleChemicalContainer(500);
        more.insert("sulfuric_acid", 100.0);
        more.setPurity("sulfuric_acid", 0.2);
        ContainerTransfer.move(more, second, false);
        check("mixed assay is the mass weighted mean ("
                        + String.format("%.3f", second.getPurity("sulfuric_acid")) + ")",
                Math.abs(second.getPurity("sulfuric_acid") - 0.4) < 1e-3);
    }

    /** Breaking a vessel must give the apparatus back with its contents. */
    private static void brokenVesselKeepsItsContents(ServerLevel level)
    {
        BlockPos pos = new BlockPos(4, 80, 0);
        while (!level.getBlockState(pos).isAir() && pos.getY() < 200) pos = pos.above();
        level.setBlockAndUpdate(pos, com.chemical.ChemicalRegistries.VESSEL_BLOCKS.get("beaker")
                .get().defaultBlockState());
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel))
        {
            check("drop-test vessel placed", false);
            return;
        }
        vessel.getContainer().insert("water", 123.0);
        var state = level.getBlockState(pos);
        var params = new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
                .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN,
                        net.minecraft.world.phys.Vec3.atCenterOf(pos))
                .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL,
                        ItemStack.EMPTY)
                .withOptionalParameter(
                        net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY, vessel);
        var drops = state.getDrops(params);
        check("breaking a vessel drops exactly one item (" + drops.size() + ")", drops.size() == 1);
        if (drops.size() != 1) return;
        ItemStack drop = drops.get(0);
        check("the dropped vessel is the same apparatus",
                drop.getItem() == state.getBlock().asItem());
        var cap = drop.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
        check("the dropped vessel keeps its contents ("
                        + (cap == null ? "no capability" : String.format("%.1f g", cap.getMass("water"))) + ")",
                cap != null && Math.abs(cap.getMass("water") - 123.0) < 1e-6);
        level.removeBlock(pos, false);
    }

    /** Breaking a pipe / jacket / pump keeps the fluid it held (item NBT). */
    private static void blockDropsKeepFluids(ServerLevel level)
    {
        BlockPos pos = new BlockPos(8, 80, 0);
        while (!level.getBlockState(pos).isAir() && pos.getY() < 200) pos = pos.above();
        level.setBlockAndUpdate(pos, com.chemical.ChemicalRegistries.PIPE_BLOCKS.get(0).get()
                .defaultBlockState());
        if (!(level.getBlockEntity(pos) instanceof com.chemical.blockentity.PipeBlockEntity pipe))
        {
            check("drop-test pipe placed", false);
            return;
        }
        pipe.getBuffer().insert("water", 40.0);
        var state = level.getBlockState(pos);
        var params = new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
                .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN,
                        net.minecraft.world.phys.Vec3.atCenterOf(pos))
                .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL,
                        ItemStack.EMPTY)
                .withOptionalParameter(
                        net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY, pipe);
        var drops = state.getDrops(params);
        check("breaking a pipe drops one item (" + drops.size() + ")", drops.size() == 1);
        if (drops.size() != 1) return;
        var bufferTag = drops.get(0).getTagElement("buffer");
        check("the dropped pipe carries its buffer", bufferTag != null);

        BlockPos second = pos.east();
        level.setBlockAndUpdate(second, state);
        if (level.getBlockEntity(second) instanceof com.chemical.blockentity.PipeBlockEntity restored)
        {
            restored.loadFromItem(bufferTag);
            check("placing the pipe restores the buffer ("
                            + String.format("%.1f", restored.getBuffer().getMass("water")) + " mL)",
                    Math.abs(restored.getBuffer().getMass("water") - 40.0) < 1e-6);
        }
        level.removeBlock(pos, false);
        level.removeBlock(second, false);
    }

    /** The cooling jacket accepts coolant from a water container (documented "pour in"). */
    private static void jacketAcceptsCoolantFromContainer(ServerLevel level)
    {
        BlockPos pos = new BlockPos(12, 80, 0);
        while (!level.getBlockState(pos).isAir() && pos.getY() < 200) pos = pos.above();
        level.setBlockAndUpdate(pos,
                com.chemical.ChemicalRegistries.COOLING_JACKET_BLOCK.get().defaultBlockState());
        if (!(level.getBlockEntity(pos)
                instanceof com.chemical.blockentity.CoolingJacketBlockEntity jacket))
        {
            check("pour-test jacket placed", false);
            return;
        }
        var fake = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        ItemStack bottle = ContainerItemBehavior.makeStack("reagent_bottle", 500);
        var container = bottle.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
        if (container == null)
        {
            check("pour-test bottle has a container", false);
            return;
        }
        container.insert("water", 200.0);
        fake.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, bottle);
        var hit = new net.minecraft.world.phys.BlockHitResult(
                net.minecraft.world.phys.Vec3.atCenterOf(pos),
                net.minecraft.core.Direction.UP, pos, false);
        var jacketState = level.getBlockState(pos);
        jacketState.use(level, fake, net.minecraft.world.InteractionHand.MAIN_HAND, hit);
        check("a water container fills the cooling jacket ("
                        + String.format("%.1f", jacket.getCoolant().getMass("water")) + " mL)",
                jacket.getCoolant().getMass("water") > 150.0);
        level.removeBlock(pos, false);
    }

    // -------------------------------------------- burette / mounted filters ----

    /** A free column at the container test height (y = 80). */
    private static BlockPos clearColumn(ServerLevel level, int x)
    {
        BlockPos pos = new BlockPos(x, 80, 0);
        while (!level.getBlockState(pos).isAir() && pos.getY() < 200) pos = pos.above();
        return pos;
    }

    private static BlockPos placeBeaker(ServerLevel level, int x)
    {
        BlockPos pos = clearColumn(level, x);
        level.setBlockAndUpdate(pos, com.chemical.ChemicalRegistries.VESSEL_BLOCKS.get("beaker")
                .get().defaultBlockState());
        return pos;
    }

    private static com.chemical.container.IChemicalContainer containerOf(ItemStack stack)
    {
        return stack.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
    }

    private static double massOf(ItemStack stack, String substanceId)
    {
        var container = containerOf(stack);
        return container == null ? -1 : container.getMass(substanceId);
    }

    private static double volumeOf(ItemStack stack, String substanceId)
    {
        var container = containerOf(stack);
        return container == null ? -1 : container.getVolume(substanceId);
    }

    /** Right-clicks a placed block with the held item, like a server player. */
    private static net.minecraft.world.InteractionResult useOnBlock(ServerLevel level, Player player,
                                                                    BlockPos pos, ItemStack held)
    {
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        return level.getBlockState(pos).use(level, player, InteractionHand.MAIN_HAND, hit);
    }

    /**
     * B1 regression: a burette is a PLACEABLE apparatus, so its item is a
     * VesselItem (never a GlasswareItem). The 1 mL titration branch used to
     * test the item class, so a filled burette item poured all of its contents
     * in one go and the titrate / pH / endpoint feedback never appeared.
     */
    private static void buretteTitration(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = placeBeaker(level, 24);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check("titration beaker placed", false);
            return;
        }

        ItemStack burette = ContainerItemBehavior.makeStack("burette", 50);
        var buretteContainer = containerOf(burette);
        check("a burette item is a placeable VesselItem with a container",
                burette.getItem() instanceof com.chemical.item.VesselItem && buretteContainer != null);
        if (buretteContainer == null) return;
        buretteContainer.insert("water", 20.0);

        useOnBlock(level, player, pos, burette);

        double added = beaker.getContainer().getVolume("water");
        check("a filled burette adds ~1 mL per use (" + String.format("%.2f", added) + " mL, not 20)",
                Math.abs(added - 1.0) < 0.02);
        double left = massOf(player.getItemInHand(InteractionHand.MAIN_HAND), "water");
        check("the burette keeps the rest (" + String.format("%.2f", left) + " g of 20 g)",
                Math.abs(left - 19.0) < 0.02);
        double leftVolume = volumeOf(player.getItemInHand(InteractionHand.MAIN_HAND), "water");
        check("the burette NBT holds ~19 mL after the step ("
                        + String.format("%.2f", leftVolume) + " mL)",
                Math.abs(leftVolume - 19.0) < 0.02);

        // an EMPTY burette is a container, so it must not short-circuit to
        // placement any more: on an empty vessel handle() returns PASS instead
        // (B6), and the block item still places (checked below)
        ItemStack emptyBurette = ContainerItemBehavior.makeStack("burette", 50);
        check("an empty burette no longer yields at the placement gate",
                !com.chemical.interaction.VesselInteractions.yieldsToPlacement(emptyBurette,
                        containerOf(emptyBurette)));
        check("a filled burette item does not yield to placement",
                !com.chemical.interaction.VesselInteractions.yieldsToPlacement(burette, buretteContainer));

        BlockPos support = clearColumn(level, 25);
        level.setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
        player.setItemInHand(InteractionHand.MAIN_HAND, emptyBurette);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(support).add(0.0, 0.5, 0.0),
                Direction.UP, support, false);
        emptyBurette.getItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        var placedState = level.getBlockState(support.above());
        boolean placedBurette = placedState.getBlock()
                == com.chemical.ChemicalRegistries.VESSEL_BLOCKS.get("burette").get();
        check("an empty burette still places as a block", placedBurette);
        if (placedBurette && level.getBlockEntity(support.above()) instanceof VesselBlockEntity placedVessel)
            check("the placed burette keeps its apparatus id ('" + placedVessel.getApparatusId() + "')",
                    "burette".equals(placedVessel.getApparatusId()));
    }

    /**
     * B1 regression: acid burettes reject bases and alkali burettes reject
     * acids. The incompatibility check has to run for the VesselItem too,
     * otherwise the wrong burette silently receives the reagent.
     */
    private static void buretteIncompatibility(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        checkBuretteRefusal(level, player, "acid_burette", "sodium_hydroxide", 26);
        checkBuretteRefusal(level, player, "alkali_burette", "hydrochloric_acid", 27);

        // control: the same acid burette does titrate an acid in 1 mL steps
        BlockPos pos = placeBeaker(level, 28);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check("acid titration beaker placed", false);
            return;
        }
        ItemStack acidBurette = ContainerItemBehavior.makeStack("acid_burette", 50);
        var acid = containerOf(acidBurette);
        if (acid == null)
        {
            check("acid burette has a container", false);
            return;
        }
        acid.insert("hydrochloric_acid", 20.0);
        useOnBlock(level, player, pos, acidBurette);
        double added = beaker.getContainer().getVolume("hydrochloric_acid");
        check("an acid burette still titrates acid in 1 mL steps ("
                        + String.format("%.2f", added) + " mL)",
                Math.abs(added - 1.0) < 0.02);
        double left = massOf(player.getItemInHand(InteractionHand.MAIN_HAND), "hydrochloric_acid");
        check("the acid burette keeps 18.82 g after one HCl step ("
                        + String.format("%.2f", left) + " g)",
                Math.abs(left - 18.82) < 0.02);
    }

    private static void checkBuretteRefusal(ServerLevel level, Player player, String apparatusId,
                                            String substance, int x)
    {
        BlockPos pos = placeBeaker(level, x);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check(apparatusId + " refusal beaker placed", false);
            return;
        }
        ItemStack burette = ContainerItemBehavior.makeStack(apparatusId, 50);
        var container = containerOf(burette);
        if (container == null)
        {
            check(apparatusId + " has a container", false);
            return;
        }
        container.insert(substance, 20.0);
        useOnBlock(level, player, pos, burette);
        check(apparatusId + " refuses " + substance + " (vessel stays empty)",
                beaker.getContainer().isEmpty());
        double left = massOf(player.getItemInHand(InteractionHand.MAIN_HAND), substance);
        check(apparatusId + " keeps all of its " + substance + " ("
                        + String.format("%.2f", left) + " g)",
                left > 19.99);
    }

    /** B1 control: other filled placeable containers still pour everything. */
    private static void reagentBottleStillPours(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = placeBeaker(level, 29);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check("pour control beaker placed", false);
            return;
        }
        ItemStack bottle = ContainerItemBehavior.makeStack("reagent_bottle", 500);
        var bottleContainer = containerOf(bottle);
        if (bottleContainer == null)
        {
            check("pour control bottle has a container", false);
            return;
        }
        bottleContainer.insert("water", 20.0);
        useOnBlock(level, player, pos, bottle);
        double poured = beaker.getContainer().getVolume("water");
        check("a filled reagent bottle still pours everything ("
                        + String.format("%.2f", poured) + " mL)",
                Math.abs(poured - 20.0) < 0.02);
        var remaining = containerOf(player.getItemInHand(InteractionHand.MAIN_HAND));
        check("the reagent bottle is empty after pouring", remaining != null && remaining.isEmpty());
    }

    // ------------------------------- B6 scoop / B8 indicators / B7 funnel ----

    private static double totalMass(com.chemical.container.IChemicalContainer container)
    {
        double total = 0;
        for (double mass : container.getContents().values()) total += mass;
        return total;
    }

    /**
     * B6: every natural liquid container item (bottle, pipette, ...) is a
     * placeable VesselItem, and the old yieldsToPlacement gate turned an empty
     * bottle on a filled vessel into block placement. An empty container must
     * scoop now, conserving mass.
     */
    private static void emptyContainerScoops(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = placeBeaker(level, 31);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check("B6 scoop beaker placed", false);
            return;
        }
        beaker.getContainer().insert("water", 120.0);
        ItemStack bottle = ContainerItemBehavior.makeStack("reagent_bottle", 500);
        var bottleContainer = containerOf(bottle);
        check("B6: an empty reagent bottle is a VesselItem with a container",
                bottle.getItem() instanceof com.chemical.item.VesselItem
                        && bottleContainer != null && bottleContainer.isEmpty());
        var result = useOnBlock(level, player, pos, bottle);
        ItemStack held = player.getItemInHand(InteractionHand.MAIN_HAND);
        double scooped = massOf(held, "water");
        double left = beaker.getContainer().getMass("water");
        check("B6: an empty bottle scoops a filled vessel ("
                        + String.format("%.1f", scooped) + " g in the bottle, "
                        + String.format("%.1f", left) + " g left)",
                Math.abs(scooped - 120.0) < 1e-6 && left < 1e-6);
        check("B6: scooping conserves mass (" + String.format("%.1f", scooped + left) + " g of 120 g)",
                Math.abs(scooped + left - 120.0) < 1e-6);
        check("B6: the scoop result is SUCCESS",
                result == net.minecraft.world.InteractionResult.SUCCESS);
    }

    /**
     * B6: an empty container on an empty vessel has nothing to scoop, so the
     * block must return PASS and vanilla placement must still work. Sneak +
     * empty hand keeps toggling the seal.
     */
    private static void emptyContainerOnEmptyVesselPlaces(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = placeBeaker(level, 32);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check("B6 placement beaker placed", false);
            return;
        }
        ItemStack bottle = ContainerItemBehavior.makeStack("reagent_bottle", 500);
        var result = useOnBlock(level, player, pos, bottle);
        check("B6: an empty container on an empty vessel returns PASS",
                result == net.minecraft.world.InteractionResult.PASS);
        check("B6: the fall-through changes nothing",
                beaker.getContainer().isEmpty() && containerOf(bottle).isEmpty());

        // vanilla placement still runs after the PASS (as VesselBlock.use -> PASS does)
        BlockPos support = clearColumn(level, 33);
        level.setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
        player.setItemInHand(InteractionHand.MAIN_HAND, bottle);
        BlockHitResult hit = new BlockHitResult(
                Vec3.atCenterOf(support).add(0.0, 0.5, 0.0), Direction.UP, support, false);
        bottle.getItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        var placedState = level.getBlockState(support.above());
        check("B6: the empty bottle still places as a block after the PASS",
                placedState.getBlock() == com.chemical.ChemicalRegistries.VESSEL_BLOCKS
                        .get("reagent_bottle").get());

        boolean wasSealed = beaker.getContainer().isSealed();
        player.setShiftKeyDown(true);
        var sealResult = useOnBlock(level, player, pos, ItemStack.EMPTY);
        player.setShiftKeyDown(false);
        check("B6: sneak + empty hand still toggles the seal",
                sealResult == net.minecraft.world.InteractionResult.SUCCESS
                        && beaker.getContainer().isSealed() != wasSealed);
    }

    /**
     * B6: a pipette is a 25 mL VesselItem, so an empty one must scoop exactly
     * its capacity instead of placing a block or scooping everything.
     */
    private static void pipetteScoopsItsCapacity(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = placeBeaker(level, 34);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check("B6 pipette beaker placed", false);
            return;
        }
        beaker.getContainer().insert("water", 120.0);
        ItemStack pipette = ContainerItemBehavior.makeStack("pipette", 25);
        check("B6: the pipette item is a 25 mL VesselItem",
                pipette.getItem() instanceof com.chemical.item.VesselItem
                        && containerOf(pipette) != null && containerOf(pipette).getCapacity() == 25);
        useOnBlock(level, player, pos, pipette);
        double scooped = massOf(player.getItemInHand(InteractionHand.MAIN_HAND), "water");
        double left = beaker.getContainer().getMass("water");
        check("B6: the pipette scoops exactly 25 g (" + String.format("%.2f", scooped) + " g)",
                Math.abs(scooped - 25.0) < 1e-6);
        check("B6: the beaker keeps 95 g (" + String.format("%.2f", left) + " g)",
                Math.abs(left - 95.0) < 1e-6);
    }

    /**
     * B6: the separating funnel's densest-layer draw was dead because no item
     * could reach the scoop branch; it must draw the water (density 1.0) and
     * leave the lighter ethanol (0.789) behind.
     */
    private static void separatingFunnelDrawsDensest(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = clearColumn(level, 35);
        level.setBlockAndUpdate(pos, com.chemical.ChemicalRegistries.VESSEL_BLOCKS
                .get("separating_funnel").get().defaultBlockState());
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity funnel))
        {
            check("B6 separating funnel placed", false);
            return;
        }
        check("B6: the separating funnel carries the SEPARATES flag",
                funnel.getVesselType() != null && funnel.getVesselType().hasFlag("SEPARATES"));
        funnel.getContainer().insert("water", 100.0);
        funnel.getContainer().insert("ethanol", 100.0);
        ItemStack bottle = ContainerItemBehavior.makeStack("reagent_bottle", 500);
        useOnBlock(level, player, pos, bottle);
        ItemStack held = player.getItemInHand(InteractionHand.MAIN_HAND);
        double water = massOf(held, "water");
        double ethanol = massOf(held, "ethanol");
        check("B6: the separating funnel draws the densest layer first ("
                        + String.format("%.1f", water) + " g water / "
                        + String.format("%.1f", ethanol) + " g ethanol in the bottle)",
                Math.abs(water - 100.0) < 1e-6 && ethanol < 1e-6);
        check("B6: the separating funnel keeps the lighter layer ("
                        + String.format("%.1f", funnel.getContainer().getMass("ethanol")) + " g ethanol)",
                Math.abs(funnel.getContainer().getMass("ethanol") - 100.0) < 1e-6
                        && funnel.getContainer().getMass("water") < 1e-6);
    }

    /**
     * B8: phenolphthalein / methyl orange are placeable VesselItems, so the old
     * GlasswareItem gate made the pH branch unreachable. They must test the pH
     * (SUCCESS, no transfer) instead of pouring or placing, and litmus paper
     * (handheld glassware) must keep working.
     */
    private static void indicatorDroppersTestPh(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = placeBeaker(level, 36);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check("B8 indicator beaker placed", false);
            return;
        }
        beaker.getContainer().insert("water", 100.0);
        beaker.getContainer().insert("hydrochloric_acid", 10.0);
        for (String id : new String[]{"phenolphthalein", "methyl_orange"})
        {
            ItemStack dropper = ContainerItemBehavior.makeStack(id, 20);
            check("B8: " + id + " is a placeable VesselItem",
                    dropper.getItem() instanceof com.chemical.item.VesselItem);
            check("B8: indicator data for " + id + " is loaded",
                    com.chemical.chemistry.Indicators.get(id).isPresent());
            double before = totalMass(beaker.getContainer());
            var result = useOnBlock(level, player, pos, dropper);
            var container = containerOf(player.getItemInHand(InteractionHand.MAIN_HAND));
            check("B8: " + id + " runs the pH branch (SUCCESS)",
                    result == net.minecraft.world.InteractionResult.SUCCESS);
            check("B8: " + id + " moves no liquid (vessel still "
                            + String.format("%.1f", beaker.getContainer().getMass("water")) + " g water)",
                    Math.abs(totalMass(beaker.getContainer()) - before) < 1e-9);
            check("B8: " + id + " is still empty after the test",
                    container != null && container.isEmpty());
        }

        // control: litmus paper is handheld glassware and must keep working
        ItemStack litmus = ContainerItemBehavior.makeStack("litmus_paper", 0);
        double before = totalMass(beaker.getContainer());
        var result = useOnBlock(level, player, pos, litmus);
        check("B8: litmus paper still runs the pH branch (SUCCESS)",
                result == net.minecraft.world.InteractionResult.SUCCESS);
        check("B8: litmus paper moves no liquid",
                Math.abs(totalMass(beaker.getContainer()) - before) < 1e-9);
    }

    /**
     * P1.5d: the migrated recipes produce the family item with the legacy
     * variant in NBT ({@code chemical:gauge + apparatus_variant:"thermometer"},
     * {@code chemical:indicator + apparatus_variant:"litmus_paper"}). The
     * interaction branches must resolve that variant again, otherwise a freshly
     * crafted thermometer mounts as "gauge" and the redstone / pH branches stay
     * unreachable.
     */
    private static void variantCraftResultsInteract(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        var thermometerRecipe = level.getRecipeManager().byKey(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("chemical", "thermometer"));
        ItemStack thermometer = thermometerRecipe
                .map(recipe -> recipe.getResultItem(level.registryAccess()))
                .orElse(ItemStack.EMPTY);
        check("P1.5d: thermometer recipe yields chemical:gauge + variant thermometer",
                !thermometer.isEmpty()
                        && thermometer.is(com.chemical.ChemicalRegistries.apparatusItem("gauge"))
                        && "thermometer".equals(
                                com.chemical.item.GenericApparatusItem.variantOf(thermometer)));

        BlockPos pos = placeBeaker(level, 38);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel))
        {
            check("P1.5d thermometer vessel placed", false);
            return;
        }
        var mounted = useOnBlock(level, player, pos, thermometer.copy());
        check("P1.5d: the crafted gauge item mounts as a thermometer (attachments="
                        + vessel.getAttachments() + ")",
                mounted == net.minecraft.world.InteractionResult.SUCCESS
                        && vessel.getAttachments().contains("thermometer"));
        vessel.getContainer().setTemperature(120.0);
        check("P1.5d: the mounted thermometer drives the redstone output ("
                        + vessel.thermometerOutput() + ")",
                vessel.hasAttachment("thermometer") && vessel.thermometerOutput() > 0);
        check("P1.5d: a family id attachment resolves to its base variant (gauge matches "
                        + "thermometer, hydrometer does not)",
                com.chemical.apparatus.ApparatusRegistry.sameVariant("gauge", "thermometer")
                        && !com.chemical.apparatus.ApparatusRegistry.sameVariant("hydrometer", "thermometer"));

        BlockPos litmusPos = placeBeaker(level, 39);
        if (!(level.getBlockEntity(litmusPos) instanceof VesselBlockEntity litmusVessel))
        {
            check("P1.5d litmus vessel placed", false);
            return;
        }
        litmusVessel.getContainer().insert("water", 100.0);
        var litmusRecipe = level.getRecipeManager().byKey(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("chemical", "litmus_paper"));
        ItemStack litmus = litmusRecipe
                .map(recipe -> recipe.getResultItem(level.registryAccess()))
                .orElse(ItemStack.EMPTY);
        check("P1.5d: litmus recipe yields chemical:indicator + variant litmus_paper",
                !litmus.isEmpty()
                        && litmus.is(com.chemical.ChemicalRegistries.apparatusItem("indicator"))
                        && "litmus_paper".equals(
                                com.chemical.item.GenericApparatusItem.variantOf(litmus)));
        double before = totalMass(litmusVessel.getContainer());
        var phResult = useOnBlock(level, player, litmusPos, litmus.copy());
        check("P1.5d: the crafted family litmus paper runs the pH branch (SUCCESS)",
                phResult == net.minecraft.world.InteractionResult.SUCCESS);
        check("P1.5d: the crafted litmus paper moves no liquid",
                Math.abs(totalMass(litmusVessel.getContainer()) - before) < 1e-9);
    }

    /**
     * V19-01: the cooling jacket was previously creative-only. The recipe must
     * load as a 3x3 shaped recipe using the documented six copper ingots and
     * three iron ingots, and its result must be the registered block item.
     */
    private static void v19CoolingJacketRecipe(ServerLevel level)
    {
        var recipe = level.getRecipeManager().byKey(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("chemical", "cooling_jacket"));
        ItemStack result = recipe
                .map(r -> r.getResultItem(level.registryAccess()))
                .orElse(ItemStack.EMPTY);
        check("V19-01: cooling_jacket recipe loads and yields chemical:cooling_jacket",
                recipe.isPresent() && !result.isEmpty()
                        && result.is(com.chemical.ChemicalRegistries.COOLING_JACKET_ITEM.get()));
        check("V19-01: cooling_jacket recipe is a 6 copper + 3 iron shaped grid",
                recipe.filter(r -> r instanceof net.minecraft.world.item.crafting.ShapedRecipe)
                        .map(r -> {
                            var shaped = (net.minecraft.world.item.crafting.ShapedRecipe) r;
                            int copper = 0;
                            int iron = 0;
                            for (var ingredient : shaped.getIngredients())
                            {
                                for (var stack : ingredient.getItems())
                                {
                                    var key = net.minecraft.core.registries.BuiltInRegistries.ITEM
                                            .getKey(stack.getItem());
                                    if (key == null || !"minecraft".equals(key.getNamespace())) continue;
                                    if ("copper_ingot".equals(key.getPath())) copper++;
                                    if ("iron_ingot".equals(key.getPath())) iron++;
                                }
                            }
                            return copper == 6 && iron == 3;
                        }).orElse(false));
    }

    /**
     * P5.3b: the three indicator dye recipes consume the family item
     * {@code chemical:indicator} with the variant NBT through Forge's strict
     * {@code forge:nbt} ingredient. Successful parsing at runtime proves that
     * Forge 1.20.1 shapeless recipes accept the custom ingredient type; the
     * match/reject pair proves the variant is actually required (the legacy
     * variant item ids are gone from the ingredient list).
     */
    private static void p53bIndicatorDyeRecipes(ServerLevel level)
    {
        String[][] recipes = {
                {"pink_wool_from_phenolphthalein", "phenolphthalein", "minecraft:pink_wool"},
                {"orange_wool_from_methyl_orange", "methyl_orange", "minecraft:orange_wool"},
                {"blue_wool_from_litmus_paper", "litmus_paper", "minecraft:blue_wool"},
        };
        net.minecraft.world.item.Item indicator =
                com.chemical.ChemicalRegistries.apparatusItem("indicator");
        if (indicator == null)
        {
            check("P5.3b: chemical:indicator is registered", false);
            return;
        }
        for (String[] entry : recipes)
        {
            String id = entry[0];
            var found = level.getRecipeManager().byKey(
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("chemical", id));
            boolean loaded = false;
            boolean strict = false;
            boolean resultOk = false;
            boolean matchesVariant = false;
            boolean rejectsOtherVariant = false;
            if (found.isPresent())
            {
                var recipe = found.get();
                loaded = recipe instanceof net.minecraft.world.item.crafting.ShapelessRecipe;
                net.minecraft.world.item.ItemStack expected =
                        new net.minecraft.world.item.ItemStack(indicator);
                expected.getOrCreateTag().putString("apparatus_variant", entry[1]);
                net.minecraft.world.item.ItemStack other =
                        new net.minecraft.world.item.ItemStack(indicator);
                other.getOrCreateTag().putString("apparatus_variant",
                        "litmus_paper".equals(entry[1]) ? "phenolphthalein" : "litmus_paper");
                for (var ingredient : recipe.getIngredients())
                {
                    if (ingredient instanceof net.minecraftforge.common.crafting.StrictNBTIngredient)
                    {
                        strict = true;
                        matchesVariant |= ingredient.test(expected);
                        rejectsOtherVariant |= !ingredient.test(other);
                    }
                }
                var result = recipe.getResultItem(level.registryAccess());
                net.minecraft.world.item.Item expectedResult =
                        net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                                net.minecraft.resources.ResourceLocation.tryParse(entry[2]));
                resultOk = !result.isEmpty() && result.getCount() == 1
                        && result.is(expectedResult);
            }
            check("P5.3b: " + id
                            + " loads as a shapeless recipe with a strict forge:nbt indicator",
                    loaded && strict);
            check("P5.3b: " + id
                            + " matches apparatus_variant " + entry[1]
                            + " and rejects another variant",
                    matchesVariant && rejectsOtherVariant);
            check("P5.3b: " + id + " returns 1x " + entry[2], resultOk);
        }

        boolean legacyFree = true;
        for (var recipe : level.getRecipeManager().getRecipes())
        {
            for (var ingredient : recipe.getIngredients())
            {
                for (var stack : ingredient.getItems())
                {
                    var key = net.minecraft.core.registries.BuiltInRegistries.ITEM
                            .getKey(stack.getItem());
                    if (key != null && "chemical".equals(key.getNamespace())
                            && ("phenolphthalein".equals(key.getPath())
                            || "methyl_orange".equals(key.getPath())
                            || "litmus_paper".equals(key.getPath())))
                        legacyFree = false;
                }
            }
        }
        check("P5.3b: no loaded recipe still consumes a legacy indicator item id", legacyFree);
    }

    /**
     * B7: charging a mounted dropping funnel through the bottle-use path must
     * drip the reagent into the vessel and keep the funnel mounted. The
     * reservoir must also survive break + re-place and a sneak detach (the
     * paths that could make the live client report attachments:[] with an
     * empty reservoir and an unchanged vessel mass).
     */
    private static void droppingFunnelChargedThroughBottle(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = placeBeaker(level, 37);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel))
        {
            check("B7 funnel beaker placed", false);
            return;
        }
        ItemStack funnel = ContainerItemBehavior.makeStack("drop_funnel", 100);
        check("B7: the drop funnel is an ATTACH glassware item",
                funnel.getItem() instanceof com.chemical.item.GlasswareItem glass
                        && glass.getType().hasFlag("ATTACH"));
        useOnBlock(level, player, pos, funnel);
        check("B7: the drop funnel mounts on the vessel neck (attachments="
                + vessel.getAttachments() + ")", vessel.getAttachments().contains("drop_funnel"));

        ItemStack bottle = ContainerItemBehavior.makeStack("reagent_bottle", 500);
        var bottleContainer = containerOf(bottle);
        if (bottleContainer == null)
        {
            check("B7: the charging bottle has a container", false);
            return;
        }
        bottleContainer.insert("water", 50.0);
        useOnBlock(level, player, pos, bottle);
        double charged = vessel.getDosingBuffer().getMass("water");
        check("B7: pouring into the funnel charges the dosing buffer ("
                        + String.format("%.1f", charged) + " g)",
                Math.abs(charged - 50.0) < 1e-6);
        check("B7: the bottle is empty and the vessel is not filled directly",
                containerOf(player.getItemInHand(InteractionHand.MAIN_HAND)).isEmpty()
                        && vessel.getContainer().isEmpty());
        for (int tick = 0; tick < 20; tick++)
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), vessel);
        check("B7: 20 ticks dose the charge into the vessel ("
                        + String.format("%.1f", vessel.getContainer().getMass("water")) + " g)",
                Math.abs(vessel.getContainer().getMass("water") - 50.0) < 1e-6);
        check("B7: the dosing buffer is empty after the dose", vessel.getDosingBuffer().isEmpty());
        check("B7: the funnel is still mounted after the dose (attachments="
                + vessel.getAttachments() + ")", vessel.getAttachments().contains("drop_funnel"));

        // a charged reservoir must survive dismantling: it is written into the
        // vessel item and adopted again on placement
        vessel.getDosingBuffer().insert("water", 40.0);
        ItemStack vesselItem = com.chemical.ChemicalRegistries.apparatusStack("beaker", 500);
        vessel.saveToItem(vesselItem);
        VesselBlockEntity restored = new VesselBlockEntity(pos.east(), level.getBlockState(pos));
        restored.loadFromItem(vesselItem);
        check("B7: a charged funnel keeps its reservoir through break + re-place ("
                        + String.format("%.1f", restored.getDosingBuffer().getMass("water")) + " g)",
                Math.abs(restored.getDosingBuffer().getMass("water") - 40.0) < 1e-6);

        // ... and through a sneak detach: the reagent goes into the dropped item
        player.setShiftKeyDown(true);
        var detachResult = useOnBlock(level, player, pos, ItemStack.EMPTY);
        player.setShiftKeyDown(false);
        double detached = -1;
        var funnelItem = com.chemical.ChemicalRegistries.apparatusItem("drop_funnel");
        for (ItemStack stack : player.getInventory().items)
            if (stack.getItem() == funnelItem)
            {
                var container = containerOf(stack);
                detached = container == null ? -1 : container.getMass("water");
            }
        check("B7: detaching a charged funnel keeps the reservoir in the item ("
                        + String.format("%.1f", detached) + " g)",
                detachResult == net.minecraft.world.InteractionResult.SUCCESS
                        && Math.abs(detached - 40.0) < 1e-6);
    }

    /**
     * B4 regression: the fritted filters have no capacity, so they register as
     * handheld glassware. Without the ATTACH flag the mount branch ignored
     * them and holding / right-clicking one did nothing at all.
     */
    /**
     * Amount chooser: pouring a chosen volume must move exactly that much,
     * clamp to the held volume and the vessel's free volume, keep the assay and
     * split a mixture proportionally (the screen only asks for millilitres).
     */
    private static void pourAmounts(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = placeBeaker(level, 40);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check("pour-amount beaker placed", false);
            return;
        }
        ItemStack bottle = com.chemical.util.ContainerItemBehavior.makeStack("reagent_bottle", 500);
        var bottleContainer = containerOf(bottle);
        if (bottleContainer == null)
        {
            check("pour-amount bottle has a container", false);
            return;
        }
        bottleContainer.insert("water", 100.0);
        bottleContainer.setPurity("water", 0.5);
        player.setItemInHand(InteractionHand.MAIN_HAND, bottle);

        double moved = com.chemical.interaction.VesselInteractions.pourMillilitres(
                level, pos, player, InteractionHand.MAIN_HAND, 30.0);
        double poured = beaker.getContainer().getVolume("water");
        check("a chosen pour moves exactly 30 mL (" + String.format("%.2f", poured) + " mL)",
                Math.abs(poured - 30.0) < 0.05 && Math.abs(moved - 30.0) < 0.05);
        check("the held bottle keeps the rest (" + String.format("%.2f", massOf(bottle, "water"))
                        + " g of 100 g)",
                Math.abs(massOf(bottle, "water") - 70.0) < 0.05);
        check("the chosen pour carries the assay (0.5)",
                Math.abs(beaker.getContainer().getPurity("water") - 0.5) < 1e-6);

        com.chemical.interaction.VesselInteractions.pourMillilitres(
                level, pos, player, InteractionHand.MAIN_HAND, 5000.0);
        check("pouring more than held clamps to the remaining volume ("
                        + String.format("%.2f", beaker.getContainer().getVolume("water")) + " mL)",
                Math.abs(beaker.getContainer().getVolume("water") - 100.0) < 0.1
                        && massOf(bottle, "water") < 1e-6);

        BlockPos pos2 = placeBeaker(level, 41);
        if (level.getBlockEntity(pos2) instanceof VesselBlockEntity nearlyFull)
        {
            nearlyFull.getContainer().insert("water", 480.0);
            ItemStack bottle2 = com.chemical.util.ContainerItemBehavior.makeStack("reagent_bottle", 500);
            var c2 = containerOf(bottle2);
            if (c2 != null) c2.insert("water", 100.0);
            player.setItemInHand(InteractionHand.MAIN_HAND, bottle2);
            com.chemical.interaction.VesselInteractions.pourMillilitres(
                    level, pos2, player, InteractionHand.MAIN_HAND, 50.0);
            check("a chosen pour clamps to the vessel's free volume (20 mL, got "
                            + String.format("%.2f", nearlyFull.getContainer().getVolume("water")) + " mL)",
                    Math.abs(nearlyFull.getContainer().getVolume("water") - 500.0) < 0.1);
            check("the bottle keeps what did not fit (" + String.format("%.2f", massOf(bottle2, "water"))
                            + " g of 100 g)",
                    Math.abs(massOf(bottle2, "water") - 80.0) < 0.1);
        }

        BlockPos pos3 = placeBeaker(level, 42);
        if (level.getBlockEntity(pos3) instanceof VesselBlockEntity mixBeaker)
        {
            ItemStack mix = com.chemical.util.ContainerItemBehavior.makeStack("reagent_bottle", 500);
            var mixContainer = containerOf(mix);
            if (mixContainer != null)
            {
                mixContainer.insert("water", 100.0);
                mixContainer.insert("ethanol", 95.0);
                player.setItemInHand(InteractionHand.MAIN_HAND, mix);
                com.chemical.interaction.VesselInteractions.pourMillilitres(
                        level, pos3, player, InteractionHand.MAIN_HAND, 50.0);
                double water = mixBeaker.getContainer().getMass("water");
                double ethanol = mixBeaker.getContainer().getMass("ethanol");
                check("a mixture is poured proportionally (water "
                                + String.format("%.1f", water) + " g, ethanol "
                                + String.format("%.1f", ethanol) + " g; expected ~22.7 / ~21.6)",
                        Math.abs(water - 22.69) < 2.0 && Math.abs(ethanol - 21.55) < 2.0);
            }
        }

        // P4.2: a held metrology instrument pours to its own graduation; a plain
        // bottle keeps the exact request (checked above with 30 mL).
        BlockPos pos4 = placeBeaker(level, 47);
        if (level.getBlockEntity(pos4) instanceof VesselBlockEntity measureBeaker)
        {
            ItemStack pipette = com.chemical.util.ContainerItemBehavior.makeStack("pipette", 25);
            var pipetteContainer = containerOf(pipette);
            if (pipetteContainer != null) pipetteContainer.insert("water", 20.0);
            player.setItemInHand(InteractionHand.MAIN_HAND, pipette);
            double pipetted = com.chemical.interaction.VesselInteractions.pourMillilitres(
                    level, pos4, player, InteractionHand.MAIN_HAND, 3.03);
            check("P4.2: a pipette pours to its 0.1 mL graduation ("
                            + String.format("%.3f", pipetted) + " mL for 3.03 mL)",
                    Math.abs(pipetted - 3.0) < 1e-3);

            ItemStack cylinder = com.chemical.util.ContainerItemBehavior
                    .makeStack("measuring_cylinder", 100);
            var cylinderContainer = containerOf(cylinder);
            if (cylinderContainer != null) cylinderContainer.insert("water", 50.0);
            player.setItemInHand(InteractionHand.MAIN_HAND, cylinder);
            double cylinderPoured = com.chemical.interaction.VesselInteractions.pourMillilitres(
                    level, pos4, player, InteractionHand.MAIN_HAND, 12.0);
            check("P4.2: a measuring cylinder pours to its 5 mL graduation ("
                            + String.format("%.1f", cylinderPoured) + " mL for 12 mL)",
                    Math.abs(cylinderPoured - 10.0) < 1e-3);

            ItemStack tierBurette = com.chemical.util.ContainerItemBehavior.makeStack("burette", 50);
            var tierBuretteContainer = containerOf(tierBurette);
            if (tierBuretteContainer != null) tierBuretteContainer.insert("water", 20.0);
            player.setItemInHand(InteractionHand.MAIN_HAND, tierBurette);
            double burettePoured = com.chemical.interaction.VesselInteractions.pourMillilitres(
                    level, pos4, player, InteractionHand.MAIN_HAND, 1.234);
            check("P4.2: a burette pours to its 0.02 mL graduation ("
                            + String.format("%.3f", burettePoured) + " mL for 1.234 mL)",
                    Math.abs(burettePoured - 1.24) < 1e-3);
            check("P4.2: the measurement beaker holds the tiered pours ("
                            + String.format("%.2f", measureBeaker.getContainer().getVolume("water"))
                            + " mL)",
                    Math.abs(measureBeaker.getContainer().getVolume("water") - (3.0 + 10.0 + 1.24)) < 1e-3);
        }
        else
        {
            check("P4.2 tier beaker placed", false);
        }

        ItemStack empty = com.chemical.util.ContainerItemBehavior.makeStack("reagent_bottle", 500);
        player.setItemInHand(InteractionHand.MAIN_HAND, empty);
        double none = com.chemical.interaction.VesselInteractions.pourMillilitres(
                level, pos, player, InteractionHand.MAIN_HAND, 10.0);
        check("an empty container pours nothing", none < 1e-9);
    }

    /**
     * V2.4 precise scoop-out: a chosen volume must leave the vessel and arrive
     * in the held container exactly, clamp to the vessel volume and the held
     * free capacity, keep a mixture proportional and mass-conserving, and be
     * refused on an empty source or a full target. The assay, the mortar ground
     * flag and the temperature travel with the material.
     */
    private static void scoopAmounts(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = placeBeaker(level, 50);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check("scoop-amount beaker placed", false);
            return;
        }
        beaker.getContainer().insert("water", 100.0);
        ItemStack bottle = com.chemical.util.ContainerItemBehavior.makeStack("reagent_bottle", 500);
        var bottleContainer = containerOf(bottle);
        if (bottleContainer == null)
        {
            check("scoop-amount bottle has a container", false);
            return;
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, bottle);

        double moved = com.chemical.interaction.VesselInteractions.scoopMillilitres(
                level, pos, player, InteractionHand.MAIN_HAND, 1.0);
        check("a chosen scoop takes exactly 1 mL ("
                        + String.format("%.3f", massOf(bottle, "water")) + " g in the bottle, "
                        + String.format("%.3f", beaker.getContainer().getMass("water")) + " g left)",
                Math.abs(moved - 1.0) < 1e-9
                        && Math.abs(massOf(bottle, "water") - 1.0) < 1e-9
                        && Math.abs(beaker.getContainer().getMass("water") - 99.0) < 1e-9);

        com.chemical.interaction.VesselInteractions.scoopMillilitres(
                level, pos, player, InteractionHand.MAIN_HAND, 5000.0);
        check("the scoop clamps to the vessel volume ("
                        + String.format("%.2f", massOf(bottle, "water")) + " g in the bottle)",
                Math.abs(massOf(bottle, "water") - 100.0) < 1e-6
                        && beaker.getContainer().isEmpty());

        BlockPos mixPos = placeBeaker(level, 51);
        ItemStack mixBottle = com.chemical.util.ContainerItemBehavior.makeStack("reagent_bottle", 500);
        var mixTarget = containerOf(mixBottle);
        if (level.getBlockEntity(mixPos) instanceof VesselBlockEntity mixBeaker
                && mixTarget != null)
        {
            mixBeaker.getContainer().insert("water", 100.0);
            mixBeaker.getContainer().insert("ethanol", 100.0);
            player.setItemInHand(InteractionHand.MAIN_HAND, mixBottle);
            double mixMoved = com.chemical.interaction.VesselInteractions.scoopMillilitres(
                    level, mixPos, player, InteractionHand.MAIN_HAND, 50.0);
            double water = massOf(mixBottle, "water");
            double ethanol = massOf(mixBottle, "ethanol");
            double left = totalMass(mixBeaker.getContainer());
            check("a mixture scoop keeps the composition ("
                            + String.format("%.2f", water) + " g water / "
                            + String.format("%.2f", ethanol) + " g ethanol in the bottle)",
                    Math.abs(mixMoved - 50.0) < 0.05
                            && Math.abs(water - ethanol) < 0.01
                            && Math.abs(water + ethanol + left - 200.0) < 1e-6
                            && Math.abs(mixTarget.getTotalVolume() - 50.0) < 0.05);
        }
        else
        {
            check("scoop mixture beaker placed", false);
        }

        BlockPos emptyPos = placeBeaker(level, 52);
        if (level.getBlockEntity(emptyPos) instanceof VesselBlockEntity emptyBeaker)
        {
            ItemStack emptyBottle = com.chemical.util.ContainerItemBehavior.makeStack(
                    "reagent_bottle", 500);
            player.setItemInHand(InteractionHand.MAIN_HAND, emptyBottle);
            double none = com.chemical.interaction.VesselInteractions.scoopMillilitres(
                    level, emptyPos, player, InteractionHand.MAIN_HAND, 10.0);
            check("a scoop from an empty vessel moves nothing",
                    none < 1e-9 && emptyBeaker.getContainer().isEmpty()
                            && containerOf(player.getItemInHand(InteractionHand.MAIN_HAND)).isEmpty());
        }
        else
        {
            check("scoop empty beaker placed", false);
        }

        BlockPos fullPos = placeBeaker(level, 53);
        if (level.getBlockEntity(fullPos) instanceof VesselBlockEntity fullBeaker)
        {
            fullBeaker.getContainer().insert("water", 100.0);
            ItemStack fullBottle = com.chemical.util.ContainerItemBehavior.makeStack(
                    "reagent_bottle", 500);
            var fullTarget = containerOf(fullBottle);
            if (fullTarget != null)
            {
                fullTarget.insert("water", 500.0);
                player.setItemInHand(InteractionHand.MAIN_HAND, fullBottle);
                double none = com.chemical.interaction.VesselInteractions.scoopMillilitres(
                        level, fullPos, player, InteractionHand.MAIN_HAND, 10.0);
                check("a scoop into a full container moves nothing",
                        none < 1e-9
                                && Math.abs(fullTarget.getMass("water") - 500.0) < 1e-6
                                && Math.abs(fullBeaker.getContainer().getMass("water") - 100.0) < 1e-6);
            }
        }
        else
        {
            check("scoop full beaker placed", false);
        }

        BlockPos propsPos = placeBeaker(level, 54);
        if (level.getBlockEntity(propsPos) instanceof VesselBlockEntity propsBeaker)
        {
            propsBeaker.getContainer().insert("water", 100.0);
            propsBeaker.getContainer().setPurity("water", 0.4);
            propsBeaker.getContainer().setGround("water", true);
            propsBeaker.getContainer().setTemperature(60.0);
            ItemStack propsBottle = com.chemical.util.ContainerItemBehavior.makeStack(
                    "reagent_bottle", 500);
            var propsTarget = containerOf(propsBottle);
            player.setItemInHand(InteractionHand.MAIN_HAND, propsBottle);
            com.chemical.interaction.VesselInteractions.scoopMillilitres(
                    level, propsPos, player, InteractionHand.MAIN_HAND, 10.0);
            if (propsTarget != null)
                check("the scoop carries purity / ground / temperature ("
                                + String.format("%.2f", propsTarget.getPurity("water")) + " assay, "
                                + String.format("%.0f", propsTarget.getTemperature()) + " C)",
                        Math.abs(propsTarget.getMass("water") - 10.0) < 1e-6
                                && Math.abs(propsTarget.getPurity("water") - 0.4) < 1e-9
                                && propsTarget.isGround("water")
                                && Math.abs(propsTarget.getTemperature() - 60.0) < 1e-9);
            else
                check("scoop property bottle has a container", false);
        }
        else
        {
            check("scoop property beaker placed", false);
        }
    }

    /** A mortar grinds solids to a powder with a bare hand and the flag persists. */
    private static void mortarGrinding(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        BlockPos pos = clearColumn(level, 44);
        level.setBlockAndUpdate(pos, com.chemical.ChemicalRegistries.VESSEL_BLOCKS.get("mortar").get()
                .defaultBlockState());
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity mortar))
        {
            check("mortar block placed", false);
            return;
        }
        mortar.getContainer().insert("water", 50.0);
        mortar.getContainer().insert("potassium_nitrate", 10.0);
        player.setShiftKeyDown(false);
        var result = useOnBlock(level, player, pos, ItemStack.EMPTY);
        check("grinding a mortar with a bare hand consumes the click",
                result == net.minecraft.world.InteractionResult.SUCCESS);
        check("the mortar marks its solids as ground", mortar.getContainer().isGround("potassium_nitrate"));
        check("grinding does not grind liquids", !mortar.getContainer().isGround("water"));
        net.minecraft.nbt.CompoundTag nbt = mortar.saveWithoutMetadata();
        VesselBlockEntity reloaded = new VesselBlockEntity(pos, mortar.getBlockState());
        reloaded.load(nbt);
        check("the ground flag survives a vessel save/load round trip",
                reloaded.getContainer().isGround("potassium_nitrate"));
    }

    /** The balance reads the total mass of a held chemical container. */
    private static void balanceWeighs(ServerLevel level)
    {
        var player = net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(level);
        var balanceBlock = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("chemical", "balance"));
        check("the balance block is registered", balanceBlock != null
                && balanceBlock.getClass().getName().endsWith("BalanceBlock"));
        BlockPos pos = clearColumn(level, 45);
        level.setBlockAndUpdate(pos, balanceBlock.defaultBlockState());

        ItemStack bottle = com.chemical.util.ContainerItemBehavior.makeStack("reagent_bottle", 500);
        var c = containerOf(bottle);
        if (c != null)
        {
            c.insert("water", 100.0);
            c.insert("hydrochloric_acid", 10.0);
        }
        double mass = com.chemical.block.BalanceBlock.weigh(bottle);
        int kinds = com.chemical.block.BalanceBlock.substanceCount(bottle);
        check("the balance reads the container mass (" + String.format("%.1f", mass) + " g)",
                Math.abs(mass - 110.0) < 1e-6);
        check("the balance counts the substances (" + kinds + ")", kinds == 2);
        var result = useOnBlock(level, player, pos, bottle);
        check("using the balance with a container returns SUCCESS",
                result == net.minecraft.world.InteractionResult.SUCCESS);
        // P4.1: the weighing is recorded in the balance block entity at 0.1 g
        // precision, with the volume/count/heaviest substance and survives NBT.
        var weighed = containerOf(bottle);
        if (level.getBlockEntity(pos) instanceof com.chemical.blockentity.BalanceBlockEntity balance)
        {
            check("P4.1: weighing writes a 0.1 g reading into the balance block entity ("
                            + balance.getLastMass01g() + " x 0.1 g, has=" + balance.hasReading() + ")",
                    balance.hasReading() && balance.getLastMass01g() == 1100);
            check("P4.1: the balance stores volume, count and the heaviest substance ("
                            + String.format("%.1f", balance.getLastVolumeMl()) + " mL, "
                            + balance.getLastCount() + " kinds, " + balance.getLastSubstance() + ")",
                    weighed != null
                            && Math.abs(balance.getLastVolumeMl() - weighed.getTotalVolume()) < 1e-6
                            && balance.getLastCount() == 2
                            && "water".equals(balance.getLastSubstance()));
            com.chemical.blockentity.BalanceBlockEntity.Reading reread =
                    com.chemical.blockentity.BalanceBlockEntity
                            .readReadings(balance.saveWithoutMetadata());
            check("P4.1: the balance reading survives a save/load round trip",
                    reread.present() && reread.mass01g() == 1100 && reread.count() == 2);
        }
        else
        {
            check("P4.1: the placed balance has its block entity", false);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(net.minecraft.world.item.Items.STICK));
        var emptyResult = useOnBlock(level, player, pos, new ItemStack(net.minecraft.world.item.Items.STICK));
        check("a non-container item falls through the balance",
                emptyResult == net.minecraft.world.InteractionResult.PASS);
        check("weighing a non-container returns -1",
                com.chemical.block.BalanceBlock.weigh(new ItemStack(net.minecraft.world.item.Items.STICK)) < 0);
    }

    /** A mounted valve closes/open the vessel's pipe ports and persists. */
    private static void valveGatesNetwork(ServerLevel level)
    {
        BlockPos pos = placeBeaker(level, 46);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity beaker))
        {
            check("valve beaker placed", false);
            return;
        }
        beaker.addAttachment("valve");
        check("a valve can be mounted on a vessel", beaker.hasValve());
        check("a mounted valve starts open",
                beaker.isValveOpen() && allPortsSeal(beaker, com.chemical.apparatus.SealState.OPEN));
        beaker.setValveOpen(false);
        check("a closed valve seals every pipe port",
                allPortsSeal(beaker, com.chemical.apparatus.SealState.SEALED));
        net.minecraft.nbt.CompoundTag nbt = beaker.saveWithoutMetadata();
        VesselBlockEntity reloaded = new VesselBlockEntity(pos, beaker.getBlockState());
        reloaded.load(nbt);
        check("the valve state survives a save/load round trip", !reloaded.isValveOpen());
        beaker.setValveOpen(true);
        check("reopening the valve restores open ports",
                allPortsSeal(beaker, com.chemical.apparatus.SealState.OPEN));
    }

    private static boolean allPortsSeal(VesselBlockEntity vessel,
                                        com.chemical.apparatus.SealState seal)
    {
        var ports = vessel.getPorts();
        if (ports.isEmpty()) return false;
        for (var port : ports) if (port.seal() != seal) return false;
        return true;
    }

    private static void frittedFiltersAttach(ServerLevel level)
    {
        String[] filters = {"fritted_filter", "fritted_filter_ball"};
        for (String id : filters)
        {
            var type = com.chemical.apparatus.ApparatusRegistry.get(id).orElse(null);
            check(id + " is registered", type != null);
            if (type == null) continue;
            check(id + " keeps the FILTERS behaviour", type.hasFlag("FILTERS"));
            check(id + " is mountable (ATTACH)", type.hasFlag("ATTACH"));
            var item = com.chemical.ChemicalRegistries.apparatusItem(id);
            check(id + " is handheld glassware the attach branch accepts",
                    item instanceof com.chemical.item.GlasswareItem glass
                            && glass.getType().hasFlag("ATTACH"));
            check(id + " has a neck standard in the port registry",
                    com.chemical.apparatus.PortRegistry.get(id) != com.chemical.apparatus.PortType.NONE);
        }

        BlockPos pos = clearColumn(level, 30);
        level.setBlockAndUpdate(pos, com.chemical.ChemicalRegistries.VESSEL_BLOCKS
                .get("multi_neck_flask").get().defaultBlockState());
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity flask))
        {
            check("filter mount flask placed", false);
            return;
        }
        check("the multi-neck flask offers 3 necks", flask.ports() == 3);
        flask.addAttachment("fritted_filter");
        check("fritted_filter mounts on a vessel neck",
                flask.getAttachments().contains("fritted_filter"));
        flask.addAttachment("fritted_filter_ball");
        check("both fritted filters mount on the flask",
                flask.getAttachments().contains("fritted_filter")
                        && flask.getAttachments().contains("fritted_filter_ball"));
    }

    /**
     * P2.1: the explosion switches come from data/chemical/safety/builtin.json
     * and default to a bounded, local blast.
     */
    private static void explosionSafetyConfig()
    {
        check("explosion safety enabled by default",
                com.chemical.chemistry.SafetyRegistry.explosionEnabled());
        check("explosion radius cap defaults to 3.0 blocks",
                Math.abs(com.chemical.chemistry.SafetyRegistry.explosionRadiusCap()
                        - com.chemical.chemistry.SafetyRegistry.DEFAULT_EXPLOSION_RADIUS_CAP) < 1e-9);
        check("explosion drops preserved by default",
                com.chemical.chemistry.SafetyRegistry.preserveExplosionDrops());
        check("explosion radius grows with mass but never exceeds the 1..8 cap window",
                Math.abs(com.chemical.chemistry.SafetyRegistry.clampExplosionRadiusCap(0.5) - 1.0) < 1e-9
                        && Math.abs(com.chemical.chemistry.SafetyRegistry.clampExplosionRadiusCap(99.0) - 8.0) < 1e-9
                        && Math.abs(com.chemical.chemistry.ExplosionSafety.radiusFor(0.25) - 2.0) < 1e-9
                        && Math.abs(com.chemical.chemistry.ExplosionSafety.radiusFor(1.0e6)
                        - com.chemical.chemistry.SafetyRegistry.explosionRadiusCap()) < 1e-9
                        && com.chemical.chemistry.ExplosionSafety.radiusFor(0.0) == 0.0);
    }

    /**
     * P2.1b: preserve_explosion_drops really takes effect. A real server-side
     * detonation in an empty test cell must remove the vessel and the blocks the
     * blast destroys, keep the vessel item (with its contents) exactly once,
     * pop the saved stacks at the blast centre and never duplicate a drop. The
     * second blast runs with the option off and must keep the vanilla drop
     * positions.
     */
    private static void explosionPreservesDrops(ServerLevel level)
    {
        BlockPos pos = new BlockPos(50, 120, 0);
        prepareBlastCell(level, pos);
        var beaker = com.chemical.ChemicalRegistries.VESSEL_BLOCKS.get("beaker").get();
        level.setBlockAndUpdate(pos, beaker.defaultBlockState());
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel))
        {
            check("explosion test vessel placed", false);
            return;
        }
        vessel.getContainer().insert("water", 123.0);
        vessel.addAttachment("fritted_filter");
        level.setBlockAndUpdate(pos.east(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.DIRT.defaultBlockState());

        check("preserve explosion detonates",
                com.chemical.chemistry.ExplosionSafety.explode(level, pos, 1.0, true));
        check("preserve explosion removes the vessel block", level.getBlockState(pos).isAir());
        check("preserve explosion removes the blast-destroyed blocks",
                level.getBlockState(pos.east()).isAir() && level.getBlockState(pos.west()).isAir());

        var items = explosionDrops(level, pos);
        var vesselDrops = items.stream()
                .filter(item -> item.getItem().getItem() == beaker.asItem()).toList();
        check("the preserved vessel drops exactly once (" + vesselDrops.size() + ")",
                vesselDrops.size() == 1);
        double water = -1.0;
        if (vesselDrops.size() == 1)
        {
            var cap = vesselDrops.get(0).getItem()
                    .getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
            water = cap == null ? -1.0 : cap.getMass("water");
        }
        check("the preserved vessel drop keeps its contents ("
                        + String.format("%.1f", water) + " g water)",
                Math.abs(water - 123.0) < 1e-6);
        var cobble = dropOf(items, net.minecraft.world.item.Items.COBBLESTONE);
        check("the preserved stone drop is popped at the blast centre",
                cobble != null && distanceToBlockCentre(cobble, pos) < 0.5);
        var filterItem = com.chemical.ChemicalRegistries.apparatusItem("fritted_filter");
        check("a mounted apparatus still drops after a preserving blast",
                filterItem != null && countItem(items, filterItem) == 1);
        check("the preserving blast does not duplicate or lose a saved drop",
                items.size() == 4
                        && countItem(items, net.minecraft.world.item.Items.COBBLESTONE) == 1
                        && countItem(items, net.minecraft.world.item.Items.DIRT) == 1);

        BlockPos vanillaPos = new BlockPos(60, 120, 0);
        prepareBlastCell(level, vanillaPos);
        level.setBlockAndUpdate(vanillaPos, beaker.defaultBlockState());
        if (!(level.getBlockEntity(vanillaPos) instanceof VesselBlockEntity vanillaVessel))
        {
            check("vanilla explosion test vessel placed", false);
            return;
        }
        vanillaVessel.getContainer().insert("water", 123.0);
        level.setBlockAndUpdate(vanillaPos.east(), Blocks.STONE.defaultBlockState());

        check("vanilla explosion detonates with preserve off",
                com.chemical.chemistry.ExplosionSafety.explode(level, vanillaPos, 1.0, false));
        check("vanilla explosion removes the vessel block", level.getBlockState(vanillaPos).isAir());
        var vanillaItems = explosionDrops(level, vanillaPos);
        var vanillaVesselDrops = vanillaItems.stream()
                .filter(item -> item.getItem().getItem() == beaker.asItem()).toList();
        check("preserve off still drops the vessel exactly once (" + vanillaVesselDrops.size() + ")",
                vanillaVesselDrops.size() == 1);
        double vanillaWater = -1.0;
        if (vanillaVesselDrops.size() == 1)
        {
            var cap = vanillaVesselDrops.get(0).getItem()
                    .getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
            vanillaWater = cap == null ? -1.0 : cap.getMass("water");
        }
        check("preserve off still drops the vessel contents ("
                        + String.format("%.1f", vanillaWater) + " g water)",
                Math.abs(vanillaWater - 123.0) < 1e-6);
        var vanillaCobble = dropOf(vanillaItems, net.minecraft.world.item.Items.COBBLESTONE);
        check("preserve off keeps the vanilla drop position of the stone",
                vanillaCobble != null && distanceToBlockCentre(vanillaCobble, vanillaPos.east()) < 0.5);
    }

    /** Clears the empty test cell so a blast can only reach the blocks the test places. */
    private static void prepareBlastCell(ServerLevel level, BlockPos centre)
    {
        for (BlockPos p : BlockPos.betweenClosed(centre.offset(-4, -4, -4), centre.offset(4, 4, 4)))
        {
            if (!level.getBlockState(p).isAir()) level.removeBlock(p, false);
        }
    }

    /** Item entities spawned by the test blast around {@code centre}. */
    private static List<net.minecraft.world.entity.item.ItemEntity> explosionDrops(
            ServerLevel level, BlockPos centre)
    {
        return level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(centre.getX(), centre.getY(), centre.getZ(),
                        centre.getX() + 1, centre.getY() + 1, centre.getZ() + 1).inflate(4.0));
    }

    private static net.minecraft.world.entity.item.ItemEntity dropOf(
            List<net.minecraft.world.entity.item.ItemEntity> items, net.minecraft.world.item.Item item)
    {
        for (var entity : items) if (entity.getItem().getItem() == item) return entity;
        return null;
    }

    private static long countItem(
            List<net.minecraft.world.entity.item.ItemEntity> items, net.minecraft.world.item.Item item)
    {
        return items.stream().filter(entity -> entity.getItem().getItem() == item).count();
    }

    private static double distanceToBlockCentre(
            net.minecraft.world.entity.item.ItemEntity entity, BlockPos pos)
    {
        double dx = entity.getX() - (pos.getX() + 0.5);
        double dy = entity.getY() - (pos.getY() + 0.5);
        double dz = entity.getZ() - (pos.getZ() + 0.5);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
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
}
