package com.chemical.guide;

import com.chemical.ChemicalMod;
import com.chemical.content.ContentPackGuide;
import com.chemical.content.ContentPackRuntime;
import com.chemical.core.guide.GuideAckStatus;
import com.chemical.core.guide.GuideCatalog;
import com.chemical.core.guide.GuideProgressEntry;
import com.chemical.core.guide.GuideProgressKey;
import com.chemical.core.guide.GuideProgressModel;
import com.chemical.core.guide.GuideRateLimiter;
import com.chemical.core.guide.GuideState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Server-authoritative guide progress for P2b (ADR-001 D6, §8).
 *
 * <p>Storage: an additive {@code chemical -> guide_progress} compound in the
 * player's Forge persistent data ({@code player.getPersistentData()}), exactly
 * as ADR-001 §8.2 specifies. This deliberately does not use a world
 * {@code SavedData}: persistent data follows the player UUID across
 * dimensions/death, is saved/loaded by vanilla player data with no new file
 * format, and is already the mod's pattern for per-player state
 * ({@code chemical_drug}). Existing block-entity/player NBT is untouched; the
 * new compound is only created when the player first writes progress, and
 * migration failures/future versions leave the original tag alone.</p>
 *
 * <p>Each request is authorized against the current enabled guide catalog on
 * the server thread. The player UUID is always the connected {@link
 * ServerPlayer}; no packet carries a writable player id. Update op ids make
 * retries idempotent, a per-player token bucket (20/s) bounds the rate, and
 * the pure {@link GuideProgressModel} validates page/action semantics and
 * revision conflicts. Failure never disconnects the player and never gates
 * gameplay.</p>
 *
 * <p>Legacy local progress import is opt-in per server: the
 * {@code chemical.guide.legacyImport} system property (default {@code true})
 * can disable it; {@link #setLegacyImportEnabled(boolean)} is the runtime
 * switch. The hello advertises import only when the player has no marker yet,
 * the server allows it and the store is writable. Existing server entries are
 * never overwritten by an import.</p>
 */
public final class GuideServer
{
    /** System property that can disable the one-time legacy local import. */
    public static final String LEGACY_IMPORT_PROPERTY = "chemical.guide.legacyImport";
    /** Player persistent data parent and child keys (ADR-001 §8.2). */
    public static final String PARENT = GuideProgressNbt.PARENT;
    public static final String TAG = GuideProgressNbt.TAG;

    /** Token bucket: 20 updates/s, burst 20 (ADR-001 §8.4). */
    private static final GuideRateLimiter RATE = new GuideRateLimiter(20, 20.0);

    private static final Object INSTALL_LOCK = new Object();
    private static volatile boolean installed;
    private static volatile boolean legacyImportEnabled = initialLegacyImportEnabled();

    private GuideServer()
    {
    }

    /** Registers the login/logout listeners exactly once (common setup). */
    public static void install()
    {
        if (installed) return;
        synchronized (INSTALL_LOCK)
        {
            if (installed) return;
            MinecraftForge.EVENT_BUS.addListener(GuideServer::onPlayerLoggedIn);
            MinecraftForge.EVENT_BUS.addListener(GuideServer::onPlayerLoggedOut);
            installed = true;
        }
    }

    /** Test/admin switch for the one-time local import. */
    public static void setLegacyImportEnabled(boolean enabled)
    {
        legacyImportEnabled = enabled;
    }

    public static boolean legacyImportEnabled()
    {
        return legacyImportEnabled;
    }

    private static boolean initialLegacyImportEnabled()
    {
        String raw = System.getProperty(LEGACY_IMPORT_PROPERTY, "true");
        return !"false".equalsIgnoreCase(raw.trim());
    }

    // ------------------------------------------------------------- events

    /** Login/reconnect: send hello + full snapshot when the peer supports the channel. */
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event)
    {
        if (event != null && event.getEntity() instanceof ServerPlayer player)
            sync(player);
    }

    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event)
    {
        if (event != null) RATE.remove(event.getEntity().getUUID());
    }

    /** Re-sends hello + snapshot after a content reload/disable change. */
    public static void resyncAll(MinecraftServer server)
    {
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) sync(player);
    }

    public static void sync(ServerPlayer player)
    {
        if (player == null || !GuideNetwork.remoteSupports(player.connection.connection)) return;
        GuideCatalog catalog = catalog();
        LoadedData loaded = load(player);
        GuideProgressModel model = loaded.model();
        boolean importAllowed = legacyImportEnabled && !model.isReadOnly()
                && !model.legacyImportDone() && catalog.state() == GuideState.AVAILABLE;

        List<GuideNetwork.GuideHelloS2C.GuideInfo> helloGuides = new ArrayList<>();
        for (GuideCatalog.Guide guide : catalog.guides())
            helloGuides.add(new GuideNetwork.GuideHelloS2C.GuideInfo(
                    guide.key().packId(), guide.key().guideId(), guide.key().guideVersion(),
                    guide.pageCount(), guide.digest()));
        GuideNetwork.sendHello(player, new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, catalog.state(),
                ContentPackRuntime.generation(), importAllowed, helloGuides));
        sendSnapshot(player, catalog, model);
    }

    /** Builds the authoritative enabled-guide catalog from the content runtime. */
    public static GuideCatalog catalog()
    {
        List<GuideCatalog.Guide> guides = new ArrayList<>();
        for (ContentPackRuntime.InstalledGuide installed : ContentPackRuntime.installedGuides())
        {
            ContentPackGuide guide = installed.guide();
            try
            {
                GuideProgressKey key = new GuideProgressKey(
                        installed.packId(), guide.id(), guide.version());
                int pages = guide.totalPages();
                if (pages < 1 || pages > GuideProgressModel.MAX_PAGE) continue;
                guides.add(new GuideCatalog.Guide(key, pages, guide.contentDigest()));
            }
            catch (IllegalArgumentException e)
            {
                // malformed identity in an installed guide: leave it out of the
                // protocol catalog instead of failing the hello/snapshot
                ChemicalMod.LOGGER.debug("guide '{}' has an unusable progress key: {}",
                        guide == null ? "?" : guide.id(), e.getMessage());
            }
        }
        Set<String> declaredIds = ContentPackRuntime.guideDeclaredIds();
        // P3a: guide.enabled=false closes the whole system; every declared guide
        // authorizes as GUIDE_DISABLED (not unknown) and the hello advertises
        // DISABLED. The control-plane disabled_guides list uses the same
        // explicit-disable path as a manifest disabled/removed guide id.
        boolean systemDisabled = !ContentPackRuntime.guideSystemEnabled();
        Set<String> disabledIds = systemDisabled
                ? declaredIds : ContentPackRuntime.guideDisabledIds();
        return GuideCatalog.of(guides, declaredIds, disabledIds,
                ContentPackRuntime.guideDeclared(), ContentPackRuntime.guideRejected(),
                systemDisabled || ContentPackRuntime.guideDisabledSignal());
    }

    // ------------------------------------------------------------- updates

    /** Handles one C2S update; every error path is a safe ack/ignore. */
    public static void handleUpdate(ServerPlayer player, GuideNetwork.GuideUpdateC2S msg)
    {
        if (player == null || msg == null || msg.action() == null) return;
        if (!GuideNetwork.remoteSupports(player.connection.connection)) return;
        GuideProgressKey key;
        try
        {
            key = new GuideProgressKey(msg.packId(), msg.guideId(), msg.guideVersion());
        }
        catch (IllegalArgumentException e)
        {
            ChemicalMod.LOGGER.debug("guide update dropped: invalid key ({})", e.getMessage());
            return;
        }
        if (!RATE.tryAcquire(player.getUUID(), System.nanoTime()))
        {
            ChemicalMod.LOGGER.debug("guide update rate-limited for {}", player.getUUID());
            sendAck(player, key, GuideAckStatus.INVALID, GuideProgressEntry.EMPTY);
            return;
        }

        GuideCatalog catalog = catalog();
        GuideCatalog.Authorization auth = catalog.authorize(key);
        if (auth.status() != GuideAckStatus.OK)
        {
            ChemicalMod.LOGGER.debug("guide update rejected ({}) for {}", auth.status(), key);
            sendAck(player, key, auth.status(), GuideProgressEntry.EMPTY);
            return;
        }

        LoadedData loaded = load(player);
        GuideProgressModel model = loaded.model();
        if (model.isReadOnly())
        {
            // future/corrupt player tag: never overwrite it
            sendAck(player, key, GuideAckStatus.INVALID, GuideProgressEntry.EMPTY);
            return;
        }
        GuideProgressModel.ApplyResult result = model.apply(key, auth.pageCount(),
                msg.baseRevision(), msg.opId(), msg.action(), msg.lastPage(),
                msg.completed(), msg.skipped());
        if (result.changed()) save(player, model);
        sendAck(player, key, result.status(), result.entry());
    }

    // ------------------------------------------------------------- legacy import

    /** Handles the one-time upload of legacy client-local progress. */
    public static void handleLegacyImport(ServerPlayer player, GuideNetwork.GuideLegacyImportC2S msg)
    {
        if (player == null || msg == null || !msg.valid()) return;
        if (!GuideNetwork.remoteSupports(player.connection.connection)) return;
        if (!RATE.tryAcquire(player.getUUID(), System.nanoTime()))
        {
            ChemicalMod.LOGGER.debug("guide legacy import rate-limited for {}", player.getUUID());
            sendImportAck(player, false, false, 0, 0);
            return;
        }

        LoadedData loaded = load(player);
        GuideProgressModel model = loaded.model();
        GuideCatalog catalog = catalog();
        if (!legacyImportEnabled || model.isReadOnly()
                || catalog.state() != GuideState.AVAILABLE)
        {
            sendImportAck(player, false, false, 0, 0);
            sendSnapshot(player, catalog, model);
            return;
        }
        if (model.legacyImportDone())
        {
            sendImportAck(player, true, true, 0, 0);
            sendSnapshot(player, catalog, model);
            return;
        }

        List<GuideProgressModel.LegacyEntry> candidates = new ArrayList<>();
        int skipped = 0;
        for (GuideNetwork.GuideLegacyImportC2S.Entry raw : msg.entries())
        {
            if (raw == null)
            {
                skipped++;
                continue;
            }
            try
            {
                GuideProgressKey key = new GuideProgressKey(
                        raw.packId(), raw.guideId(), raw.guideVersion());
                GuideCatalog.Authorization auth = catalog.authorize(key);
                if (auth.status() != GuideAckStatus.OK
                        || raw.lastPage() < 0 || raw.lastPage() >= auth.pageCount())
                {
                    skipped++;
                    continue;
                }
                candidates.add(new GuideProgressModel.LegacyEntry(
                        key, raw.lastPage(), raw.completed(), raw.skipped()));
            }
            catch (IllegalArgumentException e)
            {
                skipped++;
            }
        }
        if (candidates.isEmpty())
        {
            // nothing importable: leave the one-time marker open for a later
            // login with matching content, but report the attempt
            sendImportAck(player, true, false, 0, skipped);
            sendSnapshot(player, catalog, model);
            return;
        }
        GuideProgressModel.ImportResult result = model.importLegacy(candidates);
        if (result.changed()) save(player, model);
        sendImportAck(player, true, result.alreadyDone(), result.imported(),
                skipped + result.skipped());
        sendSnapshot(player, catalog, model);
    }

    // ------------------------------------------------------------- storage

    private record LoadedData(GuideProgressModel model)
    {
    }

    /**
     * Loads the player's guide compound. Missing data starts empty and does not
     * create the tag; a readable legacy/migrated copy is committed additively,
     * while a corrupt/future tag is reported read-only and left untouched.
     */
    static LoadedData load(ServerPlayer player)
    {
        CompoundTag persistent = player.getPersistentData();
        Tag parentTag = persistent.get(PARENT);
        if (parentTag != null && !(parentTag instanceof CompoundTag))
            return unreadable();
        CompoundTag parent = parentTag instanceof CompoundTag compound ? compound : null;
        Tag guideTag = parent == null ? null : parent.get(TAG);
        if (guideTag != null && !(guideTag instanceof CompoundTag))
            return unreadable();
        if (!(guideTag instanceof CompoundTag raw) || raw.isEmpty())
            return new LoadedData(new GuideProgressModel());

        GuideProgressNbt.Loaded loaded = GuideProgressNbt.load(raw);
        if (loaded.tagToCommit() != null)
        {
            if (parent == null)
            {
                parent = new CompoundTag();
                persistent.put(PARENT, parent);
            }
            parent.put(TAG, loaded.tagToCommit());
        }
        return new LoadedData(loaded.model());
    }

    /** Writes the model back into the additive player compound. */
    static void save(ServerPlayer player, GuideProgressModel model)
    {
        if (player == null || model == null || model.isReadOnly()) return;
        CompoundTag persistent = player.getPersistentData();
        CompoundTag parent;
        if (persistent.get(PARENT) instanceof CompoundTag compound)
            parent = compound;
        else
        {
            parent = new CompoundTag();
            persistent.put(PARENT, parent);
        }
        parent.put(TAG, GuideProgressNbt.encode(model));
    }

    private static LoadedData unreadable()
    {
        GuideProgressModel model = new GuideProgressModel();
        model.markReadOnly();
        return new LoadedData(model);
    }

    // ------------------------------------------------------------- send helpers

    private static void sendSnapshot(ServerPlayer player, GuideCatalog catalog,
                                     GuideProgressModel model)
    {
        List<GuideNetwork.GuideSnapshotS2C.Entry> entries = new ArrayList<>();
        for (Map.Entry<GuideProgressKey, GuideProgressEntry> item : model.entries().entrySet())
        {
            GuideProgressKey key = item.getKey();
            if (!catalog.contains(key)) continue;
            GuideProgressEntry entry = item.getValue();
            int pageCount = catalog.pageCount(key);
            int lastPage = Math.max(0, Math.min(entry.lastPage(), pageCount - 1));
            entries.add(new GuideNetwork.GuideSnapshotS2C.Entry(
                    key.packId(), key.guideId(), key.guideVersion(), entry.revision(),
                    lastPage, entry.completed(), entry.skipped()));
        }
        GuideNetwork.sendSnapshot(player, new GuideNetwork.GuideSnapshotS2C(
                GuideNetwork.PROTOCOL_VERSION, entries));
    }

    private static void sendAck(ServerPlayer player, GuideProgressKey key,
                                GuideAckStatus status, GuideProgressEntry entry)
    {
        GuideNetwork.sendAck(player, new GuideNetwork.GuideAckS2C(
                GuideNetwork.PROTOCOL_VERSION, key.packId(), key.guideId(), key.guideVersion(),
                status, entry.revision(), entry.lastPage(), entry.completed(), entry.skipped()));
    }

    private static void sendImportAck(ServerPlayer player, boolean allowed,
                                      boolean alreadyImported, int imported, int skipped)
    {
        GuideNetwork.sendLegacyImportAck(player, new GuideNetwork.GuideLegacyImportAckS2C(
                GuideNetwork.PROTOCOL_VERSION, allowed, alreadyImported, imported, skipped));
    }
}
