package com.chemical.client;

import com.chemical.content.ContentPack;
import com.chemical.content.ContentControlPlane;
import com.chemical.content.ContentPackGuide;
import com.chemical.content.ContentPackRegistry;
import com.chemical.content.ContentPackRuntime;
import com.chemical.content.PackIdentity;
import com.chemical.core.guide.GuideClientSession;
import com.chemical.core.guide.GuideProgressEntry;
import com.chemical.core.guide.GuideProgressKey;
import com.chemical.core.guide.GuideState;
import com.chemical.guide.GuideNetwork;
import com.chemical.guide.GuideServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2b client integration without a running client: server hello state and
 * digest filtering override the P2a launcher, a protocol mismatch is an error
 * (never legacy fallback), and server-mode screen restoration does not write
 * the local file. The real network connection is covered only by the codec and
 * session tests here, not by a live client (see the P2b handoff note).
 */
class GuideServerModeClientTest
{
    private static final String PACK = "chemical_official";
    private static final String GUIDE = "chemical_lab_manual";

    @TempDir
    Path temp;

    @BeforeEach
    @AfterEach
    void reset()
    {
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        GuideClientSync.session().reset();
    }

    private static Path builtInData()
    {
        return Path.of("src/main/resources/data/chemical").toAbsolutePath().normalize();
    }

    private static ContentPackGuide smallGuide()
    {
        return new ContentPackGuide("guide_a", 1, "chemical.guide.guide_a.title",
                List.of(new ContentPackGuide.Chapter("chemical.guide.c1",
                                List.of(new ContentPackGuide.Page("p1", List.of("l1")),
                                        new ContentPackGuide.Page("p2", List.of("l2")))),
                        new ContentPackGuide.Chapter("chemical.guide.c2",
                                List.of(new ContentPackGuide.Page("p3", List.of("l3"))))));
    }

    @Test
    void serverHelloOverridesLauncherStateAndFiltersMismatchedContent()
    {
        ContentPack builtIn = ContentPack.load(builtInData(), PackIdentity.Source.BASE_OFFICIAL);
        assertTrue(builtIn.apply().success());
        ContentPackRuntime.InstalledGuide installed = ContentPackRuntime.installedGuides().get(0);
        ContentPackGuide guide = installed.guide();
        GuideNetwork.GuideHelloS2C.GuideInfo good = new GuideNetwork.GuideHelloS2C.GuideInfo(
                installed.packId(), guide.id(), guide.version(), guide.totalPages(),
                guide.contentDigest());
        GuideNetwork.GuideHelloS2C.GuideInfo badDigest = new GuideNetwork.GuideHelloS2C.GuideInfo(
                installed.packId(), guide.id(), guide.version(), guide.totalPages(),
                guide.contentDigest() + 1);

        GuideClientSync.acceptHello(new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, GuideState.AVAILABLE, 1L, false, List.of(good)));
        assertEquals(GuideLauncher.State.AVAILABLE, GuideLauncher.state());
        assertEquals(1, GuideLauncher.availableGuides().size());

        GuideClientSync.acceptHello(new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, GuideState.AVAILABLE, 2L, false, List.of(badDigest)));
        assertEquals(GuideLauncher.State.EMPTY, GuideLauncher.state(),
                "content with a different digest must not be shown");
        assertTrue(GuideLauncher.availableGuides().isEmpty());

        GuideClientSync.acceptHello(new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, GuideState.DISABLED, 3L, false, List.of()));
        assertEquals(GuideLauncher.State.DISABLED, GuideLauncher.state());
        assertTrue(GuideLauncher.availableGuides().isEmpty());

        GuideClientSync.acceptHello(new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, GuideState.LEGACY_FALLBACK, 4L, false, List.of()));
        assertEquals(GuideLauncher.State.LEGACY_FALLBACK, GuideLauncher.state());
        assertTrue(GuideLauncher.availableGuides().isEmpty());

        GuideClientSync.session().reset();
        assertEquals(GuideLauncher.State.AVAILABLE, GuideLauncher.state(),
                "without a server hello the P2a local behavior is restored");
        assertEquals(1, GuideLauncher.availableGuides().size());
    }

    @Test
    void protocolMismatchIsAnErrorAndNeverLegacyFallback()
    {
        GuideClientSync.session().onChannel(GuideClientSession.Channel.MISMATCH);
        assertEquals(GuideClientSession.Mode.MISMATCH, GuideClientSync.progressMode());
        assertEquals(GuideLauncher.State.ERROR, GuideLauncher.state());
        assertTrue(GuideLauncher.availableGuides().isEmpty());
        assertTrue(GuideLauncher.state() != GuideLauncher.State.LEGACY_FALLBACK);
    }

    @Test
    void serverModeRestoreDoesNotWriteTheLocalProgressFile() throws Exception
    {
        ContentPackGuide guide = smallGuide();
        Path file = temp.resolve(GuideProgressStore.FILE_NAME);
        GuideProgressStore store = GuideProgressStore.load(file);
        GuideProgressKey key = new GuideProgressKey(PACK, "guide_a", 1);
        GuideClientSession session = GuideClientSync.session();
        session.onChannel(GuideClientSession.Channel.PRESENT);
        assertTrue(session.applyHello(GuideNetwork.PROTOCOL_VERSION, GuideState.AVAILABLE, 1L, false,
                List.of(new GuideClientSession.HelloGuide(key, guide.totalPages(),
                        guide.contentDigest()))));
        assertTrue(session.applySnapshot(GuideNetwork.PROTOCOL_VERSION, List.of(
                new GuideClientSession.SnapshotEntry(key,
                        new GuideProgressEntry(2, 2, false, false, "")))));

        ContentGuideScreen screen = new ContentGuideScreen(guide, store);
        screen.restoreProgress();

        assertEquals("p3", screen.currentPageTitleKeyForTest(),
                "server snapshot page is restored");
        assertTrue(GuideClientSync.isServerProgress("guide_a", 1));
        assertFalse(Files.exists(file),
                "server-mode restore must not create or write the local progress file");
        assertEquals(GuideProgressStore.DEFAULT, store.entry("guide_a", 1));
    }

    @Test
    void localStoreStillRecordsEntriesWhenNoServerIsPresent() throws Exception
    {
        Path file = temp.resolve(GuideProgressStore.FILE_NAME);
        GuideProgressStore store = GuideProgressStore.load(file);
        assertEquals(GuideClientSession.Mode.LOCAL, GuideClientSync.progressMode());
        assertTrue(store.put("guide_a", 1, new GuideProgressStore.Entry(2, false, true)));
        List<GuideProgressStore.Stored> stored = store.storedEntries();
        assertEquals(1, stored.size());
        assertEquals("guide_a", stored.get(0).guideId());
        assertEquals(1, stored.get(0).guideVersion());
        assertEquals(2, stored.get(0).entry().lastPage());
        assertTrue(Files.isRegularFile(file));
    }

    @Test
    void clientLocalGuideControlsDoNotOverrideServerAvailableState()
    {
        ContentPack builtIn = ContentPack.load(builtInData(), PackIdentity.Source.BASE_OFFICIAL);
        assertTrue(builtIn.apply().success());
        ContentPackRuntime.InstalledGuide installed = ContentPackRuntime.installedGuides().get(0);
        ContentPackGuide guide = installed.guide();
        GuideNetwork.GuideHelloS2C.GuideInfo info = new GuideNetwork.GuideHelloS2C.GuideInfo(
                installed.packId(), guide.id(), guide.version(), guide.totalPages(),
                guide.contentDigest());

        // Client-local control plane says the guide system is disabled.
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of(), List.of("chemical_lab_manual"), false));
        assertEquals(GuideLauncher.State.DISABLED, GuideLauncher.state());
        assertTrue(GuideLauncher.availableGuides().isEmpty());

        // The dedicated server is authoritative: its hello reports AVAILABLE.
        GuideClientSync.acceptHello(new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, GuideState.AVAILABLE, 1L, false, List.of(info)));
        assertEquals(GuideLauncher.State.AVAILABLE, GuideLauncher.state(),
                "the client-local guide switch must not override the server state");
        assertEquals(1, GuideLauncher.availableGuides().size());
    }

    @Test
    void guideEnabledFalseIsDisabledNotEmptyOrLegacy()
    {
        ContentPack builtIn = ContentPack.load(builtInData(), PackIdentity.Source.BASE_OFFICIAL);
        assertTrue(builtIn.apply().success());
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of(), List.of(), false));

        assertEquals(GuideLauncher.State.DISABLED, GuideLauncher.state());
        assertTrue(GuideLauncher.availableGuides().isEmpty());
        assertTrue(GuideLauncher.state() != GuideLauncher.State.LEGACY_FALLBACK);
        assertEquals(GuideState.DISABLED, GuideServer.catalog().state());
    }

    @Test
    void localGuideSystemDisableWinsOverLegacyServerFallback()
    {
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of(), List.of(), false));
        GuideClientSync.acceptHello(new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, GuideState.LEGACY_FALLBACK, 1L, false, List.of()));

        assertEquals(GuideLauncher.State.DISABLED, GuideLauncher.state());
        assertTrue(GuideLauncher.state() != GuideLauncher.State.LEGACY_FALLBACK,
                "an explicit disable must never open the old GuideScreen");
    }

    @Test
    void locallyDisabledGuideWinsOverLegacyServerFallback()
    {
        ContentPack builtIn = ContentPack.load(builtInData(), PackIdentity.Source.BASE_OFFICIAL);
        assertTrue(builtIn.apply().success());
        ContentPackRuntime.setControlPlane(
                ContentControlPlane.of(List.of(), List.of("chemical_lab_manual"), true));
        GuideClientSync.acceptHello(new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, GuideState.LEGACY_FALLBACK, 1L, false, List.of()));

        assertEquals(GuideLauncher.State.DISABLED, GuideLauncher.state());
        assertTrue(GuideLauncher.state() != GuideLauncher.State.LEGACY_FALLBACK,
                "a P2a explicit guide disable must not be bypassed by a legacy server state");
    }
}
