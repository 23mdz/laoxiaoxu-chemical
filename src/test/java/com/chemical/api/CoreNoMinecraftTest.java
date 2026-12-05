package com.chemical.api;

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
 * ArchUnit-style source scan without an ArchUnit dependency: the pure-Java core
 * and the public API must stay loadable in a plain JUnit JVM, so no source file
 * under {@code com/chemical/core} or {@code com/chemical/api} may reference
 * Minecraft/Forge/Mojang classes.
 *
 * <p>Sources are scanned as text (imports and fully-qualified usages alike),
 * which is stricter than checking imports only.</p>
 */
class CoreNoMinecraftTest
{
    /**
     * The single documented exception: {@code PolymerCatalog} is a historical
     * data-resource adapter that reads Forge's game directory to discover
     * polymer data packs. It is excluded here on purpose; retiring it is a
     * separate task that must also change the catalog loader. No new exception
     * may be added without updating this constant and its rationale.
     */
    private static final String POLYMER_CATALOG =
            "com/chemical/core/polymer/PolymerCatalog.java";

    private static final List<String> FORBIDDEN_PACKAGES =
            List.of("net.minecraft", "net.minecraftforge", "com.mojang");

    @Test
    void coreAndApiSourcesContainNoMinecraftReferences() throws IOException
    {
        Path sourceRoot = mainJavaRoot();
        List<String> violations = new ArrayList<>();
        int scanned = 0;
        for (Path file : javaSources(sourceRoot))
        {
            String relative = relative(sourceRoot, file);
            if (!relative.startsWith("com/chemical/core/")
                    && !relative.startsWith("com/chemical/api/"))
            {
                continue;
            }
            if (relative.equals(POLYMER_CATALOG))
            {
                continue; // documented exception, see constant
            }
            scanned++;
            String[] lines = Files.readString(file, StandardCharsets.UTF_8).split("\\R", -1);
            for (int lineNumber = 0; lineNumber < lines.length; lineNumber++)
            {
                for (String forbidden : FORBIDDEN_PACKAGES)
                {
                    if (lines[lineNumber].contains(forbidden))
                    {
                        violations.add(relative + ":" + (lineNumber + 1)
                                + " contains '" + forbidden + "': " + lines[lineNumber].strip());
                    }
                }
            }
        }
        assertTrue(scanned > 50,
                "source scan found only " + scanned + " files; repository root resolution is broken");
        assertTrue(violations.isEmpty(),
                () -> "Minecraft-free rule violated for com/chemical/core and com/chemical/api:\n"
                        + String.join("\n", violations));
    }

    @Test
    void apiSourcesDependOnlyOnJdkAndCoreContracts() throws IOException
    {
        Path sourceRoot = mainJavaRoot();
        List<String> violations = new ArrayList<>();
        for (Path file : javaSources(sourceRoot))
        {
            String relative = relative(sourceRoot, file);
            if (!relative.startsWith("com/chemical/api/"))
            {
                continue;
            }
            String[] lines = Files.readString(file, StandardCharsets.UTF_8).split("\\R", -1);
            for (String line : lines)
            {
                String trimmed = line.strip();
                if (!trimmed.startsWith("import "))
                {
                    continue;
                }
                String imported = trimmed.substring("import ".length()).strip();
                if (imported.startsWith("static "))
                {
                    imported = imported.substring("static ".length()).strip();
                }
                if (imported.endsWith(";"))
                {
                    imported = imported.substring(0, imported.length() - 1).strip();
                }
                if (!isAllowedApiImport(imported))
                {
                    violations.add(relative + " imports non-API type '" + imported + "'");
                }
            }
        }
        assertTrue(violations.isEmpty(),
                () -> "com.chemical.api must depend only on the JDK, itself and com.chemical.core "
                        + "*Api contract types:\n" + String.join("\n", violations));
    }

    private static boolean isAllowedApiImport(String imported)
    {
        if (imported.startsWith("java.") || imported.startsWith("com.chemical.api."))
        {
            return true;
        }
        // Core contract types are the nested <Name>Api holders; implementation
        // packages (impl, thermo models, unit operations) are not allowed.
        return imported.startsWith("com.chemical.core.") && imported.contains("Api");
    }

    // ------------------------------------------------------- path helpers --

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
                return nested; // Gradle/IDE may run tests from a build subdirectory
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
