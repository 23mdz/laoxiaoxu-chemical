package com.chemical.command;

import com.chemical.apparatus.multiblock.MultiblockPatterns;
import com.chemical.blockentity.MultiblockControllerBlockEntity;
import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockMatch;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockPatternRegistry;
import com.chemical.core.multiblock.MultiblockScaling;
import com.chemical.core.multiblock.MultiblockState;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /chemical multiblock ...} (V9-a, mounted under the existing
 * {@code /chemical} root, permission 2):
 *
 * <pre>
 * /chemical multiblock list
 * /chemical multiblock status [pos]
 * /chemical multiblock pos <pos>
 * /chemical multiblock inspect [pos]
 * /chemical multiblock validate [pos]
 * /chemical multiblock assemble [pos] [pattern]
 * /chemical multiblock disassemble [pos]
 * </pre>
 *
 * <p>Without an explicit position the command uses the controller the player is
 * looking at (within 8 blocks). Every world access checks chunk load and (for a
 * player) a 64-block range; console sources may pass a pos. {@code validate} is
 * read-only; {@code assemble}/{@code disassemble} mirror the UI state machine
 * (no shell block is ever placed or removed).</p>
 */
public final class MultiblockCommands
{
    private static final double MAX_DISTANCE_SQR = 64.0 * 64.0;

    private MultiblockCommands()
    {
    }

    /** Builds the {@code multiblock} literal subtree; mounted by {@link ChemicalCommands#register}. */
    public static LiteralArgumentBuilder<CommandSourceStack> node()
    {
        return Commands.literal("multiblock")
                .then(Commands.literal("list").executes(ctx -> list(ctx.getSource())))
                .then(Commands.literal("status")
                        .executes(ctx -> status(ctx.getSource(), null))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(ctx -> status(ctx.getSource(),
                                        BlockPosArgument.getBlockPos(ctx, "pos")))))
                // explicit positional spelling requested for the 9-a query surface
                .then(Commands.literal("pos")
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(ctx -> status(ctx.getSource(),
                                        BlockPosArgument.getBlockPos(ctx, "pos")))))
                .then(Commands.literal("inspect")
                        .executes(ctx -> status(ctx.getSource(), null))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(ctx -> status(ctx.getSource(),
                                        BlockPosArgument.getBlockPos(ctx, "pos")))))
                .then(Commands.literal("validate")
                        .executes(ctx -> validate(ctx.getSource(), null))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(ctx -> validate(ctx.getSource(),
                                        BlockPosArgument.getBlockPos(ctx, "pos")))))
                .then(Commands.literal("assemble")
                        .executes(ctx -> assemble(ctx.getSource(), null, null))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(ctx -> assemble(ctx.getSource(),
                                        BlockPosArgument.getBlockPos(ctx, "pos"), null))
                                .then(Commands.argument("pattern", StringArgumentType.word())
                                        .executes(ctx -> assemble(ctx.getSource(),
                                                BlockPosArgument.getBlockPos(ctx, "pos"),
                                                StringArgumentType.getString(ctx, "pattern"))))))
                .then(Commands.literal("disassemble")
                        .executes(ctx -> disassemble(ctx.getSource(), null))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(ctx -> disassemble(ctx.getSource(),
                                        BlockPosArgument.getBlockPos(ctx, "pos")))));
    }

    // ------------------------------------------------------------- commands ---

    private static int list(CommandSourceStack source)
    {
        MultiblockPatternRegistry.Snapshot snapshot = MultiblockPatterns.snapshot();
        send(source, formatList(snapshot));
        return snapshot.patterns().size();
    }

    private static int status(CommandSourceStack source, @Nullable BlockPos pos)
    {
        BlockPos target = targetPos(source, pos);
        if (target == null) return 0;
        MultiblockControllerBlockEntity be = controller(source, target);
        if (be == null) return 0;
        StatusView view = statusView(be);
        send(source, formatStatus(view));
        return 1;
    }

    private static int validate(CommandSourceStack source, @Nullable BlockPos pos)
    {
        BlockPos target = targetPos(source, pos);
        if (target == null) return 0;
        MultiblockControllerBlockEntity be = controller(source, target);
        if (be == null) return 0;
        MultiblockMatch match = be.validateReadOnly();
        send(source, formatMatch(match));
        return match.matched() ? 1 : 0;
    }

    private static int assemble(CommandSourceStack source, @Nullable BlockPos pos, @Nullable String patternText)
    {
        BlockPos target = targetPos(source, pos);
        if (target == null) return 0;
        MultiblockControllerBlockEntity be = controller(source, target);
        if (be == null) return 0;
        if (be.multiblockState() == MultiblockState.FORMED || be.multiblockState() == MultiblockState.UNLOADED)
        {
            source.sendFailure(Component.literal("controller at " + target.toShortString()
                    + " is already " + be.multiblockState().persistedName() + "; disassemble it first"));
            return 0;
        }
        if (patternText != null)
        {
            ResourceLocation id = ResourceLocation.tryParse(patternText);
            if (id == null || !be.selectPattern(id))
            {
                source.sendFailure(Component.literal("pattern '" + patternText + "' is not available for this controller"
                        + " (use /chemical multiblock list)"));
                return 0;
            }
        }
        boolean formed = be.assemble();
        StatusView view = statusView(be);
        send(source, formatStatus(view));
        if (!formed)
        {
            MultiblockMatch match = be.lastMatch();
            if (match != null) send(source, formatMatch(match));
        }
        return formed ? 1 : 0;
    }

    private static int disassemble(CommandSourceStack source, @Nullable BlockPos pos)
    {
        BlockPos target = targetPos(source, pos);
        if (target == null) return 0;
        MultiblockControllerBlockEntity be = controller(source, target);
        if (be == null) return 0;
        boolean wasAssembled = be.disassemble();
        source.sendSuccess(() -> Component.literal(wasAssembled
                ? "multiblock at " + target.toShortString() + " disassembled; contents kept"
                : "multiblock at " + target.toShortString() + " was already idle"), false);
        return 1;
    }

    // ---------------------------------------------------------- world access ---

    @Nullable
    private static BlockPos targetPos(CommandSourceStack source, @Nullable BlockPos explicit)
    {
        if (explicit != null) return explicit;
        if (!(source.getEntity() instanceof ServerPlayer player))
        {
            source.sendFailure(Component.literal("a player is required for an implicit target; pass a pos"));
            return null;
        }
        HitResult hit = player.pick(8.0, 0.0F, false);
        if (hit instanceof BlockHitResult blockHit) return blockHit.getBlockPos();
        source.sendFailure(Component.literal("look at a multiblock controller or pass a pos"));
        return null;
    }

    @Nullable
    private static MultiblockControllerBlockEntity controller(CommandSourceStack source, @Nullable BlockPos pos)
    {
        if (pos == null) return null;
        if (source.getEntity() != null
                && source.getPosition().distanceToSqr(Vec3.atCenterOf(pos)) > MAX_DISTANCE_SQR)
        {
            source.sendFailure(Component.literal("multiblock controller at " + pos.toShortString()
                    + " is more than 64 blocks away"));
            return null;
        }
        ServerLevel level = source.getLevel();
        if (level == null)
        {
            source.sendFailure(Component.literal("no server level for this command source"));
            return null;
        }
        if (!level.isLoaded(pos))
        {
            source.sendFailure(Component.literal("chunk at " + pos.toShortString() + " is not loaded"));
            return null;
        }
        if (!(level.getBlockEntity(pos) instanceof MultiblockControllerBlockEntity be))
        {
            source.sendFailure(Component.literal("no multiblock controller at " + pos.toShortString()));
            return null;
        }
        return be;
    }

    private static void send(CommandSourceStack source, List<String> lines)
    {
        for (String line : lines)
            source.sendSuccess(() -> Component.literal(line), false);
    }

    /** Builds the status snapshot, including the pattern maturity and scaled stage count. */
    private static StatusView statusView(MultiblockControllerBlockEntity be)
    {
        MultiblockPattern pattern = be.activePattern();
        if (pattern == null && be.selectedPatternId() != null)
            pattern = MultiblockPatterns.pattern(be.selectedPatternId()).orElse(null);
        Integer stages = pattern != null && pattern.scaling().hasStageCount() ? be.columnStageCount() : null;
        return new StatusView(be.getBlockPos(), be.multiblockState(),
                be.persistedState().persistedName(),
                be.selectedPatternId() == null ? null : be.selectedPatternId().toString(),
                be.baseKindId(), be.getContainer().getCapacity(), be.getContainer().getTotalVolume(),
                diagnostics(be.multiblockDiagnostics()),
                pattern == null ? null : pattern.maturity().name(), stages);
    }

    // ------------------------------------------------------- pure formatting ---

    /** Snapshot of the fields shown by {@code status}/{@code inspect}. */
    public record StatusView(BlockPos pos, MultiblockState state, String persistedState,
                             @Nullable String patternId, String baseKind, int capacityMl,
                             double contentsMl, List<String> diagnostics,
                             @Nullable String maturity, @Nullable Integer stageCount)
    {
        public StatusView
        {
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }

        /** V9-a snapshot shape: maturity and stage count are resolved from the pattern when present. */
        public StatusView(BlockPos pos, MultiblockState state, String persistedState,
                          @Nullable String patternId, String baseKind, int capacityMl,
                          double contentsMl, List<String> diagnostics)
        {
            this(pos, state, persistedState, patternId, baseKind, capacityMl, contentsMl, diagnostics,
                    null, null);
        }
    }

    /** Converts diagnostics to the stable {@code CODE: message} lines shown by the command. */
    public static List<String> diagnostics(List<MultiblockDiagnostic> diagnostics)
    {
        List<String> lines = new ArrayList<>();
        if (diagnostics == null) return lines;
        for (MultiblockDiagnostic diagnostic : diagnostics)
            lines.add(diagnostic.severity().name().toLowerCase(Locale.ROOT) + " " + diagnostic.code()
                    + ": " + diagnostic.message());
        return lines;
    }

    /** Pure formatter of {@code /chemical multiblock list}. */
    public static List<String> formatList(MultiblockPatternRegistry.Snapshot snapshot)
    {
        List<String> lines = new ArrayList<>();
        lines.add("multiblock patterns (revision " + snapshot.revision() + "):");
        List<MultiblockPattern> patterns = snapshot.sorted();
        if (patterns.isEmpty()) lines.add("  (none loaded; check data/<namespace>/multiblocks/*.json)");
        for (MultiblockPattern pattern : patterns)
        {
            StringBuilder portText = new StringBuilder();
            for (MultiblockPattern.Port port : pattern.ports())
            {
                if (portText.length() > 0) portText.append(',');
                portText.append(port.name()).append('(').append(port.direction()).append(',')
                        .append(port.face().name().toLowerCase(Locale.ROOT)).append(')');
            }
            String scaling = scalingText(pattern);
            lines.add("  " + pattern.id() + " [" + pattern.maturity() + "] base_kind=" + pattern.baseKind()
                    + " controller=" + pattern.controller()
                    + " bounds=" + pattern.min().toShortString() + ".." + pattern.max().toShortString()
                    + " cells=" + pattern.cellCount() + " interior=" + pattern.interiorCount()
                    + " shell_layers=" + pattern.shellLayerCount()
                    + " ports=" + portText + scaling);
        }
        for (MultiblockDiagnostic diagnostic : snapshot.diagnostics())
            lines.add("  " + diagnostic.severity().name().toLowerCase(Locale.ROOT) + " " + diagnostic.code()
                    + ": " + diagnostic.message());
        return lines;
    }

    /**
     * Human-readable scaling spec of a pattern: the declared mode/inputs plus
     * the effective value for the pattern's own interior / shell-layer counts.
     */
    private static String scalingText(MultiblockPattern pattern)
    {
        MultiblockScaling scaling = pattern.scaling();
        List<String> parts = new ArrayList<>();
        if (scaling.capacityMl() != null)
            parts.add("capacity=fixed " + scaling.capacityMl() + "mL");
        else if (scaling.capacityPerInterior() != null)
        {
            MultiblockScaling.CapacityRamp ramp = scaling.capacityPerInterior();
            parts.add("capacity=per_interior(base=" + ramp.base() + ",value=" + ramp.value()
                    + ",min=" + ramp.min() + ",max=" + ramp.max() + " -> "
                    + ramp.apply(pattern.interiorCount()) + "mL for " + pattern.interiorCount() + " interior)");
        }
        if (scaling.stageCount() != null)
            parts.add("stages=fixed " + scaling.stageCount());
        else if (scaling.stagePerShellLayer() != null)
        {
            MultiblockScaling.StageRamp ramp = scaling.stagePerShellLayer();
            parts.add("stages=per_shell_layer(base=" + ramp.base() + ",value=" + ramp.value()
                    + ",min=" + ramp.min() + ",max=" + ramp.max() + " -> "
                    + ramp.apply(pattern.shellLayerCount()) + " for " + pattern.shellLayerCount() + " layers)");
        }
        return parts.isEmpty() ? " scaling=base" : " scaling=" + String.join(" ", parts);
    }

    /** Pure formatter of {@code status}/{@code inspect}/{@code pos}. */
    public static List<String> formatStatus(StatusView view)
    {
        List<String> lines = new ArrayList<>();
        lines.add("multiblock controller at " + view.pos().toShortString());
        lines.add("  state: " + view.state().persistedName()
                + (view.state().persistable() ? "" : " (transient; persisted intent " + view.persistedState() + ")"));
        lines.add("  pattern: " + (view.patternId() == null ? "none" : view.patternId()));
        lines.add("  base_kind: " + view.baseKind());
        if (view.maturity() != null) lines.add("  maturity: " + view.maturity());
        if (view.stageCount() != null) lines.add("  stages: " + view.stageCount());
        lines.add(String.format(Locale.ROOT, "  capacity: %d mL, contents: %.2f mL",
                view.capacityMl(), view.contentsMl()));
        if (view.diagnostics().isEmpty()) lines.add("  diagnostics: none");
        else for (String diagnostic : view.diagnostics()) lines.add("  diagnostic: " + diagnostic);
        return lines;
    }

    /** Pure formatter of a structure-check result. */
    public static List<String> formatMatch(MultiblockMatch match)
    {
        List<String> lines = new ArrayList<>();
        String verdict = match.matched() ? "OK" : match.unloaded() ? "UNLOADED" : "MISMATCH";
        lines.add("structure check: " + verdict + " (cells=" + match.checkedCells()
                + ", mismatches=" + match.mismatches() + ", interior=" + match.interiorCount() + ")");
        for (MultiblockDiagnostic diagnostic : match.diagnostics())
        {
            StringBuilder line = new StringBuilder("  ")
                    .append(diagnostic.severity().name().toLowerCase(Locale.ROOT)).append(' ')
                    .append(diagnostic.code()).append(' ');
            if (diagnostic.world() != null) line.append(diagnostic.world().toShortString()).append(' ');
            line.append(diagnostic.message());
            lines.add(line.toString());
        }
        return lines;
    }
}
