package com.chemical.chemistry;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * V10.4 "reading is an achievement": three dimension-wide operator challenges
 * earned from the live plant readings, without a separate quest system.
 *
 * <ul>
 *   <li>{@link Challenge#CONVERSION_98_10MIN} - single-pass conversion of the
 *       limiting reactant at or above {@value #CONVERSION_THRESHOLD} for
 *       {@value #CONVERSION_HOLD_TICKS} ticks (600 s);</li>
 *   <li>{@link Challenge#NO_OVERPRESSURE_1H} - vessel pressure at or below
 *       {@value #PRESSURE_LIMIT_KPA} kPa for {@value #PRESSURE_HOLD_TICKS}
 *       ticks (3600 s);</li>
 *   <li>{@link Challenge#COLUMN_DT_2K} - absolute column/condenser subcooling
 *       at or below {@value #COLUMN_DELTA_LIMIT_K} K for
 *       {@value #COLUMN_DELTA_HOLD_TICKS} ticks (600 s).</li>
 * </ul>
 *
 * <p>Every reading is stamped with the world game time. A reading that fails
 * the condition resets that challenge's timer; so does an observation gap
 * longer than {@value #MAX_OBSERVATION_GAP_TICKS} ticks, because a challenge is
 * only earned from a genuinely continuous run. A completed challenge stays
 * completed (a later bad reading does not take the achievement away).</p>
 *
 * <p><b>Not persisted.</b> The book lives in memory and is keyed by dimension
 * id through {@link #forDimension(String)}; a server restart (or a hot reload
 * of this class) starts every timer from zero. That is deliberate for V10.4:
 * the challenge is a live operator feat, not a save-game flag. A unit-test can
 * construct its own book with {@link #ChallengeBook()}.</p>
 *
 * <p>Pure Java (no Minecraft types) so the timer rules are unit-tested without
 * a server bootstrap; the block entities pass {@code level.getGameTime()} in.
 * Several readings of the same dimension share one timer, so one plant reading
 * below the threshold resets the run for the whole dimension - the strict
 * reading of "any interruption resets the challenge".</p>
 */
public final class ChallengeBook
{
    /** Single-pass conversion needed by {@link Challenge#CONVERSION_98_10MIN}. */
    public static final double CONVERSION_THRESHOLD = 0.98;
    /** Pressure ceiling (kPa) of {@link Challenge#NO_OVERPRESSURE_1H}. */
    public static final double PRESSURE_LIMIT_KPA = 200.0;
    /** Absolute subcooling ceiling (K) of {@link Challenge#COLUMN_DT_2K}. */
    public static final double COLUMN_DELTA_LIMIT_K = 2.0;
    /** Ticks a conversion of 0.98 or more has to be held (600 s at 20 t/s). */
    public static final long CONVERSION_HOLD_TICKS = 12_000L;
    /** Ticks the pressure ceiling has to be held (3600 s at 20 t/s). */
    public static final long PRESSURE_HOLD_TICKS = 72_000L;
    /** Ticks the condenser delta ceiling has to be held (600 s at 20 t/s). */
    public static final long COLUMN_DELTA_HOLD_TICKS = 12_000L;
    /**
     * Largest gap between two readings that still counts as continuous. The
     * pressure sampler runs every 20 ticks; a bigger jump means the block (or
     * its chunk) was not observed, so the run restarts from the current reading.
     */
    public static final long MAX_OBSERVATION_GAP_TICKS = 200L;
    /** Dimension bucket used when a command source has no level (console/RCON). */
    public static final String DEFAULT_DIMENSION = "minecraft:overworld";

    /** The three V10.4 challenges, in the order the command prints them. */
    public enum Challenge
    {
        /** Single-pass conversion of the limiting reactant, 0.98 for 600 s. */
        CONVERSION_98_10MIN("conversion_98_10min", CONVERSION_THRESHOLD,
                CONVERSION_HOLD_TICKS),
        /** Vessel pressure at or below 200 kPa for 3600 s. */
        NO_OVERPRESSURE_1H("no_overpressure_1h", PRESSURE_LIMIT_KPA,
                PRESSURE_HOLD_TICKS),
        /** Absolute column/condenser subcooling at or below 2 K for 600 s. */
        COLUMN_DT_2K("column_dt_2k", COLUMN_DELTA_LIMIT_K, COLUMN_DELTA_HOLD_TICKS);

        private final String id;
        private final double threshold;
        private final long requiredTicks;

        Challenge(String id, double threshold, long requiredTicks)
        {
            this.id = id;
            this.threshold = threshold;
            this.requiredTicks = requiredTicks;
        }

        /** Stable data id used by the language keys and diagnostics. */
        public String id()
        {
            return id;
        }

        /** Threshold of the continuous condition (conversion, kPa or K). */
        public double threshold()
        {
            return threshold;
        }

        /** Ticks the condition must hold without interruption. */
        public long requiredTicks()
        {
            return requiredTicks;
        }

        /** Language key of the challenge name. */
        public String nameKey()
        {
            return "chemical.challenges." + id + ".name";
        }

        /** Language key of the running state ({@code %s%% (%s/%s ticks)}). */
        public String progressKey()
        {
            return "chemical.challenges." + id + ".progress";
        }

        /** Language key of the completed state ({@code %s/%s ticks}). */
        public String completedKey()
        {
            return "chemical.challenges." + id + ".completed";
        }
    }

    /** Immutable snapshot of one challenge, used by the command and tests. */
    public record State(Challenge challenge, boolean completed, long heldTicks,
                        long requiredTicks, double lastReading)
    {
        /** Progress in 0..1 (completed is exactly 1.0). */
        public double progress()
        {
            if (completed) return 1.0;
            if (requiredTicks <= 0) return 1.0;
            return Math.max(0.0, Math.min(1.0, (double) heldTicks / (double) requiredTicks));
        }
    }

    /** One book per dimension; the first reading creates it. */
    private static final Map<String, ChallengeBook> BOOKS = new ConcurrentHashMap<>();

    private final EnumMap<Challenge, Timer> timers = new EnumMap<>(Challenge.class);

    /** Creates an independent book (JUnit fixtures, diagnostics). */
    public ChallengeBook()
    {
        for (Challenge challenge : Challenge.values()) timers.put(challenge, new Timer());
    }

    /**
     * The shared book of one dimension, keyed by the dimension id
     * ({@code minecraft:overworld}). A null/blank id uses
     * {@link #DEFAULT_DIMENSION} so the console command still works.
     */
    public static ChallengeBook forDimension(String dimensionId)
    {
        String key = dimensionId == null || dimensionId.isBlank()
                ? DEFAULT_DIMENSION : dimensionId;
        return BOOKS.computeIfAbsent(key, ignored -> new ChallengeBook());
    }

    /** Drops every dimension book (tests / diagnostics only). */
    public static void clearAll()
    {
        BOOKS.clear();
    }

    /**
     * Feeds one single-pass conversion reading ({@code 0..1}, as published in
     * the CSTR {@code conversion_sp} metric).
     */
    public synchronized void observeConversion(double conversion, long gameTime)
    {
        observe(Challenge.CONVERSION_98_10MIN, conversion, gameTime,
                Double.isFinite(conversion) && conversion >= CONVERSION_THRESHOLD);
    }

    /** Feeds one vessel pressure reading in kPa ({@code PressureModel.pressureKpa}). */
    public synchronized void observePressure(double pressureKpa, long gameTime)
    {
        observe(Challenge.NO_OVERPRESSURE_1H, pressureKpa, gameTime,
                Double.isFinite(pressureKpa) && pressureKpa <= PRESSURE_LIMIT_KPA);
    }

    /**
     * Feeds one column/condenser delta reading in K. The sign is ignored: the
     * challenge is on the magnitude ({@code |subcooling|}).
     */
    public synchronized void observeColumnDelta(double deltaK, long gameTime)
    {
        observe(Challenge.COLUMN_DT_2K, deltaK, gameTime,
                Double.isFinite(deltaK) && Math.abs(deltaK) <= COLUMN_DELTA_LIMIT_K);
    }

    private void observe(Challenge challenge, double reading, long gameTime, boolean satisfied)
    {
        Timer timer = timers.get(challenge);
        long previous = timer.lastObservedAt;
        boolean discontinuous = previous >= 0L
                && (gameTime < previous || gameTime - previous > MAX_OBSERVATION_GAP_TICKS);
        timer.lastObservedAt = gameTime;
        timer.lastReading = reading;
        if (timer.completed) return;
        if (!satisfied)
        {
            timer.startedAt = -1L;
            timer.heldTicks = 0L;
            return;
        }
        if (discontinuous || timer.startedAt < 0L)
        {
            timer.startedAt = gameTime;
            timer.heldTicks = 0L;
        }
        else
        {
            timer.heldTicks += gameTime - previous;
        }
        if (timer.heldTicks >= challenge.requiredTicks())
        {
            timer.heldTicks = challenge.requiredTicks();
            timer.completed = true;
        }
    }

    /** True once the challenge has been completed (sticky). */
    public synchronized boolean completed(Challenge challenge)
    {
        return timer(challenge).completed;
    }

    /** Every completed challenge, in declaration order. */
    public synchronized Set<Challenge> completed()
    {
        Set<Challenge> done = new LinkedHashSet<>();
        for (Challenge challenge : Challenge.values())
            if (timers.get(challenge).completed) done.add(challenge);
        return Collections.unmodifiableSet(done);
    }

    /** Progress in 0..1 (completed is exactly 1.0). */
    public synchronized double progress(Challenge challenge)
    {
        return snapshot(challenge).progress();
    }

    /** Progress of all three challenges, in declaration order. */
    public synchronized Map<Challenge, Double> progress()
    {
        EnumMap<Challenge, Double> progress = new EnumMap<>(Challenge.class);
        for (Challenge challenge : Challenge.values())
            progress.put(challenge, snapshot(challenge).progress());
        return Collections.unmodifiableMap(progress);
    }

    /** Ticks the current run has held the condition (0 when interrupted). */
    public synchronized long heldTicks(Challenge challenge)
    {
        return timer(challenge).heldTicks;
    }

    /** Last reading seen for the challenge, {@code NaN} before the first one. */
    public synchronized double lastReading(Challenge challenge)
    {
        return timer(challenge).lastReading;
    }

    /** Immutable snapshot of one challenge (no live timer reference). */
    public synchronized State state(Challenge challenge)
    {
        return snapshot(challenge);
    }

    /**
     * One line per challenge with the state, the held ticks and the last
     * reading; never null, one entry per {@link Challenge} value.
     */
    public synchronized String describe()
    {
        StringBuilder builder = new StringBuilder();
        for (Challenge challenge : Challenge.values())
        {
            if (builder.length() > 0) builder.append('\n');
            builder.append(describe(challenge));
        }
        return builder.toString();
    }

    /** One challenge line: {@code NAME: completed|running held/required ticks (pct%) last=...}. */
    public synchronized String describe(Challenge challenge)
    {
        State state = snapshot(challenge);
        return String.format(Locale.ROOT, "%s: %s %d/%d ticks (%.1f%%) last=%.4f",
                challenge.name(), state.completed() ? "completed" : "running",
                state.heldTicks(), state.requiredTicks(), state.progress() * 100.0,
                state.lastReading());
    }

    private Timer timer(Challenge challenge)
    {
        Timer timer = timers.get(challenge);
        if (timer == null) throw new IllegalArgumentException("unknown challenge " + challenge);
        return timer;
    }

    private State snapshot(Challenge challenge)
    {
        Timer timer = timer(challenge);
        long held = timer.completed ? challenge.requiredTicks() : timer.heldTicks;
        return new State(challenge, timer.completed, held, challenge.requiredTicks(),
                timer.lastReading);
    }

    /** Mutable timer; guarded by the owning book's monitor. */
    private static final class Timer
    {
        private boolean completed;
        private long heldTicks;
        private long startedAt = -1L;
        private long lastObservedAt = -1L;
        private double lastReading = Double.NaN;
    }
}
