package com.chemical.world.network;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-player token bucket for world-device actions (ADR-001 D7, §9.4).
 *
 * <p>The default server policy is 20 actions per second with a capacity of 20.
 * A batch is all-or-nothing: when the bucket has fewer tokens than the batch
 * size the whole acquisition fails and no token is consumed. The clock is
 * injected as monotonic nanoseconds so unit tests need no sleeping and no
 * wall clock.</p>
 */
public final class WorldDeviceActionLimiter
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

    public WorldDeviceActionLimiter(int capacity, double refillPerSecond)
    {
        if (capacity < 1)
        {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        if (!(refillPerSecond > 0.0) || !Double.isFinite(refillPerSecond))
        {
            throw new IllegalArgumentException("refill rate must be positive and finite");
        }
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
    }

    public int capacity()
    {
        return capacity;
    }

    /**
     * Records {@code permits} actions for the player.
     *
     * @return false when the player is null, the permit count is not positive
     *         or above the bucket capacity, or the bucket has too few tokens
     */
    public synchronized boolean tryAcquire(UUID player, int permits, long nowNanos)
    {
        if (player == null || permits < 1 || permits > capacity)
        {
            return false;
        }
        Bucket bucket = buckets.get(player);
        if (bucket == null)
        {
            bucket = new Bucket(capacity, nowNanos);
            buckets.put(player, bucket);
        }
        else if (nowNanos > bucket.lastNanos)
        {
            double elapsedSeconds = (nowNanos - bucket.lastNanos) / 1_000_000_000.0;
            bucket.tokens = Math.min(capacity,
                    bucket.tokens + elapsedSeconds * refillPerSecond);
            bucket.lastNanos = nowNanos;
        }
        if (bucket.tokens < permits)
        {
            return false;
        }
        bucket.tokens -= permits;
        return true;
    }

    /** Drops a player's bucket on logout. */
    public synchronized void remove(UUID player)
    {
        if (player != null)
        {
            buckets.remove(player);
        }
    }

    public synchronized int trackedPlayers()
    {
        return buckets.size();
    }
}
