package com.chemical.core.guide;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2b client state machine (ADR-001 D6, §8.5/§8.6): channel/local fallback,
 * hello/snapshot rebuild, server-revision actions, coalescing, conflicts,
 * stale/duplicate acks, disconnect reset and the one-time import gate. Pure
 * JUnit; no client bootstrap is required.
 */
class GuideClientSessionTest
{
    private static final String PACK = "chemical_official";
    private static final String GUIDE = "chemical_lab_manual";
    private static final int VERSION = 1;
    private static final long DIGEST = 123456789L;

    private static GuideProgressKey key(String guide, int version)
    {
        return new GuideProgressKey(PACK, guide, version);
    }

    private static GuideClientSession.HelloGuide hello(String guide, int version, int pages)
    {
        return new GuideClientSession.HelloGuide(key(guide, version), pages, DIGEST);
    }

    private static GuideClientSession session()
    {
        AtomicInteger counter = new AtomicInteger();
        return new GuideClientSession(() -> "op-" + counter.incrementAndGet());
    }

    private static GuideClientSession serverSession()
    {
        GuideClientSession session = session();
        session.onChannel(GuideClientSession.Channel.PRESENT);
        assertTrue(session.applyHello(1, GuideState.AVAILABLE, 5L, false,
                List.of(hello(GUIDE, VERSION, 3))));
        return session;
    }

    @Test
    void localModeUsesNoServerAuthorityUntilHelloArrives()
    {
        GuideClientSession session = session();
        assertEquals(GuideClientSession.Mode.LOCAL, session.mode());
        assertFalse(session.isServerProgress(GUIDE, VERSION));
        assertNull(session.requestAction(GUIDE, VERSION, GuideAction.PAGE, 0, false, false));

        session.onChannel(GuideClientSession.Channel.PRESENT);
        assertEquals(GuideClientSession.Mode.PENDING, session.mode());
        assertFalse(session.applyHello(2, GuideState.AVAILABLE, 1L, false, List.of()));
        assertEquals(GuideClientSession.Mode.PENDING, session.mode());

        assertTrue(session.applyHello(1, GuideState.AVAILABLE, 5L, false,
                List.of(hello(GUIDE, VERSION, 3))));
        assertEquals(GuideClientSession.Mode.SERVER, session.mode());
        assertTrue(session.isServerProgress(GUIDE, VERSION));
        // A login event that observes the same PRESENT channel must not wipe the
        // hello that already arrived.
        session.onChannel(GuideClientSession.Channel.PRESENT);
        assertEquals(GuideClientSession.Mode.SERVER, session.mode());
    }

    @Test
    void mismatchAndServerStatesMapToTheExpectedModes()
    {
        GuideClientSession mismatch = session();
        mismatch.onChannel(GuideClientSession.Channel.MISMATCH);
        assertEquals(GuideClientSession.Mode.MISMATCH, mismatch.mode());

        for (GuideState state : List.of(GuideState.EMPTY, GuideState.DISABLED, GuideState.ERROR))
        {
            GuideClientSession session = session();
            session.onChannel(GuideClientSession.Channel.PRESENT);
            assertTrue(session.applyHello(1, state, 1L, false, List.of()));
            assertEquals(GuideClientSession.Mode.UNAVAILABLE, session.mode());
            assertFalse(session.isServerProgress(GUIDE, VERSION));
        }

        GuideClientSession legacy = session();
        legacy.onChannel(GuideClientSession.Channel.PRESENT);
        assertTrue(legacy.applyHello(1, GuideState.LEGACY_FALLBACK, 1L, true,
                List.of(hello(GUIDE, VERSION, 3))));
        assertEquals(GuideClientSession.Mode.LEGACY, legacy.mode());
        assertFalse(legacy.isServerProgress(GUIDE, VERSION));
        assertFalse(legacy.shouldImportLegacy(), "legacy mode uses the old local store");
    }

    @Test
    void snapshotRebuildsTheMirrorAndMarksPagesForRefresh()
    {
        GuideClientSession session = serverSession();
        GuideProgressKey guide = key(GUIDE, VERSION);
        assertTrue(session.applySnapshot(1, List.of(
                new GuideClientSession.SnapshotEntry(guide,
                        new GuideProgressEntry(4, 2, true, false, "")),
                new GuideClientSession.SnapshotEntry(key("not_in_hello", 1),
                        new GuideProgressEntry(1, 0, false, false, "")))));

        assertEquals(4, session.entryFor(GUIDE, VERSION).revision());
        assertEquals(2, session.entryFor(GUIDE, VERSION).lastPage());
        assertTrue(session.entryFor(GUIDE, VERSION).completed());
        assertEquals(GuideProgressEntry.EMPTY, session.entryFor("not_in_hello", 1),
                "snapshot entries outside the hello catalog are ignored");
        assertEquals(OptionalInt.of(2), session.takeRefresh(GUIDE, VERSION));
        assertEquals(OptionalInt.empty(), session.takeRefresh(GUIDE, VERSION));
    }

    @Test
    void actionsUseTheServerRevisionAndCoalesceWhileOneIsInFlight()
    {
        GuideClientSession session = serverSession();
        GuideClientSession.Outgoing first = session.requestAction(
                GUIDE, VERSION, GuideAction.PAGE, 1, false, false);
        assertNotNull(first);
        assertEquals("op-1", first.opId());
        assertEquals(0, first.baseRevision());

        assertNull(session.requestAction(GUIDE, VERSION, GuideAction.PAGE, 2, false, false),
                "a second interaction while one is in flight is queued");

        GuideClientSession.Outgoing followUp = session.applyAck(1, PACK, GUIDE, VERSION,
                GuideAckStatus.OK, 1, 1, false, false);
        assertNotNull(followUp);
        assertEquals("op-2", followUp.opId());
        assertEquals(1, followUp.baseRevision(), "base revision comes from the ack, not a local counter");
        assertEquals(2, followUp.lastPage());

        assertNull(session.applyAck(1, PACK, GUIDE, VERSION,
                GuideAckStatus.OK, 2, 2, false, false));
        assertEquals(2, session.entryFor(GUIDE, VERSION).revision());
        assertEquals(2, session.entryFor(GUIDE, VERSION).lastPage());
    }

    @Test
    void conflictAppliesTheServerEntryDropsQueuedWorkAndRefreshesThePage()
    {
        GuideClientSession session = serverSession();
        assertNotNull(session.requestAction(GUIDE, VERSION, GuideAction.PAGE, 1, false, false));
        assertNull(session.requestAction(GUIDE, VERSION, GuideAction.PAGE, 2, false, false));

        GuideClientSession.Outgoing followUp = session.applyAck(1, PACK, GUIDE, VERSION,
                GuideAckStatus.CONFLICT, 5, 0, false, false);
        assertNull(followUp, "a conflict must not replay the queued page action");
        assertEquals(5, session.entryFor(GUIDE, VERSION).revision());
        assertEquals(0, session.entryFor(GUIDE, VERSION).lastPage());
        assertEquals(OptionalInt.of(0), session.takeRefresh(GUIDE, VERSION));

        GuideClientSession.Outgoing next = session.requestAction(
                GUIDE, VERSION, GuideAction.PAGE, 1, false, false);
        assertNotNull(next);
        assertEquals(5, next.baseRevision(), "the next interaction uses the fresh server revision");
    }

    @Test
    void staleDuplicateAndErrorAcksNeverOverwriteTheMirror()
    {
        GuideClientSession session = serverSession();
        assertTrue(session.applySnapshot(1, List.of(new GuideClientSession.SnapshotEntry(
                key(GUIDE, VERSION), new GuideProgressEntry(3, 1, false, false, "")))));

        assertNull(session.applyAck(1, PACK, GUIDE, VERSION,
                GuideAckStatus.OK, 9, 2, false, false),
                "an ack with no in-flight operation is stale");
        assertEquals(3, session.entryFor(GUIDE, VERSION).revision());
        assertEquals(1, session.entryFor(GUIDE, VERSION).lastPage());

        assertNotNull(session.requestAction(GUIDE, VERSION, GuideAction.PAGE, 2, false, false));
        assertNull(session.applyAck(1, PACK, GUIDE, VERSION,
                GuideAckStatus.INVALID, 0, 0, false, false));
        assertEquals(3, session.entryFor(GUIDE, VERSION).revision(),
                "an error ack leaves the server mirror unchanged");
        assertEquals(1, session.entryFor(GUIDE, VERSION).lastPage());
        assertNull(session.applyAck(1, PACK, GUIDE, VERSION,
                GuideAckStatus.OK, 4, 2, false, false),
                "the pending op was consumed once; a duplicate ack is ignored");
    }

    @Test
    void invalidActionsAreNotSent()
    {
        GuideClientSession session = serverSession();
        assertNull(session.requestAction(GUIDE, VERSION, GuideAction.PAGE, 3, false, false));
        assertNull(session.requestAction(GUIDE, VERSION, GuideAction.PAGE, -1, false, false));
        assertNull(session.requestAction(GUIDE, VERSION, GuideAction.COMPLETE, 1, true, false));
        assertNull(session.requestAction(GUIDE, VERSION, GuideAction.COMPLETE, 2, false, false));
        assertNull(session.requestAction(GUIDE, VERSION, GuideAction.SKIP, 1, false, false));
        assertNull(session.requestAction(GUIDE, VERSION, GuideAction.RESET, 1, false, false));
        assertNull(session.requestAction("unknown_guide", VERSION, GuideAction.PAGE, 0, false, false));
        assertNull(session.requestAction(GUIDE, 2, GuideAction.PAGE, 0, false, false));
        assertNull(session.requestAction(GUIDE, VERSION, null, 0, false, false));
    }

    @Test
    void snapshotDropsPendingWorkAndDisconnectForgetsEverything()
    {
        GuideClientSession session = serverSession();
        assertNotNull(session.requestAction(GUIDE, VERSION, GuideAction.PAGE, 1, false, false));
        assertTrue(session.applySnapshot(1, List.of(new GuideClientSession.SnapshotEntry(
                key(GUIDE, VERSION), new GuideProgressEntry(8, 2, false, false, "")))));
        assertEquals(8, session.entryFor(GUIDE, VERSION).revision());
        assertNull(session.applyAck(1, PACK, GUIDE, VERSION,
                GuideAckStatus.OK, 9, 9, false, false),
                "pending operations from before the snapshot are dropped");

        session.reset();
        assertEquals(GuideClientSession.Mode.LOCAL, session.mode());
        assertEquals(GuideProgressEntry.EMPTY, session.entryFor(GUIDE, VERSION));
        assertNull(session.applyAck(1, PACK, GUIDE, VERSION,
                GuideAckStatus.OK, 1, 1, false, false));
        assertTrue(session.helloGuides().isEmpty());
    }

    @Test
    void contentDigestAndPageCountMustMatchTheHello()
    {
        GuideClientSession session = serverSession();
        GuideProgressKey guide = key(GUIDE, VERSION);
        assertTrue(session.accepts(guide, 3, DIGEST));
        assertFalse(session.accepts(guide, 4, DIGEST));
        assertFalse(session.accepts(guide, 3, DIGEST + 1));
        assertFalse(session.accepts(key("other", VERSION), 3, DIGEST));
    }

    @Test
    void legacyImportIsExplicitAndOnlyOncePerSession()
    {
        GuideClientSession session = session();
        session.onChannel(GuideClientSession.Channel.PRESENT);
        assertTrue(session.applyHello(1, GuideState.AVAILABLE, 1L, true,
                List.of(hello(GUIDE, VERSION, 3))));
        assertTrue(session.shouldImportLegacy());
        session.markLegacyImportAttempted();
        assertFalse(session.shouldImportLegacy());
        // A later hello (content reload) must not trigger a second upload.
        assertTrue(session.applyHello(1, GuideState.AVAILABLE, 2L, true,
                List.of(hello(GUIDE, VERSION, 3))));
        assertFalse(session.shouldImportLegacy());

        session.reset();
        session.onChannel(GuideClientSession.Channel.PRESENT);
        assertTrue(session.applyHello(1, GuideState.AVAILABLE, 1L, false,
                List.of(hello(GUIDE, VERSION, 3))));
        assertFalse(session.shouldImportLegacy(),
                "the server must explicitly allow the import in its hello");

        session.reset();
        session.onChannel(GuideClientSession.Channel.PRESENT);
        assertTrue(session.applyHello(1, GuideState.AVAILABLE, 1L, true, List.of()));
        assertFalse(session.shouldImportLegacy(), "no guide catalog means nothing is importable");
    }
}
