package com.chemical.core.polymer;

import com.chemical.ChemicalMod;
import com.chemical.api.Substance;
import com.chemical.chemistry.FormulaParser;
import com.chemical.chemistry.SubstanceManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Registry and data loader of the P3.7 polymer descriptors.
 *
 * <p>Built-in data lives in {@code data/chemical/polymer/*.json}; data packs and
 * users can add or override entries through the same folder and through
 * {@code config/chemical/polymer/*.json}. Loading never invents values: a
 * malformed entry is logged and skipped instead of being repaired.</p>
 *
 * <p>The loader validates the declared numbers against the substance registry
 * ({@link #validate(Collection, Function)}): repeat-unit formula and molar mass
 * must agree with the registered substance, and the density must agree with the
 * substance density. Mn/Mw/PDI stay model values and must be flagged with a
 * {@link PolymerDescriptor.Basis} plus a note when estimated.</p>
 */
public final class PolymerCatalog
{
    private static final Map<String, PolymerDescriptor> BY_ID = new LinkedHashMap<>();
    private static volatile boolean builtinLoaded;

    private PolymerCatalog()
    {
    }

    /** Adds one descriptor; duplicate ids are rejected (data packs must not shadow). */
    public static synchronized void register(PolymerDescriptor descriptor)
    {
        if (descriptor == null) throw new IllegalArgumentException("polymer descriptor is null");
        PolymerDescriptor previous = BY_ID.putIfAbsent(descriptor.substanceId(), descriptor);
        if (previous != null)
            throw new IllegalArgumentException("duplicate polymer descriptor for '"
                    + descriptor.substanceId() + "'");
    }

    public static synchronized Optional<PolymerDescriptor> get(String substanceId)
    {
        return Optional.ofNullable(BY_ID.get(substanceId));
    }

    /** Descriptor of a substance, throwing when the data pack did not declare it. */
    public static PolymerDescriptor require(String substanceId)
    {
        return get(substanceId).orElseThrow(() -> new IllegalArgumentException(
                "no polymer descriptor for substance '" + substanceId + "'"));
    }

    public static synchronized Collection<PolymerDescriptor> all()
    {
        return List.copyOf(BY_ID.values());
    }

    public static synchronized int size()
    {
        return BY_ID.size();
    }

    public static synchronized boolean isEmpty()
    {
        return BY_ID.isEmpty();
    }

    /** Clears and reloads built-in + config descriptors (for /chemistry reload). */
    public static synchronized void reload()
    {
        BY_ID.clear();
        builtinLoaded = false;
        loadBuiltin();
    }

    /** Loads the shipped data once (idempotent). */
    public static synchronized void loadBuiltin()
    {
        if (builtinLoaded) return;
        builtinLoaded = true;
        try
        {
            Path dir = ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                    .findResource("data", "chemical", "polymer");
            loadDir(dir);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load built-in polymer descriptors", e);
        }
        loadDir(FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("polymer"));

        List<String> problems = validate(BY_ID.values(), SubstanceManager::get);
        if (problems.isEmpty())
        {
            ChemicalMod.LOGGER.info("Loaded {} polymer descriptor(s)", BY_ID.size());
        }
        else
        {
            ChemicalMod.LOGGER.warn("Polymer descriptor check: {} problem(s)", problems.size());
            for (String problem : problems) ChemicalMod.LOGGER.warn("  {}", problem);
        }
    }

    /** Loads every {@code *.json} under one directory (no-op when absent). */
    public static synchronized void loadDir(Path dir)
    {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir))
        {
            files.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".json"))
                    .sorted()
                    .forEach(PolymerCatalog::loadFile);
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad polymer descriptor directory {}", dir, e);
        }
    }

    private static void loadFile(Path path)
    {
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(path));
            int loaded = 0;
            for (PolymerDescriptor descriptor : parse(root))
            {
                register(descriptor);
                loaded++;
            }
            ChemicalMod.LOGGER.info("Loaded {} polymer descriptor(s) from {}", loaded,
                    path.getFileName());
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad polymer descriptor file {}: {}", path, e.getMessage());
        }
    }

    /**
     * Parses one JSON document (an array, or an object with a {@code polymers}
     * array). Entry problems throw {@link IllegalArgumentException}; the caller
     * decides whether to skip a file or the whole reload.
     */
    public static List<PolymerDescriptor> parse(JsonElement root)
    {
        if (root == null || root.isJsonNull())
            throw new IllegalArgumentException("empty polymer document");
        JsonArray entries = root.isJsonArray() ? root.getAsJsonArray()
                : root.getAsJsonObject().getAsJsonArray("polymers");
        if (entries == null)
            throw new IllegalArgumentException("polymer document needs a 'polymers' array");

        List<PolymerDescriptor> parsed = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonElement element : entries)
        {
            if (!element.isJsonObject())
                throw new IllegalArgumentException("polymer entry is not an object");
            PolymerDescriptor descriptor = parseEntry(element.getAsJsonObject());
            if (!seen.add(descriptor.substanceId()))
                throw new IllegalArgumentException("duplicate polymer descriptor '"
                        + descriptor.substanceId() + "' in one document");
            parsed.add(descriptor);
        }
        return List.copyOf(parsed);
    }

    /** Parses one descriptor object. */
    public static PolymerDescriptor parseEntry(JsonObject object)
    {
        String id = requiredString(object, "id");
        PolymerCategory category = PolymerCategory.parse(requiredString(object, "category"));
        String monomer = requiredString(object, "monomer");

        JsonObject repeat = requiredObject(object, "repeat_unit");
        String formula = requiredString(repeat, "formula");
        double declaredMolarMass = requiredDouble(repeat, "molar_mass_g_per_mol");
        double formulaMolarMass = FormulaParser.parse(formula).molarMass();
        if (!(formulaMolarMass > 0.0))
            throw new IllegalArgumentException("invalid repeat-unit formula '" + formula + "'");
        double deviation = Math.abs(formulaMolarMass - declaredMolarMass)
                / Math.max(formulaMolarMass, declaredMolarMass);
        if (deviation > 0.01)
            throw new IllegalArgumentException("repeat-unit molar mass " + declaredMolarMass
                    + " g/mol does not match formula '" + formula + "' ("
                    + formulaMolarMass + " g/mol)");

        double dp = requiredDouble(object, "degree_of_polymerization");
        double pdi = object.has("polydispersity_index")
                ? object.get("polydispersity_index").getAsDouble() : 1.0;
        PolymerDescriptor.Basis basis = object.has("molecular_weight_basis")
                ? PolymerDescriptor.Basis.parse(object.get("molecular_weight_basis").getAsString())
                : PolymerDescriptor.Basis.ESTIMATED;

        JsonObject mechanicalObject = requiredObject(object, "mechanical");
        PolymerDescriptor.Mechanical mechanical = new PolymerDescriptor.Mechanical(
                requiredDouble(mechanicalObject, "tensile_strength_mpa"),
                requiredDouble(mechanicalObject, "elongation_at_break_percent"),
                requiredDouble(mechanicalObject, "youngs_modulus_mpa"),
                mechanicalObject.has("basis")
                        ? PolymerDescriptor.Basis.parse(mechanicalObject.get("basis").getAsString())
                        : PolymerDescriptor.Basis.ESTIMATED);

        Set<ProcessingMethod> processing = new LinkedHashSet<>();
        for (JsonElement method : requiredArray(object, "processing"))
            processing.add(ProcessingMethod.parse(method.getAsString()));

        JsonObject recyclingObject = requiredObject(object, "recycling");
        Set<RecyclingRoute> routes = new LinkedHashSet<>();
        for (JsonElement route : requiredArray(recyclingObject, "routes"))
            routes.add(RecyclingRoute.parse(route.getAsString()));
        String recyclingNote = recyclingObject.has("note")
                ? recyclingObject.get("note").getAsString() : "";
        PolymerDescriptor.Recycling recycling =
                new PolymerDescriptor.Recycling(routes, recyclingNote);

        return PolymerDescriptor.builder(id)
                .category(category)
                .monomer(monomer)
                .repeatUnit(formula, declaredMolarMass)
                .degreeOfPolymerization(dp)
                .polydispersity(pdi)
                .molecularWeightBasis(basis)
                .crosslinkFraction(optionalDouble(object, "crosslink_fraction", 0.0))
                .glassTransitionCelsius(requiredDouble(object, "glass_transition_c"))
                .densityGPerCm3(requiredDouble(object, "density_g_cm3"))
                .mechanical(mechanical)
                .processing(processing)
                .recycling(recycling)
                .note(object.has("note") ? object.get("note").getAsString() : "")
                .build();
    }

    /**
     * Cross-checks the descriptors against the substance registry.
     *
     * @param lookup resolves a substance id; an empty result is reported as a
     *               missing substance, so pass the real registry at runtime and
     *               a fixture map in tests
     * @return human-readable problems; empty when everything is consistent
     */
    public static List<String> validate(Collection<PolymerDescriptor> descriptors,
                                        Function<String, Optional<Substance>> lookup)
    {
        List<String> problems = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        for (PolymerDescriptor descriptor : descriptors)
        {
            String id = descriptor.substanceId();
            if (!ids.add(id))
                problems.add("duplicate polymer descriptor '" + id + "'");

            Optional<Substance> substance = lookup == null
                    ? Optional.empty() : lookup.apply(id);
            if (substance.isPresent())
            {
                Substance value = substance.get();
                try
                {
                    Map<String, Integer> declared = FormulaParser.parse(descriptor.repeatUnitFormula())
                            .elements();
                    Map<String, Integer> actual = FormulaParser.parse(value.formula()).elements();
                    if (!declared.equals(actual))
                        problems.add(id + ": repeat unit " + descriptor.repeatUnitFormula()
                                + " does not match substance formula " + value.formula());
                }
                catch (RuntimeException e)
                {
                    problems.add(id + ": cannot compare formulas: " + e.getMessage());
                }
                double declaredDensity = descriptor.densityGPerCm3();
                double substanceDensity = value.density();
                if (substanceDensity > 0.0)
                {
                    double deviation = Math.abs(declaredDensity - substanceDensity)
                            / substanceDensity;
                    if (deviation > 0.05)
                        problems.add(id + ": polymer density " + declaredDensity
                                + " differs from substance density " + substanceDensity
                                + " by more than 5%");
                }
            }
            else if (lookup != null)
            {
                problems.add(id + ": descriptor has no registered substance");
            }

            if (descriptor.molecularWeightsEstimated() && descriptor.note().isEmpty())
                problems.add(id + ": estimated molecular weight without a note");
            if (descriptor.numberAverageMolarMassGPerMol() <= 0.0)
                problems.add(id + ": non-positive Mn");
            if (!(descriptor.computedPolydispersityIndex() >= 1.0))
                problems.add(id + ": recomputed PDI below 1");
            if (descriptor.processing().isEmpty())
                problems.add(id + ": no processing method");
            if (descriptor.recycling().routes().isEmpty())
                problems.add(id + ": no recycling route");
        }
        return List.copyOf(problems);
    }

    // ------------------------------------------------------------- JSON utils

    private static String requiredString(JsonObject object, String key)
    {
        if (!object.has(key) || !object.get(key).isJsonPrimitive())
            throw new IllegalArgumentException("missing string field '" + key + "'");
        String value = object.get(key).getAsString();
        if (value.isBlank())
            throw new IllegalArgumentException("blank string field '" + key + "'");
        return value;
    }

    private static JsonObject requiredObject(JsonObject object, String key)
    {
        if (!object.has(key) || !object.get(key).isJsonObject())
            throw new IllegalArgumentException("missing object field '" + key + "'");
        return object.getAsJsonObject(key);
    }

    private static JsonArray requiredArray(JsonObject object, String key)
    {
        if (!object.has(key) || !object.get(key).isJsonArray())
            throw new IllegalArgumentException("missing array field '" + key + "'");
        return object.getAsJsonArray(key);
    }

    private static double requiredDouble(JsonObject object, String key)
    {
        if (!object.has(key) || !object.get(key).isJsonPrimitive())
            throw new IllegalArgumentException("missing number field '" + key + "'");
        double value = object.get(key).getAsDouble();
        if (!Double.isFinite(value))
            throw new IllegalArgumentException("non-finite number field '" + key + "'");
        return value;
    }

    private static double optionalDouble(JsonObject object, String key, double fallback)
    {
        return object.has(key) ? object.get(key).getAsDouble() : fallback;
    }
}
