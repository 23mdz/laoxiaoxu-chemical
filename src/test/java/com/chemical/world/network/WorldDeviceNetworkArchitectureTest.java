package com.chemical.world.network;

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
 * P4b-2a architecture gate for the optional world-device action channel: it
 * stays additive, namespace-neutral, free of official content/client/menu
 * dependencies and never registers Forge objects or third-party resources.
 */
class WorldDeviceNetworkArchitectureTest
{
    private static final List<String> NETWORK_FILES = List.of(
            "WorldDeviceActionNetwork.java",
            "WorldDeviceActionDispatcher.java",
            "WorldDeviceActionServer.java",
            "WorldDeviceActionStatus.java",
            "WorldDeviceActionLimiter.java",
            "WorldDeviceActionAcks.java");

    private static final List<String> FORBIDDEN_REGISTRATION = List.of(
            "new DeferredRegister",
            "DeferredRegister.create",
            "RegistryObject",
            "RegisterEvent",
            "@Mod",
            ".register(",
            "IEventBus",
            "ForgeRegistries");

    private static final List<String> FORBIDDEN_IMPLEMENTATION = List.of(
            "com.chemical.block.",
            "com.chemical.blockentity.",
            "com.chemical.client.",
            "com.chemical.apparatus.",
            "com.chemical.content.",
            "com.chemical.container.",
            "com.chemical.interaction.",
            "com.chemical.menu.",
            "com.chemical.network.",
            "com.chemical.guide.",
            "net.minecraft.client.",
            "testindustry",
            "chemical:");

    @Test
    void networkSourcesExistAndTheChannelIsOptionalAndSeparate() throws IOException
    {
        Path root = networkRoot();
        for (String name : NETWORK_FILES)
        {
            assertTrue(Files.isRegularFile(root.resolve(name)),
                    "missing network source " + name);
        }
        String network = source(root, "WorldDeviceActionNetwork.java");
        assertTrue(network.contains("\"world_devices\""));
        assertTrue(network.contains("version -> true, version -> true"),
                "the optional channel must use permissive handshake predicates");
        assertTrue(network.contains("remoteSupports"));
        assertTrue(network.contains("CHANNEL.registerMessage(1"));
        assertTrue(network.contains("CHANNEL.registerMessage(2"));
        assertTrue(network.contains("WorldDeviceActionServer.handle"));
        assertTrue(network.contains("WorldDeviceActionAcks.accept"));
        assertTrue(!network.contains("chemical:main")
                        && !network.contains("chemical:guide"),
                "the main and guide channels are unchanged and not referenced here");
    }

    @Test
    void networkStaysAdditiveAndNeverRegistersObjectsOrClaimsANamespace()
            throws IOException
    {
        Path root = networkRoot();
        List<String> violations = new ArrayList<>();
        for (String name : NETWORK_FILES)
        {
            String[] lines = source(root, name).split("\\R", -1);
            for (int number = 0; number < lines.length; number++)
            {
                String line = lines[number];
                for (String token : FORBIDDEN_REGISTRATION)
                {
                    if (line.contains(token))
                    {
                        violations.add(name + ":" + (number + 1)
                                + " uses registration API '" + token + "': "
                                + line.strip());
                    }
                }
                for (String token : FORBIDDEN_IMPLEMENTATION)
                {
                    if (line.contains(token))
                    {
                        violations.add(name + ":" + (number + 1)
                                + " references forbidden package/namespace '"
                                + token + "': " + line.strip());
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                () -> "world-device network must stay additive and namespace-neutral:\n"
                        + String.join("\n", violations));
    }

    @Test
    void wholeWorldPackageAvoidsClientAndOfficialImplementations()
            throws IOException
    {
        Path worldRoot = networkRoot().getParent();
        List<String> violations = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(worldRoot))
        {
            for (Path file : stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .sorted().toList())
            {
                String[] lines = Files.readString(file, StandardCharsets.UTF_8)
                        .split("\\R", -1);
                for (int number = 0; number < lines.length; number++)
                {
                    String line = lines[number];
                    if (line.contains("import net.minecraft.client.")
                            || line.contains("import com.chemical.client."))
                    {
                        violations.add(worldRoot.relativize(file) + ":"
                                + (number + 1) + " " + line.strip());
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                () -> "world package must not import client implementation:\n"
                        + String.join("\n", violations));
    }

    private static Path networkRoot()
    {
        Path workingDirectory = Path.of("").toAbsolutePath().normalize();
        Path direct = workingDirectory.resolve("src/main/java");
        if (Files.isDirectory(direct))
        {
            return direct.resolve("com/chemical/world/network");
        }
        Path parent = workingDirectory.getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/java");
            if (Files.isDirectory(nested))
            {
                return nested.resolve("com/chemical/world/network");
            }
        }
        throw new IllegalStateException(
                "cannot locate src/main/java from " + workingDirectory);
    }

    private static String source(Path root, String name) throws IOException
    {
        return Files.readString(root.resolve(name), StandardCharsets.UTF_8);
    }
}
