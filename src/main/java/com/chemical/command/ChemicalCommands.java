package com.chemical.command;

import com.chemical.ChemicalMod;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * {@code /chemical} debug commands: inspect (held item + looked-at vessel),
 * dump substance/reaction (full data-driven definitions), debug reactor
 * (rich vessel state) and reload (hot-reload the data tables).
 */
public final class ChemicalCommands
{
    private ChemicalCommands()
    {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher)
    {
        dispatcher.register(Commands.literal("chemical")
                .then(Commands.literal("inspect").executes(ctx -> inspect(ctx.getSource())))
                .then(Commands.literal("dump")
                        .then(Commands.literal("substance")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> dumpSubstance(ctx.getSource(), StringArgumentType.getString(ctx, "id")))))
                        .then(Commands.literal("reaction")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> dumpReaction(ctx.getSource(), StringArgumentType.getString(ctx, "id"))))))
                .then(Commands.literal("audit")
                        .then(Commands.literal("content").executes(ctx -> auditContent(ctx.getSource()))))
                .then(Commands.literal("give")
                        .then(Commands.literal("apparatus")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> giveApparatus(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "id"))))))
                .then(Commands.literal("machine")
                        .then(Commands.literal("power")
                                .then(Commands.argument("watts",
                                                com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 2000))
                                        .executes(ctx -> setMachinePower(ctx.getSource(),
                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "watts"))))))
                .then(Commands.literal("vessel")
                        .then(Commands.literal("export").executes(ctx -> vesselExport(ctx.getSource())))
                        .then(Commands.literal("clear").executes(ctx -> vesselClear(ctx.getSource())))
                        .then(Commands.literal("dose")
                                .then(Commands.argument("ml_per_tick",
                                                com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0, 50))
                                        .executes(ctx -> vesselDose(ctx.getSource(),
                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(ctx, "ml_per_tick"))))))
                .then(Commands.literal("debug")
                        .then(Commands.literal("reactor").executes(ctx -> debugReactor(ctx.getSource())))
                        .then(Commands.literal("network").executes(ctx -> debugNetwork(ctx.getSource()))))
                .then(Commands.literal("reload").requires(src -> src.hasPermission(2))
                        .executes(ctx -> reload(ctx.getSource()))));
    }

    private static int inspect(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        var held = player.getMainHandItem();
        source.sendSuccess(() -> Component.literal(
                "held item: " + held.getItem().builtInRegistryHolder().key().location()
                        + " count=" + held.getCount()), false);
        source.sendSuccess(() -> Component.literal(
                "held container NBT: " + held.getTagElement("container")), false);
        held.getCapability(ChemicalContainerCapability.CAPABILITY).ifPresent(c ->
                source.sendSuccess(() -> Component.literal(
                        "held capability: capacity=" + c.getCapacity()
                                + " mL, contents=" + c.getContents()
                                + ", occupied=" + String.format("%.2f", c.getTotalVolume()) + " mL"), false));

        var vessel = lookedAtVessel(source);
        if (vessel != null)
            vesselLines(source, vessel);
        return 1;
    }

    private static int dumpSubstance(CommandSourceStack source, String id) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        var s = com.chemical.chemistry.SubstanceManager.get(id);
        if (s.isEmpty())
        {
            source.sendFailure(Component.literal("unknown substance: " + id));
            return 0;
        }
        var sub = s.get();
        source.sendSuccess(() -> Component.literal(
                "substance " + id + " = " + sub.formula()
                        + " | " + sub.nameEn() + " / " + sub.nameZh()
                        + " | state=" + sub.state()
                        + " | density=" + sub.density() + " g/mL"
                        + " | molar=" + sub.molarMass() + " g/mol"
                        + " | mp=" + sub.meltingC() + " C bp=" + sub.boilingC() + " C"
                        + " | flags=" + sub.flags()), false);
        com.chemical.chemistry.AcidityRegistry.get(id).ifPresent(a -> source.sendSuccess(() ->
                Component.literal("  acidity: " + (a.base() ? "base" : "acid")
                        + (a.strong() ? " strong" : " weak pKa=" + a.pKa())), false));
        source.sendSuccess(() -> Component.literal(
                "  specific heat: " + com.chemical.chemistry.ThermoRegistry.specificHeat(id, sub.state()) + " J/g/K"), false);
        return 1;
    }

    private static int dumpReaction(CommandSourceStack source, String id) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        var r = com.chemical.reaction.ReactionRegistry.get(id);
        if (r.isEmpty())
        {
            source.sendFailure(Component.literal("unknown reaction: " + id));
            return 0;
        }
        var reaction = r.get();
        source.sendSuccess(() -> Component.literal(
                "reaction " + id + " op=" + reaction.op()
                        + " | inputs=" + reaction.inputs()
                        + " | catalysts=" + reaction.catalysts()
                        + " | outputs=" + reaction.outputs()
                        + " | flags=" + reaction.vesselFlags()), false);
        source.sendSuccess(() -> Component.literal(
                "  temp " + reaction.minTemperature() + ".." + reaction.maxTemperature()
                        + " C, heat=" + reaction.requiresHeat() + " stir=" + reaction.requiresStir()
                        + " sealed=" + reaction.requiresSealed()
                        + " duration=" + reaction.durationTicks()
                        + " exotherm=" + reaction.exotherm()
                        + " enthalpy=" + reaction.enthalpyKj()
                        + " kinetics=" + (reaction.kinetics() == null ? "none" : reaction.kinetics())), false);
        return 1;
    }

    private static int setMachinePower(CommandSourceStack source, int watts)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        var hit = source.getPlayerOrException().pick(6.0, 0.0f, false);
        var pos = net.minecraft.core.BlockPos.containing(hit.getLocation());
        if (!(source.getLevel().getBlockEntity(pos)
                instanceof com.chemical.blockentity.MachineSettingsBlockEntity machine))
        {
            source.sendFailure(Component.literal("look at a machine"));
            return 0;
        }
        machine.setPowerWatts(watts);
        source.sendSuccess(() -> Component.literal("heater power set to " + watts + " W"), true);
        return 1;
    }

    private static int vesselDose(CommandSourceStack source, double mlPerTick)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        VesselBlockEntity vessel = lookedAtVessel(source);
        if (vessel == null)
        {
            source.sendFailure(Component.literal("look at a vessel"));
            return 0;
        }
        vessel.setDoseMlPerTick(mlPerTick);
        source.sendSuccess(() -> Component.literal(String.format(
                "dropping funnel dose: %.1f mL/tick (reservoir %.0f mL)", mlPerTick,
                vessel.getDosingBuffer().getTotalVolume())), true);
        return 1;
    }

    private static int vesselExport(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        VesselBlockEntity vessel = lookedAtVessel(source);
        if (vessel == null)
        {
            source.sendFailure(Component.literal("look at a vessel"));
            return 0;
        }
        String json = vessel.getContainer().getContents().entrySet().stream()
                .map(e -> String.format("{\"id\":\"%s\",\"mass\":%.3f,\"purity\":%.3f}",
                        e.getKey(), e.getValue(), vessel.getContainer().getPurity(e.getKey())))
                .reduce((a, b) -> a + "," + b).orElse("");
        String line = "{\"apparatus\":\"" + vessel.getApparatusId() + "\",\"temperature\":"
                + String.format("%.1f", vessel.getContainer().getTemperature())
                + ",\"sealed\":" + vessel.getContainer().isSealed()
                + ",\"contents\":[" + json + "]}";
        source.sendSuccess(() -> Component.literal(line), false);
        ChemicalMod.LOGGER.info("Vessel export at {}: {}", vessel.getBlockPos().toShortString(), line);
        return 1;
    }

    private static int vesselClear(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        VesselBlockEntity vessel = lookedAtVessel(source);
        if (vessel == null)
        {
            source.sendFailure(Component.literal("look at a vessel"));
            return 0;
        }
        int removed = vessel.clearMissingContent();
        if (removed == 0)
            source.sendSuccess(() -> Component.literal("no missing content in the vessel"), false);
        else
            source.sendSuccess(() -> Component.literal("cleared " + removed + " missing substance(s)"), false);
        return 1;
    }

    private static int giveApparatus(CommandSourceStack source, String id)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        var type = com.chemical.apparatus.ApparatusRegistry.get(id);
        if (type.isEmpty())
        {
            source.sendFailure(Component.literal("unknown apparatus: " + id));
            return 0;
        }
        var stack = com.chemical.ChemicalRegistries.apparatusStack(id, type.get().defaultCapacity());
        if (stack.isEmpty())
        {
            source.sendFailure(Component.literal("apparatus has no item: " + id));
            return 0;
        }
        player.getInventory().add(stack);
        source.sendSuccess(() -> Component.literal("gave " + id), false);
        return 1;
    }

    private static int auditContent(CommandSourceStack source)
    {
        var problems = com.chemical.content.ReferenceValidator.validate();
        if (problems.isEmpty())
        {
            source.sendSuccess(() -> Component.literal("content audit: ok"), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal("content audit: " + problems.size() + " problem(s)"), false);
        for (String problem : problems)
            source.sendSuccess(() -> Component.literal("  " + problem), false);
        return 1;
    }

    private static int debugNetwork(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        HitResult hit = player.pick(8.0, 0.0f, false);
        if (!(hit instanceof BlockHitResult bhr))
        {
            source.sendFailure(Component.literal("look at a pipe / vessel / pump"));
            return 0;
        }
        var network = com.chemical.apparatus.network.NetworkScheduler.networkAt(player.level(), bhr.getBlockPos());
        if (network == null)
        {
            source.sendSuccess(() -> Component.literal(
                    "no apparatus network at " + bhr.getBlockPos().toShortString()), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal(String.format(
                "network @%s: %d nodes, %d edges, %s, tick %d us, %d ticks",
                network.seed().toShortString(), network.nodeCount(), network.edgeCount(),
                network.active() ? "ACTIVE" : "idle", network.lastTickCostNs() / 1000,
                network.tickCount())), false);
        for (String line : com.chemical.apparatus.network.NetworkVisualState.describe(network, player.level()))
            source.sendSuccess(() -> Component.literal("  " + line), false);
        return 1;
    }

    private static int debugReactor(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        var vessel = lookedAtVessel(source);
        if (vessel == null)
        {
            source.sendFailure(Component.literal("look at a vessel"));
            return 0;
        }
        vesselLines(source, vessel);
        var container = vessel.getContainer();
        source.sendSuccess(() -> Component.literal(
                "progress=" + String.format("%.2f", vessel.getReactionProgress())
                        + " active=" + (vessel.getActiveReaction().isEmpty() ? "none" : vessel.getActiveReaction())
                        + " attachments=" + vessel.getAttachments()), false);
        com.chemical.chemistry.PhCalculator.estimate(container).ifPresent(pH ->
                source.sendSuccess(() -> Component.literal("  pH=" + String.format("%.2f", pH)), false));
        double pressure = com.chemical.chemistry.PressureModel.pressureKpa(container);
        if (pressure > 1e-6)
            source.sendSuccess(() -> Component.literal("  pressure=" + String.format("%.1f", pressure) + " kPa"), false);
        return 1;
    }

    private static int reload(CommandSourceStack source)
    {
        ChemicalMod.reloadData();
        source.sendSuccess(() -> Component.literal(
                "reloaded data tables: " + com.chemical.chemistry.SubstanceManager.all().size()
                        + " substances, " + com.chemical.reaction.ReactionRegistry.all().size()
                        + " reactions"), false);
        return 1;
    }

    private static VesselBlockEntity lookedAtVessel(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        HitResult hit = player.pick(8.0, 0.0f, false);
        if (hit instanceof BlockHitResult bhr)
            return player.level().getBlockEntity(bhr.getBlockPos()) instanceof VesselBlockEntity vessel ? vessel : null;
        return null;
    }

    private static void vesselLines(CommandSourceStack source, VesselBlockEntity vessel)
    {
        var container = vessel.getContainer();
        source.sendSuccess(() -> Component.literal(
                "vessel at " + vessel.getBlockPos().toShortString()
                        + ": apparatus=" + vessel.getApparatusId()
                        + " capacity=" + container.getCapacity() + " mL"
                        + ", contents=" + container.getContents()
                        + ", occupied=" + String.format("%.2f", container.getTotalVolume()) + " mL"
                        + ", sealed=" + container.isSealed()
                        + ", temp=" + String.format("%.1f", container.getTemperature())), false);
    }
}
