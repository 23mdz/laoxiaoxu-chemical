package com.chemical.testindustry;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03 packaging evidence: the addon classes are loaded from a standalone
 * {@code chemical_test_industry} jar (not from the Chemical jar), the jar
 * carries its own mods.toml, research data, assets and no Chemical classes.
 */
class TestIndustryPackagingTest
{
    @Test
    void addonShipsInItsOwnJarWithMetadataAndResources() throws Exception
    {
        URL location = TestIndustryMod.class.getProtectionDomain().getCodeSource().getLocation();
        assertNotNull(location);
        Path jarPath = Path.of(location.toURI());
        assertTrue(jarPath.getFileName().toString().startsWith("chemical_test_industry-0.1.0"),
                "addon must be loaded from its own jar, got " + jarPath);

        try (JarFile jar = new JarFile(jarPath.toFile()))
        {
            List<String> names = java.util.Collections.list(jar.entries()).stream()
                    .map(JarEntry::getName).toList();
            assertTrue(names.contains("META-INF/mods.toml"));
            assertTrue(names.contains("data/chemical_test_industry/research/records.json"));
            assertTrue(names.contains("assets/chemical_test_industry/lang/en_us.json"));
            assertTrue(names.contains("assets/chemical_test_industry/lang/zh_cn.json"));
            assertTrue(names.contains("assets/chemical_test_industry/blockstates/retort.json"));
            assertTrue(names.contains("assets/chemical_test_industry/models/block/retort.json"));
            assertTrue(names.contains("assets/chemical_test_industry/models/item/retort.json"));
            assertTrue(names.contains("assets/chemical_test_industry/blockstates/example_device.json"));
            assertTrue(names.contains("assets/chemical_test_industry/models/block/example_device.json"));
            assertTrue(names.contains("assets/chemical_test_industry/models/item/example_device.json"));
            assertTrue(names.contains("data/chemical/content_pack.json"),
                    "content pack manifest must sit where Chemical's mod scan looks");
            assertTrue(names.contains("data/chemical/substances.json"));
            assertFalse(names.contains("content_pack.json"),
                    "a manifest at the jar root is silently ignored by ContentPackLoader");
            assertTrue(names.contains("com/chemical/testindustry/TestIndustryMod.class"));
            assertTrue(names.contains("com/chemical/testindustry/block/RetortBlockEntity.class"));
            assertTrue(names.contains("com/chemical/testindustry/client/RetortScreen.class"));
            assertTrue(names.contains("com/chemical/testindustry/world/WorldDeviceExample.class"));
            assertTrue(names.contains(
                    "com/chemical/testindustry/world/WorldDeviceExampleBlockEntity.class"));
            assertTrue(names.contains(
                    "com/chemical/testindustry/world/WorldDeviceExampleActionCodec.class"));
            assertTrue(names.contains(
                    "com/chemical/testindustry/client/WorldDeviceExampleScreen.class"));
            assertFalse(names.contains("com/chemical/api/ChemicalApi.class"),
                    "the addon jar must not bundle Chemical classes");
            assertFalse(names.stream().anyMatch(name -> name.startsWith("com/chemical/core/")),
                    "the addon jar must not bundle Chemical core classes");
            assertFalse(names.contains("META-INF/services/com.chemical.api.DeviceModelProvider"));

            String mods = readEntry(jar, "META-INF/mods.toml");
            assertTrue(mods.contains("modId=\"chemical_test_industry\""), mods);
            assertTrue(mods.contains("version=\"0.1.0\""), mods);
            assertTrue(mods.contains("modId=\"chemical\""), mods);
            assertFalse(mods.contains("${"), "resource placeholders must be expanded");

            String research = readEntry(jar, "data/chemical_test_industry/research/records.json");
            assertTrue(research.contains("chemical_test_industry:retort_basics"), research);
            assertTrue(research.contains("chemical:water"), research);
        }
    }

    private static String readEntry(JarFile jar, String name) throws Exception
    {
        JarEntry entry = jar.getJarEntry(name);
        assertNotNull(entry, "missing jar entry " + name);
        try (InputStream stream = jar.getInputStream(entry))
        {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
