package com.chemical.client;

import com.chemical.core.telemetry.TrendRecorder;
import com.chemical.network.ChemicalNetwork;
import net.minecraft.core.BlockPos;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client-side mirror of the trend batches received from the server.
 *
 * <p>Each subscribed controller screen reads its series from here; the window
 * keeps the newest {@value #CLIENT_CAPACITY} samples (10 min at 1 Hz) so a long
 * GUI session does not grow without bound. {@code reset} batches (first packet
 * of a subscription or a server-side lossy re-sync) replace the window.</p>
 */
public final class TrendClientCache
{
    /** Local ring size; the server window is 600 samples as well. */
    public static final int CLIENT_CAPACITY = 600;
    /** Bounded number of cached devices (GUI subscriptions are per player, one menu). */
    public static final int MAX_DEVICES = 32;

    private static final Map<BlockPos, Series> SERIES = new LinkedHashMap<>();

    private TrendClientCache()
    {
    }

    /** Handles one S2C batch on the client thread. */
    public static void accept(ChemicalNetwork.TrendDataS2C message)
    {
        Series series = SERIES.get(message.pos());
        if (message.reset() || series == null || series.channelCount != message.channelCount())
        {
            if (series == null && SERIES.size() >= MAX_DEVICES)
            {
                java.util.Iterator<Map.Entry<BlockPos, Series>> iterator =
                        SERIES.entrySet().iterator();
                if (iterator.hasNext())
                {
                    iterator.next();
                    iterator.remove();
                }
            }
            series = new Series(message.pos(), message.sourceId(), message.channelCount(),
                    message.sampleIntervalSeconds());
            SERIES.put(message.pos(), series);
        }
        series.append(message);
    }

    /** Series of a block position, or {@code null} before the first batch. */
    public static Series series(BlockPos pos)
    {
        return pos == null ? null : SERIES.get(pos);
    }

    /** Forgets every cached series (level change / disconnect). */
    public static void clear()
    {
        SERIES.clear();
    }

    /** Immutable identity of one cached series. */
    public static final class Series
    {
        private final BlockPos pos;
        private final String sourceId;
        private final int channelCount;
        private final TrendRecorder recorder;
        private double newestTime = Double.NaN;

        private Series(BlockPos pos, String sourceId, int channelCount, double intervalSeconds)
        {
            this.pos = pos;
            this.sourceId = sourceId;
            this.channelCount = channelCount;
            this.recorder = new TrendRecorder(channelCount, CLIENT_CAPACITY,
                    intervalSeconds > 0 ? intervalSeconds : 1.0);
        }

        public BlockPos pos()
        {
            return pos;
        }

        public String sourceId()
        {
            return sourceId;
        }

        public int channelCount()
        {
            return channelCount;
        }

        public TrendRecorder recorder()
        {
            return recorder;
        }

        public int size()
        {
            return recorder.size();
        }

        public boolean isEmpty()
        {
            return recorder.isEmpty();
        }

        /** Newest sample time in simulation seconds, NaN when empty. */
        public double newestTime()
        {
            return newestTime;
        }

        private void append(ChemicalNetwork.TrendDataS2C message)
        {
            if (message.reset()) recorder.clear();
            double[] values = new double[channelCount];
            for (int sample = 0; sample < message.count(); sample++)
            {
                boolean finite = true;
                for (int channel = 0; channel < channelCount; channel++)
                {
                    values[channel] = message.value(sample, channel);
                    if (!Double.isFinite(values[channel])) finite = false;
                }
                double time = message.time(sample);
                if (!finite || !Double.isFinite(time)) continue;
                recorder.append(time, values);
                newestTime = time;
            }
        }
    }
}
