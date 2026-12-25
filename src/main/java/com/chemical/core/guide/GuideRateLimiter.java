package com.chemical.core.guide;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-player token bucket for guide progress updates (ADR-001 §8.4).
 *
 * <p>The server uses 20 updates per second with a capacity of 20 and drops
 * the request shape when the bucket is empty. The clock is injected as
 * monotonic nanoseconds so unit tests need no sleeping and no wall clock.</p>
 */
public final class GuideRateLimiter
{
    private static final class Bucket
    {
        private double tokens;
        private long lastNanos;

        private Bucket(int capacity, long now)
        {
            this.tokens = capacity;
            this.lastNanos = now;
        }
    }

    private final int capacity;
    private final double refillPerSecond;
    private final Map<UUID, Bucket> buckets = new HashMap<>();

    public GuideRateLimiter(int capacity, double refillPerSecond)
    {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be >= 1");
        if (!(refillPerSecond > 0.0) || !Double.isFinite(refillPerSecond))
            throw new IllegalArgumentException("refill rate must be positive and finite");
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
    }

    public int capacity()
    {
        return capacity;
    }

    /** Records one update for the player; false means the rate limit was hit. */
    public synchronized boolean tryAcquire(UUID player, long nowNanos)
    {
        if (player == null) return false;
        Bucket bucket = buckets.get(player);
        if (bucket == null)
        {
            bucket = new Bucket(capacity, nowNanos);
            buckets.put(player, bucket);
        }
        else if (nowNanos > bucket.lastNanos)
        {
            double elapsedSeconds = (nowNanos - bucket.lastNanos) / 1_000_000_000.0;
            bucket.tokens = Math.min(capacity, bucket.tokens + elapsedSeconds * refillPerSecond);
            bucket.lastNanos = nowNanos;
        }
        if (bucket.tokens < 1.0) return false;
        bucket.tokens -= 1.0;
        return true;
    }

    /** Drops a player's bucket on logout. */
    public synchronized void remove(UUID player)
    {
        if (player != null) buckets.remove(player);
    }

    public synchronized int trackedPlayers()
    {
        return buckets.size();
    }
}
