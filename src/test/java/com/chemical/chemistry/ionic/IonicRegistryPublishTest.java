package com.chemical.chemistry.ionic;

import com.chemical.core.electrolyte.IonicCatalog;
import com.chemical.core.electrolyte.IonicDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.4-2: content-pack electrolyte overlay of {@link IonicRegistry}.
 *
 * <p>The bundled catalog loaded by {@code loadBuiltin/loadDirectory} stays the
 * base; a content pack publishes its ions as a whole overlay
 * ({@link IonicRegistry#setPublished(java.util.Collection)}). Publishing is
 * atomic: a duplicate or a shadowed bundled id rejects the batch and leaves
 * both the effective catalog and the generation untouched. A full data reload
 * discards the overlay.</p>
 */
class IonicRegistryPublishTest
{
    private static final String BASE_ION = "base_sodium_ion";
    private static final String PACK_ION = "pack_hydron";
    private static final String OTHER_PACK_ION = "pack_hydroxide";

    @TempDir
    Path dataDir;

    @AfterEach
    void clearRegistry()
    {
        IonicRegistry.clear();
    }

    // -------------------------------------------------------------- helpers --

    private static IonicDescriptor ion(String id, String formula, String display, int charge,
                                       IonicDescriptor.Kind kind)
    {
        return new IonicDescriptor(new SpeciesId(id), formula, display, charge, kind, true,
                Map.of(formula.replace("2", ""), 1), "test", 273.15, 373.15, "test ion");
    }

    private static String document(IonicDescriptor... descriptors)
    {
        StringBuilder json = new StringBuilder("{\"schema\":1,\"ions\":[");
        for (int i = 0; i < descriptors.length; i++)
        {
            if (i > 0) json.append(',');
            IonicDescriptor descriptor = descriptors[i];
            json.append("{\"id\":\"").append(descriptor.id().value())
                    .append("\",\"formula\":\"").append(descriptor.formula())
                    .append("\",\"display_formula\":\"").append(descriptor.displayFormula())
                    .append("\",\"charge\":").append(descriptor.formalCharge())
                    .append(",\"kind\":\"").append(descriptor.kind())
                    .append("\",\"aqueous\":true,\"elements\":{\"")
                    .append(descriptor.elements().keySet().iterator().next())
                    .append("\":1},\"source\":\"test\",")
                    .append("\"valid_temperature_k\":[273.15,373.15],\"note\":\"test ion\"}");
        }
        return json.append("]}").toString();
    }

    private void loadBase() throws IOException
    {
        Files.writeString(dataDir.resolve("ions.json"),
                document(ion(BASE_ION, "Na", "Na+", 1, IonicDescriptor.Kind.CATION)),
                StandardCharsets.UTF_8);
        IonicRegistry.loadDirectory(dataDir);
    }

    // --------------------------------------------------------------- tests --

    @Test
    void publishAddsOverlayWithoutChangingTheBundledCatalog() throws IOException
    {
        loadBase();
        long before = IonicRegistry.generation();

        IonicDescriptor packIon = ion(PACK_ION, "H", "H+", 1, IonicDescriptor.Kind.CATION);
        IonicCatalog catalog = IonicRegistry.setPublished(List.of(packIon));

        assertTrue(catalog.find(packIon.id()).isPresent());
        assertTrue(catalog.find(new SpeciesId(BASE_ION)).isPresent(), "bundled id stays visible");
        assertTrue(IonicRegistry.baseCatalog().find(packIon.id()).isEmpty());
        assertTrue(IonicRegistry.baseCatalog().find(new SpeciesId(BASE_ION)).isPresent());
        assertEquals(1, IonicRegistry.published().size());
        assertTrue(IonicRegistry.generation() > before);
    }

    @Test
    void shadowingABundledIdIsRejectedAtomically() throws IOException
    {
        loadBase();
        long generation = IonicRegistry.generation();
        IonicDescriptor clash = ion(BASE_ION, "Na", "Na2+", 2, IonicDescriptor.Kind.CATION);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> IonicRegistry.setPublished(List.of(clash)));
        assertTrue(error.getMessage().contains("bundled catalog"), error.getMessage());
        assertEquals(generation, IonicRegistry.generation(), "a rejected batch must not bump the revision");
        assertTrue(IonicRegistry.published().isEmpty());
        assertTrue(IonicRegistry.catalog().find(new SpeciesId(BASE_ION)).isPresent());
        assertEquals(1, IonicRegistry.catalog().require(new SpeciesId(BASE_ION)).formalCharge(),
                "the bundled descriptor must not be shadowed by the rejected batch");
    }

    @Test
    void duplicateIdsInsideOneBatchAreRejected()
    {
        long generation = IonicRegistry.generation();
        IonicDescriptor first = ion(PACK_ION, "H", "H+", 1, IonicDescriptor.Kind.CATION);
        IonicDescriptor second = ion(PACK_ION, "H", "H2+", 2, IonicDescriptor.Kind.CATION);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> IonicRegistry.setPublished(List.of(first, second)));
        assertTrue(error.getMessage().contains("duplicate"), error.getMessage());
        assertEquals(generation, IonicRegistry.generation());
        assertFalse(IonicRegistry.catalog().find(new SpeciesId(PACK_ION)).isPresent());
    }

    @Test
    void overlayReplacesTheWholePreviousBatchAndCanBeCleared() throws IOException
    {
        loadBase();
        IonicDescriptor packIon = ion(PACK_ION, "H", "H+", 1, IonicDescriptor.Kind.CATION);
        IonicDescriptor otherIon = ion(OTHER_PACK_ION, "OH", "OH-", -1, IonicDescriptor.Kind.ANION);
        IonicRegistry.setPublished(List.of(packIon));

        IonicRegistry.setPublished(List.of(otherIon));
        assertFalse(IonicRegistry.catalog().find(new SpeciesId(PACK_ION)).isPresent(),
                "the previous batch is replaced, not merged");
        assertTrue(IonicRegistry.catalog().find(new SpeciesId(OTHER_PACK_ION)).isPresent());
        assertTrue(IonicRegistry.baseCatalog().find(new SpeciesId(BASE_ION)).isPresent());

        IonicRegistry.setPublished(List.of());
        assertTrue(IonicRegistry.published().isEmpty());
        assertFalse(IonicRegistry.catalog().find(new SpeciesId(OTHER_PACK_ION)).isPresent());
        assertEquals(1, IonicRegistry.catalog().all().size());
    }

    @Test
    void fullDataReloadDiscardsTheOverlay() throws IOException
    {
        loadBase();
        long generation = IonicRegistry.generation();
        IonicRegistry.setPublished(List.of(
                ion(PACK_ION, "H", "H+", 1, IonicDescriptor.Kind.CATION)));
        assertFalse(IonicRegistry.published().isEmpty());

        IonicRegistry.loadDirectory(dataDir);

        assertTrue(IonicRegistry.published().isEmpty(), "a full load clears the pack overlay");
        assertFalse(IonicRegistry.catalog().find(new SpeciesId(PACK_ION)).isPresent());
        assertTrue(IonicRegistry.catalog().find(new SpeciesId(BASE_ION)).isPresent());
        assertTrue(IonicRegistry.generation() > generation);
    }
}
