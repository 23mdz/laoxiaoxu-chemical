package com.chemical.world.network;

import com.chemical.api.NamespacedId;
import com.chemical.world.api.WorldDeviceActionCodec;
import com.chemical.world.api.WorldDeviceActionEnvelope;
import com.chemical.world.api.WorldDeviceBlockEntity;
import com.chemical.world.api.WorldDeviceMenuRules;
import com.chemical.world.api.WorldDeviceRegistry;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Server-side validation and dispatch of world-device actions (ADR-001 D7,
 * §9.4; P4b-2a).
 *
 * <p>Every request is checked in this order before any runtime code runs:
 * online caller, interaction distance, {@code mayInteract}, declared and bound
 * device, action owner namespace, actual block entity at the position (same
 * device id and usable), registered action codec, codec version, payload limit
 * and per-player rate limit. Only then is the validated
 * {@link WorldDeviceActionEnvelope} handed to
 * {@link WorldDeviceBlockEntity#notifyAction}. Any failure returns a stable
 * {@link WorldDeviceActionStatus} and never calls the runtime.</p>
 *
 * <p>The class has no dependency on a live Forge player or level: the
 * {@link Caller} facts, {@link TargetLookup} and clock are injected, so the
 * complete decision table runs in plain JUnit. The Forge adapter
 * {@link WorldDeviceActionServer} supplies the live player/level facts.</p>
 */
public final class WorldDeviceActionDispatcher
{
    /** Read-only view of the block entity at a requested position. */
    @FunctionalInterface
    public interface TargetLookup
    {
        WorldDeviceBlockEntity find(BlockPos pos);
    }

    /**
     * Per-position facts about the sender. Distance and interaction rights are
     * position-dependent, so a batch obtains them separately for each request.
     */
    @FunctionalInterface
    public interface CallerLookup
    {
        Caller forPos(BlockPos pos);
    }

    /**
     * Sender facts for one position.
     *
     * @param online      true only for a connected server player
     * @param distanceSq  squared distance to the block centre
     * @param mayInteract result of the level interaction permission check
     */
    public record Caller(boolean online, double distanceSq, boolean mayInteract)
    {
    }

    /** One request plus the status returned for it. */
    public record Result(WorldDeviceActionNetwork.Request request,
                         WorldDeviceActionStatus status)
    {
    }

    private final WorldDeviceRegistry registry;
    private final WorldDeviceActionLimiter limiter;
    private final LongSupplier nanoClock;

    public WorldDeviceActionDispatcher(WorldDeviceRegistry registry,
                                       WorldDeviceActionLimiter limiter,
                                       LongSupplier nanoClock)
    {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
    }

    /**
     * Validates and dispatches one request for a known position's caller facts.
     */
    public WorldDeviceActionStatus dispatch(UUID playerId, Caller caller,
                                            WorldDeviceActionNetwork.Request request,
                                            TargetLookup targets)
    {
        if (request == null || caller == null)
        {
            return WorldDeviceActionStatus.INVALID;
        }
        if (playerId == null || !caller.online())
        {
            return WorldDeviceActionStatus.NOT_ONLINE;
        }
        if (request.deviceId() == null || request.pos() == null
                || request.actionId() == null)
        {
            return WorldDeviceActionStatus.INVALID;
        }
        if (!WorldDeviceMenuRules.withinRange(caller.distanceSq()))
        {
            return WorldDeviceActionStatus.TOO_FAR;
        }
        if (!caller.mayInteract())
        {
            return WorldDeviceActionStatus.INTERACTION_DENIED;
        }
        Optional<WorldDeviceRegistry.Entry> found = registry.entry(request.deviceId());
        if (found.isEmpty())
        {
            return WorldDeviceActionStatus.UNKNOWN_DEVICE;
        }
        WorldDeviceRegistry.Entry entry = found.get();
        if (!entry.bound())
        {
            return WorldDeviceActionStatus.DEVICE_UNAVAILABLE;
        }
        if (!request.actionId().ownedBy(request.deviceId().namespace()))
        {
            return WorldDeviceActionStatus.ACTION_NOT_OWNED;
        }
        WorldDeviceBlockEntity target;
        try
        {
            target = targets == null ? null : targets.find(request.pos());
        }
        catch (RuntimeException error)
        {
            return WorldDeviceActionStatus.TARGET_MISMATCH;
        }
        if (target == null
                || !request.deviceId().equals(target.deviceId())
                || !request.pos().equals(target.getBlockPos()))
        {
            return WorldDeviceActionStatus.TARGET_MISMATCH;
        }
        if (!target.usable())
        {
            return WorldDeviceActionStatus.DEVICE_UNAVAILABLE;
        }
        WorldDeviceActionCodec<?> codec = registry
                .findAction(request.deviceId(), request.actionId()).orElse(null);
        if (codec == null)
        {
            return WorldDeviceActionStatus.UNKNOWN_ACTION;
        }
        int codecVersion;
        int codecLimit;
        try
        {
            codecVersion = codec.codecVersion();
            codecLimit = codec.maxPayloadBytes();
        }
        catch (RuntimeException error)
        {
            return WorldDeviceActionStatus.INTERNAL_ERROR;
        }
        if (codecVersion != request.codecVersion())
        {
            return WorldDeviceActionStatus.VERSION_MISMATCH;
        }
        if (codecLimit < 1 || codecLimit > WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES)
        {
            return WorldDeviceActionStatus.INTERNAL_ERROR;
        }
        if (request.payloadSize() > WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES
                || request.payloadSize() > codecLimit)
        {
            return WorldDeviceActionStatus.PAYLOAD_TOO_LARGE;
        }
        if (!limiter.tryAcquire(playerId, 1, nanoClock.getAsLong()))
        {
            return WorldDeviceActionStatus.RATE_LIMITED;
        }
        WorldDeviceActionEnvelope envelope;
        try
        {
            envelope = new WorldDeviceActionEnvelope(request.deviceId(), request.pos(),
                    request.actionId(), request.codecVersion(), request.payload());
        }
        catch (RuntimeException error)
        {
            return WorldDeviceActionStatus.INVALID;
        }
        try
        {
            return target.notifyAction(envelope)
                    ? WorldDeviceActionStatus.OK
                    : WorldDeviceActionStatus.CALLBACK_FAILED;
        }
        catch (RuntimeException error)
        {
            return WorldDeviceActionStatus.CALLBACK_FAILED;
        }
    }

    /**
     * Validates a batch in order. More than
     * {@link WorldDeviceActionNetwork#MAX_BATCH_ACTIONS} requests reject the
     * whole batch; a repeated (device, pos, action) within one packet is
     * rejected as {@link WorldDeviceActionStatus#DUPLICATE} without calling the
     * runtime a second time.
     */
    public List<Result> dispatchBatch(UUID playerId, CallerLookup callers,
                                      List<WorldDeviceActionNetwork.Request> requests,
                                      TargetLookup targets)
    {
        if (requests == null || requests.isEmpty())
        {
            return List.of();
        }
        List<Result> results = new ArrayList<>(requests.size());
        if (requests.size() > WorldDeviceActionNetwork.MAX_BATCH_ACTIONS)
        {
            for (WorldDeviceActionNetwork.Request request : requests)
            {
                results.add(new Result(request, WorldDeviceActionStatus.BATCH_TOO_LARGE));
            }
            return List.copyOf(results);
        }
        Set<Key> seen = new HashSet<>();
        for (WorldDeviceActionNetwork.Request request : requests)
        {
            if (request == null)
            {
                results.add(new Result(null, WorldDeviceActionStatus.INVALID));
                continue;
            }
            Key key = new Key(request.deviceId(), request.pos(), request.actionId());
            if (!seen.add(key))
            {
                results.add(new Result(request, WorldDeviceActionStatus.DUPLICATE));
                continue;
            }
            Caller caller;
            try
            {
                caller = callers == null ? null : callers.forPos(request.pos());
            }
            catch (RuntimeException error)
            {
                caller = null;
            }
            if (caller == null)
            {
                results.add(new Result(request, WorldDeviceActionStatus.INVALID));
                continue;
            }
            results.add(new Result(request, dispatch(playerId, caller, request, targets)));
        }
        return List.copyOf(results);
    }

    private record Key(NamespacedId deviceId, BlockPos pos, NamespacedId actionId)
    {
    }
}
