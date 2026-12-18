package com.chemical.blockentity;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.IApparatusConfigurable;
import com.chemical.apparatus.PortType;
import com.chemical.apparatus.SealState;
import com.chemical.apparatus.flowsheet.FlowsheetPortNaming;
import com.chemical.apparatus.multiblock.LevelStructureView;
import com.chemical.apparatus.multiblock.MultiblockNbt;
import com.chemical.apparatus.multiblock.MultiblockPatterns;
import com.chemical.apparatus.multiblock.MultiblockService;
import com.chemical.apparatus.multiblock.MultiblockUiPayload;
import com.chemical.apparatus.network.NetworkCompat;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.block.MultiblockControllerBlock;
import com.chemical.menu.MultiblockMenu;
import com.chemical.core.flowsheet.FlowsheetApi;
import com.chemical.core.multiblock.Dir;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockLifecycle;
import com.chemical.core.multiblock.MultiblockMatch;
import com.chemical.core.multiblock.MultiblockMatcher;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockScaling;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.core.save.SaveCategory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * V9-a multiblock controller (not the PID {@code ControllerBlockEntity}).
 *
 * <p>The controller extends {@link ContinuousProcessBlockEntity}, so
 * {@code ProcessUnits}, {@code ProcessMenu}, the flowsheet compiler and the
 * fixed-step scheduler treat it as a continuous process device; the pattern's
 * {@code base_kind} selects CSTR or distillation. The structure itself is a
 * logical state only: forming never places or replaces shell blocks, and the
 * shell blocks are only read.</p>
 *
 * <p>States: {@code IDLE} (never assembled), {@code FORMED} (matched, ports
 * open), {@code BROKEN} (was formed, now mismatched; contents kept) and the
 * transient {@code UNLOADED} (a member chunk is not loaded). Only
 * idle/formed/broken are persisted; {@code UNLOADED} keeps the persisted
 * intent and closes the ports.</p>
 */
public class MultiblockControllerBlockEntity extends ContinuousProcessBlockEntity
        implements FlowsheetPortNaming, IApparatusConfigurable
{
    /** Item NBT key carrying the process payload + pattern/base_kind. */
    public static final String ITEM_DATA = "multiblock";
    /** Safety re-check period while formed/broken (ticks). */
    public static final int VALIDATION_INTERVAL_TICKS = 20;

    private ResourceLocation patternId;
    @Nullable
    private MultiblockPattern activePattern;
    private MultiblockState multiblockState = MultiblockState.IDLE;
    /** Last persisted intent; UNLOADED never overwrites it. */
    private MultiblockState persistedState = MultiblockState.IDLE;
    @Nullable
    private MultiblockMatch lastMatch;
    private List<MultiblockDiagnostic> diagnostics = List.of();
    /**
     * V9-a.1 client-only transient UI payload (decoded by the menu screen).
     * Written into the update tag by {@link #getUpdateTag()} and never saved.
     */
    @Nullable
    private CompoundTag clientUi;
    private long lastSeenRevision = -1;
    private int validationTimer;
    private boolean needsValidation = true;
    private boolean structureDirty;

    public MultiblockControllerBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.MULTIBLOCK_CONTROLLER_BLOCK_ENTITY.get(), pos, state, Kind.CSTR);
    }

    // ------------------------------------------------------------ accessors --

    public MultiblockState multiblockState()
    {
        return multiblockState;
    }

    /** Last state written to disk (idle/formed/broken); never UNLOADED. */
    public MultiblockState persistedState()
    {
        return persistedState;
    }

    @Nullable
    public ResourceLocation selectedPatternId()
    {
        return patternId;
    }

    @Nullable
    public MultiblockPattern activePattern()
    {
        return activePattern;
    }

    @Nullable
    public MultiblockMatch lastMatch()
    {
        return lastMatch;
    }

    public List<MultiblockDiagnostic> multiblockDiagnostics()
    {
        return diagnostics;
    }

    public String baseKindId()
    {
        return deviceKind().blockId();
    }

    /** Marks the structure for a re-check on the next server tick (block event hook). */
    public void markStructureDirty()
    {
        structureDirty = true;
    }

    // ---------------------------------------------------------------- tick ---

    /** Server ticker entry point (the block registers this for the server side only). */
    public static void serverTick(Level level, BlockPos pos, BlockState state, MultiblockControllerBlockEntity be)
    {
        if (level == null || level.isClientSide) return;
        ContinuousProcessBlockEntity.tick(level, pos, state, be);
        be.tickMultiblock(level, pos);
    }

    private void tickMultiblock(Level level, BlockPos pos)
    {
        validationTimer++;
        long revision = MultiblockPatterns.revision();
        if (revision != lastSeenRevision)
        {
            lastSeenRevision = revision;
            needsValidation = true;
        }
        if (!needsValidation && !structureDirty)
        {
            if (validationTimer < VALIDATION_INTERVAL_TICKS) return;
            validationTimer = 0;
            if (!MultiblockLifecycle.trackStructure(persistedState)
                    && multiblockState != MultiblockState.UNLOADED) return;
            needsValidation = true;
        }
        boolean validate = needsValidation || structureDirty;
        needsValidation = false;
        structureDirty = false;
        if (validate) validateStructure(level, pos);
    }

    // --------------------------------------------------------- state machine --

    /**
     * Read-only re-validation of the persisted intent (formed/broken). IDLE is
     * never auto-assembled; only {@link #assemble()} can move IDLE to FORMED.
     */
    private void validateStructure(Level level, BlockPos pos)
    {
        if (!MultiblockLifecycle.trackStructure(persistedState)
                && multiblockState != MultiblockState.UNLOADED) return;
        Resolution resolution = resolvePattern(true);
        List<MultiblockDiagnostic> notes = resolution.notes();
        MultiblockPattern pattern = resolution.pattern();
        if (pattern == null)
        {
            activePattern = null;
            lastMatch = null;
            List<MultiblockDiagnostic> unknown = new ArrayList<>(notes);
            unknown.add(error("PATTERN_UNKNOWN",
                    "no multiblock pattern is loaded; check /chemical multiblock list"));
            setDiagnostics(unknown);
            if (persistedState != MultiblockState.IDLE) transition(level, pos, MultiblockState.BROKEN);
            return;
        }
        activePattern = pattern;
        MultiblockMatch match = resolution.match();
        if (match == null) match = match(pattern);
        lastMatch = match;
        MultiblockLifecycle.Outcome outcome = match.unloaded()
                ? MultiblockLifecycle.Outcome.UNLOADED
                : match.matched() ? MultiblockLifecycle.Outcome.MATCH : MultiblockLifecycle.Outcome.MISMATCH;
        MultiblockState next = MultiblockLifecycle.evaluate(persistedState, outcome);
        if (next == MultiblockState.UNLOADED)
        {
            // transient: close the ports, keep the intent, do not force-load chunks
            List<MultiblockDiagnostic> unloadedDiagnostics = new ArrayList<>(notes);
            unloadedDiagnostics.addAll(match.diagnostics());
            setDiagnostics(unloadedDiagnostics);
            if (multiblockState != MultiblockState.UNLOADED)
            {
                multiblockState = MultiblockState.UNLOADED;
                setFormed(level, pos, false);
                NetworkScheduler.invalidate(level, pos);
                setChanged();
            }
            return;
        }
        if (next == MultiblockState.FORMED)
        {
            List<MultiblockDiagnostic> formedDiagnostics = new ArrayList<>(notes);
            formedDiagnostics.addAll(match.diagnostics());
            setDiagnostics(formedDiagnostics);
            if (multiblockState != MultiblockState.FORMED || persistedState != MultiblockState.FORMED)
                applyFormation(pattern, level, pos);
            return;
        }
        // MISMATCH for a formed/broken intent -> BROKEN (contents kept)
        List<MultiblockDiagnostic> broken = new ArrayList<>(notes);
        broken.addAll(match.diagnostics());
        if (broken.size() < MultiblockMatch.MAX_DIAGNOSTICS)
            broken.add(0, new MultiblockDiagnostic(MultiblockDiagnostic.Severity.WARNING, "STRUCTURE_BROKEN",
                    "structure is broken; contents are kept and ports stay closed until it matches again",
                    null, localPos(pos)));
        setDiagnostics(broken);
        if (persistedState != MultiblockState.BROKEN || multiblockState != MultiblockState.BROKEN)
            transition(level, pos, MultiblockState.BROKEN);
    }

    /** Applies a successful formation (player/command assemble or auto-recovery). */
    private void applyFormation(MultiblockPattern pattern, Level level, BlockPos pos)
    {
        rebindKind(kindForBaseKind(pattern.baseKind()));
        boolean clamped = applyScaling(pattern);
        if (clamped)
        {
            List<MultiblockDiagnostic> list = new ArrayList<>(diagnostics);
            if (list.size() < MultiblockMatch.MAX_DIAGNOSTICS)
                list.add(MultiblockDiagnostic.warning("CAPACITY_CLAMPED",
                        "pattern capacity is smaller than the current contents; capacity kept at "
                                + getContainer().getCapacity() + " mL so nothing is lost"));
            diagnostics = List.copyOf(list);
        }
        multiblockState = MultiblockState.FORMED;
        persistedState = MultiblockState.FORMED;
        setFormed(level, pos, true);
        NetworkScheduler.invalidate(level, pos);
        setChanged();
    }

    private void transition(Level level, BlockPos pos, MultiblockState next)
    {
        multiblockState = next;
        if (next.persistable()) persistedState = next;
        setFormed(level, pos, next == MultiblockState.FORMED);
        NetworkScheduler.invalidate(level, pos);
        setChanged();
    }

    private boolean applyScaling(MultiblockPattern pattern)
    {
        // V9-b: count-driven scaling. The interior count and shell-layer count
        // come from the pattern, the base from the selected base_kind.
        int desired = pattern.scaling().capacityFor(deviceKind().capacityMl(), pattern.interiorCount());
        int capacity = MultiblockScaling.protectContents(desired, getContainer().getTotalVolume());
        getContainer().setCapacity(capacity);
        if (pattern.scaling().hasStageCount())
            setSetting(STAGE_COUNT, (double) pattern.scaling().stageCountFor(
                    MultiblockScaling.DEFAULT_STAGE_COUNT, pattern.shellLayerCount()));
        return capacity > desired;
    }

    /**
     * Explicit assemble (player click / command). Never called automatically for
     * IDLE. Applies the selected pattern (or the first pattern after a removed
     * selection), the base kind and the fixed scaling; contents are never
     * shrunk below their volume.
     */
    public boolean assemble()
    {
        if (level == null || level.isClientSide) return false;
        Resolution resolution = resolvePattern(true);
        MultiblockPattern pattern = resolution.pattern();
        if (pattern == null)
        {
            lastMatch = null;
            setDiagnostics(List.of(error("PATTERN_UNKNOWN",
                    "no multiblock pattern is loaded; check /chemical multiblock list")));
            return false;
        }
        MultiblockMatch match = resolution.match();
        if (match == null) match = match(pattern);
        lastMatch = match;
        List<MultiblockDiagnostic> combined = new ArrayList<>(resolution.notes());
        combined.addAll(match.diagnostics());
        setDiagnostics(combined);
        if (match.unloaded())
        {
            if (persistedState != MultiblockState.IDLE)
            {
                multiblockState = MultiblockState.UNLOADED;
                setFormed(level, worldPosition, false);
                NetworkScheduler.invalidate(level, worldPosition);
                setChanged();
            }
            return false;
        }
        if (!match.matched())
        {
            if (persistedState != MultiblockState.IDLE)
                transition(level, worldPosition, MultiblockState.BROKEN);
            return false;
        }
        activePattern = pattern;
        applyFormation(pattern, level, worldPosition);
        return true;
    }

    /** Explicit disassemble: IDLE, ports closed, contents kept; capacity shrinks only if contents fit. */
    public boolean disassemble()
    {
        if (level == null || level.isClientSide) return false;
        boolean wasAssembled = multiblockState != MultiblockState.IDLE
                || persistedState != MultiblockState.IDLE;
        multiblockState = MultiblockState.IDLE;
        persistedState = MultiblockState.IDLE;
        activePattern = null;
        lastMatch = null;
        setDiagnostics(List.of());
        int baseCapacity = deviceKind().capacityMl();
        if (getContainer().getTotalVolume() <= baseCapacity)
            getContainer().setCapacity(baseCapacity);
        setFormed(level, worldPosition, false);
        NetworkScheduler.invalidate(level, worldPosition);
        setChanged();
        return wasAssembled;
    }

    /**
     * Read-only validation for {@code /chemical multiblock validate}: does not
     * change the state or the persisted selection.
     */
    public MultiblockMatch validateReadOnly()
    {
        if (level == null || level.isClientSide)
            return new MultiblockMatch(false, false, 0, 1, 0,
                    List.of(error("NOT_SERVER", "structure validation needs the server level")));
        Resolution resolution = resolvePattern(false);
        MultiblockPattern pattern = resolution.pattern();
        if (pattern == null)
            return new MultiblockMatch(false, false, 0, 1, 0,
                    List.of(error("PATTERN_UNKNOWN", "no multiblock pattern is loaded")));
        MultiblockMatch match = resolution.match();
        if (match == null) match = match(pattern);
        if (resolution.notes().isEmpty()) return match;
        List<MultiblockDiagnostic> combined = new ArrayList<>(resolution.notes());
        combined.addAll(match.diagnostics());
        if (combined.size() > MultiblockMatch.MAX_DIAGNOSTICS)
            combined = new ArrayList<>(combined.subList(0, MultiblockMatch.MAX_DIAGNOSTICS));
        return new MultiblockMatch(match.matched(), match.unloaded(), match.checkedCells(), match.mismatches(),
                match.interiorCount(), combined);
    }

    /**
     * V9-a.1 menu "validate" action: runs the read-only check and refreshes the
     * transient diagnostics shown by the menu screen. It never changes the
     * structure state, the persisted selection or any container contents.
     */
    public MultiblockMatch validateForUi()
    {
        MultiblockMatch match = validateReadOnly();
        if (level != null && !level.isClientSide)
        {
            lastMatch = match;
            setDiagnostics(match.diagnostics());
        }
        return match;
    }

    /**
     * Selects the pattern a later {@link #assemble()} should use. Refused while
     * formed/unloaded (disassemble first) and for patterns of another controller.
     */
    public boolean selectPattern(@Nullable ResourceLocation id)
    {
        if (id == null || level == null || level.isClientSide) return false;
        if (multiblockState == MultiblockState.FORMED || multiblockState == MultiblockState.UNLOADED)
            return false;
        MultiblockPattern pattern = MultiblockPatterns.pattern(id).orElse(null);
        if (pattern == null || !MultiblockPatterns.CONTROLLER_ID.toString().equals(pattern.controller())) return false;
        patternId = ResourceLocation.tryParse(pattern.id());
        activePattern = null;
        lastMatch = null;
        setChanged();
        return true;
    }

    /**
     * Resolves the pattern for validation/assembly. An explicit loaded selection
     * is always used (a mismatch then reflects the player's choice). With no
     * selection (or a stale one), the first pattern whose structure currently
     * matches is chosen; when none matches, the first pattern for the
     * controller is returned so its diagnostics explain the mismatch. Nothing
     * is persisted unless {@code persistSelection} is true.
     */
    private Resolution resolvePattern(boolean persistSelection)
    {
        List<MultiblockDiagnostic> notes = new ArrayList<>();
        MultiblockPattern chosen = null;
        MultiblockMatch match = null;
        if (patternId != null)
        {
            MultiblockPattern selected = MultiblockPatterns.pattern(patternId).orElse(null);
            if (selected != null)
            {
                chosen = selected;
                match = match(selected);
            }
            else
            {
                notes.add(MultiblockDiagnostic.warning("PATTERN_STALE",
                        "selected pattern " + patternId + " is no longer loaded; searching loaded patterns"));
            }
        }
        if (chosen == null)
        {
            MultiblockPattern fallback = null;
            MultiblockMatch fallbackMatch = null;
            for (MultiblockPattern candidate : MultiblockPatterns.patternsForController())
            {
                MultiblockMatch candidateMatch = match(candidate);
                if (candidateMatch.matched())
                {
                    chosen = candidate;
                    match = candidateMatch;
                    break;
                }
                if (fallback == null)
                {
                    fallback = candidate;
                    fallbackMatch = candidateMatch;
                }
            }
            if (chosen == null && fallback != null)
            {
                chosen = fallback;
                match = fallbackMatch;
            }
        }
        if (chosen != null && persistSelection
                && (patternId == null || !patternId.toString().equals(chosen.id())))
        {
            patternId = ResourceLocation.tryParse(chosen.id());
            setChanged();
        }
        return new Resolution(chosen, match, notes);
    }

    private MultiblockMatch match(MultiblockPattern pattern)
    {
        return MultiblockMatcher.match(pattern, localPos(worldPosition), dir(facing(getBlockState())),
                new LevelStructureView(level));
    }

    private record Resolution(@Nullable MultiblockPattern pattern, @Nullable MultiblockMatch match,
                              List<MultiblockDiagnostic> notes)
    {
    }

    // --------------------------------------------------------- persistence ---

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        MultiblockNbt.Structure structure = MultiblockNbt.read(tag);
        patternId = structure.patternId() == null ? null : ResourceLocation.tryParse(structure.patternId());
        multiblockState = structure.persistedState();
        persistedState = structure.persistedState();
        activePattern = null;
        lastMatch = null;
        diagnostics = List.of();
        rebindKind(kindForBaseKind(structure.baseKind()));
        needsValidation = true;
        structureDirty = false;
        // V9-a.1: the update tag carries a transient UI compound; disk saves never do.
        if (tag.contains(MultiblockUiPayload.KEY, Tag.TAG_COMPOUND))
            clientUi = tag.getCompound(MultiblockUiPayload.KEY).copy();
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        MultiblockNbt.write(tag, patternId == null ? null : patternId.toString(), persistedState,
                deviceKind().blockId());
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        MultiblockNbt.write(tag, patternId == null ? null : patternId.toString(), persistedState,
                deviceKind().blockId());
        tag.put(MultiblockUiPayload.KEY, MultiblockUiPayload.write(this));
        return tag;
    }

    /** Client-side transient UI payload received with the update tag; {@code null} on the server. */
    @Nullable
    public CompoundTag clientUi()
    {
        return clientUi;
    }

    @Override
    protected SaveCategory saveCategory()
    {
        return SaveCategory.MULTIBLOCK;
    }

    /** Item payload for a dropped controller: process data + pattern + base kind + version. */
    public CompoundTag saveMultiblockItem()
    {
        CompoundTag tag = saveProcessData();
        MultiblockNbt.writeItem(tag, patternId == null ? null : patternId.toString(), deviceKind().blockId());
        return tag;
    }

    /** Restores a placed controller item; the controller is IDLE afterwards (never auto-assembled). */
    public void loadMultiblockItem(@Nullable CompoundTag tag)
    {
        if (tag == null) return;
        if (!MultiblockNbt.itemVersionSupported(tag))
        {
            if (ChemicalMod.LOGGER != null)
                ChemicalMod.LOGGER.warn("multiblock controller item has a newer data_version; contents left in the item");
            return;
        }
        loadProcessData(tag);
        MultiblockNbt.Structure structure = MultiblockNbt.readItem(tag);
        patternId = structure.patternId() == null ? null : ResourceLocation.tryParse(structure.patternId());
        rebindKind(kindForBaseKind(structure.baseKind()));
        multiblockState = MultiblockState.IDLE;
        persistedState = MultiblockState.IDLE;
        activePattern = null;
        lastMatch = null;
        diagnostics = List.of();
        needsValidation = true;
        structureDirty = false;
    }

    // --------------------------------------------------------------- network --

    /**
     * V9-a.1: the config wand opens the multiblock screen (assemble / select /
     * diagnostics). Empty-hand interaction lives in {@code MultiblockControllerBlock}.
     */
    @Override
    public InteractionResult configure(Level level, BlockPos pos, Player player, InteractionHand hand)
    {
        if (level == null || level.isClientSide) return InteractionResult.SUCCESS;
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
            MultiblockMenu.open(serverPlayer, pos);
        return InteractionResult.CONSUME;
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        if (level != null && !level.isClientSide) MultiblockService.register(level, this);
        needsValidation = true;
    }

    @Override
    public void setRemoved()
    {
        if (level != null && !level.isClientSide) MultiblockService.unregister(level, worldPosition);
        super.setRemoved();
    }

    @Override
    public String getNodeKind()
    {
        return "multiblock";
    }

    @Override
    public List<NetworkPort> getPorts()
    {
        List<NetworkPort> ports = new ArrayList<>(6);
        if (level == null) return ports;
        if (multiblockState != MultiblockState.FORMED || activePattern == null)
        {
            // V9-a: an unformed / broken / unloaded controller exposes no open
            // tube ports (design: UNLOADED returns an empty port list)
            return ports;
        }
        Direction facing = facing(getBlockState());
        for (Direction direction : Direction.values())
        {
            boolean connects = false;
            if (activePattern.portOnWorldFace(dir(direction), dir(facing)) != null)
            {
                BlockPos neighbour = worldPosition.relative(direction);
                if (level.isLoaded(neighbour))
                    connects = NetworkCompat.isTubeParticipant(level.getBlockState(neighbour));
            }
            ports.add(NetworkPort.of(direction, PortType.TUBE, SealState.OPEN, connects));
        }
        return ports;
    }

    @Override
    public boolean isNetworkActive()
    {
        return multiblockState == MultiblockState.FORMED && super.isNetworkActive();
    }

    @Override
    public Map<String, String> getNodeState()
    {
        Map<String, String> state = new LinkedHashMap<>(super.getNodeState());
        state.put("node", "multiblock");
        state.put("pattern", patternId == null ? "none" : patternId.toString());
        state.put("structure", multiblockState == MultiblockState.BROKEN
                ? "INVALID (" + multiblockState.persistedName() + ")" : multiblockState.persistedName());
        state.put("persisted_state", persistedState.persistedName());
        if (activePattern != null)
        {
            state.put("maturity", activePattern.maturity().name());
            state.put("capacity_ml", Integer.toString(getContainer().getCapacity()));
            state.put("interior", Integer.toString(activePattern.interiorCount()));
            state.put("shell_layers", Integer.toString(activePattern.shellLayerCount()));
            if (activePattern.scaling().hasStageCount())
                state.put("stage_count", Integer.toString(columnStageCount()));
        }
        if (!diagnostics.isEmpty())
        {
            StringBuilder codes = new StringBuilder();
            for (MultiblockDiagnostic diagnostic : diagnostics)
            {
                if (codes.length() > 0) codes.append(',');
                codes.append(diagnostic.code());
            }
            state.put("diagnostics", codes.toString());
        }
        return state;
    }

    // ------------------------------------------------------ semantic ports ---

    @Nullable
    private MultiblockPattern.Port activePort(Direction face)
    {
        if (multiblockState != MultiblockState.FORMED || activePattern == null || face == null || level == null)
            return null;
        return activePattern.portOnWorldFace(dir(face), dir(facing(getBlockState())));
    }

    @Override
    @Nullable
    public String portName(Direction face)
    {
        MultiblockPattern.Port port = activePort(face);
        return port == null ? null : port.name();
    }

    @Override
    @Nullable
    public FlowsheetApi.PortType portType(Direction face)
    {
        return activePort(face) == null ? null : FlowsheetApi.PortType.LIQUID;
    }

    @Override
    @Nullable
    public FlowsheetApi.PortDirection declaredDirection(Direction face)
    {
        MultiblockPattern.Port port = activePort(face);
        return port == null ? null : port.direction();
    }

    // --------------------------------------------------------------- helpers --

    private void setDiagnostics(List<MultiblockDiagnostic> list)
    {
        if (list == null || list.isEmpty())
        {
            diagnostics = List.of();
            return;
        }
        diagnostics = List.copyOf(list.size() <= MultiblockMatch.MAX_DIAGNOSTICS
                ? list : list.subList(0, MultiblockMatch.MAX_DIAGNOSTICS));
    }

    private static MultiblockDiagnostic error(String code, String message)
    {
        return MultiblockDiagnostic.error(code, message);
    }

    private static Direction facing(BlockState state)
    {
        if (state != null && state.getBlock() instanceof MultiblockControllerBlock)
            return state.getValue(MultiblockControllerBlock.FACING);
        return Direction.NORTH;
    }

    private static LocalPos localPos(BlockPos pos)
    {
        return new LocalPos(pos.getX(), pos.getY(), pos.getZ());
    }

    private static Dir dir(Direction direction)
    {
        return switch (direction)
        {
            case NORTH -> Dir.NORTH;
            case EAST -> Dir.EAST;
            case SOUTH -> Dir.SOUTH;
            case WEST -> Dir.WEST;
            case UP -> Dir.UP;
            case DOWN -> Dir.DOWN;
        };
    }

    private void setFormed(Level level, BlockPos pos, boolean formed)
    {
        if (level == null || level.isClientSide) return;
        BlockState current = level.getBlockState(pos);
        if (!(current.getBlock() instanceof MultiblockControllerBlock)) return;
        if (current.getValue(MultiblockControllerBlock.FORMED) == formed) return;
        level.setBlock(pos, current.setValue(MultiblockControllerBlock.FORMED, formed), 3);
    }

    private static Kind kindForBaseKind(@Nullable String baseKind)
    {
        if (baseKind != null)
        {
            for (Kind kind : Kind.values())
                if (kind.blockId().equals(baseKind)) return kind;
        }
        return Kind.CSTR;
    }
}
