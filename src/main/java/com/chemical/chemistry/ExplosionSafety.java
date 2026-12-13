package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.IChemicalContainer;
import com.chemical.core.telemetry.TrendRecorder;
import com.chemical.item.IncidentReport;
import com.chemical.item.IncidentReportItem;
import com.chemical.telemetry.TrendService;
import com.chemical.telemetry.TrendSource;
import com.chemical.telemetry.TrendSources;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Accident explosions, scaled by TNT equivalent mass and bounded by the
 * configurable radius cap. The cap (default 3, hard window 1..8 blocks) is the
 * save-safety guarantee: an accident can damage the machine that failed, never
 * the whole base.
 *
 * <p>{@code preserve_explosion_drops} is the drops half of that guardrail. A
 * preserving blast runs with a {@code DropPreservingCalculator}: the vanilla
 * explosion still decides which blocks it destroys (same ray walk and entity
 * damage as an unprotected blast), but instead of letting the game drop and
 * remove those blocks, the calculator records each block with
 * {@link Block#getDrops(BlockState, ServerLevel, BlockPos, BlockEntity)} (the
 * block entity is still there, so container NBT comes along), suppresses the
 * vanilla drop, and the detonation removes the recorded blocks with
 * {@link Level#removeBlock(BlockPos, boolean)} (no drops) and finally pops the
 * saved stacks once at a safe position. With the option off the blast is the
 * plain vanilla call. Invariant: every block is dropped at most once and the
 * saved stacks are the same instances that were captured, so no duplication and
 * no loss.
 *
 * <p>P2.5 adds the visible trace: after a successful detonation the solid blocks
 * around the blast centre become {@code chemical:scorched_stone} (at most nine,
 * never air / liquid / block entity). The scorched block is breakable and drops
 * itself, so the accident site can always be repaired by hand.</p>
 */
public final class ExplosionSafety
{
    /** Blast radius at a 1 kg TNT equivalent before the cap is applied. */
    public static final double BASE_RADIUS_BLOCKS = 1.0;
    /** Extra radius per sqrt(kg); 4 kg TNT would ask for 5 blocks without the cap. */
    public static final double RADIUS_PER_SQRT_KG = 2.0;
    /** How many blocks above the blast centre the drop release looks for air. */
    private static final int DROP_SCAN_HEIGHT = 4;

    private ExplosionSafety()
    {
    }

    /**
     * Radius for a given TNT equivalent mass: {@code min(cap, 1 + 2*sqrt(kg))}.
     * Zero for a non-positive or non-finite mass.
     */
    public static double radiusFor(double equivalentKg)
    {
        if (!Double.isFinite(equivalentKg) || equivalentKg <= 0.0) return 0.0;
        double requested = BASE_RADIUS_BLOCKS + RADIUS_PER_SQRT_KG * Math.sqrt(equivalentKg);
        return Math.min(SafetyRegistry.explosionRadiusCap(), requested);
    }

    // ---------------------------------------------------- V2.1 shell materials ----

    /** A shattering shell (glass / ceramic) keeps the full blast radius. */
    public static final double SHATTER_RADIUS_MULTIPLIER = 1.0;
    /** A shell that deforms instead of shattering contains 60% of the blast radius. */
    public static final double DEFORM_RADIUS_MULTIPLIER = 0.6;
    /** Glass shards fly further than the smoke of a bent steel hull. */
    public static final int SHATTER_PARTICLES = 24;
    /** Deforming shells only puff a little smoke. */
    public static final int DEFORM_PARTICLES = 8;

    /**
     * V2.1 material-aware radius: the shatter / deform failure mode of the
     * apparatus shell scales {@link #radiusFor(double)} before the global cap.
     * Glass keeps the full radius, while steel and teflon contain a blast to
     * {@value #DEFORM_RADIUS_MULTIPLIER} of it.
     */
    public static double radiusFor(double equivalentKg, String apparatusId)
    {
        return radiusFor(equivalentKg, MaterialRegistry.failure(apparatusId));
    }

    /** Same as {@link #radiusFor(double, String)} with an explicit failure mode. */
    public static double radiusFor(double equivalentKg, MaterialRegistry.FailureMode failure)
    {
        double base = radiusFor(equivalentKg);
        if (base <= 0.0) return 0.0;
        double factor = failure == MaterialRegistry.FailureMode.DEFORM
                ? DEFORM_RADIUS_MULTIPLIER : SHATTER_RADIUS_MULTIPLIER;
        return Math.min(SafetyRegistry.explosionRadiusCap(), base * factor);
    }

    /** How many blocks a blast in a shell of this material may mark as residue. */
    public static int scorchLimit(String apparatusId)
    {
        return MaterialRegistry.failure(apparatusId) == MaterialRegistry.FailureMode.DEFORM
                ? DEFORM_SCORCH_LIMIT : SCORCH_LIMIT;
    }

    /**
     * True when the 3x3x3 block neighbourhood around {@code pos} contains an
     * open ignition source: fire or soul fire ({@link BlockTags#FIRE}), lava
     * (the lava block or a {@link FluidTags#LAVA} fluid state), a
     * campfire/soul campfire, or a torch/wall torch. The fire tag keeps modded
     * fire included; the explicit blocks pin the vanilla furniture the tags do
     * not cover.
     *
     * <p>Read-only and side-effect free, so the ignition chain can test a
     * vessel's surroundings before deciding to detonate, and the self-test can
     * place real blocks in a {@link ServerLevel} and assert the predicate.</p>
     */
    public static boolean hasIgnitionSource(BlockGetter level, BlockPos pos)
    {
        if (level == null || pos == null) return false;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dx = -1; dx <= 1; dx++)
            for (int dy = -1; dy <= 1; dy++)
                for (int dz = -1; dz <= 1; dz++)
                {
                    cursor.setWithOffset(pos, dx, dy, dz);
                    if (isIgnitionBlock(level.getBlockState(cursor))) return true;
                }
        return false;
    }

    private static boolean isIgnitionBlock(BlockState state)
    {
        // 1.20.1 has a block tag for fire but not for lava (lava is a fluid and
        // the tag lives in FluidTags), so lava is checked both as a block and
        // through its fluid state.
        return state.is(BlockTags.FIRE)
                || state.is(Blocks.LAVA) || state.getFluidState().is(FluidTags.LAVA)
                || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(Blocks.TORCH) || state.is(Blocks.WALL_TORCH);
    }

    /**
     * Detonates at the centre of {@code pos} when explosions are enabled, using
     * the configured {@link SafetyRegistry#preserveExplosionDrops()} policy.
     *
     * @return true when an explosion was spawned
     */
    public static boolean explode(ServerLevel level, BlockPos pos, double equivalentKg)
    {
        return explode(level, pos, equivalentKg, SafetyRegistry.preserveExplosionDrops());
    }

    /**
     * Detonates with an explicit drops policy instead of the configured one.
     * Callers that already resolved the policy (or the headless self-test that
     * has to cover both branches) can pin it here.
     *
     * @return true when an explosion was spawned
     */
    public static boolean explode(ServerLevel level, BlockPos pos, double equivalentKg,
                                  boolean preserveDrops)
    {
        return detonate(level, pos, equivalentKg, null, preserveDrops);
    }

    /**
     * V2.1: detonation whose presentation follows the vessel material. A glass
     * or ceramic shell shatters (glass-break audio, a wide shard burst, the
     * full radius, the full scorch residue), while steel and teflon deform
     * (anvil audio, a little smoke, {@value #DEFORM_RADIUS_MULTIPLIER} of the
     * radius and fewer scorched blocks). A null or unknown apparatus id falls
     * back to the default material (glass).
     *
     * @return true when an explosion was spawned
     */
    public static boolean explode(ServerLevel level, BlockPos pos, double equivalentKg,
                                  String apparatusId)
    {
        return explode(level, pos, equivalentKg, apparatusId,
                SafetyRegistry.preserveExplosionDrops());
    }

    /** Material-aware detonation with an explicit drops policy. */
    public static boolean explode(ServerLevel level, BlockPos pos, double equivalentKg,
                                  String apparatusId, boolean preserveDrops)
    {
        return detonate(level, pos, equivalentKg,
                MaterialRegistry.materialFor(apparatusId), preserveDrops);
    }

    /**
     * V6: applies the challenge-mode blast multiplier to an already
     * material-scaled radius. Pure, so the challenge contract can be asserted
     * without a level; off (the default) returns the radius unchanged.
     */
    public static double challengeRadius(double radius)
    {
        return radius * ChallengeMode.explosionMultiplier();
    }

    /**
     * Budgeted detonation wrapper for design-platform-quality §4 C: the real
     * blast cost is measured per detonation and fed to
     * {@code BudgetGovernor} under the {@code explosion} system.
     *
     * <p><b>Degradation note.</b> The intended degraded action is "delay one
     * tick". The only vanilla deferral available here is
     * {@code level.scheduleTick(pos, block, 1)}, and that hook invokes
     * {@code Block#tick} on the block at {@code pos}: no vessel block re-enters
     * {@code detonate()} from a scheduled tick, so scheduling would silently drop
     * the blast. This is the fallback the design allows - keep the original
     * logic and only measure/report. {@code /chemical budgets} still shows the
     * explosion cost (and flags it degraded after the configured streak).</p>
     */
    private static boolean detonate(ServerLevel level, BlockPos pos, double equivalentKg,
                                    MaterialRegistry.Material material, boolean preserveDrops)
    {
        long start = System.nanoTime();
        try
        {
            return detonateNow(level, pos, equivalentKg, material, preserveDrops);
        }
        finally
        {
            com.chemical.chemistry.quality.BudgetGovernor.recordNanos(
                    com.chemical.chemistry.quality.BudgetRegistry.EXPLOSION,
                    System.nanoTime() - start);
        }
    }

    /** The pre-budget detonation body; unchanged behaviour. */
    private static boolean detonateNow(ServerLevel level, BlockPos pos, double equivalentKg,
                                       MaterialRegistry.Material material, boolean preserveDrops)
    {
        if (level == null || pos == null) return false;
        if (!SafetyRegistry.explosionEnabled()) return false;
        double radius = challengeRadius(material == null
                ? radiusFor(equivalentKg) : radiusFor(equivalentKg, material.failure()));
        if (radius <= 0.0) return false;
        ChemicalMod.LOGGER.info("Explosion at {} ({} kg TNT equivalent, radius {}, preserve drops {})",
                pos, equivalentKg, radius, preserveDrops);
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.5;
        double z = pos.getZ() + 0.5;
        if (!preserveDrops)
        {
            // V2.3: the pressure blast carries its own damage type so the death
            // message names the vessel accident instead of "blown up".
            level.explode(null, ChemicalDamage.source(level, ChemicalDamage.EXPLOSION_PRESSURE, null),
                    null, x, y, z, (float) radius, false, Level.ExplosionInteraction.TNT);
        }
        else
        {
            DropPreservingCalculator calculator = new DropPreservingCalculator(level, pos);
            // The blast only *decides* what it destroys here: the calculator returns
            // false for every recorded block, so the game neither drops nor removes
            // it and the ray walk / entity damage stay identical to vanilla.
            level.explode(null, ChemicalDamage.source(level, ChemicalDamage.EXPLOSION_PRESSURE, null),
                    calculator, x, y, z, (float) radius, false,
                    Level.ExplosionInteraction.TNT);
            calculator.release();
        }
        if (material != null) shellEffects(level, pos, material);
        // P2.5: only after the blast removed its blocks, mark what survived.
        int limit = material == null ? SCORCH_LIMIT
                : material.failure() == MaterialRegistry.FailureMode.DEFORM
                ? DEFORM_SCORCH_LIMIT : SCORCH_LIMIT;
        List<BlockPos> marks = scorch(level, pos, limit);
        ChemicalMod.LOGGER.info("Blast residue: {} scorched block(s) around {}", marks.size(), pos);
        return true;
    }

    /** V2.1: the audible and visible signature of a shell failure. */
    private static void shellEffects(ServerLevel level, BlockPos pos,
                                     MaterialRegistry.Material material)
    {
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.5;
        double z = pos.getZ() + 0.5;
        if (material.failure() == MaterialRegistry.FailureMode.DEFORM)
        {
            level.playSound(null, x, y, z, SoundEvents.ANVIL_LAND, SoundSource.BLOCKS, 1.0F, 0.8F);
            level.sendParticles(ParticleTypes.SMOKE, x, y, z, DEFORM_PARTICLES, 0.4, 0.3, 0.4, 0.01);
        }
        else
        {
            level.playSound(null, x, y, z, SoundEvents.GLASS_BREAK, SoundSource.BLOCKS, 1.2F, 0.9F);
            level.sendParticles(ParticleTypes.CRIT, x, y, z, SHATTER_PARTICLES, 0.7, 0.6, 0.7, 0.15);
        }
    }

    // ------------------------------------------------- P2.8 incident report ----

    /** Seconds of pressure trend a report freezes (the recorder's newest window). */
    public static final double INCIDENT_TREND_WINDOW_SECONDS = IncidentReport.TREND_WINDOW_SECONDS;
    /** Trend channel key the reported pressure curve is read from. */
    public static final String INCIDENT_PRESSURE_CHANNEL = "pressure_kpa";

    /**
     * P2.8: freezes the vessel state immediately <em>before</em> a detonation
     * into one report stack. The block entity and its contents are gone once
     * {@link #explode} returns, so the caller must capture first and drop the
     * returned stack after a successful blast.
     *
     * <p>Captured: game time, blast centre, apparatus id, temperature, dominant
     * substance, the configured pressure limit, the highest pressure seen
     * (measured now or found in the trend window) and the last
     * {@value #INCIDENT_TREND_WINDOW_SECONDS} s of the device's
     * {@code pressure_kpa} channel. The measured value at the detonation always
     * closes the curve, so a report taken while no GUI subscribed to the device
     * still holds one real sample instead of an empty curve.</p>
     *
     * @return the frozen report stack, or {@link ItemStack#EMPTY} when the item
     *         is unavailable or the arguments are null
     */
    public static ItemStack createIncidentReport(ServerLevel level, BlockPos pos,
                                                 IChemicalContainer container, String cause)
    {
        return createIncidentReport(level, pos, container, cause, "");
    }

    /**
     * V7.1 overload: {@code combustionSource} ({@code LITERATURE},
     * {@code ESTIMATED}, {@code MIXED}) records which tier armed the blast, so
     * an estimate is never mistaken for literature after the vessel is gone.
     */
    public static ItemStack createIncidentReport(ServerLevel level, BlockPos pos,
                                                 IChemicalContainer container, String cause,
                                                 String combustionSource)
    {
        if (level == null || pos == null || container == null) return ItemStack.EMPTY;
        if (ChemicalRegistries.INCIDENT_REPORT_ITEM == null
                || !ChemicalRegistries.INCIDENT_REPORT_ITEM.isPresent()) return ItemStack.EMPTY;
        if (!(ChemicalRegistries.INCIDENT_REPORT_ITEM.get() instanceof IncidentReportItem item))
            return ItemStack.EMPTY;

        long gameTime = level.getGameTime();
        double limit = SafetyRegistry.pressureLimitKpa();
        double measured = PressureModel.pressureKpa(container);
        if (!Double.isFinite(measured) || measured < 0.0) measured = 0.0;

        double peak = measured;
        long peakTick = gameTime;
        List<IncidentReport.Point> points = new ArrayList<>();

        TrendRecorder recorder = TrendService.get(level).recorder(pos);
        int channel = pressureChannel(level, pos);
        if (recorder != null && channel >= 0 && channel < recorder.channelCount()
                && recorder.size() > 0)
        {
            double now = recorder.lastSampleTime();
            double oldest = now - INCIDENT_TREND_WINDOW_SECONDS;
            for (int age = recorder.size() - 1; age >= 0; age--) // oldest -> newest
            {
                double sampleSeconds = recorder.timeAt(age);
                double pressure = recorder.valueAt(channel, age);
                if (!Double.isFinite(sampleSeconds) || sampleSeconds < oldest) continue;
                if (!Double.isFinite(pressure)) continue;
                points.add(new IncidentReport.Point(sampleSeconds - now, pressure));
                if (pressure > peak)
                {
                    peak = pressure;
                    long sampleTick = gameTime
                            - Math.round((now - sampleSeconds) / TrendService.TICK_SECONDS);
                    peakTick = Math.max(0L, sampleTick);
                }
            }
        }
        points.add(new IncidentReport.Point(0.0, measured));

        int overpressureTick = peak >= limit ? (int) Math.min(Integer.MAX_VALUE, peakTick) : -1;
        String dominant = dominantSubstance(container);
        com.chemical.chemistry.hazard.ToxicClass toxicClass =
                com.chemical.chemistry.HazardRegistry.toxicClass(dominant);
        IncidentReport report = new IncidentReport(gameTime,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                peak, overpressureTick, apparatusName(level, pos), container.getTemperature(),
                dominant, limit, cause, toxicClass, combustionSource, points);
        ChemicalMod.LOGGER.info("Incident report ({}): {} peak {} kPa, {} curve point(s), "
                        + "overpressure tick {}, toxic class {}, combustion source {}",
                cause, pos,
                String.format(java.util.Locale.ROOT, "%.1f", peak),
                report.trendPointCount(), overpressureTick, toxicClass.key(),
                combustionSource == null || combustionSource.isBlank() ? "unknown" : combustionSource);
        return item.createStack(report);
    }

    /**
     * P2.8: pops the frozen report one block above the blast centre (falling
     * back to the existing safe-drop scan when that spot is still solid), so it
     * can be picked up from the accident site.
     *
     * @return true when a report was actually spawned
     */
    public static boolean dropIncidentReport(ServerLevel level, BlockPos pos, ItemStack report)
    {
        if (level == null || pos == null || report == null || report.isEmpty()) return false;
        BlockPos above = pos.above();
        BlockPos dropPos = level.getBlockState(above).isAir() ? above : safeDropPosition(level, pos);
        Block.popResource(level, dropPos, report);
        ChemicalMod.LOGGER.info("Incident report dropped at {} (blast centre {})", dropPos, pos);
        return true;
    }

    /** Index of the device's {@code pressure_kpa} trend channel, or -1. */
    private static int pressureChannel(ServerLevel level, BlockPos pos)
    {
        TrendSource source = TrendSources.resolve(level, pos);
        if (source == null) return -1;
        for (int channel = 0; channel < source.channelCount(); channel++)
            if (INCIDENT_PRESSURE_CHANNEL.equals(source.channelKey(channel))) return channel;
        return -1;
    }

    /** Apparatus id of the destroyed block; the registry block id for plain machines. */
    private static String apparatusName(ServerLevel level, BlockPos pos)
    {
        BlockEntity entity = level.getBlockEntity(pos);
        if (entity instanceof VesselBlockEntity vessel)
        {
            String id = vessel.getApparatusId();
            if (id != null && !id.isEmpty()) return id;
        }
        ResourceLocation key = ForgeRegistries.BLOCKS.getKey(level.getBlockState(pos).getBlock());
        return key == null ? "" : key.toString();
    }

    /** Largest component by volume, the same choice the vessel renderer makes. */
    private static String dominantSubstance(IChemicalContainer container)
    {
        String dominant = "";
        double bestVolume = -1.0;
        for (String id : container.getContents().keySet())
        {
            double volume = container.getVolume(id);
            if (!Double.isFinite(volume)) continue;
            if (volume > bestVolume)
            {
                bestVolume = volume;
                dominant = id;
            }
        }
        return dominant;
    }

    // ------------------------------------------------------- P2.5 blast residue ----

    /** Blasts mark the blocks within this Chebyshev radius of the centre. */
    public static final int SCORCH_RADIUS = 1;
    /** Hard cap on marked blocks, so a detonation stays a repairable stain. */
    public static final int SCORCH_LIMIT = 9;
    /** V2.1: a shell that deforms instead of shattering marks fewer blocks. */
    public static final int DEFORM_SCORCH_LIMIT = 3;

    /**
     * Candidate offsets in replacement order: the blast layer first (centre and
     * its eight neighbours), then the layer below, then the layer above. A blast
     * inside solid rock therefore marks its own 3x3 plane, while a blast in
     * mid-air reaches down to the floor before touching the ceiling.
     */
    private static final List<BlockPos> SCORCH_CANDIDATES = scorchCandidates();

    private static List<BlockPos> scorchCandidates()
    {
        List<BlockPos> offsets = new ArrayList<>(27);
        addScorchLayer(offsets, 0);
        addScorchLayer(offsets, -1);
        addScorchLayer(offsets, 1);
        return List.copyOf(offsets);
    }

    private static void addScorchLayer(List<BlockPos> offsets, int dy)
    {
        offsets.add(new BlockPos(0, dy, 0));
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                if (dx != 0 || dz != 0) offsets.add(new BlockPos(dx, dy, dz));
    }

    /** Read-only view of every offset the scorch pass may touch. */
    public static List<BlockPos> scorchOffsets()
    {
        return SCORCH_CANDIDATES;
    }

    /**
     * Pure selection used by {@link #scorch(ServerLevel, BlockPos)} and the unit
     * tests: walks the candidates in replacement order and keeps at most
     * {@link #SCORCH_LIMIT} positions accepted by {@code eligible}.
     */
    public static List<BlockPos> selectScorchPositions(BlockPos centre, Predicate<BlockPos> eligible)
    {
        return selectScorchPositions(centre, SCORCH_LIMIT, eligible);
    }

    /**
     * Same as {@link #selectScorchPositions(BlockPos, Predicate)} with an
     * explicit cap, so a deforming shell can leave a smaller residue.
     */
    public static List<BlockPos> selectScorchPositions(BlockPos centre, int limit,
                                                       Predicate<BlockPos> eligible)
    {
        if (centre == null || eligible == null || limit <= 0) return List.of();
        List<BlockPos> selected = new ArrayList<>(Math.max(1, Math.min(SCORCH_LIMIT, limit)));
        for (BlockPos offset : SCORCH_CANDIDATES)
        {
            if (selected.size() >= limit) break;
            BlockPos candidate = centre.offset(offset);
            if (eligible.test(candidate)) selected.add(candidate);
        }
        return List.copyOf(selected);
    }

    /**
     * True when a block may become blast residue: still solid, not air, not a
     * liquid or waterlogged block, not unbreakable, and not a block entity
     * (chests, machines and other stored state are never silently deleted by the
     * scorch pass).
     */
    public static boolean isScorchable(BlockGetter level, BlockPos pos, BlockState state)
    {
        if (state.isAir()) return false;
        if (!state.getFluidState().isEmpty()) return false;
        if (!state.isSolid()) return false;
        if (state.getDestroySpeed(level, pos) < 0.0f) return false;
        return level.getBlockEntity(pos) == null;
    }

    /**
     * P2.5: replaces the surviving solid blocks around {@code centre} with
     * scorched stone, nearest layer first and at most {@link #SCORCH_LIMIT} of
     * them. Runs after both detonation paths, so blocks the blast destroyed stay
     * air and only its residue is marked.
     *
     * @return the positions that were actually replaced
     */
    public static List<BlockPos> scorch(ServerLevel level, BlockPos centre)
    {
        return scorch(level, centre, SCORCH_LIMIT);
    }

    /**
     * V2.1: same scorch pass with an explicit cap, so a deforming steel or
     * teflon shell leaves {@value #DEFORM_SCORCH_LIMIT} marks instead of
     * {@value #SCORCH_LIMIT}.
     *
     * @return the positions that were actually replaced
     */
    public static List<BlockPos> scorch(ServerLevel level, BlockPos centre, int limit)
    {
        if (level == null || centre == null || limit <= 0) return List.of();
        if (ChemicalRegistries.SCORCHED_STONE_BLOCK == null
                || !ChemicalRegistries.SCORCHED_STONE_BLOCK.isPresent()) return List.of();
        BlockState residue = ChemicalRegistries.SCORCHED_STONE_BLOCK.get().defaultBlockState();
        List<BlockPos> replaced = new ArrayList<>(Math.max(1, Math.min(SCORCH_LIMIT, limit)));
        for (BlockPos candidate : selectScorchPositions(centre, limit, pos ->
        {
            BlockState state = level.getBlockState(pos);
            return state != residue && isScorchable(level, pos, state);
        }))
        {
            if (level.setBlock(candidate, residue, Block.UPDATE_ALL)) replaced.add(candidate);
        }
        return List.copyOf(replaced);
    }

    /**
     * First air block at or above {@code around}, so saved drops never spawn
     * inside the machine that just exploded. Pure with respect to the level, so
     * the fallback scan is unit-testable.
     */
    static BlockPos safeDropPosition(BlockPos around, Predicate<BlockPos> isAir)
    {
        BlockPos candidate = around;
        for (int i = 0; i < DROP_SCAN_HEIGHT; i++)
        {
            if (isAir.test(candidate)) return candidate;
            candidate = candidate.above();
        }
        return around.above();
    }

    private static BlockPos safeDropPosition(ServerLevel level, BlockPos around)
    {
        return safeDropPosition(around, pos -> level.getBlockState(pos).isAir());
    }

    /**
     * Records the blocks the vanilla blast decides to destroy and takes over
     * their removal, so their drops can be released at a safe position instead
     * of being spawned inside the blast. The recorded positions are exactly the
     * vanilla destroy set: {@link #shouldBlockExplode} is the same predicate the
     * game consults after resolving the block's blast resistance.
     */
    private static final class DropPreservingCalculator extends ExplosionDamageCalculator
    {
        private final ServerLevel level;
        private final BlockPos centre;
        private final Map<BlockPos, List<ItemStack>> saved = new LinkedHashMap<>();

        private DropPreservingCalculator(ServerLevel level, BlockPos centre)
        {
            this.level = level;
            this.centre = centre;
        }

        @Override
        public boolean shouldBlockExplode(Explosion explosion, BlockGetter world, BlockPos pos,
                                          BlockState state, float power)
        {
            if (state.isAir()) return true; // nothing to save, keep vanilla's air bookkeeping
            if (this.saved.containsKey(pos)) return false; // already captured by an earlier ray
            BlockEntity blockEntity = state.hasBlockEntity() ? world.getBlockEntity(pos) : null;
            this.saved.put(pos, List.copyOf(Block.getDrops(state, this.level, pos, blockEntity)));
            return false; // the release below removes it once, without a second drop
        }

        /** Removes the saved blocks without drops, then pops every saved stack once. */
        private void release()
        {
            List<ItemStack> released = new ArrayList<>();
            for (Map.Entry<BlockPos, List<ItemStack>> entry : this.saved.entrySet())
            {
                if (!this.level.removeBlock(entry.getKey(), false)) continue;
                released.addAll(entry.getValue());
            }
            BlockPos dropPos = safeDropPosition(this.level, this.centre);
            for (ItemStack stack : released)
            {
                if (!stack.isEmpty()) Block.popResource(this.level, dropPos, stack);
            }
            this.saved.clear();
        }
    }
}
