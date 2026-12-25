package com.chemical.world.api;

/**
 * Pure gating rules for world-device menu access (ADR-001 D7, P4b-2a).
 *
 * <p>The rules are deliberately free of Minecraft/Forge types so the distance,
 * interaction and device-availability policy can be exercised in a plain
 * JUnit JVM. {@link WorldDeviceMenus} adapts a live {@code Player}, level and
 * block entity onto these facts; add-on menus may reuse the same policy in
 * their own {@code stillValid} through {@link WorldDeviceMenus#stillValid}
 * (the {@code Player}/{@code BlockPos} overload).</p>
 *
 * <p>The interaction range matches the existing Chemical menus: the squared
 * distance from the player to the block centre must be at most
 * {@value #INTERACTION_RANGE} blocks (64 squared). Non-finite and negative
 * distances are rejected.</p>
 */
public final class WorldDeviceMenuRules
{
    /** Maximum interaction distance in blocks. */
    public static final double INTERACTION_RANGE = 8.0;
    /** Maximum squared interaction distance (64.0). */
    public static final double INTERACTION_RANGE_SQ =
            INTERACTION_RANGE * INTERACTION_RANGE;

    /** Stable reason a menu may not be opened; {@link #NONE} means allowed. */
    public enum Reject
    {
        /** All checks passed. */
        NONE,
        /** A menu may only be opened by the server side. */
        NOT_SERVER_SIDE,
        /** The player is not connected/online even though a player object exists. */
        PLAYER_OFFLINE,
        /** The target device is not declared/bound or its runtime is unavailable. */
        DEVICE_UNAVAILABLE,
        /** The player is farther than {@value #INTERACTION_RANGE} blocks away. */
        TOO_FAR,
        /** The level refuses the interaction (spawn protection, adventure mode, ...). */
        INTERACTION_DENIED
    }

    private WorldDeviceMenuRules()
    {
    }

    /** True when the squared distance is finite and within the interaction range. */
    public static boolean withinRange(double distanceSq)
    {
        return Double.isFinite(distanceSq)
                && distanceSq >= 0.0
                && distanceSq <= INTERACTION_RANGE_SQ;
    }

    /**
     * Common {@code stillValid} predicate shared by server and client menus.
     *
     * @param playerAlive  false once the player is removed
     * @param deviceUsable true while the target device is READY or ACTIVE
     * @param distanceSq   squared distance from the player to the block centre
     * @param mayInteract  result of the level's interaction permission check
     */
    public static boolean stillValid(boolean playerAlive, boolean deviceUsable,
                                     double distanceSq, boolean mayInteract)
    {
        return playerAlive
                && deviceUsable
                && mayInteract
                && withinRange(distanceSq);
    }

    /**
     * Full server-side pre-check before opening an add-on menu.
     *
     * @return {@link Reject#NONE} when the menu may be opened; the first failed
     *         rule otherwise in server-side, online, device, distance,
     *         interaction order
     */
    public static Reject checkOpen(boolean serverSide, boolean playerOnline,
                                   boolean deviceUsable, double distanceSq,
                                   boolean mayInteract)
    {
        if (!serverSide)
        {
            return Reject.NOT_SERVER_SIDE;
        }
        if (!playerOnline)
        {
            return Reject.PLAYER_OFFLINE;
        }
        if (!deviceUsable)
        {
            return Reject.DEVICE_UNAVAILABLE;
        }
        if (!withinRange(distanceSq))
        {
            return Reject.TOO_FAR;
        }
        if (!mayInteract)
        {
            return Reject.INTERACTION_DENIED;
        }
        return Reject.NONE;
    }
}
