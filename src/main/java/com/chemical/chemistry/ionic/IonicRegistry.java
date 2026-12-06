package com.chemical.chemistry.ionic;

import com.chemical.core.electrolyte.IonicCatalog;
import com.chemical.core.electrolyte.IonicDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
 */
public final class IonicRegistry
{
    /** Bundled dataset inside the mod jar and on the test runtime classpath. */
    public static final String BUILTIN_RESOURCE = "/data/chemical/electrolytes/ions.json";

    private static volatile IonicCatalog catalog = IonicCatalog.MapIonicCatalog.empty();

    private IonicRegistry()
    {
    }

    /** Current catalog; never null. */
    public static IonicCatalog catalog()
    {
        return catalog;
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
        catalog = new IonicCatalog.MapIonicCatalog(byId.values());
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
            catalog = new IonicCatalog.MapIonicCatalog(
                    IonicJsonLoader.parse(json, "bundled " + BUILTIN_RESOURCE));
            return catalog;
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled ion resource " + BUILTIN_RESOURCE, e);
        }
    }

    /** Clears the published catalog (test/reload support). */
    static synchronized void clear()
    {
        catalog = IonicCatalog.MapIonicCatalog.empty();
    }
}
