package com.chemical.world.api;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dependency-direction gate for the world-device API (ADR-001 D7).
 *
 * <p>The pure core and the public API must stay independent of the
 * Minecraft-facing world package; the world package may use Minecraft/Forge
 * and the pure public API, but no official content or client implementation.
 * The registry/validation/binding-probe/action-codec classes are additionally
 * checked to stay free of Minecraft/Forge imports so the ownership rules keep
 * running in plain JUnit.</p>
 */
class WorldDeviceArchitectureTest
{
    private static final List<String> FORBIDDEN_MINECRAFT = List.of(
            "net.minecraft", "net.minecraftforge", "com.mojang");

    private static final List<String> ALLOWED_WORLD_IMPORTS = List.of(
            "java.", "com.chemical.api.", "com.chemical.world.",
            "net.minecraft.", "net.minecraftforge.", "com.mojang.");

    private static final List<String> PURE_FILES = List.of(
            "WorldDeviceRegistry.java",
            "WorldDeviceValidation.java",
            "WorldDeviceBindingProbe.java",
            "WorldDeviceResources.java",
            "WorldDeviceActionCodec.java",
            "WorldDeviceMenuRules.java");

    @Test
    void coreAndApiSourcesDoNotDependOnTheWorldPackage() throws IOException
    {
        Path root = mainJavaRoot();
        List<String> violations = new ArrayList<>();
        int scanned = 0;
        for (Path file : javaSources(root))
        {
            String relative = relative(root, file);
            if (!relative.startsWith("com/chemical/core/")
                    && !relative.startsWith("com/chemical/api/"))
            {
                continue;
            }
            scanned++;
            String[] lines = Files.readString(file, StandardCharsets.UTF_8)
                    .split("\\R", -1);
            for (int lineNumber = 0; lineNumber < lines.length; lineNumber++)
            {
                if (lines[lineNumber].contains("com.chemical.world"))
                {
                    violations.add(relative + ":" + (lineNumber + 1)
                            + " references the world package: "
                            + lines[lineNumber].strip());
                }
            }
        }
        assertTrue(scanned > 50,
                "source scan found only " + scanned + " core/api files");
        assertTrue(violations.isEmpty(),
                () -> "com.chemical.core/com.chemical.api must not depend on"
                        + " com.chemical.world:\n" + String.join("\n", violations));
    }

    @Test
    void worldApiDependsOnlyOnAllowedPackages() throws IOException
    {
        Path root = mainJavaRoot();
        Path worldRoot = root.resolve("com/chemical/world/api");
        assertTrue(Files.isDirectory(worldRoot), "world api source directory is missing");
        List<String> violations = new ArrayList<>();
        int scanned = 0;
        for (Path file : javaSources(worldRoot))
        {
            String relative = relative(root, file);
            scanned++;
            String[] lines = Files.readString(file, StandardCharsets.UTF_8)
                    .split("\\R", -1);
            for (int lineNumber = 0; lineNumber < lines.length; lineNumber++)
            {
                String line = lines[lineNumber];
                String trimmed = line.strip();
                if (trimmed.startsWith("import "))
                {
                    String imported = trimmed.substring("import ".length()).strip();
                    if (imported.startsWith("static "))
                    {
                        imported = imported.substring("static ".length()).strip();
                    }
                    if (imported.endsWith(";"))
                    {
                        imported = imported.substring(0, imported.length() - 1).strip();
                    }
                    if (!hasAllowedPrefix(imported))
                    {
                        violations.add(relative + ":" + (lineNumber + 1)
                                + " imports disallowed type '" + imported + "'");
                    }
                    continue;
                }
                String residue = line.replace("com.chemical.world", "")
                        .replace("com.chemical.api", "");
                if (residue.contains("com.chemical."))
                {
                    violations.add(relative + ":" + (lineNumber + 1)
                            + " references a non-API Chemical package: " + trimmed);
                }
            }
        }
        assertTrue(scanned >= 10,
                "source scan found only " + scanned + " world api files");
        assertTrue(violations.isEmpty(),
                () -> "com.chemical.world.api may depend only on the JDK, the pure"
                        + " API and Minecraft/Forge:\n" + String.join("\n", violations));
    }

    @Test
    void pureValidationLayerHasNoMinecraftOrForgeReferences() throws IOException
    {
        Path root = mainJavaRoot();
        Path worldRoot = root.resolve("com/chemical/world/api");
        List<String> violations = new ArrayList<>();
        for (String name : PURE_FILES)
        {
            Path file = worldRoot.resolve(name);
            assertTrue(Files.isRegularFile(file), "missing pure source " + name);
            String[] lines = Files.readString(file, StandardCharsets.UTF_8)
                    .split("\\R", -1);
            for (int lineNumber = 0; lineNumber < lines.length; lineNumber++)
            {
                for (String forbidden : FORBIDDEN_MINECRAFT)
                {
                    if (lines[lineNumber].contains(forbidden))
                    {
                        violations.add(name + ":" + (lineNumber + 1)
                                + " contains '" + forbidden + "': "
                                + lines[lineNumber].strip());
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                () -> "pure world-device validation layer must stay Minecraft-free:\n"
                        + String.join("\n", violations));
    }

    @Test
    void forgeBindingAdapterIsPresent() throws IOException
    {
        Path adapter = mainJavaRoot().resolve(
                "com/chemical/world/api/ForgeWorldDeviceBindingProbe.java");
        assertTrue(Files.isRegularFile(adapter));
        String source = Files.readString(adapter, StandardCharsets.UTF_8);
        assertTrue(source.contains("ForgeRegistries"));
        assertTrue(source.contains("ModList"));
    }

    private static boolean hasAllowedPrefix(String imported)
    {
        for (String prefix : ALLOWED_WORLD_IMPORTS)
        {
            if (imported.startsWith(prefix))
            {
                return true;
            }
        }
        return false;
    }

    private static Path mainJavaRoot()
    {
        Path workingDirectory = Path.of("").toAbsolutePath().normalize();
        Path direct = workingDirectory.resolve("src/main/java");
        if (Files.isDirectory(direct))
        {
            return direct;
        }
        Path parent = workingDirectory.getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/java");
            if (Files.isDirectory(nested))
            {
                return nested;
            }
        }
        throw new IllegalStateException(
                "cannot locate src/main/java from " + workingDirectory);
    }

    private static List<Path> javaSources(Path sourceRoot) throws IOException
    {
        try (Stream<Path> stream = Files.walk(sourceRoot))
        {
            return stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }
    }

    private static String relative(Path root, Path file)
    {
        return root.relativize(file).toString().replace('\\', '/');
    }
}
