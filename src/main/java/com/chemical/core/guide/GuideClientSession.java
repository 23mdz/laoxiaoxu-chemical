package com.chemical.core.guide;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Pure client-side mirror of the server-authoritative guide state (ADR-001
 * D6, §8.5/§8.6) plus the local-session pending queue.
 *
 * <p>Modes:</p>
 * <ul>
 *   <li>{@link Mode#LOCAL}: no guide channel on the peer (old server or no
 *       server); the file-backed {@code GuideProgressStore} stays active and
 *       is never touched by server data;</li>
 *   <li>{@link Mode#PENDING}: the channel exists but the hello/snapshot has not
 *       arrived; progress is read-only defaults, not local authority;</li>
 *   <li>{@link Mode#SERVER}: hello state is {@code AVAILABLE}; progress comes
 *       only from server snapshots/acks and updates are sent as actions;</li>
 *   <li>{@link Mode#MISMATCH}: the peer advertises a different guide protocol
 *       version; no fallback to local authority;</li>
 *   <li>{@link Mode#UNAVAILABLE}: hello says EMPTY/DISABLED/ERROR;</li>
 *   <li>{@link Mode#LEGACY}: hello says LEGACY_FALLBACK, i.e. the old screen
 *       and old local store remain the active path.</li>
 * </ul>
 *
 * <p>At most one update per guide is in flight. A newer interaction while one
 * is pending is coalesced into a queued action; when the ack is {@code OK} the
 * queued action is sent with the new revision. A conflict drops the queued
 * action and marks the guide for a UI refresh from the server entry, exactly
 * as ADR-001 §8.5 requires. Pending/queued operations exist only in memory and
 * are dropped when the connection or snapshot is reset; there is no offline
 * write and no replay of a previous session.</p>
 */
public final class GuideClientSession
{
    /** Protocol version carried by hello/ack/snapshot packets. */
    public static final int PROTOCOL_VERSION = 1;

    public enum Mode
    {
        LOCAL,
        PENDING,
        SERVER,
        MISMATCH,
        UNAVAILABLE,
        LEGACY
    }

    public enum Channel
    {
        ABSENT,
        PRESENT,
        MISMATCH
    }

    /** One enabled server guide announced by {@code GuideHelloS2C}. */
    public record HelloGuide(GuideProgressKey key, int pageCount, long digest)
    {
        public HelloGuide
        {
            if (key == null) throw new IllegalArgumentException("hello guide key is required");
            if (pageCount < 1 || pageCount > GuideProgressModel.MAX_PAGE)
                throw new IllegalArgumentException("page count out of range: " + pageCount);
        }
    }

    /** One snapshot entry (the server omits {@code last_op_id} on the wire). */
    public record SnapshotEntry(GuideProgressKey key, GuideProgressEntry entry)
    {
        public SnapshotEntry
        {
            if (key == null || entry == null)
                throw new IllegalArgumentException("snapshot entry requires key and entry");
        }
    }

    /** One client-to-server action ready to be sent. */
    public record Outgoing(GuideProgressKey key, int baseRevision, String opId,
                           GuideAction action, int lastPage, boolean completed,
                           boolean skipped)
    {
    }

    private record PendingOp(String opId)
    {
    }

    private record Desired(GuideAction action, int lastPage, boolean completed, boolean skipped)
    {
    }

    private final Supplier<String> opIds;
    private Channel channel = Channel.ABSENT;
    private GuideState serverState;
    private long statusRevision;
    private boolean legacyImportAllowed;
    private Map<GuideProgressKey, HelloGuide> hellos = new LinkedHashMap<>();
    private Map<GuideProgressKey, GuideProgressEntry> entries = new LinkedHashMap<>();
    private final Map<GuideProgressKey, PendingOp> pending = new LinkedHashMap<>();
    private final Map<GuideProgressKey, Desired> queued = new LinkedHashMap<>();
    private final Set<GuideProgressKey> refresh = new LinkedHashSet<>();
    private boolean legacyImportAttempted;

    public GuideClientSession()
    {
        this(() -> UUID.randomUUID().toString());
    }

    /** Test constructor with a deterministic operation id source. */
    public GuideClientSession(Supplier<String> opIds)
    {
        this.opIds = Objects.requireNonNull(opIds, "opIds");
    }

    // ------------------------------------------------------------- connection

    public synchronized Channel channel()
    {
        return channel;
    }

    public synchronized Mode mode()
    {
        if (channel == Channel.MISMATCH) return Mode.MISMATCH;
        if (channel == Channel.ABSENT) return Mode.LOCAL;
        if (serverState == null) return Mode.PENDING;
        return switch (serverState)
        {
            case AVAILABLE -> Mode.SERVER;
            case LEGACY_FALLBACK -> Mode.LEGACY;
            case EMPTY, DISABLED, ERROR -> Mode.UNAVAILABLE;
        };
    }

    /**
     * Updates the capability observed on the connection. A hello already
     * received for this connection is kept while the channel remains PRESENT.
     */
    public synchronized void onChannel(Channel next)
    {
        if (next == null) next = Channel.ABSENT;
        if (channel == next) return;
        channel = next;
        clearServerState();
    }

    /** Logout/disconnect: forget the server mirror and pending work. */
    public synchronized void reset()
    {
        channel = Channel.ABSENT;
        clearServerState();
    }

    private void clearServerState()
    {
        serverState = null;
        statusRevision = 0L;
        legacyImportAllowed = false;
        hellos = new LinkedHashMap<>();
        entries = new LinkedHashMap<>();
        pending.clear();
        queued.clear();
        refresh.clear();
        legacyImportAttempted = false;
    }

    // ------------------------------------------------------------- hello/snapshot

    public synchronized boolean applyHello(int protocol, GuideState state, long statusRevision,
                                           boolean legacyImportAllowed, List<HelloGuide> guides)
    {
        if (protocol != PROTOCOL_VERSION || state == null || guides == null) return false;
        channel = Channel.PRESENT;
        this.serverState = state;
        this.statusRevision = statusRevision;
        this.legacyImportAllowed = legacyImportAllowed;
        Map<GuideProgressKey, HelloGuide> next = new LinkedHashMap<>();
        if (state == GuideState.AVAILABLE)
        {
            for (HelloGuide guide : guides)
            {
                if (guide == null) continue;
                next.putIfAbsent(guide.key(), guide);
                if (next.size() >= GuideProgressModel.MAX_ENTRIES) break;
            }
        }
        hellos = next;
        entries = new LinkedHashMap<>();
        pending.clear();
        queued.clear();
        refresh.clear();
        return true;
    }

    /**
     * Replaces the mirror with one full snapshot. Cross-session pending work is
     * dropped (no automatic replay); entries for guides not announced by the
     * current hello are ignored. Every replaced entry is marked for a UI page
     * refresh so an open screen follows the authoritative page.
     */
    public synchronized boolean applySnapshot(int protocol, List<SnapshotEntry> snapshot)
    {
        if (protocol != PROTOCOL_VERSION || snapshot == null
                || channel != Channel.PRESENT || serverState == null)
            return false;
        Map<GuideProgressKey, GuideProgressEntry> next = new LinkedHashMap<>();
        for (SnapshotEntry item : snapshot)
        {
            if (item == null || !hellos.containsKey(item.key())) continue;
            next.put(item.key(), item.entry());
        }
        entries = next;
        pending.clear();
        queued.clear();
        refresh.clear();
        refresh.addAll(entries.keySet());
        return true;
    }

    public synchronized GuideState serverState()
    {
        return serverState;
    }

    public synchronized long statusRevision()
    {
        return statusRevision;
    }

    public synchronized boolean legacyImportAllowed()
    {
        return legacyImportAllowed;
    }

    public synchronized List<HelloGuide> helloGuides()
    {
        return Collections.unmodifiableList(new ArrayList<>(hellos.values()));
    }

    public synchronized HelloGuide hello(GuideProgressKey key)
    {
        return key == null ? null : hellos.get(key);
    }

    public synchronized HelloGuide helloById(String guideId, int guideVersion)
    {
        if (guideId == null) return null;
        for (HelloGuide guide : hellos.values())
            if (guide.key().guideId().equals(guideId)
                    && guide.key().guideVersion() == guideVersion)
                return guide;
        return null;
    }

    public synchronized GuideProgressEntry entry(GuideProgressKey key)
    {
        if (key == null) return GuideProgressEntry.EMPTY;
        return entries.getOrDefault(key, GuideProgressEntry.EMPTY);
    }

    public synchronized GuideProgressEntry entryFor(String guideId, int guideVersion)
    {
        HelloGuide guide = helloById(guideId, guideVersion);
        return guide == null ? GuideProgressEntry.EMPTY
                : entry(guide.key());
    }

    /** True when progress for this guide is server-authoritative right now. */
    public synchronized boolean isServerProgress(String guideId, int guideVersion)
    {
        return mode() == Mode.SERVER && helloById(guideId, guideVersion) != null;
    }

    // ------------------------------------------------------------- updates

    /**
     * Creates (or coalesces) an action. Returns an {@link Outgoing} only when
     * no update for the guide is currently in flight. Invalid input and
     * non-server modes return null without sending anything.
     */
    public synchronized Outgoing requestAction(String guideId, int guideVersion, GuideAction action,
                                               int lastPage, boolean completed, boolean skipped)
    {
        if (mode() != Mode.SERVER || action == null) return null;
        HelloGuide guide = helloById(guideId, guideVersion);
        if (guide == null) return null;
        if (!validAction(action, guide.pageCount(), lastPage, completed, skipped)) return null;
        Desired desired = new Desired(action, lastPage, completed, skipped);
        if (pending.containsKey(guide.key()))
        {
            queued.put(guide.key(), desired);
            return null;
        }
        return start(guide.key(), desired);
    }

    /**
     * Applies one server ack. Returns the coalesced follow-up action when the
     * ack was OK and a newer interaction was queued for this guide; otherwise
     * null. A stale/duplicate ack is ignored.
     */
    public synchronized Outgoing applyAck(int protocol, String packId, String guideId, int guideVersion,
                                          GuideAckStatus status, int revision, int lastPage,
                                          boolean completed, boolean skipped)
    {
        if (protocol != PROTOCOL_VERSION || status == null || channel != Channel.PRESENT)
            return null;
        GuideProgressKey key;
        try
        {
            key = new GuideProgressKey(packId, guideId, guideVersion);
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
        if (!hellos.containsKey(key)) return null;
        PendingOp inFlight = pending.get(key);
        if (inFlight == null) return null; // stale or duplicate ack
        pending.remove(key);

        if (status == GuideAckStatus.OK || status == GuideAckStatus.CONFLICT)
        {
            try
            {
                entries.put(key, new GuideProgressEntry(revision, lastPage, completed, skipped,
                        inFlight.opId()));
            }
            catch (IllegalArgumentException e)
            {
                queued.remove(key);
                return null;
            }
            if (status == GuideAckStatus.CONFLICT)
            {
                // The server page wins; the player must interact again with the
                // fresh revision (ADR-001 §8.5).
                queued.remove(key);
                refresh.add(key);
                return null;
            }
            Desired next = queued.remove(key);
            return next == null ? null : start(key, next);
        }

        // Error statuses never overwrite the server mirror.
        queued.remove(key);
        return null;
    }

    private Outgoing start(GuideProgressKey key, Desired desired)
    {
        int baseRevision = entries.getOrDefault(key, GuideProgressEntry.EMPTY).revision();
        String opId = opIds.get();
        if (!GuideProgressKey.isValidOpId(opId)) opId = UUID.randomUUID().toString();
        pending.put(key, new PendingOp(opId));
        return new Outgoing(key, baseRevision, opId, desired.action(), desired.lastPage(),
                desired.completed(), desired.skipped());
    }

    /**
     * Returns the authoritative page that an open screen should navigate to
     * (snapshot rebuild or conflict), or -1 when no refresh is pending.
     */
    public synchronized OptionalInt takeRefresh(String guideId, int guideVersion)
    {
        HelloGuide guide = helloById(guideId, guideVersion);
        if (guide == null || !refresh.remove(guide.key())) return OptionalInt.empty();
        GuideProgressEntry entry = entries.get(guide.key());
        return entry == null ? OptionalInt.empty() : OptionalInt.of(entry.lastPage());
    }

    /** Clears a pending refresh without moving the UI. */
    public synchronized void clearRefresh(String guideId, int guideVersion)
    {
        HelloGuide guide = helloById(guideId, guideVersion);
        if (guide != null) refresh.remove(guide.key());
    }

    // ------------------------------------------------------------- legacy import

    /** True when the server explicitly allows a one-time local import. */
    public synchronized boolean shouldImportLegacy()
    {
        return channel == Channel.PRESENT && serverState == GuideState.AVAILABLE
                && legacyImportAllowed && !legacyImportAttempted && !hellos.isEmpty();
    }

    public synchronized void markLegacyImportAttempted()
    {
        legacyImportAttempted = true;
    }

    public synchronized boolean legacyImportAttempted()
    {
        return legacyImportAttempted;
    }

    /** True when the hello announces a guide that still matches local content. */
    public synchronized boolean accepts(GuideProgressKey key, int pageCount, long digest)
    {
        HelloGuide guide = key == null ? null : hellos.get(key);
        return guide != null && guide.pageCount() == pageCount && guide.digest() == digest;
    }

    private static boolean validAction(GuideAction action, int pageCount, int lastPage,
                                       boolean completed, boolean skipped)
    {
        if (lastPage < 0 || lastPage >= pageCount) return false;
        return switch (action)
        {
            case PAGE -> true;
            case COMPLETE -> completed && !skipped && lastPage == pageCount - 1;
            case SKIP -> skipped && !completed;
            case RESET -> !completed && !skipped && lastPage == 0;
        };
    }
}
