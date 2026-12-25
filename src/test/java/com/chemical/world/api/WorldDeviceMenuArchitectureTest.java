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
 * P4b-2a architecture gate: the menu helper opens an add-on menu but never
 * registers a Forge object, never claims a third-party namespace and never
 * depends on the official content/client packages.
 */
class WorldDeviceMenuArchitectureTest
{
    private static final List<String> MENU_FILES = List.of(
            "WorldDeviceMenus.java",
            "WorldDeviceMenuRules.java");

    private static final List<String> FORBIDDEN_REGISTRATION = List.of(
            "new DeferredRegister",
            "DeferredRegister.create",
            "RegistryObject",
            "RegisterEvent",
            "@Mod",
            ".register(",
            "IEventBus");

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
            "net.minecraft.client.",
            "testindustry",
            "chemical:");

    @Test
    void menuHelperExistsAndOnlyOpensAddonMenus() throws IOException
    {
        Path root = worldRoot();
        for (String name : MENU_FILES)
        {
            assertTrue(Files.isRegularFile(root.resolve(name)),
                    "missing menu source " + name);
        }
        String menus = source(root, "WorldDeviceMenus.java");
        assertTrue(menus.contains("public final class WorldDeviceMenus"));
        assertTrue(menus.contains("NetworkHooks.openScreen"));
        assertTrue(menus.contains("WorldDeviceMenuRules.checkOpen"));
        assertTrue(menus.contains("device.notifyMenuOpened()"));
        assertTrue(menus.contains("public interface MenuFactory"));
    }

    @Test
    void menuHelperNeverRegistersObjectsOrClaimsANamespace() throws IOException
    {
        List<String> violations = new ArrayList<>();
        for (String name : MENU_FILES)
        {
            String[] lines = source(worldRoot(), name).split("\\R", -1);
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
                () -> "world-device menu helper must stay additive and namespace-neutral:\n"
                        + String.join("\n", violations));
    }

    private static Path worldRoot()
    {
        Path workingDirectory = Path.of("").toAbsolutePath().normalize();
        Path direct = workingDirectory.resolve("src/main/java");
        if (Files.isDirectory(direct))
        {
            return direct.resolve("com/chemical/world/api");
        }
        Path parent = workingDirectory.getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/java");
            if (Files.isDirectory(nested))
            {
                return nested.resolve("com/chemical/world/api");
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
