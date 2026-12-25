package com.chemical.content;

import com.chemical.api.Substance;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.ionic.IonicRegistry;
import com.chemical.core.electrolyte.IonicDescriptor;
import com.chemical.core.reaction.sandbox.JsonReactionTemplate;
import com.chemical.core.reaction.sandbox.TemplateJsonLoader;
import com.chemical.core.sandbox.FunctionalGroupPattern;
import com.chemical.core.sandbox.PatternJson;
import com.chemical.core.sandbox.ReactionTemplate;
import com.chemical.core.species.impl.SpeciesExtras;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One standalone content pack: a directory holding {@code content_pack.json}
 * (schema 1/2/3/4, see {@link ContentPackManifest}) plus the declared payload files.
 *
 * <p>{@link #load(Path)} performs the whole validation (paths, sizes, JSON,
 * entry limits, duplicate ids, cross references, route chains, reaction
 * stoichiometry) <em>without</em> registering anything permanently; reaction
 * conservation checks need the pack's substances in the global substance table,
 * so they are registered temporarily and rolled back in a {@code finally}
 * block. {@link #apply()} then registers the validated content atomically:
 * either every substance and reaction is registered (and
 * {@link ContentPackRegistry} is updated) or the attempt is rolled back and the
 * global tables stay unchanged.</p>
 *
 * <p>Payload formats are the existing public data formats where they exist:
 * substances use the {@code builtin.json} entry format ({@link SubstanceManager#parseSubstance}
 * plus {@link DataSpeciesCatalog#parseExtras}), functional groups use
 * {@link PatternJson#parsePatterns(String)}, reactions use
 * {@link ReactionRegistry#parse(JsonObject)}. Templates and route declarations
 * get the small formats documented on {@link ContentPackTemplateJson} and
 * {@link ContentPackRoute}.</p>
 *
 * <p>Schema 3 adds five P4 content kinds that have no global runtime registry
 * yet. They are validated strictly and reported in {@link ContentPackLoadReport};
 * {@link ContentPackRegistry} keeps them for inspection:</p>
 * <ul>
 *   <li>{@code electrolytes}: {@link com.chemical.chemistry.ionic.IonicJsonLoader}
 *       descriptor documents (same format as {@code electrolytes/ions.json});</li>
 *   <li>{@code equilibria}: {@link ContentPackEquilibrium} entries cross-checked
 *       against the packed and global species;</li>
 *   <li>{@code ionic_reactions}: {@link ContentPackIonicReaction} declarations
 *       that must conserve elements and net charge;</li>
 *   <li>{@code sandbox_templates}: {@link TemplateJsonLoader} capability
 *       templates whose fixed product species must exist;</li>
 *   <li>{@code chains}: {@link ContentPackChain} ordered template lists whose
 *       target must be produced by the last declared template.</li>
 * </ul>
 *
 * <p>Schema 4 adds one read-only kind: {@code guides} are {@link ContentPackGuide}
 * documents whose text fields are translation keys; they carry no progress,
 * trigger or network state and are only inspected through
 * {@link ContentPackRuntime}. P2a (ADR-001 D4): guides form an independent
 * sub-transaction. Guide parsing/resolution problems reject only the guides
 * partition and never the same pack's gameplay content.</p>
 */
public final class ContentPack
{
    /** Maximum number of content files one manifest may declare. */
    public static final int MAX_FILES_PER_PACK = 256;
    /** Maximum size of one content file (and of the manifest), bytes. */
    public static final long MAX_FILE_BYTES = 1024L * 1024L;
    /** Maximum number of entries one content kind may declare per pack. */
    public static final int MAX_CONTENT_ENTRIES = 2000;

    private static final String MANIFEST_FILE = "content_pack.json";
    private static final int MAX_PROBLEMS = ContentPackLoadReport.MAX_REPORT_ENTRIES;
    private static final Set<String> NON_FINITE_LITERALS =
            Set.of("nan", "+nan", "-nan", "infinity", "+infinity", "-infinity");
    private static final Map<String, String> ARRAY_KEYS = Map.of(
            ContentPackManifest.SUBSTANCES, "substances",
            ContentPackManifest.FUNCTIONAL_GROUPS, "patterns",
            ContentPackManifest.REACTION_TEMPLATES, "templates",
            ContentPackManifest.REACTIONS, "reactions",
            ContentPackManifest.ROUTES, "routes");

    private final Path directory;
    private final PackIdentity identity;
    private final ContentPackManifest manifest;
    private final List<LoadedSubstance> substances;
    private final List<FunctionalGroupPattern> patterns;
    private final List<ReactionTemplate> templates;
    private final List<Reaction> reactions;
    private final List<ContentPackRoute> routes;
    private final List<IonicDescriptor> electrolytes;
    private final List<ContentPackEquilibrium> equilibria;
    private final List<ContentPackIonicReaction> ionicReactions;
    private final List<com.chemical.core.reaction.sandbox.ReactionTemplate> sandboxTemplates;
    private final List<ContentPackChain> chains;
    private final List<ContentPackGuide> guides;
    /**
     * P2a: guide-partition problems. They are kept apart from the pack's
     * gameplay problems so a broken guide can only reject the guides partition.
     */
    private final List<String> guideProblems;
    /** True when the manifest declares a guides content section (even an empty one). */
    private final boolean guideDeclared;
    /** Best-effort guide ids parsed from the declaration; used for disable signals. */
    private final Set<String> declaredGuideIds;
    private final List<String> warnings;

    private ContentPack(Path directory, PackIdentity identity, ContentPackManifest manifest,
                        List<LoadedSubstance> substances, List<FunctionalGroupPattern> patterns,
                        List<ReactionTemplate> templates, List<Reaction> reactions,
                        List<ContentPackRoute> routes, List<IonicDescriptor> electrolytes,
                        List<ContentPackEquilibrium> equilibria,
                        List<ContentPackIonicReaction> ionicReactions,
                        List<com.chemical.core.reaction.sandbox.ReactionTemplate> sandboxTemplates,
                        List<ContentPackChain> chains, List<ContentPackGuide> guides,
                        List<String> guideProblems, boolean guideDeclared,
                        Set<String> declaredGuideIds,
                        List<String> warnings)
    {
        this.directory = directory;
        if (identity == null) throw new IllegalArgumentException("pack identity must not be null");
        this.identity = identity;
        this.manifest = manifest;
        this.substances = List.copyOf(substances);
        this.patterns = List.copyOf(patterns);
        this.templates = List.copyOf(templates);
        this.reactions = List.copyOf(reactions);
        this.routes = List.copyOf(routes);
        this.electrolytes = List.copyOf(electrolytes);
        this.equilibria = List.copyOf(equilibria);
        this.ionicReactions = List.copyOf(ionicReactions);
        this.sandboxTemplates = List.copyOf(sandboxTemplates);
        this.chains = List.copyOf(chains);
        this.guides = List.copyOf(guides);
        this.guideProblems = List.copyOf(guideProblems);
        this.guideDeclared = guideDeclared;
        this.declaredGuideIds = Set.copyOf(declaredGuideIds);
        this.warnings = List.copyOf(warnings);
    }

    /** One parsed and fully validated substance entry of the pack. */
    public record LoadedSubstance(Substance substance, SpeciesExtras extras)
    {
        public LoadedSubstance
        {
            if (substance == null) throw new IllegalArgumentException("substance must not be null");
            if (extras == null) throw new IllegalArgumentException("species extras must not be null");
        }

        public String id()
        {
            return substance.id();
        }
    }

    /**
     * Parses and validates the pack. Nothing is registered. Manifest/identity
     * and gameplay problems throw a {@link ContentPackException} carrying the
     * bounded problem list; guide-partition problems are instead kept in
     * {@link #guideProblems()} and leave gameplay intact (P2a).
     */
    public static ContentPack load(Path directory)
    {
        return load(directory, PackIdentity.Source.CONFIG_PACK, null);
    }

    /**
     * Loads a pack from a known source (used by the startup/hot-reload paths to
     * derive the legacy identity exactly as ADR-001 D5 requires).
     */
    public static ContentPack load(Path directory, PackIdentity.Source source)
    {
        return load(directory, source, null);
    }

    /**
     * Loads a pack from a known source; {@code sourceName} is the mod id for
     * {@link PackIdentity.Source#MOD_JAR} and the directory name otherwise
     * (defaulting to the directory basename when absent).
     */
    public static ContentPack load(Path directory, PackIdentity.Source source, String sourceName)
    {
        Problems problems = new Problems();
        if (directory == null)
            throw new ContentPackException(List.of("content pack directory is required"));
        Path base;
        try
        {
            base = directory.toRealPath();
        }
        catch (IOException e)
        {
            throw new ContentPackException(List.of("content pack directory not found: " + directory));
        }
        if (!Files.isDirectory(base))
            throw new ContentPackException(List.of("content pack path is not a directory: " + base));
        Path manifestFile = base.resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(manifestFile))
            throw new ContentPackException(List.of("missing " + MANIFEST_FILE + " in " + base));
        String manifestText = readText(manifestFile, problems);
        if (manifestText == null) throw problems.exception();
        ContentPackManifest manifest;
        try
        {
            JsonElement root = JsonParser.parseString(manifestText);
            String nonFinite = findNonFinite(root);
            if (nonFinite != null) throw new IllegalArgumentException(nonFinite);
            if (root == null || !root.isJsonObject())
                throw new IllegalArgumentException("manifest must be a JSON object");
            manifest = ContentPackManifest.parse(root.getAsJsonObject());
        }
        catch (ContentPackException e)
        {
            throw e;
        }
        catch (RuntimeException e)
        {
            throw new ContentPackException(List.of(MANIFEST_FILE + ": " + message(e)));
        }
        if (!manifest.isSupported())
            throw new ContentPackException(List.of("content pack schema " + manifest.schemaVersion()
                    + " is newer than supported schema " + ContentPackManifest.CURRENT_SCHEMA));
        PackIdentity.Source resolvedSource =
                source == null ? PackIdentity.Source.CONFIG_PACK : source;
        String resolvedSourceName = sourceName == null || sourceName.isBlank()
                ? (base.getFileName() == null ? base.toString() : base.getFileName().toString())
                : sourceName;
        PackIdentity identity;
        try
        {
            identity = PackIdentity.resolve(manifest, resolvedSource, resolvedSourceName);
        }
        catch (IllegalArgumentException e)
        {
            throw new ContentPackException(List.of(MANIFEST_FILE + ": " + message(e)));
        }

        Problems guideProblems = new Problems();
        Map<String, List<Path>> files = resolveFiles(base, manifest, problems, guideProblems);
        if (problems.has()) throw problems.exception();

        List<LoadedSubstance> substances = parseSubstances(files.get(ContentPackManifest.SUBSTANCES), problems);
        if (problems.has()) throw problems.exception();
        List<FunctionalGroupPattern> patterns =
                parsePatterns(files.get(ContentPackManifest.FUNCTIONAL_GROUPS), problems);
        if (problems.has()) throw problems.exception();
        Set<String> knownSubstances = knownSubstances(substances);
        List<ReactionTemplate> templates = parseTemplates(
                files.get(ContentPackManifest.REACTION_TEMPLATES), patterns, knownSubstances, problems);
        if (problems.has()) throw problems.exception();
        List<Reaction> reactions = parseReactions(files.get(ContentPackManifest.REACTIONS),
                substances, knownSubstances, problems);
        if (problems.has()) throw problems.exception();
        List<ContentPackRoute> routes =
                parseRoutes(files.get(ContentPackManifest.ROUTES), reactions, knownSubstances, problems);
        if (problems.has()) throw problems.exception();
        List<IonicDescriptor> electrolytes =
                parseElectrolytes(files.get(ContentPackManifest.ELECTROLYTES), problems);
        if (problems.has()) throw problems.exception();
        Map<String, IonicDescriptor> knownIons = knownIons(electrolytes);
        Map<String, String> knownFormulas = knownFormulas(substances);
        List<ContentPackEquilibrium> equilibria = parseEquilibria(
                files.get(ContentPackManifest.EQUILIBRIA), knownSubstances, knownIons, problems);
        if (problems.has()) throw problems.exception();
        List<com.chemical.core.reaction.sandbox.ReactionTemplate> sandboxTemplates =
                parseSandboxTemplates(
                        files.get(ContentPackManifest.SANDBOX_TEMPLATES), knownSubstances, problems);
        if (problems.has()) throw problems.exception();
        List<ContentPackIonicReaction> ionicReactions = parseIonicReactions(
                files.get(ContentPackManifest.IONIC_REACTIONS), knownIons, knownFormulas, problems);
        if (problems.has()) throw problems.exception();
        List<ContentPackChain> chains = parseChains(
                files.get(ContentPackManifest.CHAINS), sandboxTemplates, knownSubstances, problems);
        if (problems.has()) throw problems.exception();
        Set<String> declaredGuideIds = new LinkedHashSet<>();
        List<ContentPackGuide> parsedGuides =
                parseGuides(files.get(ContentPackManifest.GUIDES), guideProblems, declaredGuideIds);
        // P2a (ADR-001 D4): guides are an independent sub-transaction. Any
        // guide-partition problem empties only this partition; gameplay and
        // the manifest's identity were already validated above.
        boolean guideDeclared = manifest.content().containsKey(ContentPackManifest.GUIDES);
        List<ContentPackGuide> guides = guideProblems.has() ? List.of() : parsedGuides;
        List<String> guideProblemList = guideProblems.has()
                ? new ArrayList<>(guideProblems.exception().problems()) : List.of();

        List<String> warnings = new ArrayList<>();
        boolean anyFile = false;
        for (List<Path> declared : files.values()) anyFile |= !declared.isEmpty();
        if (!manifest.hasContent())
            warnings.add("manifest declares no content section: deletion-only pack");
        else if (!anyFile)
            warnings.add("manifest declares a content section without any file");
        return new ContentPack(base, identity, manifest, substances, patterns, templates, reactions,
                routes, electrolytes, equilibria, ionicReactions, sandboxTemplates, chains, guides,
                guideProblemList, guideDeclared, declaredGuideIds,
                warnings);
    }

    /**
     * Registers the validated content and makes it visible through
     * {@link ContentPackRegistry}. The gameplay partition is the main
     * transaction: a gameplay failure rolls everything registered by this call
     * back. The guides partition is a separate sub-transaction: a guide failure
     * only empties the guides partition and is reported as
     * {@code APPLIED_GAMEPLAY_ONLY} while gameplay stays applied.
     */
    public ContentPackLoadReport apply()
    {
        ContentPackLoadReport.Builder report = ContentPackLoadReport.builder(identity.packId())
                .schemaVersion(manifest.schemaVersion()).identity(identity);
        for (String warning : warnings) report.warning(warning);
        List<String> registeredSubstances = new ArrayList<>();
        List<String> registeredReactions = new ArrayList<>();
        // P1b: the runtime and inspectable registry can still be mutated after
        // the global tables (for example when a runtime id duplicates another
        // pack); snapshot both so a failure restores the previous pack state.
        ContentPackRuntime.Snapshot runtimeSnapshot = ContentPackRuntime.snapshot();
        ContentPackRegistry.Entry registrySnapshot = ContentPackRegistry.entry();
        // P2a (ADR-001 D4): gameplay is the main transaction. The guide
        // partition runs only after gameplay committed, and a rejected guide
        // partition never rolls gameplay back.
        boolean gameplayApplied = false;
        try
        {
            for (LoadedSubstance loaded : substances)
                if (SubstanceManager.get(loaded.id()).isPresent())
                    throw new IllegalStateException("substance '" + loaded.id()
                            + "' is already registered");
            for (Reaction reaction : reactions)
                if (ReactionRegistry.get(reaction.id()).isPresent())
                    throw new IllegalStateException("reaction '" + reaction.id()
                            + "' is already registered");
            for (LoadedSubstance loaded : substances)
            {
                SubstanceManager.register(loaded.substance(), loaded.extras());
                registeredSubstances.add(loaded.id());
            }
            for (Reaction reaction : reactions)
            {
                ReactionRegistry.register(reaction);
                registeredReactions.add(reaction.id());
            }
            // schema 3 gameplay runtime first: it can still fail (duplicate ids against
            // another applied pack) and must leave the inspectable registry
            // untouched in that case; the caller rolls the global tables back
            ContentPackRuntime.installGameplay(this);
            ContentPackRegistry.install(this);
            for (String id : registeredSubstances) report.appliedSubstance(id);
            for (String id : registeredReactions) report.appliedReaction(id);
            report.count(ContentPackLoadReport.SUBSTANCES, substances.size());
            report.count(ContentPackLoadReport.FUNCTIONAL_GROUPS, patterns.size());
            report.count(ContentPackLoadReport.REACTION_TEMPLATES, templates.size());
            report.count(ContentPackLoadReport.REACTIONS, reactions.size());
            report.count(ContentPackLoadReport.ROUTES, routes.size());
            // Schema 3 kinds are also installed into the runtime registry
            // (sandbox templates -> VesselSandboxRunner overlay, electrolytes ->
            // IonicRegistry overlay, chains -> ContentPackRuntime query). The
            // report still carries their counts (never silently ignored).
            report.count(ContentPackLoadReport.ELECTROLYTES, electrolytes.size());
            report.count(ContentPackLoadReport.EQUILIBRIA, equilibria.size());
            report.count(ContentPackLoadReport.IONIC_REACTIONS, ionicReactions.size());
            report.count(ContentPackLoadReport.SANDBOX_TEMPLATES, sandboxTemplates.size());
            report.count(ContentPackLoadReport.CHAINS, chains.size());
            gameplayApplied = true;
            report.gameplayStatus(ContentPackLoadReport.GameplayStatus.APPLIED);

            // guides are a separate sub-transaction: failures are recorded as
            // warnings and only empty the guides partition.
            try
            {
                ContentPackRuntime.GuideInstallResult guideResult =
                        ContentPackRuntime.installGuides(this);
                for (String warning : guideResult.warnings()) report.warning(warning);
                if (!guideResult.applied())
                {
                    report.guideStatus(ContentPackLoadReport.GuideStatus.REJECTED);
                    report.success(false);
                    for (String error : guideResult.errors())
                        report.warning("guides partition rejected: " + error);
                    report.warning("guides partition rejected; gameplay applied (APPLIED_GAMEPLAY_ONLY)");
                }
                else if (guideDeclared)
                {
                    report.guideStatus(ContentPackLoadReport.GuideStatus.APPLIED);
                    report.count(ContentPackLoadReport.GUIDES, guideResult.installedCount());
                }
                else
                {
                    report.guideStatus(ContentPackLoadReport.GuideStatus.NONE);
                }
            }
            catch (RuntimeException | LinkageError e)
            {
                report.guideStatus(ContentPackLoadReport.GuideStatus.REJECTED);
                report.success(false);
                report.warning("guides partition rejected: " + message(e));
                report.warning("guides partition rejected; gameplay applied (APPLIED_GAMEPLAY_ONLY)");
            }
        }
        catch (RuntimeException | LinkageError e)
        {
            report.success(false);
            report.gameplayStatus(ContentPackLoadReport.GameplayStatus.REJECTED);
            report.error("content pack '" + identity.packId() + "' failed to apply: " + message(e));
        }
        finally
        {
            // Roll back on any failure, including Errors that are not caught
            // above: the transaction must never leave a half-applied pack.
            if (!gameplayApplied)
            {
                for (String id : registeredReactions) ReactionRegistry.remove(id);
                for (String id : registeredSubstances) SubstanceManager.remove(id);
                ContentPackRuntime.restore(runtimeSnapshot);
                ContentPackRegistry.restore(registrySnapshot);
            }
        }
        return report.build();
    }

    public Path directory()
    {
        return directory;
    }

    public String packId()
    {
        return identity.packId();
    }

    /** Resolved pack identity (explicit manifest fields or deterministic legacy derivation). */
    public PackIdentity identity()
    {
        return identity;
    }

    public ContentPackManifest manifest()
    {
        return manifest;
    }

    public List<LoadedSubstance> substances()
    {
        return substances;
    }

    public List<FunctionalGroupPattern> patterns()
    {
        return patterns;
    }

    public List<ReactionTemplate> templates()
    {
        return templates;
    }

    public List<Reaction> reactions()
    {
        return reactions;
    }

    public List<ContentPackRoute> routes()
    {
        return routes;
    }

    /** Ionic descriptors declared by the pack (schema 3); validated, not published. */
    public List<IonicDescriptor> electrolytes()
    {
        return electrolytes;
    }

    /** Acid/base equilibria declared by the pack (schema 3); validated, not published. */
    public List<ContentPackEquilibrium> equilibria()
    {
        return equilibria;
    }

    /** Ion-level reaction declarations of the pack (schema 3); validated, not registered. */
    public List<ContentPackIonicReaction> ionicReactions()
    {
        return ionicReactions;
    }

    /** Capability-based sandbox templates declared by the pack (schema 3). */
    public List<com.chemical.core.reaction.sandbox.ReactionTemplate> sandboxTemplates()
    {
        return sandboxTemplates;
    }

    /** Ordered sandbox template chains declared by the pack (schema 3). */
    public List<ContentPackChain> chains()
    {
        return chains;
    }

    /** Read-only player guides declared by the pack (schema 4). */
    public List<ContentPackGuide> guides()
    {
        return guides;
    }

    /**
     * P2a: problems of the guides partition. Non-empty means the pack's guides
     * were not accepted; the pack's gameplay content is unaffected.
     */
    public List<String> guideProblems()
    {
        return guideProblems;
    }

    /** True when this pack's manifest declares the schema 4 guides section. */
    public boolean guideDeclared()
    {
        return guideDeclared;
    }

    /** Best-effort ids parsed from the guide declarations (for disable signals). */
    public Set<String> declaredGuideIds()
    {
        return declaredGuideIds;
    }

    public List<String> warnings()
    {
        return warnings;
    }

    // ------------------------------------------------------------------
    // file collection
    // ------------------------------------------------------------------

    private static Map<String, List<Path>> resolveFiles(Path base, ContentPackManifest manifest,
                                                         Problems problems, Problems guideProblems)
    {
        Map<String, List<Path>> byKind = new LinkedHashMap<>();
        for (String kind : ContentPackManifest.CONTENT_KINDS) byKind.put(kind, new ArrayList<>());
        Set<Path> seen = new LinkedHashSet<>();

        int gameplayFiles = 0;
        for (String kind : ContentPackManifest.CONTENT_KINDS)
            if (!ContentPackManifest.GUIDES.equals(kind))
                gameplayFiles += manifest.contentPaths(kind).size();
        List<String> guidePaths = manifest.contentPaths(ContentPackManifest.GUIDES);
        if (gameplayFiles > MAX_FILES_PER_PACK)
        {
            // Fail before any filesystem work so the reason is not crowded out by
            // per-file errors in the bounded problem list.
            problems.add("content pack declares " + gameplayFiles + " gameplay files, more than the "
                    + MAX_FILES_PER_PACK + " file limit");
            return freezeFiles(byKind);
        }
        boolean guideOverLimit = gameplayFiles + guidePaths.size() > MAX_FILES_PER_PACK;
        if (guideOverLimit)
            guideProblems.add("content pack declares " + (gameplayFiles + guidePaths.size())
                    + " files, more than the " + MAX_FILES_PER_PACK + " file limit (guides)");

        for (String kind : ContentPackManifest.CONTENT_KINDS)
        {
            if (ContentPackManifest.GUIDES.equals(kind)) continue;
            List<Path> resolved = byKind.get(kind);
            for (String relative : manifest.contentPaths(kind))
            {
                if (!relative.toLowerCase(Locale.ROOT).endsWith(".json"))
                {
                    problems.add("content file must be a .json file: " + relative);
                    continue;
                }
                try
                {
                    Path file = resolveContentFile(base, relative);
                    if (!seen.add(file))
                    {
                        problems.add("content file declared more than once: " + relative);
                        continue;
                    }
                    resolved.add(file);
                }
                catch (ContentPackException e)
                {
                    problems.add(e.getMessage());
                }
            }
        }
        // P2a: guide file resolution belongs to the guides sub-transaction. A
        // missing, escaping or colliding guide path rejects only the guides,
        // never the gameplay content of the same pack.
        if (!guideOverLimit)
        {
            List<Path> resolved = byKind.get(ContentPackManifest.GUIDES);
            for (String relative : guidePaths)
            {
                if (!relative.toLowerCase(Locale.ROOT).endsWith(".json"))
                {
                    guideProblems.add("content file must be a .json file: " + relative);
                    continue;
                }
                try
                {
                    Path file = resolveContentFile(base, relative);
                    if (!seen.add(file))
                    {
                        guideProblems.add("content file declared more than once: " + relative);
                        continue;
                    }
                    resolved.add(file);
                }
                catch (ContentPackException e)
                {
                    guideProblems.add(e.getMessage());
                }
            }
        }
        return freezeFiles(byKind);
    }

    private static Map<String, List<Path>> freezeFiles(Map<String, List<Path>> byKind)
    {
        Map<String, List<Path>> frozen = new LinkedHashMap<>();
        for (String kind : ContentPackManifest.CONTENT_KINDS)
            frozen.put(kind, List.copyOf(byKind.getOrDefault(kind, List.of())));
        return frozen;
    }

    private static Path resolveContentFile(Path base, String relative)
    {
        Path candidate = base.resolve(relative).toAbsolutePath().normalize();
        if (!candidate.startsWith(base))
            throw new ContentPackException(List.of("content path escapes the pack directory: " + relative));
        if (!Files.isRegularFile(candidate))
            throw new ContentPackException(List.of("content file not found: " + relative));
        try
        {
            Path real = candidate.toRealPath();
            if (!real.startsWith(base))
                throw new ContentPackException(List.of(
                        "content path resolves outside the pack directory: " + relative));
            return real;
        }
        catch (IOException e)
        {
            throw new ContentPackException(List.of("cannot resolve content file " + relative
                    + ": " + e.getMessage()));
        }
    }

    private static String readText(Path file, Problems problems)
    {
        try
        {
            long size = Files.size(file);
            if (size > MAX_FILE_BYTES)
            {
                problems.add(file.getFileName() + ": file is " + size + " bytes, limit is "
                        + MAX_FILE_BYTES + " bytes");
                return null;
            }
            return Files.readString(file, StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            problems.add(file.getFileName() + ": cannot read file (" + e.getMessage() + ")");
            return null;
        }
    }

    // ------------------------------------------------------------------
    // substances
    // ------------------------------------------------------------------

    private static List<LoadedSubstance> parseSubstances(List<Path> files, Problems problems)
    {
        List<LoadedSubstance> loaded = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        int entries = 0;
        for (Path file : files)
        {
            String text = readText(file, problems);
            if (text == null) continue;
            JsonElement root = parseJson(file, text, problems);
            if (root == null) continue;
            JsonArray array;
            try
            {
                array = entries(root, ContentPackManifest.SUBSTANCES, file);
            }
            catch (ContentPackException e)
            {
                problems.add(e.getMessage());
                continue;
            }
            if (entries + array.size() > MAX_CONTENT_ENTRIES)
            {
                problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES + " substances");
                return loaded;
            }
            entries += array.size();
            for (int i = 0; i < array.size(); i++)
            {
                String where = file.getFileName() + ": substances[" + i + "]";
                if (!array.get(i).isJsonObject())
                {
                    problems.add(where + " must be a JSON object");
                    continue;
                }
                JsonObject object = array.get(i).getAsJsonObject();
                try
                {
                    Substance substance = SubstanceManager.parseSubstance(object);
                    SpeciesExtras extras = DataSpeciesCatalog.parseExtras(object, substance.formula());
                    validateSubstance(substance);
                    if (!ids.add(substance.id()))
                        throw new IllegalArgumentException("duplicate substance id '" + substance.id()
                                + "' inside the pack");
                    if (SubstanceManager.get(substance.id()).isPresent())
                        throw new IllegalArgumentException("substance id '" + substance.id()
                                + "' is already registered globally");
                    loaded.add(new LoadedSubstance(substance, extras));
                }
                catch (RuntimeException e)
                {
                    problems.add(where + " rejected: " + message(e));
                }
            }
        }
        return loaded;
    }

    private static void validateSubstance(Substance substance)
    {
        if (substance.id() == null || substance.id().isBlank())
            throw new IllegalArgumentException("substance id must not be blank");
        if (substance.formula() == null || substance.formula().isBlank())
            throw new IllegalArgumentException("substance '" + substance.id() + "' formula must not be blank");
        if (!Double.isFinite(substance.molarMass()) || substance.molarMass() <= 0)
            throw new IllegalArgumentException("substance '" + substance.id()
                    + "' molar_mass must be finite and > 0");
        if (!Double.isFinite(substance.density()))
            throw new IllegalArgumentException("substance '" + substance.id() + "' density must be finite");
        if (!Double.isFinite(substance.meltingC()) || !Double.isFinite(substance.boilingC()))
            throw new IllegalArgumentException("substance '" + substance.id()
                    + "' melting/boiling point must be finite");
    }

    // ------------------------------------------------------------------
    // functional-group patterns
    // ------------------------------------------------------------------

    private static List<FunctionalGroupPattern> parsePatterns(List<Path> files, Problems problems)
    {
        List<FunctionalGroupPattern> patterns = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        Set<String> builtin = ContentPackTemplateJson.builtinPatterns().keySet();
        int entries = 0;
        for (Path file : files)
        {
            String text = readText(file, problems);
            if (text == null) continue;
            JsonElement root = parseJson(file, text, problems);
            if (root == null) continue;
            JsonArray array;
            try
            {
                array = entries(root, ContentPackManifest.FUNCTIONAL_GROUPS, file);
            }
            catch (ContentPackException e)
            {
                problems.add(e.getMessage());
                continue;
            }
            if (entries + array.size() > MAX_CONTENT_ENTRIES)
            {
                problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES
                        + " functional-group patterns");
                return patterns;
            }
            entries += array.size();
            List<FunctionalGroupPattern> parsed;
            try
            {
                parsed = PatternJson.parsePatterns(text);
            }
            catch (RuntimeException e)
            {
                problems.add(file.getFileName() + ": rejected: " + message(e));
                continue;
            }
            for (FunctionalGroupPattern pattern : parsed)
            {
                if (builtin.contains(pattern.id()))
                {
                    problems.add(file.getFileName() + ": pattern id '" + pattern.id()
                            + "' conflicts with a built-in pattern");
                    continue;
                }
                if (!ids.add(pattern.id()))
                {
                    problems.add(file.getFileName() + ": duplicate pattern id '" + pattern.id()
                            + "' inside the pack");
                    continue;
                }
                patterns.add(pattern);
            }
        }
        return patterns;
    }

    // ------------------------------------------------------------------
    // reaction templates
    // ------------------------------------------------------------------

    private static List<ReactionTemplate> parseTemplates(List<Path> files,
                                                          List<FunctionalGroupPattern> packPatterns,
                                                          Set<String> knownSubstances,
                                                          Problems problems)
    {
        List<ReactionTemplate> templates = new ArrayList<>();
        if (files.isEmpty()) return templates;
        Map<String, FunctionalGroupPattern> patterns = new LinkedHashMap<>();
        for (FunctionalGroupPattern pattern : packPatterns) patterns.put(pattern.id(), pattern);
        ContentPackTemplateJson.builtinPatterns().forEach(patterns::putIfAbsent);
        Set<String> ids = new LinkedHashSet<>();
        int entries = 0;
        for (Path file : files)
        {
            String text = readText(file, problems);
            if (text == null) continue;
            JsonElement root = parseJson(file, text, problems);
            if (root == null) continue;
            JsonArray array;
            try
            {
                array = entries(root, ContentPackManifest.REACTION_TEMPLATES, file);
            }
            catch (ContentPackException e)
            {
                problems.add(e.getMessage());
                continue;
            }
            if (entries + array.size() > MAX_CONTENT_ENTRIES)
            {
                problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES
                        + " reaction templates");
                return templates;
            }
            entries += array.size();
            for (int i = 0; i < array.size(); i++)
            {
                String where = file.getFileName() + ": templates[" + i + "]";
                if (!array.get(i).isJsonObject())
                {
                    problems.add(where + " must be a JSON object");
                    continue;
                }
                try
                {
                    ReactionTemplate template = ContentPackTemplateJson.parse(
                            array.get(i).getAsJsonObject(), where, patterns, knownSubstances);
                    if (!ids.add(template.id()))
                        throw new IllegalArgumentException("duplicate template id '" + template.id()
                                + "' inside the pack");
                    templates.add(template);
                }
                catch (RuntimeException e)
                {
                    problems.add(where + " rejected: " + message(e));
                }
            }
        }
        return templates;
    }

    // ------------------------------------------------------------------
    // reactions
    // ------------------------------------------------------------------

    private static List<Reaction> parseReactions(List<Path> files,
                                                 List<LoadedSubstance> substances,
                                                 Set<String> knownSubstances,
                                                 Problems problems)
    {
        List<Reaction> reactions = new ArrayList<>();
        if (files.isEmpty()) return reactions;
        Map<String, Substance> displaced = new LinkedHashMap<>();
        List<String> registered = new ArrayList<>();
        Set<String> localIds = new HashSet<>();
        for (LoadedSubstance loaded : substances) localIds.add(loaded.id());
        try
        {
            // The public reaction parser runs the mass/element/charge gate against
            // the global substance table, so the pack's substances have to be
            // visible while parsing. They are rolled back in the finally block.
            for (LoadedSubstance loaded : substances)
            {
                String formula = SubstanceManager.normalizeFormula(loaded.substance().formula());
                Substance previous = SubstanceManager.byFormula(formula).orElse(null);
                if (previous != null && !localIds.contains(previous.id()) && !displaced.containsKey(formula))
                    displaced.put(formula, previous);
                SubstanceManager.register(loaded.substance(), loaded.extras());
                registered.add(loaded.id());
            }
            Set<String> ids = new LinkedHashSet<>();
            int entries = 0;
            for (Path file : files)
            {
                String text = readText(file, problems);
                if (text == null) continue;
                JsonElement root = parseJson(file, text, problems);
                if (root == null) continue;
                JsonArray array;
                try
                {
                    array = entries(root, ContentPackManifest.REACTIONS, file);
                }
                catch (ContentPackException e)
                {
                    problems.add(e.getMessage());
                    continue;
                }
                if (entries + array.size() > MAX_CONTENT_ENTRIES)
                {
                    problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES + " reactions");
                    return reactions;
                }
                entries += array.size();
                for (int i = 0; i < array.size(); i++)
                {
                    String where = file.getFileName() + ": reactions[" + i + "]";
                    if (!array.get(i).isJsonObject())
                    {
                        problems.add(where + " must be a JSON object");
                        continue;
                    }
                    JsonObject object = array.get(i).getAsJsonObject();
                    try
                    {
                        for (String id : reactionSubstanceReferences(object))
                            if (!knownSubstances.contains(id))
                                throw new IllegalArgumentException("references unknown substance '" + id + "'");
                        Reaction reaction = ReactionRegistry.parse(object);
                        if (reaction == null)
                            throw new IllegalArgumentException("rejected by ReactionRegistry.parse "
                                    + "(invalid stoichiometry, kinetics or format; see the log)");
                        if (!ids.add(reaction.id()))
                            throw new IllegalArgumentException("duplicate reaction id '" + reaction.id()
                                    + "' inside the pack");
                        if (ReactionRegistry.get(reaction.id()).isPresent())
                            throw new IllegalArgumentException("reaction id '" + reaction.id()
                                    + "' is already registered globally");
                        reactions.add(reaction);
                    }
                    catch (RuntimeException e)
                    {
                        problems.add(where + " rejected: " + message(e));
                    }
                }
            }
        }
        finally
        {
            for (String id : registered) SubstanceManager.remove(id);
            for (Map.Entry<String, Substance> entry : displaced.entrySet())
            {
                if (SubstanceManager.byFormula(entry.getKey()).isEmpty())
                {
                    Substance previous = entry.getValue();
                    SubstanceManager.register(previous,
                            SubstanceManager.extras(previous.id()).orElse(SpeciesExtras.EMPTY));
                }
            }
        }
        return reactions;
    }

    private static Set<String> reactionSubstanceReferences(JsonObject reaction)
    {
        Set<String> ids = new LinkedHashSet<>();
        for (String key : List.of("inputs", "catalysts", "outputs"))
            collectAmountIds(reaction, key, ids);
        JsonElement channels = reaction.get("channels");
        if (channels != null && !channels.isJsonNull())
        {
            if (!channels.isJsonArray())
                throw new IllegalArgumentException("channels must be an array");
            JsonArray array = channels.getAsJsonArray();
            for (int i = 0; i < array.size(); i++)
            {
                if (!array.get(i).isJsonObject())
                    throw new IllegalArgumentException("channels[" + i + "] must be an object");
                for (String key : List.of("inputs", "catalysts", "outputs"))
                    collectAmountIds(array.get(i).getAsJsonObject(), key, ids);
            }
        }
        return ids;
    }

    private static void collectAmountIds(JsonObject holder, String key, Set<String> ids)
    {
        JsonElement element = holder.get(key);
        if (element == null || element.isJsonNull()) return;
        if (!element.isJsonArray())
            throw new IllegalArgumentException(key + " must be an array");
        for (JsonElement item : element.getAsJsonArray())
        {
            if (!item.isJsonObject() || !item.getAsJsonObject().has("id"))
                throw new IllegalArgumentException(key + " entries need an id");
            ids.add(item.getAsJsonObject().get("id").getAsString());
        }
    }

    // ------------------------------------------------------------------
    // routes
    // ------------------------------------------------------------------

    private static List<ContentPackRoute> parseRoutes(List<Path> files,
                                                      List<Reaction> packReactions,
                                                      Set<String> knownSubstances,
                                                      Problems problems)
    {
        List<ContentPackRoute> routes = new ArrayList<>();
        if (files.isEmpty()) return routes;
        Map<String, Reaction> reactions = new HashMap<>();
        for (Reaction reaction : packReactions) reactions.put(reaction.id(), reaction);
        Set<String> ids = new LinkedHashSet<>();
        int entries = 0;
        for (Path file : files)
        {
            String text = readText(file, problems);
            if (text == null) continue;
            JsonElement root = parseJson(file, text, problems);
            if (root == null) continue;
            JsonArray array;
            try
            {
                array = entries(root, ContentPackManifest.ROUTES, file);
            }
            catch (ContentPackException e)
            {
                problems.add(e.getMessage());
                continue;
            }
            if (entries + array.size() > MAX_CONTENT_ENTRIES)
            {
                problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES + " routes");
                return routes;
            }
            entries += array.size();
            for (int i = 0; i < array.size(); i++)
            {
                String where = file.getFileName() + ": routes[" + i + "]";
                if (!array.get(i).isJsonObject())
                {
                    problems.add(where + " must be a JSON object");
                    continue;
                }
                try
                {
                    ContentPackRoute route = parseRoute(array.get(i).getAsJsonObject(), where);
                    if (!ids.add(route.id()))
                        throw new IllegalArgumentException("duplicate route id '" + route.id()
                                + "' inside the pack");
                    validateRoute(route, reactions, knownSubstances);
                    routes.add(route);
                }
                catch (RuntimeException e)
                {
                    problems.add(where + " rejected: " + message(e));
                }
            }
        }
        return routes;
    }

    private static ContentPackRoute parseRoute(JsonObject object, String where)
    {
        rejectUnknown(object, Set.of("id", "target", "raw_materials", "steps"), where);
        String id = requiredString(object, "id", where);
        String target = requiredString(object, "target", where);
        List<String> rawMaterials = stringList(object, "raw_materials", where);
        List<String> steps = stringList(object, "steps", where);
        return new ContentPackRoute(id, target, rawMaterials, steps);
    }

    private static void validateRoute(ContentPackRoute route, Map<String, Reaction> knownReactions,
                                      Set<String> knownSubstances)
    {
        if (!knownSubstances.contains(route.target()))
            throw new IllegalArgumentException("target '" + route.target() + "' is not a registered substance");
        for (String material : route.rawMaterials())
            if (!knownSubstances.contains(material))
                throw new IllegalArgumentException("raw material '" + material
                        + "' is not a registered substance");
        Set<String> available = new LinkedHashSet<>(route.rawMaterials());
        Reaction previous = null;
        for (int i = 0; i < route.steps().size(); i++)
        {
            String stepId = route.steps().get(i);
            Reaction reaction = knownReactions.get(stepId);
            if (reaction == null) reaction = ReactionRegistry.get(stepId).orElse(null);
            if (reaction == null)
                throw new IllegalArgumentException("step '" + stepId + "' is not a known reaction");
            knownReactions.put(stepId, reaction);
            Set<String> inputs = reactionInputIds(reaction);
            for (String input : inputs)
                if (!available.contains(input))
                    throw new IllegalArgumentException("step '" + stepId + "' consumes '" + input
                            + "', which is neither a raw material nor produced by an earlier step");
            if (previous != null && Collections.disjoint(reactionOutputIds(previous), inputs))
                throw new IllegalArgumentException("step '" + stepId
                        + "' does not consume any product of the previous step '"
                        + previous.id() + "'");
            available.addAll(reactionOutputIds(reaction));
            previous = reaction;
        }
        if (!reactionOutputIds(previous).contains(route.target()))
            throw new IllegalArgumentException("last step '" + previous.id()
                    + "' does not produce the route target '" + route.target() + "'");
    }

    private static Set<String> reactionInputIds(Reaction reaction)
    {
        Set<String> ids = new LinkedHashSet<>();
        for (Reaction.Amount amount : reaction.inputs()) ids.add(amount.id());
        for (Reaction.Channel channel : reaction.channels())
            for (Reaction.Amount amount : channel.inputs()) ids.add(amount.id());
        return ids;
    }

    private static Set<String> reactionOutputIds(Reaction reaction)
    {
        Set<String> ids = new LinkedHashSet<>();
        for (Reaction.Amount amount : reaction.outputs()) ids.add(amount.id());
        for (Reaction.Channel channel : reaction.channels())
            for (Reaction.Amount amount : channel.outputs()) ids.add(amount.id());
        return ids;
    }

    // ------------------------------------------------------------------
    // schema 3 kinds
    // ------------------------------------------------------------------

    /**
     * Parses schema 3 {@code electrolytes} documents with the public ionic
     * loader. Each file is one strict {@code {"schema":1,"ions":[...]}} document;
     * duplicate ids inside the pack and ids already shipped by the bundled
     * {@link IonicRegistry#baseCatalog()} are rejected. Conflicts with an id
     * published by another content pack are detected atomically by
     * {@link ContentPackRuntime#install(ContentPack)} at apply time, so a pack
     * can be re-loaded after a hot reload without seeing its own ions.
     */
    private static List<IonicDescriptor> parseElectrolytes(List<Path> files, Problems problems)
    {
        List<IonicDescriptor> descriptors = new ArrayList<>();
        if (files.isEmpty()) return descriptors;
        Set<String> ids = new LinkedHashSet<>();
        int entries = 0;
        for (Path file : files)
        {
            String text = readText(file, problems);
            if (text == null) continue;
            List<IonicDescriptor> parsed;
            try
            {
                parsed = com.chemical.chemistry.ionic.IonicJsonLoader.parse(text);
            }
            catch (RuntimeException e)
            {
                problems.add(file.getFileName() + ": rejected: " + message(e));
                continue;
            }
            if (entries + parsed.size() > MAX_CONTENT_ENTRIES)
            {
                problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES
                        + " electrolytes");
                return descriptors;
            }
            entries += parsed.size();
            for (IonicDescriptor descriptor : parsed)
            {
                String id = descriptor.id().value();
                if (!ids.add(id))
                {
                    problems.add(file.getFileName() + ": duplicate ionic descriptor id '" + id
                            + "' inside the pack");
                    continue;
                }
                // only the bundled catalog is a conflict here: ids published by
                // the runtime overlay belong to packs and are checked for
                // cross-pack duplicates atomically by ContentPackRuntime
                if (IonicRegistry.baseCatalog().find(descriptor.id()).isPresent())
                {
                    problems.add(file.getFileName() + ": ionic descriptor id '" + id
                            + "' is already registered globally");
                    continue;
                }
                descriptors.add(descriptor);
            }
        }
        return descriptors;
    }

    private static Map<String, IonicDescriptor> knownIons(List<IonicDescriptor> packIons)
    {
        Map<String, IonicDescriptor> ions = new LinkedHashMap<>();
        for (IonicDescriptor descriptor : IonicRegistry.catalog().all())
            ions.put(descriptor.id().value(), descriptor);
        for (IonicDescriptor descriptor : packIons)
            ions.put(descriptor.id().value(), descriptor);
        return ions;
    }

    private static Map<String, String> knownFormulas(List<LoadedSubstance> substances)
    {
        Map<String, String> formulas = new LinkedHashMap<>();
        for (Substance substance : SubstanceManager.all())
            formulas.put(substance.id(), substance.formula());
        for (LoadedSubstance loaded : substances)
            formulas.put(loaded.id(), loaded.substance().formula());
        return formulas;
    }

    private static List<ContentPackEquilibrium> parseEquilibria(List<Path> files,
                                                                Set<String> knownSubstances,
                                                                Map<String, IonicDescriptor> knownIons,
                                                                Problems problems)
    {
        List<ContentPackEquilibrium> equilibria = new ArrayList<>();
        if (files.isEmpty()) return equilibria;
        Set<String> knownSpecies = new LinkedHashSet<>(knownSubstances);
        knownSpecies.addAll(knownIons.keySet());
        Set<String> ids = new LinkedHashSet<>();
        int entries = 0;
        for (Path file : files)
        {
            String text = readText(file, problems);
            if (text == null) continue;
            JsonElement root = parseJson(file, text, problems);
            if (root == null) continue;
            JsonArray array;
            try
            {
                array = documentEntries(root, ContentPackManifest.EQUILIBRIA, file);
            }
            catch (ContentPackException e)
            {
                problems.add(e.getMessage());
                continue;
            }
            if (entries + array.size() > MAX_CONTENT_ENTRIES)
            {
                problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES + " equilibria");
                return equilibria;
            }
            entries += array.size();
            for (int i = 0; i < array.size(); i++)
            {
                String where = file.getFileName() + ": equilibria[" + i + "]";
                if (!array.get(i).isJsonObject())
                {
                    problems.add(where + " must be a JSON object");
                    continue;
                }
                try
                {
                    ContentPackEquilibrium equilibrium = ContentPackEquilibrium.parse(
                            array.get(i).getAsJsonObject(), where, knownSpecies);
                    if (!ids.add(equilibrium.id()))
                        throw new IllegalArgumentException("duplicate equilibrium id '"
                                + equilibrium.id() + "' inside the pack");
                    equilibria.add(equilibrium);
                }
                catch (RuntimeException e)
                {
                    problems.add(where + " rejected: " + message(e));
                }
            }
        }
        return equilibria;
    }

    /**
     * Parses schema 3 {@code sandbox_templates} documents with the public
     * capability-template loader and cross-checks every fixed product species
     * against the packed and global substances.
     */
    private static List<com.chemical.core.reaction.sandbox.ReactionTemplate> parseSandboxTemplates(
            List<Path> files, Set<String> knownSubstances, Problems problems)
    {
        List<com.chemical.core.reaction.sandbox.ReactionTemplate> templates = new ArrayList<>();
        if (files.isEmpty()) return templates;
        Set<String> ids = new LinkedHashSet<>();
        int entries = 0;
        for (Path file : files)
        {
            String text = readText(file, problems);
            if (text == null) continue;
            List<com.chemical.core.reaction.sandbox.ReactionTemplate> parsed;
            try
            {
                parsed = TemplateJsonLoader.parse(text);
            }
            catch (RuntimeException e)
            {
                problems.add(file.getFileName() + ": rejected: " + message(e));
                continue;
            }
            if (entries + parsed.size() > MAX_CONTENT_ENTRIES)
            {
                problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES
                        + " sandbox templates");
                return templates;
            }
            entries += parsed.size();
            for (com.chemical.core.reaction.sandbox.ReactionTemplate template : parsed)
            {
                if (!ids.add(template.id()))
                {
                    problems.add(file.getFileName() + ": duplicate sandbox template id '"
                            + template.id() + "' inside the pack");
                    continue;
                }
                Set<String> products = sandboxProducts(template);
                boolean rejected = false;
                for (String product : products)
                {
                    if (!knownSubstances.contains(product))
                    {
                        problems.add(file.getFileName() + ": sandbox template '" + template.id()
                                + "' produces unknown substance '" + product + "'");
                        rejected = true;
                    }
                }
                if (!rejected) templates.add(template);
            }
        }
        return templates;
    }

    /** Fixed product species of a parsed capability template. */
    static Set<String> sandboxProducts(com.chemical.core.reaction.sandbox.ReactionTemplate template)
    {
        if (!(template instanceof JsonReactionTemplate json))
            throw new IllegalArgumentException("sandbox template '" + template.id()
                    + "' has no fixed product list");
        Set<String> products = new LinkedHashSet<>();
        for (var species : json.products().keySet()) products.add(species.value());
        return products;
    }

    private static List<ContentPackIonicReaction> parseIonicReactions(List<Path> files,
                                                                      Map<String, IonicDescriptor> knownIons,
                                                                      Map<String, String> knownFormulas,
                                                                      Problems problems)
    {
        List<ContentPackIonicReaction> reactions = new ArrayList<>();
        if (files.isEmpty()) return reactions;
        Set<String> ids = new LinkedHashSet<>();
        int entries = 0;
        for (Path file : files)
        {
            String text = readText(file, problems);
            if (text == null) continue;
            JsonElement root = parseJson(file, text, problems);
            if (root == null) continue;
            JsonArray array;
            try
            {
                array = documentEntries(root, ContentPackManifest.IONIC_REACTIONS, file);
            }
            catch (ContentPackException e)
            {
                problems.add(e.getMessage());
                continue;
            }
            if (entries + array.size() > MAX_CONTENT_ENTRIES)
            {
                problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES
                        + " ionic reactions");
                return reactions;
            }
            entries += array.size();
            for (int i = 0; i < array.size(); i++)
            {
                String where = file.getFileName() + ": ionic_reactions[" + i + "]";
                if (!array.get(i).isJsonObject())
                {
                    problems.add(where + " must be a JSON object");
                    continue;
                }
                try
                {
                    ContentPackIonicReaction reaction = ContentPackIonicReaction.parse(
                            array.get(i).getAsJsonObject(), where, knownIons, knownFormulas);
                    if (!ids.add(reaction.id()))
                        throw new IllegalArgumentException("duplicate ionic reaction id '"
                                + reaction.id() + "' inside the pack");
                    reactions.add(reaction);
                }
                catch (RuntimeException e)
                {
                    problems.add(where + " rejected: " + message(e));
                }
            }
        }
        return reactions;
    }

    private static List<ContentPackChain> parseChains(List<Path> files,
                                                       List<com.chemical.core.reaction.sandbox.ReactionTemplate> sandboxTemplates,
                                                       Set<String> knownSubstances,
                                                       Problems problems)
    {
        List<ContentPackChain> chains = new ArrayList<>();
        if (files.isEmpty()) return chains;
        Map<String, com.chemical.core.reaction.sandbox.ReactionTemplate> templates =
                new LinkedHashMap<>();
        for (com.chemical.core.reaction.sandbox.ReactionTemplate template : sandboxTemplates)
            templates.put(template.id(), template);
        Set<String> ids = new LinkedHashSet<>();
        int entries = 0;
        for (Path file : files)
        {
            String text = readText(file, problems);
            if (text == null) continue;
            JsonElement root = parseJson(file, text, problems);
            if (root == null) continue;
            JsonArray array;
            try
            {
                array = documentEntries(root, ContentPackManifest.CHAINS, file);
            }
            catch (ContentPackException e)
            {
                problems.add(e.getMessage());
                continue;
            }
            if (entries + array.size() > MAX_CONTENT_ENTRIES)
            {
                problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES + " chains");
                return chains;
            }
            entries += array.size();
            for (int i = 0; i < array.size(); i++)
            {
                String where = file.getFileName() + ": chains[" + i + "]";
                if (!array.get(i).isJsonObject())
                {
                    problems.add(where + " must be a JSON object");
                    continue;
                }
                try
                {
                    ContentPackChain chain = ContentPackChain.parse(
                            array.get(i).getAsJsonObject(), where, knownSubstances, templates);
                    if (!ids.add(chain.id()))
                        throw new IllegalArgumentException("duplicate chain id '" + chain.id()
                                + "' inside the pack");
                    chains.add(chain);
                }
                catch (RuntimeException e)
                {
                    problems.add(where + " rejected: " + message(e));
                }
            }
        }
        return chains;
    }

    private static List<ContentPackGuide> parseGuides(List<Path> files, Problems problems,
                                                       Set<String> declaredIds)
    {
        List<ContentPackGuide> guides = new ArrayList<>();
        if (files.isEmpty()) return guides;
        Set<String> ids = new LinkedHashSet<>();
        int entries = 0;
        for (Path file : files)
        {
            String text = readText(file, problems);
            if (text == null) continue;
            JsonElement root = parseJson(file, text, problems);
            if (root == null) continue;
            JsonArray array;
            try
            {
                array = documentEntries(root, ContentPackManifest.GUIDES, file);
            }
            catch (ContentPackException e)
            {
                problems.add(e.getMessage());
                continue;
            }
            if (entries + array.size() > MAX_CONTENT_ENTRIES)
            {
                problems.add("content pack declares more than " + MAX_CONTENT_ENTRIES + " guides");
                return guides;
            }
            entries += array.size();
            for (int i = 0; i < array.size(); i++)
            {
                String where = file.getFileName() + ": guides[" + i + "]";
                if (!array.get(i).isJsonObject())
                {
                    problems.add(where + " must be a JSON object");
                    continue;
                }
                // Best-effort id capture for disable signals even when the entry
                // is rejected: an explicit disabled/removed id must be able to
                // match a declared guide.
                JsonObject raw = array.get(i).getAsJsonObject();
                JsonElement rawId = raw.get("id");
                if (rawId != null && rawId.isJsonPrimitive()
                        && rawId.getAsJsonPrimitive().isString())
                {
                    String declared = rawId.getAsString().trim();
                    if (!declared.isEmpty()) declaredIds.add(declared);
                }
                try
                {
                    ContentPackGuide guide = ContentPackGuide.parse(
                            raw, where);
                    if (!ids.add(guide.id()))
                        throw new IllegalArgumentException("duplicate guide id '" + guide.id()
                                + "' inside the pack");
                    declaredIds.add(guide.id());
                    guides.add(guide);
                }
                catch (RuntimeException e)
                {
                    problems.add(where + " rejected: " + message(e));
                }
            }
        }
        return guides;
    }

    /**
     * Reads one schema 3/4 declaration document {@code {"schema":1,"<key>":[...]}}.
     * Unlike the v2 kinds a bare array is not accepted; unknown document fields
     * are rejected so a typo cannot silently hide a declaration.
     */
    private static JsonArray documentEntries(JsonElement root, String arrayKey, Path file)
    {
        if (root == null || !root.isJsonObject())
            throw new ContentPackException(List.of(file.getFileName()
                    + ": expected a JSON object {\"schema\":1,\"" + arrayKey + "\":[...]}"));
        JsonObject document = root.getAsJsonObject();
        for (String field : document.keySet())
            if (!"schema".equals(field) && !arrayKey.equals(field))
                throw new ContentPackException(List.of(file.getFileName()
                        + ": unknown document field '" + field + "'"));
        if (document.has("schema") && !document.get("schema").isJsonNull())
        {
            int schema;
            try
            {
                schema = document.get("schema").getAsInt();
            }
            catch (RuntimeException e)
            {
                throw new ContentPackException(List.of(file.getFileName()
                        + ": schema must be the integer 1"));
            }
            if (schema != 1)
                throw new ContentPackException(List.of(file.getFileName()
                        + ": unsupported document schema " + schema + " (expected 1)"));
        }
        JsonElement array = document.get(arrayKey);
        if (array == null || !array.isJsonArray())
            throw new ContentPackException(List.of(file.getFileName()
                    + ": missing '" + arrayKey + "' array"));
        return array.getAsJsonArray();
    }

    // ------------------------------------------------------------------
    // shared JSON helpers
    // ------------------------------------------------------------------

    private static Set<String> knownSubstances(List<LoadedSubstance> substances)
    {
        Set<String> known = new LinkedHashSet<>();
        for (Substance substance : SubstanceManager.all()) known.add(substance.id());
        for (LoadedSubstance loaded : substances) known.add(loaded.id());
        return known;
    }

    private static JsonElement parseJson(Path file, String text, Problems problems)
    {
        try
        {
            JsonElement root = JsonParser.parseString(text);
            String nonFinite = findNonFinite(root);
            if (nonFinite != null)
            {
                problems.add(file.getFileName() + ": " + nonFinite);
                return null;
            }
            return root;
        }
        catch (RuntimeException e)
        {
            problems.add(file.getFileName() + ": invalid JSON (" + message(e) + ")");
            return null;
        }
    }

    private static JsonArray entries(JsonElement root, String kind, Path file)
    {
        String arrayKey = ARRAY_KEYS.getOrDefault(kind, kind);
        if (root != null && root.isJsonArray()) return root.getAsJsonArray();
        if (root != null && root.isJsonObject())
        {
            JsonElement array = root.getAsJsonObject().get(arrayKey);
            if (array != null && array.isJsonArray()) return array.getAsJsonArray();
        }
        throw new ContentPackException(List.of(file.getFileName()
                + ": expected an array or {\"" + arrayKey + "\":[...]}"));
    }

    private static String findNonFinite(JsonElement element)
    {
        if (element == null) return null;
        if (element.isJsonArray())
        {
            for (JsonElement child : element.getAsJsonArray())
            {
                String problem = findNonFinite(child);
                if (problem != null) return problem;
            }
            return null;
        }
        if (element.isJsonObject())
        {
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet())
            {
                String problem = findNonFinite(entry.getValue());
                if (problem != null) return "non-finite number in field '" + entry.getKey() + "'";
            }
            return null;
        }
        if (!element.isJsonPrimitive()) return null;
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isNumber())
        {
            double value;
            try
            {
                value = primitive.getAsDouble();
            }
            catch (RuntimeException e)
            {
                return "unparseable number";
            }
            if (!Double.isFinite(value)) return "non-finite number '" + value + "'";
            return null;
        }
        if (primitive.isString())
        {
            String text = primitive.getAsString().trim().toLowerCase(Locale.ROOT);
            if (NON_FINITE_LITERALS.contains(text)) return "non-finite number '" + text + "'";
        }
        return null;
    }

    private static String requiredString(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + "." + field + " must be a string");
        String value = element.getAsString().trim();
        if (value.isEmpty()) throw new IllegalArgumentException(where + "." + field + " must not be blank");
        return value;
    }

    private static List<String> stringList(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull()) return List.of();
        if (!element.isJsonArray())
            throw new IllegalArgumentException(where + "." + field + " must be an array of strings");
        List<String> values = new ArrayList<>();
        for (JsonElement item : element.getAsJsonArray())
        {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException(where + "." + field + " must contain strings");
            String value = item.getAsString().trim();
            if (value.isEmpty())
                throw new IllegalArgumentException(where + "." + field + " must not contain blanks");
            values.add(value);
        }
        return List.copyOf(values);
    }

    private static void rejectUnknown(JsonObject object, Set<String> allowed, String where)
    {
        for (String field : object.keySet())
            if (!allowed.contains(field))
                throw new IllegalArgumentException(where + " has unknown field '" + field + "'");
    }

    private static String message(Throwable throwable)
    {
        String message = throwable == null ? null : throwable.getMessage();
        return message == null || message.isBlank()
                ? (throwable == null ? "unknown error" : throwable.getClass().getSimpleName())
                : message;
    }

    /** Bounded problem collector; the loader reports at most MAX_REPORT_ENTRIES. */
    private static final class Problems
    {
        private final List<String> messages = new ArrayList<>();
        private boolean truncated;

        void add(String message)
        {
            if (message == null || message.isBlank()) return;
            if (messages.size() >= MAX_PROBLEMS)
            {
                truncated = true;
                return;
            }
            messages.add(message);
        }

        boolean has()
        {
            return !messages.isEmpty();
        }

        ContentPackException exception()
        {
            List<String> problems = new ArrayList<>(messages);
            if (truncated) problems.add("... more validation problems were truncated");
            return new ContentPackException(problems);
        }
    }
}
