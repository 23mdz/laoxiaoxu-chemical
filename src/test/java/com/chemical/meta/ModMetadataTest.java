package com.chemical.meta;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * V14 metadata gate: mods.toml must point at the current repository and the
 * repository-root update.json must stay a valid Forge update-checker manifest
 * for the version and Minecraft line declared in gradle.properties.
 */
class ModMetadataTest
{
    private static final String REPOSITORY = "https://github.com/23mdz/laoxiaoxu-chemical";
    private static final String UPDATE_JSON_URL =
            "https://raw.githubusercontent.com/23mdz/laoxiaoxu-chemical/main/update.json";

    @Test
    void modsTomlUsesCurrentRepositoryUrls() throws IOException
    {
        String toml = Files.readString(repoRoot().resolve("src/main/resources/META-INF/mods.toml"),
                StandardCharsets.UTF_8);
        assertTrue(toml.contains("displayURL=\"" + REPOSITORY + "\""),
                "displayURL must point at the current repository");
        assertTrue(toml.contains("issueTrackerURL=\"" + REPOSITORY + "/issues\""),
                "issueTrackerURL must point at the current repository");
        assertTrue(toml.contains("updateJSONURL=\"" + UPDATE_JSON_URL + "\""),
                "updateJSONURL must point at the repository-root update.json");
        assertFalse(toml.contains("laoxiaoxu/chemical"),
                "mods.toml still contains the retired repository URL");
    }

    @Test
    void updateJsonIsValidForgeUpdateCheckerManifest() throws IOException
    {
        Path root = repoRoot();
        JsonObject manifest = JsonParser.parseString(
                Files.readString(root.resolve("update.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        String minecraft = property(root, "minecraft_version");
        String version = property(root, "mod_version");

        assertEquals(Set.of("homepage", minecraft, "promos"), manifest.keySet(),
                "update.json keys must match the Forge update-checker schema");
        assertEquals(REPOSITORY, manifest.get("homepage").getAsString(),
                "homepage must point at the current repository");
        assertTrue(manifest.get("promos").isJsonObject(),
                "promos must be an object");
        JsonObject promos = manifest.getAsJsonObject("promos");
        for (String key : promos.keySet())
        {
            assertTrue(key.startsWith(minecraft + "-"),
                    "promo key " + key + " must target Minecraft " + minecraft);
            JsonElement promo = promos.get(key);
            assertTrue(promo.isJsonPrimitive() && promo.getAsJsonPrimitive().isString(),
                    "promo " + key + " must be a version string");
        }
        assertEquals(version, promos.get(minecraft + "-latest").getAsString(),
                "latest promo must match gradle.properties mod_version");
        assertEquals(version, promos.get(minecraft + "-recommended").getAsString(),
                "recommended promo must match gradle.properties mod_version");

        assertTrue(manifest.get(minecraft).isJsonObject(),
                "update.json must list versions under " + minecraft);
        JsonObject versions = manifest.getAsJsonObject(minecraft);
        assertTrue(versions.has(version),
                "update.json must list gradle.properties mod_version " + version);
        JsonElement changelog = versions.get(version);
        assertTrue(changelog.isJsonPrimitive() && changelog.getAsJsonPrimitive().isString()
                        && !changelog.getAsString().isBlank(),
                "the listed version must have a non-blank changelog string");
    }

    private static String property(Path root, String key) throws IOException
    {
        for (String line : Files.readAllLines(root.resolve("gradle.properties"), StandardCharsets.UTF_8))
        {
            String trimmed = line.trim();
            if (trimmed.startsWith(key + "="))
                return trimmed.substring(key.length() + 1).trim();
        }
        fail("gradle.properties has no " + key);
        return null;
    }

    private static Path repoRoot() throws IOException
    {
        Path start = Path.of("").toAbsolutePath().normalize();
        for (Path dir = start; dir != null; dir = dir.getParent())
        {
            if (Files.isRegularFile(dir.resolve("src/main/resources/META-INF/mods.toml"))
                    && Files.isRegularFile(dir.resolve("update.json")))
                return dir;
        }
        throw new IOException("cannot locate the Chemical repository root from " + start);
    }
}
