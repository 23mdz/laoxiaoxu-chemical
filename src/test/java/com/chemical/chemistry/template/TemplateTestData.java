package com.chemical.chemistry.template;

import com.chemical.api.Substance;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.template.ReactionFamilyTemplate.Amount;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * V3.1/V15 test fixture: the real shipped template, condition and substance
 * JSON, read straight from the project resources so the plain JUnit JVM needs
 * no game bootstrap. The helper builds a
 * {@link ReactionTemplateRegistry.SpeciesLookup} without side effects and can
 * register the real data for the species a command test needs.
 */
public final class TemplateTestData
{
    private TemplateTestData()
    {
    }

    static final Path DATA_CHEMICAL = locate("src/main/resources/data/chemical");

    private static Path locate(String relative)
    {
        Path direct = Path.of(relative);
        if (Files.isDirectory(direct)) return direct.toAbsolutePath().normalize();
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve(relative);
            if (Files.isDirectory(nested)) return nested.toAbsolutePath().normalize();
        }
        throw new IllegalStateException("cannot locate " + relative + " from " + Path.of("").toAbsolutePath());
    }

    public static Path templateDirectory()
    {
        return DATA_CHEMICAL.resolve("reactions").resolve("templates");
    }

    /** The shipped V15 condition gate document. */
    public static Path conditionsFile()
    {
        return DATA_CHEMICAL.resolve("reactions").resolve("template_conditions.json");
    }

    /** The shipped V15 route-chain document. */
    public static Path routeChainFile()
    {
        return DATA_CHEMICAL.resolve("route_chains").resolve("chains.json");
    }

    /** Root of the bundled {@code data/chemical} resources. */
    public static Path dataChemical()
    {
        return DATA_CHEMICAL;
    }

    /** Every shipped template document, sorted by file name. */
    public static List<Path> templateFiles()
    {
        try (Stream<Path> files = Files.list(templateDirectory()))
        {
            return files.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
        catch (IOException e)
        {
            throw new IllegalStateException("cannot list " + templateDirectory(), e);
        }
    }

    /** Formula / molar mass / formal charge of every shipped substance, no registration. */
    public static ReactionTemplateRegistry.SpeciesLookup speciesLookup()
    {
        Map<String, ReactionTemplateRegistry.SpeciesFacts> facts = new LinkedHashMap<>();
        for (Path file : substanceFiles())
        {
            for (JsonObject object : entries(file, "substances"))
            {
                if (!object.has("id")) continue;
                Substance substance = SubstanceManager.parseSubstance(object);
                SpeciesExtras extras = DataSpeciesCatalog.parseExtras(object, substance.formula());
                facts.put(substance.id(), new ReactionTemplateRegistry.SpeciesFacts(
                        substance.id(), substance.formula(), substance.molarMass(),
                        extras.totalFormalCharge()));
            }
        }
        return speciesId -> Optional.ofNullable(facts.get(speciesId));
    }

    /**
     * Registers the real shipped substance data for every species referenced by
     * the forty bundled templates. Returns which ids this call actually added
     * so the caller can remove them again.
     */
    public static Map<String, Boolean> ensureTemplateSpecies()
    {
        ReactionTemplateRegistry.reload();
        Set<String> wanted = new TreeSet<>();
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            for (Amount amount : template.reactants()) wanted.add(amount.id());
            for (Amount amount : template.products()) wanted.add(amount.id());
        }

        Map<String, JsonObject> byId = new LinkedHashMap<>();
        for (Path file : substanceFiles())
            for (JsonObject object : entries(file, "substances"))
                if (object.has("id")) byId.put(object.get("id").getAsString(), object);

        Map<String, Boolean> owned = new LinkedHashMap<>();
        for (String id : wanted)
        {
            JsonObject entry = byId.get(id);
            if (entry == null)
                throw new IllegalStateException("template species '" + id + "' has no shipped substance data");
            boolean present = SubstanceManager.get(id).isPresent();
            Substance substance = SubstanceManager.parseSubstance(entry);
            SubstanceManager.register(substance, DataSpeciesCatalog.parseExtras(entry, substance.formula()));
            owned.put(id, !present);
        }
        return owned;
    }

    /** Removes only the substances this test run registered itself. */
    public static void release(Map<String, Boolean> owned)
    {
        if (owned == null) return;
        for (Map.Entry<String, Boolean> entry : owned.entrySet())
            if (Boolean.TRUE.equals(entry.getValue()))
                SubstanceManager.remove(entry.getKey());
    }

    private static List<Path> substanceFiles()
    {
        Path directory = DATA_CHEMICAL.resolve("substances");
        try (Stream<Path> files = Files.list(directory))
        {
            return files.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
        catch (IOException e)
        {
            throw new IllegalStateException("cannot list " + directory, e);
        }
    }

    private static List<JsonObject> entries(Path file, String arrayKey)
    {
        JsonElement root;
        try
        {
            root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
        JsonArray array = root.isJsonArray() ? root.getAsJsonArray()
                : root.getAsJsonObject().getAsJsonArray(arrayKey);
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement element : array)
            if (element.isJsonObject()) out.add(element.getAsJsonObject());
        return out;
    }
}
