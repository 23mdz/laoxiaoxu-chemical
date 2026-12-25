package com.chemical.content;

import com.chemical.api.ChemicalApi;
import com.chemical.chemistry.ElementRegistry;
import com.chemical.chemistry.SubstanceLayersRegistry;
import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-0 default baseline lock. The numbers come from the files actually
 * shipped in this repository; ADR-001 and API-CONTRACT-v1 still say 137
 * reactions, while the repository ships 147. This test intentionally follows
 * the code/data (147): the stale documents need a separate correction and the
 * 10 extra reactions must not be deleted.
 */
class ContentBaselineCountsTest
{
    private static final Path DATA = ContentPackTestSupport.DATA_CHEMICAL;
    private static final Path APPARATUS = DATA.getParent().getParent()
            .resolve("assets").resolve("chemical").resolve("apparatus");

    @Test
    void actualRepoBaselineCountsAreLocked() throws IOException
    {
        assertEquals(208, ChemicalApi.BUILTIN_SUBSTANCE_COUNT);
        assertEquals(208, ChemicalApi.substances().size(),
                "the 208-entry ownership catalogue is unchanged");
        assertEquals(208, idsIn(DATA.resolve("substances"), "substances").size(),
                "the shipped substance files define 208 authored substances");

        ElementRegistry.LoadReport elements = ElementRegistry.reload();
        assertTrue(elements.ok(), () -> "element errors: " + elements.errors());
        assertEquals(60, elements.elements());
        SubstanceLayersRegistry.LoadReport layers = SubstanceLayersRegistry.reload();
        assertTrue(layers.ok(), () -> "element substance errors: " + layers.errors());
        assertEquals(60, layers.elements());
        assertEquals(62, layers.substances(), "60 element records + 2 extra explicit allotropes");
        ContentOwnership.clearCachedCatalogForTests();
        assertEquals(60, ContentOwnership.coreIds(ContentOwnership.Kind.ELEMENT).size());
        assertEquals(63, ContentOwnership.coreIds(ContentOwnership.Kind.SUBSTANCE).size(),
                "water plus the 62 element-derived substance records");
        assertEquals(207, ContentOwnership.officialIds(ContentOwnership.Kind.SUBSTANCE).size());

        List<Path> reactionFiles = topLevelJson(DATA.resolve("reactions")).stream()
                .filter(path -> !path.getFileName().toString().equals("template_conditions.json"))
                .toList();
        assertEquals(20, reactionFiles.size(), "20 root reaction documents");
        Set<String> reactionIds = new LinkedHashSet<>();
        for (Path file : reactionFiles)
            for (JsonObject entry : entries(file, "reactions"))
                reactionIds.add(requireText(entry, "id", file));
        assertEquals(147, reactionIds.size(),
                "the repo ships 147 reactions (134 legacy + 13 multi-channel) in 20 files, "
                        + "not the stale ADR/API-CONTRACT 137; correct the docs, never delete 10 reactions");
        assertEquals(147, ContentOwnership.officialIds(ContentOwnership.Kind.REACTION).size(),
                "the official source catalogue must match the shipped reaction count");
        assertTrue(ContentOwnership.officialIds(ContentOwnership.Kind.REACTION).containsAll(reactionIds));

        assertEquals(40, ReactionTemplateRegistry.loadBuiltin(),
                "40 bundled reaction templates");

        Set<String> legacyApparatus = new LinkedHashSet<>(
                idsOf(parse(APPARATUS.resolve("builtin.json")), "apparatus"));
        JsonObject families = parse(APPARATUS.resolve("families.json")).getAsJsonObject();
        Set<String> familyIds = new LinkedHashSet<>();
        Set<String> variantIds = new LinkedHashSet<>();
        for (JsonElement element : families.getAsJsonArray("families"))
        {
            JsonObject family = element.getAsJsonObject();
            familyIds.add(requireText(family, "id", APPARATUS.resolve("families.json")));
            for (JsonElement variant : family.getAsJsonArray("variants"))
                variantIds.add(variant.getAsString());
        }
        Set<String> allApparatus = new LinkedHashSet<>(legacyApparatus);
        allApparatus.addAll(familyIds);
        allApparatus.addAll(variantIds);
        Set<String> legacyVariants = new LinkedHashSet<>(allApparatus);
        legacyVariants.removeAll(familyIds);
        assertEquals(99, variantIds.size(), "99 apparatus variants");
        assertEquals(36, familyIds.size(), "36 apparatus families");
        assertEquals(71, legacyVariants.size(), "71 legacy variant types");
        assertEquals(107, allApparatus.size(), "36 families plus 71 legacy variant types");
        assertEquals(107, ContentOwnership.officialIds(ContentOwnership.Kind.APPARATUS).size());

        ContentPack builtIn = ContentPack.load(DATA, PackIdentity.Source.BASE_OFFICIAL);
        assertEquals(1, builtIn.guides().size(), "one bundled guide");
        ContentPackGuide guide = builtIn.guides().get(0);
        assertEquals(5, guide.chapters().size(), "5 guide chapters");
        assertEquals(20, guide.chapters().stream()
                .mapToInt(chapter -> chapter.pages().size()).sum(), "20 guide pages");

        assertTrue(ContentOwnership.diagnostics().isEmpty(),
                () -> "bundled source scan diagnostics: " + ContentOwnership.diagnostics());
    }

    private static Set<String> idsIn(Path directory, String arrayKey) throws IOException
    {
        Set<String> ids = new LinkedHashSet<>();
        for (Path file : topLevelJson(directory))
            for (JsonObject entry : entries(file, arrayKey))
                ids.add(requireText(entry, "id", file));
        return ids;
    }

    private static List<JsonObject> entries(Path file, String arrayKey) throws IOException
    {
        JsonElement root = parse(file);
        JsonArray array;
        if (root.isJsonArray()) array = root.getAsJsonArray();
        else
        {
            JsonElement value = root.getAsJsonObject().get(arrayKey);
            if (value == null || !value.isJsonArray()) return List.of();
            array = value.getAsJsonArray();
        }
        java.util.ArrayList<JsonObject> out = new java.util.ArrayList<>();
        for (JsonElement element : array)
            if (element != null && element.isJsonObject()) out.add(element.getAsJsonObject());
        return out;
    }

    private static Set<String> idsOf(JsonElement root, String arrayKey)
    {
        JsonArray array = root.isJsonArray() ? root.getAsJsonArray()
                : root.getAsJsonObject().getAsJsonArray(arrayKey);
        Set<String> ids = new LinkedHashSet<>();
        for (JsonElement element : array) ids.add(element.getAsJsonObject().get("id").getAsString());
        return ids;
    }

    private static String requireText(JsonObject object, String field, Path file)
    {
        JsonElement value = object.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalStateException(file + ": missing string '" + field + "'");
        return value.getAsString();
    }

    private static List<Path> topLevelJson(Path directory) throws IOException
    {
        try (Stream<Path> files = Files.list(directory))
        {
            return files.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    private static JsonElement parse(Path file) throws IOException
    {
        return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
    }
}
