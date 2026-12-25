package com.chemical.testindustry;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03/17-06 import-boundary evidence: every addon source file is scanned.
 * The addon may import only the public Chemical API, the documented public
 * world-device surface (P4 {@code com.chemical.world.api} contracts/base and
 * the {@code WorldDeviceActionNetwork} entry point of the optional action
 * channel), the pure-Java core {@code *Api} contracts, JDK/Forge/Minecraft
 * classes and the JSON/logging helpers bundled with Minecraft; any internal
 * Chemical implementation import fails the suite.
 */
class TestIndustryImportBoundaryTest
{
    private static final Path ADDON_SOURCES = Path.of("chemical_test_industry", "src", "main", "java");
    private static final Pattern IMPORT = Pattern.compile("^import\\s+(?:static\\s+)?([\\w.]+)\\s*;", Pattern.MULTILINE);
    private static final Pattern CHEMICAL_REFERENCE =
            Pattern.compile("com\\.chemical\\.[A-Za-z0-9_.]+");
    private static final Pattern CORE_API_TYPE =
            Pattern.compile("com\\.chemical\\.core(?:\\.[a-z0-9_]+)+\\.[A-Za-z0-9_]*Api(?:\\.[A-Za-z0-9_]+)*");
    private static final Pattern WORLD_API =
            Pattern.compile("com\\.chemical\\.world\\.api(?:\\.[A-Za-z0-9_]+)*");
    private static final Pattern WORLD_ACTION_CHANNEL =
            Pattern.compile("com\\.chemical\\.world\\.network\\.WorldDeviceActionNetwork(?:\\.[A-Za-z0-9_]+)*");

    @Test
    void addonSourcesUseOnlyPublicApiAndForgeClasses() throws IOException
    {
        List<Path> sources = addonSources();
        assertTrue(sources.size() >= 20, "expected a full addon source tree, found " + sources.size());
        List<String> violations = new ArrayList<>();
        for (Path source : sources)
        {
            String text = Files.readString(source, StandardCharsets.UTF_8);
            Matcher imports = IMPORT.matcher(text);
            while (imports.find())
            {
                String imported = imports.group(1);
                if (imported.startsWith("com.chemical."))
                {
                    if (!allowedChemicalReference(imported))
                        violations.add(source.getFileName() + " imports " + imported);
                }
                else if (!allowedExternalImport(imported))
                {
                    violations.add(source.getFileName() + " imports outside the allowed surface: " + imported);
                }
            }
            Matcher references = CHEMICAL_REFERENCE.matcher(text);
            while (references.find())
            {
                String reference = references.group();
                // Allow the package name itself inside package declarations of the addon.
                if (!allowedChemicalReference(reference))
                    violations.add(source.getFileName() + " references " + reference);
            }
        }
        assertTrue(violations.isEmpty(), "internal Chemical references found:\n" + String.join("\n", violations));
    }

    @Test
    void addonCompilesAgainstThePublicSurfaceOnly() throws IOException
    {
        List<Path> sources = addonSources();
        long apiFiles = sources.stream()
                .filter(path -> path.toString().replace('\\', '/').contains("/com/chemical/testindustry/"))
                .count();
        assertEquals(sources.size(), apiFiles, "every addon source must live in com.chemical.testindustry");
        assertFalse(Files.exists(Path.of("chemical_test_industry", "src", "main", "resources",
                "META-INF", "services", "com.chemical.api.DeviceModelProvider")),
                "providers are registered explicitly; an automatic ServiceLoader file would double-register");
    }

    private static boolean allowedChemicalReference(String reference)
    {
        if (reference.startsWith("com.chemical.api.")) return true;
        if (reference.equals("com.chemical.api")) return true;
        if (reference.equals("com.chemical.testindustry")
                || reference.startsWith("com.chemical.testindustry.")) return true;
        if (WORLD_API.matcher(reference).matches()) return true;
        if (WORLD_ACTION_CHANNEL.matcher(reference).matches()) return true;
        return CORE_API_TYPE.matcher(reference).matches();
    }

    private static boolean allowedExternalImport(String imported)
    {
        return imported.startsWith("java.")
                || imported.startsWith("javax.")
                || imported.startsWith("net.minecraft.")
                || imported.startsWith("net.minecraftforge.")
                || imported.startsWith("com.mojang.")
                || imported.startsWith("com.google.gson.")
                || imported.startsWith("org.slf4j.");
    }

    private static List<Path> addonSources() throws IOException
    {
        assertTrue(Files.isDirectory(ADDON_SOURCES), "addon source directory missing: "
                + ADDON_SOURCES.toAbsolutePath());
        try (Stream<Path> stream = Files.walk(ADDON_SOURCES))
        {
            return stream.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }
    }
}
