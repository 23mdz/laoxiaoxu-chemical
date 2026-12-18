package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.template.ReactionFamilyTemplate;
import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V1.6b: the bundled reaction catalog and the reaction-family template catalog
 * share {@code data/chemical/reactions}, but only the root documents are
 * reactions. The scan must not feed {@code templates/*.json} to the reaction
 * parser (the V5.2 client boot logged sixteen {@code Bad reaction file}
 * errors), while the template registry must keep loading its forty
 * documents. V15's {@code template_conditions.json} is a root catalog document
 * owned by {@code TemplateConditions} and must be skipped by the same scan.
 */
class ReactionRegistryBuiltinTest
{
    private static final Set<String> OWNED_SUBSTANCES = new LinkedHashSet<>();
    private final Set<String> before = new LinkedHashSet<>();

    /** Registers the shipped substances so the conservation gate accepts the real reactions. */
    @BeforeAll
    static void registerShippedSubstances() throws IOException
    {
        for (Path file : jsonFiles(dataChemical().resolve("substances")))
        {
            for (JsonElement element : entries(file, "substances"))
            {
                JsonObject object = element.getAsJsonObject();
                Substance substance = SubstanceManager.parseSubstance(object);
                SpeciesExtras extras = DataSpeciesCatalog.parseExtras(object, substance.formula());
                if (SubstanceManager.get(substance.id()).isEmpty()) OWNED_SUBSTANCES.add(substance.id());
                SubstanceManager.register(substance, extras);
            }
        }
    }

    @AfterAll
    static void unregisterShippedSubstances()
    {
        for (String id : OWNED_SUBSTANCES) SubstanceManager.remove(id);
        OWNED_SUBSTANCES.clear();
    }

    @BeforeEach
    void snapshotReactions()
    {
        before.addAll(registeredIds());
    }

    @AfterEach
    void restoreReactions()
    {
        Set<String> added = registeredIds();
        added.removeAll(before);
        for (String id : added) ReactionRegistry.remove(id);
    }

    @Test
    void bundledReactionScanSkipsTheTemplateCatalog() throws IOException
    {
        Path reactions = dataChemical().resolve("reactions");
        Path templates = reactions.resolve("templates");

        List<Path> files = ReactionRegistry.reactionFiles(reactions);
        assertEquals(19, files.size(), "only the root reaction documents are reactions");
        assertTrue(files.stream().noneMatch(path -> path.startsWith(templates)),
                "no file under templates/ may be treated as a reaction document");

        int loaded = ReactionRegistry.loadDirectory(reactions);
        assertEquals(138, loaded, "reaction count: 125 legacy + 13 P3.6-3 multi-channel reactions");
        Set<String> added = registeredIds();
        added.removeAll(before);
        assertEquals(138, added.size(), "every bundled reaction must be registered exactly once");

        Set<String> templateIds = templateIds(templates);
        assertEquals(40, templateIds.size(), "V15 ships exactly forty reaction-family templates");
        for (String id : templateIds)
            assertTrue(ReactionRegistry.get(id).isEmpty(),
                    "reaction registry must not contain template id " + id);

        assertEquals(40, ReactionTemplateRegistry.reload(),
                "the template catalog still loads its forty documents");
        Set<String> registeredTemplates = ReactionTemplateRegistry.all().stream()
                .map(ReactionFamilyTemplate::id)
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(templateIds, registeredTemplates,
                "the template registry owns exactly the forty template ids");
    }

    private static Set<String> registeredIds()
    {
        Set<String> ids = new LinkedHashSet<>();
        for (Reaction reaction : ReactionRegistry.all()) ids.add(reaction.id());
        return ids;
    }

    private static List<Path> jsonFiles(Path directory) throws IOException
    {
        try (Stream<Path> files = Files.list(directory))
        {
            return files.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    private static JsonArray entries(Path file, String arrayKey) throws IOException
    {
        JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
        return root.isJsonArray() ? root.getAsJsonArray()
                : root.getAsJsonObject().getAsJsonArray(arrayKey);
    }

    private static Set<String> templateIds(Path templates) throws IOException
    {
        Set<String> ids = new TreeSet<>();
        try (Stream<Path> files = Files.list(templates))
        {
            for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .filter(path -> !path.getFileName().toString().equals("index.json"))
                    .sorted()
                    .toList())
            {
                JsonObject object = JsonParser.parseString(
                        Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                ids.add(object.get("id").getAsString());
            }
        }
        return ids;
    }

    private static Path dataChemical()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate data/chemical from " + Path.of("").toAbsolutePath());
    }
}
