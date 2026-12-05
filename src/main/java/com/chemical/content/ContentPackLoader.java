package com.chemical.content;

import com.chemical.ChemicalMod;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.forgespi.language.IModFileInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Collects {@code content_pack.json} manifests from every loaded mod (mod jar
 * resources) plus {@code config/chemical/content_pack.json}, merges their
 * deletion lists and applies them, then loads standalone pack directories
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
 */
public final class ContentPackLoader
{
    private static ContentPackManifest lastManifest = ContentPackManifest.empty();
    private static ContentPackLoadReport lastReport =
            ContentPackLoadReport.builder("none").build();
    /** Packs applied by the game entry point, so a second load call is a no-op until a reload. */
    private static final Map<Path, Set<String>> LOADED_PACKS = new LinkedHashMap<>();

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
     * Reads and applies every manifest and content pack; safe to call on every
     * reload. Never throws: failures end up in the returned report and the log.
     */
    public static ContentPackLoadReport loadAndApply()
    {
        ContentPackLoadReport.Builder combined = ContentPackLoadReport.builder("content-packs");
        ContentPackManifest merged = ContentPackManifest.empty();
        Set<Path> seen = new LinkedHashSet<>();
        Map<Path, ContentPackManifest> manifestDirs = new LinkedHashMap<>();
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
                if (read.hasContent() && dir.getParent() != null)
                    manifestDirs.put(dir.toAbsolutePath().normalize(), read);
            }
            Path configDir = FMLPaths.CONFIGDIR.get().resolve("chemical");
            Path config = configDir.resolve("content_pack.json");
            if (Files.isRegularFile(config))
            {
                ContentPackManifest read = read(config, combined);
                merged = ContentPackManifest.merge(merged, read);
                if (read.hasContent())
                    manifestDirs.put(configDir.toAbsolutePath().normalize(), read);
            }
            lastManifest = merged;
            combined.schemaVersion(merged.schemaVersion());
            apply(merged);
            for (String id : merged.allIds()) combined.removed(id);

            Path packsDir = configDir.resolve("contentpacks");
            if (Files.isDirectory(packsDir))
            {
                try (Stream<Path> children = Files.list(packsDir))
                {
                    for (Path packDir : children.filter(Files::isDirectory).sorted().toList())
                        loadGamePack(packDir, combined);
                }
            }
            for (Path manifestDir : manifestDirs.keySet())
                loadGamePack(manifestDir, combined);

            if (!combined.hasErrors())
                ChemicalMod.LOGGER.info("Content pack: {} ids disabled/removed (schema {}, {} content pack(s))",
                        merged.allIds().size(), merged.schemaVersion(), LOADED_PACKS.size());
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
     * Loads one standalone content pack directory atomically. Manifest
     * deletions are applied before the pack's own content is registered; a
     * validation failure changes nothing. Never throws.
     */
    public static ContentPackLoadReport loadDirectory(Path directory)
    {
        String packId = directory == null ? "<null>" : String.valueOf(directory.getFileName());
        ContentPack pack;
        try
        {
            pack = ContentPack.load(directory);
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

        ContentPackLoadReport.Builder report = ContentPackLoadReport.builder(pack.packId())
                .schemaVersion(pack.manifest().schemaVersion());
        try
        {
            for (String id : pack.manifest().allIds())
            {
                SubstanceManager.remove(id);
                ReactionRegistry.remove(id);
                ApparatusRegistry.remove(id);
                report.removed(id);
            }
            report.merge(pack.apply());
        }
        catch (RuntimeException | LinkageError e)
        {
            ChemicalMod.LOGGER.error("Content pack {} failed to apply", directory, e);
            report.error("content pack apply failed: " + e);
        }
        ContentPackLoadReport built = report.build();
        if (built.success())
            ChemicalMod.LOGGER.info("Content pack applied: {}", built.summary());
        else
            ChemicalMod.LOGGER.warn("Content pack rejected: {}", built.summary());
        lastReport = built;
        return built;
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
        if (manifest == null) return;
        for (String id : manifest.allIds())
        {
            SubstanceManager.remove(id);
            ReactionRegistry.remove(id);
            ApparatusRegistry.remove(id);
        }
    }

    private static void loadGamePack(Path directory, ContentPackLoadReport.Builder combined)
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
        ContentPackLoadReport report = loadDirectory(normalized);
        combined.merge(report);
        if (report.success())
        {
            Set<String> ids = new LinkedHashSet<>(report.appliedSubstanceIds());
            ids.addAll(report.appliedReactionIds());
            LOADED_PACKS.put(normalized, ids);
        }
    }

    private static boolean stillRegistered(Set<String> ids)
    {
        for (String id : ids)
            if (SubstanceManager.get(id).isEmpty() && ReactionRegistry.get(id).isEmpty()) return false;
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
}
