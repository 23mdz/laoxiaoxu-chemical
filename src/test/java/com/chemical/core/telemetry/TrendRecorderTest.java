package com.chemical.core.telemetry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.8: the pure-Java trend ring must keep the configured window, sample on
 * simulation time, reject non-finite data and hand out initial/incremental
 * snapshots through sequence cursors.
 */
class TrendRecorderTest
{
    @Test
    void defaultsAreSixHundredSamplesAtOneHertz()
    {
        TrendRecorder recorder = new TrendRecorder(5);
        assertEquals(5, recorder.channelCount());
        assertEquals(TrendRecorder.DEFAULT_CAPACITY, recorder.capacity());
        assertEquals(600, recorder.capacity());
        assertEquals(1.0, recorder.intervalSeconds(), 1e-12);
        assertTrue(recorder.isEmpty());
        assertEquals(0, recorder.size());
        assertEquals(0L, recorder.nextSequence());
    }

    @Test
    void constructorValidatesConfiguration()
    {
        assertThrows(IllegalArgumentException.class, () -> new TrendRecorder(0));
        assertThrows(IllegalArgumentException.class, () -> new TrendRecorder(17));
        assertThrows(IllegalArgumentException.class, () -> new TrendRecorder(2, 0, 1.0));
        assertThrows(IllegalArgumentException.class, () -> new TrendRecorder(2, 1, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new TrendRecorder(2, 1, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new TrendRecorder(2, 1, -1.0));
    }

    @Test
    void samplingIsThrottledByTheConfiguredInterval()
    {
        TrendRecorder recorder = new TrendRecorder(2, 10, 1.0);
        assertTrue(recorder.sample(0.0, new double[]{1.0, 2.0}));
        assertFalse(recorder.sample(0.5, new double[]{3.0, 4.0}));
        assertEquals(1, recorder.size());
        assertEquals(1.0, recorder.valueAt(0, 0), 1e-12);
        assertTrue(recorder.sample(1.0, new double[]{3.0, 4.0}));
        assertEquals(2, recorder.size());
        assertEquals(3.0, recorder.valueAt(0, 0), 1e-12);
        assertEquals(1.0, recorder.valueAt(0, 1), 1e-12);
        assertEquals(1.0, recorder.timeAt(0) - recorder.timeAt(1), 1e-12);
        assertFalse(recorder.sample(1.5, new double[]{5.0, 6.0}));
        assertTrue(recorder.isDue(2.0));
    }

    @Test
    void appendIsUnconditionalAndSequencesAreMonotonic()
    {
        TrendRecorder recorder = new TrendRecorder(1, 10, 5.0);
        recorder.append(0.0, new double[]{10.0});
        recorder.append(0.1, new double[]{11.0});
        recorder.append(0.2, new double[]{12.0});
        assertEquals(3, recorder.size());
        assertEquals(3L, recorder.nextSequence());
        assertEquals(0L, recorder.oldestSequence());
        assertEquals(2L, recorder.sequenceAt(0));
        assertEquals(0L, recorder.sequenceAt(2));
        assertEquals(0.1, recorder.timeAt(1), 1e-12);
    }

    @Test
    void rejectsNonFiniteAndMismatchedSamples()
    {
        TrendRecorder recorder = new TrendRecorder(2, 4, 1.0);
        assertThrows(IllegalArgumentException.class, () -> recorder.sample(Double.NaN, new double[]{1, 2}));
        assertThrows(IllegalArgumentException.class, () -> recorder.sample(0.0, null));
        assertThrows(IllegalArgumentException.class, () -> recorder.sample(0.0, new double[]{1}));
        assertThrows(IllegalArgumentException.class,
                () -> recorder.sample(0.0, new double[]{1, Double.NEGATIVE_INFINITY}));
        assertThrows(IllegalArgumentException.class,
                () -> recorder.append(0.0, new double[]{Double.NaN, 1}));
        assertTrue(recorder.isEmpty());
    }

    @Test
    void ringKeepsTheNewestWindowInChronologicalOrder()
    {
        TrendRecorder recorder = new TrendRecorder(1, 3, 1.0);
        for (int index = 0; index < 5; index++)
            recorder.append(index * 1.0, new double[]{index});
        assertEquals(3, recorder.size());
        assertTrue(recorder.isFull());
        assertEquals(2L, recorder.oldestSequence());
        assertEquals(5L, recorder.nextSequence());
        assertEquals(4.0, recorder.valueAt(0, 0), 1e-12);
        assertEquals(2.0, recorder.valueAt(0, 2), 1e-12);

        TrendRecorder.Snapshot snapshot = recorder.snapshot();
        assertEquals(3, snapshot.count());
        assertEquals(2L, snapshot.firstSequence());
        assertArrayEquals(new double[]{2.0, 3.0, 4.0}, snapshot.channels()[0], 1e-12);
        assertArrayEquals(new double[]{2.0, 3.0, 4.0}, snapshot.times(), 1e-12);
    }

    @Test
    void readSinceCopiesIncrementAndClampsOldCursors()
    {
        TrendRecorder recorder = new TrendRecorder(2, 5, 1.0);
        for (int index = 0; index < 3; index++)
            recorder.append(index, new double[]{index, index * 10.0});
        double[][] channels = new double[2][5];
        double[] times = new double[5];
        int copied = recorder.readSince(0L, channels, times);
        assertEquals(3, copied);
        assertEquals(0.0, channels[0][0], 1e-12);
        assertEquals(1.0, channels[0][1], 1e-12);
        assertEquals(2.0, channels[0][2], 1e-12);
        assertEquals(0.0, channels[1][0], 1e-12);
        assertEquals(10.0, channels[1][1], 1e-12);
        assertEquals(20.0, channels[1][2], 1e-12);
        assertEquals(0.0, times[0], 1e-12);
        assertEquals(2.0, times[2], 1e-12);

        recorder.append(3.0, new double[]{3, 30.0});
        copied = recorder.readSince(3L, channels, times);
        assertEquals(1, copied);
        assertEquals(3.0, channels[0][0], 1e-12);
        assertEquals(3.0, times[0], 1e-12);

        // a cursor that fell out of the window restarts at the oldest sample
        for (int index = 4; index < 8; index++)
            recorder.append(index, new double[]{index, index * 10.0});
        copied = recorder.readSince(0L, channels, times);
        assertEquals(5, copied);
        assertEquals(3.0, channels[0][0], 1e-12);
        assertEquals(7.0, channels[0][4], 1e-12);
    }

    @Test
    void subscriptionReadsFullWindowThenIncrements()
    {
        TrendRecorder recorder = new TrendRecorder(1, 10, 1.0);
        recorder.append(0.0, new double[]{1.0});
        recorder.append(1.0, new double[]{2.0});
        TrendRecorder.Subscription subscription = recorder.subscribe();
        assertEquals(0L, subscription.cursor());
        double[][] channels = new double[1][10];
        double[] times = new double[10];
        assertEquals(2, subscription.read(channels, times));
        assertEquals(2L, subscription.cursor());
        recorder.append(2.0, new double[]{3.0});
        assertEquals(1, subscription.read(channels, times));
        assertEquals(3.0, channels[0][0], 1e-12);

        subscription.seekToEnd();
        assertEquals(0, subscription.read(channels, times));
        subscription.seekToStart();
        recorder.append(3.0, new double[]{4.0});
        assertEquals(4, subscription.read(channels, times));
    }

    @Test
    void clearResetsSequencesAndBackwardsTimeStartsANewTimeline()
    {
        TrendRecorder recorder = new TrendRecorder(1, 5, 1.0);
        recorder.append(10.0, new double[]{1.0});
        recorder.append(11.0, new double[]{2.0});
        recorder.clear();
        assertTrue(recorder.isEmpty());
        assertEquals(0L, recorder.nextSequence());

        recorder.append(5.0, new double[]{3.0});
        recorder.append(2.0, new double[]{4.0}); // backwards -> new timeline
        assertEquals(1, recorder.size());
        assertEquals(4.0, recorder.valueAt(0, 0), 1e-12);
        assertEquals(1L, recorder.nextSequence());
    }
}
