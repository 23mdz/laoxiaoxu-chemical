package com.chemical.content;

import com.chemical.core.electrolyte.IonicDescriptor;
import com.chemical.core.sandbox.FunctionalGroupPattern;
import com.chemical.core.sandbox.ReactionTemplate;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Read-only view of the most recently applied content pack.
 *
 * <p>The global tables ({@code SubstanceManager}, {@code ReactionRegistry}) are
 * the source of truth for the registered entries; this registry keeps the
 * pack-only content (functional-group patterns, reaction templates, route
 * declarations and the schema 3 kinds) that has no global table, plus the ids
 * the pack contributed so a command, the GUI or a test can audit what came from
 * the pack and {@link #reset()} it between loads.</p>
 */
public final class ContentPackRegistry
{
    private static volatile Entry current = Entry.empty();

    private ContentPackRegistry()
    {
    }

    /** Immutable snapshot of one applied pack. */
    public record Entry(String packId,
                        Path directory,
                        int schemaVersion,
                        Map<String, FunctionalGroupPattern> patterns,
                        Map<String, ReactionTemplate> templates,
                        Map<String, ContentPackRoute> routes,
                        Map<String, IonicDescriptor> electrolytes,
                        Map<String, ContentPackEquilibrium> equilibria,
                         Map<String, com.chemical.core.reaction.sandbox.ReactionTemplate> sandboxTemplates,
                        Map<String, ContentPackIonicReaction> ionicReactions,
                        Map<String, ContentPackChain> chains,
                        Set<String> substanceIds,
                        Set<String> reactionIds,
                        PackIdentity identity)
    {
        public Entry
        {
            packId = packId == null ? "" : packId;
            patterns = patterns == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(patterns));
            templates = templates == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(templates));
            routes = routes == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(routes));
            electrolytes = electrolytes == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(electrolytes));
            equilibria = equilibria == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(equilibria));
            sandboxTemplates = sandboxTemplates == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(sandboxTemplates));
            ionicReactions = ionicReactions == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(ionicReactions));
            chains = chains == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(chains));
            substanceIds = substanceIds == null ? Set.of()
                    : Collections.unmodifiableSet(new LinkedHashSet<>(substanceIds));
            reactionIds = reactionIds == null ? Set.of()
                    : Collections.unmodifiableSet(new LinkedHashSet<>(reactionIds));
            if (identity != null && !identity.packId().equals(packId))
                throw new IllegalArgumentException("entry pack id must match its identity");
        }

        /** Pre-identity constructor kept for source compatibility (identity is null). */
        public Entry(String packId,
                     Path directory,
                     int schemaVersion,
                     Map<String, FunctionalGroupPattern> patterns,
                     Map<String, ReactionTemplate> templates,
                     Map<String, ContentPackRoute> routes,
                     Map<String, IonicDescriptor> electrolytes,
                     Map<String, ContentPackEquilibrium> equilibria,
                     Map<String, com.chemical.core.reaction.sandbox.ReactionTemplate> sandboxTemplates,
                     Map<String, ContentPackIonicReaction> ionicReactions,
                     Map<String, ContentPackChain> chains,
                     Set<String> substanceIds,
                     Set<String> reactionIds)
        {
            this(packId, directory, schemaVersion, patterns, templates, routes, electrolytes,
                    equilibria, sandboxTemplates, ionicReactions, chains, substanceIds,
                    reactionIds, null);
        }

        public static Entry empty()
        {
            return new Entry("", null, 0, Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                    Map.of(), Map.of(), Map.of(), Set.of(), Set.of(), null);
        }

        public boolean loaded()
        {
            return !packId.isEmpty();
        }
    }

    /** Installs a successfully applied pack as the current snapshot. */
    static synchronized void install(ContentPack pack)
    {
        Map<String, FunctionalGroupPattern> patterns = new LinkedHashMap<>();
        for (FunctionalGroupPattern pattern : pack.patterns()) patterns.put(pattern.id(), pattern);
        Map<String, ReactionTemplate> templates = new LinkedHashMap<>();
        for (ReactionTemplate template : pack.templates()) templates.put(template.id(), template);
        Map<String, ContentPackRoute> routes = new LinkedHashMap<>();
        for (ContentPackRoute route : pack.routes()) routes.put(route.id(), route);
        Map<String, IonicDescriptor> electrolytes = new LinkedHashMap<>();
        for (IonicDescriptor descriptor : pack.electrolytes())
            electrolytes.put(descriptor.id().value(), descriptor);
        Map<String, ContentPackEquilibrium> equilibria = new LinkedHashMap<>();
        for (ContentPackEquilibrium equilibrium : pack.equilibria())
            equilibria.put(equilibrium.id(), equilibrium);
        Map<String, com.chemical.core.reaction.sandbox.ReactionTemplate> sandboxTemplates =
                new LinkedHashMap<>();
        for (com.chemical.core.reaction.sandbox.ReactionTemplate template : pack.sandboxTemplates())
            sandboxTemplates.put(template.id(), template);
        Map<String, ContentPackIonicReaction> ionicReactions = new LinkedHashMap<>();
        for (ContentPackIonicReaction reaction : pack.ionicReactions())
            ionicReactions.put(reaction.id(), reaction);
        Map<String, ContentPackChain> chains = new LinkedHashMap<>();
        for (ContentPackChain chain : pack.chains()) chains.put(chain.id(), chain);
        Set<String> substanceIds = new LinkedHashSet<>();
        for (ContentPack.LoadedSubstance substance : pack.substances()) substanceIds.add(substance.id());
        Set<String> reactionIds = new LinkedHashSet<>();
        for (com.chemical.reaction.Reaction reaction : pack.reactions()) reactionIds.add(reaction.id());
        current = new Entry(pack.packId(), pack.directory(), pack.manifest().schemaVersion(),
                patterns, templates, routes, electrolytes, equilibria, sandboxTemplates,
                ionicReactions, chains, substanceIds, reactionIds, pack.identity());
    }

    /** Forgets the current snapshot (does not unregister the global entries). */
    public static synchronized void reset()
    {
        current = Entry.empty();
    }

    /** Restores a previously captured entry (content-pack transaction rollback). */
    static synchronized void restore(Entry entry)
    {
        current = entry == null ? Entry.empty() : entry;
    }

    public static Entry entry()
    {
        return current;
    }

    public static boolean loaded()
    {
        return current.loaded();
    }

    public static String packId()
    {
        return current.packId();
    }

    /** Resolved identity of the most recently applied pack; null when none is loaded. */
    public static PackIdentity identity()
    {
        return current.identity();
    }

    /** Resolved version text of the snapshot; empty when none is loaded. */
    public static String version()
    {
        PackIdentity identity = current.identity();
        return identity == null ? "" : identity.versionText();
    }

    /** True when the snapshot's identity was derived from a legacy manifest. */
    public static boolean legacyIdentity()
    {
        PackIdentity identity = current.identity();
        return identity != null && identity.legacyIdentity();
    }

    public static int schemaVersion()
    {
        return current.schemaVersion();
    }

    public static Path directory()
    {
        return current.directory();
    }

    /** Functional-group patterns contributed by the pack, keyed by pattern id. */
    public static Map<String, FunctionalGroupPattern> patterns()
    {
        return current.patterns();
    }

    /** Reaction templates contributed by the pack, keyed by template id. */
    public static Map<String, ReactionTemplate> templates()
    {
        return current.templates();
    }

    /** Route declarations contributed by the pack, keyed by route id. */
    public static Map<String, ContentPackRoute> routes()
    {
        return current.routes();
    }

    /** Schema 3 ionic descriptors contributed by the pack, keyed by id. */
    public static Map<String, IonicDescriptor> electrolytes()
    {
        return current.electrolytes();
    }

    /** Schema 3 acid/base equilibria contributed by the pack, keyed by id. */
    public static Map<String, ContentPackEquilibrium> equilibria()
    {
        return current.equilibria();
    }

    /** Schema 3 capability sandbox templates contributed by the pack, keyed by id. */
    public static Map<String, com.chemical.core.reaction.sandbox.ReactionTemplate> sandboxTemplates()
    {
        return current.sandboxTemplates();
    }

    /** Schema 3 ion-level reactions contributed by the pack, keyed by id. */
    public static Map<String, ContentPackIonicReaction> ionicReactions()
    {
        return current.ionicReactions();
    }

    /** Schema 3 sandbox template chains contributed by the pack, keyed by id. */
    public static Map<String, ContentPackChain> chains()
    {
        return current.chains();
    }

    /** Substance ids the pack registered. */
    public static Set<String> substanceIds()
    {
        return current.substanceIds();
    }

    /** Reaction ids the pack registered. */
    public static Set<String> reactionIds()
    {
        return current.reactionIds();
    }
}
