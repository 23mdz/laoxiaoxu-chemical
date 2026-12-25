package com.chemical.content;

import com.chemical.chemistry.ionic.IonicRegistry;
import com.chemical.core.electrolyte.IonicDescriptor;
import com.chemical.core.reaction.sandbox.ReactionTemplate;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Runtime registry of the schema 3 and schema 4 content kinds (P4.4-2).
 *
 * <p>Whereas {@link ContentPackRegistry} is a read-only snapshot of the most
 * recently applied pack, this registry owns the <em>effective</em> runtime
 * state that consumers use:</p>
 *
 * <ul>
 *   <li>{@code sandbox_templates}: the built-in templates stay owned by
 *       {@code VesselSandboxRunner}; it layers these pack templates on top by
 *       id (a pack template with a built-in id replaces it, a new id is
 *       appended in application order).</li>
 *   <li>{@code electrolytes}: published as the {@link IonicRegistry} overlay,
 *       so the effective ionic catalog contains them and a pack cannot
 *       redeclare a bundled id.</li>
 *   <li>{@code chains}: kept for runtime queries (command/diagnostic/test); a
 *       chain always exposes its ordered step ids through
 *       {@link #chainSteps(String)} and {@link #describeChains()}.</li>
 *   <li>{@code guides}: read-only player guides merged across applied packs and
 *       queried by a command/diagnostic or the client guide screen; guides
 *       carry no progress, trigger or network state.</li>
 * </ul>
 *
 * <p>Gameplay installation ({@link #installGameplay(ContentPack)}) is atomic:
 * every duplicate check runs before anything is published, and an exception
 * leaves the previous state (and the ionic catalog) untouched; the caller
 * {@link ContentPack#apply()} then rolls its substance/reaction registrations
 * back. P2a: guides are installed by the independent
 * {@link #installGuides(ContentPack)} sub-transaction, which never rolls
 * gameplay back. Across packs gameplay ids and guide ids are unique, while
 * re-applying the same pack directory replaces that pack's own contribution
 * (the hot-reload path re-runs the loader).</p>
 *
 * <p>The registry notices a full ionic-catalog load ({@link IonicRegistry#loadBuiltin()}
 * or {@link IonicRegistry#loadDirectory(Path)}) through {@link IonicRegistry#generation()}
 * and forgets the pack contributions, so a data reload re-applies the packs on
 * top of a fresh catalog. {@link #reset()} is the explicit test/reload hook.</p>
 */
public final class ContentPackRuntime
{
    /**
     * Sandbox templates, electrolytes, chains and guides contributed by one
     * applied pack, keyed by id. A pack with none of this content is not tracked.
     */
    private record PackContent(Map<String, ReactionTemplate> sandboxTemplates,
                               Map<String, IonicDescriptor> electrolytes,
                               Map<String, ContentPackChain> chains,
                               Map<String, ContentPackGuide> guides,
                               PackIdentity identity)
    {
        PackContent
        {
            sandboxTemplates = immutableMap(sandboxTemplates);
            electrolytes = immutableMap(electrolytes);
            chains = immutableMap(chains);
            guides = immutableMap(guides);
            if (identity == null) throw new IllegalArgumentException("pack identity is required");
        }
    }

    /**
     * P2a guide-partition bookkeeping for one pack: whether it declared a
     * guides section, whether that partition was rejected, the ids it declared
     * and the manifest ids it asked to disable. Kept even when no guide was
     * installed so the client can tell "guide system present, nothing usable"
     * apart from an old environment without a guide system.
     */
    private record GuideInfo(boolean declared, boolean rejected,
                             Set<String> declaredIds, Set<String> disabledIds)
    {
        GuideInfo
        {
            declaredIds = Set.copyOf(declaredIds == null ? Set.of() : declaredIds);
            disabledIds = Set.copyOf(disabledIds == null ? Set.of() : disabledIds);
        }
    }

    /**
     * P2b: one enabled guide together with the identity of the pack that
     * contributed it. The server progress key is {@code (pack_id, guide_id,
     * guide_version)} (ADR-001 D6); the plain guide list does not carry its
     * owning pack, so the sync layer reads this view instead.
     */
    public record InstalledGuide(PackIdentity identity, ContentPackGuide guide)
    {
        public InstalledGuide
        {
            if (identity == null || guide == null)
                throw new IllegalArgumentException("installed guide requires identity and guide");
        }

        public String packId()
        {
            return identity.packId();
        }
    }

    /** Effective runtime state: pack contributions in application order. */
    private record State(Map<Path, PackContent> packs,
                         Map<Path, GuideInfo> guidePacks,
                         Set<String> rootDisabledIds,
                         long generation, long ionicGeneration)
    {
        State
        {
            packs = Collections.unmodifiableMap(new LinkedHashMap<>(packs));
            guidePacks = Collections.unmodifiableMap(new LinkedHashMap<>(guidePacks));
            rootDisabledIds = Collections.unmodifiableSet(new LinkedHashSet<>(rootDisabledIds));
        }

        static State empty()
        {
            return new State(Map.of(), Map.of(), Set.of(), 0L, -1L);
        }
    }

    private static volatile State current = State.empty();
    /**
     * P3a control plane read from {@code config/chemical/content_packs.json}.
     * It is kept outside {@link State} because it is administrative input, not
     * a pack contribution; snapshots never roll it back. Tests and the loader
     * set it explicitly.
     */
    private static volatile ContentControlPlane controlPlane = ContentControlPlane.defaults();
    /**
     * P3b-5a: bounded text of the most recent failed official-filter switch.
     * Empty after a successful switch. On failure the previous control plane is
     * kept and every active-view filter is rolled back, so a bad switch can
     * never leave a half-filtered active view.
     */
    private static volatile String controlPlaneSwitchError = "";
    /**
     * P3a: pack ids disabled by the control plane whose manifest declares a
     * guides section. Their content is not loaded, but the environment still
     * counts as guide-capable so "official pack disabled" resolves to EMPTY
     * instead of the legacy {@code GuideScreen} fallback.
     */
    private static volatile Set<String> disabledPackGuideDeclarations = Set.of();

    private ContentPackRuntime()
    {
    }

    /**
     * P3a: replaces the active control plane. The loader calls this after
     * reading {@code config/chemical/content_packs.json}; tests call it
     * directly. Only the guide-relevant fields change the runtime generation
     * (so a server hello/snapshot is refreshed); pack selection is applied by
     * the loader's plan.
     *
     * <p>P3b-5a: also applies {@code disabled_packs:
     * ["chemical_official"]} to the three active-view filters before adopting
     * the plane. Application is all-or-nothing; on failure every filter is
     * rolled back, the previous control plane is kept and
     * {@link #controlPlaneSwitchError()} records a bounded reason.</p>
     */
    public static synchronized void setControlPlane(ContentControlPlane plane)
    {
        ContentControlPlane next = plane == null ? ContentControlPlane.defaults() : plane;
        // P3b-5a: the official active-view switch is all-or-nothing. If any
        // filter cannot be installed, roll the filters back and keep the
        // previous control plane so availability, guides and active views stay
        // consistent.
        if (!OfficialContentGate.apply(next))
        {
            controlPlaneSwitchError = OfficialContentGate.lastApplyError();
            return;
        }
        controlPlaneSwitchError = "";
        ContentControlPlane previous = controlPlane;
        controlPlane = next;
        boolean changed = !previous.disabledPacks().equals(next.disabledPacks())
                || !previous.disabledGuides().equals(next.disabledGuides())
                || previous.guideEnabled() != next.guideEnabled();
        if (changed)
        {
            State state = current;
            current = new State(state.packs(), state.guidePacks(), state.rootDisabledIds(),
                    state.generation() + 1, state.ionicGeneration());
        }
    }

    /** The active control plane (defaults when no file was read). */
    public static ContentControlPlane controlPlane()
    {
        return controlPlane;
    }

    /**
     * P3b-5a: bounded text of the last failed official-filter switch; empty
     * when the last switch applied (or none failed yet).
     */
    public static String controlPlaneSwitchError()
    {
        return controlPlaneSwitchError;
    }

    /**
     * P3b-5a: true when the control plane disables the bundled official pack
     * ({@code disabled_packs: ["chemical_official"]}). The guide launcher uses
     * this so an explicit official-content disable wins over the legacy
     * GuideScreen fallback instead of showing the old official manual.
     */
    public static boolean officialContentDisabled()
    {
        ContentControlPlane plane = controlPlane;
        return plane != null && plane.isPackDisabled(PackIdentity.BASE_OFFICIAL_ID);
    }

    /** P3a: true when the control plane enables the guide system (default). */
    public static boolean guideSystemEnabled()
    {
        return controlPlane.guideEnabled();
    }

    /**
     * P3a: records which control-plane-disabled packs declare guides. Called by
     * the loader's plan phase; replacing the set bumps the generation when it
     * changes.
     */
    public static synchronized void setDisabledPackGuideDeclarations(Collection<String> packIds)
    {
        Set<String> next = new LinkedHashSet<>();
        if (packIds != null)
            for (String id : packIds)
                if (id != null && !id.isBlank()) next.add(id.trim());
        Set<String> copy = Set.copyOf(next);
        if (copy.equals(disabledPackGuideDeclarations)) return;
        disabledPackGuideDeclarations = copy;
        State state = current;
        current = new State(state.packs(), state.guidePacks(), state.rootDisabledIds(),
                state.generation() + 1, state.ionicGeneration());
    }

    /** P3a: pack ids of disabled packs whose manifest declared guides. */
    public static Set<String> disabledPackGuideDeclarations()
    {
        return disabledPackGuideDeclarations;
    }

    /**
     * Pack sandbox templates applied at runtime, keyed by id, in application
     * order. The built-in templates are not included; the runner overlays this
     * map on top of them.
     */
    public static synchronized Map<String, ReactionTemplate> sandboxTemplates()
    {
        syncWithIonicCatalog();
        return mergeTemplates(current);
    }

    /** Pack electrolytes published to {@link IonicRegistry}, keyed by id. */
    public static synchronized Map<String, IonicDescriptor> electrolytes()
    {
        syncWithIonicCatalog();
        Map<String, IonicDescriptor> merged = new LinkedHashMap<>();
        for (PackContent content : current.packs().values())
            merged.putAll(content.electrolytes());
        return Collections.unmodifiableMap(merged);
    }

    /** Applied chains in application order. */
    public static synchronized List<ContentPackChain> chains()
    {
        syncWithIonicCatalog();
        Map<String, ContentPackChain> merged = new LinkedHashMap<>();
        for (PackContent content : current.packs().values())
            merged.putAll(content.chains());
        return List.copyOf(merged.values());
    }

    /** One applied chain by id; empty when no such chain is installed. */
    public static synchronized Optional<ContentPackChain> findChain(String chainId)
    {
        if (chainId == null || chainId.isBlank()) return Optional.empty();
        syncWithIonicCatalog();
        for (PackContent content : current.packs().values())
        {
            ContentPackChain chain = content.chains().get(chainId);
            if (chain != null) return Optional.of(chain);
        }
        return Optional.empty();
    }

    /** Applied read-only guides in application order. */
    public static synchronized List<ContentPackGuide> guides()
    {
        syncWithIonicCatalog();
        if (!controlPlane.guideEnabled()) return List.of();
        return mergeGuides(current, disabledIds(current), true);
    }

    /**
     * P3a: the server-authoritative display view. It ignores the local control
     * plane's pack/guide switches (and lets the server hello decide) while
     * still applying manifest-level guide disable/removal. Client code uses it
     * only when a server guide state is already known, so a client-local
     * {@code guide.enabled=false}, {@code disabled_guides} or disabled
     * official pack cannot hide guides the server announced as AVAILABLE.
     */
    public static synchronized List<ContentPackGuide> guidesIgnoringControlPlane()
    {
        syncWithIonicCatalog();
        return mergeGuides(current, manifestDisabledIds(current), false);
    }

    /**
     * P2b: enabled guides with their pack identity, in application order. This
     * is the server's authoritative enabled-guide catalog for progress
     * authorization and hello messages; disabled guides are absent.
     */
    public static synchronized List<InstalledGuide> installedGuides()
    {
        syncWithIonicCatalog();
        if (!controlPlane.guideEnabled()) return List.of();
        return mergeInstalledGuides(current, disabledIds(current), true);
    }

    /**
     * P3a: same as {@link #installedGuides()} but ignores the local control
     * plane's guide switches. Used by the client only while a server guide
     * state is authoritative (for example the one-time legacy import).
     */
    public static synchronized List<InstalledGuide> installedGuidesIgnoringControlPlane()
    {
        syncWithIonicCatalog();
        return mergeInstalledGuides(current, manifestDisabledIds(current), false);
    }

    /**
     * P2b: every guide id declared by a loaded pack (installed, rejected or
     * explicitly disabled). Used to tell "disabled guide" from "unknown guide"
     * without consulting client state.
     */
    public static synchronized Set<String> guideDeclaredIds()
    {
        syncWithIonicCatalog();
        Set<String> declared = new LinkedHashSet<>();
        for (GuideInfo info : current.guidePacks().values()) declared.addAll(info.declaredIds());
        for (PackContent content : current.packs().values()) declared.addAll(content.guides().keySet());
        return Set.copyOf(declared);
    }

    /**
     * P2b: declared guide ids covered by a manifest {@code disabled}/{@code
     * removed} list. Other content ids in the same lists are not reported.
     */
    public static synchronized Set<String> guideDisabledIds()
    {
        syncWithIonicCatalog();
        Set<String> declared = new LinkedHashSet<>();
        for (GuideInfo info : current.guidePacks().values()) declared.addAll(info.declaredIds());
        for (PackContent content : current.packs().values()) declared.addAll(content.guides().keySet());
        Set<String> disabled = disabledIds(current);
        disabled.retainAll(declared);
        return Set.copyOf(disabled);
    }

    /** P2b: whether one guide id was explicitly disabled by a manifest list. */
    public static synchronized boolean isGuideDisabled(String guideId)
    {
        if (guideId == null || guideId.isBlank()) return false;
        return guideDisabledIds().contains(guideId.trim());
    }

    /** One applied guide by id; empty when no such guide is installed. */
    public static synchronized Optional<ContentPackGuide> findGuide(String guideId)
    {
        if (guideId == null || guideId.isBlank()) return Optional.empty();
        syncWithIonicCatalog();
        if (!controlPlane.guideEnabled()) return Optional.empty();
        if (disabledIds(current).contains(guideId.trim())) return Optional.empty();
        String normalized = guideId.trim();
        for (PackContent content : current.packs().values())
        {
            if (officialPackDisabledByControlPlane(content.identity())) continue;
            ContentPackGuide guide = content.guides().get(normalized);
            if (guide != null) return Optional.of(guide);
        }
        return Optional.empty();
    }

    /**
     * P2a: true when at least one loaded pack declared a guides content section
     * (even when the partition was rejected or every guide was disabled). The
     * client uses this to distinguish a new environment with no usable guides
     * from an old environment that never had the guide system.
     */
    public static synchronized boolean guideDeclared()
    {
        syncWithIonicCatalog();
        // P3b-5a: the bundled build declares the official guide. Disabling the
        // official pack is an explicit new-environment state (EMPTY), never the
        // legacy GuideScreen fallback, even before/without a reload.
        if (officialContentDisabled()) return true;
        if (!disabledPackGuideDeclarations.isEmpty()) return true;
        for (GuideInfo info : current.guidePacks().values())
            if (info.declared()) return true;
        for (PackContent content : current.packs().values())
            if (!content.guides().isEmpty()) return true;
        return false;
    }

    /** P2a: true when some pack's guides partition was rejected. */
    public static synchronized boolean guideRejected()
    {
        syncWithIonicCatalog();
        for (GuideInfo info : current.guidePacks().values())
            if (info.rejected()) return true;
        return false;
    }

    /**
     * P2a: true when an existing manifest's {@code disabled}/{@code removed}
     * list names a declared guide id, i.e. an explicit guide disable signal.
     */
    public static synchronized boolean guideDisabledSignal()
    {
        syncWithIonicCatalog();
        Set<String> disabled = disabledIds(current);
        if (disabled.isEmpty()) return false;
        for (GuideInfo info : current.guidePacks().values())
            for (String id : info.declaredIds())
                if (disabled.contains(id)) return true;
        for (PackContent content : current.packs().values())
            for (String id : content.guides().keySet())
                if (disabled.contains(id)) return true;
        return false;
    }

    /** Ordered step ids of one applied chain; empty when the chain is unknown. */
    public static Optional<List<String>> chainSteps(String chainId)
    {
        return findChain(chainId).map(ContentPackChain::steps);
    }

    /**
     * Command/diagnostic query: one line per applied chain with the target, the
     * raw materials and the ordered steps, e.g.
     * {@code "chain p4_chain target=water raw=[water] steps=[a, b]"}.
     * Empty when no chain is installed.
     */
    public static synchronized List<String> describeChains()
    {
        return chains().stream().map(ContentPackChain::summary).toList();
    }

    /** Runtime revision; changes whenever the runner has to rebuild its template view. */
    public static long generation()
    {
        return current.generation();
    }

    /** Whether the pack directory (normalized internally) is installed at runtime. */
    public static synchronized boolean isApplied(Path directory)
    {
        if (directory == null) return false;
        syncWithIonicCatalog();
        return current.packs().containsKey(directory.toAbsolutePath().normalize());
    }

    /**
     * Resolved identity of an applied pack that contributed schema 3/4 runtime
     * content; empty when no such pack is installed at that directory.
     */
    public static synchronized Optional<PackIdentity> identityOf(Path directory)
    {
        if (directory == null) return Optional.empty();
        syncWithIonicCatalog();
        PackContent content = current.packs().get(directory.toAbsolutePath().normalize());
        return content == null ? Optional.empty() : Optional.of(content.identity());
    }

    /**
     * Installs one validated pack's gameplay (schema 3) runtime content
     * atomically. P2a: guides are installed by the independent
     * {@link #installGuides(ContentPack)} sub-transaction.
     *
     * <p>Duplicate template/chain/electrolyte ids against other packs and
     * electrolyte ids that would shadow the bundled catalog are rejected before
     * anything is published; a failure therefore leaves the previous snapshot
     * and the ionic catalog unchanged. Re-installing the same pack directory
     * replaces that pack's contribution instead of duplicating it.</p>
     *
     * @throws IllegalArgumentException when an id is already installed
     */
    static synchronized void installGameplay(ContentPack pack)
    {
        if (pack == null) throw new IllegalArgumentException("pack is required");
        syncWithIonicCatalog();

        State state = current;
        Path directory = pack.directory() == null ? null : pack.directory().toAbsolutePath().normalize();
        Map<Path, PackContent> packs = new LinkedHashMap<>(state.packs());
        Map<Path, GuideInfo> guidePacks = new LinkedHashMap<>(state.guidePacks());
        if (directory != null)
        {
            packs.remove(directory);
            guidePacks.remove(directory);
        }

        Map<String, ReactionTemplate> templates = new LinkedHashMap<>();
        for (ReactionTemplate template : pack.sandboxTemplates())
            templates.put(template.id(), template);
        Map<String, ContentPackChain> chains = new LinkedHashMap<>();
        for (ContentPackChain chain : pack.chains()) chains.put(chain.id(), chain);
        Map<String, IonicDescriptor> electrolytes = new LinkedHashMap<>();
        for (IonicDescriptor descriptor : pack.electrolytes())
            electrolytes.put(descriptor.id().value(), descriptor);

        for (Map.Entry<Path, PackContent> entry : packs.entrySet())
        {
            PackContent other = entry.getValue();
            for (String id : templates.keySet())
                if (other.sandboxTemplates().containsKey(id))
                    throw duplicate("sandbox template", id, entry.getKey());
            for (String id : chains.keySet())
                if (other.chains().containsKey(id))
                    throw duplicate("chain", id, entry.getKey());
            for (String id : electrolytes.keySet())
                if (other.electrolytes().containsKey(id))
                    throw duplicate("electrolyte", id, entry.getKey());
        }

        Map<String, IonicDescriptor> overlay = new LinkedHashMap<>();
        for (PackContent content : packs.values()) overlay.putAll(content.electrolytes());
        overlay.putAll(electrolytes);
        if (!samePublished(overlay))
            // setPublished validates before swapping, so a failure leaves the
            // catalog untouched; the runtime snapshot is not touched either.
            IonicRegistry.setPublished(overlay.values());

        boolean hasContent = !templates.isEmpty() || !chains.isEmpty() || !electrolytes.isEmpty();
        if (directory != null && hasContent)
            packs.put(directory, new PackContent(templates, electrolytes, chains, Map.of(),
                    pack.identity()));

        boolean changed = !packs.equals(state.packs()) || !guidePacks.equals(state.guidePacks());
        current = new State(packs, guidePacks, state.rootDisabledIds(),
                changed ? state.generation() + 1 : state.generation(), IonicRegistry.generation());
    }

    /**
     * P2a: installs one pack's guides as an independent sub-transaction.
     *
     * <p>The guide partition is all-or-nothing per pack: a bad guide document,
     * a duplicate guide id inside the pack or a guide id already installed by
     * another pack rejects the whole guides partition while leaving gameplay
     * (and every other pack) untouched. Explicitly disabled guide ids are
     * skipped with a warning. The returned result never rolls gameplay back.</p>
     */
    static synchronized GuideInstallResult installGuides(ContentPack pack)
    {
        if (pack == null)
            return new GuideInstallResult(false, 0, List.of(), List.of("pack is required"));
        syncWithIonicCatalog();

        State state = current;
        Path directory = pack.directory() == null ? null : pack.directory().toAbsolutePath().normalize();
        Map<Path, PackContent> packs = new LinkedHashMap<>(state.packs());
        Map<Path, GuideInfo> guidePacks = new LinkedHashMap<>(state.guidePacks());

        // P3a: core ids in a manifest disabled/removed list are diagnostic-only.
        CoreContent.Filtered manifestFilter = CoreContent.filter(pack.manifest().allIds());
        Set<String> manifestIds = new LinkedHashSet<>(manifestFilter.ids());
        Set<String> disabled = disabledIds(state);
        disabled.addAll(manifestIds);
        boolean declared = pack.guideDeclared();
        Set<String> declaredIds = new LinkedHashSet<>(pack.declaredGuideIds());
        for (ContentPackGuide guide : pack.guides()) declaredIds.add(guide.id());

        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        if (!manifestFilter.protectedIds().isEmpty())
            warnings.add(CoreContent.diagnostic(
                    "content pack '" + pack.identity().packId() + "' manifest disabled/removed",
                    manifestFilter.protectedIds()));
        boolean rejected = !pack.guideProblems().isEmpty();
        if (rejected) errors.addAll(pack.guideProblems());

        List<ContentPackGuide> candidates = new ArrayList<>();
        if (declared)
        {
            for (ContentPackGuide guide : pack.guides())
            {
                if (disabled.contains(guide.id()))
                {
                    warnings.add("guide '" + guide.id()
                            + "' is disabled by a manifest disabled/removed list or the control plane");
                    continue;
                }
                candidates.add(guide);
            }
        }

        if (!rejected)
        {
            Set<String> duplicates = new LinkedHashSet<>();
            for (ContentPackGuide guide : candidates)
            {
                for (Map.Entry<Path, PackContent> entry : packs.entrySet())
                {
                    if (directory != null && directory.equals(entry.getKey())) continue;
                    if (entry.getValue().guides().containsKey(guide.id())
                            && duplicates.add(guide.id()))
                        errors.add("duplicate guide id '" + guide.id()
                                + "' (already installed by content pack " + entry.getKey() + ")");
                }
            }
            if (!duplicates.isEmpty()) rejected = true;
        }
        if (rejected) candidates = List.of();

        if (directory != null)
        {
            Map<String, ContentPackGuide> installed = new LinkedHashMap<>();
            for (ContentPackGuide guide : candidates) installed.put(guide.id(), guide);
            PackContent existing = packs.get(directory);
            if (!installed.isEmpty())
            {
                packs.put(directory, existing == null
                        ? new PackContent(Map.of(), Map.of(), Map.of(), installed, pack.identity())
                        : new PackContent(existing.sandboxTemplates(), existing.electrolytes(),
                                existing.chains(), installed, existing.identity()));
            }
            else if (existing != null && !existing.guides().isEmpty())
            {
                packs.put(directory, new PackContent(existing.sandboxTemplates(),
                        existing.electrolytes(), existing.chains(), Map.of(), existing.identity()));
            }
            PackContent content = packs.get(directory);
            if (content != null && content.guides().isEmpty()
                    && content.sandboxTemplates().isEmpty()
                    && content.electrolytes().isEmpty() && content.chains().isEmpty())
                packs.remove(directory);
            guidePacks.put(directory, new GuideInfo(declared, rejected, declaredIds, manifestIds));
        }

        boolean changed = !packs.equals(state.packs()) || !guidePacks.equals(state.guidePacks());
        current = new State(packs, guidePacks, state.rootDisabledIds(),
                changed ? state.generation() + 1 : state.generation(), IonicRegistry.generation());
        return new GuideInstallResult(!rejected, candidates.size(),
                List.copyOf(warnings), List.copyOf(errors));
    }

    /**
     * P2a: records the disabled/removed ids of a deletion-only manifest. Any id
     * that matches a declared guide id becomes an explicit guide disable signal.
     * This keeps the old deletion-only manifest behaviour and does not touch
     * gameplay content.
     */
    static synchronized void recordDisabledIds(Collection<String> ids)
    {
        if (ids == null || ids.isEmpty()) return;
        // P3a: core ids can never be disabled, even when a caller missed the
        // loader-side filter.
        List<String> effective = CoreContent.filter(ids).ids();
        if (effective.isEmpty()) return;
        syncWithIonicCatalog();
        State state = current;
        Set<String> root = new LinkedHashSet<>(state.rootDisabledIds());
        boolean changed = false;
        for (String id : effective)
            if (id != null && !id.isBlank()) changed |= root.add(id);
        if (!changed) return;
        current = new State(state.packs(), state.guidePacks(), Set.copyOf(root),
                state.generation() + 1, IonicRegistry.generation());
    }

    /**
     * Legacy combined install: gameplay then guides. A rejected guides
     * partition still leaves gameplay installed and throws for the old
     * all-or-nothing contract; {@link ContentPack#apply()} uses the two split
     * methods instead.
     */
    static synchronized void install(ContentPack pack)
    {
        installGameplay(pack);
        GuideInstallResult result = installGuides(pack);
        if (!result.applied())
            throw new IllegalArgumentException(String.join("; ", result.errors()));
    }

    /** Result of the independent guides sub-transaction (P2a). */
    record GuideInstallResult(boolean applied, int installedCount,
                              List<String> warnings, List<String> errors)
    {
    }

    /**
     * Forgets every pack contribution and clears the {@link IonicRegistry}
     * overlay (the bundled catalog is kept). Used by tests and by an explicit
     * reload; the automatic hot-reload reset goes through the ionic catalog
     * generation instead.
     */
    public static synchronized void reset()
    {
        syncWithIonicCatalog();
        State state = current;
        ContentControlPlane previousControl = controlPlane;
        boolean hadGuideControls = previousControl != null
                && (!previousControl.disabledGuides().isEmpty() || !previousControl.guideEnabled());
        boolean hadGuideDeclarations = !disabledPackGuideDeclarations.isEmpty();
        controlPlane = ContentControlPlane.defaults();
        controlPlaneSwitchError = "";
        // P3b-5a: reset is the explicit test/reload hook; the active-view
        // filters go back to the default all-active state with the plane.
        OfficialContentGate.apply(controlPlane);
        disabledPackGuideDeclarations = Set.of();
        if (!samePublished(Map.of())) IonicRegistry.setPublished(List.of());
        boolean had = !state.packs().isEmpty() || !state.guidePacks().isEmpty()
                || !state.rootDisabledIds().isEmpty() || hadGuideControls || hadGuideDeclarations;
        current = new State(Map.of(), Map.of(), Set.of(), had ? state.generation() + 1
                : state.generation(), IonicRegistry.generation());
    }

    /** Opaque snapshot of the runtime pack state (ADR-001 D4/P1b). */
    static final class Snapshot
    {
        private final State state;

        private Snapshot(State state)
        {
            this.state = state;
        }
    }

    /** Captures the current runtime state (after reconciling the ionic catalog). */
    static synchronized Snapshot snapshot()
    {
        syncWithIonicCatalog();
        return new Snapshot(current);
    }

    /**
     * Restores a snapshot taken by {@link #snapshot()}: pack contributions and
     * the ionic overlay both go back to the captured state. Used by the
     * content-pack transaction rollback.
     */
    static synchronized void restore(Snapshot snapshot)
    {
        if (snapshot == null) return;
        State target = snapshot.state;
        State state = current;
        Map<String, IonicDescriptor> overlay = new LinkedHashMap<>();
        for (PackContent content : target.packs().values()) overlay.putAll(content.electrolytes());
        if (!samePublished(overlay)) IonicRegistry.setPublished(overlay.values());
        long generation = target.packs().equals(state.packs())
                && target.guidePacks().equals(state.guidePacks())
                && target.rootDisabledIds().equals(state.rootDisabledIds())
                ? state.generation() : state.generation() + 1;
        current = new State(target.packs(), target.guidePacks(), target.rootDisabledIds(),
                generation, IonicRegistry.generation());
    }

    /**
     * Removes one pack directory's runtime contribution and republishes the
     * remaining electrolyte overlay. Used before applying a replacement version
     * of the same pack; a failure is rolled back by the caller's snapshot.
     */
    static synchronized void uninstall(Path directory)
    {
        if (directory == null) return;
        syncWithIonicCatalog();
        State state = current;
        Path normalized = directory.toAbsolutePath().normalize();
        boolean hadPack = state.packs().containsKey(normalized);
        boolean hadGuide = state.guidePacks().containsKey(normalized);
        if (!hadPack && !hadGuide) return;
        Map<Path, PackContent> packs = new LinkedHashMap<>(state.packs());
        packs.remove(normalized);
        Map<Path, GuideInfo> guidePacks = new LinkedHashMap<>(state.guidePacks());
        guidePacks.remove(normalized);
        Map<String, IonicDescriptor> overlay = new LinkedHashMap<>();
        for (PackContent content : packs.values()) overlay.putAll(content.electrolytes());
        if (!samePublished(overlay)) IonicRegistry.setPublished(overlay.values());
        current = new State(packs, guidePacks, state.rootDisabledIds(),
                state.generation() + 1, IonicRegistry.generation());
    }

    /**
     * Detects an external full reset of the ionic catalog (the hot-reload path
     * calls {@link IonicRegistry#loadBuiltin()}) and drops the pack
     * contributions so the packs can be re-applied on top of the fresh catalog.
     */
    private static void syncWithIonicCatalog()
    {
        long generation = IonicRegistry.generation();
        State state = current;
        if (state.ionicGeneration() < 0L)
        {
            current = new State(state.packs(), state.guidePacks(), state.rootDisabledIds(),
                    state.generation(), generation);
            return;
        }
        if (state.ionicGeneration() == generation) return;
        current = new State(Map.of(), Map.of(), Set.of(), state.generation() + 1, generation);
    }

    /** Union of every explicit disabled/removed manifest id known to the runtime. */
    private static Set<String> disabledIds(State state)
    {
        Set<String> disabled = new LinkedHashSet<>(state.rootDisabledIds());
        for (GuideInfo info : state.guidePacks().values()) disabled.addAll(info.disabledIds());
        ContentControlPlane plane = controlPlane;
        if (plane != null) disabled.addAll(plane.disabledGuides());
        // P3a: a core id can never be disabled through any path.
        return new LinkedHashSet<>(CoreContent.filter(disabled).ids());
    }

    /** Manifest-level disabled ids only, ignoring the control plane's guide switches. */
    private static Set<String> manifestDisabledIds(State state)
    {
        Set<String> disabled = new LinkedHashSet<>(state.rootDisabledIds());
        for (GuideInfo info : state.guidePacks().values()) disabled.addAll(info.disabledIds());
        return new LinkedHashSet<>(CoreContent.filter(disabled).ids());
    }

    private static List<ContentPackGuide> mergeGuides(State state, Set<String> disabled,
                                                      boolean respectDisabledPacks)
    {
        Map<String, ContentPackGuide> merged = new LinkedHashMap<>();
        for (PackContent content : state.packs().values())
        {
            if (respectDisabledPacks && officialPackDisabledByControlPlane(content.identity()))
                continue;
            for (Map.Entry<String, ContentPackGuide> entry : content.guides().entrySet())
                if (!disabled.contains(entry.getKey())) merged.put(entry.getKey(), entry.getValue());
        }
        return List.copyOf(merged.values());
    }

    private static List<InstalledGuide> mergeInstalledGuides(State state, Set<String> disabled,
                                                            boolean respectDisabledPacks)
    {
        Map<String, InstalledGuide> merged = new LinkedHashMap<>();
        for (PackContent content : state.packs().values())
        {
            if (respectDisabledPacks && officialPackDisabledByControlPlane(content.identity()))
                continue;
            for (Map.Entry<String, ContentPackGuide> entry : content.guides().entrySet())
                if (!disabled.contains(entry.getKey()))
                    merged.put(entry.getKey(),
                            new InstalledGuide(content.identity(), entry.getValue()));
        }
        return List.copyOf(merged.values());
    }

    /**
     * P3b-5a: true only when the control plane disables the official
     * {@code chemical_official} pack that contributed this guide. The local
     * (respecting) guide views skip those guides so disabling the official
     * pack resolves to EMPTY instead of a stale guide, while external pack
     * disable semantics stay with the loader plan (unchanged). The
     * server-authoritative ignoring views deliberately do not consult the
     * local control plane.
     */
    private static boolean officialPackDisabledByControlPlane(PackIdentity identity)
    {
        return identity != null
                && PackIdentity.BASE_OFFICIAL_ID.equals(identity.packId())
                && officialContentDisabled();
    }

    private static Map<String, ReactionTemplate> mergeTemplates(State state)
    {
        Map<String, ReactionTemplate> merged = new LinkedHashMap<>();
        for (PackContent content : state.packs().values())
            merged.putAll(content.sandboxTemplates());
        return Collections.unmodifiableMap(merged);
    }

    /** Whether the runtime overlay already equals the given id-keyed overlay. */
    private static boolean samePublished(Map<String, IonicDescriptor> overlay)
    {
        Map<SpeciesId, IonicDescriptor> published = IonicRegistry.published();
        if (published.size() != overlay.size()) return false;
        for (IonicDescriptor descriptor : overlay.values())
            if (!descriptor.equals(published.get(descriptor.id()))) return false;
        return true;
    }

    private static IllegalArgumentException duplicate(String kind, String id, Path packDirectory)
    {
        return new IllegalArgumentException("duplicate " + kind + " id '" + id
                + "' (already installed by content pack " + packDirectory + ")");
    }

    private static <T> Map<String, T> immutableMap(Map<String, T> values)
    {
        if (values == null) return Map.of();
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
}
