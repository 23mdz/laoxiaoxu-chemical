package com.chemical.world.api;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4b-1 architecture gate: the platform base classes never register a Forge
 * object, never claim a third-party/official namespace, and stay inside the
 * Minecraft-facing world API package that the P4a dependency-direction gate
 * already scans.
 */
class WorldDeviceRuntimeArchitectureTest
{
    private static final List<String> RUNTIME_FILES = List.of(
            "WorldDeviceBlock.java",
            "WorldDeviceBlockEntity.java",
            "WorldDeviceRuntime.java",
            "WorldDeviceContext.java",
            "WorldDeviceLifecycle.java",
            "WorldDeviceFailure.java",
            "WorldDeviceRuntimeHost.java");

    private static final List<String> FORBIDDEN_REGISTRATION = List.of(
            "new DeferredRegister",
            "DeferredRegister.create",
            "RegistryObject",
            "RegisterEvent",
            "@Mod",
            ".register(",
            "IEventBus");

    private static final List<String> FORBIDDEN_BASE_NAMESPACES = List.of(
            "testindustry",
            "chemical:");

    private static final List<String> FORBIDDEN_IMPLEMENTATION_IMPORTS = List.of(
            "com.chemical.block.",
            "com.chemical.blockentity.",
            "com.chemical.client.",
            "com.chemical.apparatus.",
            "com.chemical.content.",
            "com.chemical.container.",
            "com.chemical.interaction.",
            "com.chemical.network.");

    @Test
    void runtimeBaseSourcesExistWithTheExpectedPublicShape() throws IOException
    {
        Path root = worldRoot();
        for (String name : RUNTIME_FILES)
        {
            assertTrue(Files.isRegularFile(root.resolve(name)), "missing runtime source " + name);
        }
        String block = source("WorldDeviceBlock.java");
        assertTrue(block.contains("public abstract class WorldDeviceBlock extends BaseEntityBlock"));
        String blockEntity = source("WorldDeviceBlockEntity.java");
        assertTrue(blockEntity.contains(
                "public abstract class WorldDeviceBlockEntity extends BlockEntity"));
        assertTrue(blockEntity.contains("WorldDeviceNbt"));
        assertTrue(source("WorldDeviceRuntime.java").contains(
                "public interface WorldDeviceRuntime"));
        assertTrue(source("WorldDeviceContext.java").contains(
                "public final class WorldDeviceContext"));
        String lifecycle = source("WorldDeviceLifecycle.java");
        for (String state : List.of("READY", "ACTIVE", "UNLOADED", "REMOVED", "FAILED"))
        {
            assertTrue(lifecycle.contains(state), "world device lifecycle missing " + state);
        }
        assertTrue(source("WorldDeviceRuntimeHost.java").contains(
                "final class WorldDeviceRuntimeHost"));
    }

    @Test
    void platformBaseNeverRegistersForgeObjectsOrClaimsANamespace() throws IOException
    {
        List<String> violations = new ArrayList<>();
        for (String name : RUNTIME_FILES)
        {
            String[] lines = source(name).split("\\R", -1);
            for (int lineNumber = 0; lineNumber < lines.length; lineNumber++)
            {
                String line = lines[lineNumber];
                for (String token : FORBIDDEN_REGISTRATION)
                {
                    if (line.contains(token))
                    {
                        violations.add(name + ":" + (lineNumber + 1)
                                + " uses registration API '" + token + "': " + line.strip());
                    }
                }
                for (String token : FORBIDDEN_BASE_NAMESPACES)
                {
                    if (line.contains(token))
                    {
                        violations.add(name + ":" + (lineNumber + 1)
                                + " hard-codes namespace '" + token + "': " + line.strip());
                    }
                }
                for (String prefix : FORBIDDEN_IMPLEMENTATION_IMPORTS)
                {
                    if (line.contains(prefix))
                    {
                        violations.add(name + ":" + (lineNumber + 1)
                                + " depends on official/client package '" + prefix + "': "
                                + line.strip());
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                () -> "world-device platform base must stay additive and namespace-neutral:\n"
                        + String.join("\n", violations));
    }

    @Test
    void platformBaseOnlyReadsForgeRegistries() throws IOException
    {
        String source = source("WorldDeviceBlockEntity.java");
        int offset = 0;
        int reads = 0;
        while (true)
        {
            int index = source.indexOf("ForgeRegistries.", offset);
            if (index < 0)
            {
                break;
            }
            reads++;
            String tail = source.substring(index + "ForgeRegistries.".length());
            assertTrue(tail.startsWith("BLOCK_ENTITY_TYPES.getKey(")
                            || tail.startsWith("BLOCKS.getKey("),
                    "the base may only read Forge registry keys: " + tail.substring(0, 40));
            offset = index + 1;
        }
        assertTrue(reads >= 2, "expected the block-entity-type and block key checks");
    }

    @Test
    void runtimeApiSourcesStayInsideWorldApi() throws IOException
    {
        Path root = worldRoot();
        List<String> unexpected = new ArrayList<>();
        for (String name : RUNTIME_FILES)
        {
            assertTrue(Files.isRegularFile(root.resolve(name)));
            String[] lines = source(name).split("\\R", -1);
            for (int lineNumber = 0; lineNumber < lines.length; lineNumber++)
            {
                String trimmed = lines[lineNumber].strip();
                if (trimmed.startsWith("package ")
                        && !trimmed.equals("package com.chemical.world.api;"))
                {
                    unexpected.add(name + ":" + (lineNumber + 1) + " " + trimmed);
                }
            }
        }
        assertTrue(unexpected.isEmpty(),
                () -> "P4b-1 runtime sources must stay in com.chemical.world.api: "
                        + String.join(", ", unexpected));
    }

    private static Path worldRoot()
    {
        return mainJavaRoot().resolve("com/chemical/world/api");
    }

    private static String source(String name) throws IOException
    {
        return Files.readString(worldRoot().resolve(name), StandardCharsets.UTF_8);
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
        throw new IllegalStateException("cannot locate src/main/java from " + workingDirectory);
    }
}
