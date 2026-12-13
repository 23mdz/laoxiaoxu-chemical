package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.blockentity.MachineSettingsBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.PhCalculator;
import com.chemical.reaction.OdeReactionAdapter;
import com.chemical.reaction.ReactionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

/**
 * P3.6-5 acceptance of multi-channel reactions on a real {@link ServerLevel}.
 *
 * <p>The shipped multi-channel systems ({@code data/chemical/reactions/
 * p36_multichannel.json}, 13 systems) are exercised through the actual vessel
 * block entity ticker, not a stub host:</p>
 *
 * <ul>
 *   <li><b>selectivity shifts</b>: ethyne partial vs full hydrogenation (60 C
 *       vs 150 C, distinct ethene/ethane products), toluene nitration ortho
 *       vs para windows (22 C only ortho, 90 C both, 100 C only para) and
 *       glucose fermentation ethanol vs lactic acid by pH (acidic vs neutral
 *       aqueous medium);</li>
 *   <li><b>condition screening</b>: the ethyne system needs the hexane solvent
 *       and the Ni charge activity, glucose needs the aqueous phase and the pH
 *       window, toluene needs the aromatic substrate + H2SO4 activity;</li>
 *   <li><b>intermediate chain</b>: ethanol -> acetaldehyde (silver channel) ->
 *       acetic acid (acetaldehyde oxidation channel of the second registry
 *       reaction, MnO2); both channel systems appear in the same ODE network;</li>
 *   <li><b>channel poison/regeneration</b>: sulfur blocks the ethanol aldehyde
 *       channel until hydrogen is added (channel-level condition);</li>
 *   <li><b>UI data / sync</b>: the vessel update tag carries every channel's
 *       name (en+zh), net rate, cumulative extents/product, catalyst activity
 *       and condition text; the basic/advanced tiers read from this snapshot;
 *       a legacy single-channel reaction sends no channel table;</li>
 *   <li><b>persistence</b>: the update tag round-trips the channel snapshot to
 *       a fresh client-side block entity, and a save/reload of the vessel
 *       repopulates the channel metrics on the continued reaction;</li>
 *   <li><b>incremental sync</b>: while a multi-channel reaction runs, the
 *       vessel sends at most one update tag per 20 ticks (never every tick).</li>
 * </ul>
 *
 * <p>Headless: the server thread runs outside the level tick loop, so the
 * vessel ticker is invoked explicitly (matching {@code RedstoneControlTest}).
 * The ODE engine advances every 10 vessel ticks.</p>
 */
public final class P36ChannelSelfTest
{
    private static final int ENGINE_TICKS_PER_VESSEL_TICK = 10;
    private static final String TOLUENE_NITRATION = "p36_toluene_nitration_o_p";
    private static final String ACETALDEHYDE_OXIDATION = "p36_acetaldehyde_oxidation_reduction";

    private static int FAILURES;
    private static ServerLevel level;

    private P36ChannelSelfTest()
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
        ChemicalMod.LOGGER.info("=== Chemical P3.6 channel self-test ===");
        level = serverLevel;
        try
        {
            forceChunks();
            ethyneSelectivity();
            tolueneChannelWindows();
            ethanolChannels();
            glucosePhChannels();
            intermediateChain();
            poisonAndRegeneration();
            syncAndPersistence();
            legacyInterfaceUnchanged();
            clearScheduledTicks();
        }
        catch (RuntimeException e)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] P3.6 channel self-test threw", e);
        }
        ChemicalMod.LOGGER.info("=== P3.6 channel self-test done, {} failure(s) ===", FAILURES);
        return FAILURES;
    }

    // ---------------------------------------------------------------- helpers ----

    private static void forceChunks()
    {
        for (int cx = 1; cx <= 7; cx++) level.setChunkForced(cx, 0, true);
    }

    private static void clearScheduledTicks()
    {
        try
        {
            level.getBlockTicks().clearArea(
                    net.minecraft.world.level.levelgen.structure.BoundingBox.fromCorners(
                            new net.minecraft.core.Vec3i(0, 290, -8),
                            new net.minecraft.core.Vec3i(120, 330, 16)));
        }
        catch (RuntimeException ignored)
        {
            // hygiene only; the assertions already ran
        }
    }

    /** Clears a box of air around {@code base} so scenario rigs never collide. */
    private static void clear(BlockPos base, int rx, int ry, int rz)
    {
        for (int x = -1; x <= rx; x++)
            for (int y = -3; y <= ry; y++)
                for (int z = -rz; z <= rz; z++)
                    level.setBlockAndUpdate(base.offset(x, y, z), Blocks.AIR.defaultBlockState());
    }

    private static net.minecraft.world.level.block.Block blockOf(String apparatusId)
    {
        var item = ChemicalRegistries.apparatusItem(apparatusId);
        if (!(item instanceof net.minecraft.world.item.BlockItem blockItem))
            throw new IllegalStateException("not a block: " + apparatusId);
        return blockItem.getBlock();
    }

    /** A placed vessel with a heating mantle below it and its charged contents. */
    private record Rig(BlockPos pos, VesselBlockEntity vessel, MachineSettingsBlockEntity machine)
    {
    }

    /**
     * Places a sealed beaker rig (with mantle below) at {@code pos}, charges it
     * and sets its temperature. {@code powerW} holds the temperature against the
     * kernel's 1.5 W/K ambient loss; the mantle target also marks it heated for
     * {@code requires_heat} entries.
     */
    private static Rig rig(BlockPos pos, int capacity, double temperatureC, double powerW,
                           String... idGrams)
    {
        clear(pos, 4, 3, 2);
        level.setBlockAndUpdate(pos, blockOf("beaker").defaultBlockState());
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel)) return null;
        vessel.getContainer().setCapacity(capacity);
        vessel.getContainer().setSealed(true);
        for (int i = 0; i + 1 < idGrams.length; i += 2)
            vessel.getContainer().insert(idGrams[i], Double.parseDouble(idGrams[i + 1]));
        vessel.getContainer().setTemperature(temperatureC);
        level.setBlockAndUpdate(pos.below(), blockOf("heating_mantle").defaultBlockState());
        MachineSettingsBlockEntity machine = level.getBlockEntity(pos.below())
                instanceof MachineSettingsBlockEntity m ? m : null;
        if (machine != null)
        {
            machine.setTargetTemperature(temperatureC);
            machine.setPowerWatts((int) Math.round(Math.max(0.0, powerW)));
        }
        return new Rig(pos, vessel, machine);
    }

    /** Advances the engine by {@code engineTicks} (10 vessel ticks each). */
    private static void run(Rig rig, int engineTicks)
    {
        if (rig == null || rig.vessel() == null) return;
        for (int i = 0; i < engineTicks * ENGINE_TICKS_PER_VESSEL_TICK; i++)
            VesselBlockEntity.tick(level, rig.pos(), level.getBlockState(rig.pos()), rig.vessel());
    }

    /** Refreshes the vessel channel snapshot from the engine (same payload the client receives). */
    private static void snapshot(Rig rig)
    {
        if (rig != null && rig.vessel() != null) rig.vessel().getUpdateTag();
    }

    private static boolean hasChannel(Rig rig, String channelId)
    {
        return rig != null && rig.vessel() != null && rig.vessel().getSimChannelIds().contains(channelId);
    }

    private static List<String> channelIds(Rig rig)
    {
        return rig == null || rig.vessel() == null ? List.of() : rig.vessel().getSimChannelIds();
    }

    /** Channel ids of a screening result from the ODE adapter. */
    private static List<String> channelIds(List<com.chemical.reaction.Reaction.Channel> channels)
    {
        if (channels == null) return List.of();
        List<String> ids = new java.util.ArrayList<>(channels.size());
        for (com.chemical.reaction.Reaction.Channel channel : channels) ids.add(channel.id());
        return ids;
    }

    private static double channelCumulative(Rig rig, String channelId)
    {
        if (rig == null || rig.vessel() == null) return -1;
        int index = rig.vessel().getSimChannelIds().indexOf(channelId);
        return index < 0 ? -1 : rig.vessel().getSimChannelCumulativeMol().get(index);
    }

    private static double channelProductGrams(Rig rig, String channelId)
    {
        if (rig == null || rig.vessel() == null) return -1;
        int index = rig.vessel().getSimChannelIds().indexOf(channelId);
        return index < 0 ? -1 : rig.vessel().getSimChannelProductGrams().get(index);
    }

    private static double channelActivity(Rig rig, String channelId)
    {
        if (rig == null || rig.vessel() == null) return -1;
        int index = rig.vessel().getSimChannelIds().indexOf(channelId);
        return index < 0 ? -1 : rig.vessel().getSimChannelCatalystActivity().get(index);
    }

    private static String channelConditions(Rig rig, String channelId)
    {
        if (rig == null || rig.vessel() == null) return "";
        int index = rig.vessel().getSimChannelIds().indexOf(channelId);
        return index < 0 ? "" : rig.vessel().getSimChannelConditions().get(index);
    }

    private static boolean finiteChannelNumbers(Rig rig)
    {
        if (rig == null || rig.vessel() == null) return false;
        VesselBlockEntity vessel = rig.vessel();
        if (vessel.getSimChannelIds().isEmpty()) return false;
        for (int i = 0; i < vessel.getSimChannelIds().size(); i++)
        {
            if (!Double.isFinite(vessel.getSimChannelRates().get(i))) return false;
            if (!Double.isFinite(vessel.getSimChannelCumulativeMol().get(i))) return false;
            if (!Double.isFinite(vessel.getSimChannelProductGrams().get(i))) return false;
            if (!Double.isFinite(vessel.getSimChannelCatalystActivity().get(i))) return false;
            if (vessel.getSimChannelNamesEn().get(i).isBlank()) return false;
            if (vessel.getSimChannelNamesZh().get(i).isBlank()) return false;
        }
        return true;
    }

    /** One-line diagnostic of a rig (temperature, channels, rates, contents). */
    private static void report(String label, Rig rig)
    {
        if (rig == null || rig.vessel() == null)
        {
            ChemicalMod.LOGGER.info("[P3.6] {} rig=<null>", label);
            return;
        }
        snapshot(rig);
        var container = rig.vessel().getContainer();
        StringBuilder contents = new StringBuilder();
        for (var entry : container.getContents().entrySet())
        {
            if (!(entry.getValue() > 1.0e-9)) continue;
            if (contents.length() > 0) contents.append(", ");
            contents.append(entry.getKey()).append('=')
                    .append(String.format("%.3f", entry.getValue()));
        }
        ChemicalMod.LOGGER.info("[P3.6] {} T={} C active={} channels={} rates={} cum={} contents={}",
                label, String.format("%.2f", container.getTemperature()),
                rig.vessel().getActiveReaction(), rig.vessel().getSimChannelIds(),
                rig.vessel().getSimChannelRates(), rig.vessel().getSimChannelCumulativeMol(),
                contents);
        ChemicalMod.LOGGER.info("[P3.6] {} engine odeActive={} phase={} main={} lastRates={} simRateIds={}",
                label, rig.vessel().getEngine().isOdeActive(), rig.vessel().getEngine().getPhase(),
                rig.vessel().getEngine().getLastOdePrimaryId(),
                rig.vessel().getEngine().getLastOdeRatesMolPerTick(), rig.vessel().getSimRateIds());
    }

    // ---------------------------------------------------- ethyne selectivity ----

    /**
     * Ethyne hydrogenation: at 60 C only the partial channel (ethene) is inside
     * its window, at 150 C only the full channel (ethane); the legacy full
     * hydrogenation entry only starts at 100 C, so the two runs are clean.
     */
    private static void ethyneSelectivity()
    {
        String[] charge = {"ethyne", "0.5208", "hydrogen", "0.0806", "hexane", "65.5", "nickel", "20.0"};
        double power60 = 1.5 * (60.0 - 25.0);
        Rig partial = rig(new BlockPos(16, 300, 0), 5000, 60.0, power60, charge);
        if (partial == null)
        {
            check("ethyne 60 C rig placed", false);
            return;
        }
        run(partial, 40);
        snapshot(partial);
        report("ethyne 60 C partial", partial);

        check("ethyne 60 C: partial hydrogenation channel compiled",
                hasChannel(partial, "ethene"));
        check("ethyne 60 C: full hydrogenation channel gated by its 100 C window",
                !hasChannel(partial, "ethane"));
        double ethene = partial == null ? 0 : partial.vessel().getContainer().getMass("ethene");
        double ethane = partial == null ? 0 : partial.vessel().getContainer().getMass("ethane");
        check("ethyne 60 C produces ethene (" + String.format("%.3f", ethene) + " g)",
                ethene > 0.2);
        check("ethyne 60 C produces no ethane (" + String.format("%.3e", ethane) + " g)",
                ethane < 1.0e-9);
        check("ethyne 60 C channel cumulative extent above zero ("
                        + String.format("%.4f", channelCumulative(partial, "ethene")) + " mol)",
                channelCumulative(partial, "ethene") > 0.0);
        check("ethyne 60 C channel row carries product mass + catalyst activity ("
                        + String.format("%.3f g, %.0f%%)", channelProductGrams(partial, "ethene"),
                        channelActivity(partial, "ethene") * 100),
                channelProductGrams(partial, "ethene") > 0.1
                        && channelActivity(partial, "ethene") > 0.99);
        check("ethyne 60 C channel conditions expose the hexane solvent + temperature window",
                channelConditions(partial, "ethene").contains("solvent=hexane")
                        && channelConditions(partial, "ethene").contains("T "));

        Rig full = rig(new BlockPos(16, 308, 0), 5000, 150.0, 1.5 * (150.0 - 25.0), charge);
        run(full, 100);
        snapshot(full);
        report("ethyne 150 C full", full);
        check("ethyne 150 C: full hydrogenation channel compiled",
                hasChannel(full, "ethane"));
        check("ethyne 150 C: partial channel gated by its 120 C window",
                !hasChannel(full, "ethene"));
        double fullEthane = full == null ? 0 : full.vessel().getContainer().getMass("ethane");
        double fullEthene = full == null ? 0 : full.vessel().getContainer().getMass("ethene");
        check("ethyne 150 C produces ethane (" + String.format("%.3f", fullEthane) + " g)",
                fullEthane > 0.1);
        check("ethyne 150 C produces no ethene (" + String.format("%.3e", fullEthene) + " g)",
                fullEthene < 1.0e-9);
        check("temperature flips the ethyne product distribution (60 C ethene "
                        + String.format("%.3f", ethene) + " g vs 150 C ethane "
                        + String.format("%.3f", fullEthane) + " g)",
                ethene > 0.2 && fullEthane > 0.1 && fullEthene < 1.0e-9 && ethane < 1.0e-9);

        // solvent screening: without hexane neither channel qualifies
        Rig dry = rig(new BlockPos(16, 316, 0), 5000, 60.0, power60,
                "ethyne", "0.5208", "hydrogen", "0.0403", "nickel", "2.0");
        run(dry, 40);
        snapshot(dry);
        check("ethyne 60 C without the hexane solvent compiles no channel",
                channelIds(dry).isEmpty() && (dry == null
                        || dry.vessel().getContainer().getMass("ethene") < 1.0e-9));
        check("ethyne no-solvent vessel keeps the legacy interface (no channel metrics)",
                dry != null && !dry.vessel().hasSimChannelMetrics());
    }

    // -------------------------------------------------- toluene o/p windows ----

    /**
     * Toluene nitration with the scaled batch: 22 C only the ortho window,
     * 85 C both channels compete. The legacy lumped nitration entry is gated
     * outside 50..80 C, so its T window does not mask the channel windows.
     * Nitric acid itself decomposes above 90 C, so the para-only 100 C case is
     * verified through the channel screening API on the real vessel container
     * instead of a run.
     */
    private static void tolueneChannelWindows()
    {
        String[] charge = {"toluene", "9.214", "nitric_acid", "6.301",
                "sulfuric_acid", "50.0", "water", "1000.0"};
        Rig both = rig(new BlockPos(32, 300, 0), 5000, 85.0, 1.5 * (85.0 - 25.0), charge);
        run(both, 160);
        snapshot(both);
        report("toluene 85 C", both);
        check("toluene 85 C: ortho and para channels both compiled ("
                        + channelIds(both) + ")",
                channelIds(both).containsAll(List.of("ortho", "para")));
        double ortho = channelCumulative(both, "ortho");
        double para = channelCumulative(both, "para");
        double ratio = para > 0 ? ortho / para : 0;
        check("toluene 85 C ortho competes faster than para (ortho "
                        + String.format("%.4f", ortho) + " vs para "
                        + String.format("%.4f", para) + " mol, ratio "
                        + String.format("%.2f", ratio) + ")",
                ortho > 0 && para > 0 && ratio > 1.2 && ratio < 8.0);
        double nitrotoluene = both == null ? 0 : both.vessel().getContainer().getMass("nitrotoluene");
        check("toluene 85 C yields nitrotoluene (" + String.format("%.2f", nitrotoluene) + " g)",
                nitrotoluene > 1.0);        check("toluene channel table carries both basic and advanced fields",
                finiteChannelNumbers(both)
                        && channelProductGrams(both, "ortho") > 0
                        && channelConditions(both, "ortho").contains("groups=aromatic")
                        && channelConditions(both, "para").contains("T "));
        check("toluene channel activity shows the H2SO4 charge ("
                        + String.format("%.0f%%", channelActivity(both, "ortho") * 100) + ")",
                channelActivity(both, "ortho") > 0.85);

        Rig cold = rig(new BlockPos(32, 308, 0), 5000, 22.0, 0.0, charge);
        run(cold, 300);
        snapshot(cold);
        report("toluene 22 C", cold);
        check("toluene 22 C: only the ortho channel qualifies (" + channelIds(cold) + ")",
                channelIds(cold).equals(List.of("ortho")));
        check("toluene 22 C still nitrates through the ortho channel ("
                        + String.format("%.3f", channelCumulative(cold, "ortho")) + " mol)",
                channelCumulative(cold, "ortho") > 0.0);
        check("toluene 22 C channel condition shows the upper 95 C window",
                channelConditions(cold, "ortho").contains("T 15-95"));

        // 100 C is above the ortho 95 C window and below the para 110 C window;
        // the vessel is not ticked here because nitric acid decomposes above 90 C,
        // so the channel screening API is queried on the real container instead
        Rig hot = rig(new BlockPos(32, 316, 0), 5000, 100.0, 1.5 * (100.0 - 25.0), charge);
        if (hot == null)
        {
            check("toluene 100 C screening rig placed", false);
            return;
        }
        var tolueneReaction = ReactionRegistry.get(TOLUENE_NITRATION).orElse(null);
        List<String> hotScreening = tolueneReaction == null ? List.of()
                : channelIds(OdeReactionAdapter.eligibleChannels(
                        tolueneReaction, hot.vessel().getContainer()));
        check("toluene 100 C screening: only the para channel qualifies (" + hotScreening + ")",
                hotScreening.equals(List.of("para")));
        List<String> orthoBoundaryScreening = tolueneReaction == null ? List.of()
                : channelIds(OdeReactionAdapter.eligibleChannels(
                        tolueneReaction, hot.vessel().getContainer(), 96.0));
        check("toluene 96 C screening: ortho just past its 95 C limit, para still inside ("
                        + orthoBoundaryScreening + ")",
                orthoBoundaryScreening.equals(List.of("para")));
    }

    // ----------------------------------------------------- ethanol channels ----

    /**
     * Ethanol oxidation: the aldehyde channel is windowed to 40..170 C and the
     * acid channel to 120..280 C. The acid run is at 130 C (the aldehyde channel
     * is windowed in but its silver catalyst is absent), the aldehyde run is at
     * 60 C; the legacy ethanol oxidation entry needs KMnO4 that is not charged,
     * so each run is decided by its channel.
     */
    private static void ethanolChannels()
    {
        Rig acid = rig(new BlockPos(48, 300, 0), 5000, 130.0, 1.5 * (130.0 - 25.0),
                "ethanol", "4.607", "oxygen", "0.8", "manganese_dioxide", "100.0", "water", "1000.0");
        if (acid == null)
        {
            check("ethanol acid rig placed", false);
            return;
        }
        run(acid, 600);
        snapshot(acid);
        report("ethanol 130 C acid", acid);
        double acetic = acid.vessel().getContainer().getMass("acetic_acid");
        double acetaldehyde = acid.vessel().getContainer().getMass("acetaldehyde");
        check("ethanol 130 C: only the acid channel qualifies (" + channelIds(acid) + ")",
                channelIds(acid).equals(List.of("acid")));
        check("ethanol 130 C produces acetic acid (" + String.format("%.3f", acetic) + " g)",
                acetic > 0.1);
        check("ethanol 130 C produces no acetaldehyde ("
                        + String.format("%.3e", acetaldehyde) + " g)", acetaldehyde < 1.0e-9);
        check("ethanol acid channel shows the 120-280 C window and catalyst",
                channelConditions(acid, "acid").contains("T 120-280")
                        && channelActivity(acid, "acid") > 0.9);

        Rig cold = rig(new BlockPos(48, 308, 0), 5000, 60.0, 1.5 * (60.0 - 25.0),
                "ethanol", "4.607", "oxygen", "0.4", "silver", "20.0", "water", "1000.0");
        run(cold, 200);
        snapshot(cold);
        report("ethanol 60 C aldehyde", cold);
        double coldAcetaldehyde = cold.vessel().getContainer().getMass("acetaldehyde");
        double coldAcetic = cold.vessel().getContainer().getMass("acetic_acid");
        check("ethanol 60 C: only the aldehyde channel qualifies (" + channelIds(cold) + ")",
                channelIds(cold).equals(List.of("aldehyde")));
        check("ethanol 60 C aldehyde channel converts ethanol ("
                        + String.format("%.4f", channelCumulative(cold, "aldehyde")) + " mol extent)",
                channelCumulative(cold, "aldehyde") > 0.0);
        check("ethanol 60 C produces acetaldehyde (" + String.format("%.4f", coldAcetaldehyde) + " g)",
                coldAcetaldehyde > 1.0e-4);
        check("ethanol 60 C does not produce the acid channel product ("
                        + String.format("%.3e", coldAcetic) + " g)", coldAcetic < 1.0e-9);
        check("temperature switches the ethanol channel (aldehyde at 60 C, acid at 130 C)",
                hasChannel(cold, "aldehyde") && !hasChannel(cold, "acid")
                        && hasChannel(acid, "acid") && !hasChannel(acid, "aldehyde"));
        check("ethanol 60 C channel conditions expose the hydroxyl group + sulfur poison gate",
                channelConditions(cold, "aldehyde").contains("groups=hydroxyl")
                        && channelConditions(cold, "aldehyde").contains("poison=sulfur")
                        && channelConditions(cold, "aldehyde").contains("regen=hydrogen"));
    }

    // ---------------------------------------------------- glucose pH channels ----

    /**
     * Glucose fermentation: identical glucose/water/35 C charges, only the pH
     * differs. A trace of HCl puts the aqueous phase in the ethanol window
     * (4.0..5.5); neutral water puts it in the lactic window (5.5..7.5).
     */
    private static void glucosePhChannels()
    {
        Rig acidic = rig(new BlockPos(64, 300, 4), 5000, 35.0, 1.5 * (35.0 - 25.0),
                "glucose", "1.8016", "water", "1000.0", "hydrochloric_acid", "0.001825");
        if (acidic == null)
        {
            check("glucose acidic rig placed", false);
            return;
        }
        double acidPh = PhCalculator.estimate(acidic.vessel().getContainer()).orElse(-1);
        run(acidic, 300);
        snapshot(acidic);
        report("glucose acidic", acidic);
        check("glucose acidic feed pH in the ethanol window (pH "
                        + String.format("%.2f", acidPh) + ")",
                acidPh > 4.0 && acidPh < 5.5);
        check("glucose acidic feed compiles only the ethanol channel (" + channelIds(acidic) + ")",
                channelIds(acidic).equals(List.of("ethanol")));
        check("glucose acidic feed produces ethanol, no lactic acid",
                acidic != null
                        && acidic.vessel().getContainer().getMass("ethanol") > 0.1
                        && acidic.vessel().getContainer().getMass("lactic_acid") < 1.0e-9);
        check("glucose ethanol channel condition shows the pH + aqueous window",
                channelConditions(acidic, "ethanol").contains("pH 4.0-5.5")
                        && channelConditions(acidic, "ethanol").contains("phase=aqueous"));

        Rig neutral = rig(new BlockPos(64, 308, 4), 5000, 35.0, 1.5 * (35.0 - 25.0),
                "glucose", "1.8016", "water", "1000.0");
        double neutralPh = neutral == null ? -1
                : PhCalculator.estimate(neutral.vessel().getContainer()).orElse(-1);
        run(neutral, 300);
        snapshot(neutral);
        report("glucose neutral", neutral);
        check("glucose neutral feed pH in the lactic window (pH "
                        + String.format("%.2f", neutralPh) + ")",
                neutralPh > 5.5 && neutralPh < 7.5);
        check("glucose neutral feed compiles only the lactic channel (" + channelIds(neutral) + ")",
                channelIds(neutral).equals(List.of("lactic")));
        double lactic = neutral == null ? 0 : neutral.vessel().getContainer().getMass("lactic_acid");
        check("glucose neutral feed produces lactic acid (" + String.format("%.3f", lactic) + " g)",
                lactic > 0.1);
        check("glucose neutral feed does not run the ethanol channel (ethanol "
                        + String.format("%.3e", neutral == null ? 0
                        : neutral.vessel().getContainer().getMass("ethanol")) + " g)",
                neutral != null && neutral.vessel().getContainer().getMass("ethanol") < 1.0e-9);
        check("pH flips the glucose product distribution (ethanol channel vs lactic channel)",
                acidic != null && neutral != null
                        && hasChannel(acidic, "ethanol") && !hasChannel(acidic, "lactic")
                        && hasChannel(neutral, "lactic") && !hasChannel(neutral, "ethanol"));
    }

    // ------------------------------------------------------ intermediate chain --

    /**
     * Ethanol -> acetaldehyde -> acetic acid across two channel systems: the
     * first phase charges silver only, so the aldehyde channel accumulates its
     * product; adding MnO2 then enables the acetaldehyde oxidation channel,
     * which consumes that intermediate and builds its own cumulative extent.
     */
    private static void intermediateChain()
    {
        Rig chain = rig(new BlockPos(80, 300, 0), 5000, 60.0, 1.5 * (60.0 - 25.0),
                "ethanol", "4.607", "oxygen", "0.8", "silver", "20.0", "water", "1000.0");
        if (chain == null)
        {
            check("intermediate chain rig placed", false);
            return;
        }
        run(chain, 100);
        snapshot(chain);
        double intermediate = chain.vessel().getContainer().getMass("acetaldehyde");
        report("chain phase 1 (aldehyde only)", chain);
        check("intermediate chain: upstream ethanol aldehyde channel is active ("
                        + channelIds(chain) + ")", hasChannel(chain, "aldehyde"));
        check("intermediate chain: downstream reaction is absent before the intermediate exists",
                !chain.vessel().getSimChannelReactionIds().contains(ACETALDEHYDE_OXIDATION));
        check("intermediate chain: acetaldehyde intermediate accumulates ("
                        + String.format("%.4f", intermediate) + " g)", intermediate > 1.0e-4);

        chain.vessel().getContainer().insert("manganese_dioxide", 20.0);
        run(chain, 100);
        snapshot(chain);
        report("chain phase 2 (+MnO2)", chain);
        double acetic = chain.vessel().getContainer().getMass("acetic_acid");
        check("intermediate chain: downstream acetaldehyde oxidation channel becomes active",
                chain.vessel().getSimChannelReactionIds().contains(ACETALDEHYDE_OXIDATION));
        check("intermediate chain: downstream channel builds a cumulative extent ("
                        + String.format("%.5f", channelCumulative(chain, "oxidation")) + " mol)",
                channelCumulative(chain, "oxidation") > 0.0);
        check("intermediate chain: acetic acid accumulates (" + String.format("%.4f", acetic) + " g)",
                acetic > 1.0e-6);
        check("intermediate chain: ethanol is consumed",
                chain.vessel().getContainer().getMass("ethanol") < 4.607 - 1.0e-3);
    }

    // ---------------------------------------------------- poison/regeneration --

    /**
     * Channel-level catalyst poison/regeneration: sulfur blocks the silver
     * aldehyde channel until hydrogen is present (the declared regenerant).
     */
    private static void poisonAndRegeneration()
    {
        Rig poisoned = rig(new BlockPos(96, 300, 0), 5000, 60.0, 1.5 * (60.0 - 25.0),
                "ethanol", "4.607", "oxygen", "0.4", "silver", "20.0", "sulfur", "1.0",
                "water", "1000.0");
        if (poisoned == null)
        {
            check("poisoned rig placed", false);
            return;
        }
        run(poisoned, 100);
        snapshot(poisoned);
        report("poisoned silver", poisoned);
        check("poisoned silver channel is gated out of the channel table ("
                        + channelIds(poisoned) + ")", !hasChannel(poisoned, "aldehyde"));
        check("poisoned channel has no cumulative production ("
                        + String.format("%.3f", channelCumulative(poisoned, "aldehyde")) + ")",
                channelCumulative(poisoned, "aldehyde") < 0);

        poisoned.vessel().getContainer().insert("hydrogen", 0.002);
        run(poisoned, 100);
        snapshot(poisoned);
        report("regenerated silver", poisoned);
        check("hydrogen regeneration re-enables the channel (" + channelIds(poisoned) + ")",
                hasChannel(poisoned, "aldehyde"));
        check("regenerated channel builds a positive cumulative extent ("
                        + String.format("%.5f", channelCumulative(poisoned, "aldehyde")) + " mol)",
                channelCumulative(poisoned, "aldehyde") > 0.0);
        check("regenerated channel row shows the silver activity ("
                        + String.format("%.0f%%", channelActivity(poisoned, "aldehyde") * 100) + ")",
                channelActivity(poisoned, "aldehyde") > 0.1);
    }

    // --------------------------------------------------- sync / persistence ----

    /**
     * UI data path: update tag round-trip (client rejoin), bounded incremental
     * sync while channels change, and save/reload of the vessel continuing the
     * reaction with repopulated channel metrics.
     */
    private static void syncAndPersistence()
    {
        BlockPos pos = new BlockPos(112, 300, 8);
        Rig rig = rig(pos, 5000, 60.0, 1.5 * (60.0 - 25.0),
                "ethyne", "0.5208", "hydrogen", "0.0403", "hexane", "65.5", "nickel", "2.0");
        if (rig == null)
        {
            check("sync rig placed", false);
            return;
        }
        run(rig, 20);
        snapshot(rig);
        double cumulativeBefore = channelCumulative(rig, "ethene");
        check("sync: running channel vessel has channel metrics before the snapshot",
                rig.vessel().hasSimChannelMetrics() && cumulativeBefore > 0);

        CompoundTag tag = rig.vessel().getUpdateTag();
        ListTag channels = tag.getList("simChannels", Tag.TAG_COMPOUND);
        check("sync: update tag carries a bounded channel table (" + channels.size() + " rows)",
                channels.size() == rig.vessel().getSimChannelIds().size() && channels.size() <= 8);
        VesselBlockEntity clientCopy = new VesselBlockEntity(pos, level.getBlockState(pos));
        clientCopy.load(tag);
        check("sync: client update tag round-trip restores channel names both languages",
                clientCopy.hasSimChannelMetrics()
                        && clientCopy.getSimChannelIds().equals(rig.vessel().getSimChannelIds())
                        && clientCopy.getSimChannelNamesEn().get(0).equals(
                                rig.vessel().getSimChannelNamesEn().get(0))
                        && clientCopy.getSimChannelNamesZh().get(0).equals(
                                rig.vessel().getSimChannelNamesZh().get(0)));
        check("sync: client snapshot restores rates, cumulative product and conditions",
                Math.abs(clientCopy.getSimChannelRates().get(0)
                        - rig.vessel().getSimChannelRates().get(0)) < 1.0e-12
                        && Math.abs(clientCopy.getSimChannelCumulativeMol().get(0)
                        - rig.vessel().getSimChannelCumulativeMol().get(0)) < 1.0e-12
                        && Math.abs(clientCopy.getSimChannelProductGrams().get(0)
                        - rig.vessel().getSimChannelProductGrams().get(0)) < 1.0e-12
                        && !clientCopy.getSimChannelConditions().get(0).isEmpty());
        check("sync: panel diagnostics (phase/main) are present for the channel reaction ("
                        + clientCopy.getSimPhase() + "/" + clientCopy.getSimMain() + ")",
                !clientCopy.getSimPhase().isEmpty() && !clientCopy.getSimMain().isEmpty());
        double cumulativeSnapshot = channelCumulative(rig, "ethene");
        run(rig, 5);
        snapshot(rig);
        check("sync: channel cumulative metrics update between snapshots ("
                        + String.format("%.4f", cumulativeSnapshot) + " -> "
                        + String.format("%.4f", channelCumulative(rig, "ethene")) + " mol)",
                channelCumulative(rig, "ethene") > cumulativeSnapshot);

        // incremental sync: at most one snapshot per 20 ticks, never per tick
        int before = rig.vessel().syncCount();
        run(rig, 10); // 100 vessel ticks
        int sent = rig.vessel().syncCount() - before;
        check("sync: 100 vessel ticks send at most 6 update tags (" + sent + ")",
                sent >= 1 && sent <= 6);

        // save/reload: the reaction continues and the channel table is rebuilt
        snapshot(rig);
        double cumulativeRun = channelCumulative(rig, "ethene");
        CompoundTag saved = rig.vessel().saveWithoutMetadata();
        rig.vessel().load(saved);
        double etheneReloaded = rig.vessel().getContainer().getMass("ethene");
        run(rig, 20);
        snapshot(rig);
        check("persistence: save/reload keeps the vessel contents ("
                        + String.format("%.3f", etheneReloaded) + " g ethene right after load)",
                etheneReloaded > 0);
        check("persistence: channel metrics are repopulated after reload ("
                        + channelIds(rig) + ")",
                rig.vessel().hasSimChannelMetrics() && hasChannel(rig, "ethene"));
        check("persistence: cumulative extent restarts and grows after reload (was "
                        + String.format("%.4f", cumulativeRun) + ", now "
                        + String.format("%.4f", channelCumulative(rig, "ethene")) + " mol)",
                channelCumulative(rig, "ethene") > 0
                        && channelCumulative(rig, "ethene") < cumulativeRun + 1.0e-9);
        check("persistence: post-reload channel table has finite rates/cumulative/activity",
                finiteChannelNumbers(rig));
    }

    // ------------------------------------------------------ legacy interface ----

    /** A single-channel (legacy) reaction must keep the old reactor panel data path. */
    private static void legacyInterfaceUnchanged()
    {
        // reversible esterification: it reaches an equilibrium instead of
        // completing, so the legacy panel keeps an active reaction to display
        Rig legacy = rig(new BlockPos(112, 316, 8), 500, 80.0, 1.5 * (80.0 - 25.0),
                "ethanol", "46.07", "acetic_acid", "60.05", "sulfuric_acid", "5.0");
        if (legacy == null)
        {
            check("legacy interface: vessel placed", false);
            return;
        }
        run(legacy, 100);
        report("legacy esterification", legacy);
        CompoundTag tag = legacy.vessel().getUpdateTag();
        check("legacy interface: no channel metrics for a single-channel reaction",
                !legacy.vessel().hasSimChannelMetrics() && legacy.vessel().getSimChannelIds().isEmpty());
        check("legacy interface: update tag carries an empty channel table",
                tag.getList("simChannels", Tag.TAG_COMPOUND).isEmpty());
        List<String> tagRateIds = new java.util.ArrayList<>();
        ListTag tagRates = tag.getList("simRates", Tag.TAG_COMPOUND);
        for (int i = 0; i < tagRates.size(); i++) tagRateIds.add(tagRates.getCompound(i).getString("id"));
        check("legacy interface: update tag still carries the legacy ODE rate rows ("
                        + tagRateIds + ")",
                !tagRateIds.isEmpty() && tagRateIds.contains("esterification"));
        check("legacy interface: legacy reaction is active ("
                        + legacy.vessel().getActiveReaction() + ")",
                legacy.vessel().getActiveReaction() != null
                        && !legacy.vessel().getActiveReaction().isEmpty());
    }
}
