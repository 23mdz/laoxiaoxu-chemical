package com.chemical.content;

import com.chemical.ChemicalMod;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Loads {@code config/chemical/content_pack.json} and deletes the listed
 * built-in ids from the substance / reaction / apparatus registries. Applied
 * after all data is loaded, so a content pack can always remove defaults.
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

    /** Reads and applies the manifest; safe to call on every reload. */
    public static void loadAndApply()
    {
        Path path = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("content_pack.json");
        if (!Files.isRegularFile(path))
        {
            lastManifest = ContentPackManifest.empty();
            return;
        }
        try
        {
            var root = JsonParser.parseString(Files.readString(path));
            if (!root.isJsonObject()) return;
            lastManifest = ContentPackManifest.parse(root.getAsJsonObject());
            apply(lastManifest);
            ChemicalMod.LOGGER.info("Content pack: {} ids disabled/removed", lastManifest.allIds().size());
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad content pack manifest {}", path, e);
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
