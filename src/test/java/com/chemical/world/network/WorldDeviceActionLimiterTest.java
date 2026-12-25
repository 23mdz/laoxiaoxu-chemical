package com.chemical.world.network;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P4b-2a per-player action token bucket tests. */
class WorldDeviceActionLimiterTest
{
    private static final UUID PLAYER_A =
            UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID PLAYER_B =
            UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @Test
    void constructorRejectsInvalidPolicy()
    {
        assertThrows(IllegalArgumentException.class,
                () -> new WorldDeviceActionLimiter(0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new WorldDeviceActionLimiter(1, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> new WorldDeviceActionLimiter(1, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> new WorldDeviceActionLimiter(1, Double.POSITIVE_INFINITY));
    }

    @Test
    void bucketEnforcesCapacityAndRefillsOverTime()
    {
        WorldDeviceActionLimiter limiter = new WorldDeviceActionLimiter(2, 20.0);
        long[] now = {0L};
        assertTrue(limiter.tryAcquire(PLAYER_A, 1, now[0]));
        assertTrue(limiter.tryAcquire(PLAYER_A, 1, now[0]));
        assertFalse(limiter.tryAcquire(PLAYER_A, 1, now[0]));
        assertEquals(1, limiter.trackedPlayers());

        now[0] = 50_000_000L; // 0.05 s at 20/s = one token
        assertTrue(limiter.tryAcquire(PLAYER_A, 1, now[0]));
        assertFalse(limiter.tryAcquire(PLAYER_A, 1, now[0]));
        assertEquals(2, limiter.capacity());
    }

    @Test
    void batchAcquisitionIsAllOrNothing()
    {
        WorldDeviceActionLimiter limiter = new WorldDeviceActionLimiter(3, 20.0);
        assertTrue(limiter.tryAcquire(PLAYER_A, 2, 0L));
        assertFalse(limiter.tryAcquire(PLAYER_A, 2, 0L));
        assertTrue(limiter.tryAcquire(PLAYER_A, 1, 0L));
        assertFalse(limiter.tryAcquire(PLAYER_A, 4, 0L));
        assertFalse(limiter.tryAcquire(PLAYER_A, 0, 0L));
        assertFalse(limiter.tryAcquire(null, 1, 0L));
    }

    @Test
    void playersAreIsolatedAndCanBeDropped()
    {
        WorldDeviceActionLimiter limiter = new WorldDeviceActionLimiter(1, 20.0);
        assertTrue(limiter.tryAcquire(PLAYER_A, 1, 0L));
        assertTrue(limiter.tryAcquire(PLAYER_B, 1, 0L));
        assertFalse(limiter.tryAcquire(PLAYER_A, 1, 0L));
        assertEquals(2, limiter.trackedPlayers());
        limiter.remove(PLAYER_A);
        assertEquals(1, limiter.trackedPlayers());
        assertTrue(limiter.tryAcquire(PLAYER_A, 1, 0L));
        limiter.remove(null);
        assertEquals(2, limiter.trackedPlayers());
    }
}
