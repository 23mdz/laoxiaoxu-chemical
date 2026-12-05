package com.chemical.core.telemetry;

/**
 * Fixed-capacity ring buffer of scalar trend channels (plain Java, no
 * Minecraft types).
 *
 * <p>One recorder owns a small set of channels (temperature, pressure, flow,
 * conversion, product concentration, channel rate, ...). Storage is a
 * {@code double[channelCount][capacity]} array plus one {@code double[]} of
 * sample times: no object is allocated per sample, so a 1 Hz recorder for a
 * 10 minute window costs the same whether it is empty or full. The default
 * configuration is exactly ten minutes at one sample per second
 * ({@value #DEFAULT_CAPACITY} samples, {@value #DEFAULT_SAMPLE_INTERVAL_SECONDS} s).</p>
 *
 * <p>Sampling is driven by an explicit monotonic <em>simulation</em> time in
 * seconds (never wall-clock time). {@link #sample(double, double[])} throttles
 * itself to the configured interval, so a caller may offer a value every tick
 * and only one out of twenty is stored. {@link #append(double, double[])} stores
 * unconditionally (used by the network replay and by tests).</p>
 *
 * <p>Incremental delivery uses absolute sequence numbers. Every stored sample
 * has a monotonically increasing sequence; {@link #readSince(long, double[][], double[])}
 * copies the samples from a cursor onwards (bounded by the caller's buffers),
 * which keeps the server-to-client path allocation-free per sample. A
 * {@link Subscription} is the ergonomic cursor wrapper for GUI/command
 * consumers.</p>
 */
public final class TrendRecorder
{
    /** Default ring size: 600 samples = 10 min at 1 Hz. */
    public static final int DEFAULT_CAPACITY = 600;
    /** Default sample interval: 1 Hz. */
    public static final double DEFAULT_SAMPLE_INTERVAL_SECONDS = 1.0;
    /** Upper bound of channels one recorder may hold (network/UI budget). */
    public static final int MAX_CHANNELS = 16;
    /** Upper bound of ring capacity (24 h at 1 Hz) so a typo cannot eat memory. */
    public static final int MAX_CAPACITY = 86_400;

    private final int channelCount;
    private final int capacity;
    private final double intervalSeconds;
    /** [channel][slot]; slot ring shared by all channels. */
    private final double[][] channels;
    /** Sample time in simulation seconds, parallel to the slot ring. */
    private final double[] times;

    /** Slot of the newest sample, -1 while empty. */
    private int head = -1;
    /** Number of stored samples, 0..capacity. */
    private int count;
    /** Sequence of the next sample to be stored. */
    private long nextSequence;
    /** Simulation time of the newest sample (NaN when empty). */
    private double lastSampleTime = Double.NaN;

    public TrendRecorder(int channelCount)
    {
        this(channelCount, DEFAULT_CAPACITY, DEFAULT_SAMPLE_INTERVAL_SECONDS);
    }

    /**
     * @param channelCount          number of channels, 1..{@value #MAX_CHANNELS}
     * @param capacity              ring size, 1..{@value #MAX_CAPACITY}
     * @param sampleIntervalSeconds minimum spacing of {@link #sample}, finite and &gt; 0
     */
    public TrendRecorder(int channelCount, int capacity, double sampleIntervalSeconds)
    {
        if (channelCount < 1 || channelCount > MAX_CHANNELS)
            throw new IllegalArgumentException("channelCount must be 1.." + MAX_CHANNELS
                    + " (got " + channelCount + ")");
        if (capacity < 1 || capacity > MAX_CAPACITY)
            throw new IllegalArgumentException("capacity must be 1.." + MAX_CAPACITY
                    + " (got " + capacity + ")");
        if (!Double.isFinite(sampleIntervalSeconds) || sampleIntervalSeconds <= 0.0)
            throw new IllegalArgumentException("sampleIntervalSeconds must be finite and > 0 (got "
                    + sampleIntervalSeconds + ")");
        this.channelCount = channelCount;
        this.capacity = capacity;
        this.intervalSeconds = sampleIntervalSeconds;
        this.channels = new double[channelCount][capacity];
        this.times = new double[capacity];
    }

    // ------------------------------------------------------------ metadata ----

    public int channelCount()
    {
        return channelCount;
    }

    public int capacity()
    {
        return capacity;
    }

    public double intervalSeconds()
    {
        return intervalSeconds;
    }

    /** Number of samples currently stored (0..capacity). */
    public int size()
    {
        return count;
    }

    public boolean isEmpty()
    {
        return count == 0;
    }

    public boolean isFull()
    {
        return count == capacity;
    }

    /** Sequence number of the next sample that would be stored. */
    public long nextSequence()
    {
        return nextSequence;
    }

    /** Sequence number of the oldest sample still in the window. */
    public long oldestSequence()
    {
        return nextSequence - count;
    }

    /** Simulation time of the newest sample, or {@code NaN} when empty. */
    public double lastSampleTime()
    {
        return lastSampleTime;
    }

    /** True when {@code nowSeconds} is far enough ahead to store another sample. */
    public boolean isDue(double nowSeconds)
    {
        if (!Double.isFinite(nowSeconds)) return false;
        if (count == 0) return true;
        if (nowSeconds < lastSampleTime) return true; // a new timeline restarts the ring
        return nowSeconds - lastSampleTime >= intervalSeconds - 1e-9;
    }

    // -------------------------------------------------------------- writing ----

    /**
     * Stores one sample when the configured interval has elapsed.
     *
     * @return true when the sample was stored
     * @throws IllegalArgumentException for a non-finite time, wrong array length
     *                                  or a non-finite value (a trend must never
     *                                  plot NaN/Infinity)
     */
    public boolean sample(double simulationSeconds, double[] sample)
    {
        validateTimestamp(simulationSeconds);
        validateSample(sample);
        if (!isDue(simulationSeconds)) return false;
        store(simulationSeconds, sample);
        return true;
    }

    /**
     * Stores one sample unconditionally (network replay and tests). A timestamp
     * that runs backwards clears the ring first, so time never appears to jump
     * backwards inside one window.
     */
    public void append(double simulationSeconds, double[] sample)
    {
        validateTimestamp(simulationSeconds);
        validateSample(sample);
        if (count > 0 && simulationSeconds < lastSampleTime) clear();
        store(simulationSeconds, sample);
    }

    private void store(double simulationSeconds, double[] sample)
    {
        head = (head + 1) % capacity;
        for (int channel = 0; channel < channelCount; channel++)
            channels[channel][head] = sample[channel];
        times[head] = simulationSeconds;
        lastSampleTime = simulationSeconds;
        nextSequence++;
        if (count < capacity) count++;
    }

    private void validateTimestamp(double simulationSeconds)
    {
        if (!Double.isFinite(simulationSeconds))
            throw new IllegalArgumentException("simulationSeconds must be finite (got "
                    + simulationSeconds + ")");
    }

    private void validateSample(double[] sample)
    {
        if (sample == null) throw new IllegalArgumentException("sample must not be null");
        if (sample.length != channelCount)
            throw new IllegalArgumentException("sample length " + sample.length
                    + " does not match channelCount " + channelCount);
        for (int channel = 0; channel < channelCount; channel++)
            if (!Double.isFinite(sample[channel]))
                throw new IllegalArgumentException("sample[" + channel + "] is not finite ("
                        + sample[channel] + ")");
    }

    // -------------------------------------------------------------- reading ----

    /** Age 0 is the newest sample; age {@code size()-1} is the oldest in the window. */
    public double timeAt(int age)
    {
        if (age < 0 || age >= count)
            throw new IndexOutOfBoundsException("age " + age + " outside 0.." + (count - 1));
        return times[slotAt(age)];
    }

    /** Age 0 is the newest sample. */
    public double valueAt(int channel, int age)
    {
        if (channel < 0 || channel >= channelCount)
            throw new IndexOutOfBoundsException("channel " + channel + " outside 0.."
                    + (channelCount - 1));
        if (age < 0 || age >= count)
            throw new IndexOutOfBoundsException("age " + age + " outside 0.." + (count - 1));
        return channels[channel][slotAt(age)];
    }

    /** Sequence of the sample at {@code age} (0 = newest). */
    public long sequenceAt(int age)
    {
        if (age < 0 || age >= count)
            throw new IndexOutOfBoundsException("age " + age + " outside 0.." + (count - 1));
        return oldestSequence() + (count - 1 - age);
    }

    private int slotAt(int age)
    {
        int slot = head - age;
        if (slot < 0) slot += capacity;
        return slot;
    }

    // ------------------------------------------------------- bulk snapshots ----

    /**
     * Immutable copy of the current window, oldest sample first. One snapshot
     * allocation per request (not per sample).
     */
    public Snapshot snapshot()
    {
        double[][] copiedChannels = new double[channelCount][count];
        double[] copiedTimes = new double[count];
        for (int index = 0; index < count; index++)
        {
            int slot = slotForChronologicalIndex(index);
            copiedTimes[index] = times[slot];
            for (int channel = 0; channel < channelCount; channel++)
                copiedChannels[channel][index] = channels[channel][slot];
        }
        return new Snapshot(channelCount, count, oldestSequence(), intervalSeconds,
                copiedTimes, copiedChannels);
    }

    /**
     * Copies up to {@code outTimes.length} samples starting at {@code firstSequence}
     * (oldest used when the cursor fell out of the window), oldest first.
     * Channels are filled {@code [channel][index]}.
     *
     * @return the number of samples copied; the caller advances its cursor by the
     *         same amount and the next sequence is {@code Math.max(firstSequence, oldestSequence()) + count}
     */
    public int readSince(long firstSequence, double[][] outChannels, double[] outTimes)
    {
        if (outChannels == null || outTimes == null)
            throw new IllegalArgumentException("output buffers must not be null");
        if (outChannels.length != channelCount)
            throw new IllegalArgumentException("outChannels length " + outChannels.length
                    + " does not match channelCount " + channelCount);
        for (int channel = 0; channel < channelCount; channel++)
        {
            if (outChannels[channel] == null || outChannels[channel].length < outTimes.length)
                throw new IllegalArgumentException("outChannels[" + channel
                        + "] is shorter than outTimes");
        }
        long start = Math.max(firstSequence, oldestSequence());
        long availableLong = nextSequence - start;
        int available = availableLong <= 0 ? 0
                : (int) Math.min(Integer.MAX_VALUE, availableLong);
        int copied = Math.min(available, outTimes.length);
        for (int index = 0; index < copied; index++)
        {
            long sequence = start + index;
            long ageFromOldest = sequence - oldestSequence();
            int chronological = (int) ageFromOldest;
            int slot = slotForChronologicalIndex(chronological);
            outTimes[index] = times[slot];
            for (int channel = 0; channel < channelCount; channel++)
                outChannels[channel][index] = channels[channel][slot];
        }
        return copied;
    }

    private int slotForChronologicalIndex(int chronologicalIndex)
    {
        // oldest chronological index 0 lives at (head - count + 1 + capacity) % capacity
        int oldestSlot = head - count + 1;
        if (oldestSlot < 0) oldestSlot += capacity;
        int slot = oldestSlot + chronologicalIndex;
        if (slot >= capacity) slot -= capacity;
        return slot;
    }

    /** Drops every stored sample; sequence numbers restart at 0. */
    public void clear()
    {
        head = -1;
        count = 0;
        nextSequence = 0;
        lastSampleTime = Double.NaN;
        for (double[] channel : channels) java.util.Arrays.fill(channel, 0.0);
        java.util.Arrays.fill(times, 0.0);
    }

    // --------------------------------------------------------- subscription ----

    /** Cursor wrapper; one instance per consumer, never one per sample. */
    public Subscription subscribe()
    {
        return new Subscription(this);
    }

    /** Read cursor over one recorder. Not thread safe (server/client thread only). */
    public static final class Subscription
    {
        private final TrendRecorder recorder;
        private long cursor;

        private Subscription(TrendRecorder recorder)
        {
            this.recorder = recorder;
            this.cursor = recorder.oldestSequence();
        }

        /** Next sequence this cursor will read. */
        public long cursor()
        {
            return cursor;
        }

        /** Moves the cursor to the oldest sample still available. */
        public void seekToStart()
        {
            cursor = recorder.oldestSequence();
        }

        /** Skips everything already recorded (start receiving only new samples). */
        public void seekToEnd()
        {
            cursor = recorder.nextSequence();
        }

        /** Copies the next increment; returns the number of samples read. */
        public int read(double[][] outChannels, double[] outTimes)
        {
            int copied = recorder.readSince(cursor, outChannels, outTimes);
            cursor = Math.max(cursor, recorder.oldestSequence()) + copied;
            return copied;
        }

        public TrendRecorder recorder()
        {
            return recorder;
        }
    }

    /**
     * Immutable window copy. Arrays are exposed as-is (the recorder never hands
     * out its internal arrays), so a consumer may keep the snapshot.
     */
    public record Snapshot(int channelCount, int count, long firstSequence,
                           double sampleIntervalSeconds, double[] times, double[][] channels)
    {
        public Snapshot
        {
            if (channelCount < 0 || count < 0 || times == null || channels == null)
                throw new IllegalArgumentException("invalid snapshot");
            if (times.length != count || channels.length != channelCount)
                throw new IllegalArgumentException("snapshot array length mismatch");
            for (double[] channel : channels)
                if (channel == null || channel.length != count)
                    throw new IllegalArgumentException("snapshot channel length mismatch");
        }

        public boolean isEmpty()
        {
            return count == 0;
        }

        public double time(int index)
        {
            return times[index];
        }

        public double value(int channel, int index)
        {
            return channels[channel][index];
        }
    }
}
