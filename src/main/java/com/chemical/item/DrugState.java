package com.chemical.item;

import com.chemical.core.effect.DrugMetabolism;
import com.chemical.core.effect.EffectRegistry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * V1.3a per-player drug state, stored in {@code player.getPersistentData()}
 * (server-authoritative — nothing here runs on the client).
 *
 * <p>Stored values per dimension: active level (0..5, fractional while it
 * metabolises), remaining fixed duration in seconds, tolerance (0..1),
 * addiction (0..1), peak level (for the withdrawal curve) and the level whose
 * effect was last applied (so the post-effect debuff fires exactly once when a
 * level ends). The antibiotic dimension also keeps a dose course counter.</p>
 *
 * <p>This is the Minecraft-facing half of the drug system (the pure registry and
 * maths live in {@code com.chemical.core.effect}, which the core/API source
 * scan keeps free of Minecraft references). {@link #install()} registers the
 * server tick listener exactly once; {@code RegisterCommandsEvent} calls it on
 * every server start so persisted state keeps metabolising after a relog.</p>
 */
public final class DrugState
{
    /** Root NBT key inside the player's Forge persistent data. */
    public static final String TAG_ROOT = "chemical_drug";

    private static final String LEVELS = "levels";
    private static final String REMAINING = "remaining";
    private static final String TOLERANCE = "tolerance";
    private static final String ADDICTION = "addiction";
    private static final String PEAK = "peak";
    private static final String APPLIED = "applied";
    private static final String ANTIBIOTIC_COURSES = "antibiotic_courses";
    private static final String COURSE_TIMER = "course_timer";
    private static final String LAST_TICK = "last_tick";

    /** Refreshed every tick; the vanilla effect survives 3 s after the last dose. */
    private static final int EFFECT_REFRESH_TICKS = 60;
    /** Withdrawal debuff refresh (2 s) so it re-applies while abstinent. */
    private static final int WITHDRAWAL_REFRESH_TICKS = 40;
    /** Longest elapsed time credited in one tick (offline/restart catch-up cap). */
    private static final double MAX_CATCH_UP_SECONDS = 300.0;
    /** One antibiotic course decays after this many abstinent seconds. */
    private static final double ANTIBIOTIC_COURSE_SECONDS = 600.0;
    /** Upper bound of the course counter (prevent an unbounded NBT value). */
    private static final int MAX_ANTIBIOTIC_COURSES = 99;
    private static final double TICK_SECONDS = 1.0 / 20.0;

    /** Guards the one-time event-bus registration. */
    private static volatile boolean installed = false;

    private DrugState()
    {
    }

    /**
     * Registers the server drug tick exactly once. Called on every server start
     * (command registration) and again, idempotently, on the first dose, so a
     * server that persists active drug NBT always has a listener.
     */
    public static void install()
    {
        if (installed) return;
        synchronized (DrugState.class)
        {
            if (installed) return;
            MinecraftForge.EVENT_BUS.register(DrugState.class);
            installed = true;
        }
    }

    /** True once the tick listener is registered (diagnostics). */
    public static boolean isInstalled()
    {
        return installed;
    }

    /** Server tick: advances every player that carries drug state. */
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event)
    {
        if (event.phase != TickEvent.Phase.END) return;
        if (event.player instanceof ServerPlayer serverPlayer)
            DrugState.tick(serverPlayer);
    }

    /**
     * Outcome of one dose: the levels it reached (dimension -> 1..5, empty map
     * when only sub-threshold doses were given) and the resulting course count.
     */
    public record DoseReport(String drugId, double grams, Map<String, Integer> levels, int antibioticCourses)
    {
        public DoseReport
        {
            levels = Map.copyOf(levels);
        }
    }

    /**
     * Swallows one dose for a player. Server side only; a client-side call
     * returns empty and changes nothing.
     *
     * @param grams dose in grams (rounded to 0.1 g internally)
     * @return the applied levels, or empty when the drug is unknown or the dose
     *         rounds to zero
     */
    public static Optional<DoseReport> dose(Player player, String drugId, double grams)
    {
        if (player == null || player.level().isClientSide()) return Optional.empty();
        if (!(player instanceof ServerPlayer serverPlayer)) return Optional.empty();
        EffectRegistry.loadBuiltin();
        Optional<EffectRegistry.Drug> drugOptional = EffectRegistry.drug(drugId);
        if (drugOptional.isEmpty()) return Optional.empty();
        EffectRegistry.Drug drug = drugOptional.get();
        double dose = DrugMetabolism.roundDose(grams);
        if (dose <= 0.0) return Optional.empty();

        install();

        CompoundTag data = serverPlayer.getPersistentData();
        CompoundTag root = data.contains(TAG_ROOT, Tag.TAG_COMPOUND) ? data.getCompound(TAG_ROOT) : new CompoundTag();
        CompoundTag levels = child(root, LEVELS);
        CompoundTag remaining = child(root, REMAINING);
        CompoundTag tolerance = child(root, TOLERANCE);
        CompoundTag addiction = child(root, ADDICTION);
        CompoundTag peak = child(root, PEAK);
        CompoundTag applied = child(root, APPLIED);

        Map<String, Integer> reached = new LinkedHashMap<>();
        boolean antibioticDose = false;
        for (String dimensionId : drug.dimensions())
        {
            int level = drug.levelFor(dimensionId, dose);
            if (level <= 0) continue;
            EffectRegistry.Dimension dimension = EffectRegistry.dimension(dimensionId).orElse(null);
            if (dimension == null) continue;
            EffectRegistry.Level row = dimension.requireLevel(level);
            reached.put(dimensionId, level);
            if (dimensionId.equals("antibiotic")) antibioticDose = true;

            // A second dose can only raise the active level, never lower it, and
            // extends the fixed-duration window to the longest declared one.
            double active = Math.max(levels.getDouble(dimensionId), level);
            levels.putDouble(dimensionId, active);
            remaining.putDouble(dimensionId, Math.max(remaining.getDouble(dimensionId), row.durationS()));
            peak.putInt(dimensionId, Math.max(peak.getInt(dimensionId), level));
            tolerance.putDouble(dimensionId, DrugMetabolism.gainTolerance(
                    tolerance.getDouble(dimensionId), row.tolerance()));
            addiction.putDouble(dimensionId, DrugMetabolism.gainAddiction(
                    addiction.getDouble(dimensionId), row.addiction(), tolerance.getDouble(dimensionId)));

            clearCures(serverPlayer, row);
            applyLevelEffects(serverPlayer, dimension, row);
            applied.putInt(dimensionId, level);
        }

        if (reached.isEmpty()) return Optional.empty();

        int courses = root.getInt(ANTIBIOTIC_COURSES);
        if (antibioticDose) courses = Math.min(MAX_ANTIBIOTIC_COURSES, courses + 1);
        root.putInt(ANTIBIOTIC_COURSES, courses);
        root.put(LEVELS, levels);
        root.put(REMAINING, remaining);
        root.put(TOLERANCE, tolerance);
        root.put(ADDICTION, addiction);
        root.put(PEAK, peak);
        root.put(APPLIED, applied);
        root.putLong(LAST_TICK, serverPlayer.level().getGameTime());
        data.put(TAG_ROOT, root);
        return Optional.of(new DoseReport(drug.id(), dose, reached, courses));
    }

    /**
     * Advances metabolism for one player by the elapsed game time: level and
     * duration decay, tolerance and addiction recover, side effects and
     * withdrawal debuffs fire. Called from {@link #onPlayerTick} every server tick.
     */
    public static void tick(ServerPlayer player)
    {
        if (player == null || !player.isAlive()) return;
        CompoundTag data = player.getPersistentData();
        if (!data.contains(TAG_ROOT, Tag.TAG_COMPOUND)) return;
        CompoundTag root = data.getCompound(TAG_ROOT);
        EffectRegistry.loadBuiltin();
        double dt = advanceClock(player, root);
        if (dt <= 0.0) return;

        CompoundTag levels = child(root, LEVELS);
        CompoundTag remaining = child(root, REMAINING);
        CompoundTag tolerance = child(root, TOLERANCE);
        CompoundTag addiction = child(root, ADDICTION);
        CompoundTag peak = child(root, PEAK);
        CompoundTag applied = child(root, APPLIED);

        boolean changed = false;
        for (String dimensionId : EffectRegistry.dimensionIds())
        {
            EffectRegistry.Dimension dimension = EffectRegistry.dimension(dimensionId).orElse(null);
            if (dimension == null) continue;

            double level = levels.getDouble(dimensionId);
            double left = remaining.getDouble(dimensionId);
            double toleranceValue = tolerance.getDouble(dimensionId);
            double addictionValue = addiction.getDouble(dimensionId);
            boolean touched = false;

            if (level > 0.0)
            {
                touched = true;
                if (left > dt)
                {
                    left -= dt;
                }
                else
                {
                    // The fixed duration just expired; the rest of the slot
                    // metabolises the level linearly.
                    double overshoot = dt - Math.max(0.0, left);
                    left = 0.0;
                    level = DrugMetabolism.decayLevel(level, dimension.metabolism(), overshoot);
                }
            }
            if (toleranceValue > 0.0)
            {
                toleranceValue = DrugMetabolism.decayTolerance(toleranceValue, dt);
                touched = true;
            }
            if (level <= 0.0 && addictionValue > 0.0)
            {
                addictionValue = DrugMetabolism.decayAddiction(addictionValue, dt);
                touched = true;
            }
            int effective = DrugMetabolism.effectiveLevel(level, toleranceValue);
            int previousApplied = applied.getInt(dimensionId);

            if (effective > 0)
            {
                EffectRegistry.Level row = dimension.level(effective).orElse(null);
                if (row != null) applyLevelEffects(player, dimension, row);
                if (previousApplied != effective || touched)
                {
                    applied.putInt(dimensionId, effective);
                    touched = true;
                }
            }
            else
            {
                // Level ended: the post-effect debuff fires once.
                if (previousApplied > 0)
                {
                    dimension.level(previousApplied).ifPresent(row -> applySideEffect(player, row));
                    applied.putInt(dimensionId, 0);
                    touched = true;
                }
                if (dimension.hasWithdrawal()
                        && DrugMetabolism.isWithdrawing(addictionValue, level))
                {
                    applyWithdrawal(player, dimension, peak.getInt(dimensionId));
                    touched = true;
                }
            }

            if (touched)
            {
                changed = true;
                levels.putDouble(dimensionId, level);
                remaining.putDouble(dimensionId, left);
                tolerance.putDouble(dimensionId, toleranceValue);
                addiction.putDouble(dimensionId, addictionValue);
            }
        }

        // Antibiotic courses decay one per abstinent ten minutes.
        double courseTimer = root.getDouble(COURSE_TIMER);
        int courses = root.getInt(ANTIBIOTIC_COURSES);
        if (courses > 0)
        {
            courseTimer += dt;
            while (courseTimer >= ANTIBIOTIC_COURSE_SECONDS && courses > 0)
            {
                courseTimer -= ANTIBIOTIC_COURSE_SECONDS;
                courses--;
            }
            if (courses == 0) courseTimer = 0.0;
            root.putDouble(COURSE_TIMER, courseTimer);
            root.putInt(ANTIBIOTIC_COURSES, courses);
            changed = true;
        }

        if (!changed) return;
        root.put(LEVELS, levels);
        root.put(REMAINING, remaining);
        root.put(TOLERANCE, tolerance);
        root.put(ADDICTION, addiction);
        root.put(APPLIED, applied);
        data.put(TAG_ROOT, root);
    }

    /** Active level (rounded, 0..5) of one dimension; 0 when the drug is inactive. */
    public static int activeLevel(Player player, String dimensionId)
    {
        if (player == null || dimensionId == null) return 0;
        CompoundTag data = player.getPersistentData();
        if (!data.contains(TAG_ROOT, Tag.TAG_COMPOUND)) return 0;
        CompoundTag root = data.getCompound(TAG_ROOT);
        if (!root.contains(LEVELS, Tag.TAG_COMPOUND)) return 0;
        double level = root.getCompound(LEVELS).getDouble(dimensionId);
        double tolerance = root.contains(TOLERANCE, Tag.TAG_COMPOUND)
                ? root.getCompound(TOLERANCE).getDouble(dimensionId) : 0.0;
        return DrugMetabolism.effectiveLevel(level, tolerance);
    }

    /** Tolerance of one dimension (0..1); 0 when never dosed. */
    public static double tolerance(Player player, String dimensionId)
    {
        return childValue(player, TOLERANCE, dimensionId);
    }

    /** Addiction of one dimension (0..1); 0 when never dosed. */
    public static double addiction(Player player, String dimensionId)
    {
        return childValue(player, ADDICTION, dimensionId);
    }

    /** Remaining fixed duration of one dimension in seconds; 0 when inactive. */
    public static double remainingSeconds(Player player, String dimensionId)
    {
        return childValue(player, REMAINING, dimensionId);
    }

    /** Antibiotic dose courses on record (0..99). */
    public static int antibioticCourses(Player player)
    {
        if (player == null) return 0;
        CompoundTag data = player.getPersistentData();
        if (!data.contains(TAG_ROOT, Tag.TAG_COMPOUND)) return 0;
        return data.getCompound(TAG_ROOT).getInt(ANTIBIOTIC_COURSES);
    }

    private static double childValue(Player player, String child, String dimensionId)
    {
        if (player == null || dimensionId == null) return 0.0;
        CompoundTag data = player.getPersistentData();
        if (!data.contains(TAG_ROOT, Tag.TAG_COMPOUND)) return 0.0;
        CompoundTag root = data.getCompound(TAG_ROOT);
        if (!root.contains(child, Tag.TAG_COMPOUND)) return 0.0;
        return root.getCompound(child).getDouble(dimensionId);
    }

    private static CompoundTag child(CompoundTag root, String key)
    {
        return root.contains(key, Tag.TAG_COMPOUND) ? root.getCompound(key) : new CompoundTag();
    }

    private static double advanceClock(ServerPlayer player, CompoundTag root)
    {
        long now = player.level().getGameTime();
        double dt;
        if (root.contains(LAST_TICK, Tag.TAG_LONG))
        {
            long last = root.getLong(LAST_TICK);
            dt = (now - last) / 20.0;
            if (dt <= 0.0) dt = TICK_SECONDS;
        }
        else
        {
            dt = TICK_SECONDS;
        }
        root.putLong(LAST_TICK, now);
        return Math.min(dt, MAX_CATCH_UP_SECONDS);
    }

    // ------------------------------------------------------------ effects ----

    private static void applyLevelEffects(ServerPlayer player, EffectRegistry.Dimension dimension,
                                          EffectRegistry.Level row)
    {
        apply(player, row.effect(), row.amplifier(), EFFECT_REFRESH_TICKS);
        for (EffectRegistry.ExtraEffect extra : row.extraEffects())
            apply(player, extra.effect(), extra.amplifier(), EFFECT_REFRESH_TICKS);
    }

    private static void applySideEffect(ServerPlayer player, EffectRegistry.Level row)
    {
        if (!row.hasSideEffect() || row.sideDurationS() <= 0.0) return;
        apply(player, row.sideEffect(), 0, ticks(row.sideDurationS()));
    }

    private static void applyWithdrawal(ServerPlayer player, EffectRegistry.Dimension dimension, int peakLevel)
    {
        if (!dimension.hasWithdrawal()) return;
        apply(player, dimension.withdrawalEffect(),
                DrugMetabolism.withdrawalAmplifier(peakLevel), WITHDRAWAL_REFRESH_TICKS);
    }

    private static void clearCures(ServerPlayer player, EffectRegistry.Level row)
    {
        for (String cureId : row.cures())
        {
            MobEffect effect = effect(cureId);
            if (effect != null) player.removeEffect(effect);
        }
    }

    private static void apply(ServerPlayer player, String effectId, int amplifier, int durationTicks)
    {
        MobEffect effect = effect(effectId);
        if (effect == null || durationTicks <= 0) return;
        player.addEffect(new MobEffectInstance(effect, durationTicks, amplifier, false, true, true));
    }

    private static int ticks(double seconds)
    {
        if (!Double.isFinite(seconds) || seconds <= 0.0) return 0;
        return Math.max(1, (int) Math.round(seconds * 20.0));
    }

    private static MobEffect effect(String effectId)
    {
        if (effectId == null || effectId.isBlank()) return null;
        ResourceLocation id = ResourceLocation.tryParse(effectId);
        if (id == null)
        {
            warn("Ignoring invalid drug mob effect id '{}'", effectId);
            return null;
        }
        return ForgeRegistries.MOB_EFFECTS.getValue(id);
    }

    private static void warn(String message, Object... args)
    {
        try
        {
            com.chemical.ChemicalMod.LOGGER.warn(message, args);
        }
        catch (Throwable ignored)
        {
            // Pure-JUnit runs have no Forge logger; tolerance is the point.
        }
    }
}
