package com.chemical.world.network;

import com.chemical.world.api.WorldDeviceBlockEntity;
import com.chemical.world.api.WorldDevices;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;

import java.util.List;

/**
 * Forge-facing server adapter for world-device actions (P4b-2a).
 *
 * <p>It reads the live {@link ServerPlayer}/level facts and hands them to the
 * pure {@link WorldDeviceActionDispatcher}. The online check requires the
 * player to be connected, not removed and still the player list's instance for
 * its UUID. Distance and {@code mayInteract} are re-evaluated per request
 * position. Every request receives one minimal S2C acknowledgement; an
 * unavailable/absent peer simply never receives the packet.</p>
 */
public final class WorldDeviceActionServer
{
    /** Default per-player token capacity. */
    public static final int RATE_CAPACITY = 20;
    /** Default per-player refill rate per second. */
    public static final double RATE_REFILL_PER_SECOND = 20.0;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final WorldDeviceActionLimiter RATE =
            new WorldDeviceActionLimiter(RATE_CAPACITY, RATE_REFILL_PER_SECOND);
    private static final WorldDeviceActionDispatcher DISPATCHER =
            new WorldDeviceActionDispatcher(WorldDevices.registry(), RATE, System::nanoTime);

    private WorldDeviceActionServer()
    {
    }

    /** Handles one decoded C2S batch; never lets an exception escape. */
    public static void handle(ServerPlayer player, WorldDeviceActionNetwork.ActionC2S msg)
    {
        if (player == null || msg == null || !msg.valid())
        {
            return;
        }
        try
        {
            if (!isOnline(player))
            {
                return;
            }
            Level level = player.level();
            if (level == null || level.isClientSide)
            {
                return;
            }
            WorldDeviceActionDispatcher.CallerLookup callers = pos ->
                    new WorldDeviceActionDispatcher.Caller(true, distanceSq(player, pos),
                            level.mayInteract(player, pos));
            WorldDeviceActionDispatcher.TargetLookup targets = pos ->
                    level.getBlockEntity(pos) instanceof WorldDeviceBlockEntity device
                            ? device : null;
            List<WorldDeviceActionDispatcher.Result> results =
                    DISPATCHER.dispatchBatch(player.getUUID(), callers, msg.requests(), targets);
            for (WorldDeviceActionDispatcher.Result result : results)
            {
                WorldDeviceActionNetwork.Request request = result.request();
                if (request == null)
                {
                    continue;
                }
                WorldDeviceActionNetwork.sendAck(player,
                        new WorldDeviceActionNetwork.AckS2C(
                                WorldDeviceActionNetwork.PROTOCOL_VERSION,
                                request.deviceId(), request.pos(), request.actionId(),
                                result.status()));
            }
        }
        catch (RuntimeException error)
        {
            LOGGER.debug("world device action handling failed safely: {}",
                    error.toString());
        }
    }

    /** True only for a connected, non-removed player still in the player list. */
    public static boolean isOnline(ServerPlayer player)
    {
        return player != null
                && player.connection != null
                && player.server != null
                && !player.isRemoved()
                && player.server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private static double distanceSq(ServerPlayer player, BlockPos pos)
    {
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5,
                pos.getZ() + 0.5);
    }
}
