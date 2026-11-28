package com.chemical.content;

import com.chemical.ChemicalMod;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.forgespi.language.IModFileInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * Collects {@code content_pack.json} manifests from every loaded mod (mod jar
 * resources and data packs that expose the file) plus the config file, merges
 * them and applies the deletions. Later manifests win for merge conflicts, so
 * {@code config} can remove what a data pack kept.
 */
public final class ContentPackLoader
{
    private static ContentPackManifest lastManifest = ContentPackManifest.empty();

    private ContentPackLoader()
    {
    }

    public static ContentPackManifest lastManifest()
    {
        return lastManifest;
    }

    /** Reads and applies all manifests; safe to call on every reload. */
    public static void loadAndApply()
    {
        ContentPackManifest merged = ContentPackManifest.empty();
        Set<Path> seen = new HashSet<>();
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
                merged = ContentPackManifest.merge(merged, read(manifest));
            }
            Path config = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("content_pack.json");
            if (Files.isRegularFile(config))
                merged = ContentPackManifest.merge(merged, read(config));
            lastManifest = merged;
            apply(merged);
            ChemicalMod.LOGGER.info("Content pack: {} ids disabled/removed (schema {}, {} sources)",
                    merged.allIds().size(), merged.schemaVersion(), seen.size());
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad content pack manifest", e);
        }
    }

    private static ContentPackManifest read(Path path)
    {
        try
        {
            var root = JsonParser.parseString(Files.readString(path));
            if (!root.isJsonObject()) return ContentPackManifest.empty();
            ContentPackManifest manifest = ContentPackManifest.parse(root.getAsJsonObject());
            if (!manifest.isSupported())
            {
                ChemicalMod.LOGGER.warn("Content pack {} uses schema {} > {} - ignored",
                        path, manifest.schemaVersion(), ContentPackManifest.CURRENT_SCHEMA);
                return ContentPackManifest.empty();
            }
            return manifest;
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad content pack manifest {}", path, e);
            return ContentPackManifest.empty();
        }
    }

    /** Applies a manifest (also used by self-tests). */
    public static void apply(ContentPackManifest manifest)
    {
        for (String id : manifest.allIds())
        {
            SubstanceManager.remove(id);
            ReactionRegistry.remove(id);
            ApparatusRegistry.remove(id);
        }
    }
}
