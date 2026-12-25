package com.chemical.chemistry.ionic;

import com.chemical.core.electrolyte.IonicCatalog;
import com.chemical.core.electrolyte.IonicDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Process-wide catalog of ionic species loaded from JSON.
 *
 * <p>A loader call parses everything first and publishes the catalog only on
 * success; a failed load leaves the previous catalog untouched. Duplicate ids
 * across files are rejected instead of letting one file shadow another.</p>
 *
 * <p>The class is plain Java (no Minecraft imports) so the headless tests can
 * use it before the mod bootstrap exists. {@link #loadBuiltin()} reads the
 * bundled {@code data/chemical/electrolytes/ions.json} from the classpath; the
 * mod does not have to call it.</p>
 *
 * <p>Content packs (schema 3 {@code electrolytes}, P4.4-2) are published as a
 * separate <em>overlay</em> on top of the bundled/base catalog through
 * {@link #setPublished(Collection)}. The overlay is replaced as a whole and
 * never contains a bundled id, so a failed pack keeps the previous catalog, and
 * {@link #baseCatalog()} still reports the ids shipped by the game data.</p>
 */
public final class IonicRegistry
{
    /** Bundled dataset inside the mod jar and on the test runtime classpath. */
    public static final String BUILTIN_RESOURCE = "/data/chemical/electrolytes/ions.json";

    /** Last full load ({@link #loadDirectory}/{@link #loadBuiltin}), without pack content. */
    private static volatile IonicCatalog base = IonicCatalog.MapIonicCatalog.empty();
    /** Content-pack overlay, empty until a pack publishes electrolytes. */
    private static volatile Map<SpeciesId, IonicDescriptor> published = Map.of();
    /** Effective catalog: the base catalog plus the content-pack overlay. */
    private static volatile IonicCatalog catalog = base;
    /**
     * Monotonic revision of the catalog. Every successful mutation bumps it so
     * consumers (the sandbox runner, the content-pack runtime) can detect that
     * cached views are stale.
     */
    private static volatile long generation;

    private IonicRegistry()
    {
    }

    /** Current catalog (base plus content-pack overlay); never null. */
    public static IonicCatalog catalog()
    {
        return catalog;
    }

    /**
     * Catalog shipped by the game data, without the content-pack overlay. Used
     * to reject a pack that would shadow a bundled ionic species.
     */
    public static IonicCatalog baseCatalog()
    {
        return base;
    }

    /** Content-pack overlay currently published, keyed by id; never null. */
    public static Map<SpeciesId, IonicDescriptor> published()
    {
        return published;
    }

    /** Catalog revision; changes on every successful load/publish/clear. */
    public static long generation()
    {
        return generation;
    }

    /**
     * Parses every {@code *.json} file under {@code directory} (sorted by path)
     * and publishes the merged catalog.
     *
     * @throws IOException              when a file cannot be read
     * @throws IllegalArgumentException when the directory has no JSON file or
     *                                  the data is malformed/duplicated
     */
    public static synchronized IonicCatalog loadDirectory(Path directory) throws IOException
    {
        if (directory == null)
            throw new IllegalArgumentException("ion data directory is required");
        if (!Files.isDirectory(directory))
            throw new IllegalArgumentException("not an ion data directory: " + directory);

        List<Path> files;
        try (Stream<Path> walk = Files.walk(directory))
        {
            files = walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
        if (files.isEmpty())
            throw new IllegalArgumentException("no ion JSON file under " + directory);

        Map<SpeciesId, IonicDescriptor> byId = new LinkedHashMap<>();
        for (Path file : files)
        {
            for (IonicDescriptor descriptor : IonicJsonLoader.parseFile(file))
            {
                if (byId.putIfAbsent(descriptor.id(), descriptor) != null)
                    throw new IllegalArgumentException("duplicate ionic species '" + descriptor.id()
                            + "' across ion data files (last read " + file + ")");
            }
        }
        publishBase(new IonicCatalog.MapIonicCatalog(byId.values()));
        return catalog;
    }

    /**
     * Loads the bundled {@code data/chemical/electrolytes/ions.json} resource
     * and publishes it.
     *
     * @throws IllegalStateException when the resource is missing or unreadable
     * @throws IllegalArgumentException when the bundled data is malformed
     */
    public static synchronized IonicCatalog loadBuiltin()
    {
        try (InputStream stream = IonicRegistry.class.getResourceAsStream(BUILTIN_RESOURCE))
        {
            if (stream == null)
                throw new IllegalStateException("bundled ion resource not found: " + BUILTIN_RESOURCE);
            String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            publishBase(new IonicCatalog.MapIonicCatalog(
                    IonicJsonLoader.parse(json, "bundled " + BUILTIN_RESOURCE)));
            return catalog;
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled ion resource " + BUILTIN_RESOURCE, e);
        }
    }

    /**
     * Replaces the content-pack overlay atomically.
     *
     * <p>The whole overlay is validated first: a descriptor may not repeat an
     * id inside the batch and may not shadow an id of {@link #baseCatalog()}.
     * Only when the batch is valid is the effective catalog swapped and the
     * revision bumped; on failure the previous catalog is unchanged.</p>
     *
     * @param descriptors pack electrolytes; {@code null}/empty clears the overlay
     * @return the merged catalog
     * @throws IllegalArgumentException when an id is duplicated or bundled
     */
    public static synchronized IonicCatalog setPublished(Collection<IonicDescriptor> descriptors)
    {
        Map<SpeciesId, IonicDescriptor> overlay = new LinkedHashMap<>();
        if (descriptors != null)
        {
            for (IonicDescriptor descriptor : descriptors)
            {
                if (descriptor == null)
                    throw new IllegalArgumentException("null ionic descriptor in content-pack overlay");
                if (overlay.putIfAbsent(descriptor.id(), descriptor) != null)
                    throw new IllegalArgumentException("duplicate ionic species '"
                            + descriptor.id().value() + "' in the content-pack overlay");
                if (base.find(descriptor.id()).isPresent())
                    throw new IllegalArgumentException("ionic species '" + descriptor.id().value()
                            + "' is already in the bundled catalog");
            }
        }
        Map<SpeciesId, IonicDescriptor> merged = new LinkedHashMap<>();
        for (IonicDescriptor descriptor : base.all()) merged.put(descriptor.id(), descriptor);
        merged.putAll(overlay);
        catalog = new IonicCatalog.MapIonicCatalog(merged.values());
        published = Collections.unmodifiableMap(overlay);
        generation++;
        return catalog;
    }

    /**
     * Immutable snapshot of the base catalog and the content-pack overlay. Used
     * by the content-pack transaction rollback (ADR-001 D4/P1b).
     */
    public record Snapshot(Map<SpeciesId, IonicDescriptor> base,
                           Map<SpeciesId, IonicDescriptor> published)
    {
        public Snapshot
        {
            base = Collections.unmodifiableMap(new LinkedHashMap<>(base));
            published = Collections.unmodifiableMap(new LinkedHashMap<>(published));
        }
    }

    /** Captures the base catalog and the current overlay. */
    public static synchronized Snapshot snapshot()
    {
        Map<SpeciesId, IonicDescriptor> baseMap = new LinkedHashMap<>();
        for (IonicDescriptor descriptor : base.all()) baseMap.put(descriptor.id(), descriptor);
        return new Snapshot(baseMap, published);
    }

    /** Restores a snapshot taken by {@link #snapshot()} and bumps the revision. */
    public static synchronized void restore(Snapshot snapshot)
    {
        if (snapshot == null) return;
        base = new IonicCatalog.MapIonicCatalog(snapshot.base().values());
        published = snapshot.published();
        Map<SpeciesId, IonicDescriptor> merged = new LinkedHashMap<>(snapshot.base());
        merged.putAll(snapshot.published());
        catalog = new IonicCatalog.MapIonicCatalog(merged.values());
        generation++;
    }

    /** Replaces the base catalog; a full load invalidates every pack overlay. */
    private static void publishBase(IonicCatalog next)
    {
        base = next;
        published = Map.of();
        catalog = next;
        generation++;
    }

    /** Clears the published catalog (test/reload support). */
    static synchronized void clear()
    {
        base = IonicCatalog.MapIonicCatalog.empty();
        published = Map.of();
        catalog = base;
        generation++;
    }
}
