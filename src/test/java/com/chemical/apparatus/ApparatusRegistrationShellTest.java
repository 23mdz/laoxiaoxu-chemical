package com.chemical.apparatus;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-1 apparatus registration/active boundary. The registration catalog is the
 * append-only shell the base-JAR Forge registration uses; the active catalog is
 * the existing lookup table. Removing a definition from the active catalog must
 * not shrink the shell, so all 107 bundled types (99 variants + 8 family-only
 * ids, 71 non-family legacy variants) keep their item/block registration and the
 * default state stays fully active and visible.
 */
class ApparatusRegistrationShellTest
{
    private static final String RESOURCE_DIR = "/assets/chemical/apparatus/";

    private static JsonElement document(String name) throws IOException
    {
        try (InputStream in = ApparatusRegistrationShellTest.class
                .getResourceAsStream(RESOURCE_DIR + name))
        {
            assertNotNull(in, "missing bundled resource " + RESOURCE_DIR + name);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static Path mainSource(String relative)
    {
        Path direct = Path.of("src", "main", "java", relative);
        if (Files.isRegularFile(direct)) return direct;
        Path current = Path.of("").toAbsolutePath();
        while (current != null)
        {
            Path nested = current.resolve("src/main/java").resolve(relative);
            if (Files.isRegularFile(nested)) return nested;
            current = current.getParent();
        }
        throw new IllegalStateException("cannot locate " + relative + " from "
                + Path.of("").toAbsolutePath());
    }

    @BeforeEach
    void loadBundledData() throws IOException
    {
        ApparatusRegistry.clearTables();
        JsonArray builtin = document("builtin.json").getAsJsonArray();
        for (JsonElement el : builtin)
            ApparatusRegistry.register(ApparatusRegistry.parseApparatus(el.getAsJsonObject()));
        ApparatusRegistry.loadFamilies(
                document("families.json").getAsJsonObject().getAsJsonArray("families"));
        ApparatusRegistry.loadAliases(
                document("aliases.json").getAsJsonObject().getAsJsonObject("aliases"));
    }

    @AfterEach
    void clear()
    {
        ApparatusRegistry.clearTables();
    }

    @Test
    void defaultRegistrationAndActiveCatalogHoldTheSame107Types() throws IOException
    {
        List<ApparatusType> registration = ApparatusRegistry.registrationCatalog();
        Set<String> registeredIds = ids(registration);
        assertEquals(107, registration.size(), "99 variants + 8 family-only ids");
        assertEquals(107, ApparatusRegistry.all().size(), "the active catalog is not filtered by default");
        assertEquals(registration.size(), ApparatusRegistry.sorted().size());

        JsonArray families = document("families.json").getAsJsonObject().getAsJsonArray("families");
        Set<String> familyIds = new LinkedHashSet<>();
        for (JsonElement el : families) familyIds.add(el.getAsJsonObject().get("id").getAsString());
        assertEquals(36, familyIds.size());
        assertTrue(registeredIds.containsAll(familyIds), "every family has a Forge registration shell");

        Set<String> aliasIds = new LinkedHashSet<>(
                document("aliases.json").getAsJsonObject().getAsJsonObject("aliases").keySet());
        assertEquals(99, aliasIds.size());
        assertTrue(registeredIds.containsAll(aliasIds), "every legacy variant keeps its Forge shell");

        long nonFamily = registration.stream().filter(type -> !familyIds.contains(type.id())).count();
        assertEquals(71, nonFamily, "71 non-family legacy variants stay registered");

        // In the default state active == registration: every type is findable.
        for (ApparatusType type : registration)
            assertTrue(ApparatusRegistry.get(type.id()).isPresent(), type.id() + " must stay active");
    }

    @Test
    void removingActiveTypesDoesNotShrinkTheRegistrationShell() throws IOException
    {
        assertTrue(ApparatusRegistry.get("round_flask").isPresent());
        assertTrue(ApparatusRegistry.get("flask").isPresent());

        ApparatusRegistry.remove("round_flask"); // non-family legacy variant
        ApparatusRegistry.remove("flask");       // family-only id

        assertFalse(ApparatusRegistry.get("round_flask").isPresent());
        assertFalse(ApparatusRegistry.get("flask").isPresent());
        assertEquals(105, ApparatusRegistry.sorted().size(), "the active catalog shrinks");
        assertEquals(105, ApparatusRegistry.all().size());

        List<ApparatusType> registration = ApparatusRegistry.registrationCatalog();
        Set<String> registeredIds = ids(registration);
        assertEquals(107, registration.size(), "the registration shell is append-only");
        assertTrue(registeredIds.contains("round_flask"), "legacy variant shell survives");
        assertTrue(registeredIds.contains("flask"), "family-only shell survives");
        assertTrue(registeredIds.containsAll(
                document("aliases.json").getAsJsonObject().getAsJsonObject("aliases").keySet()));
        Set<String> familyIds = new LinkedHashSet<>();
        for (JsonElement el : document("families.json").getAsJsonObject().getAsJsonArray("families"))
            familyIds.add(el.getAsJsonObject().get("id").getAsString());
        assertEquals(71, registration.stream()
                        .filter(type -> !familyIds.contains(type.id())).count(),
                "non-family legacy variant shells stay registered after an active removal");
    }

    @Test
    void forgeRegistrationLoopUsesTheRegistrationCatalog()
    {
        String source = assertDoesNotThrow(() -> Files.readString(
                mainSource("com/chemical/ChemicalMod.java"), StandardCharsets.UTF_8));
        assertTrue(source.contains("ApparatusRegistry.registrationCatalog()"),
                "ChemicalMod must register from the registration shell, not the active view");
        assertTrue(source.contains("for (ApparatusType t : ApparatusRegistry.registrationCatalog())"),
                "the Forge apparatus registration loop uses the registration catalog");
    }

    @Test
    void fallbackIsStableForEmptyActiveAndBeakerlessTables()
    {
        // Active table with a single non-beaker type: no throw, returns that type.
        ApparatusRegistry.clearTables();
        ApparatusRegistry.register(new ApparatusType("p3b_only_type", "Only", "唯一", "tube", 0,
                List.of(), List.of(), 0, "", 1.0, PortType.GROUND_JOINT, List.of()));
        assertEquals("p3b_only_type",
                assertDoesNotThrow(() -> ApparatusRegistry.getOrFallback("missing")).id());

        // Empty active table but a populated registration shell: prefer the
        // registered beaker, then a deterministic id, never throw.
        ApparatusRegistry.clearTables();
        loadBundledDataUnchecked();
        for (ApparatusType type : ApparatusRegistry.sorted()) ApparatusRegistry.remove(type.id());
        assertTrue(ApparatusRegistry.all().isEmpty(), "active table is empty");
        assertEquals(107, ApparatusRegistry.registrationCatalog().size());
        assertEquals("beaker",
                assertDoesNotThrow(() -> ApparatusRegistry.getOrFallback("missing")).id());

        // Nothing registered anywhere: a fixed placeholder, not an exception.
        ApparatusRegistry.clearTables();
        ApparatusType placeholder = assertDoesNotThrow(() -> ApparatusRegistry.getOrFallback("missing"));
        assertSame(ApparatusRegistry.PLACEHOLDER, placeholder);
        assertEquals(ApparatusRegistry.PLACEHOLDER_ID, placeholder.id());
        assertEquals(0, placeholder.defaultCapacity());
        assertTrue(placeholder.flags().isEmpty());
        assertSame(ApparatusRegistry.PLACEHOLDER,
                assertDoesNotThrow(() -> ApparatusRegistry.getOrFallback(null)));
    }

    private static void loadBundledDataUnchecked()
    {
        try
        {
            for (JsonElement el : document("builtin.json").getAsJsonArray())
                ApparatusRegistry.register(ApparatusRegistry.parseApparatus(el.getAsJsonObject()));
            ApparatusRegistry.loadFamilies(
                    document("families.json").getAsJsonObject().getAsJsonArray("families"));
            ApparatusRegistry.loadAliases(
                    document("aliases.json").getAsJsonObject().getAsJsonObject("aliases"));
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot reload bundled apparatus data", e);
        }
    }

    private static Set<String> ids(List<ApparatusType> types)
    {
        Set<String> out = new LinkedHashSet<>();
        for (ApparatusType type : types) out.add(type.id());
        return out;
    }
}
