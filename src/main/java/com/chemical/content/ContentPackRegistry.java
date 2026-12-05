package com.chemical.content;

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
 * pack-only content (functional-group patterns, reaction templates and route
 * declarations) that has no global table, plus the ids the pack contributed so
 * a command, the GUI or a test can audit what came from the pack and
 * {@link #reset()} it between loads.</p>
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
                        Set<String> substanceIds,
                        Set<String> reactionIds)
    {
        public Entry
        {
            packId = packId == null ? "" : packId;
            patterns = patterns == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(patterns));
            templates = templates == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(templates));
            routes = routes == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(routes));
            substanceIds = substanceIds == null ? Set.of()
                    : Collections.unmodifiableSet(new LinkedHashSet<>(substanceIds));
            reactionIds = reactionIds == null ? Set.of()
                    : Collections.unmodifiableSet(new LinkedHashSet<>(reactionIds));
        }

        public static Entry empty()
        {
            return new Entry("", null, 0, Map.of(), Map.of(), Map.of(), Set.of(), Set.of());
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
        Set<String> substanceIds = new LinkedHashSet<>();
        for (ContentPack.LoadedSubstance substance : pack.substances()) substanceIds.add(substance.id());
        Set<String> reactionIds = new LinkedHashSet<>();
        for (com.chemical.reaction.Reaction reaction : pack.reactions()) reactionIds.add(reaction.id());
        current = new Entry(pack.packId(), pack.directory(), pack.manifest().schemaVersion(),
                patterns, templates, routes, substanceIds, reactionIds);
    }

    /** Forgets the current snapshot (does not unregister the global entries). */
    public static synchronized void reset()
    {
        current = Entry.empty();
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
