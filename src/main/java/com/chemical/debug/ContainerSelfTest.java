package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.ContainerTransfer;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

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
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("self-test threw", e);
            FAILURES++;
        }
        finally
        {
            ChemicalMod.LOGGER.info("=== self-test done, {} failure(s) ===", FAILURES);
            ChemistrySelfTest.run();
            WorkflowSelfTest.run();
            WorldIntegrationSelfTest.run(server.overworld());
            NetworkSelfTest.run(server.overworld());
            PerfSelfTest.run();
            server.halt(false);
        }
    }

    private static int FAILURES;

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
