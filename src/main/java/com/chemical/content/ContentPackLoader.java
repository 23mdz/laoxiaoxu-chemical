package com.chemical.content;

import com.chemical.ChemicalMod;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Collects {@code content_pack.json} manifests from every loaded mod (mod jar
 * resources) plus {@code config/chemical/content_pack.json}, applies
 * deletion-only manifests, and then loads standalone pack directories
 * (schema 2, see {@link ContentPack}) from:
 *
 * <ul>
 *   <li>{@code config/chemical/contentpacks/<name>/content_pack.json}</li>
 *   <li>the directory of a mod manifest that declares a {@code content} section
 *       (best effort: the mod's resource files are read as sibling files)</li>
 *   <li>the directory of {@code config/chemical/content_pack.json} when that
 *       manifest declares content</li>
 * </ul>
 *
 * <p>Content pack failures are logged and reported; they never throw out of
 * {@link #loadAndApply()} and never leave partially registered content behind
 * (see {@link ContentPack#apply()}). {@link #loadDirectory(Path)} is the same
 * atomic load path without any Minecraft/FML access, used by tests and by the
 * game entry point. Manifests from a schema newer than
 * {@link ContentPackManifest#CURRENT_SCHEMA} are rejected without crashing.</p>
 *
 * <p>P1b: a content manifest's {@code disabled}/{@code removed} list is part of
 * that pack's transaction. It is applied immediately before the pack's own
 * validation/registration and restored when any step fails; a shadowed or
 * conflicting candidate never applies its deletion list. Reloading a pack
 * directory (or a higher-version candidate with the same {@code pack_id})
 * removes the previous contribution only inside a whole-state snapshot, so a
 * failed replacement keeps the previously applied version.</p>
 */
public final class ContentPackLoader
{
    private static ContentPackManifest lastManifest = ContentPackManifest.empty();
    private static ContentPackLoadReport lastReport =
            ContentPackLoadReport.builder("none").build();
    private static ContentPackLoadPlan.Result lastPlan =
            new ContentPackLoadPlan.Result(List.of(), List.of(), List.of());
    /** Packs applied by the game entry point, so a second load call is a no-op until a reload. */
    private static final Map<Path, Set<String>> LOADED_PACKS = new LinkedHashMap<>();
    /**
     * Packs applied through {@link #loadDirectory}, keyed by their normalized
     * directory. A later load of the same pack id (hot reload/version
     * replacement) removes the previous contribution inside a transaction and
     * restores it when the new version fails (ADR-001 D4/P1b).
     */
    private static final Map<Path, AppliedPack> APPLIED = new LinkedHashMap<>();

    private ContentPackLoader()
    {
    }

    public static ContentPackManifest lastManifest()
    {
        return lastManifest;
    }

    /** Report of the most recent {@link #loadAndApply()} or {@link #loadDirectory(Path)} call. */
    public static ContentPackLoadReport lastReport()
    {
        return lastReport;
    }

    /**
     * Identity selection plan of the most recent {@link #loadAndApply()} call:
     * which candidate of each pack id was selected, shadowed, deduplicated or
     * rejected as a conflict. Empty before the first call.
     */
    public static ContentPackLoadPlan.Result lastPlan()
    {
        return lastPlan;
    }

    /**
     * Reads and applies every manifest and content pack; safe to call on every
     * reload. Never throws: failures end up in the returned report and the log.
     */
    public static ContentPackLoadReport loadAndApply()
    {
        ContentPackLoadReport.Builder combined = ContentPackLoadReport.builder("content-packs");
        ContentPackManifest merged = ContentPackManifest.empty();
        lastPlan = new ContentPackLoadPlan.Result(List.of(), List.of(), List.of());
        // P3a: the control plane is administrative input and is read before any
        // candidate is planned. A missing/broken file degrades to defaults; it
        // can never prevent startup.
        ContentControlPlane control = ContentControlPlane.defaults();
        try
        {
            Path controlFile = FMLPaths.CONFIGDIR.get().resolve("chemical")
                    .resolve(ContentControlPlane.FILE_NAME);
            control = ContentControlPlane.read(controlFile);
        }
        catch (RuntimeException | LinkageError e)
        {
            combined.warning("control plane: cannot resolve config path: " + e);
        }
        boolean officialBefore = ContentPackRuntime.officialContentDisabled();
        ContentPackRuntime.setControlPlane(control);
        boolean officialAfter = ContentPackRuntime.officialContentDisabled();
        if (officialBefore != officialAfter)
            reloadServerResourcesForOfficialSwitch(combined);
        String switchError = ContentPackRuntime.controlPlaneSwitchError();
        if (!switchError.isEmpty())
        {
            // P3b-5a: the official active-view switch is all-or-nothing; on
            // failure the previous control plane and active view were kept.
            ChemicalMod.LOGGER.warn("Content control plane: cannot apply the official content"
                    + " switch (previous control plane kept): {}", switchError);
            combined.warning("control plane: cannot apply the official content switch"
                    + " (previous control plane kept): " + switchError);
        }
        ContentPackRuntime.setDisabledPackGuideDeclarations(List.of());
        for (String diagnostic : control.diagnostics())
        {
            ChemicalMod.LOGGER.warn("Content control plane: {}", diagnostic);
            combined.warning("control plane: " + diagnostic);
        }
        if (!control.disabledPacks().isEmpty() || !control.disabledGuides().isEmpty()
                || !control.guideEnabled())
            ChemicalMod.LOGGER.info("Content control plane: disabled packs={}, disabled guides={},"
                            + " guide.enabled={}", control.disabledPacks(), control.disabledGuides(),
                    control.guideEnabled());
        Set<Path> seen = new LinkedHashSet<>();
        Map<Path, PackDir> manifestDirs = new LinkedHashMap<>();
        List<ContentPackManifest> deletionOnly = new ArrayList<>();
        try
        {
            for (var mod : ModList.get().getMods())
            {
                IModFileInfo info = mod.getOwningFile();
                if (info == null) continue;
                Path dir = info.getFile().findResource("data", "chemical");
                if (dir == null) continue;
                Path manifest = dir.resolve("content_pack.json");
                if (!Files.isRegularFile(manifest) || !seen.add(manifest)) continue;
                ContentPackManifest read = read(manifest, combined);
                merged = ContentPackManifest.merge(merged, read);
                if (read.hasContent())
                {
                    // The manifest and all payload paths are relative to
                    // data/chemical (P3a fix: the P1a change passed the parent
                    // data/ directory, so the built-in and mod packs were never
                    // discoverable in a real game).
                    Path packDir = dir;
                    String modId = mod.getModId();
                    PackIdentity.Source source = ChemicalMod.MODID.equals(modId)
                            ? PackIdentity.Source.BASE_OFFICIAL : PackIdentity.Source.MOD_JAR;
                    manifestDirs.put(packDir.toAbsolutePath().normalize(),
                            new PackDir(packDir, source, modId));
                }
                else if (!read.hasContent())
                {
                    // Deletion-only manifests have no own content transaction:
                    // keep their old semantics (apply their list before packs)
                    // while content manifests apply their deletions inside
                    // loadDirectory, so a rejected pack never deletes content.
                    deletionOnly.add(read);
                }
            }
            Path configDir = FMLPaths.CONFIGDIR.get().resolve("chemical");
            Path config = configDir.resolve("content_pack.json");
            if (Files.isRegularFile(config))
            {
                ContentPackManifest read = read(config, combined);
                merged = ContentPackManifest.merge(merged, read);
                if (read.hasContent())
                    manifestDirs.put(configDir.toAbsolutePath().normalize(),
                            new PackDir(configDir, PackIdentity.Source.CONFIG_ROOT, null));
                else
                    deletionOnly.add(read);
            }
            lastManifest = merged;
            combined.schemaVersion(merged.schemaVersion());
            for (ContentPackManifest manifest : deletionOnly)
            {
                // P3a: core ids are protected; only effective ids are removed.
                CoreContent.Filtered filtered = CoreContent.filter(manifest.allIds());
                apply(manifest, combined);
                for (String id : filtered.ids()) combined.removed(id);
            }

            Path packsDir = configDir.resolve("contentpacks");
            List<PackDir> candidates = new ArrayList<>();
            if (Files.isDirectory(packsDir))
            {
                try (Stream<Path> children = Files.list(packsDir))
                {
                    for (Path packDir : children.filter(Files::isDirectory).sorted().toList())
                        candidates.add(new PackDir(packDir, PackIdentity.Source.CONFIG_PACK, null));
                }
                catch (IOException e)
                {
                    combined.error("cannot list content pack directory " + packsDir + ": " + e);
                }
            }
            candidates.addAll(manifestDirs.values());
            loadCandidates(candidates, combined);

            if (!combined.hasErrors())
                ChemicalMod.LOGGER.info("Content pack: {} ids disabled/removed (schema {}, {} content pack(s))",
                        CoreContent.filter(merged.allIds()).ids().size(), merged.schemaVersion(),
                        LOADED_PACKS.size());
            else
                ChemicalMod.LOGGER.warn("Content packs loaded with problems: {}", combined.build().summary());
        }
        catch (Exception | LinkageError e)
        {
            ChemicalMod.LOGGER.error("Bad content pack manifest", e);
            combined.error("content pack loading failed: " + e);
        }
        lastReport = combined.build();
        return lastReport;
    }

    /**
     * P3b-5b: recipes and loot tables are loaded by the server's datapack reload
     * path, not by this loader. When the official-pack switch changes on a live
     * server, re-run that reload so the recipe listener and the loot-table load
     * hook recompute their entries from the new control plane and connected
     * clients receive the updated recipe packet. There is no server yet during
     * mod construction; the first server resource load after that already reads
     * the new control plane on its own.
     */
    private static void reloadServerResourcesForOfficialSwitch(ContentPackLoadReport.Builder combined)
    {
        MinecraftServer server;
        try
        {
            server = ServerLifecycleHooks.getCurrentServer();
        }
        catch (RuntimeException | LinkageError e)
        {
            server = null;
        }
        if (server == null) return;
        try
        {
            ChemicalMod.LOGGER.info("Content control plane: official content switch changed;"
                    + " reloading server data so official recipes and loot tables follow");
            server.reloadResources(server.getPackRepository().getSelectedIds());
        }
        catch (RuntimeException | LinkageError e)
        {
            ChemicalMod.LOGGER.warn("Content control plane: cannot reload server data after the"
                    + " official content switch: {}", e.toString());
            combined.warning("control plane: cannot reload server data after the official"
                    + " content switch: " + e);
        }
    }

    /**
     * Probes every candidate, runs the identity selection plan and loads only
     * the selected candidates. A candidate that is shadowed, deduplicated or in
     * conflict is never loaded (its manifest deletions stay unapplied).
     */
    private static void loadCandidates(List<PackDir> candidates,
                                       ContentPackLoadReport.Builder combined)
    {
        Set<Path> planned = new LinkedHashSet<>();
        List<ContentPackLoadPlan.Candidate> probes = new ArrayList<>();
        for (PackDir candidate : candidates)
        {
            Path normalized = candidate.directory().toAbsolutePath().normalize();
            if (!Files.isRegularFile(normalized.resolve("content_pack.json"))) continue;
            try
            {
                probes.add(ContentPackLoadPlan.probe(normalized, candidate.source(),
                        candidate.sourceName()));
                planned.add(normalized);
            }
            catch (RuntimeException | LinkageError e)
            {
                // The normal load path reports the same manifest/content problem.
            }
        }
        ContentPackLoadPlan.Result plan = ContentPackLoadPlan.plan(probes,
                ContentPackRuntime.controlPlane().disabledPacks());
        lastPlan = plan;
        for (String warning : plan.warnings()) combined.warning(warning);
        for (String error : plan.errors()) combined.error(error);
        // P3a: a pack disabled by the control plane is not loaded, but if its
        // manifest declared guides the environment still counts as
        // guide-capable (EMPTY instead of the legacy GuideScreen fallback).
        List<String> disabledGuideDecls = new ArrayList<>();
        for (ContentPackLoadPlan.Resolution resolution : plan.resolutions())
            if (resolution.outcome() == ContentPackLoadPlan.Outcome.DISABLED
                    && resolution.candidate().guideDeclared())
                disabledGuideDecls.add(resolution.candidate().identity().packId());
        ContentPackRuntime.setDisabledPackGuideDeclarations(disabledGuideDecls);
        Set<Path> activePaths = new LinkedHashSet<>();
        for (ContentPackLoadPlan.Candidate active : plan.active())
            activePaths.add(active.directory());
        for (PackDir candidate : candidates)
        {
            Path normalized = candidate.directory().toAbsolutePath().normalize();
            if (planned.contains(normalized) && !activePaths.contains(normalized)) continue;
            loadGamePack(candidate.directory(), candidate.source(), candidate.sourceName(),
                    combined);
        }
    }

    /**
     * Headless test seam for the candidate phase of {@link #loadAndApply()}:
     * probes, plans and loads the given config-pack directories exactly like the
     * startup loader. Never throws; returns the aggregated report.
     */
    static ContentPackLoadReport loadPlanned(Path... directories)
    {
        ContentPackLoadReport.Builder combined = ContentPackLoadReport.builder("content-packs");
        List<PackDir> candidates = new ArrayList<>();
        if (directories != null)
            for (Path directory : directories)
                if (directory != null)
                    candidates.add(new PackDir(directory, PackIdentity.Source.CONFIG_PACK, null));
        try
        {
            loadCandidates(candidates, combined);
        }
        catch (Exception | LinkageError e)
        {
            combined.error("content pack loading failed: " + e);
        }
        lastReport = combined.build();
        return lastReport;
    }

    /**
     * Loads one standalone content pack directory atomically. Manifest
     * deletions are applied before the pack's own content is registered; a
     * validation failure changes nothing. Never throws.
     */
    public static ContentPackLoadReport loadDirectory(Path directory)
    {
        return loadDirectory(directory, PackIdentity.Source.CONFIG_PACK, null);
    }

    /** Loads one pack directory from a known source. */
    public static ContentPackLoadReport loadDirectory(Path directory, PackIdentity.Source source)
    {
        return loadDirectory(directory, source, null);
    }

    /**
     * Loads one pack directory from a known source; {@code sourceName} is the
     * mod id for {@link PackIdentity.Source#MOD_JAR} and the directory name
     * otherwise (the directory basename when absent).
     */
    public static ContentPackLoadReport loadDirectory(Path directory, PackIdentity.Source source,
                                                      String sourceName)
    {
        PackIdentity.Source resolvedSource =
                source == null ? PackIdentity.Source.CONFIG_PACK : source;
        String packId = failurePackId(directory, resolvedSource, sourceName);
        // The control plane is keyed by the actual pack identity (explicit
        // pack_id when present, otherwise the deterministic legacy derivation).
        String declaredId = declaredPackId(directory, resolvedSource, sourceName);
        String effectiveId = declaredId == null ? packId : declaredId;
        if (ContentPackRuntime.controlPlane().isPackDisabled(effectiveId))
        {
            String message = "content pack '" + effectiveId
                    + "' is disabled by config/chemical/content_packs.json; not loaded";
            ChemicalMod.LOGGER.info("{}", message);
            lastReport = failure(effectiveId, List.of(message));
            return lastReport;
        }

        AppliedPack previous = activeAppliedByDirectory(normalizedDirectoryOrNull(directory));
        if (previous == null)
            previous = activeAppliedByPackId(declaredPackId(directory, resolvedSource, sourceName));
        if (previous == null)
        {
            ContentPack pack;
            try
            {
                pack = ContentPack.load(directory, resolvedSource, sourceName);
            }
            catch (ContentPackException e)
            {
                ChemicalMod.LOGGER.warn("Rejected content pack {}: {}", directory, e.getMessage());
                lastReport = failure(packId, e.problems());
                return lastReport;
            }
            catch (RuntimeException | LinkageError e)
            {
                ChemicalMod.LOGGER.error("Bad content pack {}", directory, e);
                lastReport = failure(packId, List.of("content pack load failed: " + e));
                return lastReport;
            }
            ContentPackLoadReport built = applyTransactional(pack);
            publish(built);
            return built;
        }

        // P1b: hot reload / version replacement. The previous contribution is
        // taken out first so the new version can parse and register the same
        // ids; any failure restores the whole previous content state (global
        // tables, runtime, registry and loader tracking).
        ContentPackTransaction.GlobalSnapshot before = ContentPackTransaction.captureGlobal();
        try
        {
            removeContribution(previous);
            ContentPack pack;
            try
            {
                pack = ContentPack.load(directory, resolvedSource, sourceName);
            }
            catch (ContentPackException e)
            {
                ContentPackTransaction.restoreGlobal(before);
                ChemicalMod.LOGGER.warn("Rejected content pack {}: {}", directory, e.getMessage());
                lastReport = failure(packId, e.problems());
                return lastReport;
            }
            catch (RuntimeException | LinkageError e)
            {
                ContentPackTransaction.restoreGlobal(before);
                ChemicalMod.LOGGER.error("Bad content pack {}", directory, e);
                lastReport = failure(packId, List.of("content pack load failed: " + e));
                return lastReport;
            }
            restoreOldDeletions(previous, pack);
            ContentPackLoadReport built = applyTransactional(pack);
            // P2a: only a rejected gameplay partition restores the previous
            // version. A rejected guides partition is already empty in the new
            // contribution and must not roll gameplay back.
            if (!built.gameplayApplied())
            {
                ContentPackTransaction.restoreGlobal(before);
                ChemicalMod.LOGGER.warn("Content pack {} rejected; previous version restored: {}",
                        directory, built.summary());
                lastReport = built;
                return built;
            }
            Path previousDirectory = normalizedDirectory(previous.directory());
            if (previousDirectory != null
                    && !previousDirectory.equals(normalizedDirectory(pack.directory())))
            {
                APPLIED.remove(previousDirectory);
                LOADED_PACKS.remove(previousDirectory);
            }
            publish(built);
            return built;
        }
        catch (RuntimeException | LinkageError e)
        {
            ContentPackTransaction.restoreGlobal(before);
            ChemicalMod.LOGGER.error("Content pack {} failed to replace the previous version", directory, e);
            lastReport = failure(packId, List.of("content pack apply failed: " + e));
            return lastReport;
        }
        catch (Error e)
        {
            ContentPackTransaction.restoreGlobal(before);
            throw e;
        }
    }

    /**
     * Applies one validated pack with its manifest deletions as one transaction:
     * deletions are applied after the snapshot, the pack's own registrations and
     * runtime/registry changes are rolled back by {@link ContentPack#apply()},
     * and a failure restores the deleted entries. A successful application is
     * recorded so a later reload of the same pack id replaces it.
     */
    static ContentPackLoadReport applyTransactional(ContentPack pack)
    {
        ContentPackLoadReport.Builder report = ContentPackLoadReport.builder(pack.packId())
                .schemaVersion(pack.manifest().schemaVersion()).identity(pack.identity());
        // P3a: core ids in a manifest disabled/removed list are ineffective and
        // only produce a bounded warning.
        CoreContent.Filtered filtered = CoreContent.filter(pack.manifest().allIds());
        if (!filtered.protectedIds().isEmpty())
        {
            String warning = CoreContent.diagnostic(
                    "content pack '" + pack.packId() + "' manifest disabled/removed",
                    filtered.protectedIds());
            ChemicalMod.LOGGER.warn("{}", warning);
            report.warning(warning);
        }
        ContentPackTransaction.Deletions deletions =
                ContentPackTransaction.Deletions.capture(filtered.ids());
        ContentPackLoadReport applied = null;
        boolean appliedOk = false;
        try
        {
            deletions.remove();
            applied = pack.apply();
            appliedOk = applied.gameplayApplied();
        }
        catch (RuntimeException | LinkageError e)
        {
            report.error("content pack apply failed: " + e);
            return report.build();
        }
        finally
        {
            // Also covers Errors thrown by the pack apply: the manifest
            // deletions must never survive a failed transaction.
            if (!appliedOk) deletions.restore();
        }
        report.merge(applied);
        if (!appliedOk) return report.build();
        for (String id : filtered.ids()) report.removed(id);
        recordApplied(pack, deletions);
        lastReport = report.build();
        return lastReport;
    }

    /** Applies one already validated pack atomically. */
    public static ContentPackLoadReport apply(ContentPack pack)
    {
        if (pack == null)
        {
            lastReport = failure("contentpack", List.of("content pack must not be null"));
            return lastReport;
        }
        lastReport = pack.apply();
        return lastReport;
    }

    /** Applies a manifest (deletions; also used by self-tests and the game entry point). */
    public static void apply(ContentPackManifest manifest)
    {
        apply(manifest, null);
    }

    /**
     * P3a: applies a deletion-only manifest while protecting core ids. The
     * optional report receives the same bounded core diagnostic; the public
     * entry point only logs it.
     */
    private static void apply(ContentPackManifest manifest, ContentPackLoadReport.Builder report)
    {
        if (manifest == null) return;
        CoreContent.Filtered filtered = CoreContent.filter(manifest.allIds());
        if (!filtered.protectedIds().isEmpty())
        {
            String warning = CoreContent.diagnostic("manifest disabled/removed",
                    filtered.protectedIds());
            ChemicalMod.LOGGER.warn("Content pack manifest: {}", warning);
            if (report != null) report.warning(warning);
        }
        // P2a: deletion-only manifests keep their old content-deletion
        // semantics; ids matching a declared guide become explicit guide
        // disable signals (no new manifest field).
        ContentPackRuntime.recordDisabledIds(filtered.ids());
        for (String id : filtered.ids())
        {
            SubstanceManager.remove(id);
            ReactionRegistry.remove(id);
            ApparatusRegistry.remove(id);
        }
    }

    private static void publish(ContentPackLoadReport built)
    {
        if (built.success())
            ChemicalMod.LOGGER.info("Content pack applied: {}", built.summary());
        else if (built.gameplayApplied())
            ChemicalMod.LOGGER.warn("Content pack applied with rejected guides ({}): {}",
                    built.statusLabel(), built.summary());
        else
            ChemicalMod.LOGGER.warn("Content pack rejected: {}", built.summary());
        lastReport = built;
    }

    /** Active contribution previously loaded from exactly this directory. */
    private static AppliedPack activeAppliedByDirectory(Path directory)
    {
        if (directory == null) return null;
        AppliedPack same = APPLIED.get(directory);
        return same != null && isActive(same) ? same : null;
    }

    /** Active contribution of another directory that shares the pack id. */
    private static AppliedPack activeAppliedByPackId(String packId)
    {
        if (packId == null || packId.isBlank()) return null;
        AppliedPack match = null;
        for (AppliedPack entry : APPLIED.values())
            if (entry.packId().equals(packId) && isActive(entry)) match = entry;
        return match;
    }

    /**
     * P3b-0 read-only snapshot: applied packs that still contribute at least
     * one registered substance or reaction id. Used by the provider-ownership
     * query so a replacement pack is classified by source. It changes no
     * loader state and deliberately does not call
     * {@link ContentPackRuntime#isApplied(Path)}, which may sync the ionic
     * catalogue; runtime presence is checked directly on the global tables.
     */
    static List<AppliedPack> activeAppliedPacks()
    {
        List<AppliedPack> active = new ArrayList<>();
        for (AppliedPack entry : APPLIED.values())
        {
            boolean present = false;
            for (String id : entry.substanceIds())
            {
                // P3b-4/P3b-5a: raw-table presence, not the active view
                // (including the control-plane official filter), so ownership
                // resolution never re-enters the substance active-filter
                // predicate.
                if (SubstanceManager.isRegistered(id))
                {
                    present = true;
                    break;
                }
            }
            if (!present)
            {
                for (String id : entry.reactionIds())
                {
                    // P3b-3/P3b-5a: raw-table presence, not the active view
                    // (including the control-plane official filter), so
                    // ownership resolution never re-enters the reaction
                    // active-filter predicate.
                    if (ReactionRegistry.isRegistered(id))
                    {
                        present = true;
                        break;
                    }
                }
            }
            if (present) active.add(entry);
        }
        return List.copyOf(active);
    }

    /** A pack is active while part of its registration or runtime content is still present. */
    private static boolean isActive(AppliedPack entry)
    {
        for (String id : entry.substanceIds())
            if (SubstanceManager.isRegistered(id)) return true;
        for (String id : entry.reactionIds())
            if (ReactionRegistry.isRegistered(id)) return true;
        return entry.directory() != null && ContentPackRuntime.isApplied(entry.directory());
    }

    /** Removes the previous version's contribution before applying its replacement. */
    private static void removeContribution(AppliedPack previous)
    {
        for (String id : previous.substanceIds()) SubstanceManager.remove(id);
        for (String id : previous.reactionIds()) ReactionRegistry.remove(id);
        ContentPackRuntime.uninstall(previous.directory());
    }

    /**
     * Undoes what the previous version deleted, except ids the replacing pack
     * itself claims (its own deletion list or content). Runs after the new pack
     * parsed successfully and before its apply/deletions.
     */
    private static void restoreOldDeletions(AppliedPack previous, ContentPack replacement)
    {
        Set<String> claimed = new LinkedHashSet<>(replacement.manifest().allIds());
        for (ContentPack.LoadedSubstance loaded : replacement.substances()) claimed.add(loaded.id());
        for (Reaction reaction : replacement.reactions()) claimed.add(reaction.id());
        previous.deletions().restoreIfAbsentExcept(claimed);
    }

    /**
     * Best-effort {@code pack_id} read from a candidate's manifest, used only
     * to find a previously applied version when the normal load validation
     * rejects the candidate because of that version's own registered ids.
     */
    private static String declaredPackId(Path directory, PackIdentity.Source source, String sourceName)
    {
        if (directory == null) return null;
        try
        {
            Path base = directory.toRealPath();
            Path manifestFile = base.resolve("content_pack.json");
            if (!Files.isRegularFile(manifestFile)) return null;
            JsonElement root = JsonParser.parseString(Files.readString(manifestFile));
            if (root == null || !root.isJsonObject()) return null;
            ContentPackManifest manifest = ContentPackManifest.parse(root.getAsJsonObject());
            if (!manifest.isSupported()) return null;
            String resolvedName = sourceName == null || sourceName.isBlank()
                    ? (base.getFileName() == null ? base.toString() : base.getFileName().toString())
                    : sourceName;
            return PackIdentity.resolve(manifest, source, resolvedName).packId();
        }
        catch (Exception | LinkageError e)
        {
            return null;
        }
    }

    private static void recordApplied(ContentPack pack, ContentPackTransaction.Deletions deletions)
    {
        List<String> substanceIds = new ArrayList<>();
        for (ContentPack.LoadedSubstance loaded : pack.substances()) substanceIds.add(loaded.id());
        List<String> reactionIds = new ArrayList<>();
        for (Reaction reaction : pack.reactions()) reactionIds.add(reaction.id());
        Path directory = normalizedDirectory(pack.directory());
        APPLIED.put(directory, new AppliedPack(pack.packId(), directory,
                substanceIds, reactionIds, deletions));
    }

    private static Path normalizedDirectory(Path directory)
    {
        try
        {
            return directory.toAbsolutePath().normalize();
        }
        catch (RuntimeException e)
        {
            return directory;
        }
    }

    private static Path normalizedDirectoryOrNull(Path directory)
    {
        if (directory == null) return null;
        try
        {
            return directory.toAbsolutePath().normalize();
        }
        catch (RuntimeException e)
        {
            return null;
        }
    }

    /** Captures the loader's own bookkeeping for the whole-loader rollback path. */
    static LoaderSnapshot captureLoader()
    {
        return new LoaderSnapshot(APPLIED, LOADED_PACKS, lastManifest, lastReport, lastPlan);
    }

    /** Restores bookkeeping captured by {@link #captureLoader()}. */
    static void restoreLoader(LoaderSnapshot snapshot)
    {
        if (snapshot == null) return;
        APPLIED.clear();
        APPLIED.putAll(snapshot.applied());
        LOADED_PACKS.clear();
        for (Map.Entry<Path, Set<String>> entry : snapshot.loaded().entrySet())
            LOADED_PACKS.put(entry.getKey(), new LinkedHashSet<>(entry.getValue()));
        lastManifest = snapshot.lastManifest();
        lastReport = snapshot.lastReport();
        lastPlan = snapshot.lastPlan();
    }

    /** Test hook: forgets the in-memory applied-pack bookkeeping. */
    static void clearTrackingForTests()
    {
        APPLIED.clear();
        LOADED_PACKS.clear();
    }

    /** One applied pack's contribution, used to replace or remove it transactionally. */
    record AppliedPack(String packId, Path directory, List<String> substanceIds,
                       List<String> reactionIds, ContentPackTransaction.Deletions deletions)
    {
        AppliedPack
        {
            packId = packId == null ? "" : packId;
            substanceIds = substanceIds == null ? List.of() : List.copyOf(substanceIds);
            reactionIds = reactionIds == null ? List.of() : List.copyOf(reactionIds);
            if (deletions == null) deletions = ContentPackTransaction.Deletions.capture(List.of());
        }
    }

    /** Opaque snapshot of the loader's static bookkeeping. */
    record LoaderSnapshot(Map<Path, AppliedPack> applied, Map<Path, Set<String>> loaded,
                          ContentPackManifest lastManifest, ContentPackLoadReport lastReport,
                          ContentPackLoadPlan.Result lastPlan)
    {
        LoaderSnapshot
        {
            applied = applied == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(applied));
            Map<Path, Set<String>> loadedCopy = new LinkedHashMap<>();
            if (loaded != null)
                for (Map.Entry<Path, Set<String>> entry : loaded.entrySet())
                    loadedCopy.put(entry.getKey(), Set.copyOf(entry.getValue()));
            loaded = Collections.unmodifiableMap(loadedCopy);
        }
    }

    private static void loadGamePack(Path directory, PackIdentity.Source source, String sourceName,
                                     ContentPackLoadReport.Builder combined)
    {
        Path normalized;
        try
        {
            normalized = directory.toAbsolutePath().normalize();
        }
        catch (RuntimeException e)
        {
            combined.error("bad content pack path " + directory + ": " + e);
            return;
        }
        if (!Files.isDirectory(normalized)) return;
        Set<String> previous = LOADED_PACKS.get(normalized);
        if (previous != null && !previous.isEmpty() && stillRegistered(previous)) return;
        ContentPackLoadReport report = loadDirectory(normalized, source, sourceName);
        combined.merge(report);
        if (report.gameplayApplied())
        {
            Set<String> ids = new LinkedHashSet<>(report.appliedSubstanceIds());
            ids.addAll(report.appliedReactionIds());
            LOADED_PACKS.put(normalized, ids);
        }
    }

    private static boolean stillRegistered(Set<String> ids)
    {
        for (String id : ids)
            if (!SubstanceManager.isRegistered(id) && !ReactionRegistry.isRegistered(id)) return false;
        return true;
    }

    private static ContentPackManifest read(Path path, ContentPackLoadReport.Builder combined)
    {
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(path));
            if (root == null || !root.isJsonObject())
            {
                combined.error("content pack manifest is not a JSON object: " + path);
                return ContentPackManifest.empty();
            }
            ContentPackManifest manifest = ContentPackManifest.parse(root.getAsJsonObject());
            if (!manifest.isSupported())
            {
                combined.error("content pack " + path + " uses schema " + manifest.schemaVersion()
                        + " > " + ContentPackManifest.CURRENT_SCHEMA + " - ignored");
                ChemicalMod.LOGGER.warn("Content pack {} uses schema {} > {} - ignored",
                        path, manifest.schemaVersion(), ContentPackManifest.CURRENT_SCHEMA);
                return ContentPackManifest.empty();
            }
            return manifest;
        }
        catch (Exception e)
        {
            combined.error("bad content pack manifest " + path + ": " + e.getMessage());
            ChemicalMod.LOGGER.error("Bad content pack manifest {}", path, e);
            return ContentPackManifest.empty();
        }
    }

    private static ContentPackLoadReport failure(String packId, List<String> problems)
    {
        ContentPackLoadReport.Builder builder = ContentPackLoadReport.builder(packId);
        for (String problem : problems) builder.error(problem);
        return builder.build();
    }

    private static String failurePackId(Path directory, PackIdentity.Source source, String sourceName)
    {
        if (directory == null) return "<null>";
        String name = sourceName == null || sourceName.isBlank()
                ? (directory.getFileName() == null
                        ? directory.toString() : directory.getFileName().toString())
                : sourceName;
        return PackIdentity.derive(source, name).packId();
    }

    /** A discovered pack directory plus the identity source it was found from. */
    private record PackDir(Path directory, PackIdentity.Source source, String sourceName)
    {
    }
}
