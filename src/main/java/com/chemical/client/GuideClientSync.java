package com.chemical.client;

import com.chemical.content.ContentPackGuide;
import com.chemical.content.ContentPackRuntime;
import com.chemical.core.guide.GuideClientSession;
import com.chemical.core.guide.GuideProgressEntry;
import com.chemical.core.guide.GuideProgressKey;
import com.chemical.core.guide.GuideState;
import com.chemical.guide.GuideNetwork;
import net.minecraft.network.Connection;

import java.util.ArrayList;
import java.util.List;

/**
 * Client-side glue for server-authoritative guide progress (ADR-001 D6).
 *
 * <p>The static {@link GuideClientSession} is the only server mirror. The
 * file-backed {@link GuideProgressStore} is used only while the session is in
 * LOCAL/LEGACY mode (old peer or no channel); it is never written from server
 * snapshots and stays untouched as a backup. A legacy import is sent only when
 * the server's hello explicitly allows it, the local file is readable, and the
 * guide content still matches the hello digest; the server never overwrites
 * an existing entry. Nothing here runs for a player who never opens a guide.</p>
 */
public final class GuideClientSync
{
    private static final GuideClientSession SESSION = new GuideClientSession();

    private GuideClientSync()
    {
    }

    /** Package-visible for headless tests of the pure session. */
    static GuideClientSession session()
    {
        return SESSION;
    }

    // ------------------------------------------------------------- connection

    /** Client login: record whether the peer has the guide channel/protocol. */
    public static void onLogin(Connection connection)
    {
        GuideNetwork.RemoteSupport support = GuideNetwork.remoteSupport(connection);
        SESSION.onChannel(switch (support)
        {
            case PRESENT -> GuideClientSession.Channel.PRESENT;
            case MISMATCH -> GuideClientSession.Channel.MISMATCH;
            case ABSENT -> GuideClientSession.Channel.ABSENT;
        });
    }

    /** Client logout/disconnect: drop the mirror and all pending work. */
    public static void onDisconnect()
    {
        SESSION.reset();
    }

    // ------------------------------------------------------------- inbound

    public static void acceptHello(GuideNetwork.GuideHelloS2C msg)
    {
        if (msg == null || msg.protocolVersion() != GuideClientSession.PROTOCOL_VERSION
                || msg.state() == null || msg.guides() == null)
            return;
        List<GuideClientSession.HelloGuide> guides = new ArrayList<>();
        for (GuideNetwork.GuideHelloS2C.GuideInfo info : msg.guides())
        {
            if (info == null) continue;
            try
            {
                guides.add(new GuideClientSession.HelloGuide(
                        new GuideProgressKey(info.packId(), info.guideId(), info.guideVersion()),
                        info.pageCount(), info.digest()));
            }
            catch (IllegalArgumentException ignored)
            {
                // bad hello entry: skip it; the guide stays unavailable
            }
        }
        if (!SESSION.applyHello(msg.protocolVersion(), msg.state(), msg.statusRevision(),
                msg.legacyImportAllowed(), guides))
            return;
        maybeImportLegacy();
    }

    public static void acceptSnapshot(GuideNetwork.GuideSnapshotS2C msg)
    {
        if (msg == null || msg.protocolVersion() != GuideClientSession.PROTOCOL_VERSION
                || msg.entries() == null)
            return;
        List<GuideClientSession.SnapshotEntry> entries = new ArrayList<>();
        for (GuideNetwork.GuideSnapshotS2C.Entry raw : msg.entries())
        {
            if (raw == null) continue;
            try
            {
                entries.add(new GuideClientSession.SnapshotEntry(
                        new GuideProgressKey(raw.packId(), raw.guideId(), raw.guideVersion()),
                        new GuideProgressEntry(raw.revision(), raw.lastPage(),
                                raw.completed(), raw.skipped(), "")));
            }
            catch (IllegalArgumentException ignored)
            {
                // malformed snapshot entry: ignore rather than fail the screen
            }
        }
        SESSION.applySnapshot(msg.protocolVersion(), entries);
    }

    public static void acceptAck(GuideNetwork.GuideAckS2C msg)
    {
        if (msg == null || msg.protocolVersion() != GuideClientSession.PROTOCOL_VERSION
                || msg.status() == null)
            return;
        GuideClientSession.Outgoing next = SESSION.applyAck(msg.protocolVersion(),
                msg.packId(), msg.guideId(), msg.guideVersion(), msg.status(),
                msg.revision(), msg.lastPage(), msg.completed(), msg.skipped());
        if (next != null) send(next);
    }

    public static void acceptLegacyImportAck(GuideNetwork.GuideLegacyImportAckS2C msg)
    {
        // The server follows an accepted import with a fresh snapshot. The
        // session already recorded the attempt before sending; a denied import
        // simply leaves the local file untouched and un-uploaded.
    }

    // ------------------------------------------------------------- state queries

    /** Current progress source mode (local, pending, server, mismatch, ...). */
    public static GuideClientSession.Mode progressMode()
    {
        return SESSION.mode();
    }

    /** Server state override for {@link GuideLauncher}, or null when local. */
    public static GuideLauncher.State stateOverride()
    {
        if (SESSION.mode() == GuideClientSession.Mode.MISMATCH)
            return GuideLauncher.State.ERROR;
        GuideState state = SESSION.serverState();
        if (state == null) return null;
        return switch (state)
        {
            case AVAILABLE -> GuideLauncher.State.AVAILABLE;
            case EMPTY -> GuideLauncher.State.EMPTY;
            case DISABLED -> GuideLauncher.State.DISABLED;
            case ERROR -> GuideLauncher.State.ERROR;
            case LEGACY_FALLBACK -> GuideLauncher.State.LEGACY_FALLBACK;
        };
    }

    /**
     * Whether one locally installed guide may be shown. In SERVER mode the
     * hello must announce the same id/version/page count/digest; an EMPTY,
     * DISABLED, MISMATCH or LEGACY environment hides every new guide screen;
     * LOCAL/PENDING keep the P2a client behavior.
     */
    public static boolean isAvailable(ContentPackGuide guide)
    {
        if (guide == null) return false;
        return switch (SESSION.mode())
        {
            case SERVER ->
            {
                GuideClientSession.HelloGuide hello = SESSION.helloById(guide.id(), guide.version());
                yield hello != null && hello.pageCount() == guide.totalPages()
                        && hello.digest() == guide.contentDigest();
            }
            // The server explicitly reports the legacy environment: the old
            // screen is the entry point, never the new per-guide screens.
            case UNAVAILABLE, MISMATCH, LEGACY -> false;
            case LOCAL, PENDING -> true;
        };
    }

    public static boolean isServerProgress(String guideId, int guideVersion)
    {
        return SESSION.isServerProgress(guideId, guideVersion);
    }

    /**
     * Server-mode progress is usable only when the hello for this exact guide
     * also matches the locally installed page count and content digest; a
     * content mismatch must stay read-only rather than map stored pages onto
     * different text (ADR-001 §8.6/NV-6).
     */
    public static boolean isServerProgress(ContentPackGuide guide)
    {
        if (guide == null || SESSION.mode() != GuideClientSession.Mode.SERVER) return false;
        GuideClientSession.HelloGuide hello = SESSION.helloById(guide.id(), guide.version());
        return hello != null && hello.pageCount() == guide.totalPages()
                && hello.digest() == guide.contentDigest();
    }

    public static GuideProgressEntry entry(String guideId, int guideVersion)
    {
        return SESSION.entryFor(guideId, guideVersion);
    }

    /** Server page to follow after a snapshot/conflict, or -1 when none. */
    public static int takeServerPageRefresh(String guideId, int guideVersion)
    {
        return SESSION.takeRefresh(guideId, guideVersion).orElse(-1);
    }

    public static void clearServerPageRefresh(String guideId, int guideVersion)
    {
        SESSION.clearRefresh(guideId, guideVersion);
    }

    // ------------------------------------------------------------- outbound

    /**
     * Sends one action in server mode. The session coalesces while an update is
     * in flight and uses the last server revision (never a local increment).
     */
    public static void requestAction(String guideId, int guideVersion,
                                     com.chemical.core.guide.GuideAction action,
                                     int lastPage, boolean completed, boolean skipped)
    {
        GuideClientSession.Outgoing outgoing = SESSION.requestAction(
                guideId, guideVersion, action, lastPage, completed, skipped);
        if (outgoing != null) send(outgoing);
    }

    private static void send(GuideClientSession.Outgoing outgoing)
    {
        GuideProgressKey key = outgoing.key();
        GuideNetwork.sendUpdate(new GuideNetwork.GuideUpdateC2S(
                key.packId(), key.guideId(), key.guideVersion(), outgoing.baseRevision(),
                outgoing.opId(), outgoing.action(), outgoing.lastPage(),
                outgoing.completed(), outgoing.skipped()));
    }

    // ------------------------------------------------------------- legacy import

    /**
     * One-time upload of local file progress. This is deliberately conservative:
     * server hello must allow it, the local file must be readable, the guide
     * content must still match the server digest/page count, and only entries
     * that differ from the default are sent. The local file is never deleted or
     * modified, and the server never overwrites a key it already has.
     */
    private static void maybeImportLegacy()
    {
        if (!SESSION.shouldImportLegacy()) return;
        GuideProgressStore store;
        try
        {
            store = GuideProgressStore.loadDefault();
        }
        catch (RuntimeException e)
        {
            return;
        }
        if (store == null || store.isReadOnly()) return;

        List<GuideNetwork.GuideLegacyImportC2S.Entry> imports = new ArrayList<>();
        // The server hello is authoritative; a client-local control-plane guide
        // switch must not suppress the one-time import the server allowed.
        for (ContentPackRuntime.InstalledGuide installed
                : ContentPackRuntime.installedGuidesIgnoringControlPlane())
        {
            ContentPackGuide guide = installed.guide();
            GuideClientSession.HelloGuide hello;
            try
            {
                hello = SESSION.hello(new GuideProgressKey(
                        installed.packId(), guide.id(), guide.version()));
            }
            catch (IllegalArgumentException e)
            {
                continue;
            }
            if (hello == null) continue;
            if (hello.pageCount() != guide.totalPages()
                    || hello.digest() != guide.contentDigest())
                continue;
            GuideProgressStore.Entry local = store.entry(guide.id(), guide.version());
            if (local.equals(GuideProgressStore.DEFAULT)) continue;
            if (local.lastPage() < 0 || local.lastPage() >= hello.pageCount()) continue;
            imports.add(new GuideNetwork.GuideLegacyImportC2S.Entry(
                    installed.packId(), guide.id(), guide.version(), local.lastPage(),
                    local.completed(), local.skipped()));
            if (imports.size() >= GuideNetwork.MAX_BATCH_ENTRIES) break;
        }
        if (imports.isEmpty()) return;
        SESSION.markLegacyImportAttempted();
        GuideNetwork.sendLegacyImport(new GuideNetwork.GuideLegacyImportC2S(imports, true));
    }
}
