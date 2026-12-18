package com.chemical.testindustry;

import com.chemical.chemistry.SubstanceManager;
import com.chemical.content.ContentPack;
import com.chemical.content.ContentPackLoadReport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03 runtime-layer evidence: besides the public ownership registration the
 * addon ships an ordinary content pack in its jar. The real
 * {@code ContentPack} loader reads the same files, so the new substance can
 * also enter Chemical's runtime substance table. This is the "both layers"
 * walk promised by the API contract, without any addon source importing a
 * Chemical internal class.
 */
class TestIndustryRuntimePackTest
{
    private static final String SUBSTANCE = TestIndustryIds.SUBSTANCE_DISTILLATE;

    @AfterEach
    void cleanUp()
    {
        SubstanceManager.remove(SUBSTANCE);
    }

    @Test
    void addonContentPackLoadsIntoTheRuntimeSubstanceTable(@TempDir Path tempDir) throws Exception
    {
        Path jarPath = Path.of(TestIndustryMod.class.getProtectionDomain().getCodeSource()
                .getLocation().toURI());
        try (JarFile jar = new JarFile(jarPath.toFile()))
        {
            for (String name : new String[]{"content_pack.json", "substances.json"})
            {
                var entry = jar.getJarEntry("data/chemical/" + name);
                assertNotNull(entry, "addon jar must ship " + name);
                try (InputStream stream = jar.getInputStream(entry))
                {
                    Files.writeString(tempDir.resolve(name),
                            new String(stream.readAllBytes(), StandardCharsets.UTF_8),
                            StandardCharsets.UTF_8);
                }
            }
        }

        ContentPack pack = ContentPack.load(tempDir);
        assertTrue(pack.warnings().isEmpty(), pack.warnings().toString());
        assertEquals(1, pack.substances().size());
        assertEquals(SUBSTANCE, pack.substances().get(0).substance().id());

        ContentPackLoadReport report = pack.apply();
        assertNotNull(report);
        assertTrue(SubstanceManager.get(SUBSTANCE).isPresent(),
                "content pack apply must register the new substance in the runtime table");

        // The public ownership layer is a different layer; both must exist.
        TestIndustryFixtures.reset();
        TestIndustryContent.ensureRegistered();
        assertTrue(com.chemical.api.ChemicalApi.substances()
                .find(com.chemical.api.NamespacedId.parse(SUBSTANCE)).isPresent());
        assertTrue(SubstanceManager.get(SUBSTANCE).isPresent());
    }
}
