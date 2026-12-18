package com.chemical.chemistry.template;

import com.chemical.core.thermo.impl.GibbsFeasibility;
import com.chemical.core.thermo.impl.GibbsFeasibility.Confidence;
import com.chemical.core.thermo.impl.GibbsFeasibility.FormationData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * V15: the classifier behind the scientific-credibility axis of a candidate.
 *
 * <p>Four classes are produced from existing data, in this precedence order:</p>
 * <ol>
 *   <li>{@link TemplateConditions.Evidence#LITERATURE} ("verified/literature"):
 *       every reactant and product of the template has a
 *       {@code confidence = LITERATURE} entry in the bundled Gibbs formation
 *       table;</li>
 *   <li>{@link TemplateConditions.Evidence#DATA_SUPPORTED}: no complete
 *       literature Gibbs match, but an authored reaction in
 *       {@code data/chemical/reactions/*.json} has the same reactant/product
 *       sets, or every participant has a non-estimated sourced property in
 *       {@code data/chemical/substances/*.json};</li>
 *   <li>{@link TemplateConditions.Evidence#ESTIMATED}: only the template rule
 *       supports the shape (no literature, reaction-data or property
 *       support);</li>
 *   <li>{@link TemplateConditions.Evidence#UNKNOWN}: at least one participant
 *       has no shipped substance data at all, so nothing can be checked.</li>
 * </ol>
 *
 * <p>The class reads only classpath data (JDK + Gson + the pure
 * {@link GibbsFeasibility} loader) so JUnit and tools can run it without a
 * game bootstrap. It never upgrades missing evidence. The execution axis is a
 * separate question answered by {@link TemplateConditions}: missing conditions
 * make a candidate UNKNOWN on that axis, not on the credibility axis.</p>
 */
public final class TemplateEvidence
{
    /** Classpath directory of the shipped substance tables. */
    public static final String SUBSTANCES_DIRECTORY = "data/chemical/substances";

    /** Classpath directory of the shipped authored reaction documents. */
    public static final String REACTIONS_DIRECTORY = "data/chemical/reactions";

    private static final String TEMPLATE_CONDITIONS_FILE = "template_conditions.json";

    /** One evidence decision with a human-readable reason (used by tests and reports). */
    public record Classification(TemplateConditions.Evidence evidence, String reason)
    {
        public Classification
        {
            if (evidence == null) throw new IllegalArgumentException("evidence is required");
            if (reason == null || reason.isBlank()) throw new IllegalArgumentException("reason is required");
            reason = reason.trim();
        }

        /** True when the class is not UNKNOWN; this is not an execution claim. */
        public boolean known()
        {
            return evidence != TemplateConditions.Evidence.UNKNOWN;
        }
    }

    private record ReactionSides(Set<String> reactants, Set<String> products)
    {
        public ReactionSides
        {
            if (reactants == null || reactants.isEmpty())
                throw new IllegalArgumentException("reaction reactants must not be empty");
            if (products == null || products.isEmpty())
                throw new IllegalArgumentException("reaction products must not be empty");
            reactants = Set.copyOf(reactants);
            products = Set.copyOf(products);
        }
    }

    private record Index(
            GibbsFeasibility gibbs,
            Set<String> substanceIds,
            Set<String> propertySubstances,
            Map<ReactionSides, List<String>> authoredReactions)
    {
    }

    private record JsonDocument(String name, String json)
    {
    }

    private static volatile Index index;

    private TemplateEvidence()
    {
    }

    /** Drops the cached data; the next classification re-reads the classpath tables. */
    public static synchronized void invalidate()
    {
        index = null;
    }

    /**
     * Classifies one template with the bundled evidence tables.
     *
     * @return the four-class evidence decision with its reason
     * @throws IllegalArgumentException when the template is null
     */
    public static Classification explain(ReactionFamilyTemplate template)
    {
        if (template == null) throw new IllegalArgumentException("reaction template is required");
        Index data = index();
        Set<String> reactants = template.reactants().stream().map(ReactionFamilyTemplate.Amount::id)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Set<String> products = template.products().stream().map(ReactionFamilyTemplate.Amount::id)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Set<String> participants = new LinkedHashSet<>();
        participants.addAll(reactants);
        participants.addAll(products);

        List<String> missing = new ArrayList<>();
        for (String participant : participants)
            if (!data.substanceIds().contains(participant)) missing.add(participant);
        if (!missing.isEmpty())
            return new Classification(TemplateConditions.Evidence.UNKNOWN,
                    "missing substance data for " + missing);

        List<String> notLiterature = new ArrayList<>();
        for (String participant : participants)
        {
            Optional<FormationData> formation = data.gibbs().find(participant);
            if (formation.isEmpty() || formation.get().confidence() != Confidence.LITERATURE)
                notLiterature.add(participant);
        }
        if (notLiterature.isEmpty())
            return new Classification(TemplateConditions.Evidence.LITERATURE,
                    "all participants have LITERATURE Gibbs formation data");

        List<String> matches = data.authoredReactions()
                .getOrDefault(new ReactionSides(reactants, products), List.of());
        if (!matches.isEmpty())
            return new Classification(TemplateConditions.Evidence.DATA_SUPPORTED,
                    "authored reaction data has the same sides: " + matches);

        if (data.propertySubstances().containsAll(participants))
            return new Classification(TemplateConditions.Evidence.DATA_SUPPORTED,
                    "all participants have non-estimated sourced substance properties");

        return new Classification(TemplateConditions.Evidence.ESTIMATED,
                "template rule only: no complete Gibbs literature match, matching authored reaction or "
                        + "property support");
    }

    /** Classifies one template with the bundled evidence tables. */
    public static TemplateConditions.Evidence classify(ReactionFamilyTemplate template)
    {
        return explain(template).evidence();
    }

    // ------------------------------------------------------- bundled data ----

    private static Index index()
    {
        Index current = index;
        if (current != null) return current;
        return loadIndex();
    }

    private static synchronized Index loadIndex()
    {
        if (index != null) return index;
        GibbsFeasibility gibbs = GibbsFeasibility.loadBundled();
        Set<String> substanceIds = new HashSet<>();
        Set<String> propertySubstances = new HashSet<>();
        for (JsonDocument document : bundledJson(SUBSTANCES_DIRECTORY))
            loadSubstances(document, substanceIds, propertySubstances);

        Map<ReactionSides, List<String>> reactions = new HashMap<>();
        for (JsonDocument document : bundledJson(REACTIONS_DIRECTORY))
        {
            if (document.name().endsWith("/" + TEMPLATE_CONDITIONS_FILE)
                    || document.name().equals(TEMPLATE_CONDITIONS_FILE)) continue;
            loadReactions(document, reactions);
        }
        Index loaded = new Index(gibbs, Set.copyOf(substanceIds), Set.copyOf(propertySubstances),
                Map.copyOf(reactions));
        index = loaded;
        return loaded;
    }

    private static void loadSubstances(JsonDocument document, Set<String> substanceIds,
                                       Set<String> propertySubstances)
    {
        JsonArray entries = array(parseRoot(document), "substances");
        if (entries == null) return;
        for (JsonElement element : entries)
        {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject substance = element.getAsJsonObject();
            String id = string(substance, "id");
            if (id == null || id.isBlank()) continue;
            substanceIds.add(id);
            if (hasSourcedProperty(substance)) propertySubstances.add(id);
        }
    }

    private static boolean hasSourcedProperty(JsonObject substance)
    {
        JsonElement propertiesValue = substance.get("properties");
        if (propertiesValue == null || !propertiesValue.isJsonArray()) return false;
        for (JsonElement element : propertiesValue.getAsJsonArray())
        {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject property = element.getAsJsonObject();
            String source = string(property, "source");
            if (source == null || source.isBlank()) continue;
            JsonElement estimate = property.get("estimate");
            if (estimate != null && estimate.isJsonPrimitive() && estimate.getAsJsonPrimitive().isBoolean()
                    && estimate.getAsBoolean()) continue;
            return true;
        }
        return false;
    }

    private static void loadReactions(JsonDocument document, Map<ReactionSides, List<String>> reactions)
    {
        JsonArray entries = array(parseRoot(document), "reactions");
        if (entries == null) return;
        for (JsonElement element : entries)
        {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject reaction = element.getAsJsonObject();
            String reactionId = string(reaction, "id");
            if (reactionId == null || reactionId.isBlank())
                reactionId = document.name();
            addSides(reactions, reaction, reactionId, true);
            JsonElement channelsValue = reaction.get("channels");
            if (channelsValue == null || !channelsValue.isJsonArray()) continue;
            int channelIndex = 0;
            for (JsonElement channelElement : channelsValue.getAsJsonArray())
            {
                if (channelElement == null || !channelElement.isJsonObject()) continue;
                JsonObject channel = channelElement.getAsJsonObject();
                String channelId = string(channel, "id");
                addSides(reactions, channel, reactionId + "#" + (channelId == null
                        ? String.valueOf(channelIndex) : channelId), false);
                channelIndex++;
            }
        }
    }

    private static void addSides(Map<ReactionSides, List<String>> reactions, JsonObject object,
                                 String id, boolean topLevel)
    {
        Set<String> inputs = amountIds(object.get("inputs"));
        Set<String> outputs = amountIds(object.get("outputs"));
        if (inputs.isEmpty() || outputs.isEmpty()) return;
        ReactionSides sides = new ReactionSides(inputs, outputs);
        reactions.computeIfAbsent(sides, key -> new ArrayList<>()).add(id);
    }

    private static Set<String> amountIds(JsonElement side)
    {
        if (side == null || !side.isJsonArray()) return Set.of();
        Set<String> ids = new LinkedHashSet<>();
        for (JsonElement element : side.getAsJsonArray())
        {
            if (element == null || !element.isJsonObject()) continue;
            String id = string(element.getAsJsonObject(), "id");
            if (id != null && !id.isBlank()) ids.add(id);
        }
        return Set.copyOf(ids);
    }

    private static JsonElement parseRoot(JsonDocument document)
    {
        try
        {
            JsonElement root = JsonParser.parseString(document.json());
            if (root == null) throw new IllegalArgumentException("JSON is empty");
            return root;
        }
        catch (JsonParseException e)
        {
            throw new IllegalStateException(document.name() + ": invalid JSON: " + e.getMessage(), e);
        }
    }

    private static JsonArray array(JsonElement root, String key)
    {
        if (root.isJsonArray()) return root.getAsJsonArray();
        if (!root.isJsonObject()) return null;
        JsonElement value = root.getAsJsonObject().get(key);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
    }

    private static String string(JsonObject object, String key)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return null;
        return value.getAsString();
    }

    private static List<JsonDocument> bundledJson(String directory)
    {
        try
        {
            ClassLoader loader = TemplateEvidence.class.getClassLoader();
            URL url = loader.getResource(directory);
            if (url == null)
                throw new IllegalStateException("bundled data directory not found on classpath: " + directory);
            String protocol = url.getProtocol();
            if ("file".equals(protocol) || "union".equals(protocol))
            {
                Path root = Paths.get(url.toURI());
                return readDirectory(root);
            }
            if ("jar".equals(protocol)) return readJar(url, directory);
            throw new IllegalStateException("unsupported classpath protocol '" + protocol + "' for " + directory);
        }
        catch (IOException e)
        {
            throw new IllegalStateException("cannot read bundled data directory " + directory, e);
        }
        catch (java.net.URISyntaxException e)
        {
            throw new IllegalStateException("invalid classpath URL for " + directory, e);
        }
    }

    private static List<JsonDocument> readDirectory(Path directory) throws IOException
    {
        if (!Files.isDirectory(directory))
            throw new IOException("data directory not found: " + directory);
        List<Path> files;
        try (Stream<Path> listing = Files.list(directory))
        {
            files = listing.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        }
        List<JsonDocument> documents = new ArrayList<>(files.size());
        for (Path file : files)
            documents.add(new JsonDocument(file.getFileName().toString(), Files.readString(file, StandardCharsets.UTF_8)));
        return documents;
    }

    private static List<JsonDocument> readJar(URL url, String directory) throws IOException
    {
        String prefix = directory.endsWith("/") ? directory : directory + "/";
        JarURLConnection connection = (JarURLConnection) url.openConnection();
        List<JsonDocument> documents = new ArrayList<>();
        try (JarFile jar = connection.getJarFile())
        {
            List<String> names = jar.stream()
                    .map(JarEntry::getName)
                    .filter(name -> name.startsWith(prefix))
                    .filter(name -> name.length() > prefix.length() && name.indexOf('/', prefix.length()) < 0)
                    .filter(name -> name.endsWith(".json"))
                    .sorted()
                    .toList();
            for (String name : names)
            {
                JarEntry entry = jar.getJarEntry(name);
                if (entry == null) continue;
                try (InputStream stream = jar.getInputStream(entry))
                {
                    documents.add(new JsonDocument(name, new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
        }
        return documents;
    }
}
