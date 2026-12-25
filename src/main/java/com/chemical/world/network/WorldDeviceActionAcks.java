package com.chemical.world.network;

import com.chemical.api.NamespacedId;
import net.minecraft.core.BlockPos;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal client-side record of the latest S2C action acknowledgement per
 * device position and action id (P4b-2a).
 *
 * <p>This is intentionally only a receipt of the server's accept/reject code:
 * the platform does not broadcast or mirror device state. Add-on menus and
 * screens remain responsible for their own state presentation and may read
 * this map after sending an action. The map is bounded by the actions the
 * client actually sent in this session.</p>
 */
public final class WorldDeviceActionAcks
{
    /** Upper bound on remembered action receipts. */
    public static final int MAX_ENTRIES = 256;

    /** Key of one acknowledgement receipt. */
    public record Key(NamespacedId deviceId, BlockPos pos, NamespacedId actionId)
    {
    }

    private static final Map<Key, WorldDeviceActionStatus> LAST = new ConcurrentHashMap<>();

    private WorldDeviceActionAcks()
    {
    }

    /** Records one decoded S2C acknowledgement; invalid packets are ignored. */
    public static void accept(WorldDeviceActionNetwork.AckS2C ack)
    {
        if (ack == null || !ack.valid())
        {
            return;
        }
        Key key = new Key(ack.deviceId(), ack.pos(), ack.actionId());
        if (LAST.size() >= MAX_ENTRIES && !LAST.containsKey(key))
        {
            LAST.clear();
        }
        LAST.put(key, ack.status());
    }

    /** Latest status for one action, or empty when no acknowledgement arrived. */
    public static Optional<WorldDeviceActionStatus> last(NamespacedId deviceId,
                                                        BlockPos pos,
                                                        NamespacedId actionId)
    {
        if (deviceId == null || pos == null || actionId == null)
        {
            return Optional.empty();
        }
        return Optional.ofNullable(LAST.get(new Key(deviceId, pos, actionId)));
    }

    public static void clear()
    {
        LAST.clear();
    }

    public static int size()
    {
        return LAST.size();
    }
}
